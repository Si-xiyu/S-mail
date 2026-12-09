<script setup lang="ts">
import { AtSign, Key } from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import * as apiClient from '../../api/client'
import MailDetailDrawer from '../../components/MailDetailDrawer.vue'
import type { MailItemKeyAttribution, MailKeyAttributionEntry } from '../../types/mail'

const props = defineProps<{
  itemId?: number | null
  accountId?: number | null
  accountEmail?: string | null
}>()

const emit = defineEmits<{
  close: []
  openSettings: []
}>()

const OPERATION_LABELS: Record<string, string> = {
  READ_DETAIL: '读取邮件详情',
  SEND: '发送邮件'
}

const attribution = ref<MailItemKeyAttribution | null>(null)
const attributionLoading = ref(false)
const attributionError = ref<string | null>(null)
let attributionSequence = 0

const visibleEntries = computed(() => (attribution.value?.entries ?? []).slice(0, 2))
const hiddenEntryCount = computed(() =>
  Math.max(0, (attribution.value?.entries.length ?? 0) - visibleEntries.value.length)
)

const operationLabel = (entry: MailKeyAttributionEntry) =>
  OPERATION_LABELS[entry.operation] || entry.operation

const formatTime = (value: string | null | undefined) => {
  if (!value) return ''
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false })
}

const entryTitle = (entry: MailKeyAttributionEntry) => {
  const parts = [operationLabel(entry)]
  if (entry.keyName) parts.push(`Key：${entry.keyName}`)
  parts.push(entry.decision === 'DENY' ? '已拒绝' : '已允许')
  if (entry.reason) parts.push(`原因：${entry.reason}`)
  const time = formatTime(entry.occurredAt)
  if (time) parts.push(time)
  return parts.join(' · ')
}

const entryText = (entry: MailKeyAttributionEntry) => {
  const key = entry.maskedKey || '外部 Key'
  const operation = operationLabel(entry)
  return entry.decision === 'DENY' ? `${key} ${operation}（已拒绝）` : `${key} ${operation}`
}

const loadAttribution = async () => {
  const itemId = props.itemId
  attributionSequence += 1
  const sequence = attributionSequence
  attribution.value = null
  attributionError.value = null
  if (!itemId) {
    attributionLoading.value = false
    return
  }
  attributionLoading.value = true
  try {
    const result = await apiClient.getMailItemKeyAttribution(itemId)
    if (sequence !== attributionSequence) return
    attribution.value = result && Array.isArray(result.entries)
      ? result
      : { itemId, accountId: null, entries: [] }
  } catch {
    if (sequence !== attributionSequence) return
    attributionError.value = '无法读取 Key 归因'
  } finally {
    if (sequence === attributionSequence) attributionLoading.value = false
  }
}

watch(() => props.itemId, () => void loadAttribution(), { immediate: true })
</script>

<template>
  <section
    class="agent-thread"
    aria-label="Agent 邮件线程"
    :data-item-id="props.itemId ?? ''"
    :data-account-id="props.accountId ?? ''"
  >
    <header class="thread-header">
      <div class="thread-identity">
        <AtSign :size="14" :stroke-width="1.5" aria-hidden="true" />
        <span class="thread-address">{{ props.accountEmail || 'Agent 线程' }}</span>
        <span class="thread-hint">{{ props.itemId ? '审阅线程' : '选择一封邮件' }}</span>
      </div>

      <div
        v-if="props.itemId"
        class="thread-key-usage"
        role="status"
        aria-live="polite"
        aria-label="外部 Key 使用归因"
      >
        <template v-if="attributionLoading">正在读取 Key 归因…</template>
        <template v-else-if="attributionError">{{ attributionError }}</template>
        <template v-else-if="!visibleEntries.length">无归因记录</template>
        <template v-else>
          <span class="key-usage-lead">外部 Key</span>
          <span
            v-for="(entry, index) in visibleEntries"
            :key="`${entry.operation}-${entry.decision}-${index}`"
            class="key-usage-chip"
            :class="{ 'is-denied': entry.decision === 'DENY' }"
            :title="entryTitle(entry)"
          >
            <Key :size="11" :stroke-width="1.5" aria-hidden="true" />
            <span class="key-usage-text">{{ entryText(entry) }}</span>
          </span>
          <span v-if="hiddenEntryCount" class="key-usage-more">+{{ hiddenEntryCount }}</span>
        </template>
      </div>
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
  padding: 6px 14px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-panel);
  color: var(--text-secondary);
}

.thread-identity {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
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

.thread-key-usage {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
  min-height: 18px;
  color: var(--text-tertiary);
  font-size: 10px;
}

.key-usage-lead {
  flex-shrink: 0;
  color: var(--text-tertiary);
}

.key-usage-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  min-width: 0;
  padding: 1px 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-secondary);
}

.key-usage-chip.is-denied {
  border-color: var(--danger);
  color: var(--danger);
}

.key-usage-text {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.key-usage-more {
  color: var(--text-tertiary);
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
