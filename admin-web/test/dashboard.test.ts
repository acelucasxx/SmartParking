// ADM-09：仪表盘的数字格式、占比、在线分布分段、今日成功率
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import {
  LABEL_MIN_SHARE,
  SUCCESS_TARGET,
  commandSummary,
  compact,
  percentText,
  segments,
  share,
} from '../src/dashboard/stats.ts'

test('大数字：千分位，≥ 10 万用“万”', () => {
  assert.equal(compact(0), '0')
  assert.equal(compact(1284), '1,284')
  assert.equal(compact(99_999), '99,999')
  assert.equal(compact(100_000), '10万')
  assert.equal(compact(128_400), '12.8万')
  assert.equal(compact(1_234_567), '123万')
  assert.equal(compact(NaN), '—')
})

test('占比：一位小数，分母为 0 为 —', () => {
  assert.equal(share(860, 1200), 71.7)
  assert.equal(share(1, 3), 33.3)
  assert.equal(share(0, 5), 0)
  assert.equal(share(3, 0), null)
  assert.equal(percentText(71.7), '71.7%')
  assert.equal(percentText(null), '—')
})

test('在线分布：固定顺序，0 的段不画，太窄的不印占比', () => {
  const s = segments({ total: 1200, bound: 860, online: 790, sleep: 40, offline: 30, fault: 2 })
  assert.deepEqual(
    s.map((x) => [x.key, x.label, x.count, x.share, x.showLabel]),
    [
      ['ONLINE', '在线', 790, 91.9, true],
      ['SLEEP', '休眠', 40, 4.7, false],
      ['OFFLINE', '离线', 30, 3.5, false],
    ],
  )
  assert.deepEqual(
    segments({ total: 10, bound: 2, online: 0, sleep: 0, offline: 2, fault: 0 }).map((x) => [
      x.key,
      x.share,
    ]),
    [['OFFLINE', 100]],
  )
  assert.deepEqual(segments({ total: 10, bound: 0, online: 0, sleep: 0, offline: 0, fault: 0 }), [])
  // 刚好 8% 印占比
  const edge = segments({ total: 100, bound: 100, online: 84, sleep: 8, offline: 8, fault: 0 })
  assert.equal(LABEL_MIN_SHARE, 8)
  assert.deepEqual(
    edge.map((x) => x.showLabel),
    [true, true, true],
  )
  const below = segments({ total: 1000, bound: 1000, online: 921, sleep: 79, offline: 0, fault: 0 })
  assert.deepEqual(
    below.map((x) => [x.share, x.showLabel]),
    [
      [92.1, true],
      [7.9, false],
    ],
  )
})

test('今日成功率：没有指令显示 —；低于 99% 提醒，向下取一位小数', () => {
  assert.equal(SUCCESS_TARGET, 0.99)
  assert.deepEqual(commandSummary({ total: 0, success: 0, successRate: 0 }), {
    rate: '—',
    belowTarget: false,
    failed: 0,
  })
  assert.deepEqual(commandSummary({ total: 3412, success: 3398, successRate: 3398 / 3412 }), {
    rate: '99.5%',
    belowTarget: false,
    failed: 14,
  })
  assert.deepEqual(commandSummary({ total: 100, success: 99, successRate: 0.99 }), {
    rate: '99%',
    belowTarget: false,
    failed: 1,
  })
  // 98.96% 不能显示成 99.0% 又标低于目标
  assert.deepEqual(commandSummary({ total: 10000, success: 9896, successRate: 0.9896 }), {
    rate: '98.9%',
    belowTarget: true,
    failed: 104,
  })
  assert.deepEqual(commandSummary({ total: 5, success: 5, successRate: 1 }), {
    rate: '100%',
    belowTarget: false,
    failed: 0,
  })
})

test('成功率目标与 PRD 一致（≥ 99%）', () => {
  const prd = readFileSync(new URL('../../docs/prd/PRD.md', import.meta.url), 'utf8')
  assert.match(prd, /在线设备远程控制成功率 \| ≥ 99%/)
})
