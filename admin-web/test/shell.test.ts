// UI 改版：后台框架的面包屑、告警徽标、头像字
import test from 'node:test'
import assert from 'node:assert/strict'
import { avatarInitial, badgeText, breadcrumb } from '../src/shell/shell.ts'

const MENU = [
  { path: '/devices', title: '设备管理' },
  { path: '/users', title: '用户管理' },
]

test('菜单页的面包屑是“首页 / 菜单”，首页可点', () => {
  assert.deepEqual(breadcrumb({ path: '/devices', title: '设备管理' }, MENU), [
    { title: '首页', path: '/' },
    { title: '设备管理' },
  ])
})

test('详情页挂在所属菜单下，菜单可点回列表', () => {
  assert.deepEqual(
    breadcrumb({ path: '/devices/12', title: '设备详情', activeMenu: '/devices' }, MENU),
    [{ title: '首页', path: '/' }, { title: '设备管理', path: '/devices' }, { title: '设备详情' }],
  )
})

test('activeMenu 不在菜单里（无权限看到）时不显示中间一级', () => {
  assert.deepEqual(
    breadcrumb({ path: '/users/3', title: '用户详情', activeMenu: '/users' }, [MENU[0]!]),
    [{ title: '首页', path: '/' }, { title: '用户详情' }],
  )
})

test('没有标题的页面只显示首页', () => {
  assert.deepEqual(breadcrumb({ path: '/' }, MENU), [{ title: '首页', path: '/' }])
})

test('告警徽标：0 与异常值不显示，超过 99 显示 99+', () => {
  assert.equal(badgeText(0), '')
  assert.equal(badgeText(undefined), '')
  assert.equal(badgeText(null), '')
  assert.equal(badgeText(-1), '')
  assert.equal(badgeText(Number.NaN), '')
  assert.equal(badgeText(3), '3')
  assert.equal(badgeText(99), '99')
  assert.equal(badgeText(100), '99+')
})

test('头像字取显示名第一个字，英文转大写，空名为“管”', () => {
  assert.equal(avatarInitial('王运维'), '王')
  assert.equal(avatarInitial('  li.ops'), 'L')
  assert.equal(avatarInitial(''), '管')
  assert.equal(avatarInitial(null), '管')
  assert.equal(avatarInitial('😀张'), '😀')
})
