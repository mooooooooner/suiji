import test from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, rmSync, readFileSync, mkdirSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { extract } from 'tar'
import sharp from 'sharp'
import { Store } from '../src/db.js'
import { input, create, get, review, remove, restore, undoMerge } from '../src/ledger.js'
import { setRule, rule, tick, shift } from '../src/recurring.js'
import { report, monitor, budgetSchema } from '../src/reports.js'
import { processNext, upload } from '../src/captures.js'
import { snapshot } from '../src/backup.js'
import { buildApp } from '../src/api.js'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js'
import { once } from 'node:events'
import { localDate, period, start } from '../src/time.js'

const password = 'test-only-Owner'
function setup(t: any) {
  const dir = mkdtempSync(join(tmpdir(), 'suiji-'))
  const s = new Store(dir, password)
  t.after(() => {
    s.db.close()
    rmSync(dir, { recursive: true, force: true })
  })
  return s
}
const entry = {
  type: 'EXPENSE',
  account_id: 'bank',
  category_id: '餐饮',
  merchant: '午餐',
  amount: 3000,
  occurred_at: '2026-04-12T13:00:00+08:00',
}
const add = (s: Store, changes = {}) =>
  s.atomic(() => create(s, input.parse({ ...entry, ...changes }), { source: 'manual' }))
const summary = (s: Store, key = '2026-04', changes = {}) =>
  report(s, 'get_surplus_summary', { period_key: key, ...changes })

test('模拟工资、公积金、房租、信用消费、还款、订阅、退款、押金与公积金提取', (t) => {
  const s = setup(t)
  s.run("INSERT INTO accounts(id,name,kind,opening) VALUES('credit','花呗','credit',0)")
  const base = { account_id: 'bank', mode: 'auto_post', start_date: '2026-04-10' }
  setRule(
    s,
    rule.parse({
      ...base,
      name: '公司',
      category_id: '工资',
      kind: 'salary',
      salary: {
        earnings: { 基本: 1500000, 奖金: 50000 },
        deductions: { 个税: 100000, 社保: 150000 },
        personal_fund: 100000,
        employer_fund: 100000,
      },
    }),
  )
  setRule(
    s,
    rule.parse({
      ...base,
      name: '房租',
      category_id: '房租',
      kind: 'expense',
      amount: 600001,
      interval: 3,
      amortize_months: 3,
    }),
  )
  setRule(
    s,
    rule.parse({ ...base, name: '视频', category_id: '订阅会员', kind: 'subscription', amount: 2500 }),
  )
  assert.equal(tick(s, '2026-05-09'), 3)
  assert.equal(tick(s, '2026-05-09'), 0)
  const old = add(s, { account_id: 'credit', amount: 5000 }).transaction
  add(s, { type: 'REPAYMENT', target_account_id: 'credit', amount: 5000 })
  add(s, { type: 'REFUND', related_transaction_id: old.id, amount: 1000 })
  assert.throws(() => add(s, { type: 'REFUND', related_transaction_id: old.id, amount: 4001 }), /超过/)
  add(s, { type: 'TRANSFER', account_id: 'fund', target_account_id: 'bank', amount: 50000 })
  add(s, { type: 'EXPENSE', account_id: 'fund', amount: 10000 })
  const deposit = add(s, { type: 'RECEIVABLE', category_id: '押金', amount: 200000 }).transaction
  add(s, { type: 'RECEIVABLE', related_transaction_id: deposit.id, amount: 100000 })
  add(s)
  const v = summary(s)
  assert.equal(v.cash_income, 1200000)
  assert.equal(v.net_expense, 609501)
  assert.equal(v.cash_surplus, 590499)
  assert.equal(v.comprehensive_surplus, 780499)
  const balances = report(s, 'get_account_balances', {})
  assert.equal(balances.receivable, 100000)
  assert.equal(balances.net_assets, v.comprehensive_surplus)
  assert.equal(balances.accounts.find((a: any) => a.id === 'credit').balance, 0)
  const months = ['04', '05', '06'].map((m) => summary(s, '2026-' + m, { amortized: true }).net_expense)
  assert.deepEqual(months, [209501, 200000, 200000])
  assert.equal(summary(s, '2026').cash_surplus, 590499)
})
test('上海时区、跨年账期、闰月末、手工归属和节假日', (t) => {
  const s = setup(t)
  assert.equal(localDate('2026-12-31T16:00:00Z'), '2027-01-01')
  assert.equal(period('2027-01-09', 10), '2026-12')
  assert.equal(start('2024-02', 31), '2024-02-29')
  assert.equal(shift('2026-01-01', 'earlier'), '2025-12-31')
  assert.equal(shift('2026-01-01', 'later', { '2026-01-02': true }), '2026-01-02')
  add(s, { occurred_at: '2026-05-09T23:59:00+08:00' })
  add(s, { billing_period: '2026-05', amount: 800 })
  assert.equal(summary(s).net_expense, 3000)
  assert.equal(summary(s, '2026-05', { period_mode: 'calendar' }).net_expense, 3800)
  assert.equal(summary(s, '2026-05').net_expense, 800)
})
test('精确合并、同平台连续消费放行、跨平台待确认、人工裁决、撤销及回收站', (t) => {
  const s = setup(t)
  const a = add(s, { external_order_no: 'ab cd1234', platform: '微信' }).transaction
  const dup = add(s, { external_order_no: 'ABCD1234', platform: '微信', note: '补全' })
  assert.equal(dup.action, 'merged')
  assert.equal(get(s, a.id).note, '补全')
  assert.equal(add(s, { external_order_no: 'ABCD1235', platform: '微信' }).action, 'confirmed')
  const fuzzy = add(s, { external_order_no: 'ABCD1236', platform: '银行' })
  assert.equal(fuzzy.action, 'pending_review')
  assert.equal(summary(s).net_expense, 6000)
  const merge: any = review(s, fuzzy.transaction.id, 'merge', {})
  undoMerge(s, merge.undo_id)
  review(s, fuzzy.transaction.id, 'keep', {})
  assert.equal(summary(s).net_expense, 9000)
  remove(s, a.id)
  assert.equal(summary(s).net_expense, 6000)
  restore(s, a.id)
  assert.equal(summary(s).net_expense, 9000)
})
test('截图幂等、跨年时间推断、非账单和强制还款校验', async (t) => {
  const s = setup(t)
  const png = await sharp({ create: { width: 300, height: 500, channels: 3, background: 'white' } })
    .png()
    .toBuffer()
  const v = await upload(s, '1', png)
  assert.deepEqual(await upload(s, '1', png), v)
  assert.equal((await upload(s, '2', png)).state, 'duplicate_image')
  s.run("UPDATE attachments SET created_at='2026-01-01T14:00:00Z'")
  const item = {
    type: 'EXPENSE',
    amount: '9.90',
    original_amount: null,
    discount_amount: null,
    currency: 'CNY',
    occurred_at: '12-30 13:20:00',
    merchant_raw: '咖啡',
    suggested_category: '餐饮',
    platform: '微信',
    payment_method_hint: '银行卡',
    card_last4: null,
    external_order_no: null,
    merchant_order_no: null,
    is_refund: false,
    confidence: 0.94,
    reason: null,
  }
  await processNext(s, async () => ({
    is_financial_document: true,
    items: [item, { ...item, merchant_raw: '花呗还款' }, { ...item, amount: 60000 }],
  }))
  assert.equal(summary(s, '2025-12').net_expense, 990)
  assert.equal(summary(s).meta.pending_review_count, 2)
  assert.equal(s.one("SELECT status FROM transactions WHERE type='REPAYMENT'")?.status, 'pending_review')
  s.run("UPDATE attachments SET state='queued'")
  await processNext(s, async () => ({ is_financial_document: false, items: [] }))
  assert.equal(s.one('SELECT error FROM attachments')!.error, '未识别到账单信息')
})
test('备份恢复后账务和原图一致', async (t) => {
  const s = setup(t)
  add(s)
  const png = await sharp({ create: { width: 10, height: 10, channels: 3, background: 'red' } })
    .png()
    .toBuffer()
  const v = await upload(s, '3', png)
  const file = await snapshot(s),
    dest = join(s.dir, 'restored')
  mkdirSync(dest)
  await extract({ cwd: dest, file: join(s.dir, 'backups', file) })
  const copy = new Store(dest)
  assert.equal(summary(copy).net_expense, 3000)
  assert.deepEqual(readFileSync(join(dest, 'images', v.capture_id)), png)
  copy.db.close()
})
test('App 鉴权、幂等、导出、9 个 MCP 工具、权限隔离和吊销', async (t) => {
  const s = setup(t)
  const server = buildApp(s).listen(0, '127.0.0.1')
  await once(server, 'listening')
  t.after(() => server.close())
  const origin = 'http://127.0.0.1:' + (server.address() as any).port
  const call = (path: string, token = '', body?: unknown, method = body ? 'POST' : 'GET') =>
    fetch(origin + path, {
      method,
      headers: { 'content-type': 'application/json', authorization: 'Bearer ' + token },
      body: JSON.stringify(body),
    })
  const api = '/api/v1'
  assert.equal((await call(api + '/bootstrap')).status, 401)
  const session: any = await (await call(api + '/login', '', { password })).json()
  const app = session.token
  assert.ok(app)
  for (let n = 0; n < 2; n++)
    assert.equal(
      (
        await call(api + '/transactions', app, {
          ...entry,
          external_order_no: 'SECRET123',
          client_req_id: 'abc',
        })
      ).status,
      200,
    )
  assert.equal(((await (await call(api + '/export.json', app)).json()) as any).transactions.length, 1)
  assert.match(await (await call(api + '/export.csv', app)).text(), /amount_fen/)
  const token: any = await (await call(api + '/tokens', app, { name: 'review' })).json()
  assert.equal((await call(api + '/bootstrap', token.token)).status, 401)
  assert.equal((await call('/mcp', app, {})).status, 401)
  const client = new Client({ name: 'test', version: '1' })
  await client.connect(
    new StreamableHTTPClientTransport(new URL(origin + '/mcp'), {
      requestInit: { headers: { Authorization: 'Bearer ' + token.token } },
    }),
  )
  const { tools } = await client.listTools()
  assert.equal(tools.length, 9)
  for (const tool of tools) {
    const r = await client.callTool({
      name: tool.name,
      arguments: tool.name === 'get_surplus_summary' ? { period_key: '2026-04' } : {},
    })
    assert.ok(!r.isError, tool.name + JSON.stringify(r.content))
    assert.ok(r.structuredContent?.meta)
    assert.ok(!JSON.stringify(r).includes('SECRET123'))
    if (tool.name === 'get_surplus_summary') assert.equal(r.structuredContent?.cash_surplus, -3000)
  }
  assert.equal((await client.listResources()).resources.length, 3)
  assert.equal((await client.listPrompts()).prompts.length, 3)
  await client.close()
  await call(api + '/tokens/' + token.id, app, undefined, 'DELETE')
  assert.equal((await call('/mcp', token.token, {})).status, 401)
  monitor(s)
})

test('跨期押金核销、退款冲回原分类预算、自动版本及预测', async (t) => {
  const s = setup(t)
  const d = add(s, { type: 'RECEIVABLE', category_id: '押金', amount: 99999 }).transaction
  add(s, {
    type: 'RECEIVABLE',
    category_id: '回款',
    amount: 999,
    related_transaction_id: d.id,
    occurred_at: '2026-08-01T12:00:00Z',
  })
  const server = buildApp(s).listen(0, '127.0.0.1')
  await once(server, 'listening')
  t.after(() => server.close())
  const base = 'http://127.0.0.1:' + (server.address() as any).port + '/api/v1/'
  const { token }: any = await (
    await fetch(base + 'login', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ password }),
    })
  ).json()
  const headers = { 'content-type': 'application/json', authorization: 'Bearer ' + token }
  const { items }: any = await (await fetch(base + 'advances', { headers })).json()
  assert.equal(items[0].remaining, 99000)
  const expense = add(s, { amount: 9000 }).transaction
  add(s, { type: 'REFUND', category_id: '退款', amount: 2000, related_transaction_id: expense.id })
  const plan = { income: 20000, percentages: { 餐饮: 50, 储蓄: 50 } }
  const res = await fetch(base + 'budgets/2026-04', { headers, method: 'PUT', body: JSON.stringify(plan) })
  assert.equal(res.status, 200)
  const budget = report(s, 'get_budget_status', { month: '2026-04' }, '2026-04-15')
  assert.equal(budget.target, 10000)
  assert.equal(budget.items[1].used, 7000)
  assert.deepEqual(budget.items[1].warnings, ['70%', '支出过快'])
  const rent = {
    name: '房租',
    kind: 'expense',
    category_id: '房租',
    amount: 100000,
    account_id: 'bank',
    start_date: '2026-04-20',
    mode: 'auto_post',
  }
  const old = setRule(s, rule.parse(rent))
  assert.equal(report(s, 'get_surplus_forecast', { month: '2026-04' }, '2026-04-15').forecast, -107000)
  tick(s, '2026-04-20')
  setRule(s, rule.parse({ ...rent, amount: 120000, start_date: '2026-05-20' }), old.id)
  tick(s, '2026-05-20')
  assert.equal(summary(s).net_expense, 107000)
  assert.equal(summary(s, '2026-05').net_expense, 120000)
})

test('混合截图逐笔校验、数据库重开后补跑及独立保留', async (t) => {
  const s = setup(t)
  const png = await sharp({ create: { width: 300, height: 500, channels: 3, background: '#657' } })
    .png()
    .toBuffer()
  await upload(s, 'phone-1', png)
  const worker = new Store(s.dir)
  const item = {
    type: 'EXPENSE',
    amount: '11.13',
    original_amount: null,
    discount_amount: null,
    currency: 'CNY',
    occurred_at: '2026-04-22 13:20:00',
    merchant_raw: '咖啡',
    suggested_category: '餐饮',
    platform: '微信',
    payment_method_hint: '银行卡',
    card_last4: null,
    external_order_no: null,
    merchant_order_no: null,
    is_refund: false,
    confidence: 0.94,
    reason: null,
  }
  await processNext(worker, async () => ({
    is_financial_document: true,
    items: [{ ...item, amount: '-10' }, item, { ...item, confidence: 0.5 }],
  }))
  worker.db.close()
  const result = JSON.parse(s.one('SELECT result FROM attachments')!.result)
  assert.deepEqual(
    result.map((v: any) => v.action),
    ['invalid', 'confirmed', 'pending_review'],
  )
  assert.equal(summary(s).net_expense, 1113)
  review(s, result[2].id, 'keep', {})
  assert.equal(summary(s).net_expense, 2226)
})

test('HTTP multipart → 持久队列 → OpenAI 兼容接口 → 确认入账及重复拦截', async (t) => {
  const { createServer } = await import('node:http')
  const s = setup(t)
  let calls = 0,
    request: any
  const model = createServer(async (req, res) => {
    let raw = ''
    for await (const chunk of req) raw += chunk
    request = JSON.parse(raw)
    calls++
    const doc = {
      is_financial_document: true,
      items: [
        {
          type: 'EXPENSE',
          amount: '10.01',
          original_amount: 12,
          discount_amount: '1.99',
          currency: 'CNY',
          occurred_at: '2026-04-12 13:02:45',
          merchant_raw: '豆浆铺',
          suggested_category: '餐饮',
          platform: '微信',
          payment_method_hint: '银行卡',
          card_last4: null,
          external_order_no: 'ORDER2026041201',
          merchant_order_no: null,
          is_refund: false,
          confidence: 0.98,
          reason: null,
        },
      ],
    }
    res.setHeader('Content-Type', 'application/json')
    res.end(
      JSON.stringify({
        usage: { total_tokens: 65 },
        choices: [{ message: { content: JSON.stringify(doc) } }],
      }),
    )
  }).listen(0, '127.0.0.1')
  await once(model, 'listening')
  const previous = {
    BASE_URL: process.env.BASE_URL,
    API_KEY: process.env.API_KEY,
    MODEL_NAME: process.env.MODEL_NAME,
  }
  process.env.BASE_URL = 'http://127.0.0.1:' + (model.address() as any).port + '/v1'
  process.env.MODEL_NAME = 'test'
  delete process.env.API_KEY
  t.after(() => {
    model.close()
    for (const [k, v] of Object.entries(previous))
      if (v === undefined) delete process.env[k]
      else process.env[k] = v
  })
  const api = buildApp(s).listen(0, '127.0.0.1')
  await once(api, 'listening')
  t.after(() => api.close())
  const base = 'http://127.0.0.1:' + (api.address() as any).port + '/api/v1/'
  const { token }: any = await (
    await fetch(base + 'login', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ password }),
    })
  ).json()
  const png = await sharp({ create: { width: 200, height: 400, channels: 3, background: '#462' } })
    .png()
    .toBuffer()
  const send = (id: string) => {
    const f = new FormData()
    f.set('client_req_id', id)
    f.set('image', new Blob([png], { type: 'image/png' }), 'bill.png')
    return fetch(base + 'captures', {
      method: 'POST',
      body: f,
      headers: { authorization: 'Bearer ' + token },
    })
  }
  const first = await send('first')
  assert.equal(first.status, 202)
  const { capture_id }: any = await first.json()
  assert.equal((await fetch(base + 'captures/' + capture_id + '/image')).status, 401)
  assert.equal((await send('second')).status, 200)
  assert.ok(await processNext(s))
  assert.equal(calls, 1)
  assert.match(request.messages[0].content[1].image_url.url, /^data:image\/jpeg;base64,/)
  assert.equal(summary(s).net_expense, 1001)
  assert.equal(summary(s).discounts, 199)
  assert.equal(s.one('SELECT tokens FROM ai_calls')!.tokens, 65)
  assert.equal(await processNext(s), false)
})

test('简记工资按两笔实际到账入账，调薪可从工资条切换，不回写旧账期', (t) => {
  const s = setup(t)
  const base = { name: '工资', category_id: '工资', kind: 'salary', account_id: 'bank', mode: 'auto_post' }
  const old = {
    earnings: { 基本: 950000 },
    deductions: { 个税: 50000 },
    personal_fund: 50000,
    employer_fund: 30000,
  }
  const first = setRule(s, rule.parse({ ...base, start_date: '2026-03-10', salary: old }))
  const simple = { take_home: 890012, fund_total: 72123 }
  setRule(s, rule.parse({ ...base, start_date: '2026-04-10', salary: simple }), first.id)
  setRule(s, rule.parse({ ...base, start_date: '2026-05-10', salary: { take_home: 880000 } }), first.id)
  assert.equal(tick(s, '2026-05-10'), 3)
  assert.equal(tick(s, '2026-05-10'), 0)
  assert.equal(summary(s, '2026-03').cash_income, 850000)
  assert.equal(summary(s, '2026-03').fund_income, 80000)
  const april = summary(s)
  assert.equal(april.cash_income, simple.take_home)
  assert.equal(april.cash_surplus, simple.take_home)
  assert.equal(april.fund_income, simple.fund_total)
  assert.equal(april.comprehensive_surplus, simple.take_home + simple.fund_total)
  assert.equal(report(s, 'query_transactions', { period_key: '2026-04' }).total, 2)
  assert.equal(report(s, 'query_transactions', { period_key: '2026-05' }).total, 1)
  assert.equal(summary(s, '2026-05').fund_income, 0)
  for (const salary of [{ ...old, ...simple }, { ...simple, fund_total: -1 }, { take_home: 0 }])
    assert.throws(() => rule.parse({ ...base, start_date: '2026-05-10', salary }))
})

test('简记允许不设储蓄目标和零公积金，金额上限与正数约束仍生效', (t) => {
  const s = setup(t)
  const base = {
    name: '工资',
    category_id: '工资',
    kind: 'salary',
    account_id: 'bank',
    start_date: '2026-06-10',
  }
  setRule(s, rule.parse({ ...base, salary: { take_home: 100000, fund_total: 0 } }))
  assert.equal(tick(s, '2026-06-10'), 1)
  const { pending } = report(s, 'get_pending_and_anomalies', { month: '2026-06' })
  assert.equal(pending.length, 1)
  assert.equal(pending[0].amount, 100000)
  assert.equal(summary(s, '2026-06').cash_income, 0)
  assert.equal(budgetSchema.parse({ total: 100000, target: 0 }).target, 0)
  assert.throws(() => budgetSchema.parse({ total: 0 }))
  assert.throws(() => rule.parse({ ...base, salary: { take_home: 1000, fund_total: 1_000_000_000_001 } }))
})
