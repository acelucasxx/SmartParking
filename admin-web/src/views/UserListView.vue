<script setup lang="ts">
import { computed, reactive, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { get } from '@/api/http'
import LabelTag from '@/components/LabelTag.vue'
import UserDetailPanel from '@/components/UserDetailPanel.vue'
import { usePaged } from '@/composables/usePaged'
import { USER_STATUS, label } from '@/devices/labels'
import type { AppUser, Paged } from '@/devices/types'
import {
  EMPTY_USER_FILTERS,
  type UserFilters,
  filterProblem,
  fromQuery,
  toParams,
  toQuery,
} from '@/users/filters'
import PageHeader from '@/shell/PageHeader.vue'
import { formatDateTime } from '@/utils/format'

/**
 * 用户管理（ADM-07，PRD 6.2）：小程序用户，手机号脱敏显示；按完整手机号精确查询、按状态筛选，按注册时间倒序。
 * UI 改版：点一行在列表右侧展开详情；/users/:id 也渲染本页并展开该用户（路由共用本组件，切换用户时列表不重载）。
 */
const SIZE = 20
const route = useRoute()
const router = useRouter()
const form = reactive<UserFilters>({ ...EMPTY_USER_FILTERS })

const list = usePaged((page) =>
  get<Paged<AppUser>>('/users', toParams({ ...fromQuery(route.query), page }, SIZE)),
)

// 只在筛选条件变化时重查列表；打开 / 关闭详情只改路径，不重查
watch(
  () => JSON.stringify(route.query),
  () => {
    Object.assign(form, fromQuery(route.query))
    void list.load(form.page)
  },
  { immediate: true },
)

const selectedId = computed(() =>
  route.name === 'user-detail' ? Number(route.params.id) || null : null,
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

function open(row: AppUser) {
  router.push({ name: 'user-detail', params: { id: row.id }, query: route.query })
}

function close() {
  router.push({ name: 'users', query: route.query })
}

function rowClass({ row }: { row: AppUser }) {
  return row.id === selectedId.value ? 'clickable is-selected' : 'clickable'
}
</script>

<template>
  <div>
    <PageHeader
      title="用户管理"
      :subtitle="
        list.loaded.value
          ? `小程序用户 · 共 ${list.total.value.toLocaleString('en-US')} 人 · 点一行查看详情`
          : '小程序用户'
      "
    />
    <div class="layout">
      <div class="main">
        <div class="sp-card sp-filters">
          <el-form :model="form" inline label-position="top" @submit.prevent="search">
            <el-form-item label="手机号">
              <el-input
                v-model="form.phone"
                placeholder="完整 11 位"
                clearable
                maxlength="13"
                class="input"
              />
            </el-form-item>
            <el-form-item label="状态">
              <el-select v-model="form.status" placeholder="全部" clearable class="select">
                <el-option v-for="(v, k) in USER_STATUS" :key="k" :label="v.text" :value="k" />
              </el-select>
            </el-form-item>
            <el-form-item label="操作" class="actions">
              <el-button type="primary" native-type="submit">查询</el-button>
              <el-button @click="reset">重置</el-button>
            </el-form-item>
          </el-form>
          <p class="hint">手机号加密存储，只能按完整号码精确查询；列表中脱敏显示。</p>
        </div>

        <div class="sp-card sp-table-card">
          <el-table
            v-loading="list.loading.value"
            :data="list.items.value"
            :empty-text="list.loaded.value ? '没有符合条件的用户' : ' '"
            :row-class-name="rowClass"
            @row-click="open"
          >
            <el-table-column label="昵称" min-width="130">
              <template #default="{ row }">
                <button type="button" class="name" @click.stop="open(row)">
                  {{ row.nickname }}
                </button>
              </template>
            </el-table-column>
            <el-table-column label="手机号" width="130">
              <template #default="{ row }">{{ row.phoneMasked || '未授权' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="104">
              <template #default="{ row }"
                ><LabelTag :value="label(USER_STATUS, row.status)"
              /></template>
            </el-table-column>
            <el-table-column label="名下设备" width="90" align="right">
              <template #default="{ row }">{{ row.ownedCount }}</template>
            </el-table-column>
            <el-table-column label="被授权" width="80" align="right">
              <template #default="{ row }">{{ row.memberCount }}</template>
            </el-table-column>
            <el-table-column label="注册时间" width="150">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="最近登录" width="150">
              <template #default="{ row }">{{ formatDateTime(row.lastLoginAt) }}</template>
            </el-table-column>
          </el-table>
          <el-pagination
            layout="total, prev, pager, next"
            :current-page="list.page.value"
            :page-size="SIZE"
            :total="list.total.value"
            hide-on-single-page
            @current-change="changePage"
          />
        </div>
      </div>

      <UserDetailPanel
        v-if="selectedId"
        :user-id="selectedId"
        class="side"
        @close="close"
        @changed="list.load(list.page.value)"
      />
    </div>
  </div>
</template>

<style scoped>
.layout {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  align-items: flex-start;
}
.main {
  flex: 999 1 560px;
  min-width: 0;
}
.side {
  flex: 1 1 340px;
  min-width: 0;
  position: sticky;
  top: 16px;
}
.input {
  width: 180px;
}
.select {
  width: 120px;
}
.hint {
  margin: -4px 0 16px;
  color: var(--sp-text-3);
  font-size: 12px;
}
.sp-table-card :deep(.clickable) {
  cursor: pointer;
}
.sp-table-card :deep(.is-selected > td.el-table__cell) {
  background: var(--sp-brand-1);
}
.name {
  border: 0;
  background: transparent;
  padding: 0;
  font: inherit;
  font-weight: 600;
  color: var(--sp-link);
  cursor: pointer;
}
.name:hover {
  text-decoration: underline;
}
</style>
