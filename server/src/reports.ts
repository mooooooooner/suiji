import { z } from 'zod'
import { Store, now, Problem } from './db.js'
import { type Entry, label, nonnegativeMoney, money, types } from './ledger.js'
import {
  addDays,
  addMonths,
  boundary,
  day,
  daysBetween,
  localDate,
  month,
  period,
  start,
  utc,
} from './time.js'
import { alert, rules, upcoming } from './recurring.js'

const mode = z.enum(['salary', 'calendar'])
const common = {
  period_mode: mode.optional(),
  amortized: z.boolean().default(false),
  exclude_non_recurring: z.boolean().default(false),
}
const key = z.string().regex(/^20\d\d(-(0[1-9]|1[0-2]))?$/)
const range = { period_key: key.optional(), start_date: day.optional(), end_date: day.optional(), ...common }
export const schemas = {
  get_surplus_summary: z.object({ ...range, period_type: z.enum(['month', 'year', 'range']).optional() }),
  get_surplus_forecast: z.object({
    month: month.optional(),
    include_elastic_projection: z.boolean().default(false),
    period_mode: mode.optional(),
  }),
  query_transactions: z.object({
    ...range,
    types: z.array(types).optional(),
    categories: z.array(label).optional(),
    tags: z.array(label).optional(),
    merchant_keyword: label.optional(),
    search: z.string().trim().min(1).max(160).optional(),
    spend_group: label.optional(),
    spend_merchant: z.string().max(160).optional(),
    net_only: z.boolean().default(false),
    accounting_date: day.optional(),
    platform: label.optional(),
    account_id: label.optional(),
    source: label.optional(),
    min_amount: money.optional(),
    max_amount: money.optional(),
    status: z.enum(['pending_review', 'confirmed', 'duplicate_ignored', 'all']).default('confirmed'),
    sort: z.enum(['newest', 'oldest', 'amount']).default('newest'),
    limit: z.number().int().min(1).max(200).default(50),
    offset: z.number().int().min(0).default(0),
  }),
  get_category_breakdown: z.object({
    ...range,
    group_by: z.enum(['group', 'category', 'platform', 'tag', 'merchant']).default('category'),
    compare_prev: z.boolean().default(true),
    top_n: z.number().int().min(1).max(100).default(20),
  }),
  get_budget_status: z.object({ month: month.optional(), period_mode: mode.optional() }),
  get_recurring_items: z.object({
    kind: z
      .enum(['all', 'income', 'expense', 'salary', 'housing_fund', 'subscription', 'deposit', 'repayment'])
      .default('all'),
    include_upcoming_days: z.number().int().min(0).max(366).default(30),
  }),
  get_account_balances: z.object({ include_hidden: z.boolean().default(false) }),
  get_pending_and_anomalies: z.object({ month: month.optional(), period_mode: mode.optional() }),
  get_monthly_trend: z.object({
    ...common,
    months: z.number().int().min(1).max(60).default(12),
    month: month.optional(),
  }),
}
export type Tool = keyof typeof schemas
export const budgetSchema = z
  .object({
    total: money.optional(),
    target: nonnegativeMoney.default(0),
    income: money.optional(),
    limits: z.record(label, money).default({}),
    carry: z.array(label).max(100).default([]),
    percentages: z.record(label, z.number().int().min(0).max(100)).optional(),
  })
  .transform((b) => {
    if (b.percentages) {
      if (!b.income || Object.values(b.percentages).reduce((a, n) => a + n, 0) !== 100)
        throw new Problem('请填写收入并确保分配比例之和为 100%')
      for (const [name, pct] of Object.entries(b.percentages)) {
        const n = Math.floor((b.income * pct) / 100)
        if (name === '储蓄') b.target = n
        else b.limits[name] = n
      }
    }
    if (b.carry.some((n) => !Object.hasOwn(b.limits, n))) throw new Problem('请给结转项目设置预算')
    if (Object.hasOwn(b.limits, '总预算')) throw new Problem('分项不能取名为总预算')
    const total = b.total ?? (b.income ?? 0) - b.target
    if (total <= 0) throw new Problem('请设置正数总预算')
    return { ...b, total }
  })
const ratio = (a: number, b: number) => (b ? Math.round((a / b) * 1e6) / 1e6 : null)
const sum = <T>(rows: T[], fn: (x: T) => number) => rows.reduce((n, x) => n + fn(x), 0)
type Row = Entry & { group: string; category: string; value: number; fund: boolean; month: string }
const spend = (r: Row) => (r.fund ? 0 : r.type === 'EXPENSE' ? r.value : r.type === 'REFUND' ? -r.value : 0)
const income = (r: Row) => (r.type === 'INCOME' && !r.fund ? r.value : 0)
function totals(rows: Row[]) {
  const cash_income = sum(rows, income),
    net_expense = sum(rows, spend),
    cash_surplus = cash_income - net_expense
  const fund_income = sum(rows, (r) => (r.fund && r.type === 'INCOME' ? r.value : 0))
  const fund_payment = sum(rows, (r) =>
    r.fund ? (r.type === 'EXPENSE' ? r.value : r.type === 'REFUND' ? -r.value : 0) : 0,
  )
  const income_by_category: Record<string, number> = Object.create(null)
  for (const r of rows)
    if (income(r)) income_by_category[r.category] = (income_by_category[r.category] ?? 0) + income(r)
  return {
    cash_income,
    net_expense,
    cash_surplus,
    surplus_rate: ratio(cash_surplus, cash_income),
    fund_income,
    fund_payment,
    comprehensive_surplus: cash_surplus + fund_income - fund_payment,
    fund_withdrawals: sum(rows, (r) => (r.fund && r.type === 'TRANSFER' ? r.value : 0)),
    refunds: sum(rows, (r) => (r.type === 'REFUND' && !r.fund ? r.value : 0)),
    discounts: sum(rows, (r) => r.discount_amount ?? 0),
    income_by_category,
    rigid_ratio: ratio(
      sum(rows, (r) => (r.group === '刚需固定' ? spend(r) : 0)),
      cash_income,
    ),
  }
}
function balances(s: Store, include_hidden: boolean) {
  const accounts = s.all('SELECT * FROM accounts')
  const deltas = s.all(`SELECT account_id,sum(change) delta FROM (
    SELECT account_id,CASE WHEN type IN ('INCOME','REFUND') OR (type='RECEIVABLE' AND related_id IS NOT NULL) THEN amount ELSE -amount END change FROM transactions WHERE deleted_at IS NULL AND status='confirmed'
    UNION ALL SELECT target_account_id,amount FROM transactions WHERE deleted_at IS NULL AND status='confirmed' AND target_account_id IS NOT NULL
    ) GROUP BY account_id`)
  const values = accounts.map((a) => ({
    ...a,
    balance: a.opening + (deltas.find((d) => d.account_id === a.id)?.delta ?? 0),
  }))
  const receivable =
    s.one(
      "SELECT sum(CASE WHEN related_id IS NULL THEN amount ELSE -amount END) v FROM transactions WHERE type='RECEIVABLE' AND status='confirmed' AND deleted_at IS NULL",
    )!.v ?? 0
  return {
    accounts: values.filter((v: any) => include_hidden || !v.hidden),
    receivable,
    net_assets: sum(values, (v) => v.balance) + receivable,
  }
}
export function report(s: Store, name: Tool, raw: unknown, today = localDate()): any {
  const a: Record<string, any> = schemas[name].parse(raw)
  const settings = s.settings(),
    mode = a.period_mode ?? settings.period_mode,
    d = boundary(settings, mode)
  const current = period(today, d),
    k: string = a.period_key ?? a.month ?? (a.period_type === 'year' ? current.slice(0, 4) : current),
    year = k.length === 4
  if ((a.period_type === 'month' && year) || (a.period_type === 'year' && !year))
    throw new Problem('账期格式与类型不匹配')
  const first = year ? k + '-01' : k,
    last = year ? k + '-12' : k
  const from = start(first, d),
    to = addDays(start(addMonths(last, 1), d), -1)
  const meta = {
    currency: 'CNY',
    unit: 'fen',
    period_mode: mode,
    period_start_day: d,
    period_key: k,
    start_date: from,
    end_date: to,
    amortization_mode: a.amortized ? 'amortized' : 'cash',
    timezone: 'Asia/Shanghai',
    exclude_non_recurring: !!a.exclude_non_recurring,
    pending_review_count: s.one(
      "SELECT count(*) n FROM transactions WHERE status='pending_review' AND deleted_at IS NULL",
    )!.n,
    data_freshness_at: now(),
  }
  if (name === 'query_transactions' && !a.period_key)
    Object.assign(meta, { period_key: null, start_date: a.start_date ?? null, end_date: a.end_date ?? null })
  if (name === 'get_monthly_trend') meta.start_date = start(addMonths(k, 1 - a.months), d)
  const result = (data: object) => ({ meta, ...data })
  if (name === 'get_account_balances') return result(balances(s, a.include_hidden))
  if (name === 'get_recurring_items') {
    const match = (r: { kind: string }) => a.kind === 'all' || a.kind === r.kind
    return result({
      items: rules(s)
        .filter((r) => !r.next && match(r))
        .map((r) => ({
          ...r,
          monthly_cost: Math.round(
            r.unit === 'month' ? r.amount / r.interval : (r.amount * 365) / 12 / r.interval,
          ),
        })),
      upcoming: upcoming(s, today, addDays(today, a.include_upcoming_days))
        .filter((x) => match(x.r))
        .map((x) => ({ id: x.r.id, name: x.r.name, due: x.due, amount: x.r.amount })),
    })
  }
  const categories = new Map(s.all('SELECT * FROM categories').map((c) => [c.id, c]))
  const refunds = new Map<string, Entry>()
  if (
    [
      'get_budget_status',
      'get_category_breakdown',
      'get_surplus_summary',
      'get_surplus_forecast',
      'get_monthly_trend',
      'query_transactions',
      'get_pending_and_anomalies',
    ].includes(name)
  ) {
    for (const row of s.all(
      "SELECT DISTINCT original.body FROM transactions f JOIN transactions original ON f.related_id=original.id WHERE f.type='REFUND' AND f.deleted_at IS NULL",
    )) {
      const original: Entry = JSON.parse(row.body)
      refunds.set(original.id, original)
    }
  }
  const funds = new Set(s.all("SELECT id FROM accounts WHERE kind='fund'").map((x) => x.id))
  function read(lo: string, hi: string, all = false, pending = false): Row[] {
    const low = a.amortized ? addMonths(lo, -119) : lo
    const indexedPeriod = mode === settings.period_mode
    const data = pending
      ? s.all(
          "SELECT body FROM transactions WHERE status='pending_review' AND deleted_at IS NULL AND body->>'source'='recurring'",
        )
      : all && !a.period_key
        ? s.all('SELECT body FROM transactions WHERE deleted_at IS NULL ORDER BY occurred_at DESC')
        : indexedPeriod
          ? s.all(
              `SELECT body FROM transactions WHERE billing_period BETWEEN ? AND ? AND deleted_at IS NULL
                ${all ? 'ORDER BY occurred_at DESC' : "AND status='confirmed'"}`,
              low,
              hi,
            )
          : s.all(
              `SELECT body FROM transactions WHERE ${all ? '1' : "status='confirmed'"} AND deleted_at IS NULL AND
        ((occurred_at>=? AND occurred_at<?) OR billing_period BETWEEN ? AND ? OR (type='REFUND' AND body->>'refund_to_origin'=1)) ORDER BY occurred_at DESC`,
              utc(start(low, d)),
              utc(start(addMonths(hi, 1), d)),
              low,
              hi,
            )
    const rows: Row[] = []
    for (const item of data) {
      const r: Entry = JSON.parse(item.body)
      // 退款保留到账时间和账户，预算及分类沿用原支出。
      const original =
        r.type === 'REFUND' && r.related_transaction_id ? refunds.get(r.related_transaction_id) : undefined
      if (original) {
        r.category_id = name === 'query_transactions' ? r.category_id : original.category_id
        r.tags = name === 'query_transactions' ? r.tags : original.tags
        r.is_exclude_from_budget ||= original.is_exclude_from_budget
        r.is_non_recurring ||= original.is_non_recurring
      }
      if (a.exclude_non_recurring && r.is_non_recurring) continue
      const date = !indexedPeriod || a.start_date || a.end_date ? localDate(r.occurred_at) : ''
      if ((a.start_date && date < a.start_date) || (a.end_date && date > a.end_date)) continue
      const base =
        indexedPeriod || r.period_override
          ? r.billing_period
          : r.refund_to_origin && original
            ? original.period_override
              ? original.billing_period
              : period(localDate(original.occurred_at), d)
            : period(date, d)
      const months = a.amortized && (!all || a.period_key) ? r.amortize_months : 1
      for (let i = 0; i < months; i++) {
        const m = i ? addMonths(base, i) : base
        if ((!all || a.period_key) && (m < lo || m > hi)) continue
        if (a.accounting_date && accountingDate(r.occurred_at, m) !== a.accounting_date) continue
        const cat = categories.get(r.category_id)!
        if (months === 1) {
          // JSON.parse 已创建独立对象，普通账单无需再展开复制一次。
          const row = r as Row
          row.category = cat.name
          row.group = cat.group_name
          row.month = m
          row.fund = funds.has(r.account_id)
          row.value = r.amount
          rows.push(row)
          continue
        }
        rows.push({
          ...r,
          category: cat.name,
          group: cat.group_name,
          month: m,
          fund: funds.has(r.account_id),
          value: Math.floor(r.amount / months) + (i < r.amount % months ? 1 : 0),
        })
      }
    }
    return rows
  }
  const anchors = new Map<string, [string, string]>()
  function accountingDate(iso: string, month: string) {
    const date = iso.endsWith('Z') && iso.slice(11, 13) < '16' ? iso.slice(0, 10) : localDate(iso)
    let bounds = anchors.get(month)
    if (!bounds) {
      bounds = [start(month, d), start(addMonths(month, 1), d)]
      anchors.set(month, bounds)
    }
    return date >= bounds[0] && date < bounds[1] ? date : bounds[0]
  }
  if (name === 'query_transactions') {
    const rows = read(first, last, true).filter(
      (r) =>
        (a.status === 'all' || a.status === r.status) &&
        (!a.types || a.types.includes(r.type)) &&
        (!a.net_only || spend(r) !== 0) &&
        (!a.search ||
          [r.merchant, r.category, r.note, ...r.tags].some((v) =>
            v.toLowerCase().includes(a.search.toLowerCase()),
          )) &&
        (!a.spend_group ||
          categories.get(refunds.get(r.related_transaction_id ?? '')?.category_id ?? r.category_id)
            ?.group_name === a.spend_group) &&
        (a.spend_merchant === undefined || (r.merchant || '未填写') === a.spend_merchant) &&
        (!a.categories ||
          a.categories.includes(refunds.get(r.related_transaction_id ?? '')?.category_id) ||
          a.categories.includes(
            categories.get(refunds.get(r.related_transaction_id ?? '')?.category_id)?.name,
          ) ||
          a.categories.includes(r.category_id) ||
          a.categories.includes(r.category)) &&
        (!a.tags || a.tags.every((v: string) => r.tags.includes(v))) &&
        (!a.platform || r.platform === a.platform) &&
        (!a.account_id || [r.account_id, r.target_account_id].includes(a.account_id)) &&
        (!a.source || r.source === a.source) &&
        (!a.merchant_keyword || r.merchant.includes(a.merchant_keyword)) &&
        (!a.min_amount || r.amount >= a.min_amount) &&
        (!a.max_amount || r.amount <= a.max_amount),
    )
    if (a.sort === 'oldest') rows.reverse()
    if (a.sort === 'amount') rows.sort((x, y) => y.amount - x.amount)
    return result({
      total: rows.length,
      total_amount: sum(rows, (x) => x.value),
      items: rows.slice(a.offset, a.offset + a.limit),
    })
  }
  if (name === 'get_pending_and_anomalies') {
    const pending = s
      .all("SELECT body FROM transactions WHERE deleted_at IS NULL AND status='pending_review'")
      .map((x) => JSON.parse(x.body))
    const overdue = s.all(
      `SELECT t.id,t.amount-coalesce(sum(c.amount),0) remaining FROM transactions t LEFT JOIN transactions c ON c.related_id=t.id AND c.deleted_at IS NULL AND c.status='confirmed'
      WHERE t.type='RECEIVABLE' AND t.related_id IS NULL AND t.deleted_at IS NULL AND t.status='confirmed' AND t.occurred_at<? GROUP BY t.id HAVING remaining>0`,
      utc(addDays(today, -30)),
    )
    return result({
      pending,
      overdue,
      large: read(first, last).filter((r) => spend(r) > settings.large_amount),
    })
  }
  if (name === 'get_monthly_trend') {
    const lo = addMonths(k, 1 - a.months),
      rows = read(lo, k)
    return result({
      items: Array.from({ length: a.months }, (_, i) => {
        const month = addMonths(lo, i)
        return { month, ...totals(rows.filter((r) => r.month === month)) }
      }),
    })
  }
  if (a.period_type === 'range') {
    if (!a.start_date || !a.end_date || a.start_date > a.end_date) throw new Problem('请提供起止日期')
    meta.start_date = a.start_date
    meta.end_date = a.end_date
    return result(
      totals(
        read(period(a.start_date, d), period(a.end_date, d), true).filter((r) => r.status === 'confirmed'),
      ),
    )
  }
  const rows = read(first, last)
  const previous = () => read(addMonths(first, year ? -12 : -1), addMonths(last, year ? -12 : -1))
  if (name === 'get_surplus_summary') {
    const daily: Record<string, number> = {}
    for (const r of rows) {
      if (!spend(r)) continue
      const date = accountingDate(r.occurred_at, r.month)
      daily[date] = (daily[date] ?? 0) + spend(r)
    }
    const prev = totals(previous())
    return result({
      ...totals(rows),
      previous: prev,
      last_year: year ? prev : totals(read(addMonths(first, -12), addMonths(last, -12))),
      daily,
      normal_monthly_average: Math.round(
        sum(rows, (r) => (r.is_non_recurring ? 0 : income(r) - spend(r))) / (year ? 12 : 1),
      ),
    })
  }
  if (name === 'get_category_breakdown') {
    function group(list: Row[]) {
      const map = new Map<string, { name: string; amount: number; count: number }>()
      for (const r of list) {
        if (!spend(r)) continue
        const names: string[] =
          a.group_by === 'tag'
            ? r.tags
            : [r[a.group_by as 'group' | 'category' | 'platform' | 'merchant'] || '未填写']
        for (const name of names) {
          const v = map.get(name) ?? { name, amount: 0, count: 0 }
          v.amount += spend(r)
          v.count++
          map.set(name, v)
        }
      }
      return map
    }
    const before = group(a.compare_prev ? previous() : []),
      total = sum(rows, spend)
    return result({
      total,
      items: [...group(rows).values()]
        .sort((x, y) => y.amount - x.amount)
        .slice(0, a.top_n)
        .map((v) => {
          const old = before.get(v.name)?.amount ?? 0
          return {
            ...v,
            share: ratio(v.amount, total),
            change: v.amount - old,
            change_rate: ratio(v.amount - old, old),
          }
        }),
    })
  }
  const days = daysBetween(from, to) + 1,
    elapsed = Math.min(days, Math.max(0, daysBetween(from, today) + 1)),
    left = days - elapsed
  const plan = s.one('SELECT body FROM budgets WHERE month=?', k)
  const budget: z.infer<typeof budgetSchema> | undefined = plan && JSON.parse(plan.body)
  if (name === 'get_surplus_forecast') {
    const actual = rows.filter((r) => localDate(r.occurred_at) <= today)
    const events =
      today > to
        ? []
        : upcoming(s, addDays(from, -31), addDays(to, 31)).filter(
            (e) => (e.r.kind === 'salary' ? e.nominal.slice(0, 7) : period(e.due, d)) === k,
          )
    const future = rows.filter((r) => localDate(r.occurred_at) > today)
    const awaiting = today > to ? [] : read(first, last, false, true).filter((r) => !r.duplicate_of)
    const pending_income = sum(awaiting, income),
      pending_expense = sum(awaiting, spend)
    const remaining_income =
      pending_income +
      sum(future, income) +
      sum(events, (e) =>
        ['income', 'salary'].includes(e.r.kind) && !funds.has(e.r.account_id) ? e.r.amount : 0,
      )
    const remaining_expense =
      pending_expense +
      sum(future, spend) +
      sum(events, (e) =>
        ['expense', 'subscription'].includes(e.r.kind) && !funds.has(e.r.account_id) ? e.r.amount : 0,
      )
    const elastic =
      a.include_elastic_projection && elapsed
        ? Math.round(
            (Math.max(
              0,
              sum(actual, (r) =>
                !r.rule_id && !r.is_non_recurring && r.group !== '刚需固定' ? spend(r) : 0,
              ),
            ) *
              left) /
              elapsed,
          )
        : 0
    const forecast = totals(actual).cash_surplus + remaining_income - remaining_expense - elastic
    return result({
      actual: totals(actual),
      remaining_income,
      remaining_expense,
      pending_income,
      pending_expense,
      elastic,
      forecast,
      at_risk: forecast < (budget?.target ?? 0),
    })
  }
  // 只在连续设置同一分项的月份间结转正余额，不扩大总预算。
  const history = new Map<string, Row[]>()
  const plans = new Map<string, z.infer<typeof budgetSchema>>()
  if (budget)
    for (const row of s.all('SELECT month,body FROM budgets WHERE month<? ORDER BY month DESC', k)) {
      if (row.month !== addMonths(k, -plans.size - 1)) break
      plans.set(row.month, JSON.parse(row.body))
    }
  function carryIn(name: string) {
    const chain: string[] = []
    for (const [month, plan] of plans) {
      if (!plan.carry?.includes(name)) break
      chain.push(month)
    }
    let carried = 0
    for (const m of chain.reverse()) {
      if (!history.has(m)) history.set(m, read(m, m))
      const used = sum(history.get(m)!, (r) =>
        !r.is_exclude_from_budget && [r.category, r.category_id, r.group].includes(name) ? spend(r) : 0,
      )
      carried = Math.max(0, carried + plans.get(m)!.limits[name] - used)
    }
    return carried
  }
  function status(name: string, base_limit: number) {
    const carried = name === '总预算' ? 0 : carryIn(name)
    const limit = base_limit + carried
    const included = rows.filter(
      (r) =>
        !r.is_exclude_from_budget &&
        (name === '总预算' || [r.category, r.category_id, r.group].includes(name)),
    )
    const used = sum(included, spend),
      remaining = limit - used
    const deviation =
      (ratio(
        sum(included, (r) => (r.group === '刚需固定' && r.is_non_recurring ? 0 : spend(r))),
        limit,
      ) ?? 0) -
      elapsed / days
    const pct = ratio(used, limit) ?? 0
    return {
      name,
      base_limit,
      carried,
      carry: budget?.carry?.includes(name) ?? false,
      limit,
      used,
      remaining,
      pct,
      deviation,
      daily_available: Math.floor(remaining / Math.max(1, left)),
      warnings: [
        ...[70, 90, 100].filter((n) => pct * 100 >= n).map((n) => n + '%'),
        ...(elapsed >= 5 && deviation >= 0.15 ? ['支出过快'] : []),
      ],
    }
  }
  const pools = s.all('SELECT * FROM pools WHERE start_month<=? AND end_month>=?', k, k)
  const poolRows = pools.length ? read(pools.map((p) => p.start_month).sort()[0], k) : []
  return result({
    pools: pools.map((p) => {
      const used = sum(poolRows, (r) => (r.month >= p.start_month && r.tags.includes(p.tag) ? spend(r) : 0))
      return { ...p, used, remaining: p.amount - used, pct: ratio(used, p.amount) }
    }),
    target: budget?.target ?? 0,
    days_left: left,
    items: budget
      ? [status('总预算', budget.total), ...Object.entries(budget.limits).map(([n, v]) => status(n, v))]
      : [],
  })
}
export function monitor(s: Store) {
  const status = report(s, 'get_budget_status', {})
  for (const item of status.items)
    for (const warning of item.warnings)
      alert(s, JSON.stringify([status.meta.period_key, item.name, warning]), item.name + ' · ' + warning)
  for (const p of status.pools)
    for (const threshold of [70, 90, 100])
      if (p.pct * 100 >= threshold)
        alert(s, JSON.stringify(['pool', p.id, threshold]), p.name + ' · 专项已用 ' + threshold + '%')
  const today = localDate()
  if (report(s, 'get_surplus_forecast', {}).at_risk) alert(s, 'risk' + today, '预计节余低于目标')
  const { pending, large } = report(s, 'get_pending_and_anomalies', {})
  for (const t of large) alert(s, 'large' + t.id, '单笔大额支出 ¥' + (t.amount / 100).toFixed(2))
  if (pending.length > 5 || pending.some((x: Entry) => localDate(x.occurred_at) < addDays(today, -3)))
    alert(s, 'pending' + today, '有待确认的账单，请及时核对')
}
