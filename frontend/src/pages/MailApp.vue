<script setup lang="ts">
import { ElMessage, ElNotification } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import * as apiClient from '../api/client'
import AccessControlDialog from '../components/AccessControlDialog.vue'
import AppRail from '../components/AppRail.vue'
import ComposeDialog from '../components/ComposeDialog.vue'
import GlobalAgentDrawer from '../components/GlobalAgentDrawer.vue'
import HelpDialog from '../components/HelpDialog.vue'
import MailAccountsDialog from '../components/MailAccountsDialog.vue'
import MailboxTree from '../components/MailboxTree.vue'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import MailList from '../components/MailList.vue'
import NativeMailboxDialog from '../components/NativeMailboxDialog.vue'
import SettingsDialog from '../components/SettingsDialog.vue'
import SpacePlaceholder from '../components/SpacePlaceholder.vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'

type WorkspaceSpace = 'core' | 'agent-mail' | 'bots' | 'notifications'
type PlaceholderSpace = Exclude<WorkspaceSpace, 'core'>

const STANDARD_FOLDER_IDS = ['INBOX', 'DRAFTS', 'SENT', 'TRASH', 'JUNK', 'ARCHIVE']

const mailStore = useMailStore()
const mailboxAdminStore = useMailboxAdminStore()
const route = useRoute()
const router = useRouter()

const showCompose = ref(false)
const showSettings = ref(false)
const showMailAccounts = ref(false)
const showAccessControl = ref(false)
const showNativeMailboxes = ref(false)
const accessInitialAccountId = ref<number | undefined>(undefined)
const accessInitialTab = ref<'keys' | 'approvals'>('keys')
const showGlobalAgent = ref(false)
const showHelp = ref(false)
const syncing = ref(false)
const lastSyncedAt = ref<Date | null>(null)
const accountsReady = ref(false)
const accountsLoading = ref(true)
const accountsError = ref<string | null>(null)
const savedPollInterval = Number(localStorage.getItem('smartmail_poll_interval'))
const pollInterval = ref([15, 30, 60, 120].includes(savedPollInterval) ? savedPollInterval : 30)
let pollTimer: number | undefined
let lastPollCursor = ''
let synchronizationInitialized = false
let lastLoadedScope = ''

const space = computed<WorkspaceSpace>(() => (route.meta.space as WorkspaceSpace) || 'core')
const placeholderSpace = computed<PlaceholderSpace | null>(() => (space.value === 'core' ? null : space.value))

const parseNumericParam = (value: unknown): number | null => {
  const raw = Array.isArray(value) ? value[0] : value
  if (raw === undefined || raw === null || raw === '') return null
  const parsed = Number(raw)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : null
}

const normalizeFolder = (value: unknown): string => {
  const raw = String(Array.isArray(value) ? value[0] ?? '' : value ?? '').toUpperCase()
  return STANDARD_FOLDER_IDS.includes(raw) ? raw : 'INBOX'
}

const selectedAccountId = computed(() => parseNumericParam(route.params.accountId))
const selectedFolder = computed(() => normalizeFolder(route.params.folder))
const selectedItemId = computed(() => parseNumericParam(route.params.itemId))
const mailListRef = ref<InstanceType<typeof MailList> | null>(null)
const isUnresolvedFallback = computed(() => space.value === 'core' && Boolean(route.query.unresolvedItem))

const fallbackAccount = () =>
  mailStore.mailAccounts.find(account => account.connected) ?? mailStore.mailAccounts[0]

const coreLocation = (accountId: number, folder: string, itemId?: number | null) => ({
  name: 'mail-core' as const,
  params: {
    accountId: String(accountId),
    folder,
    ...(itemId ? { itemId: String(itemId) } : {})
  }
})

const syncCoreRoute = async () => {
  if (space.value !== 'core' || !accountsReady.value) return
  if (route.query.unresolvedItem) return

  if (!mailStore.mailAccounts.length) {
    if (route.params.accountId || route.params.folder || route.params.itemId) {
      await router.replace({ name: 'mail-core' })
    }
    return
  }

  const account = mailStore.mailAccounts.find(candidate => candidate.id === selectedAccountId.value) ?? fallbackAccount()
  if (!account) return
  const folder = selectedFolder.value
  const itemId = selectedItemId.value
  const rawItemId = route.params.itemId
  const needsCanonicalRoute =
    selectedAccountId.value !== account.id ||
    String(route.params.folder ?? '').toUpperCase() !== folder ||
    (rawItemId !== undefined && rawItemId !== '' && itemId === null)

  if (needsCanonicalRoute) {
    await router.replace(coreLocation(account.id, folder, itemId))
    return
  }

  const scopeKey = `${account.id}:${folder}`
  if (lastLoadedScope === scopeKey) return
  lastLoadedScope = scopeKey
  try {
    await mailStore.selectMailboxScope(account.id, folder)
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
    () => mailStore.mailAccounts.length
  ],
  () => {
    void syncCoreRoute()
  },
  { immediate: true }
)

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
  let resolvedFolder = item?.folder && STANDARD_FOLDER_IDS.includes(item.folder)
    ? item.folder
    : selectedFolder.value

  if (resolvedAccountId === undefined) {
    const target = await mailStore.resolveMailAccount(itemId)
    if (target) {
      resolvedAccountId = target.accountId
      resolvedFolder = STANDARD_FOLDER_IDS.includes(target.folder) ? target.folder : 'INBOX'
    }
  }

  if (space.value !== 'core') return
  const account = resolvedAccountId !== undefined
    ? mailStore.mailAccounts.find(candidate => candidate.id === resolvedAccountId)
    : undefined
  if (account) {
    lastLoadedScope = ''
    void router.push(coreLocation(account.id, resolvedFolder, itemId))
    return
  }

  lastLoadedScope = ''
  mailStore.clearMailboxView()
  void router.push({ name: 'mail-core', query: { unresolvedItem: String(itemId) } })
  ElMessage.error('无法确认这封邮件所属的邮箱账号，请重新选择文件夹后再打开')
}

const retryList = async () => {
  if (space.value !== 'core' || isUnresolvedFallback.value) return
  const account = selectedAccountId.value !== null
    ? mailStore.mailAccounts.find(candidate => candidate.id === selectedAccountId.value)
    : fallbackAccount()
  if (!account) return
  lastLoadedScope = ''
  try {
    await mailStore.selectMailboxScope(account.id, selectedFolder.value, 1)
  } catch (error) {
    lastLoadedScope = ''
    ElMessage.error(error instanceof Error ? error.message : '加载邮箱失败')
  }
}

const focusGlobalSearch = () => {
  if (space.value === 'core') mailListRef.value?.focusSearch()
}

const closeDetail = () => {
  const account = selectedAccountId.value ?? fallbackAccount()?.id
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
  showMailAccounts.value = true
  if (gmail === 'connected') ElMessage.success('Gmail 已连接')
  else ElMessage.error('Gmail 授权未完成，请重新连接')
  void router.replace({ query })
}

const handleUnauthorized = () => {
  window.clearInterval(pollTimer)
  mailStore.logout(false)
  void router.replace('/auth/login')
}

const handleDraftChanged = () => mailStore.refreshDraftCount()

const openAccessControl = (accountId?: number, tab: 'keys' | 'approvals' = 'keys') => {
  accessInitialAccountId.value = accountId
  accessInitialTab.value = tab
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
  openAccessControl(accountId, 'keys')
}

const loadAccounts = async () => {
  accountsLoading.value = true
  accountsError.value = null
  try {
    await mailStore.reloadMailAccounts()
  } catch (error) {
    if (!mailStore.mailAccounts.length) {
      accountsError.value = error instanceof Error ? error.message : '加载邮箱账号失败'
    }
  } finally {
    accountsLoading.value = false
    accountsReady.value = true
  }
}

onMounted(async () => {
  window.addEventListener('smartmail:unauthorized', handleUnauthorized)
  window.addEventListener('smartmail:draft-changed', handleDraftChanged)
  mailStore.refreshDraftCount()
  handleGmailCallback()
  await loadAccounts()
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
      :active-space="space"
      :pending-count="mailboxAdminStore.pendingApprovalCount"
      @settings-click="showSettings = true"
      @help-click="showHelp = true"
    />

    <main class="workspace-main">
      <template v-if="space === 'core'">
        <MailboxTree
          :accounts="mailStore.mailAccounts"
          :selected-account-id="selectedAccountId"
          :selected-folder="selectedFolder"
          :loading="accountsLoading"
          :error="accountsError"
          @select-folder="selectFolder"
          @compose-click="showCompose = true"
          @draft-click="showCompose = true"
          @search-click="focusGlobalSearch"
          @accounts-click="showMailAccounts = true"
          @native-click="openNativeMailboxes"
          @access-click="openAccessControl()"
          @global-agent-click="showGlobalAgent = true"
          @retry-accounts-click="loadAccounts"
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

      <SpacePlaceholder v-else-if="placeholderSpace" :space="placeholderSpace" />
    </main>

    <ComposeDialog v-model="showCompose" />
    <MailAccountsDialog v-model="showMailAccounts" @native-click="openNativeMailboxes" />
    <AccessControlDialog
      v-model="showAccessControl"
      :initial-account-id="accessInitialAccountId"
      :initial-tab="accessInitialTab"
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
    <GlobalAgentDrawer v-model="showGlobalAgent" @open-item="selectMail" @open-settings="showSettings = true" />
    <HelpDialog v-model="showHelp" />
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
  flex: 1;
  min-width: 340px;
  height: 100%;
}

.mail-detail {
  flex: 0 0 var(--detail-width);
  min-width: 360px;
  height: 100%;
  border-left: 1px solid var(--border);
  background: var(--bg-surface);
}

@media (max-width: 1100px) {
  .mail-detail {
    flex-basis: min(520px, 46vw);
  }
}
</style>
