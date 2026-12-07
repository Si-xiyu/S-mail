<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { CheckCircle2, ChevronDown, ChevronUp, KeyRound, Loader2 } from 'lucide-vue-next'
import { reactive, ref, watch } from 'vue'
import { useMailStore } from '../stores/mailStore'
import type { ImapSmtpTestResponse, MailAccount } from '../types/mail'

const props = withDefaults(defineProps<{ compact?: boolean }>(), { compact: false })
const emit = defineEmits<{ connected: [account: MailAccount] }>()

const mailStore = useMailStore()

const preset = ref<'QQ' | 'CUSTOM'>('QQ')
const showAdvanced = ref(false)
const testing = ref(false)
const connecting = ref(false)
const testResult = ref<ImapSmtpTestResponse | null>(null)

const form = reactive({
  emailAddress: '',
  authCode: '',
  displayName: '',
  imapHost: 'imap.qq.com',
  imapPort: 993,
  imapSecurity: 'SSL',
  smtpHost: 'smtp.qq.com',
  smtpPort: 465,
  smtpSecurity: 'SSL'
})

const applyPreset = (target: 'QQ' | 'CUSTOM') => {
  preset.value = target
  testResult.value = null
  if (target === 'QQ') {
    form.imapHost = 'imap.qq.com'
    form.imapPort = 993
    form.imapSecurity = 'SSL'
    form.smtpHost = 'smtp.qq.com'
    form.smtpPort = 465
    form.smtpSecurity = 'SSL'
    showAdvanced.value = false
  } else {
    if (form.imapHost === 'imap.qq.com') form.imapHost = ''
    if (form.smtpHost === 'smtp.qq.com') form.smtpHost = ''
    showAdvanced.value = true
  }
}

watch(() => form.emailAddress, (val) => {
  const lower = val.trim().toLowerCase()
  if ((lower.endsWith('@qq.com') || lower.endsWith('@foxmail.com')) && preset.value !== 'QQ') {
    applyPreset('QQ')
  }
})

const buildPayload = () => ({
  emailAddress: form.emailAddress.trim(),
  authCode: form.authCode.trim(),
  displayName: form.displayName.trim() || undefined,
  preset: preset.value,
  imapHost: form.imapHost.trim() || undefined,
  imapPort: form.imapPort || undefined,
  imapSecurity: form.imapSecurity,
  smtpHost: form.smtpHost.trim() || undefined,
  smtpPort: form.smtpPort || undefined,
  smtpSecurity: form.smtpSecurity
})

const handleTest = async () => {
  if (!form.emailAddress.trim() || !form.authCode.trim()) {
    ElMessage.warning('请填写邮箱地址和邮箱授权码')
    return
  }
  testing.value = true
  testResult.value = null
  try {
    const res = await mailStore.testImapSmtpConnection(buildPayload())
    testResult.value = res
    if (res.ok) {
      ElMessage.success('IMAP 与 SMTP 连接测试全部通过')
    } else {
      ElMessage.warning(`连接检查未完全通过：${res.imapMessage}；${res.smtpMessage}`)
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '连接测试失败')
  } finally {
    testing.value = false
  }
}

const handleConnect = async () => {
  if (!form.emailAddress.trim() || !form.authCode.trim()) {
    ElMessage.warning('请填写邮箱地址和邮箱授权码')
    return
  }
  connecting.value = true
  try {
    const account = await mailStore.connectImapSmtpAccount(buildPayload())
    ElMessage.success(`已连接 ${account.emailAddress} 并完成初始邮件同步`)
    form.authCode = ''
    testResult.value = null
    emit('connected', account)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '绑定邮箱失败')
  } finally {
    connecting.value = false
  }
}
</script>

<template>
  <div class="imap-form-wrap" :class="{ compact: props.compact }">
    <div class="preset-switch">
      <button
        type="button"
        class="preset-pill"
        :class="{ active: preset === 'QQ' }"
        @click="applyPreset('QQ')"
      >
        QQ 邮箱（自动配置）
      </button>
      <button
        type="button"
        class="preset-pill"
        :class="{ active: preset === 'CUSTOM' }"
        @click="applyPreset('CUSTOM')"
      >
        自定义 IMAP / SMTP
      </button>
    </div>

    <div class="imap-fields">
      <label class="field-label">
        <span>邮箱地址</span>
        <input
          v-model="form.emailAddress"
          type="email"
          placeholder="例如 123456@qq.com"
          autocomplete="email"
        />
      </label>

      <label class="field-label">
        <span>邮箱授权码（非 QQ 登录密码）</span>
        <input
          v-model="form.authCode"
          type="password"
          placeholder="请在 QQ 邮箱 设置 -> 账号 中获取 16 位授权码"
          autocomplete="off"
        />
      </label>

      <label v-if="!props.compact" class="field-label">
        <span>发件显示名称（可选）</span>
        <input v-model="form.displayName" type="text" placeholder="默认使用邮箱地址" />
      </label>
    </div>

    <button
      type="button"
      class="advanced-toggle"
      @click="showAdvanced = !showAdvanced"
    >
      <component :is="showAdvanced ? ChevronUp : ChevronDown" :size="13" />
      <span>{{ showAdvanced ? '收起服务器参数' : `服务器参数 (${form.imapHost}:${form.imapPort} / ${form.smtpHost}:${form.smtpPort})` }}</span>
    </button>

    <div v-if="showAdvanced" class="advanced-grid">
      <label class="field-label">
        <span>IMAP 主机</span>
        <input v-model="form.imapHost" type="text" placeholder="imap.qq.com" />
      </label>
      <label class="field-label">
        <span>IMAP 端口 / 加密</span>
        <div class="port-row">
          <input v-model.number="form.imapPort" type="number" min="1" max="65535" />
          <select v-model="form.imapSecurity">
            <option value="SSL">SSL/TLS</option>
            <option value="STARTTLS">STARTTLS</option>
            <option value="NONE">无加密</option>
          </select>
        </div>
      </label>
      <label class="field-label">
        <span>SMTP 主机</span>
        <input v-model="form.smtpHost" type="text" placeholder="smtp.qq.com" />
      </label>
      <label class="field-label">
        <span>SMTP 端口 / 加密</span>
        <div class="port-row">
          <input v-model.number="form.smtpPort" type="number" min="1" max="65535" />
          <select v-model="form.smtpSecurity">
            <option value="SSL">SSL/TLS</option>
            <option value="STARTTLS">STARTTLS</option>
            <option value="NONE">无加密</option>
          </select>
        </div>
      </label>
    </div>

    <div v-if="testResult" class="test-result" :class="testResult.ok ? 'ok' : 'err'">
      <div><strong>IMAP:</strong> {{ testResult.imapOk ? '✓' : '✕' }} {{ testResult.imapMessage }}</div>
      <div><strong>SMTP:</strong> {{ testResult.smtpOk ? '✓' : '✕' }} {{ testResult.smtpMessage }}</div>
    </div>

    <div class="imap-actions">
      <button
        type="button"
        class="test-btn"
        :disabled="testing || connecting"
        @click="handleTest"
      >
        <Loader2 v-if="testing" :size="13" class="spin" />
        <CheckCircle2 v-else :size="13" />
        <span>{{ testing ? '验证中…' : '测试连接' }}</span>
      </button>
      <button
        type="button"
        class="connect-btn"
        :disabled="connecting || testing"
        @click="handleConnect"
      >
        <KeyRound :size="13" />
        <span>{{ connecting ? '连接并同步中…' : '连接并同步' }}</span>
      </button>
    </div>
  </div>
</template>

<style scoped>
.imap-form-wrap {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.preset-switch {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.preset-pill {
  border: 1px solid var(--border-default);
  background: var(--bg-subtle);
  color: var(--text-secondary);
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.preset-pill.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-text);
  font-weight: 600;
}

.imap-fields {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.field-label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: var(--text-secondary);
}

.field-label input,
.port-row select {
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 8px;
  padding: 7px 10px;
  font-size: 13px;
}

.advanced-toggle {
  align-self: flex-start;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--text-muted);
  font-size: 11px;
  cursor: pointer;
  padding: 0;
}

.advanced-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  padding: 10px;
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
  background: var(--bg-subtle);
}

.port-row {
  display: flex;
  gap: 6px;
}

.port-row input {
  width: 82px;
  flex-shrink: 0;
}

.test-result {
  font-size: 12px;
  padding: 8px 10px;
  border-radius: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.test-result.ok {
  background: var(--success-bg);
  color: var(--success-text);
}

.test-result.err {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.imap-actions {
  display: flex;
  gap: 8px;
  margin-top: 2px;
}

.test-btn,
.connect-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  border-radius: 8px;
  padding: 8px 12px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.test-btn {
  border: 1px solid var(--accent);
  background: var(--bg-surface);
  color: var(--accent-text);
}

.connect-btn {
  flex: 1;
  border: 0;
  background: var(--accent);
  color: #fff;
}

.test-btn:disabled,
.connect-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.spin {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}
</style>
