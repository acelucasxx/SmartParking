// 后台框架（侧边栏、顶栏）的纯逻辑，见 docs/design/design-system.md 与后台设计稿
import type { MenuItem } from '../auth/access.ts'

export interface Crumb {
  title: string
  /** 可点击时的路径；当前页为 undefined */
  path?: string
}

/**
 * 顶栏面包屑：首页 / 菜单 / 当前页。
 * 详情页（meta.activeMenu 指向某个菜单）显示为“菜单 / 详情”，菜单项可点回列表；菜单页本身只显示“首页 / 菜单”。
 */
export function breadcrumb(
  current: { path: string; title?: string; activeMenu?: string },
  menu: readonly Pick<MenuItem, 'path' | 'title'>[],
): Crumb[] {
  const crumbs: Crumb[] = [{ title: '首页', path: '/' }]
  const parent = current.activeMenu ? menu.find((m) => m.path === current.activeMenu) : undefined
  if (parent) crumbs.push({ title: parent.title, path: parent.path })
  if (current.title) crumbs.push({ title: current.title })
  return crumbs
}

/** 侧边栏“告警中心”的未处理数：0 不显示，超过 99 显示 99+ */
export function badgeText(total: number | null | undefined): string {
  if (!total || total <= 0 || !Number.isFinite(total)) return ''
  return total > 99 ? '99+' : String(Math.floor(total))
}

/** 顶栏头像里的字：显示名的第一个字（含中文、字母），空名用“管” */
export function avatarInitial(displayName: string | null | undefined): string {
  const name = (displayName ?? '').trim()
  return name ? Array.from(name)[0]!.toUpperCase() : '管'
}
