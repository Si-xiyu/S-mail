<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { useMailStore } from '../stores/mailStore'
import type { ConnectMailAccountPayload, MailAccount, MailAccountProvider } from '../types/mail'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const mailStore = useMailStore()

const provider = ref<ConnectMailAccountPayload['provider']>('QQ')
const email = ref('')
const secret = ref('')
const busy = ref(false)
const loading = ref(false)
const loadError = ref('')

const providerLabels: Record<MailAccountProvider, string> = {
  GMAIL: 'Gmail',
  QQ: 'QQ 邮箱',
  PROJECT: '项目邮箱'
}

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
  if (open) void loadAccounts()
  else secret.value = ''
}, { immediate: true })

const connectGmail = async () => {
  busy.value = true
  try {
    const url = new URL(await apiClient.beginGmailAuthorization())
    if (url.origin !== 'https://accounts.google.com') throw new Error('Gmail 授权地址无效')
    window.location.assign(url.toString())
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法开始 Gmail 授权')
    busy.value = false
  }
}

const connect = async () => {
  busy.value = true
  try {
    await apiClient.connectMailAccount({ provider: provider.value, email: email.value.trim(), secret: secret.value })
    email.value = ''
    ElMessage.success('邮箱已连接')
    await loadAccounts()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '邮箱连接失败')
  } finally {
    secret.value = ''
    busy.value = false
  }
}

const sync = async (account: MailAccount) => {
  busy.value = true
  try {
    const imported = await apiClient.syncMailAccount(account.id)
    try {
      await mailStore.refreshCurrent()
    } catch (error) {
      ElMessage.warning(error instanceof Error ? error.message : '同步结束，刷新邮件列表失败')
      return
    }
    ElMessage.success(imported === 0 ? '同步结束，未导入新邮件' : `同步结束，导入 ${imported} 封邮件`)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '同步失败')
  } finally {
    await loadAccounts()
    busy.value = false
  }
}

const disconnect = async (account: MailAccount) => {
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
  if (account.provider === 'GMAIL') {
    void connectGmail()
  } else {
    provider.value = account.provider
    email.value = account.email
    secret.value = ''
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="邮箱账号"
    width="min(580px, 92vw)"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <p v-if="loading" role="status">正在读取邮箱账号…</p>
    <p v-else-if="loadError" role="alert">
      {{ loadError }}
      <el-button link type="primary" @click="loadAccounts">重试</el-button>
    </p>
    <p v-else-if="mailStore.mailAccounts.length === 0">尚未连接外部邮箱。</p>
    <ul v-else class="accounts-list">
      <li v-for="account in mailStore.mailAccounts" :key="account.id" class="account-row">
        <div class="account-description">
          <strong>{{ account.email }}</strong>
          <span>{{ providerLabels[account.provider] }} · {{ account.connected ? '已连接' : '已断开' }}</span>
          <span v-if="account.lastSyncedAt">最近同步 {{ new Date(account.lastSyncedAt).toLocaleString() }}</span>
          <span v-if="account.syncError" class="account-error">{{ account.syncError }}</span>
        </div>
        <div class="account-actions">
          <template v-if="account.connected">
            <el-button size="small" :disabled="busy" @click="sync(account)">同步</el-button>
            <el-button size="small" :disabled="busy" @click="disconnect(account)">断开</el-button>
          </template>
          <el-button v-else size="small" :disabled="busy" @click="selectReconnectAccount(account)">重新连接</el-button>
        </div>
      </li>
    </ul>

    <section class="connect-section">
      <h3>添加邮箱</h3>
      <p class="ai-data-notice">开启 AI 时，已同步的邮件可能由你在设置中配置的模型服务分析。</p>
      <el-button :disabled="busy" @click="connectGmail">连接 Gmail</el-button>
      <form class="connect-form" @submit.prevent="connect">
        <label>
          邮箱服务
          <select v-model="provider" :disabled="busy">
            <option value="QQ">QQ 邮箱</option>
            <option value="PROJECT">项目邮箱</option>
          </select>
        </label>
        <label>
          邮箱地址
          <input v-model.trim="email" type="email" maxlength="128" autocomplete="email" required :disabled="busy">
        </label>
        <label>
          {{ provider === 'QQ' ? '邮箱授权码' : '邮箱凭据' }}
          <input v-model="secret" type="password" maxlength="512" autocomplete="off" required :disabled="busy">
        </label>
        <el-button native-type="submit" type="primary" :disabled="busy">连接邮箱</el-button>
      </form>
    </section>
  </el-dialog>
</template>

<style scoped>
.accounts-list { display: grid; gap: 10px; margin: 0; padding: 0; list-style: none; }
.account-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; border: 1px solid #e2e8f0; border-radius: 8px; padding: 12px; }
.account-description { min-width: 0; display: grid; gap: 4px; overflow-wrap: anywhere; }
.account-description span { font-size: 12px; color: #475569; }
.account-description .account-error { color: #b91c1c; }
.account-actions { flex-shrink: 0; }
.connect-section { margin-top: 20px; padding-top: 14px; border-top: 1px solid #e2e8f0; }
.connect-section h3 { margin: 0 0 10px; color: #111827; }
.ai-data-notice { margin: 0 0 12px; color: #475569; font-size: 13px; line-height: 1.5; }
.connect-form { display: grid; gap: 10px; margin-top: 14px; }
.connect-form label { display: grid; gap: 4px; }
.connect-form input, .connect-form select { border: 1px solid #cbd5e1; border-radius: 6px; min-height: 34px; padding: 4px 8px; font: inherit; }
.connect-form :last-child { justify-self: start; }
</style>
