<script setup lang="ts">
import { ElMessage, ElNotification } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import * as apiClient from '../api/client'
import ComposeDialog from '../components/ComposeDialog.vue'
import EmptyReadingPane from '../components/EmptyReadingPane.vue'
import GlobalAgentDrawer from '../components/GlobalAgentDrawer.vue'
import HelpDialog from '../components/HelpDialog.vue'
import MailboxOnboarding from '../components/MailboxOnboarding.vue'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import MailList from '../components/MailList.vue'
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
const syncing = ref(false)
const lastSyncedAt = ref<Date | null>(null)

const savedLayout = localStorage.getItem('smartmail_layout')
const layoutMode = ref<'split' | 'list'>(savedLayout === 'list' ? 'list' : 'split')
const viewportWidth = ref(typeof window !== 'undefined' ? window.innerWidth : 1280)

const canSplit = computed(() => viewportWidth.value >= 1080)
const isSplitMode = computed(() => canSplit.value && layoutMode.value === 'split')
const showOnboarding = computed(
  () => mailStore.accountsLoaded && mailStore.accounts.length === 0
)

const toggleLayout = () => {
  layoutMode.value = layoutMode.value === 'split' ? 'list' : 'split'
  localStorage.setItem('smartmail_layout', layoutMode.value)
}

const handleResize = () => {
  viewportWidth.value = window.innerWidth
}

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
  window.addEventListener('resize', handleResize)
  window.addEventListener('smartmail:unauthorized', handleUnauthorized)
  window.addEventListener('smartmail:draft-changed', handleDraftChanged)
  mailStore.refreshDraftCount()
  if (mailStore.user && !mailStore.accountsLoaded) {
    void mailStore.loadAccounts()
    void mailStore.loadProviderDescriptors()
  }
  void pollMailbox(false)
  schedulePolling()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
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
</script>

<template>
  <div class="mail-app">
    <TopBar
      :layout-mode="layoutMode"
      :can-split="canSplit"
      @global-agent-click="showGlobalAgent = true"
      @settings-click="showSettings = true"
      @help-click="showHelp = true"
      @toggle-layout="toggleLayout"
    />

    <div v-if="showOnboarding" class="main-container">
      <MailboxOnboarding />
    </div>

    <div v-else class="main-container">
      <Sidebar
        @compose-click="showCompose = true"
        @draft-click="showCompose = true"
        @settings-click="showSettings = true"
        @global-agent-click="showGlobalAgent = true"
        @help-click="showHelp = true"
      />

      <MailList
        :compact="isSplitMode"
        :active-item-id="selectedItemId"
        @select-mail="handleSelectMail"
        @open-settings="showSettings = true"
      />

      <div v-if="isSplitMode" class="reading-pane">
        <MailDetailDrawer
          v-if="selectedItemId"
          :item-id="selectedItemId"
          :inline="true"
          @close="selectedItemId = null"
          @open-settings="showSettings = true"
        />
        <EmptyReadingPane
          v-else
          @compose-click="showCompose = true"
          @global-agent-click="showGlobalAgent = true"
          @settings-click="showSettings = true"
        />
      </div>
    </div>

    <ComposeDialog v-model="showCompose" />
    <SettingsDialog
      v-model="showSettings"
      v-model:poll-interval="pollInterval"
      :last-synced-at="lastSyncedAt"
      :syncing="syncing"
      @sync-now="pollMailbox(true)"
    />
    <MailDetailDrawer
      v-if="!isSplitMode"
      :item-id="selectedItemId"
      :inline="false"
      @close="selectedItemId = null"
      @open-settings="showSettings = true"
    />
    <GlobalAgentDrawer v-model="showGlobalAgent" @open-item="handleSelectMail" @open-settings="showSettings = true" />
    <HelpDialog v-model="showHelp" />
  </div>
</template>

<style scoped>
.mail-app {
  height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--bg-app);
  color: var(--text-primary);
}

.main-container {
  display: flex;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.reading-pane {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-surface);
}
</style>
