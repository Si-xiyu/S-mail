<script setup lang="ts">
import { ElMessage, ElNotification } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import * as apiClient from '../api/client'
import AccessControlDialog from '../components/AccessControlDialog.vue'
import AppRail from '../components/AppRail.vue'
import ComposeDialog from '../components/ComposeDialog.vue'
import HelpDialog from '../components/HelpDialog.vue'
import MailAccountsDialog from '../components/MailAccountsDialog.vue'
import MailboxTree from '../components/MailboxTree.vue'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import MailList from '../components/MailList.vue'
import NativeMailboxDialog from '../components/NativeMailboxDialog.vue'
import NotificationsDrawer from '../components/NotificationsDrawer.vue'
import SettingsDialog from '../components/SettingsDialog.vue'
import AgentMailPage from './AgentMailPage.vue'
import ApprovalsPage from './ApprovalsPage.vue'
import BotsPage from './BotsPage.vue'
import { LAST_WORKSPACE_KEY, useNotificationCenterStore } from '../stores/notificationCenter'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'

type WorkspaceSpace = 'core' | 'agent-mail' | 'bots'
type RouteSpace = WorkspaceSpace | 'notifications' | 'approvals'

const STANDARD_FOLDER_IDS = ['INBOX', 'DRAFTS', 'SENT', 'TRASH', 'JUNK', 'ARCHIVE']

const mailStore = useMailStore()
const mailboxAdminStore = useMailboxAdminStore()
const notificationsStore = useNotificationCenterStore()
const route = useRoute()
const router = useRouter()

const showCompose = ref(false)
const showSettings = ref(false)
const showMailAccounts = ref(false)
const gmailResult = ref<'connected' | 'failed' | null>(null)
const showAccessControl = ref(false)
const showNativeMailboxes = ref(false)
const accessInitialAccountId = ref<number | undefined>(undefined)
const showHelp = ref(false)
const syncing = ref(false)
const lastSyncedAt = ref<Date | null>(null)
const accountsReady = ref(false)
const savedPollInterval = Number(localStorage.getItem('smartmail_poll_interval'))
const pollInterval = ref([15, 30, 60, 120].includes(savedPollInterval) ? savedPollInterval : 30)
let pollTimer: number | undefined
let lastPollCursor = ''
let synchronizationInitialized = false
let lastLoadedScope = ''

const space = computed<RouteSpace>(() => {
  const meta = route.meta.space
  if (meta === 'agent-mail' || meta === 'bots' || meta === 'notifications' || meta === 'approvals') return meta
  return 'core'
})
// 通知与审批不是邮件空间；深链时 rail 的邮件空间退回 Core 高亮，审批按钮单独高亮。
const activeSpace = computed<WorkspaceSpace>(() =>
  (space.value === 'notifications' || space.value === 'approvals' ? 'core' : space.value))

const recallWorkspacePath = (): string => {
  try {
    const saved = sessionStorage.getItem(LAST_WORKSPACE_KEY)
    if (saved && saved.startsWith('/mail/') && !saved.startsWith('/mail/notifications') && !saved.startsWith('/mail/approvals')) return saved
  } catch {
    // sessionStorage 不可用时回落到 Core。
  }
  return '/mail/core'
}

const rememberWorkspace = (): void => {
  if (space.value === 'notifications' || space.value === 'approvals') return
  try {
    sessionStorage.setItem(LAST_WORKSPACE_KEY, route.fullPath)
  } catch {
    // 记录失败只影响深链回退，不阻断主流程。
  }
}

watch(
  () => route.fullPath,
  () => {
    if (space.value === 'notifications') {
      // 深链保留：打开抽屉但不切换空间，URL 立即落到最近的工作台。
      notificationsStore.open()
      const target = recallWorkspacePath()
      if (route.fullPath !== target) void router.replace(target)
      return
    }
    rememberWorkspace()
  },
  { immediate: true }
)
const botId = computed(() => String(route.params.botId || '') || null)
const openBotSession = (sessionId: number, selectedBotId: string, replace: boolean) => {
  const target = { name: 'mail-bots', params: { botId: selectedBotId, sessionId } }
  void (replace ? router.replace(target) : router.push(target))
}

const parseNumericParam = (value: unknown): number | null => {
  const raw = Array.isArray(value) ? value[0] : value
  if (raw === undefined || raw === null || raw === '') return null
  const parsed = Number(raw)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : null
}

const rawFolderParam = computed(() => {
  const value = route.params.folder
  return String(Array.isArray(value) ? value[0] ?? '' : value ?? '')
})

/**
 * 把 URL 中的文件夹解析为树上真实存在的 key。
 * 标准文件夹统一大写；其他文件夹保留接口给出的原始 key（区分大小写），
 * 不存在时回落到收件箱，避免刷新后停在不存在的范围。
 */
const canonicalFolder = (accountId: number | null, raw: unknown): string => {
  const text = String(Array.isArray(raw) ? raw[0] ?? '' : raw ?? '')
  if (!text.trim()) return 'INBOX'
  const upper = text.toUpperCase()
  if (STANDARD_FOLDER_IDS.includes(upper)) return upper
  if (accountId === null) return 'INBOX'
  const account = mailStore.mailboxTree.find(candidate => candidate.accountId === accountId)
  const match = account?.folders.find(folder => folder.key === text)
  return match ? match.key : 'INBOX'
}

const selectedAccountId = computed(() => parseNumericParam(route.params.accountId))
const selectedFolder = computed(() => canonicalFolder(selectedAccountId.value, route.params.folder))
const selectedItemId = computed(() => parseNumericParam(route.params.itemId))
const mailListRef = ref<InstanceType<typeof MailList> | null>(null)
const isUnresolvedFallback = computed(() => space.value === 'core' && Boolean(route.query.unresolvedItem))
const treeAccounts = computed(() => mailStore.mailboxTree)

const isKnownAccount = (accountId: number) =>
  mailStore.mailboxTree.some(account => account.accountId === accountId)
  || mailStore.mailAccounts.some(account => account.id === accountId)

const routeFolderFor = (accountId: number | null, folder: string | null | undefined): string => {
  if (!folder) return selectedFolder.value || 'INBOX'
  const upper = folder.toUpperCase()
  if (STANDARD_FOLDER_IDS.includes(upper)) return upper
  const account = accountId === null
    ? undefined
    : mailStore.mailboxTree.find(candidate => candidate.accountId === accountId)
  if (account?.folders.some(candidate => candidate.key === folder)) return folder
  return selectedFolder.value || 'INBOX'
}

const fallbackAccountId = (): number | undefined => {
  const treeFallback = mailStore.mailboxTree.find(account => account.connected) ?? mailStore.mailboxTree[0]
  if (treeFallback) return treeFallback.accountId
  const account = mailStore.mailAccounts.find(candidate => candidate.connected) ?? mailStore.mailAccounts[0]
  return account?.id
}

const coreLocation = (accountId: number, folder: string, itemId?: number | null) => ({
  name: 'mail-core' as const,
  params: {
    accountId: String(accountId),
    folder,
    ...(itemId ? { itemId: String(itemId) } : {})
  }
})

const syncCoreRoute = async () => {
  if (space.value !== 'core' || !accountsReady.value || !mailStore.mailboxTreeLoaded) return
  if (route.query.unresolvedItem) return

  if (!treeAccounts.value.length) {
    if (route.params.accountId || route.params.folder || route.params.itemId) {
      await router.replace({ name: 'mail-core' })
    }
    if (mailStore.mailboxItems.length) mailStore.clearMailboxView()
    return
  }

  const fallbackId = fallbackAccountId()
  const account = treeAccounts.value.find(candidate => candidate.accountId === selectedAccountId.value)
    ?? treeAccounts.value.find(candidate => candidate.accountId === fallbackId)
  if (!account) return
  const folder = canonicalFolder(account.accountId, route.params.folder)
  const itemId = selectedItemId.value
  const rawItemId = route.params.itemId
  const needsCanonicalRoute =
    selectedAccountId.value !== account.accountId ||
    rawFolderParam.value !== folder ||
    (rawItemId !== undefined && rawItemId !== '' && itemId === null)

  if (needsCanonicalRoute) {
    await router.replace(coreLocation(account.accountId, folder, itemId))
    return
  }

  const scopeKey = `${account.accountId}:${folder}`
  if (lastLoadedScope === scopeKey) return
  lastLoadedScope = scopeKey
  try {
    await mailStore.selectMailboxScope(account.accountId, folder)
  } catch (error) {
    lastLoadedScope = ''
    ElMessage.error(error instanceof Error ? error.message : '加载邮箱失败')
  }
}

watch(
  [
    () => route.fullPath,
    () => space.value,
    () => accountsReady.value,
    () => mailStore.mailboxTreeLoaded,
    () => mailStore.mailboxTree
  ],
  () => {
    void syncCoreRoute()
  },
  { immediate: true }
)

const selectAccount = (accountId: number) => {
  lastLoadedScope = ''
  if (selectedAccountId.value === accountId && selectedFolder.value === 'INBOX' && !route.query.unresolvedItem) {
    void syncCoreRoute()
    return
  }
  void router.push(coreLocation(accountId, 'INBOX'))
}

const selectFolder = (accountId: number, folder: string) => {
  lastLoadedScope = ''
  if (selectedAccountId.value === accountId && selectedFolder.value === folder && !route.query.unresolvedItem) {
    void syncCoreRoute()
    return
  }
  void router.push(coreLocation(accountId, folder))
}

const selectMail = async (itemId: number, accountId?: number) => {
  if (space.value !== 'core') return
  const item = mailStore.mailboxItems.find(candidate => candidate.itemId === itemId)
  let resolvedAccountId = accountId
    ?? item?.accountId
    ?? mailStore.mailDetailCache.get(itemId)?.accountId
    ?? mailStore.workspaceDetailCache.get(itemId)?.accountId
  let resolvedFolder = routeFolderFor(resolvedAccountId ?? null, item?.folder)

  if (resolvedAccountId === undefined) {
    const target = await mailStore.resolveMailAccount(itemId)
    if (target) {
      resolvedAccountId = target.accountId
      resolvedFolder = routeFolderFor(target.accountId, target.folder)
    }
  }

  if (space.value !== 'core') return
  if (resolvedAccountId != null && isKnownAccount(resolvedAccountId)) {
    if (
      resolvedAccountId !== selectedAccountId.value
      || resolvedFolder !== selectedFolder.value
      || isUnresolvedFallback.value
    ) {
      lastLoadedScope = ''
    }
    void router.push(coreLocation(resolvedAccountId, resolvedFolder, itemId))
    return
  }

  lastLoadedScope = ''
  mailStore.clearMailboxView()
  void router.push({ name: 'mail-core', query: { unresolvedItem: String(itemId) } })
  ElMessage.error('无法确认这封邮件所属的邮箱账号，请重新选择文件夹后再打开')
}

const retryList = async () => {
  if (space.value !== 'core' || isUnresolvedFallback.value) return
  const accountId = selectedAccountId.value ?? fallbackAccountId()
  if (accountId === null || accountId === undefined) return
  lastLoadedScope = ''
  try {
    await mailStore.selectMailboxScope(accountId, selectedFolder.value, 1)
  } catch (error) {
    lastLoadedScope = ''
    ElMessage.error(error instanceof Error ? error.message : '加载邮箱失败')
  }
}

const focusGlobalSearch = () => {
  if (space.value === 'core') mailListRef.value?.focusSearch()
}

const closeDetail = () => {
  const account = selectedAccountId.value ?? fallbackAccountId()
  if (account === undefined) return
  void router.replace(coreLocation(account, selectedFolder.value))
}

const schedulePolling = () => {
  window.clearInterval(pollTimer)
  pollTimer = window.setInterval(() => void pollMailbox(false), pollInterval.value * 1000)
}

const pollMailbox = async (manual: boolean) => {
  if (syncing.value || !mailStore.user) return
  if (isUnresolvedFallback.value) {
    if (manual) ElMessage.info('当前未选择邮箱范围，请先选择文件夹')
    return
  }
  syncing.value = true
  try {
    const notification = await apiClient.pollNotifications(lastPollCursor || undefined)
    mailStore.applyNotificationCounts(notification)
    lastPollCursor = notification.cursor
    lastSyncedAt.value = new Date()
    if (isUnresolvedFallback.value) return
    if (!synchronizationInitialized) {
      synchronizationInitialized = true
      await mailStore.refreshCurrent()
    } else if (notification.newMailCount > 0) {
      await mailStore.refreshCurrent()
      ElNotification({
        title: '收到新邮件',
        message: `${notification.newMailCount} 封新邮件已同步`,
        type: 'success',
        duration: 3500
      })
    } else if (manual) {
      await mailStore.refreshCurrent()
      ElMessage.success('邮箱已同步')
    }
  } catch (error) {
    if (manual) {
      ElMessage.error(error instanceof Error ? error.message : '同步邮箱失败')
    }
  } finally {
    syncing.value = false
  }
}

const handleGmailCallback = () => {
  const { gmail, ...query } = route.query
  if (gmail !== 'connected' && gmail !== 'failed') return
  gmailResult.value = gmail
  showMailAccounts.value = true
  void router.replace({ query })
}

const handleUnauthorized = () => {
  window.clearInterval(pollTimer)
  // 换会话前清掉通知缓存，避免下一个账号看到上一份数据。
  notificationsStore.reset()
  mailStore.logout(false)
  void router.replace('/auth/login')
}

const handleDraftChanged = () => mailStore.refreshDraftCount()

const openAccessControl = (accountId?: number) => {
  accessInitialAccountId.value = accountId
  showAccessControl.value = true
}

const openNativeMailboxes = () => {
  showMailAccounts.value = false
  showNativeMailboxes.value = true
}

const reloadAccountsAfterNative = async () => {
  await mailStore.reloadMailAccounts().catch(() => {
    // Key entry reloads the account list again before opening.
  })
  mailStore.clearMailCaches()
  await mailStore.loadMailboxTree().catch(() => {
    // The tree panel keeps its previous data; the native action still stands.
  })
  try {
    await mailStore.refreshCurrent()
  } catch {
    // A refresh failure must not undo a completed native mailbox action.
  }
}

const manageNativeMailboxKeys = async (accountId: number) => {
  showNativeMailboxes.value = false
  await mailStore.reloadMailAccounts().catch(() => {
    // Keep the requested account id; the dialog surfaces an empty account list.
  })
  openAccessControl(accountId)
}

const loadAccounts = async () => {
  try {
    await mailStore.reloadMailAccounts()
  } catch {
    // 左栏以邮箱树为准；账号接口失败时仍允许已在树中的账号加载列表。
  } finally {
    accountsReady.value = true
  }
}

const loadTree = async () => {
  try {
    await mailStore.loadMailboxTree()
  } catch {
    // 错误状态由 store 暴露给左栏，保留结构并允许重试。
  }
}

onMounted(async () => {
  window.addEventListener('smartmail:unauthorized', handleUnauthorized)
  window.addEventListener('smartmail:draft-changed', handleDraftChanged)
  mailStore.refreshDraftCount()
  handleGmailCallback()
  await Promise.all([loadAccounts(), loadTree()])
  void mailboxAdminStore.loadApprovals('PENDING').catch(() => {
    // Pending approval badge is optional; the dialog offers an explicit retry.
  })
  await pollMailbox(false)
  schedulePolling()
})

onBeforeUnmount(() => {
  window.removeEventListener('smartmail:unauthorized', handleUnauthorized)
  window.removeEventListener('smartmail:draft-changed', handleDraftChanged)
  window.clearInterval(pollTimer)
})

watch(pollInterval, value => {
  localStorage.setItem('smartmail_poll_interval', String(value))
  schedulePolling()
})
</script>

<template>
  <div class="workspace-shell">
    <AppRail
      :active-space="activeSpace"
      :approvals-active="space === 'approvals'"
      :pending-count="mailboxAdminStore.pendingApprovalCount"
      @settings-click="showSettings = true"
      @help-click="showHelp = true"
    />

    <main class="workspace-main">
      <template v-if="space === 'core'">
        <MailboxTree
          :tree="mailStore.mailboxTree"
          :selected-account-id="selectedAccountId"
          :selected-folder="selectedFolder"
          :loading="mailStore.mailboxTreeLoading"
          :error="mailStore.mailboxTreeError"
          @select-account="selectAccount"
          @select-folder="selectFolder"
          @compose-click="showCompose = true"
          @draft-click="showCompose = true"
          @search-click="focusGlobalSearch"
          @accounts-click="showMailAccounts = true"
          @native-click="openNativeMailboxes"
          @access-click="openAccessControl()"
          @retry-accounts-click="loadTree"
        />

        <div class="mail-center">
          <MailList
            ref="mailListRef"
            :selected-item-id="selectedItemId"
            @select-mail="selectMail"
            @retry="retryList"
          />
        </div>

        <div class="mail-detail">
          <MailDetailDrawer
            :item-id="selectedItemId"
            :account-id="selectedAccountId"
            embedded
            @close="closeDetail"
            @open-settings="showSettings = true"
          />
        </div>
      </template>

      <AgentMailPage v-else-if="space === 'agent-mail'" @open-settings="showSettings = true" />
      <ApprovalsPage v-else-if="space === 'approvals'" />
      <BotsPage
        v-else-if="space === 'bots'"
        :initial-bot-id="botId"
        :initial-session-id="parseNumericParam(route.params.sessionId)"
        @select-bot="id => router.push({ name: 'mail-bots', params: { botId: id, sessionId: '' } })"
        @select-session="openBotSession"
      />
    </main>

    <ComposeDialog v-model="showCompose" />
    <MailAccountsDialog
      v-model="showMailAccounts"
      :gmail-result="gmailResult"
      @update:model-value="gmailResult = null"
      @gmail-start="gmailResult = null"
      @native-click="openNativeMailboxes"
    />
    <AccessControlDialog
      v-model="showAccessControl"
      :initial-account-id="accessInitialAccountId"
    />
    <NativeMailboxDialog
      v-model="showNativeMailboxes"
      @manage-keys="manageNativeMailboxKeys"
      @accounts-changed="reloadAccountsAfterNative"
    />
    <SettingsDialog
      v-model="showSettings"
      v-model:poll-interval="pollInterval"
      :last-synced-at="lastSyncedAt"
      :syncing="syncing"
      @sync-now="pollMailbox(true)"
    />
    <HelpDialog v-model="showHelp" />

    <!-- 全局覆盖层：不放进任何空间的容器，避免被三栏裁剪。 -->
    <NotificationsDrawer />
  </div>
</template>

<style scoped>
.workspace-shell {
  height: 100vh;
  width: 100%;
  display: flex;
  background: var(--bg-app);
  color: var(--text-primary);
  overflow: hidden;
}

.workspace-main {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
}

.mail-center {
  flex: 1 1 320px;
  min-width: 280px;
  height: 100%;
  overflow: hidden;
}

.mail-detail {
  flex: 0 1 var(--detail-width);
  min-width: 320px;
  max-width: 100%;
  height: 100%;
  border-left: 1px solid var(--border);
  background: var(--bg-surface);
  overflow: hidden;
}

@media (max-width: 1100px) {
  .mail-detail {
    flex-basis: min(520px, 46vw);
  }
}

@media (max-width: 920px) {
  .mail-center,
  .mail-detail {
    min-width: 220px;
  }
}
</style>
