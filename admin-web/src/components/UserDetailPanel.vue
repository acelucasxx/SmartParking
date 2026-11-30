<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { get, post } from '@/api/http'
import { AdminApiError, AdminCode } from '@/auth/errors'
import LabelTag from '@/components/LabelTag.vue'
import { MEMBER_STATUS, USER_STATUS, label } from '@/devices/labels'
import { REASON_MAX, reasonProblem } from '@/devices/ops'
import type { AppUserDetail } from '@/devices/types'
import { avatarInitial } from '@/shell/shell'
import { useAuthStore } from '@/stores/auth'
import { BAN_EFFECT, UNBAN_EFFECT } from '@/users/filters'
import { formatDateTime } from '@/utils/format'

/**
 * 用户详情（ADM-07；UI 改版后在用户列表右侧展开）：基本信息、名下设备、授权记录（含历史，最近 100 条）；
 * 封禁 / 解封（须填原因）。封禁状态变化后通知列表刷新。
 */
const props = defineProps<{ userId: number }>()
const emit = defineEmits<{ close: []; changed: [] }>()

const auth = useAuthStore()
const user = ref<AppUserDetail | null>(null)
const loading = ref(false)
const notFound = ref(false)
const canBan = computed(() => auth.can('user:ban'))
const canDevices = computed(() => auth.can('device:view'))

async function load() {
  loading.value = true
  try {
    user.value = await get<AppUserDetail>(`/users/${props.userId}`, undefined, { silent: true })
    notFound.value = false
  } catch (e) {
    user.value = null
    if (e instanceof AdminApiError && e.code === AdminCode.NOT_FOUND) notFound.value = true
    else if (e instanceof AdminApiError) ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

watch(
  () => props.userId,
  () => void load(),
  { immediate: true },
)

const dialog = reactive({ show: false, reason: '', error: '', submitting: false })
const banning = computed(() => user.value?.status !== 'BANNED')

function openDialog() {
  Object.assign(dialog, { show: true, reason: '', error: '', submitting: false })
}

async function submit() {
  if (!user.value || dialog.submitting) return
  const problem = reasonProblem(dialog.reason)
  if (problem) {
    dialog.error = problem
    return
  }
  dialog.submitting = true
  try {
    await post(
      `/users/${user.value.id}/${banning.value ? 'ban' : 'unban'}`,
      { reason: dialog.reason.trim() },
      { silent: true },
    )
    ElMessage.success(banning.value ? '已封禁' : '已解封')
    dialog.show = false
    await load()
    emit('changed')
  } catch (e) {
    dialog.error = e instanceof AdminApiError ? e.message : '操作失败，请重试'
  } finally {
    dialog.submitting = false
  }
}
</script>

<template>
  <aside v-loading="loading && !user" class="panel sp-card" aria-label="用户详情">
    <div class="panel__top">
      <span class="panel__label">用户详情</span>
      <el-button text aria-label="关闭用户详情" @click="emit('close')">✕</el-button>
    </div>

    <p v-if="notFound" class="muted">用户不存在，可能已被删除。</p>

    <template v-else-if="user">
      <div class="who">
        <span class="who__avatar" aria-hidden="true">{{ avatarInitial(user.nickname) }}</span>
        <div class="who__text">
          <span class="who__name">{{ user.nickname }}</span>
          <span class="muted num">ID {{ user.id }} · {{ user.phoneMasked || '手机号未授权' }}</span>
        </div>
        <LabelTag :value="label(USER_STATUS, user.status)" />
      </div>

      <dl class="kv-grid">
        <div>
          <dt>注册时间</dt>
          <dd>{{ formatDateTime(user.createdAt) }}</dd>
        </div>
        <div>
          <dt>最近登录</dt>
          <dd>{{ formatDateTime(user.lastLoginAt) }}</dd>
        </div>
        <div>
          <dt>名下设备</dt>
          <dd>{{ user.ownedDevices.length }} 台</dd>
        </div>
        <div>
          <dt>授权记录</dt>
          <dd>{{ user.memberDevices.length }} 条</dd>
        </div>
      </dl>

      <section class="block">
        <h3>名下设备</h3>
        <ul v-if="user.ownedDevices.length" class="items">
          <li v-for="d in user.ownedDevices" :key="d.deviceId">
            <component
              :is="canDevices ? 'router-link' : 'div'"
              :to="{ name: 'device-detail', params: { id: d.deviceId } }"
              class="item"
            >
              <span class="item__main"
                >{{ d.name || '未命名车位' }} · <span class="num">{{ d.sn }}</span></span
              >
              <span class="muted">{{ formatDateTime(d.since).slice(0, 10) }} 起</span>
            </component>
          </li>
        </ul>
        <p v-else class="muted">没有名下设备</p>
      </section>

      <section class="block">
        <h3>授权记录<span class="muted">（含已结束，最近 100 条）</span></h3>
        <ul v-if="user.memberDevices.length" class="items">
          <li v-for="m in user.memberDevices" :key="`${m.deviceId}-${m.validFrom}`">
            <component
              :is="canDevices ? 'router-link' : 'div'"
              :to="{ name: 'device-detail', params: { id: m.deviceId } }"
              class="item"
            >
              <span class="item__main">
                {{ m.name || '未命名车位' }} · <span class="num">{{ m.sn }}</span>
                <span class="muted item__sub"
                  >{{ formatDateTime(m.validFrom) }} 至
                  {{ m.validTo ? formatDateTime(m.validTo) : '永久' }}</span
                >
              </span>
              <LabelTag :value="label(MEMBER_STATUS, m.status)" />
            </component>
          </li>
        </ul>
        <p v-else class="muted">没有授权记录</p>
      </section>

      <section v-if="canBan" class="block block--danger">
        <p class="muted">{{ banning ? BAN_EFFECT : UNBAN_EFFECT }}</p>
        <el-button :type="banning ? 'danger' : 'primary'" plain @click="openDialog">
          {{ banning ? '封禁用户' : '解除封禁' }}
        </el-button>
      </section>
    </template>

    <el-dialog
      v-model="dialog.show"
      :title="banning ? '封禁用户' : '解除封禁'"
      width="500px"
      :close-on-click-modal="false"
      append-to-body
    >
      <div class="target">
        <b>{{ user?.nickname }}</b><span class="muted">（ID {{ user?.id }}）</span>
      </div>
      <el-input
        v-model="dialog.reason"
        type="textarea"
        :rows="3"
        :maxlength="REASON_MAX"
        show-word-limit
        placeholder="原因（写入操作日志），如：多次恶意抢绑他人设备"
        @input="dialog.error = ''"
      />
      <div v-if="dialog.error" class="error">{{ dialog.error }}</div>
      <template #footer>
        <el-button @click="dialog.show = false">取消</el-button>
        <el-button
          :type="banning ? 'danger' : 'primary'"
          :loading="dialog.submitting"
          @click="submit"
        >
          确认{{ banning ? '封禁' : '解封' }}
        </el-button>
      </template>
    </el-dialog>
  </aside>
</template>

<style scoped>
.panel {
  padding: 16px 24px 24px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  box-shadow: var(--sp-shadow-float);
}
.panel__top {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.panel__label {
  font-size: 12px;
  color: var(--sp-text-3);
}
.who {
  display: flex;
  align-items: center;
  gap: 12px;
}
.who__avatar {
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 50%;
  background: var(--sp-brand-2);
  color: var(--sp-brand-text);
  display: grid;
  place-items: center;
  font-size: 18px;
  font-weight: 700;
}
.who__text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.who__name {
  font-size: 18px;
  font-weight: 700;
  color: var(--sp-text);
  overflow-wrap: anywhere;
}
.kv-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px 16px;
  margin: 0;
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
}
.block {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.block--danger {
  padding-top: 16px;
  border-top: 1px solid var(--sp-divider);
  align-items: flex-start;
}
h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--sp-text);
}
.items {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--sp-bg-2);
  color: var(--sp-text-2);
  font-size: 14px;
  text-decoration: none;
}
a.item:hover {
  background: var(--sp-brand-1);
}
.item__main {
  min-width: 0;
  overflow-wrap: anywhere;
}
.item__sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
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
  margin: 0;
  color: var(--sp-text-3);
  font-size: 13px;
  font-weight: 400;
}
.num {
  font-variant-numeric: tabular-nums;
}
</style>
