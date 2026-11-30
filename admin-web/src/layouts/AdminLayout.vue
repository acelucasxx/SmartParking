<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElNotification } from 'element-plus'
import { get } from '@/api/http'
import { can, visibleMenu } from '@/auth/access'
import { sessionPhase } from '@/auth/idle'
import { ROLE_LABEL } from '@/auth/types'
import type { Paged } from '@/devices/types'
import BrandMark from '@/shell/BrandMark.vue'
import MenuIcon from '@/shell/MenuIcon.vue'
import { avatarInitial, badgeText, breadcrumb } from '@/shell/shell'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const menu = computed(() => (auth.profile?.mustChangePassword ? [] : visibleMenu(auth.profile)))
const roleLabel = computed(() => (auth.profile ? ROLE_LABEL[auth.profile.role] : ''))
const activePath = computed(() => (route.meta.activeMenu as string | undefined) ?? route.path)
const crumbs = computed(() =>
  breadcrumb(
    {
      path: route.path,
      title: route.meta.title as string | undefined,
      activeMenu: route.meta.activeMenu as string | undefined,
    },
    menu.value,
  ),
)

// 侧边栏“告警中心”的未处理数：有告警权限才查；每分钟、以及切换页面（可能刚处理完告警）时刷新，失败时保持原值
const openAlarms = ref(0)
const alarmBadge = computed(() => badgeText(openAlarms.value))
async function refreshAlarms() {
  if (!auth.token || !can(auth.profile, 'alarm:view') || auth.profile?.mustChangePassword) return
  try {
    const page = await get<Paged<unknown>>('/alarms', { status: 'OPEN', page: 1, size: 1 })
    openAlarms.value = page.total
  } catch {
    // 徽标只是提示，查询失败不打扰操作
  }
}
watch(() => route.path, refreshAlarms)

// 会话超时：空闲 30 分钟、自登录起 12 小时（auth/idle.ts）。到期前 2 分钟提醒一次，到期回登录页
let sessionTimer: number | undefined
let alarmTimer: number | undefined
let warned = false
function checkSession() {
  if (!auth.token) return
  const phase = sessionPhase(
    { loginAt: auth.loginAt, lastActivityAt: auth.lastActivityAt },
    Date.now(),
  )
  if (phase === 'expired') {
    auth.expire('长时间未操作，登录已过期，请重新登录')
  } else if (phase === 'expiring' && !warned) {
    warned = true
    ElNotification.warning({
      title: '会话即将超时',
      message: '2 分钟内没有操作将自动退出，进行任意操作可继续使用。',
    })
  } else if (phase === 'active') {
    warned = false
  }
}
onMounted(() => {
  sessionTimer = window.setInterval(checkSession, 15_000)
  alarmTimer = window.setInterval(refreshAlarms, 60_000)
  refreshAlarms()
})
onBeforeUnmount(() => {
  window.clearInterval(sessionTimer)
  window.clearInterval(alarmTimer)
})

async function onCommand(command: string) {
  if (command === 'password') router.push({ name: 'password' })
  else if (command === 'logout') {
    await auth.logout()
    router.replace({ name: 'login' })
  }
}
</script>

<template>
  <div class="shell">
    <nav class="aside" aria-label="主菜单">
      <div class="brand">
        <BrandMark />
        <span>智能车位道闸</span>
      </div>
      <router-link
        v-for="m in menu"
        :key="m.name"
        :to="m.path"
        class="nav"
        :class="{ 'nav--on': activePath === m.path }"
        :aria-current="activePath === m.path ? 'page' : undefined"
      >
        <MenuIcon :name="m.name" />
        <span class="nav__text">{{ m.title }}</span>
        <span
          v-if="m.name === 'alarms' && alarmBadge"
          class="nav__badge"
          :aria-label="`${alarmBadge} 条未处理`"
          >{{ alarmBadge }}</span
        >
      </router-link>
    </nav>

    <div class="body">
      <header class="header">
        <nav class="crumbs" aria-label="当前位置">
          <template v-for="(c, i) in crumbs" :key="i">
            <span v-if="i > 0" class="crumbs__sep" aria-hidden="true">/</span>
            <router-link v-if="c.path && i < crumbs.length - 1" :to="c.path" class="crumbs__link">{{
              c.title
            }}</router-link>
            <span v-else class="crumbs__current">{{ c.title }}</span>
          </template>
        </nav>
        <el-dropdown v-if="auth.profile" trigger="click" @command="onCommand">
          <button type="button" class="account">
            <span class="account__avatar" aria-hidden="true">{{
              avatarInitial(auth.profile.displayName)
            }}</span>
            <span>{{ auth.profile.displayName }}</span>
            <span class="account__role">{{ roleLabel }}</span>
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="password">修改密码</el-dropdown-item>
              <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </header>
      <main class="main">
        <router-view />
      </main>
    </div>
  </div>
</template>

<style scoped>
.shell {
  display: flex;
  min-height: 100%;
  background: var(--sp-bg);
}
.aside {
  flex: none;
  width: 232px;
  background: var(--sp-ink);
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 20px 0;
  position: sticky;
  top: 0;
  height: 100vh;
  box-sizing: border-box;
  overflow-y: auto;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 20px 20px;
  color: var(--sp-on-ink);
  font-size: 16px;
  font-weight: 700;
}
.nav {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 20px;
  color: var(--sp-on-ink-2);
  font-size: 14px;
  text-decoration: none;
  border-left: 3px solid transparent;
}
.nav:hover {
  color: var(--sp-on-ink);
  background: var(--sp-ink-2);
}
.nav:focus-visible {
  outline: 2px solid var(--sp-brand);
  outline-offset: -2px;
}
.nav--on {
  color: var(--sp-on-ink);
  background: var(--sp-ink-2);
  border-left-color: var(--sp-brand);
}
.nav__text {
  flex: 1;
}
.nav__badge {
  min-width: 20px;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--sp-bad);
  color: #fff;
  font-size: 12px;
  line-height: 20px;
  text-align: center;
  font-variant-numeric: tabular-nums;
  box-sizing: border-box;
}
.body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 32px;
  background: var(--sp-surface);
  border-bottom: 1px solid var(--sp-border);
}
.crumbs {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--sp-text-3);
}
.crumbs__link {
  color: var(--sp-text-3);
  text-decoration: none;
}
.crumbs__link:hover {
  color: var(--sp-link);
}
.crumbs__current {
  color: var(--sp-text);
}
.account {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  border: 0;
  background: transparent;
  padding: 4px;
  font: inherit;
  font-size: 14px;
  color: var(--sp-text-2);
  cursor: pointer;
  border-radius: 999px;
}
.account:focus-visible {
  outline: 2px solid var(--sp-brand);
}
.account__avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: var(--sp-ink-2);
  color: #fff;
  display: grid;
  place-items: center;
  font-size: 13px;
}
.account__role {
  padding: 0 10px;
  border-radius: 999px;
  background: var(--sp-off-bg);
  color: var(--sp-off-text);
  font-size: 12px;
  line-height: 22px;
}
.main {
  flex: 1;
  padding: 28px 32px 48px;
  width: 100%;
  max-width: 1344px;
  box-sizing: border-box;
}
</style>
