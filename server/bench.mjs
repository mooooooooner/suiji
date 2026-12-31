// Run after npm run build. Synthetic data lives in a disposable SQLite database.
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import assert from 'node:assert/strict'
import { Store } from './dist/db.js'
import { report } from './dist/reports.js'
import { localDate, period } from './dist/time.js'

const dir = mkdtempSync(join(tmpdir(), 'suiji-bench-'))
const store = new Store(dir, 'synthetic-test-only')
store.run('UPDATE ledgers SET payday=15')
try {
  const stmt = store.db.prepare('INSERT INTO transactions(id,body,created_at,updated_at) VALUES(?,?,?,?)')
  store.atomic(() => {
    for (let i = 0; i < 100000; i++) {
      const at = new Date(Date.UTC(2022, i % 60, 10 + (i % 17), 12)).toISOString()
      const row = {
        id: String(i),
        amount: 1210,
        account_id: 'bank',
        category_id: '餐饮',
        type: 'EXPENSE',
        occurred_at: at,
        billing_period: period(localDate(at), 15),
        status: 'confirmed',
        merchant: '早餐',
        platform: '微信',
        amortize_months: 1,
        period_override: false,
        source: 'manual',
        tags: [],
        currency: 'CNY',
        timezone: 'Asia/Shanghai',
      }
      stmt.run(row.id, JSON.stringify(row), at, at)
    }
  })
  for (const period_key of ['2026-03', '2026', '2026-03', '2026']) {
    const start = performance.now()
    const result = report(store, 'get_surplus_summary', { period_key })
    const elapsed = Math.round(performance.now() - start)
    assert.equal(result.net_expense, period_key === '2026' ? 23597420 : 2015860)
    console.log(period_key, elapsed, 'ms', result.net_expense, 'fen')
  }
} finally {
  store.db.close()
  rmSync(dir, { recursive: true, force: true })
}
