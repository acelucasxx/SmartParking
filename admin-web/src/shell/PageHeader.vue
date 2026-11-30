<script setup lang="ts">
// 页面标题区（设计规范第 4 节）：左侧大标题 + 一行灰色说明，右侧放本页的主操作
defineProps<{ title: string; subtitle?: string }>()
</script>

<template>
  <div class="page-header">
    <div class="page-header__text">
      <h1>{{ title }}</h1>
      <p v-if="subtitle || $slots.subtitle">
        <slot name="subtitle">{{ subtitle }}</slot>
      </p>
    </div>
    <div v-if="$slots.default" class="page-header__actions">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.page-header {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: flex-end;
  gap: 16px;
  margin-bottom: 20px;
}
.page-header__text {
  min-width: 0;
}
h1 {
  margin: 0;
  font-size: 26px;
  font-weight: 700;
  line-height: 1.3;
  color: var(--sp-text);
}
p {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--sp-text-3);
}
.page-header__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
</style>
