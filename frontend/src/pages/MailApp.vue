<script setup lang="ts">
import { ElMessage, ElNotification } from 'element-plus'
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import * as apiClient from '../api/client'
import ComposeDialog from '../components/ComposeDialog.vue'
import GlobalAgentDrawer from '../components/GlobalAgentDrawer.vue'
import HelpDialog from '../components/HelpDialog.vue'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import MailList from '../components/MailList.vue'
import MailQuickSearch from '../components/MailQuickSearch.vue'
import SettingsDialog from '../components/SettingsDialog.vue'
import Sidebar from '../components/Sidebar.vue'
import TopBar from '../components/TopBar.vue'
import { useMailStore } from '../stores/mailStore'

const mailStore = useMailStore()
const router = useRouter()
const selectedItemId = ref<number | null>(null)
const showCompose = ref(false)
const showSettings = ref(false)
const showGlobalAgent = ref(false)
const showHelp = ref(false)
const showQuickSearch = ref(false)
const openedFromAssistant = ref(false)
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

const handleQuickSearchShortcut = (event: KeyboardEvent) => {
  if (
    !(event.metaKey || event.ctrlKey) || event.altKey || event.shiftKey ||
    event.key.toLowerCase() !== 'k' || event.isComposing ||
    showCompose.value || showSettings.value || showHelp.value || showGlobalAgent.value
  ) return
  event.preventDefault()
  showQuickSearch.value = true
}

onMounted(() => {
  window.addEventListener('keydown', handleQuickSearchShortcut)
  window.addEventListener('smartmail:unauthorized', handleUnauthorized)
  window.addEventListener('smartmail:draft-changed', handleDraftChanged)
  mailStore.refreshDraftCount()
  void pollMailbox(false)
  schedulePolling()
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleQuickSearchShortcut)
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
  openedFromAssistant.value = false
  selectedItemId.value = itemId
}

const openAssistantSource = (itemId: number) => {
  handleSelectMail(itemId)
  openedFromAssistant.value = true
  showGlobalAgent.value = false
}

const closeMail = () => {
  selectedItemId.value = null
  if (openedFromAssistant.value) showGlobalAgent.value = true
  openedFromAssistant.value = false
}

</script>

<template>
  <div class="mail-app">
    <TopBar
      @global-agent-click="showGlobalAgent = true"
      @settings-click="showSettings = true"
      @help-click="showHelp = true"
      @quick-search-click="showQuickSearch = true"
    />

    <div class="main-container">
      <Sidebar
        @compose-click="showCompose = true"
        @draft-click="showCompose = true"
        @settings-click="showSettings = true"
        @global-agent-click="showGlobalAgent = true"
        @help-click="showHelp = true"
      />

      <MailList @select-mail="handleSelectMail" />
    </div>

    <MailQuickSearch v-model="showQuickSearch" @select-mail="handleSelectMail" />
    <ComposeDialog v-model="showCompose" />
    <SettingsDialog
      v-model="showSettings"
      v-model:poll-interval="pollInterval"
      :last-synced-at="lastSyncedAt"
      :syncing="syncing"
      @sync-now="pollMailbox(true)"
    />
    <MailDetailDrawer :item-id="selectedItemId" :from-assistant="openedFromAssistant" @close="closeMail" @open-settings="showSettings = true" />
    <GlobalAgentDrawer v-model="showGlobalAgent" @open-item="openAssistantSource" @open-settings="showSettings = true" />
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
