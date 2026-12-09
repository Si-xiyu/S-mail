<script setup lang="ts">
import { Inbox, MessageSquare, PlayCircle, Plus, RefreshCw } from 'lucide-vue-next'
import { computed } from 'vue'
import type { BotSessionFilter, BotSessionSummary } from '../../types/mail'
import { formatFullTime, formatRelativeTime, SESSION_FILTERS, sessionKindLabel } from './format'

const props = withDefaults(
  defineProps<{
    sessions: BotSessionSummary[]
    filter?: BotSessionFilter
    selectedSessionId?: number | null
    loading?: boolean
    error?: string | null
    creating?: boolean
    botName?: string
  }>(),
  {
    filter: 'all',
    selectedSessionId: null,
    loading: false,
    error: null,
    creating: false,
    botName: ''
  }
)

const emit = defineEmits<{
  'update:filter': [filter: BotSessionFilter]
  selectSession: [sessionId: number]
  createSession: []
  retry: []
}>()

const isRunFilter = computed(() => props.filter === 'run')
const showCreate = computed(() => !isRunFilter.value)
</script>

<template>
  <section class="session-panel" aria-label="会话列表">
    <header class="panel-header">
      <div class="header-copy">
        <h2>会话</h2>
        <small v-if="botName">{{ botName }}</small>
      </div>
      <button
        v-if="showCreate"
        type="button"
        class="new-button"
        :disabled="creating"
        @click="emit('createSession')"
      >
        <Plus :size="14" :stroke-width="1.5" />
        {{ creating ? '创建中…' : '新对话' }}
      </button>
    </header>

    <div class="filter-tabs" role="tablist" aria-label="会话筛选">
      <button
        v-for="option in SESSION_FILTERS"
        :key="option.value"
        type="button"
        class="filter-tab"
        :class="{ active: filter === option.value }"
        role="tab"
        :aria-selected="filter === option.value"
        @click="emit('update:filter', option.value)"
      >
        {{ option.label }}
      </button>
    </div>

    <div class="session-list" role="list">
      <button
        v-for="session in sessions"
        :key="session.id"
        type="button"
        class="session-row"
        :class="{ active: session.id === selectedSessionId, run: session.kind === 'run' }"
        role="listitem"
        :aria-current="session.id === selectedSessionId ? 'true' : undefined"
        :title="formatFullTime(session.lastMessageAt || session.updatedAt)"
        @click="emit('selectSession', session.id)"
      >
        <span class="session-main">
          <span class="session-title">{{ session.title || '新对话' }}</span>
          <span class="session-preview">{{ session.preview || '暂无消息' }}</span>
        </span>
        <span class="session-meta">
          <time :datetime="session.lastMessageAt || session.updatedAt">
            {{ formatRelativeTime(session.lastMessageAt || session.updatedAt) }}
          </time>
          <span
            v-if="session.kind === 'run'"
            class="kind-tag"
            title="自动运行记录即将支持，当前为只读展示"
          >
            <PlayCircle :size="11" :stroke-width="1.5" aria-hidden="true" />
            {{ sessionKindLabel(session.kind) }} · 即将支持
          </span>
        </span>
      </button>

      <div v-if="loading && !sessions.length" class="list-state">
        <span class="spinner" aria-hidden="true" />
        正在加载会话…
      </div>

      <div v-else-if="error" class="list-state error" role="alert">
        <span>{{ error }}</span>
        <button type="button" class="text-button" @click="emit('retry')">
          <RefreshCw :size="13" :stroke-width="1.5" />
          重试
        </button>
      </div>

      <div v-else-if="!sessions.length && isRunFilter" class="empty-state">
        <PlayCircle :size="26" :stroke-width="1.25" aria-hidden="true" />
        <strong>自动运行记录即将支持</strong>
        <p>自动化流程的触发与运行记录将在后续版本开放，当前不提供创建入口。</p>
      </div>

      <div v-else-if="!sessions.length" class="empty-state">
        <MessageSquare :size="26" :stroke-width="1.25" aria-hidden="true" />
        <strong>还没有会话</strong>
        <p>向这个 Bot 提一个问题，开始第一段对话。</p>
        <button type="button" class="empty-action" :disabled="creating" @click="emit('createSession')">
          <Inbox :size="13" :stroke-width="1.5" />
          开始新对话
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.session-panel {
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-panel);
  border-right: 1px solid var(--border);
}

.panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 16px 14px 10px;
}

.header-copy {
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.header-copy h2 {
  color: var(--text-primary);
  font-size: 15px;
  line-height: 22px;
  font-weight: 600;
}

.header-copy small {
  color: var(--text-tertiary);
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.new-button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: 0 0 auto;
  padding: 5px 9px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  font-size: 12px;
  cursor: pointer;
}

.new-button:hover:not(:disabled) {
  background: var(--bg-hover);
}

.new-button:disabled {
  color: var(--text-tertiary);
  cursor: wait;
}

.filter-tabs {
  display: flex;
  gap: 3px;
  padding: 0 12px 10px;
  border-bottom: 1px solid var(--border);
}

.filter-tab {
  flex: 1;
  padding: 5px 6px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  cursor: pointer;
}

.filter-tab:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.filter-tab.active {
  background: var(--bg-hover);
  color: var(--text-primary);
  font-weight: 600;
}

.session-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 6px 8px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.session-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  padding: 9px 10px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
}

.session-row:hover {
  background: var(--bg-hover);
}

.session-row.active {
  background: var(--bg-hover);
}

.session-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.session-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
  line-height: 18px;
}

.session-preview {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-secondary);
  font-size: 11px;
  line-height: 16px;
}

.session-meta {
  flex: 0 0 auto;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  color: var(--text-tertiary);
  font-size: 10px;
  white-space: nowrap;
}

.kind-tag {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 5px;
  border-radius: 999px;
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: 10px;
}

.list-state {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 12px 10px;
  color: var(--text-tertiary);
  font-size: 12px;
}

.list-state.error {
  flex-direction: column;
  align-items: flex-start;
  color: var(--danger);
}

.text-button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--text-primary);
  font-size: 12px;
  padding: 0;
  text-decoration: underline;
  cursor: pointer;
}

.empty-state {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 28px 22px;
  color: var(--text-tertiary);
  text-align: center;
}

.empty-state strong {
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 600;
}

.empty-state p {
  max-width: 240px;
  font-size: 12px;
  line-height: 1.6;
}

.empty-action {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-top: 4px;
  padding: 6px 11px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  font-size: 12px;
  cursor: pointer;
}

.empty-action:hover:not(:disabled) {
  background: var(--bg-hover);
}

.spinner {
  width: 11px;
  height: 11px;
  border: 1.5px solid var(--border-strong);
  border-top-color: var(--text-tertiary);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
