<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { CircleCheck, CircleX } from 'lucide-vue-next'
import { computed, reactive, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import type {
  ConnectMailAccountPayload,
  ImapSecurity,
  ImapSmtpTestPayload,
  ImapSmtpTestResponse,
  MailAccount
} from '../types/mail'

const props = withDefaults(defineProps<{ busy?: boolean; initialAccount?: MailAccount | null }>(), {
  busy: false,
  initialAccount: null
})
const emit = defineEmits<{
  connected: [accountId: number]
  busyChange: [busy: boolean]
}>()

type Preset = 'QQ' | 'CUSTOM' | 'PROJECT'

const QQ_IMAP_HOST = 'imap.qq.com'
const QQ_IMAP_PORT = 993
const QQ_SMTP_HOST = 'smtp.qq.com'
const QQ_SMTP_PORT = 465
const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

const preset = ref<Preset>('QQ')
const presetTouched = ref(false)
const testing = ref(false)
const connecting = ref(false)
const testResult = ref<ImapSmtpTestResponse | null>(null)

const form = reactive({
  email: '',
  secret: '',
  imapHost: QQ_IMAP_HOST,
  imapPort: QQ_IMAP_PORT,
  imapSecurity: 'SSL' as ImapSecurity,
  smtpHost: QQ_SMTP_HOST,
  smtpPort: QQ_SMTP_PORT,
  smtpSecurity: 'SSL' as ImapSecurity
})

const isCustom = computed(() => preset.value === 'CUSTOM')
const isProject = computed(() => preset.value === 'PROJECT')
const isBusy = computed(() => props.busy || testing.value || connecting.value)

const applyPreset = (target: Preset, manual: boolean) => {
  preset.value = target
  testResult.value = null
  if (manual) presetTouched.value = true
  if (target === 'QQ') {
    form.imapHost = QQ_IMAP_HOST
    form.imapPort = QQ_IMAP_PORT
    form.imapSecurity = 'SSL'
    form.smtpHost = QQ_SMTP_HOST
    form.smtpPort = QQ_SMTP_PORT
    form.smtpSecurity = 'SSL'
  } else if (target === 'CUSTOM') {
    if (form.imapHost === QQ_IMAP_HOST) form.imapHost = ''
    if (form.smtpHost === QQ_SMTP_HOST) form.smtpHost = ''
  }
}

const resetFromAccount = (account: MailAccount | null) => {
  form.email = account?.email || ''
  form.secret = ''
  testResult.value = null
  presetTouched.value = Boolean(account)
  if (account?.provider === 'PROJECT') {
    applyPreset('PROJECT', false)
  } else if (account?.provider === 'CUSTOM') {
    applyPreset('CUSTOM', false)
    form.imapHost = account.imapHost || ''
    form.imapPort = account.imapPort || 993
    form.imapSecurity = (account.imapSecurity as ImapSecurity) || 'SSL'
    form.smtpHost = account.smtpHost || ''
    form.smtpPort = account.smtpPort || 465
    form.smtpSecurity = (account.smtpSecurity as ImapSecurity) || 'SSL'
  } else {
    applyPreset('QQ', false)
  }
}

resetFromAccount(props.initialAccount)

watch(() => props.initialAccount?.id, () => resetFromAccount(props.initialAccount))

watch(() => form.email, value => {
  if (presetTouched.value) return
  const normalized = value.trim().toLowerCase()
  if (!normalized.includes('@')) return
  if (normalized.endsWith('@qq.com') || normalized.endsWith('@foxmail.com')) {
    applyPreset('QQ', false)
  } else {
    applyPreset('CUSTOM', false)
  }
})

watch(form, () => {
  if (testResult.value) testResult.value = null
}, { deep: true })

const validate = (): boolean => {
  const email = form.email.trim()
  if (!EMAIL_PATTERN.test(email)) {
    ElMessage.warning('请填写有效的邮箱地址')
    return false
  }
  if (!form.secret.trim()) {
    ElMessage.warning('请填写邮箱授权码或密码')
    return false
  }
  if (isCustom.value) {
    if (!form.imapHost.trim() || !form.smtpHost.trim()) {
      ElMessage.warning('自定义连接需要填写 IMAP 与 SMTP 主机')
      return false
    }
    for (const [label, port] of [['IMAP', form.imapPort], ['SMTP', form.smtpPort]] as const) {
      if (!Number.isInteger(port) || port < 1 || port > 65535) {
        ElMessage.warning(`${label} 端口必须是 1-65535 的整数`)
        return false
      }
    }
  }
  return true
}

const buildPayload = (): ConnectMailAccountPayload => {
  const provider = preset.value === 'QQ' ? 'QQ' : preset.value === 'PROJECT' ? 'PROJECT' : 'CUSTOM'
  if (isProject.value) {
    return { provider, email: form.email.trim(), secret: form.secret, preset: 'PROJECT' }
  }
  return {
    provider,
    email: form.email.trim(),
    secret: form.secret,
    preset: isCustom.value ? 'CUSTOM' : 'QQ',
    imapHost: form.imapHost.trim() || undefined,
    imapPort: form.imapPort || undefined,
    imapSecurity: form.imapSecurity,
    smtpHost: form.smtpHost.trim() || undefined,
    smtpPort: form.smtpPort || undefined,
    smtpSecurity: form.smtpSecurity
  }
}

const handleTest = async () => {
  if (!validate()) return
  const snapshot = JSON.stringify(buildPayload())
  testing.value = true
  emit('busyChange', true)
  testResult.value = null
  try {
    const result = await apiClient.testImapSmtpConnection(buildPayload() as ImapSmtpTestPayload)
    if (snapshot !== JSON.stringify(buildPayload())) {
      ElMessage.warning('配置已变化，请重新测试连接')
      return
    }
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
    emit('busyChange', false)
  }
}

const handleConnect = async () => {
  if (!validate()) return
  connecting.value = true
  emit('busyChange', true)
  try {
    const { id } = await apiClient.connectMailAccount(buildPayload())
    form.secret = ''
    testResult.value = null
    ElMessage.success(isProject.value ? '邮箱已连接' : '邮箱已连接，正在同步邮件')
    emit('connected', id)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '邮箱连接失败')
  } finally {
    connecting.value = false
    emit('busyChange', false)
  }
}
</script>

<template>
  <div class="imap-form">
    <div class="preset-row" role="group" aria-label="邮箱连接方式">
      <button
        type="button"
        class="preset-pill"
        :class="{ active: preset === 'QQ' }"
        :disabled="isBusy"
        @click="applyPreset('QQ', true)"
      >QQ 邮箱（预设）</button>
      <button
        type="button"
        class="preset-pill"
        :class="{ active: preset === 'CUSTOM' }"
        :disabled="isBusy"
        @click="applyPreset('CUSTOM', true)"
      >自定义 IMAP / SMTP</button>
      <button
        type="button"
        class="preset-pill"
        :class="{ active: preset === 'PROJECT' }"
        :disabled="isBusy"
        @click="applyPreset('PROJECT', true)"
      >项目邮箱（旧连接）</button>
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
          :disabled="isBusy"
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
          :disabled="isBusy"
          required
        />
      </label>
    </div>

    <p v-if="preset === 'QQ'" class="server-note">
      服务器参数：{{ QQ_IMAP_HOST }}:{{ QQ_IMAP_PORT }} / {{ QQ_SMTP_HOST }}:{{ QQ_SMTP_PORT }}（QQ 预设，不可编辑）
    </p>
    <p v-else-if="isProject" class="server-note">
      项目邮箱沿用部署配置中的邮件服务器，只需提供地址和凭据。
    </p>
    <div v-else class="advanced-grid">
      <label>
        <span>IMAP 主机</span>
        <input v-model.trim="form.imapHost" type="text" placeholder="imap.example.com" :disabled="isBusy" />
      </label>
      <label>
        <span>IMAP 端口 / 加密</span>
        <div class="port-row">
          <input v-model.number="form.imapPort" type="number" min="1" max="65535" :disabled="isBusy" />
          <select v-model="form.imapSecurity" :disabled="isBusy">
            <option value="SSL">SSL/TLS</option>
            <option value="STARTTLS">STARTTLS</option>
            <option value="NONE">无加密</option>
          </select>
        </div>
      </label>
      <label>
        <span>SMTP 主机</span>
        <input v-model.trim="form.smtpHost" type="text" placeholder="smtp.example.com" :disabled="isBusy" />
      </label>
      <label>
        <span>SMTP 端口 / 加密</span>
        <div class="port-row">
          <input v-model.number="form.smtpPort" type="number" min="1" max="65535" :disabled="isBusy" />
          <select v-model="form.smtpSecurity" :disabled="isBusy">
            <option value="SSL">SSL/TLS</option>
            <option value="STARTTLS">STARTTLS</option>
            <option value="NONE">无加密</option>
          </select>
        </div>
      </label>
    </div>

    <div v-if="testResult" class="test-result" :class="testResult.ok ? 'ok' : 'error'" role="status">
      <div class="test-line">
        <strong>IMAP</strong>
        <CircleCheck v-if="testResult.imapOk" :size="13" :stroke-width="1.5" aria-label="通过" />
        <CircleX v-else :size="13" :stroke-width="1.5" aria-label="失败" />
        {{ testResult.imapMessage }}
      </div>
      <div class="test-line">
        <strong>SMTP</strong>
        <CircleCheck v-if="testResult.smtpOk" :size="13" :stroke-width="1.5" aria-label="通过" />
        <CircleX v-else :size="13" :stroke-width="1.5" aria-label="失败" />
        {{ testResult.smtpMessage }}
      </div>
      <div v-if="testResult.folders?.length" class="folder-list">
        发现文件夹：{{ testResult.folders.map(folder => folder.remoteName).join('、') }}
      </div>
    </div>

    <div class="form-actions">
      <button v-if="!isProject" type="button" class="secondary" :disabled="isBusy" @click="handleTest">
        {{ testing ? '验证中…' : '测试连接' }}
      </button>
      <button type="button" class="primary" :disabled="isBusy" @click="handleConnect">
        {{ connecting ? (isProject ? '连接中…' : '连接并同步中…') : (isProject ? '连接邮箱' : '连接并同步') }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.imap-form { display: grid; gap: 12px; }
.preset-row { display: flex; flex-wrap: wrap; gap: 8px; }
.preset-pill {
  border: 1px solid var(--border-strong);
  background: var(--bg-panel);
  color: var(--text-secondary);
  border-radius: var(--radius-xs);
  padding: 5px 12px;
  font-size: 12px;
  cursor: pointer;
}
.preset-pill.active {
  border-color: var(--text-primary);
  background: var(--accent-soft);
  color: var(--text-primary);
  font-weight: 600;
}
.preset-pill:disabled { opacity: 0.6; cursor: default; }
.form-grid { display: grid; gap: 10px; }
.form-grid label, .advanced-grid label { display: grid; gap: 4px; font-size: 12px; color: var(--text-secondary); }
.form-grid input, .advanced-grid input, .advanced-grid select {
  border: 1px solid var(--border-strong);
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
  box-sizing: border-box;
  width: 100%;
}
.server-note { margin: 0; color: var(--text-secondary); font-size: 12px; line-height: 1.5; }
.advanced-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg-panel);
}
.port-row { display: flex; gap: 6px; }
.port-row input { width: 84px; flex-shrink: 0; }
.test-line {
  display: flex;
  align-items: center;
  gap: 4px;
}

.test-result {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.5;
}
.test-result.ok { background: var(--success-soft); color: var(--success-strong); }
.test-result.error { background: var(--danger-soft); color: var(--danger); }
.folder-list { color: var(--text-secondary); }
.form-actions { display: flex; gap: 8px; }
.form-actions button {
  border-radius: 8px;
  min-height: 36px;
  padding: 0 14px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.form-actions .secondary { border: 1px solid var(--text-primary); background: var(--bg-surface); color: var(--text-primary); }
.form-actions .primary { border: 0; background: var(--text-primary); color: var(--bg-surface); flex: 1; }
.form-actions button:disabled { opacity: 0.55; cursor: not-allowed; }
</style>
