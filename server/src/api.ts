import express, { type RequestHandler, type ErrorRequestHandler } from 'express'
import { rateLimit } from 'express-rate-limit'
import multer from 'multer'
import { compare } from 'bcryptjs'
import { randomBytes } from 'node:crypto'
import { resolve } from 'node:path'
import { z } from 'zod'
import { Store, Problem, id, sha, now } from './db.js'
import { month, period, boundary, localDate } from './time.js'
import {
  input,
  label,
  money,
  get,
  create,
  remove,
  restore,
  review,
  edit,
  undoMerge,
  replay,
  revision,
  syncRefundPeriods,
  undoPosting,
  type Entry,
} from './ledger.js'
import { budgetSchema, report, schemas, type Tool } from './reports.js'
import { setRule, rule } from './recurring.js'
import { upload, attachment, enabled } from './captures.js'
import { handleMcp } from './mcp.js'

const limit = (n: number) =>
  rateLimit({
    windowMs: 60000,
    limit: n,
    standardHeaders: true,
    legacyHeaders: false,
    message: { error: '请求过于频繁，请稍后重试' },
  })
const enumKeys = <T extends object>(o: T) => z.enum(Object.keys(o) as [keyof T & string, ...string[]])
const configs = {
  accounts: z.object({
    name: label,
    kind: z.enum(['cash', 'fund', 'credit']),
    opening: z.number().int().min(-1e12).max(1e12).default(0),
    hidden: z.number().int().min(0).max(1).default(0),
  }),
  categories: z.object({ name: label, group_name: label }),
  tags: z.object({ name: label }),
  templates: z.object({ name: label, payload: input.transform((v) => JSON.stringify(v)) }),
}
function issue(s: Store, name: string, scope: string, days: number) {
  const token = randomBytes(32).toString('base64url'),
    key = id(),
    expires_at = new Date(Date.now() + days * 86400000).toISOString()
  s.run(
    'INSERT INTO tokens(id,digest,name,scope,created_at,expires_at) VALUES(?,?,?,?,?,?)',
    key,
    sha(token),
    name,
    scope,
    now(),
    expires_at,
  )
  return { id: key, token, scope, expires_at }
}
function auth(s: Store, scope: string): RequestHandler {
  return (req, res, next) => {
    const token = req.headers.authorization?.match(/^Bearer ([\w-]+)$/)?.[1]
    const rec =
      token &&
      s.one(
        'SELECT * FROM tokens WHERE digest=? AND scope=? AND expires_at>? AND revoked_at IS NULL',
        sha(token),
        scope,
        now(),
      )
    if (!rec) {
      res.set('WWW-Authenticate', 'Bearer').status(401).json({ error: '请重新登录或检查令牌' })
      return
    }
    res.locals.token = rec.id
    s.run('UPDATE tokens SET last_used_at=? WHERE id=?', now(), rec.id)
    if (scope === 'mcp:read') {
      const t = Date.now(),
        tool = req.body?.params?.name
      const method = String(req.body?.method ?? req.method)
      const action =
        typeof tool === 'string' && Object.hasOwn(schemas, tool)
          ? tool
          : /^[a-zA-Z/]{1,50}$/.test(method)
            ? method
            : 'unknown'
      res.once('finish', () =>
        s.audit(
          action,
          {
            token_id: rec.id,
            parameter_count: Object.keys(req.body?.params?.arguments ?? {}).length,
            elapsed_ms: Date.now() - t,
            status: res.statusCode,
          },
          'mcp:' + rec.name,
        ),
      )
    }
    next()
  }
}
function posted(s: Store, t: Entry) {
  return t.status === 'confirmed' ? { undo_revision: revision(s, t.id) } : {}
}
function rememberMerchant(s: Store, t: Entry, requested: unknown) {
  if (requested !== true) return
  if (!t.merchant_raw.trim() || !t.merchant || t.status !== 'confirmed')
    throw new Problem('请先确认商户及账单')
  s.run(
    'INSERT OR REPLACE INTO merchant_rules VALUES(?,?,?,?)',
    t.merchant_raw.trim(),
    t.type,
    t.merchant,
    t.category_id,
  )
  s.audit('merchant.remember', { id: t.id })
}
function csv(value: unknown) {
  const v = typeof value === 'object' ? JSON.stringify(value) : String(value ?? '')
  return (
    '"' + (/^[\s]*[=+@-]/.test(v) && typeof value === 'string' ? "'" : '') + v.replaceAll('"', '""') + '"'
  )
}
export function buildApp(s: Store) {
  const app = express()
  app.disable('x-powered-by')
  if (process.env.TRUST_PROXY === 'true') app.set('trust proxy', 1)
  app.use((_req, res, next) => {
    res.set({ 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' })
    next()
  })
  app.use(express.json({ limit: '256kb' }))
  app.get('/healthz', (_, res) => res.json({ ok: true, version: '0.2.0' }))
  app.get('/readyz', (_, res) => res.json({ ok: !!s.one('SELECT id FROM ledgers') }))
  app.all('/mcp', limit(60), auth(s, 'mcp:read'), (req, res) => handleMcp(s, req, res))
  const api = express.Router()
  app.use('/api/v1', api)
  api.post('/login', limit(8), async (req, res) => {
    const p = z.string().max(72).parse(req.body?.password)
    if (
      Buffer.byteLength(p) > 72 ||
      !(await compare(p, s.one('SELECT password_hash FROM owner')!.password_hash))
    )
      throw new Problem('密码错误', 401)
    res.json(issue(s, 'Android', 'app', 30))
  })
  api.use(auth(s, 'app'))
  api.post('/logout', (_, res) => {
    s.run('UPDATE tokens SET revoked_at=? WHERE id=?', now(), res.locals.token)
    res.json({ ok: true })
  })
  api.get('/tokens', (_, res) =>
    res.json(
      s.all(
        "SELECT id,name,scope,created_at,expires_at,last_used_at FROM tokens WHERE scope='mcp:read' AND revoked_at IS NULL",
      ),
    ),
  )
  api.post('/tokens', limit(8), (req, res) => {
    const v = z
      .object({ name: label, days: z.number().int().min(1).max(3650).default(90) })
      .strict()
      .parse(req.body)
    res.json(issue(s, v.name, 'mcp:read', v.days))
  })
  api.delete('/tokens/:id', (req, res) => {
    s.run("UPDATE tokens SET revoked_at=? WHERE scope='mcp:read' AND id=?", now(), req.params.id)
    res.json({ ok: true })
  })
  api.get('/bootstrap', (_, res) => {
    const settings = s.settings()
    res.json({
      settings,
      current_period: period(localDate(), boundary(settings)),
      ai_enabled: enabled(),
      accounts: s.all('SELECT * FROM accounts'),
      categories: s.all('SELECT * FROM categories'),
      tags: s.all('SELECT * FROM tags'),
      templates: s.all('SELECT * FROM templates').map((t) => ({ ...t, payload: JSON.parse(t.payload) })),
    })
  })
  api.put('/settings', (req, res) => {
    const v = z
      .object({
        payday: z.number().int().min(1).max(31),
        period_mode: z.enum(['calendar', 'salary']),
        large_amount: money,
        image_retention_days: z.union([z.literal(0), z.literal(180)]),
      })
      .parse({ ...s.settings(), ...req.body })
    s.atomic(() => {
      const previous = boundary(s.settings())
      s.run(
        'UPDATE ledgers SET payday=?,period_mode=?,large_amount=?,image_retention_days=?',
        v.payday,
        v.period_mode,
        v.large_amount,
        v.image_retention_days,
      )
      const d = boundary(v)
      if (d !== previous)
        for (const t of s.all("SELECT id,occurred_at FROM transactions WHERE body->>'period_override'=0"))
          s.run(
            "UPDATE transactions SET body=json_set(body,'$.billing_period',?) WHERE id=?",
            period(localDate(t.occurred_at), d),
            t.id,
          )
      if (d !== previous) syncRefundPeriods(s)
      s.audit('settings', v)
    })
    res.json(s.settings())
  })
  for (const table of Object.keys(configs) as (keyof typeof configs)[]) {
    const path = '/' + table
    const mutate: RequestHandler = (req, res) => {
      const key = req.params.id ? label.parse(req.params.id) : id()
      const v = configs[table].parse(req.body)
      const keys = Object.keys(v),
        values = Object.values(v)
      s.atomic(() => {
        const old = s.one('SELECT * FROM ' + table + ' WHERE id=?', key)
        if (req.params.id && !old) throw new Problem('记录不存在', 404)
        if (old && table === 'accounts' && old.kind !== ('kind' in v ? v.kind : undefined))
          throw new Problem('不可改变账户类型')
        if (table === 'categories' && old && old.name !== v.name) {
          for (const row of s.all('SELECT * FROM budgets')) {
            const b = JSON.parse(row.body)
            if (!Object.hasOwn(b.limits, old.name)) continue
            if (Object.hasOwn(b.limits, v.name)) throw new Problem('与预算分项重名')
            for (const entries of [b.limits, b.percentages]) {
              if (!entries || !Object.hasOwn(entries, old.name)) continue
              Object.defineProperty(entries, v.name, { value: entries[old.name], enumerable: true })
              delete entries[old.name]
            }
            b.carry = b.carry?.map((name: string) => (name === old.name ? v.name : name))
            s.run('UPDATE budgets SET body=? WHERE month=?', JSON.stringify(b), row.month)
          }
        }
        if (table === 'tags' && old) {
          s.run('UPDATE pools SET tag=? WHERE tag=?', v.name, old.name)
          for (const [table, column] of [
            ['versions', 'body'],
            ['templates', 'payload'],
          ]) {
            for (const row of s.all('SELECT rowid AS key,' + column + ' AS data FROM ' + table)) {
              const data = JSON.parse(row.data)
              if (!data.tags?.includes(old.name)) continue
              data.tags = data.tags.map((n: string) => (n === old.name ? v.name : n))
              s.run('UPDATE ' + table + ' SET ' + column + '=? WHERE rowid=?', JSON.stringify(data), row.key)
            }
          }
          for (const row of s.all('SELECT body FROM transactions')) {
            const t = JSON.parse(row.body)
            if (t.tags.includes(old.name)) {
              t.tags = t.tags.map((n: string) => (n === old.name ? v.name : n))
              s.run('UPDATE transactions SET body=? WHERE id=?', JSON.stringify(t), t.id)
            }
          }
        }
        if (old)
          s.run(
            'UPDATE ' + table + ' SET ' + keys.map((k) => k + '=?').join(',') + ' WHERE id=?',
            ...values,
            key,
          )
        else
          s.run(
            'INSERT INTO ' +
              table +
              ' (id,' +
              keys.join(',') +
              ') VALUES(?,' +
              keys.map(() => '?').join(',') +
              ')',
            key,
            ...values,
          )
        s.audit(table, { old, key })
      })
      res.json({ id: key, ...v })
    }
    api.get(path, (_, res) => res.json(s.all('SELECT * FROM ' + table)))
    api.post(path, mutate)
    api.put(path + '/:id', mutate)
    api.delete(path + '/:id', (req, res) => {
      const key = label.parse(req.params.id)
      if (['categories', 'accounts'].includes(table)) {
        if (
          (table === 'accounts' && ['bank', 'fund'].includes(key)) ||
          (table === 'categories' &&
            [
              '公积金',
              '其他收入',
              '其他支出',
              '垫付',
              '内部转账',
              '退款',
              '信用还款',
              '房租',
              '工资',
              '餐饮',
              '押金',
              '订阅会员',
            ].includes(key))
        )
          throw new Problem('系统默认项不可删除')
        const col = table === 'categories' ? 'category_id' : 'account_id'
        if (
          s.one(
            `SELECT 1 FROM versions WHERE body->>'${col}'=? OR body->>'salary'->>'fund_account_id'=?`,
            key,
            key,
          ) ||
          s.one(
            `SELECT 1 FROM templates WHERE payload->>'${col}'=? OR payload->>'target_account_id'=?`,
            key,
            key,
          )
        )
          throw new Problem('仍有规则或模板使用该项')
      }
      if (
        table === 'categories' &&
        s.one(
          "SELECT 1 FROM categories c,budgets b,json_each(b.body,'$.limits') j WHERE c.id=? AND j.key IN (c.name,c.id)",
          key,
        )
      )
        throw new Problem('预算仍在使用该分类')
      if (table === 'tags' && s.one('SELECT 1 FROM pools WHERE tag=(SELECT name FROM tags WHERE id=?)', key))
        throw new Problem('专项预算仍在使用该标签')
      if (
        table === 'tags' &&
        s.one(
          "SELECT 1 FROM transactions,json_each(body,'$.tags') WHERE value=(SELECT name FROM tags WHERE id=?)",
          key,
        )
      )
        throw new Problem('标签仍在使用')
      s.run('DELETE FROM ' + table + ' WHERE id=?', key)
      s.audit('delete.' + table, { key })
      res.json({ ok: true })
    })
  }
  api.post('/reports/:name', (req, res) =>
    res.json(report(s, enumKeys(schemas).parse(req.params.name) as Tool, req.body)),
  )
  api.post('/transactions', (req, res) => {
    const key = label.optional().parse(req.body?.client_req_id)
    res.json(
      replay(
        s,
        'transaction',
        key,
        () => {
          const fields = input.parse(req.body)
          const result = create(s, fields, { source: 'manual' })
          if (req.body.template_name) {
            const name = label.parse(req.body.template_name)
            if (fields.related_transaction_id) throw new Problem('关联交易不能存为模板')
            s.run('INSERT INTO templates VALUES(?,?,?)', id(), name, JSON.stringify(fields))
          }
          return { ...result, ...(result.action === 'confirmed' ? posted(s, result.transaction) : {}) }
        },
        req.body,
      ),
    )
  })
  api.get('/advances', (_, res) => {
    const items = s
      .all(
        `SELECT t.body,t.amount-coalesce(sum(c.amount),0) remaining FROM transactions t
      LEFT JOIN transactions c ON c.related_id=t.id AND c.deleted_at IS NULL AND c.status='confirmed'
      WHERE t.type='RECEIVABLE' AND t.related_id IS NULL AND t.deleted_at IS NULL AND t.status='confirmed'
      GROUP BY t.id HAVING remaining>0 ORDER BY t.occurred_at DESC`,
      )
      .map((r) => ({ ...JSON.parse(r.body), remaining: r.remaining }))
    res.json({ items })
  })
  api.get('/transactions', (req, res) => res.json(report(s, 'query_transactions', req.query)))
  api.get('/transactions/:id', (req, res) => res.json(get(s, req.params.id)))
  api.patch('/transactions/:id', (req, res) => {
    res.json(
      replay(
        s,
        'edit:' + req.params.id,
        label.optional().parse(req.body?.client_req_id),
        () => {
          const t = edit(s, req.params.id, req.body)
          rememberMerchant(s, t, req.body.remember_merchant)
          return t
        },
        req.body,
      ),
    )
  })
  api.post('/transactions/:id/undo', (req, res) => {
    res.json(s.atomic(() => undoPosting(s, req.params.id, z.string().length(64).parse(req.body?.revision))))
  })
  api.get('/merchant-rules', (_, res) => res.json(s.all('SELECT * FROM merchant_rules ORDER BY raw')))
  api.post('/merchant-rules/forget', (req, res) => {
    s.run(
      'DELETE FROM merchant_rules WHERE raw=? AND type=?',
      z.string().parse(req.body.raw),
      label.parse(req.body.type),
    )
    s.audit('merchant.forget', { type: req.body.type })
    res.json({ ok: true })
  })
  api.delete('/transactions/:id', (req, res) => {
    s.atomic(() => remove(s, req.params.id))
    res.json({ ok: true })
  })
  api.get('/trash', (_, res) =>
    res.json(
      s
        .all(
          'SELECT body,deleted_at FROM transactions WHERE deleted_at>=?',
          new Date(Date.now() - 30 * 86400000).toISOString(),
        )
        .map((t) => ({ ...JSON.parse(t.body), deleted_at: t.deleted_at })),
    ),
  )
  api.post('/transactions/:id/restore', (req, res) => res.json(s.atomic(() => restore(s, req.params.id))))
  api.post('/transactions/:id/review', (req, res) =>
    res.json(
      replay(
        s,
        'review:' + req.params.id,
        label.optional().parse(req.body?.client_req_id),
        () => {
          const result = review(
            s,
            req.params.id,
            z.enum(['skip', 'merge', 'keep']).parse(req.body.action),
            req.body.changes ?? {},
          )
          if ('transaction' in result || result.status !== 'confirmed') return result
          rememberMerchant(s, result, req.body.changes?.remember_merchant)
          return { ...result, ...posted(s, result) }
        },
        req.body,
      ),
    ),
  )
  api.post('/merges/:id/undo', (req, res) => res.json(s.atomic(() => undoMerge(s, req.params.id))))
  api.post('/batch', (req, res) => {
    const v = z
      .object({
        ids: z.array(label).min(1).max(500),
        action: z.enum(['delete', 'edit']),
        changes: input.pick({ category_id: true, tags: true }).partial().optional(),
      })
      .parse(req.body)
    s.atomic(() => {
      const entries = [...new Set(v.ids)].map((k) => get(s, k))
      if (entries.some((t) => t.status !== 'confirmed')) throw new Problem('仅可批量处理已确认账单')
      if (v.action === 'delete')
        entries.sort((a, b) => Number(!!b.related_transaction_id) - Number(!!a.related_transaction_id))
      for (const t of entries) v.action === 'delete' ? remove(s, t.id) : edit(s, t.id, v.changes ?? {})
    })
    res.json({ ok: true })
  })
  api.post('/rules', (req, res) => res.json(s.atomic(() => setRule(s, rule.parse(req.body)))))
  api.post('/rules/:id/versions', (req, res) =>
    res.json(s.atomic(() => setRule(s, rule.parse(req.body), req.params.id))),
  )
  api.delete('/rules/:id', (req, res) => {
    s.run('UPDATE recurring_rules SET deleted_at=? WHERE id=?', now(), req.params.id)
    s.audit('rule.delete', req.params.id)
    res.json({ ok: true })
  })
  api.get('/pools', (_, res) => res.json(s.all('SELECT * FROM pools ORDER BY start_month DESC')))
  api.post('/pools', (req, res) => {
    const p = z
      .object({ name: label, tag: label, start_month: month, end_month: month, amount: money })
      .parse(req.body)
    if (p.end_month < p.start_month) throw new Problem('结束月份不能早于开始月份')
    const key = id()
    s.atomic(() => {
      s.run('INSERT INTO pools VALUES(?,?,?,?,?,?)', key, p.name, p.tag, p.start_month, p.end_month, p.amount)
      s.run('INSERT OR IGNORE INTO tags VALUES(?,?)', id(), p.tag)
      s.audit('pool', { id: key, ...p })
    })
    res.json({ id: key, ...p })
  })
  api.delete('/pools/:id', (req, res) => {
    s.run('DELETE FROM pools WHERE id=?', req.params.id)
    s.audit('pool.delete', { id: req.params.id })
    res.json({ ok: true })
  })
  api.put('/budgets/:month', (req, res) => {
    const plan = budgetSchema.parse(req.body)
    s.run('INSERT OR REPLACE INTO budgets VALUES(?,?)', month.parse(req.params.month), JSON.stringify(plan))
    res.json(plan)
  })
  api.get('/alerts', (req, res) => {
    const capture = z.uuid().optional().parse(req.query.capture_id)
    res.json(
      capture
        ? s.all('SELECT * FROM alerts WHERE capture_id=? AND seen=0 ORDER BY at DESC LIMIT 100', capture)
        : s.all('SELECT * FROM alerts WHERE seen=0 ORDER BY at DESC LIMIT 100'),
    )
  })
  api.post('/alerts/ack', (req, res) => {
    for (const key of z.array(z.string()).max(100).parse(req.body.keys))
      s.run('UPDATE alerts SET seen=1 WHERE key=?', key)
    res.json({ ok: true })
  })
  api.post(
    '/captures',
    multer({ limits: { fileSize: 16 * 1024 * 1024, files: 1, fields: 2 } }).single('image'),
    async (req, res) => {
      if (!req.file) throw new Problem('请选择截图')
      const v = await upload(s, label.parse(req.body.client_req_id), req.file.buffer)
      res.status(v.state === 'queued' ? 202 : 200).json(v)
    },
  )
  api.get('/captures', (_, res) =>
    res.json(
      s.all(
        'SELECT id,state,created_at,error,attempts,result,thumbnail_at FROM attachments WHERE deleted_at IS NULL ORDER BY created_at DESC LIMIT 100',
      ),
    ),
  )
  api.get('/captures/:id', (req, res) => {
    const v = s.one(
      'SELECT id,state,created_at,error,attempts,result,thumbnail_at FROM attachments WHERE id=? AND deleted_at IS NULL',
      req.params.id,
    )
    if (!v) throw new Problem('截图不存在', 404)
    res.json({ ...v, ai_enabled: enabled() })
  })
  api.get('/captures/:id/image', (req, res) => {
    const { file, thumbnail } = attachment(s, req.params.id)
    res
      .set('X-Image-Variant', thumbnail ? 'thumbnail' : 'original')
      .sendFile(resolve(file), { cacheControl: false })
  })
  api.post('/captures/:id/retry', (req, res) => {
    if (
      !s.run(
        "UPDATE attachments SET state='queued',attempts=0,retry_at=NULL,error=NULL WHERE id=? AND state='failed'",
        req.params.id,
      ).changes
    )
      throw new Problem('仅可重试失败任务')
    s.run('UPDATE alerts SET seen=1 WHERE key=?', 'failed' + req.params.id)
    res.json({ ok: true })
  })
  api.get('/operations', (_, res) =>
    res.json({
      audit: s.all(
        "SELECT at,actor,action,detail FROM audit WHERE actor LIKE 'mcp:%' ORDER BY at DESC LIMIT 50",
      ),
      backup: s.one("SELECT at FROM audit WHERE action='backup' ORDER BY at DESC LIMIT 1") ?? null,
      queue: s.all('SELECT state,count(*) count FROM attachments WHERE deleted_at IS NULL GROUP BY state'),
      recent_calls: s.all('SELECT at,model,tokens,elapsed_ms FROM ai_calls ORDER BY at DESC LIMIT 30'),
      ai: s
        .all(
          "SELECT strftime('%Y-%m',at,'+8 hours') month,sum(tokens) tokens,count(*) requests FROM ai_calls GROUP BY month ORDER BY month DESC",
        )
        .map((row) => {
          const price = Number(process.env.AI_FEN_PER_MILLION)
          const estimated_cost =
            Number.isSafeInteger(price) && price > 0
              ? Number((BigInt(row.tokens) * BigInt(price) + 500000n) / 1000000n)
              : null
          return { ...row, estimated_cost }
        }),
      instances: s.all('SELECT * FROM recurring_instances ORDER BY created_at DESC LIMIT 100'),
    }),
  )
  api.get('/export.json', (_, res) => {
    const tables = [
      'ledgers',
      'accounts',
      'categories',
      'tags',
      'templates',
      'transactions',
      'recurring_rules',
      'versions',
      'recurring_instances',
      'budgets',
      'pools',
      'merchant_rules',
      'attachments',
      'alerts',
      'ai_calls',
      'audit',
    ]
    res.attachment('ledger.json').json({
      schema: 2,
      exported_at: now(),
      unit: 'fen',
      currency: 'CNY',
      timezone: 'Asia/Shanghai',
      ...Object.fromEntries(
        tables.map((t) => [
          t,
          s.all('SELECT * FROM ' + t).map((r) => {
            for (const k of ['body', 'payload', 'detail', 'result']) if (r[k]) r[k] = JSON.parse(r[k])
            return r
          }),
        ]),
      ),
    })
  })
  api.get('/export.csv', (_, res) => {
    const data = s
      .all('SELECT body FROM transactions WHERE deleted_at IS NULL ORDER BY occurred_at')
      .map((r) => JSON.parse(r.body))
    const keys = [
      ...new Set([
        'id',
        'type',
        'amount',
        'currency',
        'occurred_at',
        'billing_period',
        ...data.flatMap((r) => Object.keys(r)),
      ]),
    ]
    res
      .attachment('ledger.csv')
      .type('text/csv')
      .send(
        '\uFEFF' +
          [
            keys.map((k) => (k === 'amount' ? 'amount_fen' : k)).join(','),
            ...data.map((r) => keys.map((k) => csv(r[k])).join(',')),
          ].join('\r\n'),
      )
  })
  app.use((_req, res) => res.status(404).json({ error: '接口不存在' }))
  const error: ErrorRequestHandler = (e, _req, res, _next) => {
    if (e instanceof Problem) res.status(e.status).json({ error: e.message })
    else if (e instanceof z.ZodError)
      res.status(422).json({ error: '请检查字段 ' + e.issues.map((x) => x.path.join('.')).join('、') })
    else if (e instanceof multer.MulterError || e.status === 413)
      res.status(413).json({ error: '文件或请求超出限制' })
    else if (e instanceof SyntaxError) res.status(400).json({ error: 'JSON 格式错误' })
    else if (e.code === 'ERR_SQLITE_ERROR' && /constraint failed/.test(e.message))
      res.status(409).json({ error: '记录已存在或仍被引用' })
    else {
      console.error('请求失败', e.name, e.code)
      res.status(500).json({ error: '请求失败' })
    }
  }
  app.use(error)
  return app
}
