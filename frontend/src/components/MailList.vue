<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {
  AlertTriangle,
  Archive,
  ChevronLeft,
  ChevronRight,
  Inbox,
  Mail,
  MailOpen,
  Paperclip,
  RefreshCw,
  Star,
  Trash2,
  X
} from 'lucide-vue-next'
import { computed, ref } from 'vue'
import { SMART_VIEW_IDS, useMailStore } from '../stores/mailStore'
import type { MailboxItem } from '../types/mail'
import { formatRelativeTimeZh, senderAvatarStyle } from '../utils/formatTime'
import DailyBriefingCard from './DailyBriefingCard.vue'

const props = defineProps<{
  compact?: boolean
  activeItemId?: number | null
}>()

const mailStore = useMailStore()
const selectedItemId = ref<number | null>(null)

const emit = defineEmits<{
  selectMail: [itemId: number]
  openSettings: []
}>()

const showBriefing = computed(() =>
  mailStore.aiEnabled &&
  (mailStore.currentLabel === 'INBOX' || SMART_VIEW_IDS.includes(mailStore.currentLabel))
)

const items = computed(() => mailStore.currentMailItems)

const allSelected = computed(() =>
  items.value.length > 0 && items.value.every(item => mailStore.selectedItemIds.includes(item.itemId))
)

const isChecked = (itemId: number) => mailStore.selectedItemIds.includes(itemId)
const isRowSelected = (itemId: number) => (props.activeItemId ?? selectedItemId.value) === itemId

const handleSelectMail = async (item: MailboxItem) => {
  selectedItemId.value = item.itemId
  if (!item.read) {
    try {
      await mailStore.markMailRead(item.itemId, true)
    } catch (error) {
      ElMessage.error(error instanceof Error ? error.message : '更新已读状态失败')
    }
  }
  emit('selectMail', item.itemId)
}

const handleToggleStar = async (item: MailboxItem) => {
  try {
    await mailStore.starMail(item.itemId, !item.starred)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新星标状态失败')
  }
}

const handleToggleRead = async (item: MailboxItem) => {
  try {
    await mailStore.markMailRead(item.itemId, !item.read)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新已读状态失败')
  }
}

const handleQuickDelete = async (item: MailboxItem) => {
  try {
    await mailStore.deleteItem(item.itemId)
    ElMessage.success(item.folder === 'TRASH' ? '已永久删除' : '已移至垃圾箱')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '删除失败')
  }
}

const handleQuickArchive = async (item: MailboxItem) => {
  try {
    await mailStore.moveMail(item.itemId, 'ARCHIVE')
    ElMessage.success('已归档')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '归档失败')
  }
}

const handleSyncExternal = async () => {
  try {
    const count = await mailStore.syncAllExternalAccounts()
    ElMessage.success(count > 0 ? `已从外部邮箱同步 ${count} 封新邮件` : '外部邮箱已是最新')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '外部邮箱同步失败')
  }
}

const visibleAccountIssues = computed(() => {
  const issues = mailStore.accountIssues || []
  if (mailStore.activeAccountId === null) return issues
  return issues.filter(a => a.id === mailStore.activeAccountId)
})

const providerBadgeLabel = (providerType?: string | null) => {
  if (providerType === 'IMAP_SMTP') return 'IMAP'
  if (providerType === 'GMAIL') return 'Gmail'
  return '本地'
}

const runBatch = async (fn: () => Promise<void>, okText: string) => {
  try {
    await fn()
    ElMessage.success(okText)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '批量操作失败')
  }
}

const rangeStart = computed(() => mailStore.total ? (mailStore.page - 1) * mailStore.pageSize + 1 : 0)
const rangeEnd = computed(() => Math.min(mailStore.page * mailStore.pageSize, mailStore.total))
const hasPrevious = computed(() => mailStore.page > 1)
const hasNext = computed(() => mailStore.page * mailStore.pageSize < mailStore.total)

const changePage = async (nextPage: number) => {
  if (mailStore.hasActiveFilters) {
    await mailStore.searchMailbox({ ...mailStore.advancedFilters, keyword: mailStore.searchQuery }, nextPage)
  } else if (mailStore.currentLabel === 'STARRED') {
    await mailStore.loadStarredMails(nextPage)
  } else {
    await mailStore.loadMailbox(mailStore.currentLabel, nextPage, mailStore.pageSize)
  }
}

const priorityLabel = (priority: string) => {
  const map: Record<string, string> = { URGENT: '紧急', HIGH: '高', NORMAL: '普通', LOW: '低' }
  return map[priority] || priority
}
</script>

<template>
  <div class="mail-list" :class="{ compact: props.compact }">
    <div class="list-header">
      <div class="header-left">
        <input
          type="checkbox"
          class="checkbox"
          :checked="allSelected"
          @change="mailStore.toggleSelectAll(($event.target as HTMLInputElement).checked)"
        />
        <button
          type="button"
          class="refresh-btn"
          title="刷新"
          :disabled="mailStore.isLoading"
          @click="mailStore.refreshCurrent()"
        >
          <RefreshCw :size="15" :class="{ spinning: mailStore.isLoading }" />
        </button>

        <button
          v-if="mailStore.externalAccounts?.length > 0"
          type="button"
          class="sync-external-btn"
          title="同步外部邮箱（QQ / IMAP）"
          :disabled="mailStore.syncingExternal"
          @click="handleSyncExternal"
        >
          <RefreshCw :size="13" :class="{ spinning: mailStore.syncingExternal }" />
          <span>{{ mailStore.syncingExternal ? '同步中…' : '同步外部邮箱' }}</span>
        </button>

        <div v-if="mailStore.selectedItemIds.length > 0" class="batch-bar">
          <span class="batch-count">已选 {{ mailStore.selectedItemIds.length }} 项</span>
          <button type="button" @click="runBatch(() => mailStore.batchMarkRead(true), '已标为已读')">标已读</button>
          <button type="button" @click="runBatch(() => mailStore.batchMarkRead(false), '已标为未读')">标未读</button>
          <button type="button" @click="runBatch(() => mailStore.batchStar(true), '已标星')">标星</button>
          <button type="button" @click="runBatch(() => mailStore.batchArchive(), '已归档')">归档</button>
          <button type="button" @click="runBatch(() => mailStore.batchMove('JUNK'), '已移至垃圾邮件')">移至 Junk</button>
          <button type="button" class="danger" @click="runBatch(() => mailStore.batchDelete(), '已删除')">删除</button>
        </div>

        <span v-else-if="mailStore.hasActiveFilters" class="filter-chip">
          <span>筛选结果</span>
          <button type="button" @click="mailStore.clearSearch()">
            <X :size="12" />
          </button>
        </span>
      </div>

      <div class="header-right">
        <span class="pagination">{{ rangeStart }}-{{ rangeEnd }} / {{ mailStore.total }}</span>
        <button type="button" :disabled="!hasPrevious" title="上一页" @click="changePage(mailStore.page - 1)">
          <ChevronLeft :size="14" />
        </button>
        <button type="button" :disabled="!hasNext" title="下一页" @click="changePage(mailStore.page + 1)">
          <ChevronRight :size="14" />
        </button>
      </div>
    </div>

    <div v-if="visibleAccountIssues.length > 0" class="account-warning-banner">
      <div class="warning-copy">
        <AlertTriangle :size="14" />
        <span>
          邮箱 {{ visibleAccountIssues[0].emailAddress }} 处于
          {{ visibleAccountIssues[0].status === 'AUTH_EXPIRED' ? '授权已失效' : '同步异常' }}状态
          <template v-if="visibleAccountIssues[0].lastError">（{{ visibleAccountIssues[0].lastError }}）</template>
        </span>
      </div>
      <button type="button" @click="emit('openSettings')">前往重新授权</button>
    </div>

    <div v-if="mailStore.error" class="error-state">
      <span>{{ mailStore.error }}</span>
      <button type="button" @click="mailStore.refreshCurrent()">重试</button>
    </div>

    <DailyBriefingCard v-if="showBriefing" @select-mail="emit('selectMail', $event)" />

    <div v-if="mailStore.isLoading" class="skeleton-list">
      <div v-for="idx in 6" :key="idx" class="skeleton-row">
        <div class="skeleton-avatar skeleton-shimmer" />
        <div class="skeleton-lines">
          <div class="skeleton-line short skeleton-shimmer" />
          <div class="skeleton-line long skeleton-shimmer" />
        </div>
      </div>
    </div>

    <div v-else class="list-container">
      <div
        v-for="item in items"
        :key="item.itemId"
        class="mail-row"
        :class="{
          selected: isRowSelected(item.itemId),
          unread: !item.read,
          compact: props.compact
        }"
        @click="handleSelectMail(item)"
      >
        <div class="row-leading" @click.stop>
          <span class="unread-dot" :class="{ visible: !item.read }" />
          <input
            type="checkbox"
            class="checkbox"
            :checked="isChecked(item.itemId)"
            @change="mailStore.toggleSelectItem(item.itemId)"
          />
          <button
            class="star-btn"
            :class="{ starred: item.starred }"
            title="标星"
            @click.stop="handleToggleStar(item)"
          >
            <Star :size="15" :fill="item.starred ? 'currentColor' : 'none'" />
          </button>
        </div>

        <div
          class="sender-avatar"
          :style="{ backgroundColor: senderAvatarStyle(item.senderEmail).bg, color: senderAvatarStyle(item.senderEmail).fg }"
        >
          {{ senderAvatarStyle(item.senderEmail).letter }}
        </div>

        <div class="row-content">
          <div class="top-meta">
            <div class="sender-wrap">
              <span class="sender-name">{{ item.senderEmail }}</span>
              <span v-if="item.accountEmail" class="source-account-pill" :title="`所属账户: ${item.accountEmail}`">
                [{{ providerBadgeLabel(item.providerType) }}] {{ item.accountEmail }}
              </span>
            </div>
            <div class="right-slot">
              <span class="time-text">{{ formatRelativeTimeZh(item.receivedAt) }}</span>
              <div class="row-actions" @click.stop>
                <button
                  type="button"
                  :title="item.read ? '标为未读' : '标为已读'"
                  @click="handleToggleRead(item)"
                >
                  <MailOpen v-if="item.read" :size="13" />
                  <Mail v-else :size="13" />
                </button>
                <button
                  type="button"
                  title="标星"
                  @click="handleToggleStar(item)"
                >
                  <Star :size="13" :fill="item.starred ? 'currentColor' : 'none'" />
                </button>
                <button
                  v-if="item.folder !== 'ARCHIVE' && item.folder !== 'SENT' && item.folder !== 'TRASH'"
                  type="button"
                  title="归档"
                  @click="handleQuickArchive(item)"
                >
                  <Archive :size="13" />
                </button>
                <button
                  type="button"
                  class="danger"
                  title="删除"
                  @click="handleQuickDelete(item)"
                >
                  <Trash2 :size="13" />
                </button>
              </div>
            </div>
          </div>

          <div class="subject-line">
            <span
              v-if="mailStore.aiEnabled && (item.priority === 'URGENT' || item.priority === 'HIGH')"
              class="priority-badge"
              :class="item.priority.toLowerCase()"
            >{{ priorityLabel(item.priority) }}</span>

            <span
              v-if="mailStore.aiEnabled && (item.riskLevel === 'HIGH' || item.riskLevel === 'MEDIUM')"
              class="risk-badge"
              :class="item.riskLevel?.toLowerCase()"
              title="存在安全风险提示"
            >
              <AlertTriangle :size="11" /> 风险
            </span>

            <span class="subject-text">{{ item.subject }}</span>
            <Paperclip v-if="item.hasAttachment" :size="13" class="attachment-icon" />

            <span
              v-for="cat in (item.categories || []).slice(0, 2)"
              :key="cat.id ?? cat.name"
              class="cat-pill"
              :style="{ borderColor: cat.color, color: cat.color }"
            >{{ cat.name }}</span>
          </div>

          <div class="preview-line">
            <span v-if="mailStore.aiEnabled && item.analysisStatus === 'SUCCEEDED'" class="ai-tag">AI</span>
            <span class="preview-text">{{ item.summaryPreview || item.preview }}</span>
          </div>
        </div>
      </div>

      <div v-if="items.length === 0" class="empty-state">
        <div class="empty-icon">
          <Inbox :size="36" :stroke-width="1.4" />
        </div>
        <p>当前视图暂无邮件</p>
      </div>
    </div>
  </div>
</template>

<style scoped>
.mail-list {
  display: flex;
  flex-direction: column;
  height: 100%;
  flex: 1;
  background: var(--bg-surface);
  min-width: 0;
}

.mail-list.compact {
  flex: 0 0 400px;
  width: 400px;
  border-right: 1px solid var(--border-subtle);
}

.list-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 14px;
  border-bottom: 1px solid var(--border-subtle);
  background: var(--bg-surface);
  min-height: 44px;
  gap: 8px;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--text-muted);
  flex-shrink: 0;
}

.header-right button {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border: 1px solid var(--border-default);
  border-radius: 6px;
  background: var(--bg-surface);
  color: var(--text-secondary);
  cursor: pointer;
}

.header-right button:disabled {
  opacity: 0.4;
  cursor: default;
}

.checkbox {
  width: 15px;
  height: 15px;
  cursor: pointer;
  accent-color: var(--accent);
}

.refresh-btn {
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  display: grid;
  place-items: center;
  padding: 4px;
  border-radius: 6px;
}

.refresh-btn:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.spinning {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.batch-bar {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
}

.batch-count {
  font-size: 12px;
  color: var(--accent-text);
  font-weight: 600;
}

.batch-bar button {
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 6px;
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;
}

.batch-bar button:hover {
  background: var(--bg-hover);
}

.batch-bar button.danger {
  color: var(--danger-text);
  border-color: var(--danger-border);
}

.filter-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--accent-text);
  background: var(--accent-soft);
  padding: 2px 9px;
  border-radius: 999px;
}

.filter-chip button {
  border: 0;
  background: transparent;
  color: inherit;
  cursor: pointer;
  display: grid;
  place-items: center;
}

.sync-external-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 7px;
  padding: 3px 9px;
  font-size: 12px;
  cursor: pointer;
}

.sync-external-btn:hover:not(:disabled) {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.sync-external-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.account-warning-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 14px;
  background: var(--warning-bg);
  color: var(--warning-text);
  border-bottom: 1px solid var(--warning-border);
  font-size: 12px;
}

.warning-copy {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.account-warning-banner button {
  border: 1px solid currentColor;
  background: transparent;
  color: inherit;
  border-radius: 6px;
  padding: 2px 9px;
  font-size: 11.5px;
  cursor: pointer;
  flex-shrink: 0;
}

.error-state {
  padding: 12px 16px;
  text-align: center;
  color: var(--danger-text);
  background: var(--danger-bg);
  font-size: 13px;
  display: flex;
  justify-content: center;
  gap: 10px;
}

.error-state button {
  border: 1px solid var(--danger-border);
  background: var(--bg-surface);
  color: var(--danger-text);
  padding: 2px 10px;
  border-radius: 6px;
  cursor: pointer;
}

.skeleton-list {
  padding: 8px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.skeleton-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 6px;
}

.skeleton-avatar {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  flex-shrink: 0;
}

.skeleton-lines {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.skeleton-line {
  height: 11px;
  border-radius: 6px;
}

.skeleton-line.short {
  width: 38%;
}

.skeleton-line.long {
  width: 82%;
}

.list-container {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
}

.mail-row {
  display: flex;
  align-items: flex-start;
  padding: 11px 14px;
  border-bottom: 1px solid var(--border-subtle);
  cursor: pointer;
  gap: 10px;
  transition: background-color 0.12s ease;
}

.mail-row:hover {
  background: var(--bg-hover);
}

.mail-row.unread {
  background: var(--bg-unread);
}

.mail-row.selected {
  background: var(--bg-selected);
}

.mail-row.unread .sender-name,
.mail-row.unread .subject-text {
  font-weight: 600;
  color: var(--text-primary);
}

.row-leading {
  display: flex;
  align-items: center;
  gap: 6px;
  padding-top: 8px;
  flex-shrink: 0;
}

.unread-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: transparent;
}

.unread-dot.visible {
  background: var(--accent);
}

.star-btn {
  background: none;
  border: none;
  cursor: pointer;
  color: var(--text-muted);
  display: grid;
  place-items: center;
  padding: 0;
  opacity: 0.45;
}

.star-btn:hover,
.star-btn.starred {
  opacity: 1;
  color: #f59e0b;
}

.sender-avatar {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  font-weight: 700;
  font-size: 13px;
  flex-shrink: 0;
  margin-top: 1px;
}

.row-content {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.top-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.sender-name {
  font-size: 13px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.right-slot {
  display: flex;
  align-items: center;
  flex-shrink: 0;
}

.time-text {
  font-size: 11px;
  color: var(--text-muted);
}

.row-actions {
  display: none;
  align-items: center;
  gap: 3px;
}

.mail-row:hover .time-text {
  display: none;
}

.mail-row:hover .row-actions {
  display: flex;
}

.row-actions button {
  width: 24px;
  height: 24px;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 6px;
  display: grid;
  place-items: center;
  cursor: pointer;
}

.row-actions button:hover {
  background: var(--bg-subtle);
  color: var(--text-primary);
}

.row-actions button.danger:hover {
  background: var(--danger-bg);
  color: var(--danger-text);
  border-color: var(--danger-border);
}

.subject-line {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}

.subject-text {
  font-size: 13.5px;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.attachment-icon {
  color: var(--text-muted);
  flex-shrink: 0;
}

.priority-badge {
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  flex-shrink: 0;
}

.priority-badge.urgent {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.priority-badge.high {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.risk-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--danger-bg);
  color: var(--danger-text);
  flex-shrink: 0;
}

.cat-pill {
  font-size: 10.5px;
  border: 1px solid;
  border-radius: 999px;
  padding: 0 6px;
  flex-shrink: 0;
}

.preview-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.ai-tag {
  font-size: 10px;
  font-weight: 700;
  color: var(--accent-text);
  background: var(--accent-soft);
  padding: 0 5px;
  border-radius: 4px;
  flex-shrink: 0;
}

.preview-text {
  font-size: 12px;
  color: var(--text-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  flex: 1;
  min-height: 240px;
  gap: 8px;
  color: var(--text-muted);
  font-size: 13px;
}

.empty-icon {
  color: var(--border-strong);
}

.sender-wrap {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex: 1;
}

.source-account-pill {
  font-size: 10px;
  color: var(--text-muted);
  background: var(--bg-subtle);
  border: 1px solid var(--border-subtle);
  padding: 0 5px;
  border-radius: 4px;
  max-width: 140px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  flex-shrink: 1;
}
</style>
