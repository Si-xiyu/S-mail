<script setup lang="ts">
import { RefreshCw, TriangleAlert } from 'lucide-vue-next'
import { computed, onMounted, ref } from 'vue'
import * as apiClient from '../api/client'
import type { MailboxItem, MailboxTreeAccount } from '../types/mail'
import AgentMailEmptyState from '../views/agent-mail/AgentMailEmptyState.vue'
import AgentMailList from '../views/agent-mail/AgentMailList.vue'
import AgentMailSidebar from '../views/agent-mail/AgentMailSidebar.vue'
import AgentMailThread from '../views/agent-mail/AgentMailThread.vue'
import { mergeInboxPages, type AgentInboxPage } from '../views/agent-mail/mergeInbox'
import {
  AGENT_FOLDER_LABELS,
  agentFolderLabel,
  type AgentFolderKey,
  type AgentMailScope
} from '../views/agent-mail/types'

const PAGE_SIZE = 20

const emit = defineEmits<{ openSettings: [] }>()

const accounts = ref<MailboxTreeAccount[]>([])
const expandedAccountIds = ref<number[]>([])
const treeLoading = ref(true)
const treeError = ref<string | null>(null)

const scope = ref<AgentMailScope>({ kind: 'all' })
const items = ref<MailboxItem[]>([])
const listLoading = ref(false)
const listError = ref<string | null>(null)
const listNotice = ref<string | null>(null)
const page = ref(1)
const pageSize = ref(PAGE_SIZE)
const total = ref(0)
const selectedItem = ref<MailboxItem | null>(null)

let listRequestSeq = 0

const showTreeLoading = computed(() => treeLoading.value && accounts.value.length === 0)
const showTreeError = computed(() => Boolean(treeError.value) && accounts.value.length === 0)

const selectedAccount = computed(() => {
  const current = scope.value
  if (current.kind !== 'folder') return null
  return accounts.value.find(account => account.accountId === current.accountId) ?? null
})

const listTitle = computed(() => {
  if (scope.value.kind === 'all') return 'All · 全部 Agent 地址'
  const account = selectedAccount.value
  const folder = account
    ? agentFolderLabel(account, scope.value.folder)
    : AGENT_FOLDER_LABELS[scope.value.folder]
  return `${account?.email ?? 'Agent 邮箱'} · ${folder}`
})

const listSubtitle = computed(() => {
  if (scope.value.kind === 'all') {
    return `合并 ${accounts.value.length} 个地址的收件箱首页，按接收时间倒序`
  }
  const account = selectedAccount.value
  return account ? `来自 ${account.email} 的 ${agentFolderLabel(account, scope.value.folder)}` : ''
})

const selectedItemId = computed(() => selectedItem.value?.itemId ?? null)
const selectedItemAccountId = computed<number | null>(() =>
  selectedItem.value?.accountId ?? (scope.value.kind === 'folder' ? scope.value.accountId : null)
)
const threadAccountEmail = computed(() => {
  if (selectedItem.value?.accountEmail) return selectedItem.value.accountEmail
  const accountId = selectedItemAccountId.value
  return accounts.value.find(account => account.accountId === accountId)?.email ?? null
})

const errorText = (error: unknown, fallback: string) =>
  error instanceof Error ? error.message : fallback

const clearSelection = () => {
  selectedItem.value = null
}

const pruneSelection = () => {
  if (selectedItem.value && !items.value.some(item => item.itemId === selectedItem.value?.itemId)) {
    clearSelection()
  }
}

const resetList = () => {
  listRequestSeq += 1
  items.value = []
  listError.value = null
  listNotice.value = null
  listLoading.value = false
  page.value = 1
  pageSize.value = PAGE_SIZE
  total.value = 0
  clearSelection()
}

const fetchTree = async (): Promise<boolean> => {
  treeLoading.value = true
  treeError.value = null
  try {
    const tree = await apiClient.getMailboxTree()
    const nativeAccounts = (tree.accounts || []).filter(
      account => String(account.provider || '').toUpperCase() === 'NATIVE'
    )
    accounts.value = nativeAccounts
    const expanded = new Set(expandedAccountIds.value)
    nativeAccounts.forEach(account => expanded.add(account.accountId))
    expandedAccountIds.value = [...expanded]
    return true
  } catch (error) {
    treeError.value = errorText(error, '无法读取 Agent 邮箱')
    return false
  } finally {
    treeLoading.value = false
  }
}

const loadAll = async () => {
  const requestId = ++listRequestSeq
  const targets = accounts.value.slice()
  listLoading.value = true
  listError.value = null
  listNotice.value = null
  items.value = []
  page.value = 1
  pageSize.value = PAGE_SIZE
  total.value = 0

  const settled = await Promise.allSettled(
    targets.map(async account => {
      const result = await apiClient.listAccountMailbox(account.accountId, 'INBOX', 1, PAGE_SIZE)
      return { account, items: result.records } satisfies AgentInboxPage
    })
  )
  if (requestId !== listRequestSeq) return

  const pages: AgentInboxPage[] = []
  const failures: string[] = []
  settled.forEach((result, index) => {
    if (result.status === 'fulfilled') {
      pages.push(result.value)
    } else {
      failures.push(targets[index].email)
    }
  })

  if (targets.length > 0 && failures.length === targets.length) {
    listError.value = '无法读取 Agent 收件箱，请稍后重试'
  } else {
    items.value = mergeInboxPages(pages)
    total.value = items.value.length
    if (failures.length) {
      listNotice.value = `以下地址加载失败：${failures.join('、')}`
    }
    pruneSelection()
  }
  listLoading.value = false
}

const loadFolder = async (accountId: number, folder: AgentFolderKey, requestedPage: number) => {
  const requestId = ++listRequestSeq
  listLoading.value = true
  listError.value = null
  listNotice.value = null
  try {
    const result = await apiClient.listAccountMailbox(accountId, folder, requestedPage, PAGE_SIZE)
    if (requestId !== listRequestSeq) return
    items.value = result.records
    total.value = result.total
    page.value = result.page
    pageSize.value = result.pageSize
    pruneSelection()
  } catch (error) {
    if (requestId !== listRequestSeq) return
    items.value = []
    total.value = 0
    page.value = requestedPage
    listError.value = errorText(error, '加载 Agent 邮件失败')
  } finally {
    if (requestId === listRequestSeq) listLoading.value = false
  }
}

const reloadScope = async () => {
  if (scope.value.kind === 'all') {
    await loadAll()
    return
  }
  const { accountId, folder } = scope.value
  if (!accounts.value.some(account => account.accountId === accountId)) {
    scope.value = { kind: 'all' }
    await loadAll()
    return
  }
  await loadFolder(accountId, folder, 1)
}

const loadInitial = async () => {
  const ok = await fetchTree()
  if (!ok) return
  if (!accounts.value.length) {
    resetList()
    return
  }
  expandedAccountIds.value = accounts.value.map(account => account.accountId)
  scope.value = { kind: 'all' }
  await loadAll()
}

const refreshAll = async () => {
  const ok = await fetchTree()
  if (!ok) return
  if (!accounts.value.length) {
    resetList()
    return
  }
  await reloadScope()
}

const selectAll = () => {
  scope.value = { kind: 'all' }
  clearSelection()
  void loadAll()
}

const selectFolder = (accountId: number, folder: AgentFolderKey) => {
  scope.value = { kind: 'folder', accountId, folder }
  if (!expandedAccountIds.value.includes(accountId)) {
    expandedAccountIds.value = [...expandedAccountIds.value, accountId]
  }
  clearSelection()
  void loadFolder(accountId, folder, 1)
}

const toggleAccount = (accountId: number) => {
  expandedAccountIds.value = expandedAccountIds.value.includes(accountId)
    ? expandedAccountIds.value.filter(candidate => candidate !== accountId)
    : [...expandedAccountIds.value, accountId]
}

const changePage = (nextPage: number) => {
  if (scope.value.kind !== 'folder' || nextPage < 1) return
  void loadFolder(scope.value.accountId, scope.value.folder, nextPage)
}

const selectItem = (item: MailboxItem) => {
  selectedItem.value = {
    ...item,
    accountId: item.accountId ?? (scope.value.kind === 'folder' ? scope.value.accountId : null),
    accountEmail: item.accountEmail
      || accounts.value.find(account => account.accountId === item.accountId)?.email
      || null
  }
}

const retryList = () => {
  void reloadScope()
}

onMounted(() => {
  void loadInitial()
})
</script>

<template>
  <div class="agent-mail-page">
    <div v-if="showTreeLoading" class="page-state" role="status">正在读取 Agent 邮箱…</div>

    <div v-else-if="showTreeError" class="page-state error" role="alert">
      <TriangleAlert :size="22" :stroke-width="1.5" aria-hidden="true" />
      <span>{{ treeError }}</span>
      <button type="button" @click="loadInitial">
        <RefreshCw :size="14" :stroke-width="1.5" aria-hidden="true" />
        重试
      </button>
    </div>

    <AgentMailEmptyState
      v-else-if="!accounts.length"
      @open-settings="emit('openSettings')"
      @refresh="refreshAll"
    />

    <template v-else>
      <AgentMailSidebar
        :accounts="accounts"
        :selected="scope"
        :expanded-account-ids="expandedAccountIds"
        @select-all="selectAll"
        @select-folder="selectFolder"
        @toggle-account="toggleAccount"
        @refresh="refreshAll"
      />

      <AgentMailList
        :items="items"
        :selected-item-id="selectedItemId"
        :loading="listLoading"
        :error="listError"
        :notice="listNotice"
        :title="listTitle"
        :subtitle="listSubtitle"
        :mode="scope.kind === 'all' ? 'all' : 'folder'"
        :page="page"
        :page-size="pageSize"
        :total="total"
        @select="selectItem"
        @retry="retryList"
        @refresh="refreshAll"
        @change-page="changePage"
      />

      <AgentMailThread
        :item-id="selectedItemId"
        :account-id="selectedItemAccountId"
        :account-email="threadAccountEmail"
        @close="clearSelection"
        @open-settings="emit('openSettings')"
      />
    </template>
  </div>
</template>

<style scoped>
.agent-mail-page {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  background: var(--bg-app);
}

.page-state {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--text-secondary);
  font-size: 12px;
}

.page-state.error {
  color: var(--danger);
}

.page-state button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.page-state button:hover {
  background: var(--bg-hover);
}
</style>
