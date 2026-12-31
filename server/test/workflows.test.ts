import test, { type TestContext } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, rmSync, existsSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { once } from 'node:events'
import sharp from 'sharp'
import { Store } from '../src/db.js'
import { buildApp } from '../src/api.js'
import { cleanImages, processNext, upload, pathFor, recoverCaptures } from '../src/captures.js'
import { report } from '../src/reports.js'
import { setRule, rule, tick } from '../src/recurring.js'
import { get, review, create, input } from '../src/ledger.js'
import { sanitized } from '../src/mcp.js'

test('MCP 保留含连续数字的账单 UUID，仍遮蔽用户文本中的长号码和原单号', () => {
  const id = '89102228-45f2-44cd-b5ce-fdb41090d7a3'
  assert.deepEqual(
    sanitized({ id, related_transaction_id: id, merchant: '交易 123456789012', external_order_no: id }),
    { id, related_transaction_id: id, merchant: '交易 [已隐藏]' },
  )
})

function setup(t: TestContext) {
  const s = new Store(mkdtempSync(join(tmpdir(), 'suiji-flow-')), 'local-only-password')
  t.after(() => {
    s.db.close()
    rmSync(s.dir, { recursive: true, force: true })
  })
  return s
}
async function app(t: TestContext, s: Store) {
  const http = buildApp(s).listen(0, '127.0.0.1')
  await once(http, 'listening')
  t.after(() => {
    http.close()
  })
  const base = 'http://127.0.0.1:' + (http.address() as any).port + '/api/v1/'
  let token = ''
  const send = (path: string, body?: unknown, method = body ? 'POST' : 'GET') =>
    fetch(base + path, {
      method,
      headers: { 'content-type': 'application/json', authorization: 'Bearer ' + token },
      body: JSON.stringify(body),
    })
  async function json(path: string, body?: unknown, method?: string) {
    const res = await send(path, body, method)
    const data: any = await res.json()
    assert.equal(res.status, 200, JSON.stringify(data))
    return data
  }
  token = (await json('login', { password: 'local-only-password' })).token
  return { send, json }
}
const expense = {
  type: 'EXPENSE',
  amount: 1515,
  account_id: 'bank',
  category_id: '餐饮',
  merchant: '早茶',
  occurred_at: '2026-01-12T10:00:00+08:00',
}
const item = {
  type: 'EXPENSE',
  amount: '15.15',
  original_amount: null,
  discount_amount: null,
  currency: 'CNY',
  occurred_at: '2026-01-12 10:00:00',
  merchant_raw: '茶楼(总店)',
  suggested_category: '餐饮',
  platform: '微信',
  payment_method_hint: '银行卡',
  card_last4: null,
  external_order_no: null,
  merchant_order_no: null,
  is_refund: false,
  confidence: 0.95,
  reason: null,
}
const png = (height = 900) =>
  sharp({ create: { width: 600, height, channels: 3, background: '#1f7651' } })
    .png()
    .toBuffer()
const parsed = (...items: unknown[]) => ({ is_financial_document: true, items })
const day = 86400000
test('三张合成图依序上传，响应丢失后重试，进程中断后从持久队列恢复', async (t) => {
  const s = setup(t)
  const { send } = await app(t, s)
  const keys: string[] = []
  for (let i = 0; i < 3; i++) {
    const bytes = await sharp({ create: { width: 400, height: 620, background: 'white', channels: 3 } })
      .composite([
        {
          input: { create: { width: 100, height: 130, background: 'black', channels: 3 } },
          left: 30 + 100 * i,
          top: 48 + i * 143,
        },
      ])
      .png()
      .toBuffer()
    const key = 'shot-' + i
    const job = await upload(s, key, bytes)
    assert.equal(job.state, 'queued')
    keys.push(job.capture_id)
    assert.deepEqual(await upload(s, key, bytes), job)
  }
  const other = new Store(s.dir)
  other.run("UPDATE attachments SET state='parsing' WHERE id=?", keys[0])
  recoverCaptures(other)
  const seen: string[] = []
  const parser = async (_: Buffer, id: string) => {
    seen.push(id)
    return parsed({
      ...item,
      amount: 10 + keys.indexOf(id),
      external_order_no: 'PAID0000' + keys.indexOf(id),
    })
  }
  while (await processNext(other, parser)) {}
  other.db.close()
  assert.deepEqual(seen, keys)
  for (const id of keys) assert.equal((await send('captures/' + id)).status, 200)
  assert.equal(s.one("SELECT count(*) n FROM transactions WHERE status='confirmed'")!.n, 3)
  assert.equal(report(s, 'get_surplus_summary', { period_key: '2026-01' }).net_expense, 3300)
})

const add = (s: Store, changes = {}) =>
  s.atomic(() => create(s, input.parse({ ...expense, ...changes }), { source: 'manual' })).transaction

test('薪资月跨年退回、自然月切换、手动归属与原单修订后，退款和热力图金额一致', async (t) => {
  const s = setup(t),
    { json } = await app(t, s)
  const sale = add(s, { occurred_at: '2026-01-07T10:00:00+08:00' })
  const refund = {
    type: 'REFUND',
    category_id: '退款',
    occurred_at: '2026-03-20T10:00:00+08:00',
    related_transaction_id: sale.id,
  }
  const linked = add(s, { ...refund, amount: 700, refund_to_origin: true })
  const cash = add(s, { ...refund, amount: 300 })
  const summary = (period_key: string, period_mode?: string) =>
    report(s, 'get_surplus_summary', { period_key, period_mode })
  assert.equal(summary('2025-12').net_expense, 815)
  assert.equal(summary('2026-01', 'calendar').net_expense, 815)
  assert.equal(summary('2026-03').net_expense, -300)
  assert.equal(summary('2025').daily['2025-12-10'], -700)
  const drill = report(s, 'query_transactions', {
    period_key: '2025',
    accounting_date: '2025-12-10',
    net_only: true,
  })
  assert.equal(drill.total, 1)
  assert.equal(drill.items[0].id, linked.id)
  await json('settings', { period_mode: 'calendar' }, 'PUT')
  assert.equal(get(s, linked.id).billing_period, '2026-01')
  assert.equal(get(s, cash.id).billing_period, '2026-03')
  await json('transactions/' + sale.id, { billing_period: '2025-10' }, 'PATCH')
  await json('settings', { period_mode: 'salary', payday: 20 }, 'PUT')
  assert.equal(get(s, linked.id).billing_period, '2025-10')
  assert.equal(summary('2025-10').net_expense, 815)
  assert.equal(summary('2026-03').net_expense, -300)
})

test('跨年提前发薪、到期未确认及已确认时预测不重计，历史期不再预测，公积金独立', (t) => {
  const s = setup(t)
  const date = '2026-01-01'
  setRule(
    s,
    rule.parse({
      name: '公司',
      kind: 'salary',
      category_id: '工资',
      start_date: date,
      end_date: date,
      shift: 'earlier',
      account_id: 'bank',
      salary: { earnings: { 基本: 10000 }, personal_fund: 500, employer_fund: 500 },
    }),
  )
  setRule(
    s,
    rule.parse({
      name: '房租',
      kind: 'expense',
      category_id: '房租',
      start_date: '2026-02-08',
      end_date: '2026-02-08',
      account_id: 'bank',
      amount: 5000,
    }),
  )
  const forecast = (today: string, month = '2026-01') => report(s, 'get_surplus_forecast', { month }, today)
  assert.equal(forecast('2025-12-29', '2025-12').forecast, 0)
  assert.equal(forecast('2025-12-29').forecast, 4500)
  tick(s, '2025-12-31')
  assert.equal(forecast('2026-01-11').pending_income, 9500)
  assert.equal(forecast('2026-01-11').actual.cash_income, 0)
  assert.equal(forecast('2026-01-11').forecast, 4500)
  const pending = s.all("SELECT id FROM transactions WHERE status='pending_review'")
  for (const { id } of pending) review(s, id, 'keep', {})
  tick(s, '2026-02-08')
  assert.equal(forecast('2026-02-09').forecast, 4500)
  assert.equal(forecast('2026-02-09').pending_expense, 5000)
  assert.equal(forecast('2026-02-10').forecast, 9500)
  assert.equal(forecast('2026-02-09').actual.fund_income, 1000)
})

test('按期批处理回滚，跨月预算正额结转、专项标签与关联退款', async (t) => {
  const s = setup(t),
    { json, send } = await app(t, s)
  const purchase = add(s, { amount: 2000, tags: ['春游'], is_exclude_from_budget: true })
  const refund = add(s, {
    type: 'REFUND',
    related_transaction_id: purchase.id,
    amount: 500,
    occurred_at: '2026-02-12T10:00:00+08:00',
  })
  const other = add(s, { amount: 1000 })
  const batch = { action: 'delete', ids: [other.id, purchase.id] }
  assert.equal((await send('batch', batch)).status, 409)
  assert.equal(get(s, other.id).amount, 1000)
  await json('batch', { ids: [other.id], action: 'edit', changes: { tags: ['日常'] } })
  assert.deepEqual(get(s, other.id).tags, ['日常'])
  await json('pools', {
    name: '年度出游',
    tag: '春游',
    amount: 3000,
    start_month: '2026-01',
    end_month: '2026-12',
  })
  for (const m of ['01', '02', '03'])
    await json('budgets/2026-' + m, { total: 5000, limits: { 餐饮: 3000 }, carry: ['餐饮'] }, 'PUT')
  const status = report(s, 'get_budget_status', { month: '2026-03' })
  assert.equal(status.items[0].limit, 5000)
  assert.equal(status.items[1].carried, 5000)
  assert.equal(status.items[1].limit, 8000)
  assert.equal(status.pools[0].used, 1500)
  assert.equal(report(s, 'get_budget_status', { month: '2026-01' }).pools[0].used, 2000)
  await json('batch', { ...batch, ids: [purchase.id, refund.id, other.id] })
  assert.equal((await json('trash')).length, 3)
})

test('手工提交和确认在响应丢失后可重放，模板一起提交，过期撤销不可覆盖修改', async (t) => {
  const s = setup(t),
    { json, send } = await app(t, s)
  const body = { ...expense, client_req_id: 'new1', template_name: '常吃' }
  const first = await json('transactions', body)
  assert.deepEqual(await json('transactions', body), first)
  assert.equal((await send('transactions', { ...body, amount: 222 })).status, 409)
  assert.equal((await send('transactions', { ...body, client_req_id: 'new2' })).status, 409)
  assert.equal(s.one('SELECT count(*) n FROM transactions')!.n, 1)
  const path = 'transactions/' + first.transaction.id
  const update = { note: 'one', client_req_id: 'edit1' }
  await json(path, update, 'PATCH')
  await json(path, { note: 'two' }, 'PATCH')
  await json(path, update, 'PATCH')
  assert.equal((await json(path)).note, 'two')
  assert.equal((await send(path + '/undo', { revision: first.undo_revision })).status, 409)
  const possible = await json('transactions', expense)
  assert.equal(possible.action, 'pending_review')
  const other = 'transactions/' + possible.transaction.id
  const keep = { action: 'keep', client_req_id: 'confirm1' }
  const confirmed = await json(other + '/review', keep)
  assert.deepEqual(await json(other + '/review', keep), confirmed)
  await json(other + '/undo', { revision: confirmed.undo_revision })
  assert.equal((await json('trash')).length, 1)
  assert.equal((await send(other + '/undo', { revision: confirmed.undo_revision })).status, 409)
  await json(other + '/restore', {})
  const exported = await json('export.json')
  assert.equal(exported.schema, 2)
  assert.equal(exported.templates.length, 1)
  assert.equal(exported.transactions.length, 2)
  assert.ok(!exported.tokens && !exported.owner && !exported.requests)
})

test('截图私有读、通知确认与撤销、180 天缩略图及重复图片指纹保留', async (t) => {
  const s = setup(t),
    { json, send } = await app(t, s)
  const image = await png()
  const { capture_id: id } = await upload(s, 'a', image)
  await processNext(s, async () => parsed(item))
  const url = 'captures/' + id
  assert.equal((await json(url)).state, 'done')
  const [alert] = await json('alerts?capture_id=' + id)
  assert.match(alert.message, /15.15/)
  const path = 'transactions/' + alert.transaction_id
  await json(path + '/undo', { revision: alert.revision })
  assert.deepEqual(await json('alerts?capture_id=' + id), [])
  assert.equal(await cleanImages(s, Date.now() + 181 * day), 0)
  await json(path + '/restore', {})
  assert.equal(await cleanImages(s, Date.now() + 181 * day), 0)
  assert.deepEqual(Buffer.from(await (await send(url + '/image')).arrayBuffer()), image)
  await json('settings', { image_retention_days: 180 }, 'PUT')
  assert.equal(await cleanImages(s, Date.now() + 179 * day), 0)
  assert.equal(await cleanImages(s, Date.now() + 181 * day), 1)
  assert.equal(await cleanImages(s, Date.now() + 182 * day), 0)
  assert.ok(!existsSync(pathFor(s, id)))
  const thumb = await send(url + '/image')
  assert.equal(thumb.headers.get('X-Image-Variant'), 'thumbnail')
  assert.equal((await sharp(Buffer.from(await thumb.arrayBuffer())).metadata()).width, 400)
  assert.equal((await upload(s, 'b', image)).state, 'duplicate_image')
  assert.equal((await json('operations')).queue[0].count, 1)
})

test('长图相邻切片仅按有效支付单号折叠，无号连刷保留待核对，待确认期间不清理', async (t) => {
  const s = setup(t)
  s.run('UPDATE ledgers SET image_retention_days=180')
  const { capture_id: id } = await upload(s, 'long', await png(2600))
  let n = 0
  const exact = { ...item, amount: 17, merchant_order_no: 'SHOP1234', external_order_no: 'TXN10001' }
  await processNext(s, async () =>
    ++n === 1 ? parsed(exact, item) : parsed(exact, { ...exact, external_order_no: 'TXN10002' }, item),
  )
  assert.equal(n, 2)
  const rows = JSON.parse(s.one('SELECT result FROM attachments')!.result)
  assert.deepEqual(
    rows.map((r: any) => r.action),
    ['confirmed', 'confirmed', 'confirmed', 'pending_review'],
  )
  assert.equal(await cleanImages(s, Date.now() + 190 * day), 0)
  assert.ok(existsSync(pathFor(s, id)))
  review(s, rows[3].id, 'keep', {})
  assert.equal(report(s, 'get_surplus_summary', { period_key: '2026-01' }).net_expense, 6430)
  assert.equal(await cleanImages(s, Date.now() + 190 * day), 1)
})

test('商户规则需显式开启，按原文和交易类型套用，未识别明细保留原图', async (t) => {
  const s = setup(t),
    { json } = await app(t, s)
  await upload(s, '1', await png())
  await processNext(s, async () => parsed({ ...item, confidence: 0.87 }))
  const id = s.one('SELECT id FROM transactions')!.id
  await json('transactions/' + id + '/review', {
    action: 'keep',
    changes: { remember_merchant: true, merchant: '茶楼', category_id: '外卖' },
  })
  s.run("UPDATE attachments SET created_at='2025-01-01T00:00:00Z'")
  const next = await upload(s, '2', await png(800))
  await processNext(s, async () =>
    parsed(
      { ...item, amount: 22, confidence: 0.87 },
      { ...item, amount: 0 },
      { ...item, amount: 42, payment_method_hint: '银行卡还款' },
    ),
  )
  const row = get(s, s.one('SELECT id FROM transactions WHERE amount=2200')!.id)
  assert.equal(row.merchant, '茶楼')
  assert.equal(row.category_id, '外卖')
  assert.equal(row.status, 'confirmed')
  assert.equal(s.one('SELECT type FROM transactions WHERE amount=4200')!.type, 'REPAYMENT')
  await json('merchant-rules/forget', { type: 'EXPENSE', raw: item.merchant_raw })
  assert.deepEqual(await json('merchant-rules'), [])
  s.run('UPDATE ledgers SET image_retention_days=180')
  assert.equal(await cleanImages(s, Date.now() + 182 * day), 1)
  assert.ok(existsSync(pathFor(s, next.capture_id)))
})

test('工资计划 REST 保存读回，调整明细和切换简记都保留历史版本', async (t) => {
  const s = setup(t)
  const { json, send } = await app(t, s)
  const base = {
    name: '工资',
    kind: 'salary',
    category_id: '工资',
    account_id: 'bank',
    interval: 1,
    unit: 'month',
    start_date: '2026-01-10',
    shift: 'earlier',
    mode: 'require_confirm',
    amortize_months: 1,
  }
  const simple = { take_home: 1260001, fund_total: 180002, fund_account_id: 'fund' }
  const slip = {
    earnings: { 基本工资: 1300000, 全勤: 10000 },
    deductions: { 个税: 8500, 其他扣款: 0 },
    personal_fund: 50000,
    employer_fund: 60000,
    fund_account_id: 'fund',
  }
  async function read(id: string) {
    const result = await json('reports/get_recurring_items', {})
    const items = result.items.filter((r: { id: string }) => r.id === id)
    assert.equal(items.length, 1)
    return items[0]
  }
  const first = await json('rules', { ...base, salary: simple })
  const saved = await read(first.id)
  assert.deepEqual(saved.salary, simple)
  assert.equal(saved.amount, simple.take_home)

  const old = await json('rules', { ...base, salary: slip })
  const before = await read(old.id)
  assert.equal(before.amount, 1251500)
  assert.deepEqual(before.salary, slip)
  const path = 'rules/' + old.id + '/versions'
  await json(path, { ...base, name: '调整计划', start_date: '2026-02-10', salary: before.salary })
  assert.deepEqual((await read(old.id)).salary, slip)
  const adjusted = { ...slip, personal_fund: 60000 }
  await json(path, { ...base, start_date: '2026-03-10', salary: adjusted })
  const changed = await read(old.id)
  assert.equal(changed.amount, 1241500)
  assert.deepEqual(changed.salary, adjusted)
  const next = { ...base, start_date: '2026-04-10' }
  assert.equal((await send(path, { ...next, salary: { ...simple, ...slip } })).status, 422)
  await json(path, { ...next, salary: simple })
  assert.deepEqual((await read(old.id)).salary, simple)
  const { versions } = await json('export.json')
  assert.deepEqual(
    versions
      .filter((v: { rule_id: string }) => v.rule_id === old.id)
      .sort((a: { effective: string }, b: { effective: string }) => a.effective.localeCompare(b.effective))
      .map((v: { body: { salary: unknown } }) => v.body.salary),
    [slip, slip, adjusted, simple],
  )
})
