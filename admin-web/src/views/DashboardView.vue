<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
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
import { useAuthStore } from '@/stores/auth'
import { formatDateTime } from '@/utils/format'

/**
 * 仪表盘（ADM-09，PRD 6.2）：设备总数、已激活数、在线 / 休眠 / 离线 / 故障分布；今日指令数与成功率；未处理告警数。
 * 每分钟自动刷新；数字可点进对应的筛选列表（按权限点）。
 */
const router = useRouter()
const auth = useAuthStore()
const data = ref<Dashboard | null>(null)
const loading = ref(false)
const error = ref('')
const updatedAt = ref<string | null>(null)
let timer: number | undefined

async function load() {
  loading.value = true
  try {
    data.value = await get<Dashboard>('/dashboard', undefined, { silent: true })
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
const canDevices = computed(() => auth.can('device:view'))
const canCommands = computed(() => auth.can('command:view'))
const canAlarms = computed(() => auth.can('alarm:view'))

function today(): string {
  return new Date(Date.now() + 8 * 3_600_000).toISOString().slice(0, 10)
}

function goDevices(query: Record<string, string>) {
  if (canDevices.value) router.push({ name: 'devices', query })
}
</script>

<template>
  <div v-loading="loading && !data">
    <div class="bar">
      <span class="muted">{{
        updatedAt ? `更新于 ${formatDateTime(updatedAt, true)}，每分钟自动刷新` : ''
      }}</span>
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-alert v-if="error && !data" :title="error" type="error" :closable="false" show-icon>
      <el-button size="small" @click="load">重试</el-button>
    </el-alert>

    <template v-if="data">
      <!-- KPI 行 -->
      <div class="kpis">
        <div class="tile" :class="{ clickable: canDevices }" @click="goDevices({})">
          <div class="tile__label">设备总数</div>
          <div class="tile__value">{{ compact(data.devices.total) }}</div>
          <div class="tile__sub">
            已激活 {{ compact(data.devices.bound) }}（{{
              percentText(share(data.devices.bound, data.devices.total))
            }}）
          </div>
        </div>
        <div
          class="tile"
          :class="{ clickable: canDevices }"
          @click="goDevices({ bindStatus: 'BOUND', onlineState: 'ONLINE' })"
        >
          <div class="tile__label">在线设备</div>
          <div class="tile__value">{{ compact(data.devices.online) }}</div>
          <div class="tile__sub">
            占已激活 {{ percentText(share(data.devices.online, data.devices.bound)) }}
          </div>
        </div>
        <div
          class="tile"
          :class="{ clickable: canCommands }"
          @click="
            canCommands && router.push({ name: 'commands', query: { from: today(), to: today() } })
          "
        >
          <div class="tile__label">今日指令成功率</div>
          <div class="tile__value">{{ cmd?.rate }}</div>
          <div class="tile__sub">
            <template v-if="data.commandsToday.total">
              {{ compact(data.commandsToday.success) }} /
              {{ compact(data.commandsToday.total) }} 条成功
            </template>
            <template v-else>今日还没有已完成的指令</template>
          </div>
          <div v-if="cmd?.belowTarget" class="tile__warn">
            <span class="warn-icon" aria-hidden="true">!</span>低于目标
            {{ SUCCESS_TARGET * 100 }}%，失败 / 超时 {{ cmd.failed }} 条
          </div>
        </div>
        <div
          class="tile"
          :class="{ clickable: canAlarms }"
          @click="canAlarms && router.push({ name: 'alarms' })"
        >
          <div class="tile__label">未处理告警</div>
          <div class="tile__value" :class="{ alert: data.openAlarms > 0 }">
            {{ compact(data.openAlarms) }}
          </div>
          <div class="tile__sub">
            {{ data.openAlarms ? '点击进入告警中心处理' : '暂无未处理告警' }}
          </div>
        </div>
      </div>

      <!-- 在线分布：已激活设备的一个整体，拆成在线 / 休眠 / 离线 -->
      <el-card shadow="never" class="dist">
        <div class="dist__head">
          <span class="dist__title">已激活设备在线分布</span>
          <span class="muted"
            >共 {{ compact(data.devices.bound) }} 台；休眠 = 暂时无法远程控制，离线 = 超过 24
            小时无上行</span
          >
        </div>
        <div
          v-if="segs.length"
          class="seg"
          role="img"
          :aria-label="segs.map((s) => `${s.label} ${s.count} 台，${s.share}%`).join('；')"
        >
          <div
            v-for="s in segs"
            :key="s.key"
            class="seg__part"
            :class="[`seg__part--${s.key.toLowerCase()}`, { clickable: canDevices }]"
            :style="{ flexGrow: s.count }"
            :title="`${s.label} ${s.count} 台（${s.share}%）`"
            tabindex="0"
            @click="goDevices({ bindStatus: 'BOUND', onlineState: s.key })"
            @keydown.enter="goDevices({ bindStatus: 'BOUND', onlineState: s.key })"
          >
            <span v-if="s.showLabel" class="seg__text">{{ s.share }}%</span>
          </div>
        </div>
        <div v-else class="muted empty">还没有已激活的设备</div>
        <!-- 图例兼表格：名称、台数、占比都写出来，颜色不单独承载含义 -->
        <div class="legend">
          <span v-for="s in segs" :key="s.key" class="legend__item">
            <span class="swatch" :class="`seg__part--${s.key.toLowerCase()}`"></span>
            {{ s.label }} <b>{{ compact(s.count) }}</b> 台 · {{ s.share }}%
          </span>
          <span class="legend__item legend__fault">
            <span class="warn-icon warn-icon--critical" aria-hidden="true">!</span>
            电机故障 <b>{{ compact(data.devices.fault) }}</b> 台<span class="muted"
              >（与在线状态重叠计数）</span
            >
          </span>
        </div>
      </el-card>
    </template>
  </div>
</template>

<style scoped>
/* 状态色取自参考调色板的状态色（good / warning），离线为中性灰；文字一律用正文墨色 */
.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.kpis {
  display: grid;
  /* 4 个指标一行；窄屏 2 × 2，避免 3 + 1 落单 */
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 1100px) {
  .kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.tile {
  padding: 16px 20px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}
.tile.clickable {
  cursor: pointer;
}
.tile.clickable:hover {
  border-color: var(--el-border-color);
}
.tile__label {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.tile__value {
  margin-top: 6px;
  font-size: 32px;
  font-weight: 600;
  line-height: 1.2;
}
.tile__value.alert {
  color: #d03b3b;
}
.tile__sub {
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.tile__warn {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 6px;
  color: var(--el-text-color-primary);
  font-size: 13px;
}
.warn-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: #fab219;
  color: #0b0b0b;
  font-size: 12px;
  font-weight: 700;
}
.warn-icon--critical {
  background: #d03b3b;
  color: #fff;
}
.dist {
  margin-top: 16px;
}
.dist__head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 12px;
  margin-bottom: 12px;
}
.dist__title {
  font-weight: 600;
}
.seg {
  display: flex;
  gap: 2px;
  height: 28px;
}
.seg__part {
  display: flex;
  align-items: center;
  min-width: 2px;
  padding: 0 8px;
  border-radius: 4px;
  overflow: hidden;
  font-size: 12px;
  font-weight: 600;
}
.seg__part.clickable {
  cursor: pointer;
}
.seg__part:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}
.seg__part--online {
  background: #0ca30c;
  color: #fff;
}
.seg__part--sleep {
  background: #fab219;
  color: #0b0b0b;
}
.seg__part--offline {
  background: #898781;
  color: #fff;
}
.seg__text {
  white-space: nowrap;
}
.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  margin-top: 12px;
  font-size: 13px;
}
.legend__item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.swatch {
  width: 10px;
  height: 10px;
  padding: 0;
  border-radius: 2px;
}
.empty {
  padding: 8px 0;
}
.muted {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
</style>
