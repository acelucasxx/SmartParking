import { dayRange } from '../utils/format.ts'

/**
 * 系统设置 · 操作日志（ADM-08）：动作与对象类型的文案、筛选条件与接口参数、明细展示。
 * 动作清单取自服务端 @Audited（docs/biz/admin-auth.md“操作日志”）。不依赖 Vue，可在 Node 里直接单测。
 */
export interface OperationLog {
  id: number
  adminName: string
  action: string
  targetType?: string | null
  targetId?: string | null
  reason?: string | null
  result: 'SUCCESS' | 'FAIL'
  ip?: string | null
  detail?: Record<string, unknown> | null
  createdAt: string
}

export const ACTION_LABEL: Record<string, string> = {
  ADMIN_USER_CREATE: '新建后台账号',
  ADMIN_USER_UPDATE: '修改后台账号',
  ADMIN_USER_RESET_PASSWORD: '重置后台账号密码',
  ADMIN_PASSWORD_CHANGE: '修改自己的密码',
  CONFIG_UPDATE: '修改业务参数',
  DEVICE_CREATE: '单台录入',
  DEVICE_IMPORT: '批量导入',
  DEVICE_PRINT_EXPORT: '导出印刷文件',
  ALARM_HANDLE: '处理告警',
  COMMAND_EXPORT: '导出指令流水',
  DEVICE_FORCE_UNBIND: '强制解绑',
  DEVICE_RESET_CODE: '重置激活码',
  DEVICE_DISABLE: '禁用设备',
  DEVICE_ENABLE: '启用设备',
  DEVICE_REPLACE_PART: '换件',
  DEVICE_SELF_CHECK: '设备自检',
  USER_BAN: '封禁用户',
  USER_UNBAN: '解封用户',
}

export const TARGET_LABEL: Record<string, string> = {
  ADMIN_USER: '后台账号',
  ALARM: '告警',
  APP_USER: '小程序用户',
  CONTROL_COMMAND: '指令',
  DEVICE: '设备',
  IMPORT_TASK: '导入任务',
  SYSTEM_CONFIG: '业务参数',
}

/** 对象：设备 #12 / 业务参数 member.max_per_device / —；设备与用户可链到详情 */
export function targetText(log: Pick<OperationLog, 'targetType' | 'targetId'>): string {
  if (!log.targetType && !log.targetId) return '—'
  const type = log.targetType ? (TARGET_LABEL[log.targetType] ?? log.targetType) : ''
  if (!log.targetId) return type
  return log.targetType === 'SYSTEM_CONFIG' ? `${type} ${log.targetId}` : `${type} #${log.targetId}`
}

export function targetRoute(
  log: Pick<OperationLog, 'targetType' | 'targetId'>,
): { name: string; params: { id: string } } | null {
  if (!log.targetId || !/^\d+$/.test(log.targetId)) return null
  if (log.targetType === 'DEVICE') return { name: 'device-detail', params: { id: log.targetId } }
  if (log.targetType === 'APP_USER') return { name: 'user-detail', params: { id: log.targetId } }
  return null
}

/** 明细：键值逐行，值为对象时转成 JSON；没有明细为空数组 */
export function detailLines(detail: OperationLog['detail']): string[] {
  if (!detail) return []
  return Object.entries(detail).map(
    ([k, v]) => `${k}：${v !== null && typeof v === 'object' ? JSON.stringify(v) : String(v)}`,
  )
}

export interface LogFilters {
  adminId: string
  action: string
  targetId: string
  from: string
  to: string
  page: number
}

export const EMPTY_LOG_FILTERS: LogFilters = {
  adminId: '',
  action: '',
  targetId: '',
  from: '',
  to: '',
  page: 1,
}

export function logParams(f: LogFilters, size: number): Record<string, string | number> {
  const p: Record<string, string | number> = { page: f.page, size }
  if (/^[1-9]\d*$/.test(f.adminId)) p.adminId = Number(f.adminId)
  if (f.action) p.action = f.action
  const target = f.targetId.trim()
  if (target) p.targetId = target
  const range = dayRange([f.from, f.to])
  if (range) Object.assign(p, range)
  return p
}
