<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AccountsPanel from '@/components/system/AccountsPanel.vue'
import ConfigsPanel from '@/components/system/ConfigsPanel.vue'
import LogsPanel from '@/components/system/LogsPanel.vue'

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
  <el-card shadow="never">
    <el-tabs v-model="tab">
      <el-tab-pane label="账号与角色" name="accounts" lazy><AccountsPanel /></el-tab-pane>
      <el-tab-pane label="操作日志" name="logs" lazy><LogsPanel /></el-tab-pane>
      <el-tab-pane label="业务参数" name="configs" lazy><ConfigsPanel /></el-tab-pane>
    </el-tabs>
  </el-card>
</template>
