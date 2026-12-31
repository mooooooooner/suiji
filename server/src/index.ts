import { Store, now } from './db.js'
import { buildApp } from './api.js'
import { processNext, cleanImages, recoverCaptures } from './captures.js'
import { monitor } from './reports.js'
import { tick } from './recurring.js'
import { snapshot } from './backup.js'
import { localDate } from './time.js'

process.umask(0o077)
const s = new Store()
recoverCaptures(s)
const server = buildApp(s).listen(Number(process.env.PORT || 3000), process.env.HOST || '127.0.0.1', () =>
  console.info('随记已启动'),
)
function loop(job: () => Promise<unknown>, delay: number) {
  const run = async () => {
    try {
      await job()
    } catch (e) {
      console.error(now(), job.name, '执行失败', e instanceof Error ? e.name : '')
    }
    setTimeout(run, delay).unref()
  }
  void run()
}
loop(async function captures() {
  await processNext(s)
}, 1200)
loop(async function schedule() {
  tick(s)
  monitor(s)
  const time = new Date(Date.now() + 28800000).toISOString().slice(11, 16)
  if (process.env.WEBHOOK_URL && time >= '08:30' && time < '22:30') {
    const items = s.all(
      "SELECT key,CASE WHEN transaction_id IS NULL THEN message ELSE '截图已记账，请打开随记查看' END message FROM alerts WHERE sent=0 AND seen=0 LIMIT 20",
    )
    if (items.length) {
      const result = await fetch(process.env.WEBHOOK_URL, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ messages: items.map((a) => a.message) }),
        redirect: 'error',
        signal: AbortSignal.timeout(8000),
      })
      if (result.ok) for (const item of items) s.run('UPDATE alerts SET sent=1 WHERE key=?', item.key)
    }
  }
}, 60000)
loop(async function daily() {
  const at = new Date(Date.now() + 28800000)
  const last = s.one("SELECT at FROM audit WHERE action='backup' ORDER BY at DESC LIMIT 1")
  if (at.getUTCHours() >= 3 && (!last || localDate(last.at) < localDate())) await snapshot(s)
  if (at.getUTCHours() >= 3) await cleanImages(s)
}, 600000)
process.on('SIGTERM', () => server.close(() => process.exit(0)))
