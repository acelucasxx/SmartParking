<script setup lang="ts">
// 状态胶囊（设计规范第 4 节）：浅底 + 对应状态的文字色，左侧圆点，文字写明状态，不只靠颜色
import type { Label } from '@/devices/labels'

defineProps<{ value: Label }>()
</script>

<template>
  <span class="sp-status" :class="`sp-status--${value.type}`">{{ value.text }}</span>
</template>
