<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '@/api/http'
import { AdminApiError, AdminCode } from '@/auth/errors'
import DeviceOps from '@/components/DeviceOps.vue'
import LabelTag from '@/components/LabelTag.vue'
import { usePaged } from '@/composables/usePaged'
import {
  ALARM_LEVEL,
  ALARM_STATUS,
  ALARM_TYPE,
  CHANNEL,
  COMMAND_ACTION,
  COMMAND_STATUS,
  GATE_STATUS,
  MEMBER_STATUS,
  ONLINE_STATE,
  OPERATOR_ROLE,
  RESULT_CODE,
  TRIGGER_SOURCE,
  WORK_MODE,
  batteryText,
  durationText,
  label,
  occupiedText,
  signalText,
  text,
} from '@/devices/labels'
import type { AdminDeviceDetail, Alarm, CommandAudit, DeviceEvent, Paged } from '@/devices/types'
import { useAuthStore } from '@/stores/auth'
import { dayRange, formatDateTime } from '@/utils/format'

/**
 * 设备管理 · 详情（ADM-03）：实时状态、主人、被授权人与有效期、指令、告警、事件流。
 * 页头的运维操作（强制解绑、重置激活码、禁用 / 启用、换件、自检）见 components/DeviceOps.vue。
 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const id = computed(() => Number(route.params.id))

const device = ref<AdminDeviceDetail | null>(null)
const loading = ref(false)
const notFound = ref(false)
const refreshedAt = ref<string | null>(null)
const tab = ref('overview')
// 告警列表只开放给超级管理员与运维（契约 x-roles），客服看不到这个页签
const canAlarms = computed(() => auth.can('alarm:view'))
// 用户详情只开放给超级管理员与客服（运维看不到用户信息）
const canUsers = computed(() => auth.can('user:view'))

async function loadDevice() {
  if (!Number.isInteger(id.value) || id.value <= 0) {
    notFound.value = true
    return
  }
  loading.value = true
  try {
    device.value = await get<AdminDeviceDetail>(`/devices/${id.value}`, undefined, { silent: true })
    notFound.value = false
    refreshedAt.value = new Date().toISOString()
  } catch (e) {
    if (e instanceof AdminApiError && e.code === AdminCode.NOT_FOUND) notFound.value = true
  } finally {
    loading.value = false
  }
}

const SIZE = 20
const commands = usePaged((page) =>
  get<Paged<CommandAudit>>('/commands', { deviceId: id.value, page, size: SIZE }),
)
const alarms = usePaged((page) =>
  get<Paged<Alarm>>('/alarms', { deviceId: id.value, page, size: SIZE }),
)
const eventRange = ref<[string, string] | null>(null)
const events = usePaged((page) =>
  get<Paged<DeviceEvent>>(`/devices/${id.value}/events`, {
    ...dayRange(eventRange.value),
    page,
    size: SIZE,
  }),
)

// 页签第一次打开时才加载
watch(tab, (t) => {
  if (t === 'commands' && !commands.loaded.value) void commands.load(1)
  if (t === 'alarms' && !alarms.loaded.value) void alarms.load(1)
  if (t === 'events' && !events.loaded.value) void events.load(1)
})

watch(
  id,
  () => {
    tab.value = 'overview'
    commands.loaded.value = alarms.loaded.value = events.loaded.value = false
    void loadDevice()
  },
  { immediate: true },
)

/** 运维操作后：刷新详情，已加载的指令页签也刷新（自检会新增指令） */
function onOpsChanged() {
  void loadDevice()
  if (commands.loaded.value) void commands.load(1)
}

/** 标题下的一行说明：名称 · 车位号 · 主人 */
const subtitle = computed(() => {
  const d = device.value
  if (!d) return ''
  const parts = [d.name, d.spaceNo, d.owner ? `主人 ${d.owner.nickname}` : '待激活，尚无主人']
  return parts.filter(Boolean).join(' · ')
})
const DISABLED = { text: '已禁用', type: 'danger' } as const
</script>

<template>
  <div v-loading="loading && !device">
    <div class="head">
      <div class="head__text">
        <router-link :to="{ name: 'devices' }" class="back">‹ 返回设备列表</router-link>
        <div class="head__title">
          <h1>{{ device?.sn || '设备详情' }}</h1>
          <template v-if="device">
            <LabelTag :value="label(ONLINE_STATE, device.onlineState)" />
            <LabelTag
              v-if="device.gateStatus === 'FAULT'"
              :value="label(GATE_STATUS, device.gateStatus)"
            />
            <LabelTag v-if="!device.enabled" :value="DISABLED" />
          </template>
        </div>
        <p v-if="device" class="head__sub">{{ subtitle }}</p>
      </div>
      <DeviceOps v-if="device && !notFound" :device="device" @changed="onOpsChanged" />
    </div>

    <el-result
      v-if="notFound"
      icon="warning"
      title="设备不存在"
      sub-title="请确认链接，或回到列表重新查找。"
    >
      <template #extra>
        <el-button type="primary" @click="router.push({ name: 'devices' })">返回设备列表</el-button>
      </template>
    </el-result>

    <el-tabs v-else-if="device" v-model="tab">
      <!-- 概览：实时状态与设备信息 -->
      <el-tab-pane label="概览" name="overview">
        <div class="cards">
          <section class="sp-card pane">
            <div class="pane__head">
              <h2>实时状态</h2>
              <el-button text size="small" :loading="loading" @click="loadDevice">刷新</el-button>
            </div>
            <dl class="kv-grid">
              <div>
                <dt>在线状态</dt>
                <dd><LabelTag :value="label(ONLINE_STATE, device.onlineState)" /></dd>
              </div>
              <div>
                <dt>闸杆</dt>
                <dd><LabelTag :value="label(GATE_STATUS, device.gateStatus)" /></dd>
              </div>
              <div>
                <dt>车位</dt>
                <dd>{{ occupiedText(device.occupied) }}</dd>
              </div>
              <div>
                <dt>电量</dt>
                <dd>{{ batteryText(device.batteryPct) }}</dd>
              </div>
              <div>
                <dt>信号</dt>
                <dd>{{ signalText(device.signalLevel) }}</dd>
              </div>
              <div>
                <dt>工作模式</dt>
                <dd>{{ text(WORK_MODE, device.workMode) }}</dd>
              </div>
              <div>
                <dt>状态刷新</dt>
                <dd>{{ formatDateTime(device.statusRefreshedAt, true) }}</dd>
              </div>
              <div>
                <dt>最近上行</dt>
                <dd>{{ formatDateTime(device.lastSeenAt, true) }}</dd>
              </div>
            </dl>
            <p class="muted">
              查询于 {{ formatDateTime(refreshedAt, true) }}，在线状态按查询时刻判定
            </p>
          </section>
          <section class="sp-card pane">
            <div class="pane__head"><h2>设备信息</h2></div>
            <dl class="kv-grid">
              <div>
                <dt>SN</dt>
                <dd>{{ device.sn }}</dd>
              </div>
              <div>
                <dt>IMEI</dt>
                <dd>{{ device.imei }}</dd>
              </div>
              <div>
                <dt>蓝牙 MAC</dt>
                <dd>{{ device.bleMac || '—' }}</dd>
              </div>
              <div>
                <dt>ICCID</dt>
                <dd>{{ device.iccid || '—' }}</dd>
              </div>
              <div>
                <dt>型号 / 批次</dt>
                <dd>{{ device.model }} · {{ device.batchNo }}</dd>
              </div>
              <div>
                <dt>固件版本</dt>
                <dd>{{ device.fwVersion || '—' }}</dd>
              </div>
              <div>
                <dt>名称 / 车位号</dt>
                <dd>{{ device.name || '—' }} · {{ device.spaceNo || '—' }}</dd>
              </div>
              <div>
                <dt>入库时间</dt>
                <dd>{{ formatDateTime(device.createdAt) }}</dd>
              </div>
            </dl>
          </section>
        </div>
      </el-tab-pane>

      <!-- 主人与被授权人 -->
      <el-tab-pane :label="`主人与授权（${device.members.length}）`" name="members">
        <section class="sp-card pane">
          <div class="pane__head"><h2>主人</h2></div>
          <dl v-if="device.owner" class="kv-grid">
            <div>
              <dt>昵称</dt>
              <dd>
                <router-link
                  v-if="canUsers"
                  :to="{ name: 'user-detail', params: { id: device.owner.userId } }"
                  class="link"
                  >{{ device.owner.nickname }}</router-link
                >
                <span v-else>{{ device.owner.nickname }}</span>
              </dd>
            </div>
            <div>
              <dt>手机号</dt>
              <dd>{{ device.owner.phoneMasked || '—' }}</dd>
            </div>
            <div>
              <dt>成为主人</dt>
              <dd>{{ formatDateTime(device.owner.since) }}</dd>
            </div>
          </dl>
          <p v-else class="muted">待激活，尚无主人</p>
        </section>
        <section class="sp-card pane pane--table">
          <div class="pane__head"><h2>被授权人（生效中，含尚未开始的）</h2></div>
          <el-table :data="device.members" empty-text="没有生效中的授权">
            <el-table-column label="昵称" min-width="120">
              <template #default="{ row }">
                <router-link
                  v-if="canUsers"
                  :to="{ name: 'user-detail', params: { id: row.userId } }"
                  class="link"
                  >{{ row.nickname }}</router-link
                >
                <span v-else>{{ row.nickname }}</span>
              </template>
            </el-table-column>
            <el-table-column label="手机号" width="130">
              <template #default="{ row }">{{ row.phoneMasked || '—' }}</template>
            </el-table-column>
            <el-table-column label="备注" min-width="100">
              <template #default="{ row }">{{ row.remark || '—' }}</template>
            </el-table-column>
            <el-table-column label="有效期" min-width="260">
              <template #default="{ row }">
                {{ formatDateTime(row.validFrom) }} 至
                {{ row.validTo ? formatDateTime(row.validTo) : '永久' }}
              </template>
            </el-table-column>
            <el-table-column label="状态" width="104">
              <template #default="{ row }"
                ><LabelTag :value="label(MEMBER_STATUS, row.status)"
              /></template>
            </el-table-column>
          </el-table>
        </section>
      </el-tab-pane>

      <!-- 指令 -->
      <el-tab-pane label="指令" name="commands">
        <section class="sp-card pane pane--table">
          <div class="bar">
            <span class="muted">该设备的全部指令，按下发时间倒序</span>
            <el-button
              size="small"
              @click="router.push({ name: 'commands', query: { deviceId: String(device.id) } })"
            >
              在指令审计中筛选 / 导出
            </el-button>
          </div>
          <el-table
            v-loading="commands.loading.value"
            :data="commands.items.value"
            empty-text="没有指令记录"
          >
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="frames">
                  <div>
                    下行帧：<code>{{ row.downFrame || '—' }}</code>
                  </div>
                  <div>
                    判定帧：<code>{{ row.rawFrame || '—' }}</code>
                  </div>
                  <div v-if="row.fwVersion">固件版本：{{ row.fwVersion }}</div>
                  <div>完成时间：{{ formatDateTime(row.finishedAt, true) }}</div>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="下发时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.issuedAt, true) }}</template>
            </el-table-column>
            <el-table-column label="操作人" min-width="160">
              <template #default="{ row }">
                {{ row.operator.name }}
                <span class="muted"
                  >{{ text(OPERATOR_ROLE, row.role)
                  }}{{ row.operator.phoneMasked ? ` · ${row.operator.phoneMasked}` : '' }}</span
                >
              </template>
            </el-table-column>
            <el-table-column label="动作" width="90">
              <template #default="{ row }">{{ text(COMMAND_ACTION, row.action) }}</template>
            </el-table-column>
            <el-table-column label="通道" width="70">
              <template #default="{ row }">{{ text(CHANNEL, row.channel) }}</template>
            </el-table-column>
            <el-table-column label="结果" width="150">
              <template #default="{ row }">
                <LabelTag :value="label(COMMAND_STATUS, row.status)" />
                <span v-if="row.resultCode" class="muted">
                  {{ text(RESULT_CODE, row.resultCode) }}</span
                >
              </template>
            </el-table-column>
            <el-table-column label="耗时" width="100">
              <template #default="{ row }">{{ durationText(row.durationMs) }}</template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            layout="total, prev, pager, next"
            :current-page="commands.page.value"
            :page-size="SIZE"
            :total="commands.total.value"
            hide-on-single-page
            @current-change="commands.load"
          />
        </section>
      </el-tab-pane>

      <!-- 告警：客服无权查看 -->
      <el-tab-pane v-if="canAlarms" label="告警" name="alarms">
        <section class="sp-card pane pane--table">
          <div class="bar">
            <span class="muted">该设备的全部告警（含已处理），按最近发生时间倒序</span>
            <el-button
              size="small"
              @click="
                router.push({
                  name: 'alarms',
                  query: { deviceId: String(device.id), status: 'ALL' },
                })
              "
            >
              在告警中心处理
            </el-button>
          </div>
          <el-table
            v-loading="alarms.loading.value"
            :data="alarms.items.value"
            empty-text="没有告警"
          >
            <el-table-column label="类型" width="130">
              <template #default="{ row }">{{ text(ALARM_TYPE, row.type) }}</template>
            </el-table-column>
            <el-table-column label="级别" width="90">
              <template #default="{ row }"
                ><LabelTag :value="label(ALARM_LEVEL, row.level)"
              /></template>
            </el-table-column>
            <el-table-column label="首次 / 最近" width="300">
              <template #default="{ row }"
                >{{ formatDateTime(row.firstAt) }} / {{ formatDateTime(row.lastAt) }}</template
              >
            </el-table-column>
            <el-table-column prop="count" label="合并次数" width="90" />
            <el-table-column label="状态" width="104">
              <template #default="{ row }"
                ><LabelTag :value="label(ALARM_STATUS, row.status)"
              /></template>
            </el-table-column>
            <el-table-column label="处理" min-width="180">
              <template #default="{ row }">
                <template v-if="row.status === 'HANDLED'">
                  {{ row.handlerName }} · {{ formatDateTime(row.handledAt) }}
                  <div v-if="row.note" class="muted">{{ row.note }}</div>
                </template>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            layout="total, prev, pager, next"
            :current-page="alarms.page.value"
            :page-size="SIZE"
            :total="alarms.total.value"
            hide-on-single-page
            @current-change="alarms.load"
          />
        </section>
      </el-tab-pane>

      <!-- 事件流 -->
      <el-tab-pane label="事件流" name="events">
        <section class="sp-card pane pane--table">
          <div class="bar">
            <el-date-picker
              v-model="eventRange"
              type="daterange"
              value-format="YYYY-MM-DD"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              size="small"
              @change="events.load(1)"
            />
            <span class="muted">带“约”的时刻为定时查询发现的时间</span>
          </div>
          <el-table
            v-loading="events.loading.value"
            :data="events.items.value"
            empty-text="没有事件"
          >
            <el-table-column label="时间" width="190">
              <template #default="{ row }"
                >{{ row.approx ? '约 ' : '' }}{{ formatDateTime(row.at, true) }}</template
              >
            </el-table-column>
            <el-table-column label="闸杆" width="100">
              <template #default="{ row }"
                ><LabelTag :value="label(GATE_STATUS, row.gateStatus)"
              /></template>
            </el-table-column>
            <el-table-column label="触发方式" width="120">
              <template #default="{ row }">{{ text(TRIGGER_SOURCE, row.source) }}</template>
            </el-table-column>
            <el-table-column label="车位" width="70">
              <template #default="{ row }">{{ occupiedText(row.occupied) }}</template>
            </el-table-column>
            <el-table-column label="状态码 / 原因码" width="130">
              <template #default="{ row }"
                >{{ row.statusCode || '—' }} / {{ row.reasonCode || '—' }}</template
              >
            </el-table-column>
            <el-table-column label="原始帧" min-width="200">
              <template #default="{ row }"
                ><code>{{ row.rawFrame }}</code></template
              >
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            layout="total, prev, pager, next"
            :current-page="events.page.value"
            :page-size="SIZE"
            :total="events.total.value"
            hide-on-single-page
            @current-change="events.load"
          />
        </section>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: flex-end;
  gap: 16px;
  margin-bottom: 16px;
}
.head__text {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.back {
  font-size: 13px;
  color: var(--sp-text-3);
  text-decoration: none;
}
.back:hover {
  color: var(--sp-link);
}
.head__title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
h1 {
  margin: 0;
  font-size: 26px;
  font-weight: 700;
  color: var(--sp-text);
  font-variant-numeric: tabular-nums;
}
.head__sub {
  margin: 0;
  font-size: 13px;
  color: var(--sp-text-3);
}
.cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(420px, 1fr));
  gap: 16px;
}
.pane {
  padding: 20px 24px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  margin-bottom: 16px;
}
.pane--table {
  padding-bottom: 8px;
}
.pane__head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: var(--sp-text);
}
.kv-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 18px 24px;
  margin: 0;
}
.kv-grid div {
  min-width: 0;
}
.kv-grid dt {
  font-size: 12px;
  color: var(--sp-text-3);
}
.kv-grid dd {
  margin: 4px 0 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--sp-text);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.frames {
  padding: 4px 48px;
  line-height: 1.9;
}
code {
  font-family: Menlo, Consolas, monospace;
}
.link {
  color: var(--sp-link);
  text-decoration: none;
}
.pager {
  justify-content: flex-end;
  margin-top: 4px;
}
.muted {
  margin: 0;
  color: var(--sp-text-3);
  font-size: 13px;
}
</style>
