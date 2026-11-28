/**
 * 系统设置 · 业务参数（ADM-08）的前端校验，与服务端一致（docs/biz/admin-auth.md“业务参数”）。
 * 休眠窗口必须大于定时查询间隔（PRD 8.5），离线窗口换算成分钟后必须大于休眠窗口。不依赖 Vue，可在 Node 里直接单测。
 */
export interface SystemConfig {
  key: string
  value: string
  valueType: 'INT' | 'STRING' | 'BOOL'
  description: string
  updatedBy?: string | null
  updatedAt: string
}

interface Rule {
  min: number
  max: number
  unit: string
}

export const RULES: Record<string, Rule> = {
  'member.max_per_device': { min: 1, max: 20, unit: '人' },
  'card.ttl_hours': { min: 1, max: 168, unit: '小时' },
  'command.timeout_seconds': { min: 5, max: 60, unit: '秒' },
  'online.sleep_minutes': { min: 2, max: 120, unit: '分钟' },
  'online.offline_hours': { min: 1, max: 168, unit: '小时' },
  'status_poll.interval_minutes': { min: 1, max: 60, unit: '分钟' },
}

export function ruleText(key: string): string {
  const r = RULES[key]
  return r ? `${r.min}–${r.max} ${r.unit}` : ''
}

/**
 * @param all 当前全部参数（用于跨参数检查），键 → 值
 * @returns 不合法时的提示，合法为 null
 */
export function configProblem(
  config: Pick<SystemConfig, 'key' | 'valueType'>,
  raw: string,
  all: Record<string, string>,
): string | null {
  const value = raw.trim()
  if (config.valueType === 'BOOL')
    return value === 'true' || value === 'false' ? null : '请选择是或否'
  if (config.valueType === 'STRING') return value ? null : '请输入值'
  if (!/^-?\d+$/.test(value)) return '请输入整数'
  const n = Number(value)
  const rule = RULES[config.key]
  if (rule && (n < rule.min || n > rule.max)) return `取值范围 ${ruleText(config.key)}`
  const num = (k: string) => Number(all[k])
  switch (config.key) {
    case 'online.sleep_minutes':
      if (n <= num('status_poll.interval_minutes'))
        return `休眠窗口须大于定时查询间隔（当前 ${all['status_poll.interval_minutes']} 分钟）`
      if (n >= num('online.offline_hours') * 60)
        return `休眠窗口须小于离线窗口（当前 ${all['online.offline_hours']} 小时）`
      return null
    case 'online.offline_hours':
      if (n * 60 <= num('online.sleep_minutes'))
        return `离线窗口须大于休眠窗口（当前 ${all['online.sleep_minutes']} 分钟）`
      return null
    case 'status_poll.interval_minutes':
      if (n >= num('online.sleep_minutes'))
        return `定时查询间隔须小于休眠窗口（当前 ${all['online.sleep_minutes']} 分钟）`
      return null
    default:
      return null
  }
}
