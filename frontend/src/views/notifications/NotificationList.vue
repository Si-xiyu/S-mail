<script setup lang="ts">
import { AlertTriangle, Inbox, Layers, Paperclip, RefreshCw } from 'lucide-vue-next'
import { computed } from 'vue'
import type { NotificationEvent } from '../../api/notifications'
import type { SendApproval } from '../../types/mail'
import {
  approvalStatusLabel,
  approvalStatusTone,
  eventStateLabels,
  eventSummary,
  eventTitle,
  formatDateTime,
  shortKeyId,
  type NotificationCategoryMeta
} from './notificationMeta'

const props = defineProps<{
  category: NotificationCategoryMeta
  approvals: SendApproval[]
  events: NotificationEvent[]
  total: number
  page: number
  pageSize: number
  loading: boolean
  error: string | null
  selectedId: string | null
}>()

const emit = defineEmits<{
  select: [id: string]
  refresh: []
  'previous-page': []
  'next-page': []
}>()

const totalPages = computed(() => Math.max(1, Math.ceil(props.total / Math.max(1, props.pageSize))))
const hasPagination = computed(() => props.total > props.pageSize)
const dataSourceReady = computed(() => props.category.source !== 'unavailable')

const emptyTitle = computed(() =>
  props.category.id === 'pending' ? '没有待审批的发信请求' : '还没有通知')
const emptyHint = computed(() =>
  props.category.id === 'pending'
    ? 'Agent 通过 Key 请求发信时会出现在这里。'
    : '此分类暂无记录。')
</script>

<template>
  <section class="notification-list-pane" :aria-label="`${category.label}列表`">
    <header class="list-head">
      <div class="list-heading">
        <h2>{{ category.label }}</h2>
        <p>{{ category.description }}</p>
      </div>
      <div v-if="dataSourceReady" class="list-actions">
        <span class="total-text">共 {{ total }} 条</span>
        <button
          type="button"
          class="refresh-btn"
          :disabled="loading"
          aria-label="刷新通知列表"
          @click="emit('refresh')"
        >
          <RefreshCw :size="13" :stroke-width="1.5" aria-hidden="true" />
          {{ loading ? '读取中…' : '刷新' }}
        </button>
      </div>
    </header>

    <div v-if="!dataSourceReady" class="empty-body" role="status">
      <Layers :size="26" :stroke-width="1.25" aria-hidden="true" />
      <h3>数据源尚未接入</h3>
      <p>
        {{ category.label }}暂时没有可用的数据来源。接入后会在这里列出需要处理的条目，
        现在不显示示例数据。
      </p>
    </div>

    <template v-else>
      <div v-if="loading" class="state loading-state" role="status">正在读取通知…</div>

      <div v-else-if="error && approvals.length === 0 && events.length === 0" class="state error-state" role="alert">
        <AlertTriangle :size="16" :stroke-width="1.5" aria-hidden="true" />
        <span>{{ error }}</span>
        <button type="button" class="retry-btn" @click="emit('refresh')">重试</button>
      </div>

      <template v-else>
        <div v-if="error" class="state error-state partial-state" role="alert">
          <AlertTriangle :size="16" :stroke-width="1.5" aria-hidden="true" />
          <span>部分数据源读取失败：{{ error }}</span>
          <button type="button" class="retry-btn" @click="emit('refresh')">重试</button>
        </div>

        <div v-if="approvals.length === 0 && events.length === 0" class="empty-body" role="status">
          <Inbox :size="26" :stroke-width="1.25" aria-hidden="true" />
          <h3>{{ emptyTitle }}</h3>
          <p>{{ emptyHint }}</p>
        </div>

        <ul v-else class="notification-rows">
          <li v-for="approval in approvals" :key="approval.id">
            <button
              type="button"
              class="notification-row"
              :class="{ selected: approval.id === selectedId }"
              :aria-current="approval.id === selectedId ? 'true' : undefined"
              @click="emit('select', approval.id)"
            >
              <span class="row-top">
                <span class="status-chip" :class="`tone-${approvalStatusTone(approval.status)}`">
                  {{ approvalStatusLabel(approval.status) }}
                </span>
                <span class="row-time">{{ formatDateTime(approval.requestedAt) }}</span>
              </span>

              <strong class="row-subject">{{ approval.subject || '（无主题）' }}</strong>

              <span class="row-meta">
                <span class="mono row-account">{{ approval.accountEmail }}</span>
                <span class="row-recipients">收件人：{{ approval.to.join('、') || '—' }}</span>
              </span>

              <span class="row-foot">
                <span v-if="approval.apiKeyId" class="mono">Key {{ shortKeyId(approval.apiKeyId) }}</span>
                <span v-if="approval.attachmentCount" class="row-attachment">
                  <Paperclip :size="11" :stroke-width="1.5" aria-hidden="true" />
                  {{ approval.attachmentCount }}
                </span>
                <span v-if="approval.attempts > 0">尝试 {{ approval.attempts }} 次</span>
              </span>
            </button>
          </li>
          <li v-for="event in events" :key="event.id">
            <button
              type="button"
              class="notification-row"
              :class="{ selected: event.id === selectedId }"
              :aria-current="event.id === selectedId ? 'true' : undefined"
              @click="emit('select', event.id)"
            >
              <span class="row-top">
                <span class="status-chip" :class="event.state === 'UNREAD' ? 'tone-pending' : 'tone-info'">
                  {{ eventStateLabels[event.state] }}
                </span>
                <span class="row-time">{{ formatDateTime(event.occurredAt) }}</span>
              </span>
              <strong class="row-subject">{{ eventTitle(event) }}</strong>
              <span class="row-meta">{{ eventSummary(event) }}</span>
            </button>
          </li>
        </ul>
      </template>

      <footer v-if="!loading && hasPagination" class="pagination-row">
        <span>第 {{ page }} / {{ totalPages }} 页 · 共 {{ total }} 条</span>
        <button type="button" :disabled="page <= 1" @click="emit('previous-page')">上一页</button>
        <button type="button" :disabled="page >= totalPages" @click="emit('next-page')">下一页</button>
      </footer>
    </template>
  </section>
</template>

<style scoped>
.notification-list-pane {
  flex: 1;
  min-width: 320px;
  height: 100%;
  display: flex;
  flex-direction: column;
  border-right: 1px solid var(--border);
  background: var(--bg-panel);
  overflow: hidden;
}

.list-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 16px 12px;
  border-bottom: 1px solid var(--border);
}

.list-heading {
  min-width: 0;
}

.list-heading h2 {
  margin: 0;
  font-size: 14px;
  line-height: 20px;
  font-weight: 600;
  color: var(--text-primary);
}

.list-heading p {
  margin-top: 4px;
  font-size: 11px;
  line-height: 1.55;
  color: var(--text-tertiary);
}

.list-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.total-text {
  color: var(--text-tertiary);
  font-size: 11px;
  white-space: nowrap;
}

.refresh-btn,
.retry-btn,
.pagination-row button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 0 8px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-secondary);
  font-size: 11px;
  cursor: pointer;
}

.refresh-btn:hover,
.retry-btn:hover,
.pagination-row button:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.refresh-btn:disabled,
.pagination-row button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.state {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 16px;
  padding: 12px;
  border-radius: var(--radius-md);
  font-size: 12px;
  line-height: 1.6;
}

.loading-state {
  color: var(--text-secondary);
  background: var(--bg-hover);
}

.error-state {
  color: var(--danger);
  background: var(--danger-soft);
}

.retry-btn {
  margin-left: auto;
}

.empty-body {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 32px 24px;
  color: var(--text-tertiary);
  text-align: center;
}

.empty-body h3 {
  margin: 0;
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 600;
}

.empty-body p {
  max-width: 300px;
  font-size: 11px;
  line-height: 1.65;
}

.notification-rows {
  flex: 1;
  min-height: 0;
  margin: 0;
  padding: 10px;
  list-style: none;
  overflow: auto;
}

.notification-rows li + li {
  margin-top: 6px;
}

.notification-row {
  display: flex;
  flex-direction: column;
  gap: 5px;
  width: 100%;
  padding: 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
}

.notification-row:hover {
  background: var(--bg-hover);
}

.notification-row.selected {
  background: var(--bg-surface);
  border-color: var(--border-strong);
}

.row-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.status-chip {
  padding: 1px 7px;
  border-radius: var(--radius-xs);
  font-size: 10px;
  line-height: 16px;
  flex-shrink: 0;
}

.status-chip.tone-pending {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.status-chip.tone-success {
  background: var(--success-soft);
  color: var(--success-strong);
}

.status-chip.tone-danger {
  background: var(--danger-soft);
  color: var(--danger);
}

.status-chip.tone-info {
  background: var(--accent-soft);
  color: var(--text-primary);
}

.row-time {
  color: var(--text-tertiary);
  font-size: 10px;
  white-space: nowrap;
}

.row-subject {
  font-size: 12px;
  line-height: 1.45;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  color: var(--text-secondary);
  font-size: 11px;
}

.row-account,
.row-recipients {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mono {
  font-family: var(--font-mono);
}

.row-foot {
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--text-tertiary);
  font-size: 10px;
}

.row-attachment {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}

.pagination-row {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  padding: 10px 16px;
  border-top: 1px solid var(--border);
  color: var(--text-tertiary);
  font-size: 11px;
}
</style>
