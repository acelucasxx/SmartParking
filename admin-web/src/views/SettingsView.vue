<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AccountsPanel from '@/components/system/AccountsPanel.vue'
import ConfigsPanel from '@/components/system/ConfigsPanel.vue'
import LogsPanel from '@/components/system/LogsPanel.vue'
import PageHeader from '@/shell/PageHeader.vue'

/** 系统设置（ADM-08，仅超级管理员）：账号与角色、操作日志、业务参数。当前页签写在地址栏 */
const route = useRoute()
const router = useRouter()
const TABS = ['accounts', 'logs', 'configs']
const tab = computed({
  get: () => (TABS.includes(String(route.query.tab)) ? String(route.query.tab) : 'accounts'),
  set: (t: string) => router.replace({ query: t === 'accounts' ? {} : { tab: t } }),
})
</script>

<template>
  <div>
    <PageHeader title="系统设置" subtitle="仅超级管理员可见；所有修改写入操作日志" />
    <el-tabs v-model="tab">
      <el-tab-pane label="账号与角色" name="accounts" lazy
        ><div class="sp-card pane"><AccountsPanel /></div
      ></el-tab-pane>
      <el-tab-pane label="操作日志" name="logs" lazy
        ><div class="sp-card pane"><LogsPanel /></div
      ></el-tab-pane>
      <el-tab-pane label="业务参数" name="configs" lazy
        ><div class="sp-card pane"><ConfigsPanel /></div
      ></el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.pane {
  padding: 20px 24px;
}
</style>
