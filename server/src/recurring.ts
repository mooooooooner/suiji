import { z } from 'zod'
import days from 'chinese-days'
import { existsSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { Store, Problem, id, now } from './db.js'
import { input, create, label, nonnegativeMoney, money } from './ledger.js'
import { addDays, addMonths, day, localDate, start } from './time.js'

const amounts = z.record(label, nonnegativeMoney)
const payslip = z.strictObject({
  earnings: amounts,
  deductions: amounts.default({}),
  personal_fund: nonnegativeMoney.default(0),
  employer_fund: nonnegativeMoney.default(0),
  fund_account_id: label.default('fund'),
})
// A deposit total does not imply a particular employee/employer split.
export const salary = z.union([
  z.strictObject({
    take_home: money,
    fund_total: nonnegativeMoney.default(0),
    fund_account_id: label.default('fund'),
  }),
  payslip,
])
const sum = (values: Record<string, number>) => Object.values(values).reduce((a, b) => a + b, 0)
function fundAmount(profile: z.infer<typeof salary>) {
  return 'fund_total' in profile ? profile.fund_total : profile.personal_fund + profile.employer_fund
}
export const rule = z
  .object({
    name: label,
    kind: z.enum(['income', 'expense', 'salary', 'housing_fund', 'subscription', 'repayment', 'deposit']),
    start_date: day,
    end_date: day.optional(),
    interval: z.number().int().min(1).max(365).default(1),
    unit: z.enum(['month', 'day']).default('month'),
    day_of_month: z.number().int().min(1).max(31).optional(),
    shift: z.enum(['none', 'earlier', 'later']).default('none'),
    mode: z.enum(['auto_post', 'require_confirm']).default('require_confirm'),
    account_id: label,
    category_id: label,
    amount: money.optional(),
    salary: salary.optional(),
    amortize_months: input.shape.amortize_months,
    is_non_recurring: input.shape.is_non_recurring,
    tags: input.shape.tags,
  })
  .transform((r) => {
    if (r.end_date && r.end_date < r.start_date) throw new Problem('结束日期早于开始日期')
    if (r.kind === 'salary' && !r.salary) throw new Problem('请填写到手工资')
    const amount =
      r.kind === 'salary' && r.salary
        ? 'take_home' in r.salary
          ? r.salary.take_home
          : sum(r.salary.earnings) - sum(r.salary.deductions) - r.salary.personal_fund
        : r.amount
    if (!amount || amount <= 0) throw new Problem('实付或实发金额必须为正')
    if (r.kind === 'salary' && r.salary) nonnegativeMoney.parse(fundAmount(r.salary))
    return { ...r, amount: money.parse(amount) }
  })
export type Rule = z.infer<typeof rule>
export function setRule(s: Store, r: Rule, key?: string) {
  const ruleId = key ?? id()
  if (!key) s.run('INSERT INTO recurring_rules(id) VALUES(?)', ruleId)
  else {
    if (!s.one('SELECT 1 FROM recurring_rules WHERE id=? AND deleted_at IS NULL', key))
      throw new Problem('规则不存在', 404)
    if (s.one('SELECT 1 FROM versions WHERE rule_id=? AND effective>=?', key, r.start_date))
      throw new Problem('新生效日必须晚于上一版本')
  }
  const account = s.one('SELECT kind FROM accounts WHERE id=?', r.account_id)
  if (!account || !s.one('SELECT 1 FROM categories WHERE id=?', r.category_id))
    throw new Problem('账户或分类不存在')
  if (
    (r.kind === 'salary' &&
      (account.kind !== 'cash' ||
        !s.one("SELECT 1 FROM accounts WHERE id=? AND kind='fund'", r.salary!.fund_account_id))) ||
    (r.kind === 'housing_fund' && account.kind !== 'fund')
  )
    throw new Problem('请检查工资和公积金账户类型')
  s.run('INSERT INTO versions VALUES(?,?,?)', ruleId, r.start_date, JSON.stringify(r))
  s.audit('rule', { id: ruleId, rule: r })
  return { id: ruleId, ...r }
}
export function rules(s: Store) {
  return s
    .all(
      `SELECT rule_id,body,lead(effective) OVER(PARTITION BY rule_id ORDER BY effective) next FROM versions
    JOIN recurring_rules ON rule_id=id WHERE deleted_at IS NULL`,
    )
    .map((v) => ({ id: v.rule_id as string, next: v.next as string | null, ...(JSON.parse(v.body) as Rule) }))
}
export function shift(date: string, mode: Rule['shift'], calendar: Record<string, boolean> = {}) {
  if (mode === 'none') return date
  for (let i = 0; i < 32; i++) {
    if (calendar[date] ?? days.isWorkday(date)) return date
    date = addDays(date, mode === 'earlier' ? -1 : 1)
  }
  throw new Problem('工作日配置异常')
}
export function upcoming(s: Store, from: string | undefined, until: string) {
  const path = join(s.dir, 'workdays.json')
  const calendar = existsSync(path)
    ? z.record(day, z.boolean()).parse(JSON.parse(readFileSync(path, 'utf8')))
    : {}
  const posted = new Set(
    s.all('SELECT rule_id,cycle_key FROM recurring_instances').map((v) => v.rule_id + v.cycle_key),
  )
  const events = []
  for (const r of rules(s)) {
    for (let i = 0; ; i += r.interval) {
      const monthly = r.unit === 'month'
      const nominal = monthly
        ? start(addMonths(r.start_date.slice(0, 7), i), r.day_of_month ?? Number(r.start_date.slice(-2)))
        : addDays(r.start_date, i)
      if (
        nominal > addDays(until, 31) ||
        (r.next && nominal >= r.next) ||
        (r.end_date && nominal > r.end_date)
      )
        break
      const cycle_key = monthly ? nominal.slice(0, 7) : nominal
      if (nominal < r.start_date || posted.has(r.id + cycle_key)) continue
      const due = shift(nominal, r.shift, calendar)
      if ((!from || due >= from) && due <= until) events.push({ r, cycle_key, due, nominal })
    }
  }
  return events.sort((a, b) => a.due.localeCompare(b.due))
}
export function alert(s: Store, key: string, message: string) {
  s.run('INSERT OR IGNORE INTO alerts(key,at,message) VALUES(?,?,?)', key, now(), message)
}
export function tick(s: Store, today = localDate()) {
  let generated = 0
  for (const { r, due, cycle_key, nominal } of upcoming(s, undefined, addDays(today, 3))) {
    const key = r.id + cycle_key
    if (['subscription', 'repayment'].includes(r.kind))
      alert(s, key + 'due', r.name + ' 将于 ' + due + ' 到期，¥' + (r.amount / 100).toFixed(2))
    if (due > today) continue
    s.atomic(() => {
      if (
        !s.run('INSERT OR IGNORE INTO recurring_instances VALUES(?,?,?,?)', r.id, cycle_key, due, now())
          .changes
      )
        return
      if (r.kind === 'repayment') return
      const type = ['income', 'salary', 'housing_fund'].includes(r.kind)
        ? 'INCOME'
        : r.kind === 'deposit'
          ? 'RECEIVABLE'
          : 'EXPENSE'
      const fields = input.parse({
        type,
        amount: r.amount,
        category_id: r.category_id,
        account_id: r.account_id,
        merchant: r.name,
        occurred_at: due + 'T00:00:00+08:00',
        billing_period: r.kind === 'salary' ? nominal.slice(0, 7) : undefined,
        platform: '定期',
        tags: r.tags,
        amortize_months: type === 'EXPENSE' ? r.amortize_months : 1,
        is_non_recurring: r.is_non_recurring,
      })
      const extra = {
        source: 'recurring' as const,
        rule_id: r.id,
        cycle_key,
        salary: r.salary,
        reason: r.mode === 'require_confirm' ? '定期账单到期，请核对金额' : undefined,
      }
      create(s, fields, extra)
      if (r.kind === 'salary' && r.salary) {
        const fund = fundAmount(r.salary)
        if (fund)
          create(
            s,
            { ...fields, account_id: r.salary.fund_account_id, category_id: '公积金', amount: fund },
            extra,
          )
      }
      if (extra.reason) alert(s, key + 'review', r.name + ' 到期，请核对')
      generated++
    })
  }
  return generated
}
