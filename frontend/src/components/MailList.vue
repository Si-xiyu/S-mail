<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, h, ref } from 'vue'
import { SMART_VIEW_IDS, useMailStore } from '../stores/mailStore'
import type { MailboxItem } from '../types/mail'
import DailyBriefingCard from './DailyBriefingCard.vue'

const mailStore = useMailStore()
const selectedItemId = ref<number | null>(null)

const emit = defineEmits<{
  selectMail: [itemId: number]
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

const pendingRows = ref(new Set<number>())

const runRowAction = async (itemId: number, action: () => Promise<void>) => {
  if (pendingRows.value.has(itemId)) return
  pendingRows.value.add(itemId)
  try {
    await action()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '邮件操作失败')
  } finally {
    pendingRows.value.delete(itemId)
  }
}

const moveToTrash = (item: MailboxItem) => runRowAction(item.itemId, async () => {
  await mailStore.moveMail(item.itemId, 'TRASH')
  const toast = ElMessage({
    type: 'success',
    duration: 6000,
    message: h('span', [
      '已移入垃圾箱 ',
      h('button', {
        type: 'button',
        class: 'el-button is-link el-button--primary',
        onClick: () => {
          toast.close()
          void runRowAction(item.itemId, async () => {
            await mailStore.moveMail(item.itemId, 'RESTORE')
            ElMessage.success('已恢复邮件')
          })
        }
      }, '撤销')
    ])
  })
})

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

const formatTime = (iso: string) => {
  const timestamp = new Date(iso).getTime()
  const diff = Date.now() - timestamp
  const minutes = Math.max(0, Math.floor(diff / 60000))
  const hours = Math.floor(diff / 3600000)
  const days = Math.floor(diff / 86400000)
  if (minutes < 60) return `${minutes}m ago`
  if (hours < 24) return `${hours}h ago`
  if (days < 7) return `${days}d ago`
  return new Date(timestamp).toLocaleDateString()
}
</script>

<template>
  <div class="mail-list">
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
        >🔄</button>

        <div v-if="mailStore.selectedItemIds.length > 0" class="batch-bar">
          <span class="batch-count">已选 {{ mailStore.selectedItemIds.length }} 项</span>
          <button type="button" @click="runBatch(() => mailStore.batchMarkRead(true), '已标为已读')">标已读</button>
          <button type="button" @click="runBatch(() => mailStore.batchMarkRead(false), '已标为未读')">标未读</button>
          <button type="button" @click="runBatch(() => mailStore.batchStar(true), '已标星')">标星</button>
          <button type="button" @click="runBatch(() => mailStore.batchMove('JUNK'), '已移至垃圾邮件')">移至 Junk</button>
          <button type="button" class="danger" @click="runBatch(() => mailStore.batchDelete(), '已删除')">删除</button>
        </div>

        <span v-else-if="mailStore.hasActiveFilters" class="filter-chip">
          筛选结果
          <button type="button" @click="mailStore.clearSearch()">清除</button>
        </span>
      </div>

      <div class="header-right">
        <span class="pagination">{{ rangeStart }}-{{ rangeEnd }} / {{ mailStore.total }}</span>
        <button type="button" :disabled="!hasPrevious" @click="changePage(mailStore.page - 1)">‹</button>
        <button type="button" :disabled="!hasNext" @click="changePage(mailStore.page + 1)">›</button>
      </div>
    </div>

    <div v-if="mailStore.error" class="error-state">
      <span>{{ mailStore.error }}</span>
      <button type="button" @click="mailStore.refreshCurrent()">重试</button>
    </div>

    <DailyBriefingCard v-if="showBriefing" @select-mail="emit('selectMail', $event)" />

    <div v-if="mailStore.isLoading" class="loading-state">正在加载…</div>
    <div v-else class="list-container">
      <div
        v-for="item in items"
        :key="item.itemId"
        class="mail-row"
        :class="{
          selected: selectedItemId === item.itemId,
          unread: !item.read
        }"
        tabindex="0"
        @click="handleSelectMail(item)"
        @keydown.enter.self.prevent="handleSelectMail(item)"
      >
        <div class="row-checkbox" @click.stop>
          <input
            type="checkbox"
            class="checkbox"
            :checked="isChecked(item.itemId)"
            @change="mailStore.toggleSelectItem(item.itemId)"
          />
        </div>

        <div class="row-star">
          <button
            type="button"
            class="star-btn"
            :aria-label="item.starred ? '取消星标' : '标星'"
            :aria-pressed="item.starred"
            :disabled="pendingRows.has(item.itemId)"
            :class="{ starred: item.starred }"
            @click.stop="runRowAction(item.itemId, () => mailStore.starMail(item.itemId, !item.starred))"
          >⭐</button>
        </div>

        <div class="row-sender">
          <span class="sender-name">{{ item.senderEmail }}</span>
        </div>

        <div class="row-main">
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
            >⚠ 风险</span>

            <span class="subject-text">{{ item.subject }}</span>
            <span v-if="item.hasAttachment" class="attachment-icon">📎</span>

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

        <div class="row-time">
          <span class="time-text">{{ formatTime(item.receivedAt) }}</span>
          <div class="row-actions" @click.stop>
            <button
              type="button"
              :disabled="pendingRows.has(item.itemId)"
              @click="runRowAction(item.itemId, () => mailStore.markMailRead(item.itemId, !item.read))"
            >{{ item.read ? '标未读' : '标已读' }}</button>
            <button
              v-if="item.folder !== 'TRASH'"
              type="button"
              :disabled="pendingRows.has(item.itemId)"
              @click="moveToTrash(item)"
            >移入垃圾箱</button>
          </div>
        </div>
      </div>
    </div>

    <div v-if="!mailStore.isLoading && items.length === 0" class="empty-state">
      <div class="empty-icon">📭</div>
      <p>当前视图暂无邮件</p>
    </div>
  </div>
</template>

<style scoped>
.mail-list {
  display: flex;
  flex-direction: column;
  height: 100%;
  flex: 1;
  background: white;
  min-width: 0;
}

.list-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 16px;
  border-bottom: 1px solid #e5e7eb;
  background: #fafbfc;
  min-height: 46px;
  gap: 12px;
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
  gap: 6px;
  font-size: 12px;
  color: #6b7280;
}

.header-right button {
  border: 1px solid #d1d5db;
  border-radius: 6px;
  background: #fff;
  cursor: pointer;
  padding: 2px 8px;
}

.header-right button:disabled {
  opacity: 0.4;
  cursor: default;
}

.checkbox {
  width: 16px;
  height: 16px;
  cursor: pointer;
}

.refresh-btn {
  border: 0;
  background: transparent;
  font-size: 16px;
  cursor: pointer;
}

.batch-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.batch-count {
  font-size: 12px;
  color: #4f46e5;
  font-weight: 600;
}

.batch-bar button,
.filter-chip button {
  border: 1px solid #d1d5db;
  background: #fff;
  border-radius: 6px;
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;
}

.batch-bar button.danger {
  color: #dc2626;
  border-color: #fecaca;
}

.filter-chip {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #4338ca;
  background: #eef2ff;
  padding: 3px 10px;
  border-radius: 999px;
}

.loading-state,
.error-state {
  padding: 18px;
  text-align: center;
  color: #6b7280;
}

.error-state {
  color: #b91c1c;
  background: #fef2f2;
}

.list-container {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
}

.mail-row {
  display: flex;
  align-items: center;
  padding: 11px 16px;
  border-bottom: 1px solid #f3f4f6;
  cursor: pointer;
  gap: 10px;
}

.mail-row:hover {
  background: #f9fafb;
}

.mail-row.selected {
  background: #eef2ff;
}

.mail-row.unread {
  background: #f8faff;
}

.mail-row.unread .sender-name,
.mail-row.unread .subject-text {
  font-weight: 600;
  color: #111827;
}

.row-checkbox,
.row-star {
  flex: 0 0 22px;
}

.star-btn {
  background: none;
  border: none;
  cursor: pointer;
  font-size: 15px;
  opacity: 0.28;
  padding: 0;
}

.star-btn.starred {
  opacity: 1;
}

.row-sender {
  flex: 0 0 175px;
  min-width: 120px;
}

.sender-name {
  font-size: 13px;
  color: #374151;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  display: block;
}

.row-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.subject-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.subject-text {
  font-size: 14px;
  color: #1f2937;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.priority-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  flex-shrink: 0;
}

.priority-badge.urgent {
  background: #fee2e2;
  color: #b91c1c;
}

.priority-badge.high {
  background: #fef3c7;
  color: #b45309;
}

.risk-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: #fff1f2;
  color: #be123c;
  flex-shrink: 0;
}

.cat-pill {
  font-size: 11px;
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
  color: #4f46e5;
  background: #eef2ff;
  padding: 0 5px;
  border-radius: 4px;
  flex-shrink: 0;
}

.preview-text {
  font-size: 12px;
  color: #6b7280;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.row-time {
  position: relative;
  flex: 0 0 72px;
  text-align: right;
}

.row-actions {
  position: absolute;
  inset: 50% 0 auto auto;
  transform: translateY(-50%);
  display: flex;
  gap: 4px;
  white-space: nowrap;
  opacity: 0;
  pointer-events: none;
}

.mail-row:hover .row-actions,
.mail-row:focus-within .row-actions {
  opacity: 1;
  pointer-events: auto;
}

.row-actions button {
  background: #fff;
  color: #374151;
  border: 1px solid #d1d5db;
  border-radius: 5px;
  padding: 4px 7px;
  cursor: pointer;
}

@media (hover: none) {
  .row-time { flex-basis: auto; }
  .row-actions {
    position: static;
    transform: none;
    opacity: 1;
    pointer-events: auto;
  }
}

.time-text {
  font-size: 12px;
  color: #9ca3af;
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  flex: 1;
  gap: 10px;
  color: #9ca3af;
}

.empty-icon {
  font-size: 42px;
}
</style>
