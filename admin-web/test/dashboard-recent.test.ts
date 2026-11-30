// UI 改版：仪表盘的待处理告警、今天失败的指令
import test from 'node:test'
import assert from 'node:assert/strict'
import {
  alarmChip,
  commandLine,
  failureText,
  pendingCount,
  recentFailures,
  todayInShanghai,
} from '../src/dashboard/recent.ts'
import type { CommandAudit } from '../src/devices/types.ts'

function cmd(id: number, issuedAt: string, extra: Partial<CommandAudit> = {}): CommandAudit {
  return {
    id,
    deviceId: 1,
    sn: 'SP2612000123',
    operator: { type: 'USER', id: 9, name: '张先生', phoneMasked: '138****8000' },
    role: 'OWNER',
    channel: 'REMOTE',
    action: 'OPEN',
    status: 'FAILED',
    issuedAt,
    ...extra,
  }
}

test('失败与超时合并后按下发时间倒序取前 3 条，重复的只留一次', () => {
  const failed = [cmd(1, '2026-11-30T09:02:00+08:00'), cmd(2, '2026-11-30T06:48:00+08:00')]
  const timedOut = [
    cmd(3, '2026-11-30T07:15:00+08:00', { status: 'TIMEOUT' }),
    cmd(4, '2026-11-30T05:00:00+08:00', { status: 'TIMEOUT' }),
    cmd(1, '2026-11-30T09:02:00+08:00'),
  ]
  assert.deepEqual(
    recentFailures(failed, timedOut).map((c) => c.id),
    [1, 3, 2],
  )
  assert.deepEqual(recentFailures([], []), [])
  assert.equal(recentFailures(failed, timedOut, 10).length, 4)
})

test('失败原因优先用结果码，否则按状态', () => {
  assert.equal(failureText({ status: 'FAILED', resultCode: 'OBSTRUCTED' }), '遇阻')
  assert.equal(failureText({ status: 'TIMEOUT', resultCode: 'TIMEOUT' }), '15 秒未到位')
  assert.equal(failureText({ status: 'FAILED', resultCode: 'OFFLINE' }), '链路中断未送达')
  assert.equal(failureText({ status: 'TIMEOUT', resultCode: null }), '超时')
  assert.equal(failureText({ status: 'FAILED', resultCode: 'SOMETHING_NEW' }), '失败')
})

test('指令说明：动作与“角色 脱敏手机号”，后台账号用姓名', () => {
  assert.deepEqual(commandLine(cmd(1, '2026-11-30T09:00:00+08:00')), {
    action: '抬杆',
    who: '主人 138****8000',
  })
  assert.deepEqual(
    commandLine(
      cmd(2, '2026-11-30T09:00:00+08:00', {
        role: 'ADMIN',
        action: 'QUERY_VERSION',
        operator: { type: 'ADMIN', id: 1, name: '王运维' },
      }),
    ),
    { action: '查询版本', who: '后台 王运维' },
  )
})

test('告警：严重为红、警告为琥珀，类型转文案', () => {
  assert.deepEqual(alarmChip({ type: 'MOTOR_FAULT', level: 'CRITICAL' }), {
    text: '电机故障',
    tone: 'danger',
  })
  assert.deepEqual(alarmChip({ type: 'OFFLINE_24H', level: 'WARNING' }), {
    text: '离线超 24 小时',
    tone: 'warning',
  })
  assert.equal(alarmChip({ type: 'NEW_TYPE', level: 'WARNING' }).text, 'NEW_TYPE')
})

test('待激活台数不为负；“今天”按东八区', () => {
  assert.equal(pendingCount({ total: 1248, bound: 1200 }), 48)
  assert.equal(pendingCount({ total: 0, bound: 0 }), 0)
  assert.equal(pendingCount({ total: 3, bound: 5 }), 0)
  // UTC 11-29 16:30 = 东八区 11-30 00:30
  assert.equal(todayInShanghai(Date.parse('2026-11-29T16:30:00Z')), '2026-11-30')
  assert.equal(todayInShanghai(Date.parse('2026-11-29T15:59:00Z')), '2026-11-29')
})
