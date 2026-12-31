import { backup } from 'node:sqlite'
import { join } from 'node:path'
import { mkdtempSync, readdirSync, renameSync, rmSync, unlinkSync, existsSync, copyFileSync } from 'node:fs'
import { pathToFileURL } from 'node:url'
import { create } from 'tar'
import { Store, now } from './db.js'

export async function snapshot(s: Store) {
  const dir = join(s.dir, 'backups'),
    work = mkdtempSync(join(dir, '.stage-'))
  const name = 'ledger-' + now().replace(/[:.]/g, '-') + '.tar.gz'
  try {
    await backup(s.db, join(work, 'ledger.sqlite'))
    const files = ['ledger.sqlite']
    if (existsSync(join(s.dir, 'workdays.json'))) {
      copyFileSync(join(s.dir, 'workdays.json'), join(work, 'workdays.json'))
      files.push('workdays.json')
    }
    if (process.env.BACKUP_IMAGES !== 'false') {
      const { symlinkSync, realpathSync } = await import('node:fs')
      symlinkSync(realpathSync(join(s.dir, 'images')), join(work, 'images'))
      files.push('images')
    }
    await create({ cwd: work, file: join(work, name), gzip: true, follow: true, mode: 0o600 }, files)
    renameSync(join(work, name), join(dir, name))
    const keep = Math.max(1, Number(process.env.BACKUP_KEEP) || 14)
    for (const old of readdirSync(dir)
      .filter((n) => /^ledger-\d[\dT-]+Z\.tar\.gz$/.test(n))
      .sort()
      .reverse()
      .slice(keep))
      unlinkSync(join(dir, old))
    s.audit('backup', { name }, 'scheduler')
    return name
  } finally {
    rmSync(work, { recursive: true, force: true })
  }
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const s = new Store()
  console.log(await snapshot(s))
  s.db.close()
}
