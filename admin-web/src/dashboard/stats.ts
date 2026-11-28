/**
 * 仪表盘（ADM-09，PRD 6.2）的展示逻辑：数字格式、占比、在线分布的分段、今日成功率与目标。
 * 口径见 docs/biz/admin-queries.md“仪表盘”：在线 / 休眠 / 离线只统计已绑定设备，故障与在线状态重叠计数；
 * 今日指令只算已终结的 App 抬杆 / 落杆，没有指令时成功率为 0，前端显示“—”。不依赖 Vue，可在 Node 里直接单测。
 */
export interface Dashboard {
  devices: {
    total: number
    bound: number
    online: number
    sleep: number
    offline: number
    fault: number
  }
  commandsToday: { total: number; success: number; successRate: number }
  openAlarms: number
}

/** PRD 4 / G2：在线设备远程控制成功率 ≥ 99% */
export const SUCCESS_TARGET = 0.99

/** 大数字：12,840 / 12.8万（≥ 10 万时） */
export function compact(n: number): string {
  if (!Number.isFinite(n)) return '—'
  if (Math.abs(n) >= 100_000) {
    const w = n / 10_000
    return `${w >= 100 ? Math.round(w) : Math.round(w * 10) / 10}万`
  }
  return Math.round(n).toLocaleString('en-US')
}

/** 占比：0–100 的一位小数；分母为 0 时为 null */
export function share(part: number, whole: number): number | null {
  if (!whole) return null
  return Math.round((part / whole) * 1000) / 10
}

export function percentText(p: number | null): string {
  return p === null ? '—' : `${p}%`
}

export type SegmentKey = 'ONLINE' | 'SLEEP' | 'OFFLINE'

export interface Segment {
  key: SegmentKey
  label: string
  count: number
  /** 占已绑定设备的比例（%） */
  share: number
  /** 块内是否印占比：太窄（< 8%）放不下就不印，留在图例与悬停里 */
  showLabel: boolean
}

const SEGMENTS: Array<{ key: SegmentKey; label: string; field: 'online' | 'sleep' | 'offline' }> = [
  { key: 'ONLINE', label: '在线', field: 'online' },
  { key: 'SLEEP', label: '休眠', field: 'sleep' },
  { key: 'OFFLINE', label: '离线', field: 'offline' },
]

export const LABEL_MIN_SHARE = 8

/**
 * 已绑定设备的在线分布（段式条）：按在线、休眠、离线的固定顺序；为 0 的段不画。
 * 分母用三者之和（服务端没有运行态的已绑定设备计为离线，三者之和即已绑定数）。
 */
export function segments(d: Dashboard['devices']): Segment[] {
  // 三者都为 0 时下面全被过滤掉，返回空数组
  const whole = d.online + d.sleep + d.offline
  return SEGMENTS.filter((s) => d[s.field] > 0).map((s) => {
    const sh = share(d[s.field], whole) ?? 0
    return {
      key: s.key,
      label: s.label,
      count: d[s.field],
      share: sh,
      showLabel: sh >= LABEL_MIN_SHARE,
    }
  })
}

export interface CommandSummary {
  /** 99.6% / — */
  rate: string
  /** 低于目标：显示提醒（图标 + 文字，不只靠颜色） */
  belowTarget: boolean
  failed: number
}

export function commandSummary(c: Dashboard['commandsToday']): CommandSummary {
  if (!c.total) return { rate: '—', belowTarget: false, failed: 0 }
  // 一位小数向下取，避免 98.96% 显示成 99.0% 却标“低于目标”
  const pct = Math.floor(c.successRate * 1000) / 10
  return {
    rate: `${pct}%`,
    belowTarget: c.successRate < SUCCESS_TARGET,
    failed: Math.max(0, c.total - c.success),
  }
}

/** 自动刷新间隔：仪表盘数据按分钟级变化即可 */
export const REFRESH_MS = 60_000
