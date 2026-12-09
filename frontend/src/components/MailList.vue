<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {
  ChevronLeft,
  ChevronRight,
  Inbox,
  Mail,
  Paperclip,
  RefreshCw,
  Search,
  Star,
  TriangleAlert,
  X
} from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import { SMART_VIEW_IDS, useMailStore } from '../stores/mailStore'
import type { MailboxItem } from '../types/mail'
import DailyBriefingCard from './DailyBriefingCard.vue'

const props = defineProps<{
  selectedItemId?: number | null
}>()

const mailStore = useMailStore()
const searchText = ref(mailStore.searchQuery)
const searchInput = ref<HTMLInputElement | null>(null)

const emit = defineEmits<{
  selectMail: [itemId: number, accountId?: number]
  retry: []
}>()

defineExpose({
  focusSearch: () => searchInput.value?.focus()
})

const showBriefing = computed(() =>
  mailStore.aiEnabled &&
  (mailStore.currentLabel === 'INBOX' || SMART_VIEW_IDS.includes(mailStore.currentLabel))
)

const items = computed(() => mailStore.currentMailItems)

const allSelected = computed(() =>
  items.value.length > 0 && items.value.every(item => mailStore.selectedItemIds.includes(item.itemId))
)

const isChecked = (itemId: number) => mailStore.selectedItemIds.includes(itemId)

watch(() => mailStore.searchQuery, value => {
  searchText.value = value
})

const runSearch = async () => {
  const keyword = searchText.value.trim()
  try {
    if (!keyword) {
      await mailStore.clearSearch()
      return
    }
    await mailStore.searchMailbox(keyword, 1)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '搜索失败')
  }
}

const clearSearch = async () => {
  searchText.value = ''
  try {
    await mailStore.clearSearch()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '清除搜索失败')
  }
}

const handleSelectMail = async (item: MailboxItem) => {
  if (!item.read && item.folder !== 'DRAFTS') {
    try {
      await mailStore.markMailRead(item.itemId, true)
    } catch (error) {
      ElMessage.error(error instanceof Error ? error.message : '更新已读状态失败')
    }
  }
  emit('selectMail', item.itemId, item.accountId ?? undefined)
}

const handleToggleStar = async (item: MailboxItem) => {
  try {
    await mailStore.starMail(item.itemId, !item.starred)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新星标失败')
  }
}

const runBatch = async (fn: () => Promise<void>, okText: string) => {
  try {
    await fn()
    ElMessage.success(okText)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '批量操作失败')
  }
}

const refresh = async () => {
  try {
    await mailStore.refreshCurrent()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '刷新失败')
  }
}

const rangeStart = computed(() => mailStore.total ? (mailStore.page - 1) * mailStore.pageSize + 1 : 0)
const rangeEnd = computed(() => Math.min(mailStore.page * mailStore.pageSize, mailStore.total))
const hasPrevious = computed(() => mailStore.page > 1)
const hasNext = computed(() => mailStore.page * mailStore.pageSize < mailStore.total)

const changePage = async (nextPage: number) => {
  if (nextPage < 1) return
  try {
    if (mailStore.searchQuery) {
      await mailStore.searchMailbox(mailStore.searchQuery, nextPage)
    } else {
      await mailStore.refreshToPage(nextPage)
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '翻页失败')
  }
}

const priorityLabel = (priority: string) => {
  const map: Record<string, string> = { URGENT: '紧急', HIGH: '高', NORMAL: '普通', LOW: '低' }
  return map[priority] || priority
}

const formatTime = (iso: string) => {
  const timestamp = new Date(iso).getTime()
  const diff = Date.now() - timestamp
  const minutes = Math.max(0, Math.floor(diff / 60000))
  const hours = Math.floor(diff / 3600000)
  const days = Math.floor(diff / 86400000)
  if (minutes < 60) return `${minutes}m`
  if (hours < 24) return `${hours}h`
  if (days < 7) return `${days}d`
  return new Date(timestamp).toLocaleDateString()
}
</script>

<template>
  <section class="mail-list" aria-label="邮件列表">
    <header class="list-header">
      <div class="header-row">
        <input
          type="checkbox"
          class="checkbox"
          aria-label="全选当前页邮件"
          :checked="allSelected"
          @change="mailStore.toggleSelectAll(($event.target as HTMLInputElement).checked)"
        />
        <button type="button" class="icon-button" title="刷新" aria-label="刷新" :disabled="mailStore.isLoading" @click="refresh">
          <RefreshCw :size="16" :stroke-width="1.5" />
        </button>

        <label class="search-box">
          <Search :size="15" :stroke-width="1.5" aria-hidden="true" />
          <input
            ref="searchInput"
            v-model="searchText"
            type="search"
            placeholder="搜索主题、发件人或正文"
            aria-label="搜索邮件"
            @keyup.enter="runSearch"
            @keyup.esc="clearSearch"
          />
          <button
            v-if="searchText || mailStore.searchQuery"
            type="button"
            class="clear-search"
            title="清除搜索"
            aria-label="清除搜索"
            @click="clearSearch"
          >
            <X :size="14" :stroke-width="1.5" />
          </button>
        </label>
      </div>

      <div v-if="mailStore.selectedItemIds.length > 0" class="batch-bar">
        <span class="batch-count">已选 {{ mailStore.selectedItemIds.length }} 项</span>
        <button type="button" @click="runBatch(() => mailStore.batchMarkRead(true), '已标为已读')">标已读</button>
        <button type="button" @click="runBatch(() => mailStore.batchMarkRead(false), '已标为未读')">标未读</button>
        <button type="button" @click="runBatch(() => mailStore.batchStar(true), '已标星')">标星</button>
        <button type="button" @click="runBatch(() => mailStore.batchMove('JUNK'), '已移至垃圾邮件')">移至垃圾邮件</button>
        <button type="button" class="danger" @click="runBatch(() => mailStore.batchDelete(), '已删除')">删除</button>
      </div>
      <div v-else-if="mailStore.searchQuery" class="filter-chip">
        <span>筛选结果</span>
        <button type="button" @click="clearSearch">清除</button>
      </div>
    </header>

    <DailyBriefingCard v-if="showBriefing && !mailStore.error" @select-mail="emit('selectMail', $event)" />

    <div v-if="mailStore.isLoading" class="loading-state">正在加载…</div>
    <div v-else-if="mailStore.error" class="error-state" role="alert">
      <TriangleAlert :size="18" :stroke-width="1.5" aria-hidden="true" />
      <span>{{ mailStore.error }}</span>
      <button type="button" @click="emit('retry')">重试</button>
    </div>
    <div v-else class="list-container" role="list">
      <article
        v-for="item in items"
        :key="item.itemId"
        class="mail-row"
        :class="{
          selected: props.selectedItemId === item.itemId,
          unread: !item.read
        }"
        role="listitem"
        tabindex="0"
        @click="handleSelectMail(item)"
        @keydown.enter.prevent="handleSelectMail(item)"
        @keydown.space.prevent="handleSelectMail(item)"
      >
        <div class="row-checkbox" @click.stop>
          <input
            type="checkbox"
            class="checkbox"
            :aria-label="`选择邮件 ${item.subject}`"
            :checked="isChecked(item.itemId)"
            @change="mailStore.toggleSelectItem(item.itemId)"
          />
        </div>

        <button
          type="button"
          class="star-btn"
          :class="{ starred: item.starred }"
          :aria-label="item.starred ? '取消星标' : '标星'"
          @click.stop="handleToggleStar(item)"
        >
          <Star :size="15" :stroke-width="1.5" :fill="item.starred ? 'currentColor' : 'none'" />
        </button>

        <div class="row-body">
          <div class="row-top">
            <span class="sender-name">
              <span v-if="!item.read" class="unread-dot" aria-label="未读" />
              {{ item.senderEmail }}
            </span>
            <span class="row-time">{{ formatTime(item.receivedAt) }}</span>
          </div>

          <div class="row-subject">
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
              <TriangleAlert :size="12" :stroke-width="1.5" />
              风险
            </span>
            <span class="subject-text">{{ item.subject || '（无主题）' }}</span>
            <Paperclip v-if="item.hasAttachment" :size="13" :stroke-width="1.5" class="attachment-icon" aria-label="有附件" />
            <span
              v-for="cat in (item.categories || []).slice(0, 2)"
              :key="cat.id ?? cat.name"
              class="cat-pill"
            >{{ cat.name }}</span>
          </div>

          <div class="row-bottom">
            <span v-if="mailStore.aiEnabled && item.analysisStatus === 'SUCCEEDED'" class="ai-tag">AI</span>
            <span class="preview-text">{{ item.summaryPreview || item.preview }}</span>
            <span v-if="item.accountEmail" class="account-source" :title="item.accountEmail">
              {{ item.accountEmail }}
            </span>
          </div>
        </div>
      </article>
    </div>

    <div v-if="!mailStore.isLoading && !mailStore.error && items.length === 0" class="empty-state">
      <Inbox :size="28" :stroke-width="1.25" aria-hidden="true" />
      <p>{{ mailStore.searchQuery ? '没有找到匹配的邮件' : '当前文件夹暂无邮件' }}</p>
      <button type="button" @click="refresh">刷新</button>
    </div>

    <footer class="list-footer">
      <span class="pagination">{{ rangeStart }}–{{ rangeEnd }} / {{ mailStore.total }}</span>
      <div class="pagination-actions">
        <button
          type="button"
          class="icon-button"
          title="上一页"
          aria-label="上一页"
          :disabled="!hasPrevious"
          @click="changePage(mailStore.page - 1)"
        >
          <ChevronLeft :size="16" :stroke-width="1.5" />
        </button>
        <button
          type="button"
          class="icon-button"
          title="下一页"
          aria-label="下一页"
          :disabled="!hasNext"
          @click="changePage(mailStore.page + 1)"
        >
          <ChevronRight :size="16" :stroke-width="1.5" />
        </button>
      </div>
    </footer>
  </section>
</template>

<style scoped>
.mail-list {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-width: 0;
  background: var(--bg-panel);
}

.list-header {
  padding: 10px 12px 8px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-panel);
}

.header-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.checkbox {
  width: 15px;
  height: 15px;
  accent-color: var(--accent);
  cursor: pointer;
  flex-shrink: 0;
}

.icon-button {
  width: 30px;
  height: 30px;
  display: inline-grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  flex-shrink: 0;
}

.icon-button:hover:not(:disabled) {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.icon-button:disabled {
  opacity: 0.4;
  cursor: default;
}

.search-box {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 1;
  min-width: 0;
  padding: 5px 8px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-tertiary);
}

.search-box:focus-within {
  border-color: var(--accent);
}

.search-box input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text-primary);
  font-size: 12px;
}

.clear-search {
  border: 0;
  background: transparent;
  color: var(--text-tertiary);
  display: inline-grid;
  place-items: center;
  cursor: pointer;
  padding: 0;
}

.batch-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  padding-top: 8px;
}

.batch-count {
  font-size: 12px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}

.batch-bar button,
.filter-chip button,
.error-state button,
.empty-state button {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
  border-radius: var(--radius-sm);
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;
}

.batch-bar button:hover,
.filter-chip button:hover,
.error-state button:hover,
.empty-state button:hover {
  background: var(--bg-hover);
}

.batch-bar button.danger {
  color: var(--danger);
  border-color: var(--danger);
}

.filter-chip {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--text-secondary);
  background: var(--bg-hover);
  padding: 3px 8px;
  border-radius: var(--radius-sm);
}

.loading-state,
.error-state {
  padding: 18px;
  text-align: center;
  color: var(--text-secondary);
  font-size: 12px;
}

.loading-state {
  flex: 1;
  display: grid;
  place-items: center;
}

.error-state {
  flex: 1;
  color: var(--danger);
  background: var(--danger-soft);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
}

.list-container {
  flex: 1;
  overflow-y: auto;
}

.mail-row {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  padding: 9px 12px;
  border-bottom: 1px solid var(--border);
  cursor: pointer;
  outline: none;
}

:global([data-list-density='compact']) .mail-row {
  padding-block: 5px;
}

.mail-row:hover {
  background: var(--bg-hover);
}

.mail-row.selected {
  background: var(--bg-hover);
}

.mail-row.unread .sender-name,
.mail-row.unread .subject-text {
  font-weight: 600;
  color: var(--text-primary);
}

.mail-row:focus-visible {
  box-shadow: inset 0 0 0 2px var(--accent);
}

.row-checkbox {
  padding-top: 2px;
  flex-shrink: 0;
}

.star-btn {
  flex-shrink: 0;
  border: 0;
  background: transparent;
  color: var(--text-tertiary);
  cursor: pointer;
  padding: 1px 0 0;
  display: inline-grid;
  place-items: center;
}

.star-btn:hover {
  color: var(--text-secondary);
}

.star-btn.starred {
  color: var(--warning);
}

.row-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.row-top,
.row-subject,
.row-bottom {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.sender-name {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 5px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-primary);
  font-size: 13px;
  line-height: 18px;
}

.unread-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--accent);
  flex-shrink: 0;
}

.row-time {
  flex-shrink: 0;
  color: var(--text-tertiary);
  font-size: 12px;
  line-height: 16px;
  font-variant-numeric: tabular-nums;
}

.subject-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 18px;
}

.attachment-icon {
  color: var(--text-tertiary);
  flex-shrink: 0;
}

.account-source {
  max-width: 45%;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-tertiary);
  font-family: var(--font-mono);
  font-size: 10px;
  flex-shrink: 0;
}

.row-bottom {
  padding-left: 0;
}

.preview-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-tertiary);
  font-size: 12px;
  line-height: 16px;
}

.priority-badge,
.risk-badge,
.cat-pill,
.ai-tag {
  flex-shrink: 0;
  font-size: 10px;
  line-height: 16px;
  padding: 0 5px;
  border-radius: var(--radius-xs);
  white-space: nowrap;
}

.priority-badge {
  font-weight: 600;
}

.priority-badge.urgent,
.risk-badge {
  color: var(--danger);
  background: var(--danger-soft);
}

.priority-badge.high {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.risk-badge {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}

.cat-pill {
  border: 1px solid;
}

.ai-tag {
  color: var(--text-secondary);
  background: var(--bg-hover);
  font-weight: 600;
  letter-spacing: 0.03em;
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  flex: 1;
  gap: 8px;
  color: var(--text-tertiary);
  padding: 24px;
  text-align: center;
}

.empty-state p {
  font-size: 12px;
}

.list-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 12px;
  border-top: 1px solid var(--border);
  background: var(--bg-panel);
}

.pagination {
  color: var(--text-tertiary);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}

.pagination-actions {
  display: flex;
  gap: 2px;
}
</style>
