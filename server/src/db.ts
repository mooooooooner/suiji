import { DatabaseSync, type SQLInputValue } from 'node:sqlite'
import { randomBytes, createHash, randomUUID } from 'node:crypto'
import { mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { hashSync } from 'bcryptjs'

export class Problem extends Error {
  constructor(
    message: string,
    public status = 400,
  ) {
    super(message)
  }
}
export const id = () => randomUUID()
export const now = () => new Date().toISOString()
export const sha = (data: string | Buffer) => createHash('sha256').update(data).digest('hex')
export const dataDir = process.env.DATA_DIR || './data'
const groups = {
  刚需固定: '房租 物业 水电燃气 通讯宽带 公交地铁 油费停车 保险 育儿赡养',
  日常弹性: '餐饮 外卖 咖啡奶茶 买菜 日用 美妆 宠物 医疗 学习 其他支出',
  悦己升级: '数码家电 服饰 娱乐 订阅会员 旅行 运动健身',
  人情与特殊: '人情往来 公益 意外损失 税费',
  收入: '工资 奖金 公积金 副业 投资收益 补贴退税 红包 二手闲置 其他收入',
  往来: '内部转账 信用还款 退款 垫付 押金 回款',
}
const schema = `
CREATE TABLE owner (password_hash TEXT NOT NULL);
CREATE TABLE ledgers(id INTEGER PRIMARY KEY, name TEXT NOT NULL, payday INTEGER NOT NULL, period_mode TEXT NOT NULL, large_amount INTEGER NOT NULL);
INSERT INTO ledgers VALUES(1,'我的账本',10,'salary',100000);
CREATE TABLE tokens(id TEXT PRIMARY KEY, digest TEXT UNIQUE NOT NULL, name TEXT NOT NULL, scope TEXT NOT NULL, created_at TEXT NOT NULL, expires_at TEXT NOT NULL, last_used_at TEXT, revoked_at TEXT);
CREATE TABLE accounts(id TEXT PRIMARY KEY,name TEXT UNIQUE NOT NULL,kind TEXT NOT NULL,opening INTEGER NOT NULL,hidden INTEGER NOT NULL DEFAULT 0);
CREATE TABLE categories(id TEXT PRIMARY KEY,name TEXT UNIQUE NOT NULL,group_name TEXT NOT NULL);
CREATE TABLE tags(id TEXT PRIMARY KEY,name TEXT UNIQUE NOT NULL);
CREATE TABLE templates(id TEXT PRIMARY KEY, name TEXT UNIQUE NOT NULL, payload TEXT NOT NULL);
CREATE TABLE transactions(
  id TEXT PRIMARY KEY,ledger_id INTEGER NOT NULL DEFAULT 1 REFERENCES ledgers(id),
  body TEXT NOT NULL CHECK(json_valid(body)),
  type TEXT AS (body->>'type'), amount INTEGER AS (body->>'amount') CHECK(amount>0),
  account_id TEXT AS (body->>'account_id') REFERENCES accounts(id),
  target_account_id TEXT AS (body->>'target_account_id') REFERENCES accounts(id),
  category_id TEXT AS (body->>'category_id') REFERENCES categories(id),
  occurred_at TEXT AS (body->>'occurred_at'), billing_period TEXT AS (body->>'billing_period'),
  platform TEXT AS (body->>'platform'), external_order_no TEXT AS (body->>'external_order_no'),
  merchant_order_no TEXT AS (body->>'merchant_order_no'), status TEXT AS (body->>'status'),
  related_id TEXT AS (body->>'related_transaction_id') REFERENCES transactions(id),
  created_at TEXT NOT NULL,updated_at TEXT NOT NULL,deleted_at TEXT
);
CREATE UNIQUE INDEX one_order ON transactions(ledger_id,platform,external_order_no) WHERE external_order_no IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX merchant_no ON transactions(merchant_order_no);
CREATE INDEX fingerprint ON transactions(amount,type,occurred_at);
CREATE INDEX period ON transactions(billing_period,status);
CREATE INDEX timeline ON transactions(occurred_at);
CREATE INDEX linked ON transactions(related_id);
CREATE TABLE requests(kind TEXT NOT NULL,request_id TEXT NOT NULL,result TEXT NOT NULL,PRIMARY KEY(kind,request_id));
CREATE TABLE attachments(
  id TEXT PRIMARY KEY,sha256 TEXT UNIQUE NOT NULL,phash TEXT NOT NULL,created_at TEXT NOT NULL,
  state TEXT NOT NULL,attempts INTEGER NOT NULL DEFAULT 0, retry_at TEXT, error TEXT, result TEXT,deleted_at TEXT
);
CREATE TABLE ai_calls(id TEXT PRIMARY KEY, capture_id TEXT,at TEXT,model TEXT,tokens INTEGER,elapsed_ms INTEGER);
CREATE TABLE recurring_rules(id TEXT PRIMARY KEY,deleted_at TEXT);
CREATE TABLE versions(rule_id TEXT NOT NULL REFERENCES recurring_rules(id), effective TEXT NOT NULL,body TEXT NOT NULL,PRIMARY KEY(rule_id,effective));
CREATE TABLE recurring_instances(rule_id TEXT NOT NULL REFERENCES recurring_rules(id),cycle_key TEXT NOT NULL,due TEXT NOT NULL,created_at TEXT NOT NULL,PRIMARY KEY(rule_id,cycle_key));
CREATE TABLE budgets(month TEXT PRIMARY KEY,body TEXT NOT NULL);
CREATE TABLE alerts(key TEXT PRIMARY KEY,at TEXT NOT NULL,message TEXT NOT NULL,seen INTEGER NOT NULL DEFAULT 0,sent INTEGER NOT NULL DEFAULT 0);
CREATE TABLE audit(id TEXT PRIMARY KEY,at TEXT NOT NULL,actor TEXT NOT NULL,action TEXT NOT NULL,detail TEXT NOT NULL);
PRAGMA user_version=1;`
export class Store {
  db: DatabaseSync
  constructor(
    public dir = dataDir,
    password = process.env.ADMIN_PASSWORD,
  ) {
    for (const folder of ['images', 'backups']) mkdirSync(join(dir, folder), { recursive: true, mode: 0o700 })
    this.db = new DatabaseSync(join(dir, 'ledger.sqlite'))
    this.db.exec(
      'PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;',
    )
    const version = this.one('PRAGMA user_version')!.user_version
    if (version === 0)
      this.atomic(() => {
        if (password && (password.length < 12 || Buffer.byteLength(password) > 72))
          throw new Problem('初始密码至少 12 个字符且不超过 72 字节')
        this.db.exec(schema)
        if (!password) {
          password = randomBytes(24).toString('base64url')
          writeFileSync(join(dir, 'initial-password.txt'), password + '\n', { mode: 0o600, flag: 'wx' })
          console.info('请读取数据目录的 initial-password.txt 获取初始密码，妥善保存后删除该文件。')
        }
        this.run('INSERT INTO owner VALUES(?)', hashSync(password, 12))
        for (const [key, name, kind] of [
          ['bank', '银行卡', 'cash'],
          ['wechat', '微信零钱', 'cash'],
          ['alipay', '支付宝', 'cash'],
          ['cash', '现金', 'cash'],
          ['fund', '住房公积金', 'fund'],
        ])
          this.run('INSERT INTO accounts(id,name,kind,opening) VALUES(?,?,?,0)', key, name, kind)
        for (const [group, names] of Object.entries(groups))
          for (const name of names.split(' '))
            this.run('INSERT INTO categories VALUES(?,?,?)', name, name, group)
      })
    else if (version !== 1 && version !== 2) throw new Error('数据库版本不兼容，请使用匹配版本或恢复备份')
    if (version < 2)
      this.atomic(() => {
        this.db.exec(`
        ALTER TABLE ledgers ADD COLUMN image_retention_days INTEGER NOT NULL DEFAULT 0;
        ALTER TABLE attachments ADD COLUMN completed_at TEXT;
        ALTER TABLE attachments ADD COLUMN thumbnail_at TEXT;
        ALTER TABLE alerts ADD COLUMN transaction_id TEXT;
        ALTER TABLE alerts ADD COLUMN revision TEXT;
        ALTER TABLE alerts ADD COLUMN capture_id TEXT;
        ALTER TABLE requests ADD COLUMN payload_hash TEXT;
        CREATE TABLE merchant_rules(raw TEXT NOT NULL, type TEXT NOT NULL, merchant TEXT NOT NULL, category_id TEXT NOT NULL REFERENCES categories(id), PRIMARY KEY(raw,type));
        CREATE TABLE pools(id TEXT PRIMARY KEY,name TEXT UNIQUE NOT NULL,tag TEXT NOT NULL,start_month TEXT NOT NULL,end_month TEXT NOT NULL,amount INTEGER NOT NULL);
        CREATE INDEX capture_alert ON alerts(capture_id);
        PRAGMA user_version=2;
      `)
        // 旧附件没有完成时间，从升级当天起保留完整周期。
        this.run("UPDATE attachments SET completed_at=? WHERE state='done'", now())
      })
    // 旧数据库也可安全补建查询索引。
    this.db.exec(`
      CREATE INDEX IF NOT EXISTS pending_status ON transactions(status) WHERE deleted_at IS NULL AND status='pending_review';
      CREATE INDEX IF NOT EXISTS refund_links ON transactions(related_id) WHERE deleted_at IS NULL AND type='REFUND';
    `)
  }
  run(sql: string, ...args: SQLInputValue[]) {
    return this.db.prepare(sql).run(...args)
  }
  one(sql: string, ...args: SQLInputValue[]) {
    return this.db.prepare(sql).get(...args) as Record<string, any> | undefined
  }
  all(sql: string, ...args: SQLInputValue[]) {
    return this.db.prepare(sql).all(...args) as Record<string, any>[]
  }
  atomic<T>(fn: () => T): T {
    this.db.exec('BEGIN IMMEDIATE')
    try {
      const result = fn()
      this.db.exec('COMMIT')
      return result
    } catch (e) {
      this.db.exec('ROLLBACK')
      throw e
    }
  }
  settings() {
    return this.one('SELECT * FROM ledgers WHERE id=1')!
  }
  audit(action: string, detail: unknown, actor = 'app') {
    const key = id()
    this.run('INSERT INTO audit VALUES(?,?,?,?,?)', key, now(), actor, action, JSON.stringify(detail))
    return key
  }
}
