<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, ref, resolveComponent, watch } from 'vue'
import * as apiClient from '../api/client'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, MailAccountProvider } from '../types/mail'
import ImapSmtpConnectForm from './ImapSmtpConnectForm.vue'

const props = defineProps<{ modelValue: boolean
  embedded?: boolean
  gmailResult?: 'connected' | 'failed' | null }>()
const dialog = resolveComponent('el-dialog')
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  gmailStart: []
  nativeClick: []
}>()
const mailStore = useMailStore()

const busy = ref(false)
const loading = ref(false)
const loadError = ref('')
const gmailError = ref(false)
const reconnectAccount = ref<MailAccount | null>(null)
const formKey = ref(0)
const formBusy = ref(false)
const syncingId = ref<number | null>(null)
const syncFeedback = ref<Record<number, string>>({})

const providerLabels: Record<MailAccountProvider, string> = {
  GMAIL: 'Gmail',
  QQ: 'QQ 邮箱',
  PROJECT: '项目邮箱',
  CUSTOM: 'IMAP / SMTP',
  NATIVE: '原生邮箱'
}

const isNativeAccount = (account: MailAccount): boolean =>
  account.provider === 'NATIVE' || account.isNative === true
const connectedCount = computed(() =>
  mailStore.mailAccounts.filter(account => account.connected && !isNativeAccount(account)).length)

const loadAccounts = async () => {
  loading.value = true
  loadError.value = ''
  try {
    await mailStore.reloadMailAccounts()
  } catch (error) {
    loadError.value = error instanceof Error ? error.message : '无法读取邮箱账号'
  } finally {
    loading.value = false
  }
}

watch(() => props.modelValue, open => {
  reconnectAccount.value = null
  gmailError.value = false
  formBusy.value = false
  formKey.value += 1
  if (open) {
    syncFeedback.value = {}
    void loadAccounts()
  }
}, { immediate: true })

const connectGmail = async () => {
  if (busy.value || formBusy.value) return
  busy.value = true
  gmailError.value = false
  emit('gmailStart')
  try {
    const url = new URL(await apiClient.beginGmailAuthorization())
    if (url.origin !== 'https://accounts.google.com') throw new Error('Gmail 授权地址无效')
    window.location.assign(url.toString())
  } catch {
    gmailError.value = true
    busy.value = false
  }
}

const onConnected = async (accountId: number) => {
  await syncById(accountId)
}

const syncById = async (accountId: number) => {
  const account = mailStore.mailAccounts.find(item => item.id === accountId)
  if (account && isNativeAccount(account)) return
  if (syncingId.value !== null) return
  syncingId.value = accountId
  syncFeedback.value = { ...syncFeedback.value, [accountId]: '' }
  try {
    const result = await apiClient.syncMailAccount(accountId)
    const imported = result.imported ?? 0
    syncFeedback.value = {
      ...syncFeedback.value,
      [accountId]: imported === 0 ? '同步完成，未导入新邮件' : `同步完成，导入 ${imported} 封邮件`
    }
    ElMessage.success(syncFeedback.value[accountId])
    try {
      await mailStore.refreshCurrent()
    } catch (error) {
      ElMessage.warning(error instanceof Error ? error.message : '同步结束，刷新邮件列表失败')
    }
  } catch (error) {
    const message = error instanceof Error ? error.message : '同步失败'
    syncFeedback.value = { ...syncFeedback.value, [accountId]: message }
    ElMessage.error(message)
  } finally {
    await loadAccounts()
    syncingId.value = null
  }
}

const sync = (account: MailAccount) => syncById(account.id)

const disconnect = async (account: MailAccount) => {
  if (isNativeAccount(account)) return
  try {
    await ElMessageBox.confirm(`断开 ${account.email}？已导入的邮件仍可查看。`, '断开邮箱', {
      confirmButtonText: '断开',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch {
    return
  }

  busy.value = true
  try {
    await apiClient.disconnectMailAccount(account.id)
    ElMessage.success('邮箱已断开')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法断开邮箱')
  } finally {
    await loadAccounts()
    busy.value = false
  }
}

const selectReconnectAccount = (account: MailAccount) => {
  if (isNativeAccount(account)) return
  if (account.provider === 'GMAIL') {
    void connectGmail()
  } else {
    reconnectAccount.value = account
    formKey.value += 1
  }
}

const formatTime = (value: string | null) => value ? new Date(value).toLocaleString() : '尚未同步'
</script>

<template>
  <component
    :is="embedded ? 'section' : dialog"
    v-bind="embedded ? {} : { modelValue, title: '邮箱账号', width: 'min(680px, 94vw)' }"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <p v-if="loading" role="status">正在读取邮箱账号…</p>
    <p v-else-if="loadError" role="alert">
      {{ loadError }}
      <el-button link type="primary" @click="loadAccounts">重试</el-button>
    </p>
    <template v-else>
      <p class="account-summary">
        已连接 {{ connectedCount }} 个邮箱。
      </p>
      <ul v-if="mailStore.mailAccounts.length" class="accounts-list">
        <li v-for="account in mailStore.mailAccounts" :key="account.id" class="account-row">
          <div class="account-description">
            <strong>{{ account.email }}</strong>
            <span>
              {{ providerLabels[account.provider] || account.provider }}
              · {{ account.connected ? '已连接' : '已断开' }}
              <em v-if="isNativeAccount(account)" class="native-tag">原生</em>
            </span>
            <span>最近同步 {{ formatTime(account.lastSyncedAt) }}</span>
            <span v-if="account.syncError" class="account-error">{{ account.syncError }}</span>
            <span v-if="syncFeedback[account.id]" class="sync-feedback" role="status">{{ syncFeedback[account.id] }}</span>
          </div>
          <div class="account-actions">
            <span v-if="isNativeAccount(account)" class="native-manage-hint">请在「原生邮箱」中管理</span>
            <template v-else-if="account.connected">
              <el-button size="small" :disabled="busy || formBusy || syncingId !== null" @click="sync(account)">
                {{ syncingId === account.id ? '同步中…' : '同步' }}
              </el-button>
              <el-button
                v-if="account.provider !== 'GMAIL'"
                size="small"
                :disabled="busy || formBusy || syncingId !== null"
                @click="selectReconnectAccount(account)"
              >重新连接</el-button>
              <el-button size="small" :disabled="busy || formBusy || syncingId !== null" @click="disconnect(account)">断开</el-button>
            </template>
            <el-button
              v-else
              size="small"
              :disabled="busy || formBusy"
              @click="selectReconnectAccount(account)"
            >重新连接</el-button>
          </div>
        </li>
      </ul>
      <p v-else class="empty-accounts">尚未连接外部邮箱。也可以不绑定 Gmail 或 QQ，直接创建 SMail 原生邮箱。</p>
      <div class="native-entry">
        <div>
          <strong>SMail 原生邮箱</strong>
          <p>使用项目域名创建 Agent 邮箱，跳过第三方绑定即可签发 Key 并公网收发。</p>
        </div>
        <el-button type="primary" plain @click="emit('nativeClick')">创建或管理原生邮箱</el-button>
      </div>
    </template>

    <section class="connect-section">
      <h3>添加邮箱</h3>
      <p class="ai-data-notice">开启 AI 时，已同步的邮件可能由你在设置中配置的模型服务分析。</p>
      <p v-if="gmailResult === 'connected'" role="status">Gmail 已连接</p>
      <p v-else-if="gmailResult === 'failed'" class="gmail-error" role="alert">Gmail 授权未完成，请重新连接。</p>
      <p v-if="gmailError" class="gmail-error" role="alert">无法开始 Gmail 授权，请重试或联系管理员检查配置。</p>
      <div class="gmail-row">
        <el-button :disabled="busy || formBusy" @click="connectGmail">
          {{ gmailResult === 'failed' || gmailError ? '重新连接 Gmail' : '连接 Gmail（OAuth）' }}
        </el-button>
        <span class="gmail-hint">使用 Google 账号授权，SMail 不保存你的 Google 密码。</span>
      </div>
      <ImapSmtpConnectForm
        :key="formKey"
        :busy="busy || syncingId !== null"
        :initial-account="reconnectAccount"
        @connected="onConnected"
        @busy-change="formBusy = $event"
      />
    </section>
  </component>
</template>

<style scoped>
.account-summary { margin: 0 0 12px; color: var(--text-secondary); font-size: 13px; }
.accounts-list { display: grid; gap: 10px; margin: 0 0 4px; padding: 0; list-style: none; }
.account-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; border: 1px solid var(--border); border-radius: 8px; padding: 12px; }
.account-description { min-width: 0; display: grid; gap: 4px; overflow-wrap: anywhere; }
.account-description span { font-size: 12px; color: var(--text-secondary); }
.account-description .account-error { color: var(--danger); }
.account-description .sync-feedback { color: var(--success-strong); }
.native-manage-hint { color: var(--text-secondary); font-size: 12px; }
.native-tag { margin-left: 4px; padding: 0 5px; border-radius: 4px; background: var(--bg-subtle); color: var(--text-secondary); font-size: 11px; font-style: normal; }
.account-actions { flex-shrink: 0; display: flex; gap: 6px; }
.empty-accounts { color: var(--text-secondary); font-size: 13px; }
.native-entry {
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  border: 1px dashed var(--border-strong);
  border-radius: 10px;
  padding: 12px;
  background: var(--bg-panel);
}
.native-entry strong { font-size: 13px; color: var(--text-primary); }
.native-entry p { margin: 4px 0 0; font-size: 12px; color: var(--text-secondary); line-height: 1.5; }
.connect-section { margin-top: 20px; padding-top: 14px; border-top: 1px solid var(--border); }
.connect-section h3 { margin: 0 0 10px; color: var(--text-primary); }
.ai-data-notice { margin: 0 0 12px; color: var(--text-secondary); font-size: 13px; line-height: 1.5; }
.gmail-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 14px; }
.gmail-hint { color: var(--text-secondary); font-size: 12px; }
.gmail-error { color: var(--danger); }
</style>
