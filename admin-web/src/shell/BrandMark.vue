<script setup lang="ts">
// 品牌标识占位：橙色圆角方块 + 抬起的闸杆（docs/design/design-system.md 第 6 节）。正式 logo 定稿后替换
withDefaults(defineProps<{ size?: number }>(), { size: 28 })
</script>

<template>
  <svg :width="size" :height="size" viewBox="0 0 28 28" aria-hidden="true">
    <rect width="28" height="28" rx="7" fill="#ff6e30" />
    <rect x="6" y="18" width="16" height="3" rx="1.5" fill="#fff" />
    <rect x="8" y="9" width="14" height="3" rx="1.5" fill="#fff" transform="rotate(-28 8 10.5)" />
  </svg>
</template>
