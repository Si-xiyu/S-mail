<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, reactive, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import type { ImapSecurity, ImapSmtpTestResponse, MailAccount } from '../types/mail'

const props = withDefaults(defineProps<{ busy?: boolean; initialEmail?: string }>(), {
  busy: false,
  initialEmail: ''
})
const emit = defineEmits<{ connected: [account: MailAccount | null] }>()

type Preset = 'QQ' | 'CUSTOM'

const preset = ref<Preset>('QQ')
const testing = ref(false)
const connecting = ref(false)
const testResult = ref<ImapSmtpTestResponse | null>(null)
const showAdvanced = ref(false)

const form = reactive({
  email: '',
  secret: '',
  displayName: '',
  imapHost: 'imap.qq.com',
  imapPort: 993,
  imapSecurity: 'SSL' as ImapSecurity,
  smtpHost: 'smtp.qq.com',
  smtpPort: 465,
  smtpSecurity: 'SSL' as ImapSecurity
})

const isCustom = computed(() => preset.value === 'CUSTOM')
const canSubmit = computed(() => Boolean(form.email.trim() && form.secret.trim()))
const serverSummary = computed(() => `${form.imapHost}:${form.imapPort} / ${form.smtpHost}:${form.smtpPort}`)

const applyPreset = (target: Preset) => {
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

watch(() => props.initialEmail, value => {
  if (value) form.email = value
}, { immediate: true })

watch(() => form.email, value => {
  const normalized = value.trim().toLowerCase()
  if (preset.value !== 'QQ' && (normalized.endsWith('@qq.com') || normalized.endsWith('@foxmail.com'))) {
    applyPreset('QQ')
  }
})

const validateCustomServer = (): boolean => {
  if (!form.imapHost.trim() || !form.smtpHost.trim()) {
    ElMessage.warning('自定义连接需要填写 IMAP 与 SMTP 主机')
    return false
  }
  if (!form.imapPort || !form.smtpPort) {
    ElMessage.warning('请填写有效的 IMAP 与 SMTP 端口')
    return false
  }
  return true
}

const basePayload = () => ({
  email: form.email.trim(),
  secret: form.secret,
  preset: preset.value,
  imapHost: form.imapHost.trim() || undefined,
  imapPort: form.imapPort || undefined,
  imapSecurity: form.imapSecurity,
  smtpHost: form.smtpHost.trim() || undefined,
  smtpPort: form.smtpPort || undefined,
  smtpSecurity: form.smtpSecurity
})

const handleTest = async () => {
  if (!canSubmit.value) {
    ElMessage.warning('请填写邮箱地址和邮箱授权码')
    return
  }
  if (isCustom.value && !validateCustomServer()) return
  testing.value = true
  testResult.value = null
  try {
    const result = await apiClient.testImapSmtpConnection(basePayload())
    testResult.value = result
    if (result.ok) {
      ElMessage.success('IMAP 与 SMTP 连接测试全部通过')
    } else {
      ElMessage.warning('连接检查未完全通过，请查看明细后调整服务器参数')
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '连接测试失败')
  } finally {
    testing.value = false
  }
}

const handleConnect = async () => {
  if (!canSubmit.value) {
    ElMessage.warning('请填写邮箱地址和邮箱授权码')
    return
  }
  if (isCustom.value && !validateCustomServer()) return
  connecting.value = true
  try {
    await apiClient.connectMailAccount({
      provider: preset.value === 'QQ' ? 'QQ' : 'IMAP_SMTP',
      ...basePayload(),
      displayName: form.displayName.trim() || undefined
    })
    ElMessage.success('邮箱已连接，正在同步邮件')
    form.secret = ''
    testResult.value = null
    emit('connected', null)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '邮箱连接失败')
  } finally {
    connecting.value = false
  }
}
</script>

<template>
  <div class="imap-form">
    <div class="preset-row" role="group" aria-label="邮箱连接预设">
      <button
        type="button"
        class="preset-pill"
        :class="{ active: preset === 'QQ' }"
        :disabled="busy || connecting"
        @click="applyPreset('QQ')"
      >QQ 邮箱（预设）</button>
      <button
        type="button"
        class="preset-pill"
        :class="{ active: preset === 'CUSTOM' }"
        :disabled="busy || connecting"
        @click="applyPreset('CUSTOM')"
      >自定义 IMAP / SMTP</button>
    </div>

    <div class="form-grid">
      <label>
        <span>邮箱地址</span>
        <input
          v-model.trim="form.email"
          type="email"
          maxlength="128"
          autocomplete="email"
          placeholder="例如 you@example.com"
          :disabled="busy || connecting"
          required
        />
      </label>
      <label>
        <span>{{ preset === 'QQ' ? '邮箱授权码' : 'IMAP / SMTP 密码或授权码' }}</span>
        <input
          v-model="form.secret"
          type="password"
          maxlength="512"
          autocomplete="off"
          placeholder="QQ 邮箱请在设置中获取 16 位授权码"
          :disabled="busy || connecting"
          required
        />
      </label>
      <label>
        <span>发件显示名称（可选）</span>
        <input
          v-model.trim="form.displayName"
          type="text"
          maxlength="64"
          :disabled="busy || connecting"
          placeholder="默认使用邮箱地址"
        />
      </label>
    </div>

    <button
      type="button"
      class="advanced-toggle"
      :disabled="busy || connecting"
      @click="showAdvanced = !showAdvanced"
    >
      {{ showAdvanced ? '收起服务器参数' : '服务器参数' }}（{{ serverSummary }}）
    </button>

    <div v-if="showAdvanced || isCustom" class="advanced-grid">
      <label>
        <span>IMAP 主机</span>
        <input v-model.trim="form.imapHost" type="text" placeholder="imap.example.com" :disabled="busy || connecting" />
      </label>
      <label>
        <span>IMAP 端口 / 加密</span>
        <div class="port-row">
          <input v-model.number="form.imapPort" type="number" min="1" max="65535" :disabled="busy || connecting" />
          <select v-model="form.imapSecurity" :disabled="busy || connecting">
            <option value="SSL">SSL/TLS</option>
            <option value="STARTTLS">STARTTLS</option>
            <option value="NONE">无加密</option>
          </select>
        </div>
      </label>
      <label>
        <span>SMTP 主机</span>
        <input v-model.trim="form.smtpHost" type="text" placeholder="smtp.example.com" :disabled="busy || connecting" />
      </label>
      <label>
        <span>SMTP 端口 / 加密</span>
        <div class="port-row">
          <input v-model.number="form.smtpPort" type="number" min="1" max="65535" :disabled="busy || connecting" />
          <select v-model="form.smtpSecurity" :disabled="busy || connecting">
            <option value="SSL">SSL/TLS</option>
            <option value="STARTTLS">STARTTLS</option>
            <option value="NONE">无加密</option>
          </select>
        </div>
      </label>
    </div>

    <div v-if="testResult" class="test-result" :class="testResult.ok ? 'ok' : 'error'" role="status">
      <div><strong>IMAP</strong> {{ testResult.imapOk ? '✓' : '✕' }} {{ testResult.imapMessage }}</div>
      <div><strong>SMTP</strong> {{ testResult.smtpOk ? '✓' : '✕' }} {{ testResult.smtpMessage }}</div>
      <div v-if="testResult.discoveredFolders?.length" class="folder-list">
        发现文件夹：{{ testResult.discoveredFolders.join('、') }}
      </div>
    </div>

    <div class="form-actions">
      <button type="button" class="secondary" :disabled="busy || connecting || testing" @click="handleTest">
        {{ testing ? '验证中…' : '测试连接' }}
      </button>
      <button type="button" class="primary" :disabled="busy || connecting || testing" @click="handleConnect">
        {{ connecting ? '连接并同步中…' : '连接并同步' }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.imap-form { display: grid; gap: 12px; }
.preset-row { display: flex; flex-wrap: wrap; gap: 8px; }
.preset-pill {
  border: 1px solid #cbd5e1;
  background: #f8fafc;
  color: #475569;
  border-radius: 999px;
  padding: 5px 12px;
  font-size: 12px;
  cursor: pointer;
}
.preset-pill.active {
  border-color: #4f46e5;
  background: #eef2ff;
  color: #4338ca;
  font-weight: 600;
}
.preset-pill:disabled { opacity: 0.6; cursor: default; }
.form-grid { display: grid; gap: 10px; }
.form-grid label, .advanced-grid label { display: grid; gap: 4px; font-size: 12px; color: #475569; }
.form-grid input, .advanced-grid input, .advanced-grid select {
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
  box-sizing: border-box;
  width: 100%;
}
.advanced-toggle {
  justify-self: start;
  border: 0;
  background: transparent;
  color: #64748b;
  font-size: 12px;
  cursor: pointer;
  padding: 0;
}
.advanced-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
  padding: 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
}
.port-row { display: flex; gap: 6px; }
.port-row input { width: 84px; flex-shrink: 0; }
.test-result {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.5;
}
.test-result.ok { background: #ecfdf5; color: #047857; }
.test-result.error { background: #fef2f2; color: #b91c1c; }
.folder-list { color: #475569; }
.form-actions { display: flex; gap: 8px; }
.form-actions button {
  border-radius: 8px;
  min-height: 36px;
  padding: 0 14px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.form-actions .secondary { border: 1px solid #4f46e5; background: #fff; color: #4338ca; }
.form-actions .primary { border: 0; background: #4f46e5; color: #fff; flex: 1; }
.form-actions button:disabled { opacity: 0.55; cursor: not-allowed; }
</style>
