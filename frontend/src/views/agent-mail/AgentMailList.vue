<script setup lang="ts">
import {
  ChevronLeft,
  ChevronRight,
  Inbox,
  RefreshCw,
  TriangleAlert
} from 'lucide-vue-next'
import { computed } from 'vue'
import type { MailboxItem } from '../../types/mail'
import { AGENT_FOLDER_LABELS, type AgentFolderKey } from './types'

const props = defineProps<{
  items: MailboxItem[]
  selectedItemId?: number | null
  loading: boolean
  error?: string | null
  notice?: string | null
  title: string
  subtitle: string
  mode: 'all' | 'folder'
  page: number
  pageSize: number
  total: number
}>()

const emit = defineEmits<{
  select: [item: MailboxItem]
  retry: []
  refresh: []
  changePage: [page: number]
}>()

const rangeStart = computed(() =>
  props.total ? (props.page - 1) * props.pageSize + 1 : 0
)
const rangeEnd = computed(() => Math.min(props.page * props.pageSize, props.total))
const hasPrevious = computed(() => props.page > 1)
const hasNext = computed(() => props.page * props.pageSize < props.total)

const folderLabel = (folder: string) =>
  AGENT_FOLDER_LABELS[folder as AgentFolderKey] || folder

const formatTime = (value: string) => {
  const timestamp = new Date(value).getTime()
  if (Number.isNaN(timestamp)) return ''
  const date = new Date(timestamp)
  const now = new Date()
  const sameDay = date.toDateString() === now.toDateString()
  if (sameDay) {
    return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
  }
  if (date.getFullYear() === now.getFullYear()) {
    return `${date.getMonth() + 1}/${date.getDate()}`
  }
  return date.toLocaleDateString()
}
</script>

<template>
  <section class="agent-list" aria-label="Agent 邮件列表">
    <header class="list-header">
      <div class="title-row">
        <div class="title-copy">
          <h2>{{ props.title }}</h2>
          <p>{{ props.subtitle }}</p>
        </div>
        <button
          type="button"
          class="refresh-button"
          title="刷新列表"
          aria-label="刷新列表"
          :disabled="props.loading"
          @click="emit('refresh')"
        >
          <RefreshCw :size="15" :stroke-width="1.5" />
        </button>
      </div>
      <p v-if="props.notice" class="notice" role="status">
        <TriangleAlert :size="13" :stroke-width="1.5" aria-hidden="true" />
        {{ props.notice }}
      </p>
    </header>

    <div v-if="props.loading" class="state" role="status">正在加载 Agent 邮件…</div>
    <div v-else-if="props.error" class="state error" role="alert">
      <TriangleAlert :size="20" :stroke-width="1.5" aria-hidden="true" />
      <span>{{ props.error }}</span>
      <button type="button" @click="emit('retry')">重试</button>
    </div>
    <div v-else-if="!props.items.length" class="state empty">
      <Inbox :size="28" :stroke-width="1.25" aria-hidden="true" />
      <p>当前视图暂无邮件</p>
      <button type="button" @click="emit('refresh')">刷新</button>
    </div>
    <div v-else class="rows" role="list">
      <article
        v-for="item in props.items"
        :key="item.itemId"
        class="mail-row"
        :class="{ selected: props.selectedItemId === item.itemId, unread: !item.read }"
        role="listitem"
        tabindex="0"
        :data-item-id="item.itemId"
        @click="emit('select', item)"
        @keydown.enter.prevent="emit('select', item)"
        @keydown.space.prevent="emit('select', item)"
      >
        <span v-if="!item.read" class="unread-dot" aria-label="未读" />
        <div class="row-body">
          <div class="row-top">
            <span class="sender">{{ item.senderEmail }}</span>
            <time class="row-time">{{ formatTime(item.receivedAt) }}</time>
          </div>
          <div class="row-subject">
            <span class="subject">{{ item.subject || '（无主题）' }}</span>
          </div>
          <div class="row-bottom">
            <span class="preview">{{ item.preview || '（无正文预览）' }}</span>
            <span v-if="props.mode === 'all' && item.accountEmail" class="account-source" :title="item.accountEmail">
              {{ item.accountEmail }}
            </span>
            <span class="folder-pill">{{ folderLabel(item.folder) }}</span>
          </div>
        </div>
      </article>
    </div>

    <footer class="list-footer">
      <span v-if="props.mode === 'all'" class="merged-note">
        合并视图：每个地址取收件箱第 1 页（最多 20 封），共 {{ props.items.length }} 封
      </span>
      <span v-else class="pagination">{{ rangeStart }}–{{ rangeEnd }} / {{ props.total }}</span>

      <div v-if="props.mode === 'folder'" class="pagination-actions">
        <button
          type="button"
          class="icon-button"
          title="上一页"
          aria-label="上一页"
          :disabled="!hasPrevious"
          @click="emit('changePage', props.page - 1)"
        >
          <ChevronLeft :size="15" :stroke-width="1.5" />
        </button>
        <button
          type="button"
          class="icon-button"
          title="下一页"
          aria-label="下一页"
          :disabled="!hasNext"
          @click="emit('changePage', props.page + 1)"
        >
          <ChevronRight :size="15" :stroke-width="1.5" />
        </button>
      </div>
    </footer>
  </section>
</template>

<style scoped>
.agent-list {
  flex: 1;
  min-width: 340px;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-panel);
}

.list-header {
  padding: 12px 14px 9px;
  border-bottom: 1px solid var(--border);
}

.title-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.title-copy {
  min-width: 0;
}

.title-copy h2 {
  margin: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-primary);
  font-size: 14px;
}

.title-copy p {
  margin: 3px 0 0;
  color: var(--text-tertiary);
  font-size: 11px;
  line-height: 1.45;
}

.refresh-button {
  width: 28px;
  height: 28px;
  flex-shrink: 0;
  display: inline-grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
}

.refresh-button:hover:not(:disabled) {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.refresh-button:disabled {
  opacity: 0.4;
  cursor: default;
}

.notice {
  display: flex;
  align-items: flex-start;
  gap: 5px;
  margin: 8px 0 0;
  padding: 5px 8px;
  border-radius: var(--radius-sm);
  background: var(--warning-soft);
  color: var(--warning-strong);
  font-size: 11px;
  line-height: 1.45;
}

.rows {
  flex: 1;
  overflow-y: auto;
}

.mail-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--border);
  cursor: pointer;
  outline: none;
}

.mail-row:hover,
.mail-row.selected {
  background: var(--bg-hover);
}

.mail-row:focus-visible {
  box-shadow: inset 0 0 0 2px var(--accent);
}

.unread-dot {
  width: 6px;
  height: 6px;
  margin-top: 6px;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--accent);
}

.row-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.row-top,
.row-bottom {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.sender {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-primary);
  font-size: 13px;
}

.unread .sender,
.unread .subject {
  font-weight: 600;
}

.row-time {
  flex-shrink: 0;
  color: var(--text-tertiary);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}

.row-subject {
  min-width: 0;
}

.subject {
  display: block;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-secondary);
  font-size: 13px;
}

.preview {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-tertiary);
  font-size: 11px;
}

.account-source {
  max-width: 45%;
  flex-shrink: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-tertiary);
  font-family: var(--font-mono);
  font-size: 10px;
}

.folder-pill {
  flex-shrink: 0;
  padding: 0 5px;
  border-radius: var(--radius-xs);
  background: var(--bg-hover);
  color: var(--text-secondary);
  font-size: 10px;
  line-height: 16px;
}

.state {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 9px;
  padding: 24px;
  color: var(--text-tertiary);
  font-size: 12px;
  text-align: center;
}

.state.error {
  color: var(--danger);
}

.state button,
.state.error button {
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.state button:hover {
  background: var(--bg-hover);
}

.list-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 14px;
  border-top: 1px solid var(--border);
  background: var(--bg-panel);
}

.merged-note,
.pagination {
  color: var(--text-tertiary);
  font-size: 10px;
  line-height: 1.4;
  font-variant-numeric: tabular-nums;
}

.pagination-actions {
  display: flex;
  gap: 2px;
}

.icon-button {
  width: 26px;
  height: 26px;
  display: inline-grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
}

.icon-button:hover:not(:disabled) {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.icon-button:disabled {
  opacity: 0.4;
  cursor: default;
}
</style>
