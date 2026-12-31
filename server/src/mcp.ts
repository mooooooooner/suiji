import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js'
import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js'
import type { Request, Response } from 'express'
import { Store, Problem } from './db.js'
import { report, schemas, type Tool } from './reports.js'

const titles: Record<Tool, string> = {
  get_surplus_summary: '月、年或指定区间的现金节余及综合节余。period_key 格式 YYYY-MM 或 YYYY。',
  get_surplus_forecast: '当期预计节余，含未发生固定收支。',
  query_transactions: '筛选交易，返回分页前总笔数和金额。金额参数单位为分。',
  get_category_breakdown: '按分类、大组、平台、标签或商户分析净支出。',
  get_budget_status: '预算消耗、剩余额度和触发中的预警。',
  get_recurring_items: '定期收支、工资条与未来扣费清单。',
  get_account_balances: '账户余额、待收回金额和净资产。',
  get_pending_and_anomalies: '待确认、疑似重复、大额支出及逾期应收。',
  get_monthly_trend: '截至指定月份的多月节余趋势。',
}
const definitions =
  '所有金额为人民币分。只统计已确认且未删除的账单。现金可用节余 = 实际到手现金收入 − 净现金支出（支出减退款）。转账、还款、垫付及收回不计入收支。综合节余 = 现金可用节余 + 公积金入账 − 公积金直接支出。预测节余 = 已实现现金节余 + 剩余固定收入 − 剩余固定支出 − 可选弹性消费估计。未结束的账期会把无重复疑点的待确认定期账单列入剩余固定收支。关联退款可指定冲减原消费月。节余率以实际到手为分母，无收入时为 null。账期以开始月命名，显式归属月份优先。'
const omit = new Set([
  'external_order_no',
  'merchant_order_no',
  'merchant_raw',
  'note',
  'attachment_ids',
  'card_last4',
  'reason',
])
const referenceKeys = new Set([
  'id',
  'account_id',
  'target_account_id',
  'category_id',
  'fund_account_id',
  'rule_id',
  'related_transaction_id',
  'duplicate_of',
])
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i
export function sanitized(value: unknown) {
  return JSON.parse(
    JSON.stringify(value, (k, v) =>
      omit.has(k)
        ? undefined
        : typeof v === 'string' && !(referenceKeys.has(k) && uuid.test(v))
          ? v.replace(/(?:\d[ -]?){8,}\d[Xx]?/g, '[已隐藏]')
          : v,
    ),
  )
}
export async function handleMcp(s: Store, req: Request, res: Response) {
  if (req.method !== 'POST') {
    res.set('Allow', 'POST').sendStatus(405)
    return
  }
  if (req.headers.origin && req.headers.origin !== process.env.PUBLIC_ORIGIN) {
    res.sendStatus(403)
    return
  }
  const server = new McpServer({ name: 'suiji', version: '0.2.0' })
  for (const k of Object.keys(schemas) as Tool[]) {
    server.registerTool(
      k,
      {
        description: titles[k] + ' 所有金额均为人民币分。',
        inputSchema: schemas[k].shape,
        annotations: { readOnlyHint: true },
      },
      async (args: unknown) => {
        try {
          const data = sanitized(report(s, k, args))
          return { content: [{ type: 'text' as const, text: JSON.stringify(data) }], structuredContent: data }
        } catch (e) {
          return {
            content: [{ type: 'text' as const, text: e instanceof Problem ? e.message : '请检查查询参数' }],
            isError: true,
          }
        }
      },
    )
  }
  const resources = {
    'definitions/surplus': () => definitions,
    'schema/categories': () => s.all('SELECT * FROM categories'),
    'settings/ledger': () => ({
      ...s.settings(),
      currency: 'CNY',
      timezone: 'Asia/Shanghai',
      fund_accounts: s.all("SELECT name FROM accounts WHERE kind='fund'"),
    }),
  }
  for (const [name, read] of Object.entries(resources)) {
    server.registerResource(name, 'finance://' + name, { mimeType: 'application/json' }, async (uri) => ({
      contents: [{ uri: uri.href, text: JSON.stringify(sanitized(read())) }],
    }))
  }
  const prompts = {
    monthly_review:
      '用 get_surplus_summary 和 get_category_breakdown 复盘本账期，并检查 get_pending_and_anomalies。',
    yearly_review:
      '用 get_monthly_trend 和 get_recurring_items 分析本年节余率、固定成本和订阅，给出下年预算建议。',
    budget_rescue: '结合 get_budget_status 和 get_surplus_forecast，按剩余天数提出可执行的节流建议。',
  }
  for (const [name, description] of Object.entries(prompts))
    server.registerPrompt(name, { description }, async () => ({
      messages: [
        {
          role: 'user',
          content: { type: 'text', text: definitions + description + '说明账期和待确认数据影响。' },
        },
      ],
    }))
  const transport = new StreamableHTTPServerTransport({
    sessionIdGenerator: undefined,
    enableJsonResponse: true,
  })
  res.on('close', () => {
    void server.close()
  })
  await server.connect(transport)
  await transport.handleRequest(req, res, req.body)
}
