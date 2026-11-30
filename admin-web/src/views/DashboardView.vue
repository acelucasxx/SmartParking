<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { get } from '@/api/http'
import {
  type Dashboard,
  REFRESH_MS,
  SUCCESS_TARGET,
  commandSummary,
  compact,
  percentText,
  segments,
  share,
} from '@/dashboard/stats'
import {
  RECENT_LIMIT,
  alarmChip,
  commandLine,
  failureText,
  pendingCount,
  recentFailures,
  todayInShanghai,
} from '@/dashboard/recent'
import type { Alarm, CommandAudit, Paged } from '@/devices/types'
import PageHeader from '@/shell/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { dayRange, formatDateTime } from '@/utils/format'

/**
 * 仪表盘（ADM-09，PRD 6.2；UI 改版见后台设计稿）：设备总数与已绑定设备在线率、今日指令成功率、未处理告警；
 * 已绑定设备在线分布；待处理告警与今天失败的指令各取最近几条。每分钟自动刷新；数字与列表可点进对应页面（按权限点）。
 */
const auth = useAuthStore()
const data = ref<Dashboard | null>(null)
const loading = ref(false)
const error = ref('')
const updatedAt = ref<string | null>(null)
const alarms = ref<Alarm[] | null>(null)
const failures = ref<CommandAudit[] | null>(null)
let timer: number | undefined

const canDevices = computed(() => auth.can('device:view'))
const canCommands = computed(() => auth.can('command:view'))
const canAlarms = computed(() => auth.can('alarm:view'))

async function loadAlarms() {
  if (!canAlarms.value) return
  try {
    const page = await get<Paged<Alarm>>(
      '/alarms',
      { status: 'OPEN', page: 1, size: RECENT_LIMIT },
      { silent: true },
    )
    alarms.value = page.items
  } catch {
    // 列表是辅助信息，失败时保留上一次的内容
  }
}

async function loadFailures() {
  if (!canCommands.value) return
  const today = todayInShanghai()
  const range = dayRange([today, today]) ?? {}
  const params = (status: string) => ({ ...range, status, page: 1, size: RECENT_LIMIT })
  try {
    const [failed, timedOut] = await Promise.all([
      get<Paged<CommandAudit>>('/commands', params('FAILED'), { silent: true }),
      get<Paged<CommandAudit>>('/commands', params('TIMEOUT'), { silent: true }),
    ])
    failures.value = recentFailures(failed.items, timedOut.items)
  } catch {
    // 同上
  }
}

async function load() {
  loading.value = true
  try {
    const [dashboard] = await Promise.all([
      get<Dashboard>('/dashboard', undefined, { silent: true }),
      loadAlarms(),
      loadFailures(),
    ])
    data.value = dashboard
    error.value = ''
    updatedAt.value = new Date().toISOString()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function schedule() {
  window.clearTimeout(timer)
  timer = window.setTimeout(async () => {
    // 页面在后台时不刷新，回到前台再刷
    if (document.visibilityState === 'visible') await load()
    schedule()
  }, REFRESH_MS)
}

function onVisible() {
  if (document.visibilityState === 'visible') void load()
}

onMounted(() => {
  void load()
  schedule()
  document.addEventListener('visibilitychange', onVisible)
})
onBeforeUnmount(() => {
  window.clearTimeout(timer)
  document.removeEventListener('visibilitychange', onVisible)
})

const segs = computed(() => (data.value ? segments(data.value.devices) : []))
const cmd = computed(() => (data.value ? commandSummary(data.value.commandsToday) : null))
const onlineRate = computed(() =>
  data.value ? percentText(share(data.value.devices.online, data.value.devices.bound)) : '—',
)
const todayQuery = computed(() => ({ from: todayInShanghai(), to: todayInShanghai() }))
const subtitle = computed(() =>
  updatedAt.value
    ? `${formatDateTime(updatedAt.value).slice(11)} 更新 · 每分钟自动刷新`
    : '每分钟自动刷新',
)

/** 有权限时整张卡片可点（链接），否则只是展示 */
function tileTag(allowed: boolean) {
  return allowed ? 'router-link' : 'div'
}
</script>

<template>
  <div v-loading="loading && !data" class="dashboard">
    <PageHeader title="仪表盘" :subtitle="subtitle">
      <el-button type="primary" plain :loading="loading" @click="load">刷新</el-button>
    </PageHeader>

    <el-alert v-if="error && !data" :title="error" type="error" :closable="false" show-icon>
      <el-button size="small" @click="load">重试</el-button>
    </el-alert>

    <template v-if="data">
      <div class="kpis">
        <component
          :is="tileTag(canDevices)"
          :to="{ name: 'devices' }"
          class="tile"
          :class="{ 'tile--link': canDevices }"
        >
          <span class="tile__label">设备总数</span>
          <span class="tile__value">{{ compact(data.devices.total) }}</span>
          <span class="tile__sub"
            >已绑定 {{ compact(data.devices.bound) }} · 待激活
            {{ compact(pendingCount(data.devices)) }}</span
          >
        </component>

        <component
          :is="tileTag(canDevices)"
          :to="{ name: 'devices', query: { bindStatus: 'BOUND', onlineState: 'ONLINE' } }"
          class="tile"
          :class="{ 'tile--link': canDevices }"
        >
          <span class="tile__label">已绑定设备在线率</span>
          <span class="tile__value">{{ onlineRate }}</span>
          <span class="chip chip--good">在线 {{ compact(data.devices.online) }} 台</span>
        </component>

        <component
          :is="tileTag(canCommands)"
          :to="{ name: 'commands', query: todayQuery }"
          class="tile"
          :class="{ 'tile--link': canCommands }"
        >
          <span class="tile__label">今日指令成功率</span>
          <span class="tile__value">{{ cmd?.rate }}</span>
          <span v-if="cmd?.belowTarget" class="chip chip--warn"
            >低于目标 {{ SUCCESS_TARGET * 100 }}% · 失败 / 超时 {{ cmd.failed }}</span
          >
          <span v-else-if="data.commandsToday.total" class="tile__sub"
            >{{ compact(data.commandsToday.total) }} 次 · 失败 / 超时 {{ cmd?.failed }}</span
          >
          <span v-else class="tile__sub">今天还没有已完成的指令</span>
        </component>

        <component
          :is="tileTag(canAlarms)"
          :to="{ name: 'alarms' }"
          class="tile"
          :class="{ 'tile--link': canAlarms }"
        >
          <span class="tile__label">未处理告警</span>
          <span class="tile__value">{{ compact(data.openAlarms) }}</span>
          <span v-if="data.openAlarms" class="chip chip--bad"
            >待处理{{ canAlarms ? ' · 去处理 ›' : '' }}</span
          >
          <span v-else class="tile__sub">暂无未处理告警</span>
        </component>
      </div>

      <section class="card">
        <div class="card__head">
          <h2>已绑定设备在线分布</h2>
          <span class="muted"
            >共 {{ compact(data.devices.bound) }} 台 · 电机故障
            {{ compact(data.devices.fault) }} 台（与在线状态重叠计数）</span
          >
        </div>
        <div
          v-if="segs.length"
          class="seg"
          role="img"
          :aria-label="segs.map((s) => `${s.label} ${s.count} 台，${s.share}%`).join('；')"
        >
          <component
            :is="tileTag(canDevices)"
            v-for="s in segs"
            :key="s.key"
            :to="{ name: 'devices', query: { bindStatus: 'BOUND', onlineState: s.key } }"
            class="seg__part"
            :class="`seg__part--${s.key.toLowerCase()}`"
            :style="{ flexGrow: s.count }"
            :title="`${s.label} ${s.count} 台（${s.share}%）`"
          >
            <span v-if="s.showLabel" class="seg__text">{{ s.share }}%</span>
          </component>
        </div>
        <div v-else class="muted">还没有已绑定的设备</div>
        <div class="legend">
          <span v-for="s in segs" :key="s.key" class="legend__item">
            <span class="swatch" :class="`seg__part--${s.key.toLowerCase()}`"></span>
            {{ s.label }} <b>{{ compact(s.count) }}</b> 台 · {{ s.share }}%
          </span>
        </div>
        <p class="muted note">休眠 = 暂时无法远程控制，可用蓝牙；离线 = 超过 24 小时没有上行。</p>
      </section>

      <div class="lists">
        <section v-if="canAlarms" class="card">
          <div class="card__head">
            <h2>待处理告警</h2>
            <router-link :to="{ name: 'alarms' }" class="more">全部告警 ›</router-link>
          </div>
          <ul v-if="alarms && alarms.length" class="rows">
            <li v-for="a in alarms" :key="a.id">
              <component
                :is="tileTag(canDevices)"
                :to="{ name: 'device-detail', params: { id: a.deviceId } }"
                class="row"
              >
                <span class="chip" :class="`chip--${alarmChip(a).tone}`">{{
                  alarmChip(a).text
                }}</span>
                <span class="row__main num">{{ a.sn }}</span>
                <span class="row__meta num"
                  >{{ formatDateTime(a.lastAt).slice(5)
                  }}{{ a.count > 1 ? ` · ${a.count} 次` : '' }}</span
                >
              </component>
            </li>
          </ul>
          <p v-else-if="alarms" class="muted empty">暂无未处理告警</p>
        </section>

        <section v-if="canCommands" class="card">
          <div class="card__head">
            <h2>今天失败的指令</h2>
            <router-link :to="{ name: 'commands', query: todayQuery }" class="more"
              >指令审计 ›</router-link
            >
          </div>
          <ul v-if="failures && failures.length" class="rows">
            <li v-for="c in failures" :key="c.id" class="row">
              <span class="chip chip--danger">{{ failureText(c) }}</span>
              <span class="row__main"
                ><b>{{ commandLine(c).action }}</b
                ><span class="muted"> · {{ c.sn }} · {{ commandLine(c).who }}</span></span
              >
              <span class="row__meta num">{{ formatDateTime(c.issuedAt).slice(11) }}</span>
            </li>
          </ul>
          <p v-else-if="failures" class="muted empty">今天没有失败或超时的指令</p>
        </section>
      </div>
    </template>
  </div>
</template>

<style scoped>
.dashboard {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.dashboard > :deep(.page-header) {
  margin-bottom: 4px;
}
.kpis {
  display: grid;
  /* 4 个指标一行；窄屏 2 × 2，避免 3 + 1 落单 */
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
}
@media (max-width: 1100px) {
  .kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.tile {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  padding: 20px;
  border-radius: var(--sp-radius-card);
  background: var(--sp-surface);
  box-shadow: var(--sp-shadow-card);
  color: inherit;
  text-decoration: none;
}
.tile--link:hover {
  box-shadow:
    0 0 0 1px var(--sp-brand-3),
    var(--sp-shadow-card);
}
.tile--link:focus-visible {
  outline: 2px solid var(--sp-brand);
  outline-offset: 2px;
}
.tile__label {
  font-size: 13px;
  color: var(--sp-text-3);
}
.tile__value {
  font-size: 34px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--sp-text);
  font-variant-numeric: tabular-nums;
}
.tile__sub {
  font-size: 13px;
  color: var(--sp-text-3);
}
.chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 10px;
  border-radius: 999px;
  font-size: 12px;
  line-height: 22px;
  white-space: nowrap;
}
.chip::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}
.chip--good {
  background: var(--sp-good-bg);
  color: var(--sp-good-text);
}
.chip--warn,
.chip--warning {
  background: var(--sp-warn-bg);
  color: var(--sp-warn-text);
}
.chip--bad,
.chip--danger {
  background: var(--sp-bad-bg);
  color: var(--sp-bad-text);
}
.card {
  padding: 20px 24px;
  border-radius: var(--sp-radius-card);
  background: var(--sp-surface);
  box-shadow: var(--sp-shadow-card);
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}
.card__head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: baseline;
  gap: 8px;
}
h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: var(--sp-text);
}
.more {
  font-size: 13px;
  color: var(--sp-link);
  text-decoration: none;
}
.seg {
  display: flex;
  gap: 2px;
  height: 28px;
}
.seg__part {
  display: flex;
  align-items: center;
  min-width: 6px;
  padding: 0 8px;
  overflow: hidden;
  font-size: 12px;
  font-weight: 600;
  text-decoration: none;
  box-sizing: border-box;
}
.seg__part:first-child {
  border-radius: 4px 0 0 4px;
}
.seg__part:last-child {
  border-radius: 0 4px 4px 0;
}
.seg__part:only-child {
  border-radius: 4px;
}
.seg__part:focus-visible {
  outline: 2px solid var(--sp-brand);
  outline-offset: 2px;
}
.seg__part--online {
  background: var(--sp-good);
  color: #fff;
}
.seg__part--sleep {
  background: var(--sp-warn);
  color: #0b0b0b;
}
.seg__part--offline {
  background: var(--sp-off);
  color: #fff;
}
.seg__text {
  white-space: nowrap;
}
.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  font-size: 13px;
  color: var(--sp-text-2);
}
.legend__item {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-variant-numeric: tabular-nums;
}
.swatch {
  width: 10px;
  height: 10px;
  padding: 0;
  border-radius: 2px;
}
.note {
  margin: 0;
}
.lists {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(380px, 1fr));
  gap: 16px;
}
.rows {
  margin: 0;
  padding: 0;
  list-style: none;
}
.row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 0;
  border-top: 1px solid var(--sp-divider);
  color: var(--sp-text-2);
  text-decoration: none;
}
.rows li:first-child .row,
.rows li.row:first-child {
  border-top: 0;
}
a.row:hover .row__main {
  color: var(--sp-link);
}
.row__main {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--sp-text);
}
.row__meta {
  flex: none;
  font-size: 13px;
  color: var(--sp-text-3);
}
.muted {
  font-size: 13px;
  color: var(--sp-text-3);
}
.empty {
  margin: 0;
  padding: 12px 0 4px;
}
.num {
  font-variant-numeric: tabular-nums;
}
</style>
