/**
 * 仪表盘下方的两块列表（UI 改版，见后台设计稿）：待处理告警、今天失败的指令。
 * 数据来自已有的告警与指令审计接口；这里只做合并、排序与文案，不依赖 Vue，可在 Node 里直接单测。
 */
import { ALARM_TYPE, COMMAND_ACTION, OPERATOR_ROLE, RESULT_CODE } from '../devices/labels.ts'
import type { Alarm, CommandAudit } from '../devices/types.ts'

/** 每块列表显示的条数 */
export const RECENT_LIMIT = 3

/** 东八区“今天”：YYYY-MM-DD */
export function todayInShanghai(now: number = Date.now()): string {
  return new Date(now + 8 * 3_600_000).toISOString().slice(0, 10)
}

/**
 * 指令审计接口一次只能按一个状态筛选：分别取“失败”和“超时”，合并后按下发时间倒序取前几条。
 * 两边若有同一条（不应发生），只保留一次。
 */
export function recentFailures(
  failed: readonly CommandAudit[],
  timedOut: readonly CommandAudit[],
  limit: number = RECENT_LIMIT,
): CommandAudit[] {
  const seen = new Set<number>()
  return [...failed, ...timedOut]
    .filter((c) => (seen.has(c.id) ? false : (seen.add(c.id), true)))
    .sort((a, b) => Date.parse(b.issuedAt) - Date.parse(a.issuedAt))
    .slice(0, limit)
}

/** 失败原因：有结果码用结果码（“遇阻”“15 秒未到位”），否则按状态（“失败”“超时”） */
export function failureText(c: Pick<CommandAudit, 'status' | 'resultCode'>): string {
  if (c.resultCode && RESULT_CODE[c.resultCode]) return RESULT_CODE[c.resultCode]!
  return c.status === 'TIMEOUT' ? '超时' : '失败'
}

/** 指令的一行说明：动作 · 角色 脱敏手机号（后台账号用姓名） */
export function commandLine(c: Pick<CommandAudit, 'action' | 'role' | 'operator'>): {
  action: string
  who: string
} {
  const role = OPERATOR_ROLE[c.role] ?? c.role
  const id = c.operator.phoneMasked || c.operator.name
  return { action: COMMAND_ACTION[c.action] ?? c.action, who: id ? `${role} ${id}` : role }
}

/** 告警的类型文案与色调：严重用红，警告用琥珀（规范 1.3） */
export function alarmChip(a: Pick<Alarm, 'type' | 'level'>): {
  text: string
  tone: 'danger' | 'warning'
} {
  return {
    text: ALARM_TYPE[a.type] ?? a.type,
    tone: a.level === 'CRITICAL' ? 'danger' : 'warning',
  }
}

/** 仪表盘 KPI 里的“待激活”台数：总数减已绑定，不为负 */
export function pendingCount(d: { total: number; bound: number }): number {
  return Math.max(0, d.total - d.bound)
}
