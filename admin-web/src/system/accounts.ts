import type { AdminRole } from '../auth/types.ts'

/**
 * 系统设置 · 账号（ADM-08）的前端规则，与服务端一致（docs/biz/admin-auth.md“账号与角色”）。
 * 不依赖 Vue，可在 Node 里直接单测。
 */
export interface AdminAccount {
  id: number
  username: string
  displayName: string
  role: AdminRole
  status: 'ACTIVE' | 'DISABLED'
  lockedUntil?: string | null
  lastLoginAt?: string | null
  createdAt: string
}

export const ROLES: AdminRole[] = ['SUPER_ADMIN', 'OPS', 'SUPPORT']

/** 用户名：小写字母开头的 3–32 位小写字母、数字或下划线 */
export function usernameProblem(username: string): string | null {
  const u = username.trim()
  if (!u) return '请输入用户名'
  if (!/^[a-z][a-z0-9_]{2,31}$/.test(u))
    return '用户名为小写字母开头的 3–32 位小写字母、数字或下划线'
  return null
}

/** 名称：去首尾空白后 1–32 个字符 */
export function displayNameProblem(name: string): string | null {
  const n = Array.from(name.trim()).length
  if (n === 0) return '请输入名称'
  if (n > 32) return '名称最多 32 个字'
  return null
}

/**
 * 修改账号的请求体：只发有变化的字段。不能停用自己或修改自己的角色（服务端 10003），前端先拦下。
 * @returns 合法时 patch（无变化为 null），否则提示
 */
export function accountPatch(
  original: Pick<AdminAccount, 'id' | 'displayName' | 'role' | 'status'>,
  form: { displayName: string; role: AdminRole; status: AdminAccount['status'] },
  selfId: number | undefined,
):
  | { ok: true; patch: Partial<Pick<AdminAccount, 'displayName' | 'role' | 'status'>> | null }
  | { ok: false; message: string } {
  const problem = displayNameProblem(form.displayName)
  if (problem) return { ok: false, message: problem }
  const self = original.id === selfId
  if (self && form.role !== original.role) return { ok: false, message: '不能修改自己的角色' }
  if (self && form.status !== original.status) return { ok: false, message: '不能停用自己的账号' }
  const patch: Partial<Pick<AdminAccount, 'displayName' | 'role' | 'status'>> = {}
  const name = form.displayName.trim()
  if (name !== original.displayName) patch.displayName = name
  if (form.role !== original.role) patch.role = form.role
  if (form.status !== original.status) patch.status = form.status
  return { ok: true, patch: Object.keys(patch).length ? patch : null }
}

/** 是否处于锁定中（连续输错 5 次锁定 15 分钟） */
export function locked(account: Pick<AdminAccount, 'lockedUntil'>, now: number): boolean {
  return !!account.lockedUntil && Date.parse(account.lockedUntil) > now
}
