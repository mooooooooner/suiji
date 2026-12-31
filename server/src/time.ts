import { z } from 'zod'
export const month = z.string().regex(/^20\d\d-(0[1-9]|1[0-2])$/)
export const day = z.iso.date().refine((x) => x.startsWith('20'))
export const pad = (n: number) => String(n).padStart(2, '0')
export const localDate = (iso = new Date().toISOString()) =>
  new Date(Date.parse(iso) + 28800000).toISOString().slice(0, 10)
export const addDays = (date: string, n: number) =>
  new Date(Date.parse(date) + 86400000 * n).toISOString().slice(0, 10)
export const daysBetween = (a: string, b: string) => (Date.parse(b) - Date.parse(a)) / 86400000
export function addMonths(m: string, n: number) {
  const d = new Date(m + '-01T00:00:00Z')
  d.setUTCMonth(d.getUTCMonth() + n)
  return d.toISOString().slice(0, 7)
}
export const start = (m: string, d: number) =>
  m + '-' + pad(Math.min(d, Number(addDays(addMonths(m, 1) + '-01', -1).slice(-2))))
export function period(date: string, d: number) {
  const m = date.slice(0, 7)
  return date < start(m, d) ? addMonths(m, -1) : m
}
export const boundary = (s: Record<string, any>, mode = s.period_mode) =>
  mode === 'salary' ? (s.payday as number) : 1
export const utc = (local: string) => new Date(local + 'T00:00:00+08:00').toISOString()
