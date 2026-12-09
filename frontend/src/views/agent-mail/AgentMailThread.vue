<script setup lang="ts">
import { AtSign } from 'lucide-vue-next'
import MailDetailDrawer from '../../components/MailDetailDrawer.vue'

const props = defineProps<{
  itemId?: number | null
  accountId?: number | null
  accountEmail?: string | null
}>()

const emit = defineEmits<{
  close: []
  openSettings: []
}>()
</script>

<template>
  <section
    class="agent-thread"
    aria-label="Agent 邮件线程"
    :data-item-id="props.itemId ?? ''"
    :data-account-id="props.accountId ?? ''"
  >
    <header class="thread-header">
      <AtSign :size="14" :stroke-width="1.5" aria-hidden="true" />
      <span class="thread-address">{{ props.accountEmail || 'Agent 线程' }}</span>
      <span class="thread-hint">{{ props.itemId ? '审阅线程' : '选择一封邮件' }}</span>
    </header>

    <div class="thread-body">
      <MailDetailDrawer
        :item-id="props.itemId"
        :account-id="props.accountId"
        embedded
        @close="emit('close')"
        @open-settings="emit('openSettings')"
      />
    </div>
  </section>
</template>

<style scoped>
.agent-thread {
  flex: 0 0 var(--detail-width);
  min-width: 360px;
  height: 100%;
  display: flex;
  flex-direction: column;
  border-left: 1px solid var(--border);
  background: var(--bg-surface);
}

.thread-header {
  min-height: 42px;
  padding: 0 14px;
  display: flex;
  align-items: center;
  gap: 6px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-panel);
  color: var(--text-secondary);
}

.thread-address {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-primary);
  font-family: var(--font-mono);
  font-size: 11px;
}

.thread-hint {
  margin-left: auto;
  flex-shrink: 0;
  color: var(--text-tertiary);
  font-size: 10px;
}

.thread-body {
  flex: 1;
  min-height: 0;
}

@media (max-width: 1100px) {
  .agent-thread {
    flex-basis: min(520px, 46vw);
  }
}
</style>
