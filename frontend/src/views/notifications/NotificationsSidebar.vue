<script setup lang="ts">
import { Bell, ClipboardCheck, KeyRound, Layers, PlugZap, ShieldAlert, Workflow } from 'lucide-vue-next'
import type { Component } from 'vue'
import type { NotificationCategoryId, NotificationCategoryMeta } from './notificationMeta'

defineProps<{
  activeId: NotificationCategoryId
  pendingCount: number
  categories: NotificationCategoryMeta[]
}>()

const emit = defineEmits<{
  select: [id: NotificationCategoryId]
}>()

const categoryIcons: Record<NotificationCategoryId, Component> = {
  pending: ClipboardCheck,
  'keys-expiring': KeyRound,
  'connection-failure': PlugZap,
  'automation-failure': Workflow,
  'security-access': ShieldAlert,
  all: Layers
}

const countText = (count: number): string => (count > 99 ? '99+' : String(count))
</script>

<template>
  <aside class="notifications-range" aria-label="通知分类">
    <header class="range-head">
      <h1>
        <Bell :size="16" :stroke-width="1.5" aria-hidden="true" />
        通知
      </h1>
      <p>需要你决定的事项集中在这里。</p>
    </header>

    <nav class="category-list" aria-label="通知分类">
      <button
        v-for="category in categories"
        :key="category.id"
        type="button"
        class="category-item"
        :class="{ active: category.id === activeId, muted: category.source === 'unavailable' }"
        :aria-current="category.id === activeId ? 'page' : undefined"
        :title="category.description"
        @click="emit('select', category.id)"
      >
        <span class="category-icon" aria-hidden="true">
          <component :is="categoryIcons[category.id]" :size="16" :stroke-width="1.5" />
        </span>
        <span class="category-label">{{ category.label }}</span>
        <span
          v-if="category.id === 'pending' && pendingCount > 0"
          class="count-badge"
          :aria-label="`${pendingCount} 项待审批发信`"
        >{{ countText(pendingCount) }}</span>
        <span v-else-if="category.source === 'unavailable'" class="source-tag">未接入</span>
      </button>
    </nav>

    <p class="range-footnote">
      批准与驳回只在这里完成；Agent Mail 与 Bots 只显示状态并提供跳转。
    </p>
  </aside>
</template>

<style scoped>
.notifications-range {
  width: var(--range-width);
  flex: 0 0 var(--range-width);
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  padding: 16px 8px 12px;
  border-right: 1px solid var(--border);
  background: var(--bg-panel);
  overflow: auto;
}

.range-head {
  padding: 0 8px 14px;
}

.range-head h1 {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  font-size: 15px;
  line-height: 22px;
  font-weight: 600;
  color: var(--text-primary);
}

.range-head p {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--text-tertiary);
}

.category-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.category-item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 34px;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  text-align: left;
  cursor: pointer;
}

.category-item:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.category-item.active {
  background: var(--bg-hover);
  color: var(--text-primary);
  font-weight: 600;
}

.category-item.muted:not(.active) {
  color: var(--text-tertiary);
}

.category-icon {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
}

.category-label {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.count-badge {
  min-width: 18px;
  height: 17px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--text-secondary);
  color: var(--bg-surface);
  font-size: 10px;
  line-height: 17px;
  font-weight: 600;
  text-align: center;
  flex-shrink: 0;
}

.source-tag {
  padding: 0 5px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-xs);
  color: var(--text-tertiary);
  font-size: 10px;
  line-height: 15px;
  flex-shrink: 0;
}

.range-footnote {
  margin-top: auto;
  padding: 14px 8px 0;
  color: var(--text-tertiary);
  font-size: 11px;
  line-height: 1.65;
}
</style>
