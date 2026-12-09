<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, onBeforeUnmount, ref, resolveComponent, watch } from 'vue'
import * as apiClient from '../api/client'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'
import type {
  BotSummary,
  MailApiKey,
  SendApproval,
  SendApprovalStatus,
  SendPolicy
} from '../types/mail'

const props = withDefaults(defineProps<{
  modelValue: boolean
  embedded?: boolean
  initialAccountId?: number
  initialTab?: 'keys' | 'approvals'
}>(), {
  initialAccountId: undefined,
  initialTab: 'keys'
})

const dialog = resolveComponent('el-dialog')
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const mailStore = useMailStore()
const adminStore = useMailboxAdminStore()

onBeforeUnmount(() => {
  if (props.embedded) adminStore.clearLastIssuedKey()
})

const activeTab = ref<'keys' | 'approvals'>('keys')
const selectedAccountId = ref<number | undefined>(undefined)
const keyName = ref('')
const readEnabled = ref(true)
const sendPolicy = ref<SendPolicy>('APPROVAL_REQUIRED')
const bots = ref<BotSummary[]>([])
const selectedBotId = ref('')
const issuing = ref(false)
const revokingKeyId = ref<number | null>(null)
const expandedApprovalId = ref<string | null>(null)
const rejectReasons = ref<Record<string, string>>({})
const rejectingApprovalId = ref<string | null>(null)
const retryingApprovalId = ref<string | null>(null)
const detailLoadingId = ref<string | null>(null)
const approvalMailboxSelection = ref<number>(0)

const accounts = computed(() => mailStore.mailAccounts)
const selectedAccount = computed(() =>
  accounts.value.find(account => account.id === selectedAccountId.value) || null)
const selectedKeys = computed(() =>
  selectedAccountId.value === undefined ? [] : adminStore.keysForAccount(selectedAccountId.value))
const activeKeys = computed(() => selectedKeys.value.filter(key => key.status === 'ACTIVE'))
const approvalTotalPages = computed(() => Math.max(1, Math.ceil(adminStore.approvalTotal / adminStore.approvalPageSize)))
const revokedKeys = computed(() => selectedKeys.value.filter(key => key.status !== 'ACTIVE'))
const pendingCount = computed(() => adminStore.pendingApprovalCount)
const initialAccountMissing = computed(() =>
  props.initialAccountId !== undefined
  && accounts.value.length > 0
  && !accounts.value.some(account => account.id === props.initialAccountId))
const issuedKeyForSelection = computed(() => {
  const issued = adminStore.lastIssuedKey
  if (!issued || selectedAccountId.value === undefined) return null
  return issued.key.accountId === selectedAccountId.value ? issued : null
})
const canIssue = computed(() =>
  Boolean(selectedAccount.value && keyName.value.trim() && !issuing.value))

const statusLabels: Record<SendApprovalStatus, string> = {
  PENDING: '待审批',
  APPROVED: '已批准',
  SUBMITTING: '正在提交',
  SUBMITTED: '已发送',
  FAILED: '发送失败',
  UNKNOWN: '结果未知',
  REJECTED: '已拒绝',
  CANCELLED: '已取消'
}

const sendPolicyLabels: Record<SendPolicy, string> = {
  FORBIDDEN: '禁止发信',
  APPROVAL_REQUIRED: '逐封审批',
  ALLOWED: '允许直接发信'
}

const isNativeAccount = (account: { provider?: string; isNative?: boolean }): boolean =>
  account.provider === 'NATIVE' || account.isNative === true

const providerLabel = (provider: string) => ({
  GMAIL: 'Gmail',
  QQ: 'QQ 邮箱',
  PROJECT: '项目邮箱',
  CUSTOM: 'IMAP / SMTP',
  NATIVE: '原生邮箱'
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

const loadBots = async () => {
  try {
    bots.value = await apiClient.listBots()
  } catch {
    // Bot 列表不可用时保持默认「外部使用」，不臆造内置 Bot。
    bots.value = []
  }
  // 取消、换邮箱或 Bot 列表变化后，不保留已经不合法的选择。
  if (selectedBotId.value && !bots.value.some(bot => bot.id === selectedBotId.value)) {
    selectedBotId.value = ''
  }
}

const loadApprovals = async (
  status: SendApprovalStatus | 'ALL' = adminStore.approvalStatusFilter,
  page: number = 1
) => {
  try {
    await adminStore.loadApprovals(status, page, adminStore.approvalPageSize)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法读取发信审批')
  }
}

watch(() => props.modelValue, open => {
  if (!open) return
  activeTab.value = props.initialTab
  const preferred = props.initialAccountId
  selectedAccountId.value = preferred !== undefined
    ? (accounts.value.some(account => account.id === preferred) ? preferred : undefined)
    : accounts.value[0]?.id
  approvalMailboxSelection.value = adminStore.approvalMailboxFilter || 0
  revokingKeyId.value = null
  expandedApprovalId.value = null
  adminStore.clearLastIssuedKey()
  void loadBots()
  if (activeTab.value === 'keys') void loadKeys()
  void loadApprovals('PENDING')
}, { immediate: true })

watch(() => props.modelValue, open => {
  if (!open) {
    adminStore.clearLastIssuedKey()
    expandedApprovalId.value = null
    rejectingApprovalId.value = null
    revokingKeyId.value = null
    selectedBotId.value = ''
  }
})

watch(accounts, list => {
  if (selectedAccountId.value !== undefined && list.some(account => account.id === selectedAccountId.value)) return
  if (props.initialAccountId !== undefined) {
    selectedAccountId.value = list.some(account => account.id === props.initialAccountId)
      ? props.initialAccountId
      : undefined
    return
  }
  if (list[0]) selectedAccountId.value = list[0].id
})

watch(selectedAccountId, () => {
  selectedBotId.value = ''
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
  if (selectedBotId.value && !bots.value.some(bot => bot.id === selectedBotId.value)) {
    selectedBotId.value = ''
    ElMessage.warning('所选 Bot 已不可用，已恢复为外部使用，请确认后重新签发')
    return
  }
  issuing.value = true
  try {
    await adminStore.issueApiKey(selectedAccountId.value, {
      name: keyName.value.trim(),
      readEnabled: readEnabled.value,
      sendPolicy: sendPolicy.value,
      ...(selectedBotId.value ? { botId: selectedBotId.value } : {})
    })
    keyName.value = ''
    readEnabled.value = true
    sendPolicy.value = 'APPROVAL_REQUIRED'
    selectedBotId.value = ''
    ElMessage.success('API Key 已签发，请立即复制并妥善保存')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '签发 API Key 失败')
  } finally {
    issuing.value = false
  }
}

const copyIssuedKey = async () => {
  const value = issuedKeyForSelection.value?.plaintextKey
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

const detailFor = (approval: SendApproval): SendApproval =>
  adminStore.approvalDetails[approval.id] || approval

const approvalBody = (approval: SendApproval): string => detailFor(approval).contentText || ''
const approvalCc = (approval: SendApproval): string[] => detailFor(approval).cc || []
const approvalBcc = (approval: SendApproval): string[] => detailFor(approval).bcc || []
const approvalAttachments = (approval: SendApproval) => detailFor(approval).attachments || []
const approvalRejectReason = (approval: SendApproval): string | null =>
  detailFor(approval).rejectionReason || null
const approvalCancelReason = (approval: SendApproval): string | null =>
  detailFor(approval).cancelReason || null

const toggleApprovalDetail = async (approval: SendApproval) => {
  if (expandedApprovalId.value === approval.id) {
    expandedApprovalId.value = null
    return
  }
  expandedApprovalId.value = approval.id
  if (adminStore.approvalDetails[approval.id]) return
  detailLoadingId.value = approval.id
  try {
    await adminStore.loadApprovalDetail(approval.id)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法读取审批详情')
  } finally {
    detailLoadingId.value = null
  }
}

const approveApproval = async (approval: SendApproval) => {
  try {
    const updated = await adminStore.approve(approval.id)
    if (updated.status === 'SUBMITTED') ElMessage.success('已批准并发送')
    else if (updated.status === 'FAILED' || updated.status === 'UNKNOWN') {
      ElMessage.warning('已批准，但发送结果失败或未知，请查看执行结果')
    } else if (updated.status === 'CANCELLED') {
      ElMessage.warning('该审批已取消，未执行发送')
    } else ElMessage.success('已批准，等待服务端提交')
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

const retryApproval = async (approval: SendApproval) => {
  retryingApprovalId.value = approval.id
  try {
    const updated = await adminStore.retry(approval.id)
    if (updated.status === 'SUBMITTED') ElMessage.success('已重新提交并发送')
    else if (updated.status === 'FAILED' || updated.status === 'UNKNOWN') {
      ElMessage.warning('重新提交未成功，请查看执行结果')
    } else ElMessage.success('已重新提交，等待服务端处理')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '重新提交审批失败')
  } finally {
    retryingApprovalId.value = null
  }
}

const downloadAttachment = async (approval: SendApproval, attachment: { id: number; fileName: string }) => {
  try {
    await apiClient.downloadApprovalAttachment(approval.id, attachment.id, attachment.fileName)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '附件下载失败')
  }
}

const refreshApprovals = () => {
  void loadApprovals(adminStore.approvalStatusFilter, adminStore.approvalPage)
}

const changeApprovalStatus = () => {
  void loadApprovals(adminStore.approvalStatusFilter, 1)
}

const changeApprovalPage = (page: number) => {
  void loadApprovals(adminStore.approvalStatusFilter, page)
}

const changeApprovalMailbox = () => {
  adminStore.approvalMailboxFilter = approvalMailboxSelection.value || undefined
  void loadApprovals(adminStore.approvalStatusFilter, 1)
}
</script>

<template>
  <component
    :is="embedded ? 'section' : dialog"
    v-bind="embedded ? {} : { modelValue, title: 'Key 与发信审批', width: 'min(820px, 96vw)' }"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-if="!embedded" class="tab-bar" role="tablist" aria-label="权限页面">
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

    <p v-if="activeTab === 'keys' && accounts.length === 0" class="empty-hint">
      还没有可用邮箱。请先在「邮箱账号」连接外部邮箱或创建一个原生邮箱。
    </p>
    <p v-else-if="activeTab === 'keys' && initialAccountMissing" class="error-text">
      目标邮箱还没有出现在账号列表中。请刷新邮箱账号后再签发 Key，避免误操作其他邮箱。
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
        <p v-if="selectedAccount && !selectedAccount.connected && !isNativeAccount(selectedAccount)" class="warning-text">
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
            <label>
              <span>绑定内置 Bot（可选）</span>
              <select v-model="selectedBotId" :disabled="issuing" aria-label="绑定内置 Bot">
                <option value="">外部使用（默认）</option>
                <option v-for="bot in bots" :key="bot.id" :value="bot.id">{{ bot.name }}</option>
              </select>
            </label>
            <p class="hint">绑定只用于邮件头归因显示，不改变读取或发信权限；未绑定时按外部使用显示。</p>
            <label class="checkbox-label">
              <input v-model="readEnabled" type="checkbox" :disabled="issuing" />
              <span>允许读取邮箱</span>
            </label>
            <fieldset class="send-policy" :disabled="issuing">
              <legend>发信权限</legend>
              <label><input v-model="sendPolicy" type="radio" value="FORBIDDEN" /> 禁止发信</label>
              <label><input v-model="sendPolicy" type="radio" value="APPROVAL_REQUIRED" /> 逐封审批</label>
              <label><input v-model="sendPolicy" type="radio" value="ALLOWED" /> 允许直接发信</label>
            </fieldset>
            <button type="button" class="primary-btn" :disabled="!canIssue" @click="issueKey">
              {{ issuing ? '签发中…' : '签发 Key' }}
            </button>
          </div>
        </div>

        <div v-if="issuedKeyForSelection" class="new-key-panel" role="status">
          <div class="new-key-head">
            <strong>新 Key 已创建：{{ issuedKeyForSelection.key.name }}</strong>
            <button type="button" class="link-btn" @click="adminStore.clearLastIssuedKey()">关闭</button>
          </div>
          <p>这是完整 Key，关闭后无法再次查看。请复制到 Agent 的安全配置中。</p>
          <div class="plain-key-row">
            <code class="plain-key">{{ issuedKeyForSelection.plaintextKey }}</code>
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
                <span v-if="embedded" class="tag">{{ selectedAccount?.email }}</span>
                <span class="tag">{{ key.bot?.name || '外部' }}</span>
                <span class="tag">{{ key.readEnabled ? '可读取' : '禁止读取' }}</span>
                <span class="tag" :class="`policy-${key.sendPolicy.toLowerCase()}`">{{ sendPolicyLabels[key.sendPolicy] }}</span>
                <small>签发于 {{ formatTime(key.createdAt) }} · 最近使用 {{ formatTime(key.lastUsedAt) }}</small>
              </div>
              <div class="key-actions">
                <template v-if="revokingKeyId === key.id">
                  <span class="confirm-text">撤销后立即失效</span>
                  <button
                    type="button"
                    class="danger-btn"
                    :disabled="adminStore.revokingKeyIds.includes(key.id)"
                    @click="revokeKey(key)"
                  >{{ adminStore.revokingKeyIds.includes(key.id) ? '撤销中…' : '确认撤销' }}</button>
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
                  <template v-if="embedded">
                    <span class="tag">{{ selectedAccount?.email }}</span>
                    <span class="tag">{{ key.bot?.name || '外部' }}</span>
                    <span class="tag">{{ key.readEnabled ? '可读取' : '禁止读取' }}</span>
                    <span class="tag">{{ sendPolicyLabels[key.sendPolicy] }}</span>
                    <small>最近使用 {{ formatTime(key.lastUsedAt) }}</small>
                  </template>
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
            <select v-model="adminStore.approvalStatusFilter" @change="changeApprovalStatus">
              <option value="PENDING">待审批</option>
              <option value="APPROVED">已批准</option>
              <option value="SUBMITTING">正在提交</option>
              <option value="SUBMITTED">已发送</option>
              <option value="FAILED">发送失败</option>
              <option value="UNKNOWN">结果未知</option>
              <option value="REJECTED">已拒绝</option>
              <option value="CANCELLED">已取消</option>
              <option value="ALL">全部</option>
            </select>
          </label>
          <label>
            <span>邮箱</span>
            <select v-model.number="approvalMailboxSelection" @change="changeApprovalMailbox">
              <option :value="0">全部邮箱</option>
              <option v-for="account in accounts" :key="account.id" :value="account.id">{{ account.email }}</option>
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
              <span v-if="approval.apiKeyId">请求 Key：{{ approval.apiKeyId }}</span>
              <span>请求时间：{{ formatTime(approval.requestedAt) }}</span>
              <span v-if="approval.attachmentCount">附件：{{ approval.attachmentCount }} 个</span>
              <span v-if="approval.decidedAt">处理时间：{{ formatTime(approval.decidedAt) }}</span>
            </div>

            <div v-if="expandedApprovalId === approval.id" class="approval-detail">
              <p v-if="detailLoadingId === approval.id" class="hint">正在读取正文与附件…</p>
              <template v-else>
                <p v-if="approvalCc(approval).length">抄送：{{ approvalCc(approval).join('、') }}</p>
                <p v-if="approvalBcc(approval).length">密送：{{ approvalBcc(approval).join('、') }}</p>
                <pre class="mail-body">{{ approvalBody(approval) || '（正文为空）' }}</pre>
                <div v-if="approvalAttachments(approval).length" class="attachment-list">
                  <span>附件 {{ approvalAttachments(approval).length }} 个：</span>
                  <button
                    v-for="attachment in approvalAttachments(approval)"
                    :key="attachment.id"
                    type="button"
                    class="attachment-link"
                    @click="downloadAttachment(approval, attachment)"
                  >{{ attachment.fileName }}（{{ Math.max(1, Math.round(attachment.fileSize / 1024)) }} KB）</button>
                </div>
                <p v-if="approval.executionStatus" class="execution-line">
                  执行状态：{{ approval.executionStatus }}
                  <span v-if="approval.executionError" class="error-text">{{ approval.executionError }}</span>
                </p>
              </template>
            </div>
            <p v-if="approvalRejectReason(approval)" class="rejection-line">拒绝原因：{{ approvalRejectReason(approval) }}</p>
            <p v-if="approvalCancelReason(approval)" class="rejection-line">取消原因：{{ approvalCancelReason(approval) }}</p>

            <div v-if="approval.status === 'FAILED' || approval.status === 'UNKNOWN'" class="approval-actions">
              <button
                type="button"
                class="primary-btn"
                :disabled="retryingApprovalId === approval.id"
                @click="retryApproval(approval)"
              >{{ retryingApprovalId === approval.id ? '重新提交中…' : '确认重新提交' }}</button>
              <span class="hint">重新提交只对确认未发送或结果未知的请求开放。</span>
            </div>
            <div v-if="approval.status === 'PENDING'" class="approval-actions">
              <button
                type="button"
                class="primary-btn approve-btn"
                :disabled="adminStore.decidingApprovalIds.includes(approval.id)"
                @click="approveApproval(approval)"
              >{{ adminStore.decidingApprovalIds.includes(approval.id) ? '处理中…' : '批准并发送' }}</button>
              <input
                v-model="rejectReasons[approval.id]"
                class="reject-reason"
                maxlength="200"
                placeholder="拒绝原因（可选）"
              />
              <button
                type="button"
                class="danger-btn"
                :disabled="adminStore.decidingApprovalIds.includes(approval.id)"
                @click="rejectApproval(approval)"
              >{{ rejectingApprovalId === approval.id ? '处理中…' : '拒绝' }}</button>
            </div>
          </li>
        </ul>
        <div v-if="adminStore.approvalTotal > adminStore.approvalPageSize" class="pagination-row">
          <span>第 {{ adminStore.approvalPage }} / {{ approvalTotalPages }} 页 · 共 {{ adminStore.approvalTotal }} 条</span>
          <button type="button" :disabled="adminStore.approvalPage <= 1" @click="changeApprovalPage(adminStore.approvalPage - 1)">上一页</button>
          <button type="button" :disabled="adminStore.approvalPage >= approvalTotalPages" @click="changeApprovalPage(adminStore.approvalPage + 1)">下一页</button>
        </div>
      </section>
    </template>
  </component>
</template>

<style scoped>
.tab-bar { display: flex; gap: 8px; border-bottom: 1px solid var(--border); margin-bottom: 16px; }
.tab-bar button {
  border: 0;
  background: transparent;
  padding: 8px 12px;
  font-size: 14px;
  color: var(--text-secondary);
  cursor: pointer;
  border-bottom: 2px solid transparent;
}
.tab-bar button.active { color: var(--text-primary); border-bottom-color: var(--text-primary); font-weight: 600; }
.count-badge {
  margin-left: 4px;
  padding: 0 6px;
  border-radius: var(--radius-xs);
  background: var(--danger);
  color: var(--accent-contrast);
  font-size: 11px;
}
.empty-hint { color: var(--text-secondary); font-size: 13px; }
.hint { color: var(--text-secondary); font-size: 12px; line-height: 1.6; margin: 0 0 10px; }
.warning-text { color: var(--warning-strong); font-size: 12px; }
.error-text { color: var(--danger); font-size: 12px; }
.account-picker { display: grid; gap: 4px; font-size: 12px; color: var(--text-secondary); margin-bottom: 12px; }
.account-picker select, .approval-toolbar select {
  border: 1px solid var(--border-strong);
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
  background: var(--bg-surface);
}
.issue-card { border: 1px solid var(--border); border-radius: 10px; padding: 14px; background: var(--bg-panel); }
.issue-card h3 { margin: 0 0 4px; font-size: 14px; color: var(--text-primary); }
.key-form { display: grid; gap: 10px; }
.key-form label { display: grid; gap: 4px; font-size: 12px; color: var(--text-secondary); }
.key-form input[type="text"], .key-form input:not([type]), .key-form select {
  border: 1px solid var(--border-strong);
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
}
.checkbox-label { display: flex !important; grid-auto-flow: column; justify-content: start; align-items: center; gap: 6px; }
.send-policy { border: 0; display: flex; flex-wrap: wrap; gap: 12px; padding: 0; }
.send-policy legend { font-size: 12px; color: var(--text-secondary); margin-bottom: 4px; }
.send-policy label { display: inline-flex; align-items: center; gap: 4px; }
.primary-btn, .secondary-btn, .danger-btn {
  border-radius: 8px;
  min-height: 34px;
  padding: 0 12px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.primary-btn { border: 0; background: var(--text-primary); color: var(--bg-surface); justify-self: start; }
.primary-btn.approve-btn { background: var(--accent); color: var(--accent-contrast); }
.secondary-btn { border: 1px solid var(--border-strong); background: var(--bg-surface); color: var(--text-secondary); }
.danger-btn { border: 1px solid var(--danger); background: var(--danger-soft); color: var(--danger); }
.primary-btn:disabled, .secondary-btn:disabled, .danger-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.new-key-panel { border: 1px solid var(--success); background: var(--success-soft); border-radius: 10px; padding: 12px; margin-top: 12px; }
.new-key-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.new-key-panel p { margin: 6px 0; font-size: 12px; color: var(--success-strong); }
.plain-key-row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.plain-key {
  flex: 1;
  min-width: 220px;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--bg-surface);
  border: 1px solid var(--success);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.key-list { margin-top: 18px; }
.list-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.list-head h3 { margin: 0; font-size: 14px; color: var(--text-primary); }
.link-btn { border: 0; background: transparent; color: var(--text-primary); font-size: 12px; cursor: pointer; padding: 0; }
.key-rows { list-style: none; margin: 10px 0 0; padding: 0; display: grid; gap: 8px; }
.key-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 10px 12px;
}
.key-row.revoked { opacity: 0.65; }
.key-main { display: grid; gap: 3px; min-width: 0; }
.key-main code { font-size: 11px; color: var(--text-secondary); }
.key-main small { font-size: 11px; color: var(--text-tertiary); }
.key-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.confirm-text { font-size: 11px; color: var(--danger); }
.tag {
  display: inline-block;
  margin-right: 4px;
  padding: 0 6px;
  border-radius: 4px;
  background: var(--accent-soft);
  color: var(--text-primary);
  font-size: 11px;
}
.tag.policy-forbidden { background: var(--danger-soft); color: var(--danger); }
.tag.policy-approval_required { background: var(--warning-soft); color: var(--warning-strong); }
.tag.policy-allowed { background: var(--success-soft); color: var(--success-strong); }
.revoked-group { margin-top: 12px; font-size: 12px; color: var(--text-secondary); }
.revoked-group summary { cursor: pointer; }
.approval-toolbar { display: flex; align-items: end; gap: 10px; margin-bottom: 8px; }
.approval-toolbar label { display: grid; gap: 4px; font-size: 12px; color: var(--text-secondary); }
.approval-list { list-style: none; margin: 12px 0 0; padding: 0; display: grid; gap: 10px; }
.approval-card { border: 1px solid var(--border); border-radius: 10px; padding: 12px; }
.approval-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.approval-title { display: flex; align-items: center; gap: 8px; min-width: 0; }
.status-chip { padding: 1px 8px; border-radius: var(--radius-xs); font-size: 11px; background: var(--bg-hover); color: var(--text-secondary); flex-shrink: 0; }
.status-chip.status-pending { background: var(--warning-soft); color: var(--warning-strong); }
.status-chip.status-sent, .status-chip.status-approved { background: var(--success-soft); color: var(--success-strong); }
.status-chip.status-rejected, .status-chip.status-failed { background: var(--danger-soft); color: var(--danger); }
.status-chip.status-executing { background: var(--accent-soft); color: var(--text-primary); }
.approval-meta { display: flex; flex-wrap: wrap; gap: 4px 14px; margin-top: 6px; font-size: 12px; color: var(--text-secondary); }
.approval-detail { margin-top: 10px; padding-top: 10px; border-top: 1px dashed var(--border); font-size: 12px; color: var(--text-secondary); }
.approval-detail p { margin: 4px 0; }
.mail-body {
  max-height: 220px;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  background: var(--bg-panel);
  border: 1px solid var(--border);
  border-radius: 6px;
  padding: 10px;
  font-family: inherit;
  font-size: 12px;
}
.attachment-list { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.attachment-link { border: 1px solid var(--border-strong); background: var(--bg-hover); border-radius: 4px; padding: 2px 6px; font-size: 11px; cursor: pointer; color: var(--text-secondary); }
.status-chip.status-submitted { background: var(--success-soft); color: var(--success-strong); }
.status-chip.status-submitting { background: var(--accent-soft); color: var(--text-primary); }
.execution-line { color: var(--text-secondary); }
.rejection-line { color: var(--danger); }
.approval-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 10px; }
.pagination-row { display: flex; align-items: center; justify-content: flex-end; gap: 8px; margin-top: 12px; font-size: 12px; color: var(--text-secondary); }
.pagination-row button { border: 1px solid var(--border-strong); background: var(--bg-surface); border-radius: 6px; padding: 3px 8px; cursor: pointer; }
.pagination-row button:disabled { opacity: 0.45; cursor: default; }
.reject-reason { border: 1px solid var(--border-strong); border-radius: 6px; min-height: 34px; padding: 4px 8px; font: inherit; flex: 1; min-width: 140px; }
</style>
