<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { download, get } from '@/api/http'
import LabelTag from '@/components/LabelTag.vue'
import { usePaged } from '@/composables/usePaged'
import {
  type CommandFilters,
  EMPTY,
  exportParams,
  filterProblem,
  fromQuery,
  listParams,
  toQuery,
} from '@/commands/filters'
import {
  CHANNEL,
  COMMAND_ACTION,
  COMMAND_STATUS,
  OPERATOR_ROLE,
  RESULT_CODE,
  durationText,
  label,
  text,
} from '@/devices/labels'
import type { CommandAudit, Paged } from '@/devices/types'
import { useAuthStore } from '@/stores/auth'
import PageHeader from '@/shell/PageHeader.vue'
import { formatDateTime } from '@/utils/format'

/**
 * 指令审计（ADM-04，PRD 6.2）：按设备、SN、操作人手机号、通道、状态、时间筛选，看原始帧，导出 xlsx。
 * 筛选条件写在地址栏；导出须选时间范围（≤ 31 天），不支持按手机号。
 */
const SIZE = 20
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const form = reactive<CommandFilters>({ ...EMPTY })
const range = computed<[string, string] | null>({
  get: () => (form.from && form.to ? ([form.from, form.to] as [string, string]) : null),
  set: (v: [string, string] | null) => {
    form.from = v?.[0] ?? ''
    form.to = v?.[1] ?? ''
  },
})

const list = usePaged((page) =>
  get<Paged<CommandAudit>>('/commands', listParams({ ...fromQuery(route.query), page }, SIZE)),
)

watch(
  () => route.query,
  (q) => {
    Object.assign(form, fromQuery(q))
    void list.load(form.page)
  },
  { immediate: true },
)

function search() {
  const problem = filterProblem(form)
  if (problem) {
    ElMessage.warning(problem)
    return
  }
  router.push({ query: toQuery({ ...form, page: 1 }) })
}

function reset() {
  router.push({ query: {} })
}

function changePage(page: number) {
  router.push({ query: toQuery({ ...fromQuery(route.query), page }) })
}

const canExport = computed(() => auth.can('command:export'))
const exporting = ref(false)

async function exportXlsx() {
  // 导出按地址栏里已生效的条件，避免表单改了没点查询时导出的与看到的不一致
  const built = exportParams(fromQuery(route.query))
  if (!built.ok) {
    ElMessage.warning(built.message)
    return
  }
  exporting.value = true
  try {
    await download('/commands/export', '指令流水.xlsx', built.params)
  } catch {
    // 已提示（如超过 10 万行）
  } finally {
    exporting.value = false
  }
}

/** 结果胶囊：状态 + 原因写在一起，如“失败 · 遇阻”“成功 · 已在目标状态” */
function resultLabel(row: CommandAudit) {
  const base = label(COMMAND_STATUS, row.status)
  return row.resultCode
    ? { ...base, text: `${base.text} · ${text(RESULT_CODE, row.resultCode)}` }
    : base
}
</script>

<template>
  <div>
    <PageHeader
      title="指令审计"
      subtitle="全部远程、蓝牙与后台自检指令；导出按当前查询条件，时间范围不超过 31 天、最多 10 万行，手机号已脱敏"
    >
      <el-button v-if="canExport" type="primary" plain :loading="exporting" @click="exportXlsx"
        >导出 xlsx</el-button
      >
    </PageHeader>
    <div class="sp-card sp-filters">
      <el-form :model="form" inline label-position="top" @submit.prevent="search">
        <el-form-item v-if="form.deviceId" label="设备 ID">
          <el-tag closable @close="form.deviceId = ''">{{ form.deviceId }}</el-tag>
        </el-form-item>
        <el-form-item label="SN">
          <el-input v-model="form.sn" placeholder="完整 SN" clearable class="input" />
        </el-form-item>
        <el-form-item label="操作人手机号">
          <el-input
            v-model="form.phone"
            placeholder="完整 11 位"
            clearable
            maxlength="11"
            class="input"
          />
        </el-form-item>
        <el-form-item label="通道">
          <el-select v-model="form.channel" placeholder="全部" clearable class="select">
            <el-option v-for="(v, k) in CHANNEL" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="结果">
          <el-select v-model="form.status" placeholder="全部" clearable class="select">
            <el-option v-for="(v, k) in COMMAND_STATUS" :key="k" :label="v.text" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="下发时间">
          <el-date-picker
            v-model="range"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            class="range"
          />
        </el-form-item>
        <el-form-item label="操作" class="actions">
          <el-button type="primary" native-type="submit">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="sp-card sp-table-card">
      <el-table
        v-loading="list.loading.value"
        :data="list.items.value"
        :empty-text="list.loaded.value ? '没有符合条件的指令' : ' '"
      >
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="frames">
              <div>指令 ID：{{ row.id }}</div>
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
        <el-table-column label="SN" min-width="140">
          <template #default="{ row }">
            <router-link
              :to="{ name: 'device-detail', params: { id: row.deviceId } }"
              class="link"
              >{{ row.sn }}</router-link
            >
          </template>
        </el-table-column>
        <el-table-column label="操作人" min-width="180">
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
          <template #default="{ row }"
            ><span class="channel">{{ text(CHANNEL, row.channel) }}</span></template
          >
        </el-table-column>
        <el-table-column label="结果" min-width="200">
          <template #default="{ row }">
            <LabelTag :value="resultLabel(row)" />
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="100" align="right">
          <template #default="{ row }">{{ durationText(row.durationMs) }}</template>
        </el-table-column>
      </el-table>
      <el-pagination
        class="pager"
        layout="total, prev, pager, next"
        :current-page="list.page.value"
        :page-size="SIZE"
        :total="list.total.value"
        hide-on-single-page
        @current-change="changePage"
      />
    </div>
  </div>
</template>

<style scoped>
.input {
  width: 180px;
}
.select {
  width: 120px;
}
.range {
  width: 260px;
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
.link:hover {
  text-decoration: underline;
}
.channel {
  display: inline-block;
  padding: 0 8px;
  border-radius: 6px;
  background: var(--sp-bg-2);
  font-size: 12px;
  line-height: 22px;
}
.muted {
  color: var(--sp-text-3);
  font-size: 13px;
}
</style>
