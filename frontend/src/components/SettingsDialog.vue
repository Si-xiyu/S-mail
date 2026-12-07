<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Moon, Sun } from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { useTheme } from '../composables/useTheme'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, TestLlmResponse } from '../types/mail'
import ImapConnectForm from './ImapConnectForm.vue'

interface LlmPreset {
  id: string
  label: string
  baseUrl: string
  model: string
}

const LLM_PRESETS: LlmPreset[] = [
  { id: 'DEEPSEEK', label: 'DeepSeek', baseUrl: 'https://api.deepseek.com/v1', model: 'deepseek-chat' },
  { id: 'QWEN', label: '通义千问', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', model: 'qwen-plus' },
  { id: 'SILICONFLOW', label: '硅基流动', baseUrl: 'https://api.siliconflow.cn/v1', model: 'Qwen/Qwen2.5-7B-Instruct' },
  { id: 'OPENAI', label: 'OpenAI', baseUrl: 'https://api.openai.com/v1', model: 'gpt-4o-mini' },
  { id: 'OLLAMA', label: '本地 Ollama', baseUrl: 'http://127.0.0.1:11434/v1', model: 'qwen2.5:7b' },
  { id: 'CUSTOM', label: '自定义', baseUrl: '', model: '' }
]

const props = defineProps<{
  modelValue: boolean
  pollInterval: number
  lastSyncedAt: Date | null
  syncing: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  'update:pollInterval': [value: number]
  syncNow: []
}>()

const mailStore = useMailStore()
const { theme, setTheme } = useTheme()
const activeTab = ref<'ai' | 'mailboxes' | 'account' | 'sync'>('ai')

// 邮箱账户管理状态
const newPrefix = ref('')
const newDisplayName = ref('')
const newInviteCode = ref('')
const provisioningAccount = ref(false)
const accountBusyId = ref<number | null>(null)
const disconnectTarget = ref<MailAccount | null>(null)
const disconnectPurgeData = ref(false)
const disconnecting = ref(false)

// 自定义大模型配置
const llmProvider = ref('DEEPSEEK')
const llmBaseUrl = ref('https://api.deepseek.com/v1')
const llmModel = ref('deepseek-chat')
const llmApiKey = ref('')
const showApiKey = ref(false)
const testingLlm = ref(false)
const savingLlm = ref(false)
const reanalyzing = ref(false)
const testResult = ref<TestLlmResponse | null>(null)

// 账户资料与改密
const username = ref(mailStore.user?.name || '')
const savingName = ref(false)
const oldPassword = ref('')
const newPassword = ref('')
const savingPassword = ref(false)
const savingAi = ref(false)

const syncLlmFormFromStore = () => {
  const s = mailStore.userSettings
  llmProvider.value = s.llmProvider || 'DEEPSEEK'
  llmBaseUrl.value = s.llmBaseUrl || 'https://api.deepseek.com/v1'
  llmModel.value = s.llmModel || 'deepseek-chat'
  llmApiKey.value = ''
  testResult.value = null
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      username.value = mailStore.user?.name || ''
      syncLlmFormFromStore()
      void mailStore.refreshAgentHealth()
      void mailStore.loadAccounts()
      void mailStore.loadProviderDescriptors()
    }
  },
  { immediate: true }
)

const formattedLastSync = computed(() =>
  props.lastSyncedAt ? props.lastSyncedAt.toLocaleString() : '尚未同步'
)

const apiKeyPlaceholder = computed(() => {
  if (mailStore.userSettings.hasApiKey) {
    return `已配置 (${mailStore.userSettings.apiKeyMasked || '****'})，留空则保留原 Key`
  }
  return llmProvider.value === 'OLLAMA' ? '本地 Ollama 可留空' : 'sk-...（仅加密保存在你的账号下）'
})

const applyPreset = (preset: LlmPreset) => {
  llmProvider.value = preset.id
  if (preset.baseUrl) {
    llmBaseUrl.value = preset.baseUrl
  }
  if (preset.model) {
    llmModel.value = preset.model
  }
  testResult.value = null
}

const updateInterval = (event: Event) => {
  emit('update:pollInterval', Number((event.target as HTMLSelectElement).value))
}

const toggleAiEnabled = async (val: boolean) => {
  savingAi.value = true
  try {
    await mailStore.updateSettings({ aiEnabled: val })
    ElMessage.success(val ? '已开启 AI 邮件工作台' : '已切换至基础邮箱模式')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新 AI 开关失败')
  } finally {
    savingAi.value = false
  }
}

const toggleAutoWrite = async (val: boolean) => {
  savingAi.value = true
  try {
    await mailStore.updateSettings({ agentAutoWriteEnabled: val })
    ElMessage.success(val ? '已允许 Agent 自动执行白名单写操作' : 'Agent 写操作需要人工确认')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新自动写设置失败')
  } finally {
    savingAi.value = false
  }
}

const togglePreSendCheck = async (val: boolean) => {
  savingAi.value = true
  try {
    await mailStore.updateSettings({ preSendCheckEnabled: val })
    ElMessage.success(val ? '已开启发送前 AI 静默检查' : '已关闭发送前 AI 静默检查')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新发信检查设置失败')
  } finally {
    savingAi.value = false
  }
}

const testLlmConnection = async () => {
  if (!llmBaseUrl.value.trim() || !llmModel.value.trim()) {
    ElMessage.warning('请填写 Base URL 和模型名称')
    return
  }
  testingLlm.value = true
  testResult.value = null
  try {
    const res = await apiClient.testLlmSettings({
      llmProvider: llmProvider.value,
      llmBaseUrl: llmBaseUrl.value.trim(),
      llmModel: llmModel.value.trim(),
      llmApiKey: llmApiKey.value.trim() || undefined
    })
    testResult.value = res
    if (res.ok) {
      ElMessage.success(res.message)
    } else {
      ElMessage.warning(res.message)
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '测试连接失败')
  } finally {
    testingLlm.value = false
  }
}

const saveLlmConfig = async () => {
  if (!llmBaseUrl.value.trim() || !llmModel.value.trim()) {
    ElMessage.warning('请填写 Base URL 和模型名称')
    return
  }
  savingLlm.value = true
  try {
    const payload: {
      llmProvider: string
      llmBaseUrl: string
      llmModel: string
      llmApiKey?: string
    } = {
      llmProvider: llmProvider.value,
      llmBaseUrl: llmBaseUrl.value.trim(),
      llmModel: llmModel.value.trim()
    }
    if (llmApiKey.value.trim()) {
      payload.llmApiKey = llmApiKey.value.trim()
    }
    await mailStore.updateSettings(payload)
    llmApiKey.value = ''
    ElMessage.success('模型配置已保存')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存模型配置失败')
  } finally {
    savingLlm.value = false
  }
}

const clearLlmKey = async () => {
  savingLlm.value = true
  try {
    await mailStore.updateSettings({ clearApiKey: true })
    llmApiKey.value = ''
    testResult.value = null
    ElMessage.success('已清除保存的 API Key，将使用规则引擎模式')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '清除 API Key 失败')
  } finally {
    savingLlm.value = false
  }
}

const reanalyzeRecent = async () => {
  reanalyzing.value = true
  try {
    const res = await apiClient.reanalyzeRecentMails(10, mailStore.activeAccountId)
    if (res.status === 'DISABLED') {
      ElMessage.info('AI 插件当前已关闭')
      return
    }
    ElMessage.success(`已为最近 ${res.queuedCount} 封邮件提交重新分析任务，稍后自动刷新结果`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '提交重新分析失败')
  } finally {
    reanalyzing.value = false
  }
}

const saveProfile = async () => {
  if (!username.value.trim()) {
    ElMessage.warning('用户名不能为空')
    return
  }
  savingName.value = true
  try {
    await mailStore.updateUsername(username.value.trim())
    ElMessage.success('用户名已更新')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新用户名失败')
  } finally {
    savingName.value = false
  }
}

const submitPassword = async () => {
  if (!oldPassword.value || newPassword.value.length < 6) {
    ElMessage.warning('请输入原密码，且新密码不少于 6 位')
    return
  }
  savingPassword.value = true
  try {
    await apiClient.changePassword(oldPassword.value, newPassword.value)
    oldPassword.value = ''
    newPassword.value = ''
    ElMessage.success('密码修改成功')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '密码修改失败')
  } finally {
    savingPassword.value = false
  }
}

const handleProvisionAccount = async () => {
  const prefix = newPrefix.value.trim().toLowerCase()
  if (prefix.length < 2) {
    ElMessage.warning('请输入至少 2 位字符的邮箱前缀')
    return
  }
  provisioningAccount.value = true
  try {
    const created = await mailStore.provisionSmartMailAccount({
      prefix,
      displayName: newDisplayName.value.trim() || undefined,
      inviteCode: newInviteCode.value.trim() || undefined
    })
    newPrefix.value = ''
    newDisplayName.value = ''
    newInviteCode.value = ''
    ElMessage.success(`已开通邮箱：${created.emailAddress}`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '开通自有邮箱失败')
  } finally {
    provisioningAccount.value = false
  }
}

const makeDefaultAccount = async (account: MailAccount) => {
  accountBusyId.value = account.id
  try {
    await mailStore.setDefaultAccount(account.id)
    ElMessage.success(`已将 ${account.emailAddress} 设为默认发件邮箱`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '设置默认邮箱失败')
  } finally {
    accountBusyId.value = null
  }
}

const triggerAccountSync = async (account: MailAccount) => {
  accountBusyId.value = account.id
  try {
    const res = await mailStore.syncAccount(account.id)
    ElMessage.success(res.message || '邮箱同步完成')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '同步失败')
  } finally {
    accountBusyId.value = null
  }
}

const startDisconnect = (account: MailAccount) => {
  disconnectTarget.value = account
  disconnectPurgeData.value = false
}

const cancelDisconnect = () => {
  disconnectTarget.value = null
  disconnectPurgeData.value = false
}

const confirmDisconnect = async () => {
  if (!disconnectTarget.value) return
  disconnecting.value = true
  try {
    const res = await mailStore.disconnectAccount(disconnectTarget.value.id, disconnectPurgeData.value)
    ElMessage.success(
      res.purgedData
        ? `已解绑并彻底清除 ${res.purgedItemsCount} 条缓存邮件与 AI 记录`
        : '已断开邮箱连接，已同步历史邮件保持只读可见'
    )
    cancelDisconnect()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '解绑失败')
  } finally {
    disconnecting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="系统设置"
    width="580px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="tabs">
      <button type="button" :class="{ active: activeTab === 'ai' }" @click="activeTab = 'ai'">AI 插件配置</button>
      <button type="button" :class="{ active: activeTab === 'mailboxes' }" @click="activeTab = 'mailboxes'">邮箱账户</button>
      <button type="button" :class="{ active: activeTab === 'account' }" @click="activeTab = 'account'">账户与安全</button>
      <button type="button" :class="{ active: activeTab === 'sync' }" @click="activeTab = 'sync'">邮件同步</button>
    </div>

    <!-- AI 插件设置 -->
    <section v-if="activeTab === 'ai'" class="settings-section">
      <label class="setting-row">
        <div>
          <strong>启用 AI Plugin 工作台</strong>
          <small>开启后显示智能视图、AI 摘要、风险提示与交互式 Agent；关闭后退回基础邮件模式</small>
        </div>
        <input
          type="checkbox"
          :checked="mailStore.userSettings.aiEnabled"
          :disabled="savingAi"
          @change="toggleAiEnabled(($event.target as HTMLInputElement).checked)"
        />
      </label>

      <label class="setting-row">
        <div>
          <strong>Agent 自动执行写操作</strong>
          <small>默认关闭（需人工点击确认）；开启后白名单动作如标已读/设优先级将自动执行</small>
        </div>
        <input
          type="checkbox"
          :checked="mailStore.userSettings.agentAutoWriteEnabled"
          :disabled="savingAi || !mailStore.userSettings.aiEnabled"
          @change="toggleAutoWrite(($event.target as HTMLInputElement).checked)"
        />
      </label>

      <label class="setting-row">
        <div>
          <strong>发送前 AI 智能检查</strong>
          <small>默认开启：发信时静默检查漏传附件、错别字或生硬措辞，仅发现问题时提醒</small>
        </div>
        <input
          type="checkbox"
          :checked="mailStore.userSettings.preSendCheckEnabled !== false"
          :disabled="savingAi || !mailStore.userSettings.aiEnabled"
          @change="togglePreSendCheck(($event.target as HTMLInputElement).checked)"
        />
      </label>

      <hr class="divider" />

      <div class="llm-config-card">
        <div class="llm-header">
          <div>
            <strong>自定义大模型 API（OpenAI 兼容）</strong>
            <small>每位用户独立加密保存自己的 API Key；未配置时系统自动降级为内置规则引擎</small>
          </div>
          <span class="key-badge" :class="mailStore.userSettings.hasApiKey ? 'configured' : 'empty'">
            {{ mailStore.userSettings.hasApiKey ? '已配置 Key' : '未配置 Key' }}
          </span>
        </div>

        <div class="preset-bar">
          <button
            v-for="preset in LLM_PRESETS"
            :key="preset.id"
            type="button"
            class="preset-chip"
            :class="{ active: llmProvider === preset.id }"
            @click="applyPreset(preset)"
          >
            {{ preset.label }}
          </button>
        </div>

        <div class="llm-form">
          <label class="field-item">
            <span>接口地址 (Base URL)</span>
            <input v-model="llmBaseUrl" placeholder="https://api.deepseek.com/v1" />
          </label>
          <label class="field-item">
            <span>模型名称 (Model)</span>
            <input v-model="llmModel" placeholder="deepseek-chat" />
          </label>
          <label class="field-item">
            <span>API Key</span>
            <div class="key-input-row">
              <input
                v-model="llmApiKey"
                :type="showApiKey ? 'text' : 'password'"
                :placeholder="apiKeyPlaceholder"
                autocomplete="off"
              />
              <button type="button" class="ghost-btn" @click="showApiKey = !showApiKey">
                {{ showApiKey ? '隐藏' : '显示' }}
              </button>
            </div>
          </label>
        </div>

        <div v-if="testResult" class="test-feedback" :class="testResult.ok ? 'ok' : 'err'">
          {{ testResult.ok ? '✓' : '✕' }} {{ testResult.message }}
        </div>

        <div class="llm-actions">
          <button type="button" class="secondary-btn" :disabled="testingLlm || savingLlm" @click="testLlmConnection">
            {{ testingLlm ? '测试中…' : '测试连接' }}
          </button>
          <button type="button" class="primary-btn" :disabled="savingLlm || testingLlm" @click="saveLlmConfig">
            {{ savingLlm ? '保存中…' : '保存模型配置' }}
          </button>
          <button
            v-if="mailStore.userSettings.hasApiKey"
            type="button"
            class="danger-btn"
            :disabled="savingLlm"
            @click="clearLlmKey"
          >
            清除 Key
          </button>
          <button
            v-if="mailStore.userSettings.aiEnabled"
            type="button"
            class="ghost-btn"
            :disabled="reanalyzing"
            @click="reanalyzeRecent"
          >
            {{ reanalyzing ? '提交中…' : '重新分析最近邮件' }}
          </button>
        </div>
      </div>

      <div class="health-box">
        <div class="health-line">
          <span>Agent 服务状态</span>
          <strong :class="mailStore.agentHealth?.reachable ? 'ok' : 'warn'">
            {{ mailStore.agentHealth?.reachable ? '在线 (' + mailStore.agentHealth.status + ')' : '离线（自动降级）' }}
          </strong>
        </div>
        <div class="health-line">
          <span>当前推理引擎</span>
          <span v-if="mailStore.agentHealth?.llmConfigured">
            真实大模型 ({{ mailStore.agentHealth.provider }} · {{ mailStore.agentHealth.model }})
          </span>
          <span v-else class="warn">
            规则引擎降级模式 (RULES · 未配置 API Key)
          </span>
        </div>
      </div>

      <div class="privacy-box">
        <strong>AI 数据隐私与安全边界说明</strong>
        <ul>
          <li>SmartMail 服务端仅在本地数据库保留已同步邮件元数据、正文索引与加密存储的账号凭证/API Key。</li>
          <li>启用外部 LLM（BYOK）并触发分析或问答时，当前邮件/检索摘要片段将作为受隔离上下文发送至你配置的模型接口。</li>
          <li>随时可关闭上方「启用 AI Plugin 工作台」停止外部 LLM 请求，或在解绑外部邮箱时勾选彻底清除缓存数据。</li>
        </ul>
      </div>
    </section>

    <!-- 邮箱账户管理 -->
    <section v-if="activeTab === 'mailboxes'" class="settings-section">
      <div class="mailbox-list">
        <div v-if="mailStore.accounts.length === 0" class="empty-accounts">
          当前尚未绑定任何邮箱账户，可在下方一键开通 SmartMail 自有邮箱。
        </div>
        <div v-for="acc in mailStore.accounts" :key="acc.id" class="mailbox-row">
          <div class="mailbox-info">
            <div class="mailbox-title-row">
              <strong>{{ acc.emailAddress }}</strong>
              <span class="provider-badge">{{ acc.providerType }}</span>
              <span v-if="acc.isDefault" class="default-badge">默认发件</span>
              <span v-if="acc.status !== 'ACTIVE'" class="status-badge disconnected">{{ acc.status }}</span>
            </div>
            <small>
              {{ acc.displayName || '未命名邮箱' }} · 未读 {{ acc.unreadCount }}
              <template v-if="acc.lastSyncedAt"> · 上次同步 {{ new Date(acc.lastSyncedAt).toLocaleString() }}</template>
            </small>
          </div>
          <div class="mailbox-actions">
            <button
              v-if="acc.status === 'ACTIVE' && !acc.isDefault"
              type="button"
              class="ghost-btn"
              :disabled="accountBusyId === acc.id"
              @click="makeDefaultAccount(acc)"
            >
              设为默认
            </button>
            <button
              v-if="acc.status === 'ACTIVE'"
              type="button"
              class="ghost-btn"
              :disabled="accountBusyId === acc.id"
              @click="triggerAccountSync(acc)"
            >
              同步
            </button>
            <button
              type="button"
              class="danger-btn"
              :disabled="accountBusyId === acc.id"
              @click="startDisconnect(acc)"
            >
              {{ acc.status === 'DISCONNECTED' ? '清理记录' : '解绑' }}
            </button>
          </div>
        </div>
      </div>

      <!-- 两段式安全解绑确认面板 -->
      <div v-if="disconnectTarget" class="disconnect-confirm-card">
        <strong>确认解绑 {{ disconnectTarget.emailAddress }}？</strong>
        <small>
          默认仅断开连接（立即清除凭据、停止同步与发信，已同步历史邮件保留只读可见）。
        </small>
        <label class="purge-checkbox">
          <input v-model="disconnectPurgeData" type="checkbox" />
          <span>同时彻底清除该账户的本地缓存邮件与 AI 记录（Zero 模式）</span>
        </label>
        <div class="llm-actions">
          <button type="button" class="danger-btn" :disabled="disconnecting" @click="confirmDisconnect">
            {{ disconnecting ? '处理中…' : '确认解绑' }}
          </button>
          <button type="button" class="ghost-btn" :disabled="disconnecting" @click="cancelDisconnect">
            取消
          </button>
        </div>
      </div>

      <hr class="divider" />

      <div class="llm-config-card">
        <div class="llm-header">
          <div>
            <strong>开通新的 SmartMail 自有邮箱（@{{ mailStore.mailDomain }}）</strong>
            <small>同一应用账号下可添加多个自有邮箱；Gmail / QQ 外部邮箱将于 Phase 2–3 接入</small>
          </div>
        </div>
        <div class="inline-form">
          <input v-model="newPrefix" placeholder="邮箱前缀（如 work）" />
          <input v-model="newDisplayName" placeholder="显示名称（选填）" />
          <input v-model="newInviteCode" placeholder="邀请码（未配置可留空）" />
          <button
            type="button"
            :disabled="provisioningAccount || !mailStore.selfProvisionEnabled"
            @click="handleProvisionAccount"
          >
            {{ provisioningAccount ? '开通中…' : '开通邮箱' }}
          </button>
        </div>
      </div>

      <div class="llm-config-card">
        <div class="llm-header">
          <div>
            <strong>连接外部 QQ 邮箱 / IMAP·SMTP</strong>
            <small>凭据仅在后端通过 AES-GCM 加密保存；输入邮箱授权码即可同步历史邮件并支持真实收发</small>
          </div>
        </div>
        <ImapConnectForm />
      </div>
    </section>

    <!-- 账户与安全 -->
    <section v-if="activeTab === 'account'" class="settings-section">
      <div class="setting-row">
        <div>
          <strong>界面外观主题</strong>
          <small>支持浅色极简模式与深色护眼模式</small>
        </div>
        <div class="theme-segment">
          <button type="button" :class="{ active: theme === 'light' }" @click="setTheme('light')">
            <Sun :size="13" /> 浅色
          </button>
          <button type="button" :class="{ active: theme === 'dark' }" @click="setTheme('dark')">
            <Moon :size="13" /> 深色
          </button>
        </div>
      </div>

      <hr class="divider" />

      <div class="setting-row">
        <span>登录邮箱</span>
        <strong>{{ mailStore.user?.email || '-' }}</strong>
      </div>
      <div class="inline-form">
        <input v-model="username" placeholder="新用户名" />
        <button type="button" :disabled="savingName" @click="saveProfile">
          {{ savingName ? '保存中…' : '修改昵称' }}
        </button>
      </div>

      <hr class="divider" />
      <h4>修改密码</h4>
      <div class="password-form">
        <input v-model="oldPassword" type="password" placeholder="当前密码" />
        <input v-model="newPassword" type="password" placeholder="新密码（至少 6 位）" />
        <button type="button" :disabled="savingPassword" @click="submitPassword">
          {{ savingPassword ? '提交中…' : '更新密码' }}
        </button>
      </div>
    </section>

    <!-- 邮件同步 -->
    <section v-if="activeTab === 'sync'" class="settings-section">
      <label class="setting-row">
        <span>自动检查间隔</span>
        <select :value="pollInterval" @change="updateInterval">
          <option :value="15">15 秒</option>
          <option :value="30">30 秒</option>
          <option :value="60">1 分钟</option>
          <option :value="120">2 分钟</option>
        </select>
      </label>
      <div class="setting-row">
        <span>上次同步</span>
        <span>{{ formattedLastSync }}</span>
      </div>
      <button type="button" class="sync-button" :disabled="syncing" @click="emit('syncNow')">
        {{ syncing ? '同步中…' : '立即同步' }}
      </button>
    </section>

    <template #footer>
      <button type="button" class="close-button" @click="emit('update:modelValue', false)">完成</button>
    </template>
  </el-dialog>
</template>

<style scoped>
.tabs {
  display: flex;
  gap: 8px;
  border-bottom: 1px solid var(--border-subtle);
  padding-bottom: 10px;
  margin-bottom: 14px;
}

.tabs button {
  border: 0;
  background: var(--bg-subtle);
  color: var(--text-secondary);
  border-radius: 8px;
  padding: 6px 12px;
  cursor: pointer;
  font-size: 13px;
}

.tabs button.active {
  background: var(--accent);
  color: #fff;
}

.settings-section {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.setting-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  color: var(--text-primary);
}

.setting-row small {
  display: block;
  color: var(--text-muted);
  font-size: 12px;
  margin-top: 2px;
}

.setting-row select {
  padding: 6px 10px;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 6px;
}

.theme-segment {
  display: inline-flex;
  background: var(--bg-subtle);
  border: 1px solid var(--border-default);
  border-radius: 8px;
  padding: 2px;
  gap: 2px;
}

.theme-segment button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  padding: 4px 10px;
  border-radius: 6px;
  font-size: 12px;
  cursor: pointer;
}

.theme-segment button.active {
  background: var(--bg-surface);
  color: var(--accent-text);
  font-weight: 600;
  box-shadow: var(--shadow-sm);
}

.llm-config-card {
  border: 1px solid var(--border-default);
  border-radius: 10px;
  padding: 12px;
  background: var(--bg-subtle);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.llm-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}

.llm-header strong {
  font-size: 13px;
  color: var(--text-primary);
}

.llm-header small {
  display: block;
  font-size: 12px;
  color: var(--text-muted);
  margin-top: 2px;
}

.key-badge {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  white-space: nowrap;
}

.key-badge.configured {
  background: var(--success-bg);
  color: var(--success-text);
}

.key-badge.empty {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.preset-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.preset-chip {
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.preset-chip.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-text);
  font-weight: 600;
}

.llm-form {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.field-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.field-item span {
  font-size: 12px;
  color: var(--text-secondary);
}

.field-item input {
  border: 1px solid var(--border-default);
  border-radius: 6px;
  padding: 7px 10px;
  font-size: 13px;
  background: var(--bg-input);
  color: var(--text-primary);
}

.key-input-row {
  display: flex;
  gap: 6px;
}

.key-input-row input {
  flex: 1;
}

.test-feedback {
  font-size: 12px;
  padding: 6px 10px;
  border-radius: 6px;
}

.test-feedback.ok {
  background: var(--success-bg);
  color: var(--success-text);
}

.test-feedback.err {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.llm-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}

.primary-btn,
.secondary-btn,
.danger-btn,
.ghost-btn {
  border-radius: 7px;
  padding: 7px 12px;
  font-size: 12px;
  cursor: pointer;
}

.primary-btn {
  border: 0;
  background: var(--accent);
  color: #fff;
}

.secondary-btn {
  border: 1px solid var(--accent);
  background: var(--bg-surface);
  color: var(--accent-text);
}

.danger-btn {
  border: 1px solid var(--danger-border);
  background: var(--bg-surface);
  color: var(--danger-text);
}

.ghost-btn {
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
}

.llm-actions button:disabled,
.ghost-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.health-box {
  background: var(--bg-subtle);
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.health-line {
  display: flex;
  justify-content: space-between;
  gap: 10px;
}

.health-line .ok {
  color: var(--success-text);
}

.health-line .warn {
  color: var(--warning-text);
}

.inline-form,
.password-form {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.inline-form input,
.password-form input {
  flex: 1;
  min-width: 160px;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 6px;
  padding: 7px 10px;
  font-size: 13px;
}

.inline-form button,
.password-form button,
.sync-button,
.close-button {
  border: 0;
  border-radius: 7px;
  padding: 8px 14px;
  color: #fff;
  background: var(--accent);
  cursor: pointer;
  font-size: 13px;
}

.divider {
  border: 0;
  border-top: 1px solid var(--border-subtle);
  margin: 4px 0;
}

h4 {
  margin: 0;
  font-size: 14px;
  color: var(--text-primary);
}

.mailbox-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.empty-accounts {
  font-size: 13px;
  color: var(--text-muted);
  padding: 12px;
  border: 1px dashed var(--border-default);
  border-radius: 8px;
  text-align: center;
}

.mailbox-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--border-default);
  border-radius: 10px;
  background: var(--bg-subtle);
}

.mailbox-info {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.mailbox-info small {
  font-size: 12px;
  color: var(--text-muted);
}

.mailbox-title-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.provider-badge,
.default-badge,
.status-badge {
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 999px;
  font-weight: 600;
}

.provider-badge {
  background: var(--bg-surface);
  border: 1px solid var(--border-default);
  color: var(--text-secondary);
}

.default-badge {
  background: var(--accent-soft);
  color: var(--accent-text);
}

.status-badge.disconnected {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.mailbox-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.disconnect-confirm-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--danger-border);
  background: var(--danger-bg);
  border-radius: 10px;
}

.disconnect-confirm-card small {
  font-size: 12px;
  color: var(--text-secondary);
}

.purge-checkbox {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--danger-text);
  cursor: pointer;
}

.privacy-box {
  margin-top: 12px;
  padding: 10px 12px;
  border-radius: 9px;
  background: var(--bg-subtle);
  border: 1px solid var(--border-subtle);
  font-size: 12px;
  color: var(--text-secondary);
}

.privacy-box strong {
  display: block;
  margin-bottom: 4px;
  color: var(--text-primary);
}

.privacy-box ul {
  margin: 0;
  padding-left: 16px;
  display: grid;
  gap: 3px;
  line-height: 1.5;
}
</style>
