<script setup lang="ts">
import {
  AtSign,
  ChevronDown,
  ChevronRight,
  FileText,
  Inbox,
  RefreshCw,
  Send
} from 'lucide-vue-next'
import { computed, type Component } from 'vue'
import type { MailboxTreeAccount } from '../../types/mail'
import {
  AGENT_FOLDER_KEYS,
  AGENT_FOLDER_LABELS,
  sameScope,
  type AgentFolderKey,
  type AgentMailScope
} from './types'

const props = defineProps<{
  accounts: MailboxTreeAccount[]
  selected: AgentMailScope
  expandedAccountIds: number[]
}>()

const emit = defineEmits<{
  selectAll: []
  selectFolder: [accountId: number, folder: AgentFolderKey]
  toggleAccount: [accountId: number]
  refresh: []
}>()

const folderIcons: Record<AgentFolderKey, Component> = {
  INBOX: Inbox,
  SENT: Send,
  DRAFTS: FileText
}

const inboxUnread = (account: MailboxTreeAccount): number =>
  account.folders.find(folder => folder.key === 'INBOX')?.unreadCount ?? 0

const allUnread = computed(() =>
  props.accounts.reduce((sum, account) => sum + inboxUnread(account), 0)
)

const foldersFor = (account: MailboxTreeAccount) =>
  AGENT_FOLDER_KEYS.map(key => {
    const folder = account.folders.find(candidate => candidate.key === key)
    return {
      key,
      label: folder?.label || AGENT_FOLDER_LABELS[key],
      count: folder?.count ?? 0,
      unreadCount: folder?.unreadCount ?? 0
    }
  })

const isExpanded = (accountId: number) => props.expandedAccountIds.includes(accountId)

const isFolderActive = (accountId: number, folder: AgentFolderKey) =>
  sameScope(props.selected, { kind: 'folder', accountId, folder })

const isAccountActive = (accountId: number) =>
  props.selected.kind === 'folder' && props.selected.accountId === accountId

const countText = (count: number) => (count > 99 ? '99+' : String(count))
</script>

<template>
  <aside class="agent-sidebar" aria-label="Agent 邮箱范围">
    <header class="sidebar-header">
      <div class="sidebar-heading">
        <strong>Agent Mail</strong>
        <small>审阅 Agent 收发内容</small>
      </div>
      <button
        type="button"
        class="refresh-button"
        title="刷新 Agent 地址"
        aria-label="刷新 Agent 地址"
        @click="emit('refresh')"
      >
        <RefreshCw :size="15" :stroke-width="1.5" />
      </button>
    </header>

    <nav class="sidebar-tree" aria-label="Agent 邮箱">
      <button
        type="button"
        class="all-row"
        :class="{ active: props.selected.kind === 'all' }"
        :aria-current="props.selected.kind === 'all' ? 'true' : undefined"
        @click="emit('selectAll')"
      >
        <span class="all-mark" aria-hidden="true">
          <AtSign :size="15" :stroke-width="1.5" />
        </span>
        <span class="row-copy">
          <strong>All</strong>
          <small>全部 Agent 地址 · 收件箱首页合并</small>
        </span>
        <span v-if="allUnread" class="count-badge" :aria-label="`${allUnread} 封未读`">
          {{ countText(allUnread) }}
        </span>
      </button>

      <div class="account-list">
        <div v-for="account in props.accounts" :key="account.accountId" class="account-group">
          <button
            type="button"
            class="account-row"
            :class="{ active: isAccountActive(account.accountId) }"
            :aria-expanded="isExpanded(account.accountId)"
            :aria-label="`${account.email}：${isExpanded(account.accountId) ? '收起' : '展开'}文件夹`"
            :title="account.displayName || account.email"
            @click="emit('toggleAccount', account.accountId)"
          >
            <ChevronDown v-if="isExpanded(account.accountId)" :size="14" :stroke-width="1.5" aria-hidden="true" />
            <ChevronRight v-else :size="14" :stroke-width="1.5" aria-hidden="true" />
            <span class="account-address">{{ account.email }}</span>
            <span
              v-if="inboxUnread(account)"
              class="count-badge"
              :aria-label="`${inboxUnread(account)} 封未读`"
            >{{ countText(inboxUnread(account)) }}</span>
          </button>

          <div v-if="isExpanded(account.accountId)" class="folder-list">
            <button
              v-for="folder in foldersFor(account)"
              :key="folder.key"
              type="button"
              class="folder-row"
              :class="{ active: isFolderActive(account.accountId, folder.key) }"
              :data-account-id="account.accountId"
              :data-folder="folder.key"
              :aria-current="isFolderActive(account.accountId, folder.key) ? 'true' : undefined"
              @click="emit('selectFolder', account.accountId, folder.key)"
            >
              <component :is="folderIcons[folder.key]" :size="14" :stroke-width="1.5" aria-hidden="true" />
              <span class="folder-label">{{ folder.label }}</span>
              <span
                v-if="folder.unreadCount"
                class="count-badge unread"
                :aria-label="`${folder.unreadCount} 封未读`"
              >{{ countText(folder.unreadCount) }}</span>
              <span v-else-if="folder.count" class="folder-count">{{ countText(folder.count) }}</span>
            </button>
          </div>
        </div>
      </div>
    </nav>

    <footer class="sidebar-footer">
      {{ props.accounts.length }} 个 Agent 地址
    </footer>
  </aside>
</template>

<style scoped>
.agent-sidebar {
  width: var(--range-width);
  flex: 0 0 var(--range-width);
  height: 100%;
  display: flex;
  flex-direction: column;
  min-width: 0;
  border-right: 1px solid var(--border);
  background: var(--bg-panel);
}

.sidebar-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 14px 12px 10px;
  border-bottom: 1px solid var(--border);
}

.sidebar-heading {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.sidebar-heading strong {
  font-size: 14px;
  color: var(--text-primary);
}

.sidebar-heading small {
  margin-top: 1px;
  font-size: 11px;
  color: var(--text-tertiary);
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

.refresh-button:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.sidebar-tree {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
}

.all-row,
.account-row,
.folder-row {
  width: 100%;
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  text-align: left;
}

.all-row {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 9px 8px;
  border-radius: var(--radius-md);
}

.all-row:hover,
.account-row:hover,
.folder-row:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.all-row.active {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.all-mark {
  width: 26px;
  height: 26px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  background: var(--accent-soft);
  color: var(--text-primary);
}

.row-copy {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.row-copy strong {
  font-size: 13px;
  color: var(--text-primary);
}

.row-copy small {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: 10px;
  color: var(--text-tertiary);
}

.account-list {
  margin-top: 4px;
}

.account-group + .account-group {
  margin-top: 2px;
}

.account-row {
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 7px 8px;
  border-radius: var(--radius-sm);
  color: var(--text-primary);
}

.account-row.active {
  background: var(--bg-hover);
}

.account-address {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-family: var(--font-mono);
  font-size: 11px;
}

.folder-list {
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 1px 0 4px 22px;
}

.folder-row {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 6px 8px;
  border-radius: var(--radius-sm);
  font-size: 12px;
}

.folder-row.active {
  background: var(--bg-hover);
  color: var(--text-primary);
  font-weight: 600;
}

.folder-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.count-badge {
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  flex-shrink: 0;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent-strong);
  font-size: 10px;
  line-height: 16px;
  font-variant-numeric: tabular-nums;
  text-align: center;
}

.count-badge.unread {
  background: var(--accent);
  color: var(--accent-contrast);
}

.folder-count {
  flex-shrink: 0;
  color: var(--text-tertiary);
  font-size: 10px;
  font-variant-numeric: tabular-nums;
}

.sidebar-footer {
  padding: 8px 12px;
  border-top: 1px solid var(--border);
  color: var(--text-tertiary);
  font-size: 10px;
}
</style>
