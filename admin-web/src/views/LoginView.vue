<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { homePath, safeRedirect } from '@/auth/access'
import { AdminApiError, loginFailure } from '@/auth/errors'
import BrandMark from '@/shell/BrandMark.vue'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const form = reactive({ username: '', password: '' })
const submitting = ref(false)
/** 锁定、停用：醒目的提示框；密码错误（含剩余次数）、其他错误：表单下的提示 */
const failure = ref<ReturnType<typeof loginFailure> | null>(null)
const blocked = computed(
  () => failure.value?.kind === 'locked' || failure.value?.kind === 'disabled',
)

async function submit() {
  if (submitting.value) return
  if (!form.username.trim() || !form.password) {
    failure.value = { kind: 'other', message: '请输入账号和密码' }
    return
  }
  submitting.value = true
  failure.value = null
  try {
    const admin = await auth.login(form.username, form.password)
    form.password = ''
    const next = admin.mustChangePassword
      ? { name: 'password' }
      : safeRedirect(route.query.redirect, homePath(admin))
    await router.replace(next)
  } catch (e) {
    form.password = ''
    failure.value =
      e instanceof AdminApiError
        ? loginFailure(e)
        : { kind: 'other', message: '登录失败，请稍后重试' }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="login">
    <section class="intro">
      <div class="brand">
        <BrandMark :size="36" />
        <span>智能车位道闸</span>
      </div>
      <div class="intro__text">
        <h1>运营管理后台</h1>
        <p>设备入库、在线监控、指令审计与告警处理。</p>
      </div>
      <span class="intro__foot">仅供内部人员使用</span>
    </section>

    <section class="panel">
      <form class="card" @submit.prevent="submit">
        <div>
          <h2>登录</h2>
          <p class="hint">使用管理员分配的账号</p>
        </div>
        <el-alert
          v-if="auth.notice && !failure"
          :title="auth.notice"
          type="warning"
          :closable="false"
          show-icon
        />
        <el-alert
          v-if="blocked"
          :title="failure?.kind === 'locked' ? '账号已锁定' : '账号已停用'"
          :description="
            failure?.kind === 'locked'
              ? `${failure.message}。连续输错 5 次会锁定 15 分钟，如忘记密码请联系超级管理员重置。`
              : '请联系超级管理员启用账号。'
          "
          type="error"
          :closable="false"
          show-icon
        />
        <label class="field" for="login-username">
          账号
          <el-input
            id="login-username"
            v-model="form.username"
            size="large"
            autocomplete="username"
            :disabled="submitting"
          />
        </label>
        <label class="field" for="login-password">
          密码
          <el-input
            id="login-password"
            v-model="form.password"
            size="large"
            type="password"
            show-password
            autocomplete="current-password"
            :disabled="submitting"
          />
        </label>
        <div v-if="failure && !blocked" class="error" role="alert">{{ failure.message }}</div>
        <el-button
          type="primary"
          native-type="submit"
          size="large"
          class="submit"
          :loading="submitting"
        >
          登录
        </el-button>
        <p class="hint">连续 5 次密码错误将锁定 15 分钟。忘记密码请联系超级管理员重置。</p>
      </form>
    </section>
  </div>
</template>

<style scoped>
.login {
  display: flex;
  flex-wrap: wrap;
  min-height: 100%;
  background: var(--sp-ink);
}
.intro {
  flex: 1 1 480px;
  min-width: 0;
  box-sizing: border-box;
  padding: 56px 64px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 48px;
  color: var(--sp-on-ink);
}
.brand {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 18px;
  font-weight: 700;
}
.intro__text h1 {
  margin: 0;
  font-size: 44px;
  line-height: 1.2;
}
.intro__text p {
  margin: 16px 0 0;
  font-size: 16px;
  line-height: 1.7;
  color: var(--sp-on-ink-2);
}
.intro__foot {
  font-size: 12px;
  color: var(--sp-on-ink-3);
}
.panel {
  flex: 1 1 440px;
  min-width: 0;
  box-sizing: border-box;
  padding: 48px 24px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--sp-bg);
}
.card {
  width: 100%;
  max-width: 400px;
  box-sizing: border-box;
  padding: 40px;
  background: var(--sp-surface);
  border-radius: 16px;
  box-shadow: var(--sp-shadow-float);
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.card h2 {
  margin: 0;
  font-size: 26px;
  color: var(--sp-text);
}
.hint {
  margin: 6px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--sp-text-3);
}
.field {
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  color: var(--sp-text-3);
}
.error {
  margin-top: -8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--sp-bad-bg);
  color: var(--sp-bad-text);
  font-size: 13px;
}
.submit {
  width: 100%;
  height: 48px;
  font-size: 16px;
}
</style>
