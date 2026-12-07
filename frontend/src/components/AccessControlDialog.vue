<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, ref, watch } from 'vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'
import type {
  MailApiKey,
  SendApproval,
  SendApprovalStatus,
  SendPolicy
} from '../types/mail'

const props = withDefaults(defineProps<{
  modelValue: boolean
  initialAccountId?: number
  initialTab?: 'keys' | 'approvals'
}>(), {
  initialAccountId: undefined,
  initialTab: 'keys'
})

const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const mailStore = useMailStore()
const adminStore = useMailboxAdminStore()

const activeTab = ref<'keys' | 'approvals'>('keys')
const selectedAccountId = ref<number | undefined>(undefined)
const keyName = ref('')
const readEnabled = ref(true)
const sendPolicy = ref<SendPolicy>('APPROVAL')
const issuing = ref(false)
const revokingKeyId = ref<number | null>(null)
const expandedApprovalId = ref<number | null>(null)
const rejectReasons = ref<Record<number, string>>({})
const rejectingApprovalId = ref<number | null>(null)

const accounts = computed(() => mailStore.mailAccounts)
const selectedAccount = computed(() =>
  accounts.value.find(account => account.id === selectedAccountId.value) || null)
const selectedKeys = computed(() =>
  selectedAccountId.value === undefined ? [] : adminStore.keysForAccount(selectedAccountId.value))
const activeKeys = computed(() => selectedKeys.value.filter(key => key.status === 'ACTIVE'))
const revokedKeys = computed(() => selectedKeys.value.filter(key => key.status !== 'ACTIVE'))
const pendingCount = computed(() => adminStore.pendingApprovalCount)
const canIssue = computed(() =>
  Boolean(selectedAccount.value && keyName.value.trim() && !issuing.value))

const statusLabels: Record<SendApprovalStatus, string> = {
  PENDING: '待审批',
  APPROVED: '已批准',
  REJECTED: '已拒绝',
  EXECUTING: '正在发送',
  SENT: '已发送',
  FAILED: '发送失败',
  CANCELLED: '已取消'
}

const sendPolicyLabels: Record<SendPolicy, string> = {
  DISABLED: '禁止发信',
  APPROVAL: '逐封审批',
  ALLOWED: '允许直接发信'
}

const providerLabel = (provider: string) => ({
  GMAIL: 'Gmail',
  QQ: 'QQ 邮箱',
  PROJECT: '项目邮箱',
  IMAP_SMTP: 'IMAP / SMTP'
} as Record<string, string>)[provider] || provider

const formatTime = (value?: string | null) =>
  value ? new Date(value).toLocaleString() : '—'

const loadKeys = async () => {
  if (selectedAccountId.value === undefined) return
  try {
    await adminStore.loadApiKeys(selectedAccountId.value)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法读取 API Key')
  }
}

const loadApprovals = async (status: SendApprovalStatus | 'ALL' = adminStore.approvalStatusFilter) => {
  try {
    await adminStore.loadApprovals(status)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法读取发信审批')
  }
}

watch(() => props.modelValue, open => {
  if (!open) return
  activeTab.value = props.initialTab
  const preferred = props.initialAccountId
  selectedAccountId.value = preferred !== undefined && accounts.value.some(account => account.id === preferred)
    ? preferred
    : accounts.value[0]?.id
  revokingKeyId.value = null
  expandedApprovalId.value = null
  adminStore.clearLastIssuedKey()
  if (activeTab.value === 'keys') void loadKeys()
  void loadApprovals('PENDING')
}, { immediate: true })

watch(selectedAccountId, () => {
  adminStore.clearLastIssuedKey()
  if (activeTab.value === 'keys') void loadKeys()
})

watch(activeTab, tab => {
  if (tab === 'keys') void loadKeys()
  else void loadApprovals()
})

const switchToApprovals = () => {
  activeTab.value = 'approvals'
}

const issueKey = async () => {
  if (selectedAccountId.value === undefined) {
    ElMessage.warning('请先选择邮箱')
    return
  }
  if (!keyName.value.trim()) {
    ElMessage.warning('请填写 Key 名称，便于区分不同 Agent')
    return
  }
  issuing.value = true
  try {
    await adminStore.issueApiKey(selectedAccountId.value, {
      name: keyName.value.trim(),
      readEnabled: readEnabled.value,
      sendPolicy: sendPolicy.value
    })
    keyName.value = ''
    readEnabled.value = true
    sendPolicy.value = 'APPROVAL'
    ElMessage.success('API Key 已签发，请立即复制并妥善保存')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '签发 API Key 失败')
  } finally {
    issuing.value = false
  }
}

const copyIssuedKey = async () => {
  const value = adminStore.lastIssuedKey?.plaintextKey
  if (!value) return
  try {
    await navigator.clipboard.writeText(value)
    ElMessage.success('已复制完整 Key')
  } catch {
    ElMessage.info('无法自动复制，请手动选择完整 Key')
  }
}

const confirmRevoke = async (key: MailApiKey) => {
  revokingKeyId.value = key.id
}

const cancelRevoke = () => {
  revokingKeyId.value = null
}

const revokeKey = async (key: MailApiKey) => {
  if (selectedAccountId.value === undefined) return
  try {
    await adminStore.revokeApiKey(selectedAccountId.value, key.id)
    ElMessage.success(`已撤销 ${key.name}`)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '撤销 API Key 失败')
  } finally {
    revokingKeyId.value = null
  }
}

const approvalStatusLabel = (status: SendApprovalStatus) => statusLabels[status] || status

const toggleApprovalDetail = (approval: SendApproval) => {
  expandedApprovalId.value = expandedApprovalId.value === approval.id ? null : approval.id
}

const approveApproval = async (approval: SendApproval) => {
  try {
    const updated = await adminStore.approve(approval.id)
    if (updated.status === 'SENT') ElMessage.success('已批准并发送')
    else if (updated.status === 'FAILED') ElMessage.warning('已批准，但发送失败，请查看执行结果')
    else ElMessage.success('已批准')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '批准发信失败')
  }
}

const rejectApproval = async (approval: SendApproval) => {
  rejectingApprovalId.value = approval.id
  try {
    const reason = (rejectReasons.value[approval.id] || '').trim()
    const updated = await adminStore.reject(approval.id, reason ? { reason } : {})
    if (updated.status === 'REJECTED') ElMessage.success('已拒绝该发信请求')
    else ElMessage.success('已处理该发信请求')
    delete rejectReasons.value[approval.id]
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '拒绝发信失败')
  } finally {
    rejectingApprovalId.value = null
  }
}

const refreshApprovals = () => {
  void loadApprovals()
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="Key 与发信审批"
    width="min(820px, 96vw)"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="tab-bar" role="tablist" aria-label="权限页面">
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'keys'"
        :class="{ active: activeTab === 'keys' }"
        @click="activeTab = 'keys'"
      >API Key</button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'approvals'"
        :class="{ active: activeTab === 'approvals' }"
        @click="switchToApprovals"
      >
        发信审批
        <span v-if="pendingCount > 0" class="count-badge">{{ pendingCount }}</span>
      </button>
    </div>

    <p v-if="accounts.length === 0" class="empty-hint">
      还没有可用邮箱。请先在「邮箱账号」连接外部邮箱或创建一个原生邮箱。
    </p>

    <template v-else-if="activeTab === 'keys'">
      <section class="key-section">
        <label class="account-picker">
          <span>选择邮箱</span>
          <select v-model="selectedAccountId" aria-label="选择要管理 Key 的邮箱">
            <option v-for="account in accounts" :key="account.id" :value="account.id">
              {{ account.email }}（{{ providerLabel(account.provider) }}）
            </option>
          </select>
        </label>
        <p v-if="selectedAccount && !selectedAccount.connected && !selectedAccount.isNative" class="warning-text">
          该邮箱当前未连接，已签发的 Key 仍会保留，但在重新连接前无法读取或发信。
        </p>

        <div class="issue-card">
          <h3>签发新 Key</h3>
          <p class="hint">每把 Key 只属于当前邮箱，可独立设置读取权限和发信规则。完整 Key 只在签发时显示一次。</p>
          <div class="key-form">
            <label>
              <span>Key 名称</span>
              <input v-model.trim="keyName" maxlength="64" placeholder="例如 review-agent" :disabled="issuing" />
            </label>
            <label class="checkbox-label">
              <input v-model="readEnabled" type="checkbox" :disabled="issuing" />
              <span>允许读取邮箱</span>
            </label>
            <fieldset class="send-policy" :disabled="issuing">
              <legend>发信权限</legend>
              <label><input v-model="sendPolicy" type="radio" value="DISABLED" /> 禁止发信</label>
              <label><input v-model="sendPolicy" type="radio" value="APPROVAL" /> 逐封审批</label>
              <label><input v-model="sendPolicy" type="radio" value="ALLOWED" /> 允许直接发信</label>
            </fieldset>
            <button type="button" class="primary-btn" :disabled="!canIssue" @click="issueKey">
              {{ issuing ? '签发中…' : '签发 Key' }}
            </button>
          </div>
        </div>

        <div v-if="adminStore.lastIssuedKey" class="new-key-panel" role="status">
          <div class="new-key-head">
            <strong>新 Key 已创建：{{ adminStore.lastIssuedKey.key.name }}</strong>
            <button type="button" class="link-btn" @click="adminStore.clearLastIssuedKey()">关闭</button>
          </div>
          <p>这是完整 Key，关闭后无法再次查看。请复制到 Agent 的安全配置中。</p>
          <div class="plain-key-row">
            <code class="plain-key">{{ adminStore.lastIssuedKey.plaintextKey }}</code>
            <button type="button" class="secondary-btn" @click="copyIssuedKey">复制</button>
          </div>
        </div>

        <div class="key-list">
          <div class="list-head">
            <h3>该邮箱的 Key（{{ activeKeys.length }} 把有效）</h3>
            <button type="button" class="link-btn" :disabled="adminStore.keysLoading" @click="loadKeys">
              {{ adminStore.keysLoading ? '读取中…' : '刷新' }}
            </button>
          </div>
          <p v-if="adminStore.keysError" class="error-text">{{ adminStore.keysError }}</p>
          <p v-else-if="activeKeys.length === 0" class="empty-hint">该邮箱还没有有效的 Key。</p>
          <ul v-else class="key-rows">
            <li v-for="key in activeKeys" :key="key.id" class="key-row">
              <div class="key-main">
                <strong>{{ key.name }}</strong>
                <code>{{ key.keyPrefix }}…</code>
                <span class="tag">{{ key.readEnabled ? '可读取' : '禁止读取' }}</span>
                <span class="tag" :class="`policy-${key.sendPolicy.toLowerCase()}`">{{ sendPolicyLabels[key.sendPolicy] }}</span>
                <small>签发于 {{ formatTime(key.createdAt) }} · 最近使用 {{ formatTime(key.lastUsedAt) }}</small>
              </div>
              <div class="key-actions">
                <template v-if="revokingKeyId === key.id">
                  <span class="confirm-text">撤销后立即失效</span>
                  <button type="button" class="danger-btn" @click="revokeKey(key)">确认撤销</button>
                  <button type="button" class="link-btn" @click="cancelRevoke">取消</button>
                </template>
                <button v-else type="button" class="secondary-btn" @click="confirmRevoke(key)">撤销</button>
              </div>
            </li>
          </ul>
          <details v-if="revokedKeys.length" class="revoked-group">
            <summary>已撤销的 Key（{{ revokedKeys.length }}）</summary>
            <ul class="key-rows">
              <li v-for="key in revokedKeys" :key="key.id" class="key-row revoked">
                <div class="key-main">
                  <strong>{{ key.name }}</strong>
                  <code>{{ key.keyPrefix }}…</code>
                  <small>撤销于 {{ formatTime(key.revokedAt) }}</small>
                </div>
              </li>
            </ul>
          </details>
        </div>
      </section>
    </template>

    <template v-else>
      <section class="approval-section">
        <div class="approval-toolbar">
          <label>
            <span>状态</span>
            <select v-model="adminStore.approvalStatusFilter" @change="refreshApprovals">
              <option value="PENDING">待审批</option>
              <option value="ALL">全部</option>
              <option value="SENT">已发送</option>
              <option value="REJECTED">已拒绝</option>
              <option value="FAILED">发送失败</option>
              <option value="CANCELLED">已取消</option>
            </select>
          </label>
          <button type="button" class="secondary-btn" :disabled="adminStore.approvalsLoading" @click="refreshApprovals">
            {{ adminStore.approvalsLoading ? '读取中…' : '刷新' }}
          </button>
        </div>
        <p class="hint">审批对象是 Agent 通过某把 Key 请求发送的一封具体邮件；批准后由服务端按 Key 的权限执行。</p>
        <p v-if="adminStore.approvalsError" class="error-text">{{ adminStore.approvalsError }}</p>
        <p v-else-if="adminStore.approvals.length === 0" class="empty-hint">
          当前筛选条件下没有发信请求。
        </p>
        <ul v-else class="approval-list">
          <li v-for="approval in adminStore.approvals" :key="approval.id" class="approval-card">
            <div class="approval-head">
              <div class="approval-title">
                <span class="status-chip" :class="`status-${approval.status.toLowerCase()}`">
                  {{ approvalStatusLabel(approval.status) }}
                </span>
                <strong>{{ approval.subject || '（无主题）' }}</strong>
              </div>
              <button type="button" class="link-btn" @click="toggleApprovalDetail(approval)">
                {{ expandedApprovalId === approval.id ? '收起' : '查看详情' }}
              </button>
            </div>
            <div class="approval-meta">
              <span>发件邮箱：{{ approval.accountEmail }}</span>
              <span>收件人：{{ approval.to.join('、') || '—' }}</span>
              <span v-if="approval.apiKeyName">请求 Key：{{ approval.apiKeyName }}</span>
              <span>请求时间：{{ formatTime(approval.requestedAt) }}</span>
              <span v-if="approval.decidedAt">处理时间：{{ formatTime(approval.decidedAt) }}</span>
            </div>

            <div v-if="expandedApprovalId === approval.id" class="approval-detail">
              <p v-if="approval.cc?.length">抄送：{{ approval.cc.join('、') }}</p>
              <p v-if="approval.bcc?.length">密送：{{ approval.bcc.join('、') }}</p>
              <pre class="mail-body">{{ approval.contentText || '（正文为空）' }}</pre>
              <div v-if="approval.attachments?.length" class="attachment-list">
                <span>附件 {{ approval.attachments.length }} 个：</span>
                <code v-for="attachment in approval.attachments" :key="attachment.id">
                  {{ attachment.fileName }}（{{ Math.max(1, Math.round(attachment.fileSize / 1024)) }} KB）
                </code>
              </div>
              <p v-if="approval.executionStatus" class="execution-line">
                执行状态：{{ approval.executionStatus }}
                <span v-if="approval.executionError" class="error-text">{{ approval.executionError }}</span>
              </p>
            </div>
            <p v-if="approval.rejectionReason" class="rejection-line">拒绝原因：{{ approval.rejectionReason }}</p>

            <div v-if="approval.status === 'PENDING'" class="approval-actions">
              <button
                type="button"
                class="primary-btn"
                :disabled="adminStore.decidingApprovalId === approval.id"
                @click="approveApproval(approval)"
              >{{ adminStore.decidingApprovalId === approval.id ? '处理中…' : '批准并发送' }}</button>
              <input
                v-model="rejectReasons[approval.id]"
                class="reject-reason"
                maxlength="200"
                placeholder="拒绝原因（可选）"
              />
              <button
                type="button"
                class="danger-btn"
                :disabled="adminStore.decidingApprovalId === approval.id"
                @click="rejectApproval(approval)"
              >{{ rejectingApprovalId === approval.id ? '处理中…' : '拒绝' }}</button>
            </div>
          </li>
        </ul>
      </section>
    </template>
  </el-dialog>
</template>

<style scoped>
.tab-bar { display: flex; gap: 8px; border-bottom: 1px solid #e5e7eb; margin-bottom: 16px; }
.tab-bar button {
  border: 0;
  background: transparent;
  padding: 8px 12px;
  font-size: 14px;
  color: #64748b;
  cursor: pointer;
  border-bottom: 2px solid transparent;
}
.tab-bar button.active { color: #4338ca; border-bottom-color: #4f46e5; font-weight: 600; }
.count-badge {
  margin-left: 4px;
  padding: 0 6px;
  border-radius: 999px;
  background: #dc2626;
  color: #fff;
  font-size: 11px;
}
.empty-hint { color: #64748b; font-size: 13px; }
.hint { color: #64748b; font-size: 12px; line-height: 1.6; margin: 0 0 10px; }
.warning-text { color: #b45309; font-size: 12px; }
.error-text { color: #b91c1c; font-size: 12px; }
.account-picker { display: grid; gap: 4px; font-size: 12px; color: #475569; margin-bottom: 12px; }
.account-picker select, .approval-toolbar select {
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
  background: #fff;
}
.issue-card { border: 1px solid #e2e8f0; border-radius: 10px; padding: 14px; background: #f8fafc; }
.issue-card h3 { margin: 0 0 4px; font-size: 14px; color: #111827; }
.key-form { display: grid; gap: 10px; }
.key-form label { display: grid; gap: 4px; font-size: 12px; color: #475569; }
.key-form input[type="text"], .key-form input:not([type]) {
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
}
.checkbox-label { display: flex !important; grid-auto-flow: column; justify-content: start; align-items: center; gap: 6px; }
.send-policy { border: 0; display: flex; flex-wrap: wrap; gap: 12px; padding: 0; }
.send-policy legend { font-size: 12px; color: #475569; margin-bottom: 4px; }
.send-policy label { display: inline-flex; align-items: center; gap: 4px; }
.primary-btn, .secondary-btn, .danger-btn {
  border-radius: 8px;
  min-height: 34px;
  padding: 0 12px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.primary-btn { border: 0; background: #4f46e5; color: #fff; justify-self: start; }
.secondary-btn { border: 1px solid #cbd5e1; background: #fff; color: #334155; }
.danger-btn { border: 1px solid #fecaca; background: #fef2f2; color: #b91c1c; }
.primary-btn:disabled, .secondary-btn:disabled, .danger-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.new-key-panel { border: 1px solid #a7f3d0; background: #ecfdf5; border-radius: 10px; padding: 12px; margin-top: 12px; }
.new-key-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.new-key-panel p { margin: 6px 0; font-size: 12px; color: #047857; }
.plain-key-row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.plain-key {
  flex: 1;
  min-width: 220px;
  padding: 8px 10px;
  border-radius: 6px;
  background: #fff;
  border: 1px solid #a7f3d0;
  font-size: 12px;
  overflow-wrap: anywhere;
}
.key-list { margin-top: 18px; }
.list-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.list-head h3 { margin: 0; font-size: 14px; color: #111827; }
.link-btn { border: 0; background: transparent; color: #4338ca; font-size: 12px; cursor: pointer; padding: 0; }
.key-rows { list-style: none; margin: 10px 0 0; padding: 0; display: grid; gap: 8px; }
.key-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 10px 12px;
}
.key-row.revoked { opacity: 0.65; }
.key-main { display: grid; gap: 3px; min-width: 0; }
.key-main code { font-size: 11px; color: #64748b; }
.key-main small { font-size: 11px; color: #94a3b8; }
.key-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.confirm-text { font-size: 11px; color: #b91c1c; }
.tag {
  display: inline-block;
  margin-right: 4px;
  padding: 0 6px;
  border-radius: 4px;
  background: #eef2ff;
  color: #4338ca;
  font-size: 11px;
}
.tag.policy-disabled { background: #fef2f2; color: #b91c1c; }
.tag.policy-allowed { background: #ecfdf5; color: #047857; }
.revoked-group { margin-top: 12px; font-size: 12px; color: #64748b; }
.revoked-group summary { cursor: pointer; }
.approval-toolbar { display: flex; align-items: end; gap: 10px; margin-bottom: 8px; }
.approval-toolbar label { display: grid; gap: 4px; font-size: 12px; color: #475569; }
.approval-list { list-style: none; margin: 12px 0 0; padding: 0; display: grid; gap: 10px; }
.approval-card { border: 1px solid #e2e8f0; border-radius: 10px; padding: 12px; }
.approval-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.approval-title { display: flex; align-items: center; gap: 8px; min-width: 0; }
.status-chip { padding: 1px 8px; border-radius: 999px; font-size: 11px; background: #f3f4f6; color: #4b5563; flex-shrink: 0; }
.status-chip.status-pending { background: #fef3c7; color: #b45309; }
.status-chip.status-sent, .status-chip.status-approved { background: #ecfdf5; color: #047857; }
.status-chip.status-rejected, .status-chip.status-failed { background: #fef2f2; color: #b91c1c; }
.status-chip.status-executing { background: #eef2ff; color: #4338ca; }
.approval-meta { display: flex; flex-wrap: wrap; gap: 4px 14px; margin-top: 6px; font-size: 12px; color: #64748b; }
.approval-detail { margin-top: 10px; padding-top: 10px; border-top: 1px dashed #e2e8f0; font-size: 12px; color: #475569; }
.approval-detail p { margin: 4px 0; }
.mail-body {
  max-height: 220px;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 10px;
  font-family: inherit;
  font-size: 12px;
}
.attachment-list { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.attachment-list code { background: #f1f5f9; border-radius: 4px; padding: 2px 6px; font-size: 11px; }
.execution-line { color: #475569; }
.rejection-line { color: #b91c1c; }
.approval-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 10px; }
.reject-reason { border: 1px solid #cbd5e1; border-radius: 6px; min-height: 34px; padding: 4px 8px; font: inherit; flex: 1; min-width: 140px; }
</style>
