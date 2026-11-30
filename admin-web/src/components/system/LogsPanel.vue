<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { get } from '@/api/http'
import { usePaged } from '@/composables/usePaged'
import type { Paged } from '@/devices/types'
import type { AdminAccount } from '@/system/accounts'
import {
  ACTION_LABEL,
  EMPTY_LOG_FILTERS,
  type LogFilters,
  type OperationLog,
  detailLines,
  logParams,
  targetRoute,
  targetText,
} from '@/system/logs'
import { formatDateTime } from '@/utils/format'

/** 操作日志：按操作人、动作、对象 ID、时间筛选，时间倒序；展开看明细 */
const SIZE = 20
const form = reactive<LogFilters>({ ...EMPTY_LOG_FILTERS })
/** 已生效的条件：翻页沿用，改了表单没点查询不影响 */
const applied = ref<LogFilters>({ ...EMPTY_LOG_FILTERS })
const list = usePaged((page) =>
  get<Paged<OperationLog>>('/operation-logs', logParams({ ...applied.value, page }, SIZE)),
)
const admins = ref<AdminAccount[]>([])
const range = computed<[string, string] | null>({
  get: () => (form.from && form.to ? ([form.from, form.to] as [string, string]) : null),
  set: (v: [string, string] | null) => {
    form.from = v?.[0] ?? ''
    form.to = v?.[1] ?? ''
  },
})

onMounted(async () => {
  void list.load(1)
  try {
    admins.value = (await get<Paged<AdminAccount>>('/admin-users', { page: 1, size: 100 })).items
  } catch {
    // 已提示
  }
})

function search() {
  applied.value = { ...form, page: 1 }
  void list.load(1)
}

function reset() {
  Object.assign(form, EMPTY_LOG_FILTERS)
  search()
}
</script>

<template>
  <div>
    <el-form :model="form" inline label-position="top" class="filters" @submit.prevent="search">
      <el-form-item label="操作人">
        <el-select v-model="form.adminId" placeholder="全部" clearable filterable class="select">
          <el-option
            v-for="a in admins"
            :key="a.id"
            :label="`${a.displayName}（${a.username}）`"
            :value="String(a.id)"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="动作">
        <el-select v-model="form.action" placeholder="全部" clearable filterable class="select">
          <el-option v-for="(v, k) in ACTION_LABEL" :key="k" :label="v" :value="k" />
        </el-select>
      </el-form-item>
      <el-form-item label="对象 ID">
        <el-input v-model="form.targetId" placeholder="如设备 ID" clearable class="target" />
      </el-form-item>
      <el-form-item label="时间">
        <el-date-picker
          v-model="range"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="开始"
          end-placeholder="结束"
          class="range"
        />
      </el-form-item>
      <el-form-item label="操作" class="actions">
        <el-button type="primary" native-type="submit">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="list.loading.value"
      :data="list.items.value"
      :empty-text="list.loaded.value ? '没有操作日志' : ' '"
    >
      <el-table-column type="expand">
        <template #default="{ row }">
          <div class="detail">
            <div v-if="row.ip">IP：{{ row.ip }}</div>
            <div v-for="line in detailLines(row.detail)" :key="line">{{ line }}</div>
            <div v-if="!row.ip && !detailLines(row.detail).length" class="muted">没有更多明细</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="时间" width="170">
        <template #default="{ row }">{{ formatDateTime(row.createdAt, true) }}</template>
      </el-table-column>
      <el-table-column prop="adminName" label="操作人" width="120" />
      <el-table-column label="动作" width="140">
        <template #default="{ row }">{{ ACTION_LABEL[row.action] ?? row.action }}</template>
      </el-table-column>
      <el-table-column label="对象" min-width="150">
        <template #default="{ row }">
          <router-link v-if="targetRoute(row)" :to="targetRoute(row)!" class="link">{{
            targetText(row)
          }}</router-link>
          <span v-else>{{ targetText(row) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="原因" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">{{ row.reason || '—' }}</template>
      </el-table-column>
      <el-table-column label="结果" width="80">
        <template #default="{ row }">
          <el-tag :type="row.result === 'SUCCESS' ? 'success' : 'danger'" size="small">{{
            row.result === 'SUCCESS' ? '成功' : '失败'
          }}</el-tag>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      class="pager"
      layout="total, prev, pager, next"
      :current-page="list.page.value"
      :page-size="SIZE"
      :total="list.total.value"
      hide-on-single-page
      @current-change="list.load"
    />
  </div>
</template>

<style scoped>
.filters :deep(.el-form-item) {
  margin-bottom: 8px;
}
.select {
  width: 170px;
}
.target {
  width: 120px;
}
.range {
  width: 240px;
}
.detail {
  padding: 4px 48px;
  line-height: 1.9;
  word-break: break-all;
}
.link {
  color: var(--el-color-primary);
  text-decoration: none;
}
.pager {
  justify-content: flex-end;
  margin-top: 12px;
}
.muted {
  color: var(--el-text-color-secondary);
}
</style>
