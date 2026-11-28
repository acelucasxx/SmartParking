// ADM-08：账号规则、业务参数校验、操作日志的文案与参数
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import {
  accountPatch,
  displayNameProblem,
  locked,
  usernameProblem,
} from '../src/system/accounts.ts'
import { RULES, configProblem, ruleText } from '../src/system/configs.ts'
import {
  ACTION_LABEL,
  EMPTY_LOG_FILTERS,
  TARGET_LABEL,
  detailLines,
  logParams,
  targetRoute,
  targetText,
} from '../src/system/logs.ts'

test('用户名与名称', () => {
  assert.equal(usernameProblem('ops01'), null)
  assert.equal(usernameProblem(' kefu_li '), null)
  assert.equal(usernameProblem(''), '请输入用户名')
  for (const bad of ['Ops01', '1ops', 'op', 'ops-01', 'a'.repeat(33), '运维']) {
    assert.equal(usernameProblem(bad), '用户名为小写字母开头的 3–32 位小写字母、数字或下划线', bad)
  }
  assert.equal(usernameProblem('a'.repeat(32)), null)
  assert.equal(displayNameProblem('  '), '请输入名称')
  assert.equal(displayNameProblem('运'.repeat(32)), null)
  assert.equal(displayNameProblem('运'.repeat(33)), '名称最多 32 个字')
  assert.equal(displayNameProblem('🙂'.repeat(32)), null, '按字符计')
})

test('修改账号：只发变化的字段；不能改自己的角色或停用自己', () => {
  const a = { id: 2, displayName: '运维小王', role: 'OPS' as const, status: 'ACTIVE' as const }
  assert.deepEqual(
    accountPatch(a, { displayName: ' 运维小王 ', role: 'OPS', status: 'ACTIVE' }, 1),
    { ok: true, patch: null },
  )
  assert.deepEqual(
    accountPatch(a, { displayName: '小王', role: 'SUPPORT', status: 'DISABLED' }, 1),
    {
      ok: true,
      patch: { displayName: '小王', role: 'SUPPORT', status: 'DISABLED' },
    },
  )
  assert.deepEqual(accountPatch(a, { displayName: '', role: 'OPS', status: 'ACTIVE' }, 1), {
    ok: false,
    message: '请输入名称',
  })
  // 自己
  assert.deepEqual(
    accountPatch(a, { displayName: '运维小王', role: 'SUPER_ADMIN', status: 'ACTIVE' }, 2),
    { ok: false, message: '不能修改自己的角色' },
  )
  assert.deepEqual(
    accountPatch(a, { displayName: '运维小王', role: 'OPS', status: 'DISABLED' }, 2),
    { ok: false, message: '不能停用自己的账号' },
  )
  assert.deepEqual(
    accountPatch(a, { displayName: '王', role: 'OPS', status: 'ACTIVE' }, 2),
    { ok: true, patch: { displayName: '王' } },
    '自己可以改名称',
  )
  assert.equal(
    accountPatch(a, { displayName: '王', role: 'OPS', status: 'ACTIVE' }, undefined).ok,
    true,
  )
})

test('锁定中：lockedUntil 晚于当前', () => {
  const now = Date.parse('2026-11-29T10:00:00+08:00')
  assert.equal(locked({ lockedUntil: '2026-11-29T10:05:00+08:00' }, now), true)
  assert.equal(locked({ lockedUntil: '2026-11-29T10:00:00+08:00' }, now), false)
  assert.equal(locked({ lockedUntil: null }, now), false)
})

const ALL = {
  'member.max_per_device': '5',
  'card.ttl_hours': '24',
  'command.timeout_seconds': '15',
  'online.sleep_minutes': '10',
  'online.offline_hours': '24',
  'status_poll.interval_minutes': '5',
}
const int = (key: string) => ({ key, valueType: 'INT' as const })

test('业务参数：范围与服务端一致', () => {
  // 与 V6 迁移的参数一一对应
  const seed = readFileSync(
    new URL('../../server/app/src/main/resources/db/migration/V6__seed.sql', import.meta.url),
    'utf8',
  )
  const keys = [...seed.matchAll(/\('([a-z_.]+)', '\d+', 'INT'/g)].map((m) => m[1])
  assert.deepEqual(Object.keys(RULES).sort(), [...keys].sort())
  assert.equal(ruleText('card.ttl_hours'), '1–168 小时')
  assert.equal(ruleText('unknown'), '')
  assert.equal(configProblem(int('member.max_per_device'), '20', ALL), null)
  assert.equal(configProblem(int('member.max_per_device'), '21', ALL), '取值范围 1–20 人')
  assert.equal(configProblem(int('member.max_per_device'), '0', ALL), '取值范围 1–20 人')
  assert.equal(configProblem(int('command.timeout_seconds'), '4', ALL), '取值范围 5–60 秒')
  assert.equal(configProblem(int('card.ttl_hours'), '1.5', ALL), '请输入整数')
  assert.equal(configProblem(int('card.ttl_hours'), 'abc', ALL), '请输入整数')
  assert.equal(configProblem(int('card.ttl_hours'), ' 48 ', ALL), null)
  assert.equal(configProblem(int('other.key'), '999', ALL), null, '没有范围的整数参数只检查格式')
  assert.equal(configProblem({ key: 'x', valueType: 'BOOL' }, 'true', ALL), null)
  assert.equal(configProblem({ key: 'x', valueType: 'BOOL' }, 'yes', ALL), '请选择是或否')
  assert.equal(configProblem({ key: 'x', valueType: 'STRING' }, ' ', ALL), '请输入值')
})

test('业务参数：休眠 > 定时查询间隔，离线（分钟）> 休眠', () => {
  assert.equal(configProblem(int('online.sleep_minutes'), '6', ALL), null)
  assert.equal(
    configProblem(int('online.sleep_minutes'), '5', ALL),
    '休眠窗口须大于定时查询间隔（当前 5 分钟）',
  )
  assert.equal(
    configProblem(int('online.sleep_minutes'), '60', { ...ALL, 'online.offline_hours': '1' }),
    '休眠窗口须小于离线窗口（当前 1 小时）',
  )
  assert.equal(
    configProblem(int('online.sleep_minutes'), '59', { ...ALL, 'online.offline_hours': '1' }),
    null,
  )
  assert.equal(configProblem(int('status_poll.interval_minutes'), '9', ALL), null)
  assert.equal(
    configProblem(int('status_poll.interval_minutes'), '10', ALL),
    '定时查询间隔须小于休眠窗口（当前 10 分钟）',
  )
  assert.equal(
    configProblem(int('online.offline_hours'), '1', { ...ALL, 'online.sleep_minutes': '60' }),
    '离线窗口须大于休眠窗口（当前 60 分钟）',
  )
  assert.equal(
    configProblem(int('online.offline_hours'), '2', { ...ALL, 'online.sleep_minutes': '60' }),
    null,
  )
})

test('操作日志：动作文案覆盖服务端全部 @Audited 动作', () => {
  const doc = readFileSync(new URL('../../docs/biz/admin-auth.md', import.meta.url), 'utf8')
  const table = doc.slice(doc.indexOf('目前记录的动作'))
  const actions = [...table.matchAll(/`([A-Z_]{4,})`/g)]
    .map((m) => m[1])
    .filter((a) => a !== 'SUCCESS' && a !== 'FAIL')
  for (const a of new Set(actions)) assert.ok(ACTION_LABEL[a], a)
})

test('操作日志：对象文案与链接', () => {
  assert.equal(targetText({ targetType: 'DEVICE', targetId: '12' }), '设备 #12')
  assert.equal(
    targetText({ targetType: 'SYSTEM_CONFIG', targetId: 'card.ttl_hours' }),
    '业务参数 card.ttl_hours',
  )
  assert.equal(targetText({ targetType: 'NEW_TYPE', targetId: '3' }), 'NEW_TYPE #3')
  assert.equal(targetText({ targetType: 'IMPORT_TASK', targetId: null }), '导入任务')
  assert.equal(targetText({ targetType: null, targetId: null }), '—')
  assert.deepEqual(targetRoute({ targetType: 'DEVICE', targetId: '12' }), {
    name: 'device-detail',
    params: { id: '12' },
  })
  assert.deepEqual(targetRoute({ targetType: 'APP_USER', targetId: '3' }), {
    name: 'user-detail',
    params: { id: '3' },
  })
  assert.equal(targetRoute({ targetType: 'ALARM', targetId: '3' }), null)
  assert.equal(targetRoute({ targetType: 'DEVICE', targetId: 'x' }), null)
  assert.equal(targetRoute({ targetType: 'DEVICE', targetId: null }), null)
  assert.equal(Object.keys(TARGET_LABEL).length, 7)
})

test('操作日志：明细与参数', () => {
  assert.deepEqual(detailLines(null), [])
  assert.deepEqual(detailLines({ changed: false, before: { value: '5' }, rows: 3 }), [
    'changed：false',
    'before：{"value":"5"}',
    'rows：3',
  ])
  assert.deepEqual(detailLines({ note: null }), ['note：null'])
  assert.deepEqual(logParams({ ...EMPTY_LOG_FILTERS }, 20), { page: 1, size: 20 })
  assert.deepEqual(
    logParams(
      {
        adminId: '3',
        action: 'USER_BAN',
        targetId: ' 12 ',
        from: '2026-11-01',
        to: '2026-11-29',
        page: 2,
      },
      50,
    ),
    {
      page: 2,
      size: 50,
      adminId: 3,
      action: 'USER_BAN',
      targetId: '12',
      from: '2026-11-01T00:00:00+08:00',
      to: '2026-11-30T00:00:00+08:00',
    },
  )
  assert.equal(logParams({ ...EMPTY_LOG_FILTERS, adminId: 'x' }, 20).adminId, undefined)
})
