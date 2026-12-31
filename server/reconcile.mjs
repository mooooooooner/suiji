// 生成 Excel 对账样表。只使用临时库和模拟数据，运行前先 npm run build，打包需要 JDK 的 jar。
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { execFileSync } from 'node:child_process'
import assert from 'node:assert/strict'
import { Store } from './dist/db.js'
import { create, input } from './dist/ledger.js'
import { report } from './dist/reports.js'
import { setRule, rule, tick } from './dist/recurring.js'

const work = mkdtempSync(join(tmpdir(), 'suiji-sheet-'))
const store = new Store(work, 'test-reconciliation')
const output = resolve(process.argv[2] ?? 'suiji-reconciliation.xlsx')
try {
  store.run("INSERT INTO accounts(id,name,kind,opening) VALUES('credit','花呗','credit',0)")
  const base = { account_id: 'bank', mode: 'auto_post', start_date: '2026-04-10' }
  const schedule = (name, kind, fields) =>
    setRule(store, rule.parse({ ...base, category_id: name, kind, name, ...fields }))
  schedule('工资', 'salary', {
    salary: {
      earnings: { 基本工资: 1500000, 奖金: 50000 },
      deductions: { 社保: 150000, 个税: 100000 },
      personal_fund: 100000,
      employer_fund: 100000,
    },
  })
  schedule('房租', 'expense', { amount: 600001, interval: 3, amortize_months: 3 })
  schedule('订阅会员', 'subscription', { amount: 2500 })
  tick(store, '2026-05-09')
  const add = (type, amount, fields = {}) =>
    create(
      store,
      input.parse({
        type,
        amount,
        account_id: 'bank',
        occurred_at: '2026-04-12T13:00:00+08:00',
        category_id: '餐饮',
        ...fields,
      }),
      { source: 'manual' },
    ).transaction
  const meal = add('EXPENSE', 5000, { account_id: 'credit' })
  add('REPAYMENT', 5000, { target_account_id: 'credit', category_id: '信用还款' })
  add('REFUND', 1000, { related_transaction_id: meal.id, category_id: '退款' })
  add('TRANSFER', 50000, { account_id: 'fund', target_account_id: 'bank', category_id: '内部转账' })
  add('EXPENSE', 10000, { account_id: 'fund', category_id: '房租' })
  const deposit = add('RECEIVABLE', 200000, { category_id: '押金' })
  add('RECEIVABLE', 100000, { related_transaction_id: deposit.id, category_id: '回款' })
  add('EXPENSE', 3000)
  const actual = report(store, 'get_surplus_summary', { period_key: '2026-04' })
  // 对账列独立列示每笔交易对现金、综合两种节余的影响，应用汇总只填到比较行。
  const rows = [
    ['实发工资', 1200000, 1, 1, '应发 15500 − 社保 1500 − 个税 1000 − 个人公积金 1000'],
    ['双边公积金', 200000, 0, 1, '个人 1000 ＋ 单位 1000'],
    ['季付房租', 600001, -1, -1, '现金制，全部归入扣款月'],
    ['订阅会员', 2500, -1, -1, '当月扣款'],
    ['花呗午餐', 5000, -1, -1, '消费日入账'],
    ['花呗还款', 5000, 0, 0, '仅减少负债'],
    ['部分退款', 1000, 1, 1, '抵减原消费'],
    ['公积金提取', 50000, 0, 0, '转至银行卡'],
    ['专户直接支出', 10000, 0, -1, '仅影响综合节余'],
    ['支付押金', 200000, 0, 0, '转为应收'],
    ['退回部分押金', 100000, 0, 0, '核销应收'],
    ['日常餐饮', 3000, -1, -1, '现金消费'],
  ]
  const totals = [2, 3].map((col) => rows.reduce((n, row) => n + row[1] * row[col], 0))
  assert.deepEqual([actual.cash_surplus, actual.comprehensive_surplus], totals)
  const sheet = join(work, 'sheet')
  function file(name, data) {
    const path = join(sheet, name)
    mkdirSync(join(path, '..'), { recursive: true })
    writeFileSync(path, '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' + data)
  }
  const main = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
  const rel = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
  const links = (list) =>
    '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
    list
      .map(
        ([type, path], i) =>
          '<Relationship Id="rId' + (i + 1) + '" Type="' + rel + '/' + type + '" Target="' + path + '"/>',
      )
      .join('') +
    '</Relationships>'
  file(
    '[Content_Types].xml',
    '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>',
  )
  file('_rels/.rels', links([['officeDocument', 'xl/workbook.xml']]))
  file(
    'xl/_rels/workbook.xml.rels',
    links([
      ['worksheet', 'worksheets/sheet1.xml'],
      ['styles', 'styles.xml'],
    ]),
  )
  file(
    'xl/workbook.xml',
    '<workbook xmlns="' +
      main +
      '" xmlns:r="' +
      rel +
      '"><sheets><sheet name="模拟月度对账" sheetId="1" r:id="rId1"/></sheets><calcPr fullCalcOnLoad="1"/></workbook>',
  )
  file(
    'xl/styles.xml',
    '<styleSheet xmlns="' +
      main +
      '"><fonts count="2"><font><sz val="11"/><name val="Microsoft YaHei"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Microsoft YaHei"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF006958"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="4"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/><xf numFmtId="4" fontId="0" fillId="0" borderId="0" applyNumberFormat="1"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" applyFill="1" applyFont="1"/><xf numFmtId="4" fontId="1" fillId="2" borderId="0" applyNumberFormat="1" applyFill="1" applyFont="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>',
  )
  const text = (s, style = 0) => '<c t="inlineStr" s="' + style + '"><is><t>' + s + '</t></is></c>'
  const num = (n, formula = '', style = 1) =>
    '<c s="' +
    style +
    '">' +
    (formula ? '<f>' + formula + '</f>' : '') +
    '<v>' +
    (n / 100).toFixed(2) +
    '</v></c>'
  const row = (...cells) => '<row ht="24" customHeight="1">' + cells.join('') + '</row>'
  const body = [
    row(
      text('随记  ·  模拟对账', 2),
      text('2026 年 4 月'),
      text('薪资月'),
      text('人民币元'),
      text('2026-04-10 至 2026-05-09  ·  现金发生制'),
    ),
    row(...['项目', '交易金额', '现金节余影响', '综合节余影响', '核对说明'].map((x) => text(x, 2))),
    ...rows.map(([label, amount, c, d, info], i) =>
      row(
        text(label),
        num(amount),
        num(amount * c, 'B' + (i + 3) + '*' + c),
        num(amount * d, 'B' + (i + 3) + '*' + d),
        text(info),
      ),
    ),
    row(
      text('表内独立合计'),
      text(''),
      num(totals[0], 'ROUND(SUM(C3:C14),2)'),
      num(totals[1], 'ROUND(SUM(D3:D14),2)'),
      text('按逐笔影响相加'),
    ),
    row(
      text('服务端汇总'),
      text(''),
      num(actual.cash_surplus),
      num(actual.comprehensive_surplus),
      text('临时数据库运行结果'),
    ),
    row(
      text('差额', 2),
      text('', 2),
      num(0, 'ROUND(C15-C16,2)', 3),
      num(0, 'ROUND(D15-D16,2)', 3),
      text('两列均应为 0.00', 2),
    ),
  ].join('')
  file(
    'xl/worksheets/sheet1.xml',
    '<worksheet xmlns="' +
      main +
      '"><sheetViews><sheetView workbookViewId="0"><pane ySplit="2" topLeftCell="A3" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols><col min="1" max="1" width="23" customWidth="1"/><col min="2" max="4" width="18" customWidth="1"/><col min="5" max="5" width="64" customWidth="1"/></cols><sheetData>' +
      body +
      '</sheetData></worksheet>',
  )
  execFileSync('jar', ['--create', '--no-manifest', '--file', output, '-C', sheet, '.'])
  console.log('cash and comprehensive surplus in fen', totals, 'differences 0, 0')
} finally {
  store.db.close()
  rmSync(work, { recursive: true, force: true })
}
