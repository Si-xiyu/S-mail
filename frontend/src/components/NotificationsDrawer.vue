<script setup lang="ts">
import {
  AlertTriangle,
  ClipboardCheck,
  Inbox,
  KeyRound,
  Layers,
  PlugZap,
  RefreshCw,
  ShieldAlert,
  Workflow,
  X
} from 'lucide-vue-next'
import type { Component } from 'vue'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { NotificationEvent } from '../api/notifications'
import { useNotificationCenterStore } from '../stores/notificationCenter'
import type { SendApproval } from '../types/mail'
import NotificationDetail from '../views/notifications/NotificationDetail.vue'
import {
  NOTIFICATION_CATEGORIES,
  approvalStatusLabel,
  eventSummary,
  eventTitle,
  formatRelativeTime,
  type NotificationCategoryId
} from '../views/notifications/notificationMeta'

type FeedItem =
  | { kind: 'approval'; id: string; approval: SendApproval }
  | { kind: 'event'; id: string; event: NotificationEvent }

const store = useNotificationCenterStore()

const titleRef = ref<HTMLElement | null>(null)
const listRef = ref<HTMLElement | null>(null)
let highlightTimer: number | undefined

const categoryIcons: Record<NotificationCategoryId, Component> = {
  all: Layers,
  pending: ClipboardCheck,
  'keys-expiring': KeyRound,
  'connection-failure': PlugZap,
  'automation-failure': Workflow,
  'security-access': ShieldAlert
}

const items = computed<FeedItem[]>(() => [
  ...store.approvals.map(approval => ({ kind: 'approval' as const, id: approval.id, approval })),
  ...store.events.map(event => ({ kind: 'event' as const, id: event.id, event }))
])

const emptyTitle = computed(() =>
  store.activeCategoryId === 'pending' ? '没有待审批的发信请求' : '还没有通知')
const emptyHint = computed(() =>
  store.activeCategoryId === 'pending'
    ? 'Agent 通过 Key 请求发信时会出现在这里。'
    : '此分类暂无记录。')

const itemKey = (item: FeedItem): string => `${item.kind}:${item.id}`
const itemTitle = (item: FeedItem): string =>
  item.kind === 'approval'
    ? (item.approval.subject || '（无主题）')
    : eventTitle(item.event)
const itemSummary = (item: FeedItem): string =>
  item.kind === 'approval'
    ? `${approvalStatusLabel(item.approval.status)} · ${item.approval.accountEmail} · 收件人：${item.approval.to.join('、') || '—'}`
    : eventSummary(item.event)
const itemTime = (item: FeedItem): string =>
  formatRelativeTime(item.kind === 'approval' ? item.approval.requestedAt : item.event.occurredAt)
const itemIcon = (item: FeedItem): Component =>
  item.kind === 'approval' ? ClipboardCheck : categoryIcons[item.event.category]
const isUnread = (item: FeedItem): boolean =>
  item.kind === 'event' && item.event.state === 'UNREAD'
const pendingCountText = computed(() => (store.pendingCount > 99 ? '99+' : String(store.pendingCount)))

const selectCategory = (id: NotificationCategoryId): void => {
  void store.selectCategory(id)
}

const retry = (): void => {
  void store.refresh()
}

const expand = (id: string): void => {
  store.expand(id)
}

const onScroll = (): void => {
  const element = listRef.value
  if (!element || store.listLoading || store.loadingMore) return
  if (element.scrollTop + element.clientHeight < element.scrollHeight - 48) return
  void store.loadMore()
}

const focusTitle = async (): Promise<void> => {
  await nextTick()
  titleRef.value?.focus()
}

watch(() => store.isOpen, open => {
  if (open) void focusTitle()
}, { immediate: true })

watch(() => store.activeCategoryId, async () => {
  await nextTick()
  if (listRef.value) listRef.value.scrollTop = 0
})

watch(() => store.highlightId, async id => {
  if (highlightTimer) window.clearTimeout(highlightTimer)
  if (!id) return
  await nextTick()
  const nodes = listRef.value?.querySelectorAll('[data-notification-id]')
  const target = nodes
    ? Array.from(nodes).find(node => node.getAttribute('data-notification-id') === id)
    : undefined
  target?.scrollIntoView?.({ block: 'nearest' })
  highlightTimer = window.setTimeout(() => {
    if (store.highlightId === id) store.clearHighlight()
  }, 1600)
})

const onKeydown = (event: KeyboardEvent): void => {
  if (event.key !== 'Escape' || !store.isOpen) return
  event.stopPropagation()
  store.close()
}

onMounted(() => {
  document.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
  if (highlightTimer) window.clearTimeout(highlightTimer)
})
</script>

<template>
  <transition name="notif-drawer">
    <div v-if="store.isOpen" class="notifications-overlay" @click.self="store.close()">
      <aside
        id="notifications-drawer"
        class="notifications-drawer"
        role="dialog"
        aria-modal="true"
        aria-labelledby="notifications-title"
      >
        <header class="drawer-head">
          <div class="head-row">
            <h2 id="notifications-title" ref="titleRef" tabindex="-1">通知</h2>
            <div class="head-actions">
              <button
                type="button"
                class="refresh-btn"
                :disabled="store.listLoading"
                aria-label="刷新通知"
                title="刷新"
                @click="retry"
              >
                <RefreshCw :size="14" :stroke-width="1.5" aria-hidden="true" />
              </button>
              <button type="button" class="close-btn" aria-label="关闭通知" title="关闭" @click="store.close()">
                <X :size="15" :stroke-width="1.5" aria-hidden="true" />
              </button>
            </div>
          </div>

          <div class="category-chips" role="group" aria-label="通知分类">
            <button
              v-for="category in NOTIFICATION_CATEGORIES"
              :key="category.id"
              type="button"
              class="category-chip"
              :class="{
                active: category.id === store.activeCategoryId,
                muted: category.source === 'unavailable' && category.id !== store.activeCategoryId
              }"
              :aria-pressed="category.id === store.activeCategoryId"
              :title="category.description"
              @click="selectCategory(category.id)"
            >
              <component :is="categoryIcons[category.id]" :size="13" :stroke-width="1.5" aria-hidden="true" />
              <span>{{ category.label }}</span>
              <span
                v-if="category.id === 'pending' && store.pendingCount > 0"
                class="chip-count"
                :aria-label="`${store.pendingCount} 项待审批`"
              >{{ pendingCountText }}</span>
            </button>
          </div>
        </header>

        <div ref="listRef" class="drawer-body" @scroll="onScroll">
          <div v-if="store.activeCategory.source === 'unavailable'" class="drawer-empty" role="status">
            <Layers :size="26" :stroke-width="1.25" aria-hidden="true" />
            <h3>数据源尚未接入</h3>
            <p>{{ store.activeCategory.label }}暂时没有可用的数据来源，接入后会在这里列出需要处理的条目。</p>
          </div>

          <template v-else>
            <div
              v-if="store.listLoading && store.itemCount === 0"
              class="skeleton-list"
              role="status"
              aria-live="polite"
            >
              <span class="sr-only">正在读取通知…</span>
              <div v-for="index in 5" :key="index" class="skeleton-row" aria-hidden="true"></div>
            </div>

            <div
              v-else-if="store.listError && store.itemCount === 0"
              class="drawer-state error-state"
              role="alert"
            >
              <AlertTriangle :size="16" :stroke-width="1.5" aria-hidden="true" />
              <span>{{ store.listError }}</span>
              <button type="button" class="retry-btn" @click="retry">重试</button>
            </div>

            <template v-else>
              <div v-if="store.listError" class="drawer-state error-state partial-state" role="alert">
                <AlertTriangle :size="16" :stroke-width="1.5" aria-hidden="true" />
                <span>部分数据源读取失败：{{ store.listError }}</span>
                <button type="button" class="retry-btn" @click="retry">重试</button>
              </div>

              <div v-if="store.itemCount === 0" class="drawer-empty" role="status">
                <Inbox :size="26" :stroke-width="1.25" aria-hidden="true" />
                <h3>{{ emptyTitle }}</h3>
                <p>{{ emptyHint }}</p>
              </div>

              <ul v-else class="drawer-list">
                <li
                  v-for="item in items"
                  :key="itemKey(item)"
                  class="drawer-item"
                  :class="{
                    expanded: store.expandedId === item.id,
                    highlighted: store.highlightId === item.id
                  }"
                  :data-notification-id="item.id"
                >
                  <button
                    type="button"
                    class="drawer-row"
                    :aria-expanded="store.expandedId === item.id"
                    @click="expand(item.id)"
                  >
                    <span
                      v-if="isUnread(item)"
                      class="unread-dot"
                      aria-label="未读"
                    ></span>
                    <span class="row-icon" aria-hidden="true">
                      <component :is="itemIcon(item)" :size="15" :stroke-width="1.5" />
                    </span>
                    <span class="row-main">
                      <span class="row-title">{{ itemTitle(item) }}</span>
                      <span class="row-summary">{{ itemSummary(item) }}</span>
                    </span>
                    <span class="row-time">{{ itemTime(item) }}</span>
                  </button>

                  <div v-if="store.expandedId === item.id" class="row-detail">
                    <NotificationDetail
                      inline
                      :category="store.activeCategory"
                      :approval="store.selectedApproval"
                      :event="store.selectedEvent"
                      :event-busy="store.listLoading || store.updatingEventId !== null"
                      :detail-loaded="store.detailLoaded"
                      :loading="store.detailLoading"
                      :error="store.detailError"
                      :action="store.activeAction"
                      :action-error="store.actionError"
                      :action-notice="store.actionNotice"
                      :downloading-attachment-id="store.downloadingAttachmentId"
                      @approve="store.decide('approve')"
                      @reject="reason => store.decide('reject', reason)"
                      @retry="store.decide('retry')"
                      @reload="store.reloadDetail()"
                      @download="attachment => store.downloadAttachment(attachment)"
                      @mark-event="state => store.updateEvent(state)"
                    />
                  </div>
                </li>
              </ul>

              <div v-if="store.loadingMore" class="drawer-more" role="status">正在加载更多…</div>
            </template>
          </template>
        </div>
      </aside>
    </div>
  </transition>
</template>

<style scoped>
.notifications-overlay {
  position: fixed;
  inset: 0;
  z-index: 320;
  display: flex;
  justify-content: flex-end;
  background: var(--backdrop);
}

.notifications-drawer {
  width: min(400px, 100vw);
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  border-left: 1px solid var(--border);
  background: var(--bg-surface);
  box-shadow: var(--shadow-panel);
  outline: none;
}

.drawer-head {
  flex: 0 0 auto;
  padding: 14px 14px 10px;
  border-bottom: 1px solid var(--border);
}

.head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.head-row h2 {
  margin: 0;
  font-size: 15px;
  line-height: 22px;
  font-weight: 600;
  color: var(--text-primary);
  outline: none;
}

.head-row h2:focus-visible {
  box-shadow: var(--focus-ring);
  border-radius: var(--radius-xs);
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 2px;
}

.refresh-btn,
.close-btn {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
}

.refresh-btn:hover,
.close-btn:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.refresh-btn:disabled {
  opacity: 0.5;
  cursor: progress;
}

.refresh-btn:focus-visible,
.close-btn:focus-visible {
  box-shadow: var(--focus-ring);
}

.category-chips {
  display: flex;
  gap: 6px;
  margin-top: 10px;
  padding-bottom: 2px;
  overflow-x: auto;
  overscroll-behavior-x: contain;
  scrollbar-width: none;
}

.category-chips::-webkit-scrollbar {
  display: none;
}

.category-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex: 0 0 auto;
  min-height: 28px;
  padding: 0 9px;
  border: 1px solid var(--border);
  border-radius: 999px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 11px;
  white-space: nowrap;
  cursor: pointer;
}

.category-chip:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.category-chip.active {
  border-color: var(--border-strong);
  background: var(--bg-hover);
  color: var(--text-primary);
  font-weight: 600;
}

.category-chip.muted {
  color: var(--text-tertiary);
}

.category-chip:focus-visible {
  box-shadow: var(--focus-ring);
}

.chip-count {
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: var(--text-secondary);
  color: var(--bg-surface);
  font-size: 10px;
  line-height: 16px;
  font-weight: 600;
  text-align: center;
}

.drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 8px;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
}

.skeleton-row {
  height: 54px;
  margin-bottom: 6px;
  border-radius: var(--radius-md);
  background: linear-gradient(90deg, var(--bg-hover) 25%, var(--bg-subtle) 37%, var(--bg-hover) 63%);
  background-size: 400% 100%;
  animation: notif-shimmer 1.4s ease infinite;
}

@keyframes notif-shimmer {
  from { background-position: 100% 50%; }
  to { background-position: 0 50%; }
}

.drawer-state {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 8px;
  padding: 10px 11px;
  border-radius: var(--radius-md);
  font-size: 12px;
  line-height: 1.55;
}

.error-state {
  color: var(--danger);
  background: var(--danger-soft);
}

.retry-btn {
  margin-left: auto;
  flex-shrink: 0;
  min-height: 26px;
  padding: 0 8px;
  border: 1px solid currentColor;
  border-radius: var(--radius-sm);
  background: transparent;
  color: inherit;
  font-size: 11px;
  cursor: pointer;
}

.retry-btn:hover {
  background: var(--bg-surface);
}

.drawer-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 48px 24px;
  color: var(--text-tertiary);
  text-align: center;
}

.drawer-empty h3 {
  margin: 0;
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 600;
}

.drawer-empty p {
  max-width: 290px;
  font-size: 11px;
  line-height: 1.65;
}

.drawer-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.drawer-item + .drawer-item {
  margin-top: 4px;
}

.drawer-item {
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  transition: background 140ms ease-out, border-color 140ms ease-out;
}

.drawer-item.expanded {
  border-color: var(--border-strong);
  background: var(--bg-panel);
}

.drawer-item.highlighted {
  border-color: var(--accent);
  box-shadow: 0 0 0 1px var(--accent);
}

.drawer-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  padding: 9px 9px 9px 10px;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
}

.drawer-row:hover {
  background: var(--bg-hover);
}

.drawer-row:focus-visible {
  box-shadow: var(--focus-ring);
}

.drawer-item.expanded .drawer-row {
  border-bottom-left-radius: 0;
  border-bottom-right-radius: 0;
}

.unread-dot {
  flex: 0 0 auto;
  width: 6px;
  height: 6px;
  margin-top: 7px;
  border-radius: 50%;
  background: var(--accent);
}

.row-icon {
  flex: 0 0 auto;
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  margin-top: 1px;
  border-radius: var(--radius-sm);
  background: var(--bg-hover);
  color: var(--text-secondary);
}

.row-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;
}

.row-title {
  color: var(--text-primary);
  font-size: 12px;
  line-height: 1.45;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-summary {
  color: var(--text-secondary);
  font-size: 11px;
  line-height: 1.45;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-time {
  flex: 0 0 auto;
  margin-top: 1px;
  color: var(--text-tertiary);
  font-size: 10px;
  white-space: nowrap;
}

.row-detail {
  padding: 0 12px 12px;
  border-top: 1px solid var(--border);
}

.drawer-more {
  padding: 10px;
  color: var(--text-tertiary);
  font-size: 11px;
  text-align: center;
}

.notif-drawer-enter-active,
.notif-drawer-leave-active {
  transition: opacity 180ms ease;
}

.notif-drawer-enter-active .notifications-drawer {
  transition: transform 180ms ease-out;
}

.notif-drawer-leave-active .notifications-drawer {
  transition: transform 180ms ease-in;
}

.notif-drawer-enter-from,
.notif-drawer-leave-to {
  opacity: 0;
}

.notif-drawer-enter-from .notifications-drawer,
.notif-drawer-leave-to .notifications-drawer {
  transform: translateX(100%);
}

@media (max-width: 559px) {
  .notifications-drawer {
    width: 100%;
  }
}

@media (prefers-reduced-motion: reduce) {
  .skeleton-row {
    animation: none;
  }

  .notif-drawer-enter-active,
  .notif-drawer-leave-active,
  .notif-drawer-enter-active .notifications-drawer,
  .notif-drawer-leave-active .notifications-drawer {
    transition: none;
  }
}
</style>
