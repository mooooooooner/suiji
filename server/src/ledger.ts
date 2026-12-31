import { z } from 'zod'
import { Store, id, now, Problem, sha } from './db.js'
import { boundary, localDate, period, month } from './time.js'

export const nonnegativeMoney = z.number().int().min(0).max(1_000_000_000_000)
export const money = nonnegativeMoney.min(1)
export const label = z.string().trim().min(1).max(64)
export const types = z.enum(['EXPENSE', 'INCOME', 'TRANSFER', 'REPAYMENT', 'REFUND', 'RECEIVABLE'])
const order = z
  .string()
  .transform((s) => s.replace(/\s/g, '').toUpperCase())
  .pipe(z.string().regex(/^[A-Z0-9-]{8,100}$/))
export const input = z.object({
  type: types,
  amount: money,
  currency: z.literal('CNY').default('CNY'),
  occurred_at: z.iso.datetime({ offset: true }).default(now),
  billing_period: month.optional(),
  category_id: label,
  account_id: label,
  target_account_id: label.optional(),
  merchant: z.string().trim().max(160).default(''),
  merchant_raw: z.string().max(256).default(''),
  platform: label.default('其他'),
  external_order_no: order.optional(),
  merchant_order_no: order.optional(),
  tags: z.array(label).max(24).default([]),
  note: z.string().max(1000).default(''),
  original_amount: money.optional(),
  discount_amount: nonnegativeMoney.optional(),
  foreign_currency: z
    .string()
    .regex(/^[A-Z]{3}$/)
    .optional(),
  foreign_amount: z
    .string()
    .regex(/^\d+(\.\d{1,6})?$/)
    .optional(),
  amortize_months: z.number().int().min(1).max(120).default(1),
  related_transaction_id: label.optional(),
  refund_to_origin: z.boolean().default(false),
  is_exclude_from_budget: z.boolean().default(false),
  is_non_recurring: z.boolean().default(false),
})
export type Fields = z.infer<typeof input>
export type Extra = {
  source: 'manual' | 'ai_screenshot' | 'recurring' | 'mcp_agent'
  confidence?: number
  time_estimated?: boolean
  attachment_ids?: string[]
  reason?: string
  rule_id?: string
  cycle_key?: string
  salary?: unknown
  duplicate_of?: string
}
export type Entry = Fields &
  Extra & {
    id: string
    billing_period: string
    period_override: boolean
    timezone: string
    status: 'confirmed' | 'pending_review' | 'duplicate_ignored'
  }
export function get(s: Store, key: string, deleted = false): Entry {
  const row = s.one(
    'SELECT body FROM transactions WHERE id=?' + (deleted ? '' : ' AND deleted_at IS NULL'),
    key,
  )
  if (!row) throw new Problem('账单不存在', 404)
  return JSON.parse(row.body)
}
function check(s: Store, t: Entry) {
  const accounts = s.all('SELECT id,kind FROM accounts')
  const account = accounts.find((a) => a.id === t.account_id)
  if (!account || !s.one('SELECT 1 FROM categories WHERE id=?', t.category_id))
    throw new Problem('账户或分类不存在')
  const transfer = ['TRANSFER', 'REPAYMENT'].includes(t.type)
  if (transfer && t.status === 'confirmed' && !t.target_account_id) throw new Problem('请选择转入账户')
  if (
    t.target_account_id &&
    (!transfer || t.target_account_id === t.account_id || !accounts.some((a) => a.id === t.target_account_id))
  )
    throw new Problem('转入账户无效')
  if (t.amortize_months > 1 && t.type !== 'EXPENSE') throw new Problem('仅支出可均摊')
  if (t.refund_to_origin && (t.type !== 'REFUND' || !t.related_transaction_id || t.period_override))
    throw new Problem('按原消费月冲减时请关联原单，并清空手动归属月')
  if (t.related_transaction_id) {
    const origin = get(s, t.related_transaction_id)
    const expected = t.type === 'REFUND' ? 'EXPENSE' : t.type === 'RECEIVABLE' ? 'RECEIVABLE' : null
    if (
      origin.id === t.id ||
      origin.type !== expected ||
      origin.related_transaction_id ||
      origin.status !== 'confirmed'
    )
      throw new Problem('请选择已确认的原消费或垫付单')
    if (t.refund_to_origin) t.billing_period = origin.billing_period
    const paid = s.one(
      "SELECT coalesce(sum(amount),0) total FROM transactions WHERE related_id=? AND id!=? AND status='confirmed' AND deleted_at IS NULL",
      origin.id,
      t.id,
    )!.total
    if (t.status === 'confirmed' && paid + t.amount > origin.amount)
      throw new Problem('退款或回款累计超过原金额')
  }
  const links = s.one(
    "SELECT count(*) n,sum(amount) total FROM transactions WHERE related_id=? AND status!='duplicate_ignored' AND deleted_at IS NULL",
    t.id,
  )!
  if (links.n && (get(s, t.id, true).type !== t.type || t.related_transaction_id || t.amount < links.total))
    throw new Problem('请先处理关联的退款或回款')
}
function save(s: Store, t: Entry) {
  check(s, t)
  for (const tag of t.tags) s.run('INSERT OR IGNORE INTO tags VALUES(?,?)', id(), tag)
  s.run(
    `INSERT INTO transactions(id,body,created_at,updated_at) VALUES(?,?,?,?)
    ON CONFLICT(id) DO UPDATE SET body=excluded.body,updated_at=excluded.updated_at,deleted_at=NULL`,
    t.id,
    JSON.stringify(t),
    now(),
    now(),
  )
  if (t.type === 'EXPENSE') syncRefundPeriods(s, t.id)
  return t
}
export function syncRefundPeriods(s: Store, origin?: string) {
  s.run(
    `UPDATE transactions AS f SET body=json_set(body,'$.billing_period',
    (SELECT billing_period FROM transactions o WHERE o.id=f.related_id))
    WHERE f.type='REFUND' AND f.body->>'refund_to_origin'=1 ${origin ? 'AND f.related_id=?' : ''}`,
    ...(origin ? [origin] : []),
  )
}
function exact(s: Store, t: Entry): Entry | undefined {
  const row = s.one(
    `SELECT body FROM transactions WHERE deleted_at IS NULL AND id!=? AND status!='duplicate_ignored'
   AND ((platform=? AND external_order_no=?) OR (type=? AND merchant_order_no=?
      AND NOT (platform=? AND external_order_no IS NOT NULL AND ? IS NOT NULL AND external_order_no!=?)))
   ORDER BY external_order_no=? DESC LIMIT 1`,
    t.id,
    t.platform,
    t.external_order_no ?? null,
    t.type,
    t.merchant_order_no ?? null,
    t.platform,
    t.external_order_no ?? null,
    t.external_order_no ?? null,
    t.external_order_no ?? null,
  )
  if (row) return JSON.parse(row.body)
}
const core = (name: string) => name.toLowerCase().replace(/[（(].*?[）)]|[\s·*\-]|有限公司|支付|商户/g, '')
function fuzzy(s: Store, t: Entry): Entry | undefined {
  const at = Date.parse(t.occurred_at)
  const nearby = s.all(
    `SELECT body FROM transactions WHERE amount=? AND type=? AND occurred_at BETWEEN ? AND ?
    AND deleted_at IS NULL AND status!='duplicate_ignored' AND id!=? ORDER BY occurred_at DESC`,
    t.amount,
    t.type,
    new Date(at - 86400000).toISOString(),
    new Date(at + 86400000).toISOString(),
    t.id,
  )
  for (const row of nearby) {
    const old: Entry = JSON.parse(row.body)
    if (
      old.source === 'recurring' &&
      t.source === 'recurring' &&
      old.rule_id === t.rule_id &&
      old.account_id !== t.account_id
    )
      continue
    if (
      old.platform === t.platform &&
      old.external_order_no &&
      t.external_order_no &&
      old.external_order_no !== t.external_order_no
    )
      continue
    if (
      t.time_estimated || old.time_estimated
        ? localDate(t.occurred_at) !== localDate(old.occurred_at)
        : Math.abs(at - Date.parse(old.occurred_at)) > 900000
    )
      continue
    const a = core(t.merchant),
      b = core(old.merchant)
    const cross = old.platform !== t.platform
    if (!cross && old.account_id !== t.account_id) continue
    if (!a || !b || a.includes(b) || b.includes(a) || a.slice(0, 2) === b.slice(0, 2) || cross) return old
  }
}
function merge(s: Store, old: Entry, t: Entry, manual = false) {
  const merged = {
    ...old,
    attachment_ids: [...new Set([...(old.attachment_ids ?? []), ...(t.attachment_ids ?? [])])],
  }
  for (const key of [
    'merchant',
    'merchant_raw',
    'merchant_order_no',
    'note',
    'original_amount',
    'discount_amount',
  ] as const)
    if (!old[key] && t[key]) Object.assign(merged, { [key]: t[key] })
  if (!old.external_order_no && old.platform === t.platform) merged.external_order_no = t.external_order_no
  if (manual) save(s, { ...t, status: 'duplicate_ignored', external_order_no: undefined })
  save(s, merged)
  const undo_id = s.audit('merge', { old, incoming: t, merged, manual })
  return { action: 'merged', transaction: merged, undo_id }
}
export function undoMerge(s: Store, key: string) {
  const row = s.one("SELECT detail FROM audit WHERE id=? AND action='merge'", key)
  if (!row || s.one("SELECT 1 FROM audit WHERE action='undo' AND detail=?", JSON.stringify(key)))
    throw new Problem('无法撤销')
  const { old, incoming, merged, manual } = JSON.parse(row.detail)
  if (JSON.stringify(get(s, old.id)) !== JSON.stringify(merged))
    throw new Problem('原账单已变更，请人工核对', 409)
  save(s, old)
  if (!manual && incoming.external_order_no === old.external_order_no && incoming.platform === old.platform)
    incoming.external_order_no = undefined
  const t = save(s, {
    ...incoming,
    status: 'pending_review',
    duplicate_of: old.id,
    reason: '已撤销合并，请核对单号',
  })
  s.audit('undo', key)
  return t
}
export function create(s: Store, fields: Fields, extra: Extra, preview = false) {
  const t: Entry = {
    ...fields,
    ...extra,
    id: id(),
    status: extra.reason ? 'pending_review' : 'confirmed',
    occurred_at: new Date(fields.occurred_at).toISOString(),
    timezone: 'Asia/Shanghai',
    period_override: !!fields.billing_period,
    billing_period: fields.billing_period ?? period(localDate(fields.occurred_at), boundary(s.settings())),
  }
  const old = exact(s, t)
  if (old && old.type === t.type && old.amount === t.amount) {
    if (preview) return { action: 'duplicate', transaction: old }
    return merge(s, old, t)
  }
  const possible = old ?? fuzzy(s, t)
  if (possible) {
    t.status = 'pending_review'
    t.duplicate_of = possible.id
    t.reason = [extra.reason, old ? '单号相同，金额或类型冲突，请更正单号' : '相近时间已有同额记录']
      .filter(Boolean)
      .join(' · ')
    if (old) t.external_order_no = undefined
  }
  check(s, t)
  if (!preview) {
    save(s, t)
    s.audit('create', { id: t.id }, t.source)
  }
  return { action: t.status, transaction: t }
}
export function edit(s: Store, key: string, changes: Record<string, unknown>, confirm = false) {
  const old = get(s, key)
  if (old.status === 'duplicate_ignored') throw new Problem('账单已忽略')
  const patch: Record<string, unknown> = { ...changes }
  for (const k of [
    'target_account_id',
    'related_transaction_id',
    'external_order_no',
    'merchant_order_no',
    'billing_period',
  ])
    if (patch[k] === null) patch[k] = undefined
  const fields = input.parse({ ...old, ...patch })
  const t = { ...old, ...fields, occurred_at: new Date(fields.occurred_at).toISOString() }
  if ('billing_period' in changes) t.period_override = !!changes.billing_period
  if (!t.period_override) t.billing_period = period(localDate(t.occurred_at), boundary(s.settings()))
  for (const k of [
    'target_account_id',
    'related_transaction_id',
    'external_order_no',
    'merchant_order_no',
  ] as const)
    if (k in changes && !changes[k]) delete t[k]
  if (confirm) {
    if (t.foreign_currency && !('amount' in changes)) throw new Problem('请填写人民币实付金额')
    t.status = 'confirmed'
  }
  const match = exact(s, t)
  if (
    match &&
    match.external_order_no &&
    t.external_order_no === match.external_order_no &&
    match.platform === t.platform
  )
    throw new Problem('单号已存在', 409)
  save(s, t)
  s.audit('edit', { old })
  return t
}
export function review(s: Store, key: string, action: string, changes: Record<string, unknown>) {
  const t = get(s, key)
  if (t.status !== 'pending_review') throw new Problem('账单已处理', 409)
  if (action === 'keep') return edit(s, key, changes, true)
  if (action === 'skip') {
    s.audit('skip', { old: t })
    return save(s, { ...t, status: 'duplicate_ignored', external_order_no: undefined })
  }
  if (!t.duplicate_of) throw new Problem('没有可合并的原单')
  return merge(s, get(s, t.duplicate_of), t, true)
}
export function revision(s: Store, key: string) {
  const row = s.one(
    "SELECT body,updated_at FROM transactions WHERE id=? AND deleted_at IS NULL AND status='confirmed'",
    key,
  )
  if (!row) throw new Problem('账单已变更，请刷新后核对', 409)
  return sha(JSON.stringify([row.body, row.updated_at]))
}
export function undoPosting(s: Store, key: string, expected: string) {
  if (revision(s, key) !== expected) throw new Problem('账单已变更，请刷新后核对', 409)
  remove(s, key)
  s.run('UPDATE alerts SET seen=1 WHERE transaction_id=?', key)
  return { ok: true }
}
export function remove(s: Store, key: string) {
  const old = get(s, key)
  if (s.one('SELECT 1 FROM transactions WHERE related_id=? AND deleted_at IS NULL', key))
    throw new Problem('请先删除关联回款或退款', 409)
  s.run('UPDATE transactions SET deleted_at=? WHERE id=?', now(), key)
  s.audit('delete', { old })
}
export function restore(s: Store, key: string) {
  if (
    !s.one(
      'SELECT 1 FROM transactions WHERE id=? AND deleted_at>=?',
      key,
      new Date(Date.now() - 30 * 86400000).toISOString(),
    )
  )
    throw new Problem('未找到可恢复账单', 404)
  const t = get(s, key, true)
  if (exact(s, t)) throw new Problem('单号已存在', 409)
  s.audit('restore', { key })
  return save(s, t)
}
export function replay<T>(
  s: Store,
  kind: string,
  requestId: string | undefined,
  fn: () => T,
  payload?: unknown,
): T {
  return s.atomic(() => {
    if (!requestId) return fn()
    const fingerprint = payload === undefined ? null : sha(JSON.stringify(payload))
    const found = s.one(
      'SELECT result,payload_hash FROM requests WHERE kind=? AND request_id=?',
      kind,
      requestId,
    )
    if (found) {
      if (found.payload_hash && found.payload_hash !== fingerprint)
        throw new Problem('该请求已提交过其他内容，请先核对账单', 409)
      return JSON.parse(found.result)
    }
    const result = fn()
    s.run(
      'INSERT INTO requests(kind,request_id,result,payload_hash) VALUES(?,?,?,?)',
      kind,
      requestId,
      JSON.stringify(result),
      fingerprint,
    )
    return result
  })
}
