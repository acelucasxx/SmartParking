<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { get, put } from '@/api/http'
import { AdminApiError } from '@/auth/errors'
import { type SystemConfig, configProblem, ruleText } from '@/system/configs'
import { formatDateTime } from '@/utils/format'

/** 业务参数：按类型与范围校验（含休眠 / 离线 / 定时查询间隔的相互约束），修改后 1 分钟内全部实例生效 */
const configs = ref<SystemConfig[]>([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    configs.value = await get<SystemConfig[]>('/configs')
  } catch {
    // 已提示
  } finally {
    loading.value = false
  }
}

onMounted(load)

const edit = reactive({
  show: false,
  config: null as SystemConfig | null,
  value: '',
  error: '',
  submitting: false,
})

function openEdit(c: SystemConfig) {
  Object.assign(edit, { show: true, config: c, value: c.value, error: '', submitting: false })
}

async function submit() {
  const c = edit.config
  if (!c || edit.submitting) return
  const all = Object.fromEntries(configs.value.map((x) => [x.key, x.value]))
  const problem = configProblem(c, edit.value, all)
  if (problem) {
    edit.error = problem
    return
  }
  if (edit.value.trim() === c.value) {
    edit.show = false
    return
  }
  edit.submitting = true
  try {
    await put(
      `/configs/${encodeURIComponent(c.key)}`,
      { value: edit.value.trim() },
      { silent: true },
    )
    ElMessage.success('已保存，1 分钟内全部实例生效')
    edit.show = false
    void load()
  } catch (e) {
    edit.error = e instanceof AdminApiError ? e.message : '保存失败'
  } finally {
    edit.submitting = false
  }
}
</script>

<template>
  <div>
    <div class="muted bar">
      修改写入操作日志，最长 1
      分钟内全部实例生效。休眠窗口须大于定时查询间隔，离线窗口须大于休眠窗口（PRD 8.5）。
    </div>
    <div v-loading="loading" class="settings">
      <p v-if="!loading && !configs.length" class="muted">没有业务参数</p>
      <div v-for="c in configs" :key="c.key" class="setting">
        <div class="setting__text">
          <b>{{ c.description }}</b>
          <span class="muted"
            ><code class="key">{{ c.key }}</code
            >{{ ruleText(c.key) ? ` · 范围 ${ruleText(c.key)}` : '' }}</span
          >
          <span class="muted small"
            >最近修改：{{ c.updatedBy ? `${c.updatedBy} · ` : ''
            }}{{ formatDateTime(c.updatedAt) }}</span
          >
        </div>
        <span class="setting__value">{{ c.value }}</span>
        <el-button type="primary" plain @click="openEdit(c)">修改</el-button>
      </div>
    </div>

    <el-dialog v-model="edit.show" title="修改业务参数" width="440px" :close-on-click-modal="false">
      <template v-if="edit.config">
        <div class="target">
          {{ edit.config.description }}<span class="muted">（{{ edit.config.key }}）</span>
        </div>
        <el-radio-group v-if="edit.config.valueType === 'BOOL'" v-model="edit.value">
          <el-radio value="true">是</el-radio>
          <el-radio value="false">否</el-radio>
        </el-radio-group>
        <el-input v-else v-model="edit.value" @input="edit.error = ''">
          <template v-if="ruleText(edit.config.key)" #append>{{
            ruleText(edit.config.key)
          }}</template>
        </el-input>
        <div v-if="edit.error" class="error">{{ edit.error }}</div>
      </template>
      <template #footer>
        <el-button @click="edit.show = false">取消</el-button>
        <el-button type="primary" :loading="edit.submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar {
  margin-bottom: 8px;
}
.setting {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px 24px;
  padding: 16px 0;
  border-top: 1px solid var(--sp-divider);
}
.setting__text {
  flex: 1 1 320px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.setting__text b {
  font-size: 14px;
  color: var(--sp-text);
}
.setting__value {
  min-width: 64px;
  text-align: right;
  font-size: 20px;
  font-weight: 700;
  color: var(--sp-text);
  font-variant-numeric: tabular-nums;
}
.small {
  font-size: 12px;
}
.key {
  font-family: Menlo, Consolas, monospace;
  font-size: 12px;
  margin-right: 4px;
}
.target {
  margin-bottom: 12px;
}
.error {
  margin-top: 8px;
  color: var(--sp-bad-text);
  font-size: 13px;
}
.muted {
  color: var(--sp-text-3);
  font-size: 13px;
}
</style>
