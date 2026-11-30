<script setup lang="ts">
// 侧边菜单图标：线性描边，颜色跟随文字（currentColor），按菜单 name 取图形；与设计稿一致，不引入图标库
defineProps<{ name: string }>()
</script>

<template>
  <svg
    width="18"
    height="18"
    viewBox="0 0 18 18"
    fill="none"
    stroke="currentColor"
    stroke-width="1.6"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
  >
    <template v-if="name === 'dashboard'">
      <rect x="2.5" y="2.5" width="5.5" height="5.5" rx="1.2" />
      <rect x="10" y="2.5" width="5.5" height="5.5" rx="1.2" />
      <rect x="2.5" y="10" width="5.5" height="5.5" rx="1.2" />
      <rect x="10" y="10" width="5.5" height="5.5" rx="1.2" />
    </template>
    <template v-else-if="name === 'device-import'">
      <path d="M9 2.5v8M5.5 7 9 10.5 12.5 7" />
      <path d="M3 12v2.5h12V12" />
    </template>
    <template v-else-if="name === 'devices'">
      <rect x="2.5" y="4" width="13" height="10" rx="1.5" />
      <path d="M5.5 11.5h7M5.5 8l3-2" />
    </template>
    <template v-else-if="name === 'users'">
      <circle cx="9" cy="6.5" r="3" />
      <path d="M3.5 15.5c.9-2.6 3-4 5.5-4s4.6 1.4 5.5 4" />
    </template>
    <template v-else-if="name === 'commands'">
      <path d="M3.5 4.5h11M3.5 9h11M3.5 13.5h7" />
    </template>
    <template v-else-if="name === 'alarms'">
      <path d="M9 2.5 16 15H2z" />
      <path d="M9 7.5v3.5M9 13v.1" />
    </template>
    <template v-else-if="name === 'settings'">
      <circle cx="9" cy="9" r="2.5" />
      <path d="M9 2v2M9 14v2M2 9h2M14 9h2M4 4l1.4 1.4M12.6 12.6 14 14M4 14l1.4-1.4M12.6 5.4 14 4" />
    </template>
    <circle v-else cx="9" cy="9" r="3" />
  </svg>
</template>
