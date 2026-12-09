<script setup lang="ts">
import { computed } from 'vue'
import type { BotMessageView } from '../../types/mail'
import { renderChatMarkdown } from './chatMarkdown'
import { formatFullTime } from './format'

const props = defineProps<{
  message: BotMessageView
}>()

const isAssistant = computed(() => props.message.role === 'assistant')
const isUser = computed(() => props.message.role === 'user')
const isSystem = computed(() => !isAssistant.value && !isUser.value)
const rendered = computed(() => (isAssistant.value ? renderChatMarkdown(props.message.content) : ''))
const timestamp = computed(() => formatFullTime(props.message.createdAt))

const toolTags = computed(() => {
  const raw = props.message.toolCalls
  if (!Array.isArray(raw)) return []
  return raw
    .filter(item => item && typeof item === 'object')
    .map(item => {
      const record = item as Record<string, unknown>
      return {
        name: String(record.tool ?? record.name ?? 'tool'),
        source: record.source ? String(record.source) : null
      }
    })
})
</script>

<template>
  <div class="message-row" :class="message.role">
    <div v-if="isSystem" class="system-line">
      <span>{{ message.content }}</span>
    </div>
    <div v-else class="bubble">
      <template v-if="isAssistant">
        <div v-if="rendered" class="rich-text" v-html="rendered" />
        <p v-else class="plain-text">{{ message.content }}</p>
      </template>
      <p v-else class="plain-text">{{ message.content }}</p>

      <div v-if="isAssistant && (toolTags.length || timestamp)" class="message-meta">
        <span v-for="tag in toolTags" :key="tag.name + (tag.source || '')" class="meta-tag">
          {{ tag.name }}<template v-if="tag.source"> · {{ tag.source }}</template>
        </span>
        <time v-if="timestamp" :datetime="message.createdAt">{{ timestamp }}</time>
      </div>
    </div>
  </div>
</template>

<style scoped>
.message-row {
  display: flex;
  width: 100%;
}

.message-row.user {
  justify-content: flex-end;
}

.message-row.assistant {
  justify-content: flex-start;
}

.message-row.tool,
.message-row.system {
  justify-content: center;
}

.bubble {
  max-width: min(78%, 680px);
  padding: 10px 13px;
  border-radius: var(--radius-lg);
  font-size: 13px;
  line-height: 1.6;
  color: var(--text-primary);
  background: var(--bg-hover);
}

.message-row.user .bubble {
  background: var(--accent);
  color: var(--accent-contrast);
}

.plain-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.rich-text :deep(p) {
  margin: 0;
}

.rich-text :deep(p + p),
.rich-text :deep(p + ul),
.rich-text :deep(p + ol),
.rich-text :deep(p + pre),
.rich-text :deep(ul + p),
.rich-text :deep(ol + p),
.rich-text :deep(pre + p) {
  margin-top: 8px;
}

.rich-text :deep(ul),
.rich-text :deep(ol) {
  margin: 4px 0;
  padding-left: 20px;
}

.rich-text :deep(code) {
  font-family: var(--font-mono);
  font-size: 12px;
  padding: 1px 4px;
  border-radius: var(--radius-xs);
  background: var(--bg-subtle);
}

.rich-text :deep(pre) {
  overflow-x: auto;
  padding: 9px 11px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
}

.rich-text :deep(pre code) {
  padding: 0;
  background: transparent;
}

.rich-text :deep(a) {
  color: var(--accent);
}

.message-row.user .rich-text :deep(a) {
  color: var(--accent-contrast);
  text-decoration: underline;
}

.message-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 6px;
  color: var(--text-tertiary);
  font-size: 11px;
}

.meta-tag {
  padding: 1px 6px;
  border-radius: 999px;
  background: var(--bg-subtle);
  color: var(--text-secondary);
}

.system-line {
  max-width: 80%;
  color: var(--text-tertiary);
  font-size: 11px;
  text-align: center;
}
</style>
