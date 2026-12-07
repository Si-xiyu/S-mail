<script setup lang="ts">
import { ElMessage, ElNotification } from 'element-plus'
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import * as apiClient from '../api/client'
import AccessControlDialog from '../components/AccessControlDialog.vue'
import ComposeDialog from '../components/ComposeDialog.vue'
import GlobalAgentDrawer from '../components/GlobalAgentDrawer.vue'
import HelpDialog from '../components/HelpDialog.vue'
import MailAccountsDialog from '../components/MailAccountsDialog.vue'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import MailList from '../components/MailList.vue'
import NativeMailboxDialog from '../components/NativeMailboxDialog.vue'
import SettingsDialog from '../components/SettingsDialog.vue'
import Sidebar from '../components/Sidebar.vue'
import TopBar from '../components/TopBar.vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'

const mailStore = useMailStore()
const mailboxAdminStore = useMailboxAdminStore()
const router = useRouter()
const route = useRoute()
const selectedItemId = ref<number | null>(null)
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
const savedPollInterval = Number(localStorage.getItem('smartmail_poll_interval'))
const pollInterval = ref([15, 30, 60, 120].includes(savedPollInterval) ? savedPollInterval : 30)
let pollTimer: number | undefined
let lastPollCursor = ''
let synchronizationInitialized = false

const schedulePolling = () => {
  window.clearInterval(pollTimer)
  pollTimer = window.setInterval(() => void pollMailbox(false), pollInterval.value * 1000)
}

const pollMailbox = async (manual: boolean) => {
  if (syncing.value || !mailStore.user) return
  syncing.value = true
  try {
    const notification = await apiClient.pollNotifications(lastPollCursor || undefined)
    mailStore.applyNotificationCounts(notification)
    lastPollCursor = notification.cursor
    lastSyncedAt.value = new Date()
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

onMounted(() => {
  window.addEventListener('smartmail:unauthorized', handleUnauthorized)
  window.addEventListener('smartmail:draft-changed', handleDraftChanged)
  mailStore.refreshDraftCount()
  void mailStore.reloadMailAccounts().catch(() => {
    // The account dialog offers explicit retry without blocking inbox loading.
  })
  void mailboxAdminStore.loadApprovals('PENDING').catch(() => {
    // Pending approval badge is optional; the dialog offers an explicit retry.
  })
  const { gmail, ...query } = route.query
  if (gmail === 'connected' || gmail === 'failed') {
    showMailAccounts.value = true
    if (gmail === 'connected') ElMessage.success('Gmail 已连接')
    else ElMessage.error('Gmail 授权未完成，请重新连接')
    void router.replace({ query })
  }
  void pollMailbox(false)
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

const handleUnauthorized = () => {
  window.clearInterval(pollTimer)
  mailStore.logout(false)
  router.replace('/auth/login')
}

const handleDraftChanged = () => mailStore.refreshDraftCount()

const handleSelectMail = (itemId: number) => {
  selectedItemId.value = itemId
}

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
</script>

<template>
  <div class="mail-app">
    <TopBar
      @global-agent-click="showGlobalAgent = true"
      @access-click="openAccessControl()"
      @settings-click="showSettings = true"
      @help-click="showHelp = true"
    />

    <div class="main-container">
      <Sidebar
        @compose-click="showCompose = true"
        @draft-click="showCompose = true"
        @accounts-click="showMailAccounts = true"
        @native-click="openNativeMailboxes"
        @access-click="openAccessControl()"
        @settings-click="showSettings = true"
        @global-agent-click="showGlobalAgent = true"
        @help-click="showHelp = true"
      />

      <MailList @select-mail="handleSelectMail" />
    </div>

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
    <MailDetailDrawer :item-id="selectedItemId" @close="selectedItemId = null" @open-settings="showSettings = true" />
    <GlobalAgentDrawer v-model="showGlobalAgent" @open-item="handleSelectMail" @open-settings="showSettings = true" />
    <HelpDialog v-model="showHelp" />
  </div>
</template>

<style scoped>
.mail-app {
  height: 100vh;
  display: flex;
  flex-direction: column;
  background: #f9fafb;
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Roboto', 'Oxygen', 'Ubuntu', 'Cantarell', 'Fira Sans', 'Droid Sans', 'Helvetica Neue', sans-serif;
}

.main-container {
  display: flex;
  flex: 1;
  overflow: hidden;
  gap: 0;
}
</style>
