<script setup lang="ts">
import {
  Archive,
  Ban,
  Bot,
  ChevronRight,
  FilePenLine,
  FileText,
  Inbox,
  KeyRound,
  Plus,
  Search,
  Send,
  SquarePen,
  Trash2,
  TriangleAlert,
  UserRound
} from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount } from '../types/mail'

const props = defineProps<{
  accounts: MailAccount[]
  selectedAccountId?: number | null
  selectedFolder: string
  loading?: boolean
  error?: string | null
}>()

const emit = defineEmits<{
  selectFolder: [accountId: number, folder: string]
  composeClick: []
  draftClick: []
  searchClick: []
  accountsClick: []
  nativeClick: []
  accessClick: []
  globalAgentClick: []
  retryAccountsClick: []
}>()

const mailStore = useMailStore()

const standardFolders = [
  { id: 'INBOX', label: '收件箱', icon: Inbox },
  { id: 'DRAFTS', label: '草稿', icon: FileText },
  { id: 'SENT', label: '已发送', icon: Send },
  { id: 'TRASH', label: '已删除', icon: Trash2 },
  { id: 'JUNK', label: '垃圾邮件', icon: Ban },
  { id: 'ARCHIVE', label: '存档', icon: Archive }
]

const storageKey = computed(() => `smartmail_mailbox_tree_${mailStore.user?.id || 'anonymous'}`)

const readExpanded = (): Set<number> => {
  try {
    const raw = localStorage.getItem(storageKey.value)
    if (!raw) return new Set()
    const parsed = JSON.parse(raw)
    return new Set(Array.isArray(parsed) ? parsed.filter((id): id is number => typeof id === 'number') : [])
  } catch {
    return new Set()
  }
}

const readHasSavedState = () => {
  try {
    return localStorage.getItem(storageKey.value) !== null
  } catch {
    return false
  }
}

const expandedAccounts = ref<Set<number>>(readExpanded())
const hasSavedTreeState = ref(readHasSavedState())

const persistExpanded = () => {
  try {
    localStorage.setItem(storageKey.value, JSON.stringify([...expandedAccounts.value]))
    hasSavedTreeState.value = true
  } catch {
    // Browsing in a restricted storage context should not break the mailbox tree.
  }
}

watch(
  () => props.selectedAccountId,
  accountId => {
    if (accountId == null || expandedAccounts.value.has(accountId)) return
    expandedAccounts.value = new Set(expandedAccounts.value).add(accountId)
    persistExpanded()
  },
  { immediate: true }
)

watch(
  () => props.accounts.length,
  () => {
    if (!props.accounts.length || hasSavedTreeState.value) return
    const first = props.accounts.find(account => account.connected) ?? props.accounts[0]
    expandedAccounts.value = new Set([first.id])
    persistExpanded()
  },
  { immediate: true }
)

const toggleAccount = (accountId: number) => {
  const next = new Set(expandedAccounts.value)
  if (next.has(accountId)) next.delete(accountId)
  else next.add(accountId)
  expandedAccounts.value = next
  persistExpanded()
}

const providerMark = (provider: MailAccount['provider']) => {
  const marks: Record<string, string> = {
    GMAIL: 'G',
    QQ: 'Q',
    PROJECT: 'P',
    CUSTOM: 'I',
    NATIVE: 'N'
  }
  return marks[provider] || 'M'
}

const accountStatus = (account: MailAccount) => {
  if (account.syncError) return '同步失败'
  if (!account.connected) return '未连接'
  return '已连接'
}

const selectFolder = (accountId: number, folderId: string) => {
  emit('selectFolder', accountId, folderId)
}
</script>

<template>
  <aside class="mailbox-tree" aria-label="邮箱范围">
    <header class="tree-header">
      <h1>邮箱</h1>
      <div class="tree-actions">
        <button type="button" class="icon-button" title="搜索邮件" aria-label="搜索邮件" @click="emit('searchClick')">
          <Search :size="16" :stroke-width="1.5" />
        </button>
        <button type="button" class="compose-button" title="写邮件" aria-label="写邮件" @click="emit('composeClick')">
          <SquarePen :size="16" :stroke-width="1.5" />
        </button>
      </div>
    </header>

    <div class="tree-scroll">
      <p v-if="props.loading" class="tree-state">正在加载邮箱…</p>
      <div v-else-if="props.error" class="tree-state tree-error" role="alert">
        <TriangleAlert :size="16" :stroke-width="1.5" aria-hidden="true" />
        <p>{{ props.error }}</p>
        <button type="button" @click="emit('retryAccountsClick')">重试</button>
      </div>
      <div v-else-if="!props.accounts.length" class="tree-state tree-empty">
        <Inbox :size="20" :stroke-width="1.25" aria-hidden="true" />
        <p>还没有连接邮箱。</p>
        <button type="button" @click="emit('accountsClick')">连接邮箱</button>
      </div>

      <section v-for="account in props.accounts" v-show="!props.loading && !props.error" :key="account.id" class="account-group">
        <div class="account-row" :class="{ selected: props.selectedAccountId === account.id }">
          <button
            type="button"
            class="account-toggle"
            :aria-expanded="expandedAccounts.has(account.id)"
            :aria-label="`${expandedAccounts.has(account.id) ? '收起' : '展开'} ${account.email}`"
            @click="toggleAccount(account.id)"
          >
            <ChevronRight
              class="chevron"
              :class="{ open: expandedAccounts.has(account.id) }"
              :size="14"
              :stroke-width="1.5"
              aria-hidden="true"
            />
            <span class="provider-mark" :title="account.provider">{{ providerMark(account.provider) }}</span>
            <span class="account-address">{{ account.email }}</span>
            <span
              class="status-dot"
              :class="{ danger: Boolean(account.syncError), muted: !account.connected }"
              :title="accountStatus(account)"
              :aria-label="accountStatus(account)"
            />
          </button>
        </div>

        <div v-if="expandedAccounts.has(account.id)" class="folder-list">
          <button
            v-for="folder in standardFolders"
            :key="folder.id"
            type="button"
            class="folder-row"
            :class="{
              active: props.selectedAccountId === account.id && props.selectedFolder === folder.id
            }"
            :aria-current="props.selectedAccountId === account.id && props.selectedFolder === folder.id ? 'page' : undefined"
            @click="selectFolder(account.id, folder.id)"
          >
            <component :is="folder.icon" :size="15" :stroke-width="1.5" />
            <span>{{ folder.label }}</span>
          </button>
        </div>
      </section>
    </div>

    <footer class="tree-footer">
      <button v-if="mailStore.aiEnabled" type="button" class="footer-action" @click="emit('globalAgentClick')">
        <Bot :size="14" :stroke-width="1.5" />
        全局助手
      </button>
      <button type="button" class="footer-action" @click="emit('draftClick')">
        <FilePenLine :size="14" :stroke-width="1.5" />
        本地草稿
        <span v-if="mailStore.localDraftCount > 0" class="footer-count">{{ mailStore.localDraftCount }}</span>
      </button>
      <button type="button" class="footer-action" @click="emit('accountsClick')">
        <UserRound :size="14" :stroke-width="1.5" />
        邮箱账号
      </button>
      <button type="button" class="footer-action" @click="emit('nativeClick')">
        <Plus :size="14" :stroke-width="1.5" />
        原生邮箱
      </button>
      <button type="button" class="footer-action" @click="emit('accessClick')">
        <KeyRound :size="14" :stroke-width="1.5" />
        Key 与发信审批
      </button>
    </footer>
  </aside>
</template>

<style scoped>
.mailbox-tree {
  width: var(--range-width);
  flex: 0 0 var(--range-width);
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-panel);
  border-right: 1px solid var(--border);
  min-width: 0;
}

.tree-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 14px 12px;
}

.tree-header h1 {
  font-size: 15px;
  line-height: 22px;
  font-weight: 600;
  color: var(--text-primary);
}

.tree-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.compose-button,
.icon-button {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
}

.compose-button {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.compose-button:hover,
.icon-button:hover {
  background: var(--bg-subtle);
  color: var(--text-primary);
}

.tree-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 0 8px 12px;
}

.tree-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  padding: 12px 8px;
  color: var(--text-tertiary);
  font-size: 12px;
  line-height: 1.6;
}

.tree-state button {
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  padding: 5px 9px;
  font-size: 12px;
  cursor: pointer;
}

.tree-state button:hover {
  background: var(--bg-hover);
}

.tree-error {
  color: var(--danger);
}

.account-group + .account-group {
  margin-top: 3px;
}

.account-row {
  border-radius: var(--radius-md);
}

.account-row:hover {
  background: var(--bg-hover);
}

.account-row.selected {
  background: var(--bg-hover);
}

.account-row.selected .account-address {
  color: var(--text-primary);
  font-weight: 500;
}

.account-toggle {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  min-height: 34px;
  padding: 5px 7px;
  border: 0;
  background: transparent;
  color: var(--text-primary);
  cursor: pointer;
  text-align: left;
}

.chevron {
  color: var(--text-tertiary);
  transition: transform 160ms ease-out;
  flex-shrink: 0;
}

.chevron.open {
  transform: rotate(90deg);
}

.provider-mark {
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-xs);
  color: var(--text-secondary);
  font-family: var(--font-mono);
  font-size: 10px;
  font-weight: 600;
}

.account-address {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--text-secondary);
}

.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--success);
  flex-shrink: 0;
}

.status-dot.danger {
  background: var(--danger);
}

.status-dot.muted {
  background: var(--text-tertiary);
}

.folder-list {
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 2px 0 4px 24px;
}

.folder-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 30px;
  padding: 5px 8px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}

.folder-row:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.folder-row.active {
  background: var(--bg-hover);
  color: var(--text-primary);
  font-weight: 500;
}

.folder-row:focus-visible {
  box-shadow: inset 0 0 0 2px var(--accent);
}

.tree-footer {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px 10px 12px;
  border-top: 1px solid var(--border);
}

.footer-action {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  padding: 7px 8px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}

.footer-action:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.footer-count {
  margin-left: auto;
  min-width: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: var(--bg-hover);
  color: var(--text-secondary);
  font-size: 10px;
  line-height: 16px;
  text-align: center;
  font-variant-numeric: tabular-nums;
}
</style>
