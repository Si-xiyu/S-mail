<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {
  AlertTriangle,
  Archive,
  Bot,
  Forward,
  Paperclip,
  RefreshCw,
  Reply,
  RotateCcw,
  RotateCw,
  Send,
  ShieldAlert,
  Sliders,
  Sparkles,
  Star,
  Trash2,
  Wand2,
  Wrench,
  X
} from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { STANDARD_FOLDER_IDS, useMailStore } from '../stores/mailStore'
import type {
  AgentPendingAction,
  AgentToolCall,
  MailDetail,
  PreSendCheckResponse,
  RewriteAction,
  ThreadMessage,
  WorkspaceMailDetail
} from '../types/mail'
import { senderAvatarStyle } from '../utils/formatTime'
import { sanitizeHtml } from '../utils/sanitizeHtml'
import PreSendCheckModal from './PreSendCheckModal.vue'

const props = defineProps<{ itemId?: number | null; inline?: boolean }>()
const emit = defineEmits<{ close: []; openSettings: [] }>()
const mailStore = useMailStore()

const detail = ref<MailDetail | null>(null)
const workspaceDetail = ref<WorkspaceMailDetail | null>(null)
const thread = ref<ThreadMessage[]>([])
const loading = ref(false)
const replyMode = ref<'none' | 'reply' | 'forward'>('none')
const replyTo = ref('')
const replyContent = ref('')
const replyAccountId = ref<number | null>(null)
const sending = ref(false)
const checkingReply = ref(false)
const showReplyPolish = ref(false)
const polishingReply = ref(false)
const replyUndoBackup = ref<string | null>(null)
const replyPreSendVisible = ref(false)
const replyPreSendResult = ref<PreSendCheckResponse | null>(null)
const labelSelectValue = ref('')

const REPLY_REWRITE_OPTIONS: Array<{ value: RewriteAction; label: string }> = [
  { value: 'FORMAL', label: '更正式' },
  { value: 'CONCISE', label: '更简洁' },
  { value: 'EXPAND', label: '扩写补充' },
  { value: 'PROOFREAD', label: '语法纠错' },
  { value: 'TRANSLATE_EN', label: '译为英文' },
  { value: 'TRANSLATE_ZH', label: '译为中文' }
]

// AI 状态
const retryingAnalysis = ref(false)
const generatingDraft = ref(false)
const agentInput = ref('')
const agentLoading = ref(false)
const agentSessionId = ref('')

interface AgentMessage {
  role: 'user' | 'assistant'
  text: string
  mode?: string
  model?: string | null
  fallbackReason?: string | null
  toolCalls?: AgentToolCall[]
  pendingActions?: AgentPendingAction[]
}
const agentMessages = ref<AgentMessage[]>([])

const customLabels = computed(() =>
  mailStore.labels.filter(label => !STANDARD_FOLDER_IDS.includes(label.id))
)
const isTrash = computed(() => detail.value?.folder === 'TRASH')
const isSent = computed(() => detail.value?.folder === 'SENT')
const isArchive = computed(() => detail.value?.folder === 'ARCHIVE')
const detailAccountId = computed(() => {
  if (workspaceDetail.value?.accountId) return workspaceDetail.value.accountId
  const matched = mailStore.mailboxItems.find(m => m.itemId === detail.value?.itemId)
  return matched?.accountId ?? null
})
const detailAccountEmail = computed(() => {
  if (workspaceDetail.value?.accountEmail) return workspaceDetail.value.accountEmail
  if (detailAccountId.value) {
    return mailStore.accounts.find(a => a.id === detailAccountId.value)?.emailAddress || null
  }
  return null
})
const sanitizedHtml = computed(() =>
  detail.value?.contentHtml ? sanitizeHtml(detail.value.contentHtml) : ''
)

const displayCategories = computed(() => {
  if (workspaceDetail.value?.analysis?.categories?.length) {
    return workspaceDetail.value.analysis.categories
  }
  return detail.value?.categories || []
})

const load = async () => {
  if (!props.itemId) {
    detail.value = null
    workspaceDetail.value = null
    thread.value = []
    agentMessages.value = []
    return
  }
  loading.value = true
  replyMode.value = 'none'
  agentSessionId.value = `item_${props.itemId}_${Date.now()}`
  agentMessages.value = []
  try {
    const [mailRes, wsRes] = await Promise.all([
      mailStore.getMailDetailByItem(props.itemId, true),
      mailStore.aiEnabled ? mailStore.getWorkspaceDetail(props.itemId, true) : Promise.resolve(null)
    ])
    detail.value = mailRes
    workspaceDetail.value = wsRes
    if (mailRes) {
      thread.value = await mailStore.getMailThread(mailRes.mailId, true)
      if (!mailRes.read) {
        await mailStore.markMailRead(mailRes.itemId, true)
        mailRes.read = true
      }
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载邮件失败')
  } finally {
    loading.value = false
  }
}

watch(() => props.itemId, load, { immediate: true })

const resolveDefaultReplyAccountId = () => {
  const active = mailStore.activeAccounts
  if (!active.length) return null
  if (detailAccountId.value && active.some(a => a.id === detailAccountId.value)) {
    return detailAccountId.value
  }
  return mailStore.defaultAccount?.id ?? active[0].id
}

const isOwnedSenderAddress = (senderEmail: string) => {
  const normalized = senderEmail.trim().toLowerCase()
  if (mailStore.user?.email && mailStore.user.email.trim().toLowerCase() === normalized) {
    return true
  }
  return mailStore.accounts.some(acc => acc.emailAddress.trim().toLowerCase() === normalized)
}

const startReply = () => {
  if (!detail.value) return
  replyMode.value = 'reply'
  const sender = detail.value.senderEmail
  if (isOwnedSenderAddress(sender)) {
    const externalRecipient = detail.value.recipients.find(r => !isOwnedSenderAddress(r))
    replyTo.value = externalRecipient || detail.value.recipients[0] || ''
  } else {
    replyTo.value = sender
  }
  replyAccountId.value = resolveDefaultReplyAccountId()
  replyContent.value = ''
}

const startForward = () => {
  if (!detail.value) return
  replyMode.value = 'forward'
  replyTo.value = ''
  replyAccountId.value = resolveDefaultReplyAccountId()
  replyContent.value = `\n\n---------- 转发邮件 ----------\n发件人：${detail.value.senderEmail}\n主题：${detail.value.subject}\n\n${detail.value.contentText}`
}

const generateAiDraft = async () => {
  if (!detail.value || generatingDraft.value) return
  generatingDraft.value = true
  try {
    const res = await apiClient.generateAiReplyDraft(detail.value.mailId)
    if (res.status === 'DISABLED') {
      ElMessage.warning('AI 插件当前已关闭')
      return
    }
    const draft = String(res.result?.draft || '')
    if (!draft) {
      ElMessage.warning('未能生成回复草稿')
      return
    }
    if (replyMode.value !== 'reply') {
      startReply()
    }
    replyContent.value = draft
    const mode = res.result?.mode
    const fallbackReason = res.result?.fallbackReason
    if (mode === 'rules-fallback' && fallbackReason) {
      ElMessage.warning(`已用规则模板生成草稿（${String(fallbackReason)}）`)
    } else {
      ElMessage.success('已生成 AI 回复草稿，可编辑后发送')
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '生成回复草稿失败')
  } finally {
    generatingDraft.value = false
  }
}

const retryAnalysis = async () => {
  if (!detail.value || retryingAnalysis.value) return
  retryingAnalysis.value = true
  try {
    const res = await apiClient.retryMailAnalysis(detail.value.itemId)
    if (res.status === 'DISABLED') {
      ElMessage.info('AI 插件已关闭')
    } else {
      ElMessage.success('AI 分析已更新')
    }
    workspaceDetail.value = await mailStore.getWorkspaceDetail(detail.value.itemId, true)
    await mailStore.refreshCurrent()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '重新分析失败')
  } finally {
    retryingAnalysis.value = false
  }
}

const polishReplyContent = async (action: RewriteAction) => {
  if (!replyContent.value.trim() || polishingReply.value) {
    ElMessage.warning('请先输入需要润色的回复内容')
    return
  }
  polishingReply.value = true
  try {
    const res = await apiClient.aiRewrite({
      content: replyContent.value,
      action,
      subject: detail.value?.subject
    })
    replyUndoBackup.value = replyContent.value
    replyContent.value = res.content
    showReplyPolish.value = false
    if (res.mode === 'rules-fallback' && res.fallbackReason) {
      ElMessage.warning(`已用规则引擎润色（${res.fallbackReason}）`)
    } else {
      ElMessage.success('已完成 AI 润色（可点击撤销恢复）')
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : 'AI 润色失败')
  } finally {
    polishingReply.value = false
  }
}

const undoReplyPolish = () => {
  if (replyUndoBackup.value === null) return
  replyContent.value = replyUndoBackup.value
  replyUndoBackup.value = null
}

const executeSendReply = async () => {
  if (!detail.value) return
  sending.value = true
  try {
    const isReply = replyMode.value === 'reply'
    await mailStore.sendMessage({
      to: replyTo.value.split(',').map(value => value.trim()).filter(Boolean),
      subject: isReply && !detail.value.subject.startsWith('Re:')
        ? `Re: ${detail.value.subject}`
        : isReply ? detail.value.subject : `Fwd: ${detail.value.subject}`,
      contentText: replyContent.value,
      parentMailId: isReply ? detail.value.mailId : undefined,
      accountId: replyAccountId.value ?? (detailAccountId.value ?? undefined)
    })
    if (isReply) {
      thread.value = await mailStore.getMailThread(detail.value.mailId, true)
    }
    replyMode.value = 'none'
    replyContent.value = ''
    replyUndoBackup.value = null
    showReplyPolish.value = false
    ElMessage.success(isReply ? '回复已发送' : '转发已发送')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '发送失败')
  } finally {
    sending.value = false
  }
}

const sendReply = async () => {
  if (!detail.value || !replyTo.value.trim() || !replyContent.value.trim()) {
    ElMessage.warning('请填写收件人和正文')
    return
  }
  if (mailStore.aiEnabled && mailStore.userSettings.preSendCheckEnabled !== false) {
    checkingReply.value = true
    try {
      const isReply = replyMode.value === 'reply'
      const subject = isReply && !detail.value.subject.startsWith('Re:')
        ? `Re: ${detail.value.subject}`
        : isReply ? detail.value.subject : `Fwd: ${detail.value.subject}`
      const check = await apiClient.aiPreSendCheck({
        subject,
        content: replyContent.value,
        recipients: replyTo.value.split(',').map(v => v.trim()).filter(Boolean),
        attachmentCount: 0
      })
      if (check.needsAttention && check.issues?.length) {
        replyPreSendResult.value = check
        replyPreSendVisible.value = true
        return
      }
    } catch {
      // 静默检查超时或失败时不阻塞回复发送
    } finally {
      checkingReply.value = false
    }
  }
  await executeSendReply()
}

const applyReplySuggestion = () => {
  if (!replyPreSendResult.value) return
  if (replyPreSendResult.value.suggestedContent) {
    replyUndoBackup.value = replyContent.value
    replyContent.value = replyPreSendResult.value.suggestedContent
  }
  replyPreSendVisible.value = false
  ElMessage.success('已采纳修改建议，请确认后发送')
}

const sendReplyAnyway = async () => {
  replyPreSendVisible.value = false
  await executeSendReply()
}

const toggleStar = async () => {
  if (!detail.value) return
  try {
    await mailStore.starMail(detail.value.itemId, !detail.value.starred)
    detail.value.starred = !detail.value.starred
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新星标失败')
  }
}

const deleteMail = async () => {
  if (!detail.value) return
  try {
    await mailStore.deleteItem(detail.value.itemId)
    emit('close')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '删除邮件失败')
  }
}

const restoreMail = async () => {
  if (!detail.value) return
  try {
    await mailStore.moveMail(detail.value.itemId, 'RESTORE')
    emit('close')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '恢复邮件失败')
  }
}

const moveToJunk = async () => {
  if (!detail.value) return
  try {
    await mailStore.moveMail(detail.value.itemId, 'JUNK')
    emit('close')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '移动邮件失败')
  }
}

const archiveMail = async () => {
  if (!detail.value) return
  try {
    await mailStore.moveMail(detail.value.itemId, 'ARCHIVE')
    ElMessage.success('邮件已归档')
    emit('close')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '归档邮件失败')
  }
}

const unarchiveMail = async () => {
  if (!detail.value) return
  try {
    await mailStore.moveMail(detail.value.itemId, 'INBOX')
    ElMessage.success('已移回收件箱')
    emit('close')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '移动邮件失败')
  }
}

const assignLabel = async (event: Event) => {
  if (!detail.value) return
  const categoryId = (event.target as HTMLSelectElement).value
  if (!categoryId) return
  try {
    await mailStore.changeItemCategory(detail.value.itemId, Number(categoryId))
    await load()
    ElMessage.success('标签已添加')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '添加标签失败')
  } finally {
    labelSelectValue.value = ''
  }
}

const removeCategory = async (categoryId: number | null) => {
  if (!detail.value || categoryId === null) return
  try {
    await mailStore.removeItemCategory(detail.value.itemId, categoryId)
    await load()
    ElMessage.success('已移除标签')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '移除标签失败')
  }
}

const downloadAttachment = async (attachmentId: number, fileName: string) => {
  try {
    await apiClient.downloadAttachment(attachmentId, fileName)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '下载附件失败')
  }
}

const askCurrentMailAgent = async (prompt?: string) => {
  if (!detail.value || agentLoading.value) return
  const q = (prompt ?? agentInput.value).trim()
  if (!q) return
  agentInput.value = ''
  agentMessages.value.push({ role: 'user', text: q })
  agentLoading.value = true
  try {
    const res = await apiClient.chatWithAgent({
      sessionId: agentSessionId.value,
      scope: 'CURRENT_MAIL',
      message: q,
      mailItemId: detail.value.itemId
    })
    agentMessages.value.push({
      role: 'assistant',
      text: res.answer,
      mode: res.mode,
      model: res.model,
      fallbackReason: res.fallbackReason,
      toolCalls: res.toolCalls,
      pendingActions: res.pendingActions
    })
    if (res.pendingActions?.some(a => a.status === 'EXECUTED')) {
      await load()
      await mailStore.refreshCurrent()
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : 'Agent 对话失败')
  } finally {
    agentLoading.value = false
  }
}

const confirmAction = async (action: AgentPendingAction) => {
  try {
    const res = await apiClient.executeAgentAction({
      actionId: action.actionId,
      confirmed: true,
      type: action.type,
      payload: action.payload
    })
    if (res.status === 'EXECUTED') {
      action.status = 'EXECUTED'
      ElMessage.success(res.message || '操作已执行')
      await load()
      await mailStore.refreshCurrent()
    } else {
      action.status = res.status
      ElMessage.warning(res.message)
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '执行操作失败')
  }
}

const cancelAction = (action: AgentPendingAction) => {
  action.status = 'CANCELLED'
}
</script>

<template>
  <transition :name="props.inline ? undefined : 'drawer'">
    <div v-if="itemId" :class="props.inline ? 'reading-inline' : 'drawer-overlay'" @click.self="!props.inline && emit('close')">
      <aside :class="props.inline ? 'inline-panel' : 'drawer-panel'">
        <header class="drawer-header">
          <button type="button" class="close-btn" @click="emit('close')">
            <X :size="14" />
            <span>{{ props.inline ? '收起' : '关闭' }}</span>
          </button>
          <div v-if="detail" class="header-actions">
            <button type="button" :class="{ starred: detail.starred }" @click="toggleStar">
              <Star :size="14" :fill="detail.starred ? 'currentColor' : 'none'" />
              <span>{{ detail.starred ? '已标星' : '标星' }}</span>
            </button>
            <select v-model="labelSelectValue" aria-label="添加标签" @change="assignLabel">
              <option value="">+ 添加标签</option>
              <option v-for="label in customLabels" :key="label.id" :value="label.id">{{ label.name }}</option>
            </select>
            <button v-if="isTrash" type="button" @click="restoreMail">
              <RotateCw :size="13" />
              <span>恢复</span>
            </button>
            <button v-else-if="isArchive" type="button" @click="unarchiveMail">
              <RotateCw :size="13" />
              <span>移回收件箱</span>
            </button>
            <template v-else-if="!isSent">
              <button type="button" @click="archiveMail">
                <Archive :size="13" />
                <span>归档</span>
              </button>
              <button type="button" @click="moveToJunk">
                <ShieldAlert :size="13" />
                <span>移至 Junk</span>
              </button>
            </template>
            <button type="button" class="danger-btn" @click="deleteMail">
              <Trash2 :size="13" />
              <span>{{ isTrash ? '永久删除' : '删除' }}</span>
            </button>
          </div>
        </header>

        <div v-if="loading" class="loading-skeleton">
          <div class="sk-title skeleton-shimmer" />
          <div class="sk-meta skeleton-shimmer" />
          <div class="sk-card skeleton-shimmer" />
          <div class="sk-line skeleton-shimmer" />
          <div class="sk-line short skeleton-shimmer" />
        </div>
        <div v-else-if="!detail" class="state">{{ mailStore.error || '邮件不存在' }}</div>
        <div v-else class="drawer-content">
          <h1>{{ detail.subject }}</h1>
          <div class="meta">
            <span
              class="avatar"
              :style="{ backgroundColor: senderAvatarStyle(detail.senderEmail).bg, color: senderAvatarStyle(detail.senderEmail).fg }"
            >{{ senderAvatarStyle(detail.senderEmail).letter }}</span>
            <div>
              <strong>{{ detail.senderEmail }}</strong>
              <small>发送至 {{ detail.recipients.join(', ') }}</small>
            </div>
            <time>{{ new Date(detail.sentAt).toLocaleString() }}</time>
          </div>

          <!-- 分类与优先级标签条 -->
          <div class="tag-strip">
            <span v-if="detailAccountEmail" class="account-pill" title="所属收件/发件邮箱账户">
              所属账户: {{ detailAccountEmail }}
            </span>
            <span class="priority-pill" :class="detail.priority.toLowerCase()">优先级: {{ detail.priority }}</span>
            <span
              v-for="cat in displayCategories"
              :key="cat.id ?? cat.name"
              class="category-chip"
              :style="{ borderColor: cat.color, color: cat.color }"
            >
              {{ cat.name }}
              <button v-if="cat.id !== null" type="button" @click="removeCategory(cat.id)">×</button>
            </span>
          </div>

          <!-- AI 智能分析卡片（AI Plugin 开启时展示） -->
          <section v-if="mailStore.aiEnabled && workspaceDetail" class="ai-card" :class="{ 'ai-pulse': retryingAnalysis }">
            <div class="ai-card-header">
              <div class="ai-title">
                <Sparkles :size="15" />
                <span>AI 智能分析</span>
                <span class="status-pill" :class="workspaceDetail.analysis.status.toLowerCase()">
                  {{ workspaceDetail.analysis.status }}
                </span>
                <span
                  v-if="workspaceDetail.analysis.mode === 'llm'"
                  class="engine-pill llm"
                >
                  <Bot :size="12" /> {{ workspaceDetail.analysis.model || workspaceDetail.analysis.provider }}
                </span>
                <button
                  v-else
                  type="button"
                  class="engine-pill rules"
                  title="点击配置自己的大模型 API"
                  @click="emit('openSettings')"
                >
                  <Sliders :size="11" /> 规则模式 · 配置 API
                </button>
              </div>
              <button type="button" class="retry-btn" :disabled="retryingAnalysis" @click="retryAnalysis">
                <RefreshCw :size="12" :class="{ spinning: retryingAnalysis }" />
                <span>{{ retryingAnalysis ? '分析中…' : '重新分析' }}</span>
              </button>
            </div>

            <div
              v-if="workspaceDetail.analysis.mode !== 'llm' && workspaceDetail.analysis.fallbackReason && workspaceDetail.analysis.fallbackReason !== '未配置 API Key'"
              class="fallback-banner"
            >
              大模型调用失败已降级：{{ workspaceDetail.analysis.fallbackReason }}
            </div>

            <div
              v-if="workspaceDetail.analysis.riskHints && workspaceDetail.analysis.riskHints.length"
              class="risk-alert"
              :class="workspaceDetail.analysis.riskLevel?.toLowerCase()"
            >
              <strong class="risk-title">
                <AlertTriangle :size="14" /> 安全风险提示（{{ workspaceDetail.analysis.riskLevel }}）
              </strong>
              <ul>
                <li v-for="(hint, idx) in workspaceDetail.analysis.riskHints" :key="idx">{{ hint }}</li>
              </ul>
            </div>

            <div v-if="workspaceDetail.analysis.summary && workspaceDetail.analysis.summary.length" class="summary-box">
              <strong>摘要要点：</strong>
              <ul>
                <li v-for="(point, idx) in workspaceDetail.analysis.summary" :key="idx">{{ point }}</li>
              </ul>
            </div>
            <div v-else class="summary-empty">暂无摘要结果，可点击“重新分析”立即生成。</div>
          </section>

          <!-- 会话线程 / 正文 -->
          <section v-if="thread.length > 1" class="thread">
            <details v-for="message in thread" :key="message.mailId" :open="message.mailId === detail.mailId">
              <summary>{{ message.senderEmail }} · {{ new Date(message.sentAt).toLocaleString() }}</summary>
              <p>{{ message.contentText }}</p>
            </details>
          </section>
          <article v-else-if="sanitizedHtml" class="body html-body" v-html="sanitizedHtml" />
          <article v-else class="body">{{ detail.contentText }}</article>

          <!-- 附件列表 -->
          <section v-if="detail.attachments.length" class="attachments">
            <h2>附件 ({{ detail.attachments.length }})</h2>
            <button
              v-for="attachment in detail.attachments"
              :key="attachment.id"
              type="button"
              @click="downloadAttachment(attachment.id, attachment.fileName)"
            >
              <Paperclip :size="14" />
              <span>{{ attachment.fileName }} · {{ Math.max(1, Math.ceil(attachment.fileSize / 1024)) }} KB</span>
            </button>
          </section>

          <!-- 回复/转发/AI草稿按钮 -->
          <div class="reply-actions">
            <button type="button" @click="startReply">
              <Reply :size="14" /> 回复
            </button>
            <button type="button" class="secondary" @click="startForward">
              <Forward :size="14" /> 转发
            </button>
            <button
              v-if="mailStore.aiEnabled"
              type="button"
              class="ai-draft-btn"
              :disabled="generatingDraft"
              @click="generateAiDraft"
            >
              <Sparkles :size="14" />
              <span>{{ generatingDraft ? '生成草稿中…' : 'AI 生成回复草稿' }}</span>
            </button>
          </div>

          <section v-if="replyMode !== 'none'" class="reply-panel">
            <div v-if="mailStore.activeAccounts.length > 0" class="reply-from-row">
              <label>发件账户</label>
              <select v-model="replyAccountId" class="reply-from-select">
                <option v-for="acc in mailStore.activeAccounts" :key="acc.id" :value="acc.id">
                  {{ acc.displayName ? `${acc.displayName} <${acc.emailAddress}>` : acc.emailAddress }}
                </option>
              </select>
            </div>
            <input v-model="replyTo" placeholder="收件人，多个地址用逗号分隔" />
            <div v-if="mailStore.aiEnabled" class="reply-polish-bar">
              <button
                type="button"
                class="polish-toggle"
                :disabled="polishingReply"
                @click="showReplyPolish = !showReplyPolish"
              >
                <Wand2 :size="13" />
                <span>{{ polishingReply ? '润色中…' : 'AI 润色' }}</span>
              </button>
              <button v-if="replyUndoBackup !== null" type="button" class="polish-undo" @click="undoReplyPolish">
                <RotateCcw :size="13" />
                <span>撤销润色</span>
              </button>
              <div v-if="showReplyPolish" class="polish-chips">
                <button
                  v-for="act in REPLY_REWRITE_OPTIONS"
                  :key="act.value"
                  type="button"
                  :disabled="polishingReply"
                  @click="polishReplyContent(act.value)"
                >
                  {{ act.label }}
                </button>
              </div>
            </div>
            <textarea v-model="replyContent" :placeholder="replyMode === 'reply' ? '撰写回复' : '补充转发说明'"></textarea>
            <div class="reply-send-row">
              <button type="button" :disabled="sending || checkingReply" @click="sendReply">
                <Send :size="13" />
                <span>{{ checkingReply ? '检查中…' : sending ? '发送中…' : '发送' }}</span>
              </button>
              <button type="button" class="cancel" @click="replyMode = 'none'">取消</button>
            </div>
          </section>

          <PreSendCheckModal
            :visible="replyPreSendVisible"
            :result="replyPreSendResult"
            @apply="applyReplySuggestion"
            @edit="replyPreSendVisible = false"
            @send-anyway="sendReplyAnyway"
          />

          <!-- 当前邮件 Agent 对话区 -->
          <section v-if="mailStore.aiEnabled" class="agent-box">
            <div class="agent-header">
              <strong class="agent-title">
                <Bot :size="15" /> 当前邮件助手
              </strong>
              <div class="quick-chips">
                <button type="button" @click="askCurrentMailAgent('这封邮件需要我做什么？')">需要我做什么</button>
                <button type="button" @click="askCurrentMailAgent('这封邮件安全吗？')">安全检查</button>
                <button type="button" @click="askCurrentMailAgent('把这封邮件设为高优先级')">设为高优</button>
              </div>
            </div>

            <div v-if="agentMessages.length" class="agent-messages">
              <div v-for="(msg, idx) in agentMessages" :key="idx" class="agent-msg" :class="msg.role">
                <div class="agent-bubble">
                  <p>{{ msg.text }}</p>
                  <div v-if="msg.role === 'assistant' && msg.mode" class="msg-engine-row">
                    <span v-if="msg.mode === 'llm'" class="inline-tag">
                      <Bot :size="11" /> {{ msg.model || 'LLM' }}
                    </span>
                    <span v-else class="inline-tag">
                      <Sliders :size="11" /> 规则降级{{ msg.fallbackReason ? '（' + msg.fallbackReason + '）' : '' }}
                    </span>
                    <button
                      v-if="msg.mode !== 'llm'"
                      type="button"
                      class="config-link-btn"
                      @click="emit('openSettings')"
                    >
                      去配置 API
                    </button>
                  </div>
                  <div v-if="msg.toolCalls && msg.toolCalls.length" class="tool-pills">
                    <span v-for="(tc, ti) in msg.toolCalls" :key="ti" class="inline-tag">
                      <Wrench :size="11" /> {{ tc.tool }} ({{ tc.status }})
                    </span>
                  </div>
                  <div v-if="msg.pendingActions && msg.pendingActions.length" class="action-cards">
                    <div v-for="act in msg.pendingActions" :key="act.actionId" class="action-card">
                      <div class="action-info">
                        <strong>
                          {{ act.label }}
                          <span
                            v-if="act.riskLevel"
                            class="action-risk-badge"
                            :class="act.riskLevel.toLowerCase()"
                          >
                            {{ act.riskLevel === 'HIGH' ? '高风险' : act.riskLevel === 'MEDIUM' ? '中风险' : '低风险' }}
                          </span>
                        </strong>
                        <small>{{ act.reason }}</small>
                      </div>
                      <div v-if="act.status === 'PENDING'" class="action-btns">
                        <button type="button" class="confirm" @click="confirmAction(act)">确认执行</button>
                        <button type="button" class="cancel" @click="cancelAction(act)">取消</button>
                      </div>
                      <span v-else class="action-done">{{ act.status }}</span>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <div class="agent-input-row">
              <input
                v-model="agentInput"
                placeholder="向当前邮件助手提问或下达操作指令..."
                @keyup.enter="askCurrentMailAgent()"
              />
              <button type="button" :disabled="agentLoading || !agentInput.trim()" @click="askCurrentMailAgent()">
                {{ agentLoading ? '思考中…' : '提问' }}
              </button>
            </div>
          </section>
        </div>
      </aside>
    </div>
  </transition>
</template>

<style scoped>
.drawer-overlay {
  position: fixed;
  inset: 0;
  z-index: 300;
  display: flex;
  justify-content: flex-end;
  background: var(--overlay-backdrop);
}

.drawer-panel {
  width: min(760px, 94vw);
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-surface);
  color: var(--text-primary);
  box-shadow: var(--shadow-lg);
  border-left: 1px solid var(--border-subtle);
}

.reading-inline {
  height: 100%;
  width: 100%;
  display: flex;
  flex-direction: column;
}

.inline-panel {
  height: 100%;
  width: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-surface);
  color: var(--text-primary);
}

.drawer-header {
  min-height: 44px;
  padding: 6px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid var(--border-subtle);
  background: var(--bg-surface);
  gap: 8px;
}

.drawer-header button,
.drawer-header select {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--border-default);
  border-radius: 7px;
  background: var(--bg-surface);
  color: var(--text-secondary);
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.drawer-header button:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.drawer-header button.starred {
  color: #f59e0b;
  border-color: var(--warning-border);
  background: var(--warning-bg);
}

.danger-btn {
  color: var(--danger-text) !important;
  border-color: var(--danger-border) !important;
}

.header-actions {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
}

.loading-skeleton {
  padding: 24px 28px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.sk-title {
  height: 26px;
  width: 65%;
  border-radius: 8px;
}

.sk-meta {
  height: 40px;
  width: 45%;
  border-radius: 8px;
}

.sk-card {
  height: 90px;
  width: 100%;
  border-radius: 10px;
}

.sk-line {
  height: 14px;
  width: 92%;
  border-radius: 6px;
}

.sk-line.short {
  width: 60%;
}

.drawer-content {
  flex: 1;
  overflow-y: auto;
  padding: 22px 28px 44px;
}

h1 {
  margin: 0 0 16px;
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary);
  line-height: 1.35;
}

.meta {
  display: grid;
  grid-template-columns: 38px 1fr auto;
  gap: 12px;
  align-items: center;
}

.meta strong {
  color: var(--text-primary);
  font-size: 13.5px;
}

.meta small {
  display: block;
  margin-top: 2px;
  color: var(--text-muted);
  font-size: 12px;
}

.meta time {
  color: var(--text-muted);
  font-size: 12px;
}

.avatar {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  font-weight: 700;
  font-size: 15px;
}

.tag-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 14px;
}

.priority-pill {
  font-size: 11.5px;
  font-weight: 500;
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--bg-subtle);
  color: var(--text-secondary);
}

.priority-pill.urgent {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.priority-pill.high {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.category-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid;
}

.category-chip button {
  border: 0;
  background: transparent;
  color: inherit;
  cursor: pointer;
  padding: 0 2px;
  font-size: 13px;
}

.ai-card {
  margin-top: 18px;
  padding: 14px 16px;
  background: var(--ai-bg);
  border: 1px solid var(--ai-border);
  border-radius: 11px;
}

.ai-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.ai-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  font-weight: 600;
  color: var(--accent-text);
  font-size: 13.5px;
}

.status-pill {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent-text);
}

.engine-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 0;
}

.engine-pill.llm {
  background: var(--success-bg);
  color: var(--success-text);
}

.engine-pill.rules {
  background: var(--warning-bg);
  color: var(--warning-text);
  cursor: pointer;
}

.fallback-banner {
  font-size: 12px;
  color: var(--warning-text);
  background: var(--warning-bg);
  border: 1px solid var(--warning-border);
  border-radius: 7px;
  padding: 6px 10px;
  margin-bottom: 10px;
}

.msg-engine-row {
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  color: var(--text-muted);
}

.inline-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.config-link-btn {
  border: 0;
  background: transparent;
  color: var(--accent-text);
  padding: 0;
  font-size: 11px;
  cursor: pointer;
  text-decoration: underline;
}

.retry-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--ai-border);
  background: var(--bg-surface);
  color: var(--accent-text);
  border-radius: 7px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.spinning {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.risk-alert {
  padding: 10px 12px;
  border-radius: 8px;
  margin-bottom: 10px;
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  color: var(--danger-text);
  font-size: 13px;
}

.risk-alert.medium {
  background: var(--warning-bg);
  border-color: var(--warning-border);
  color: var(--warning-text);
}

.risk-title {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.risk-alert ul,
.summary-box ul {
  margin: 4px 0 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.6;
}

.summary-box {
  font-size: 13px;
  color: var(--text-primary);
}

.summary-empty {
  font-size: 12px;
  color: var(--text-muted);
}

.body,
.thread {
  margin-top: 20px;
  white-space: pre-wrap;
  line-height: 1.75;
  color: var(--text-primary);
  font-size: 14px;
}

.html-body {
  white-space: normal;
}

.thread details {
  padding: 10px 0;
  border-bottom: 1px solid var(--border-subtle);
}

.thread summary {
  cursor: pointer;
  color: var(--text-secondary);
  font-size: 13px;
}

.attachments {
  margin-top: 22px;
}

.attachments h2 {
  font-size: 13.5px;
  color: var(--text-secondary);
  margin-bottom: 8px;
}

.attachments button {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  padding: 9px 12px;
  margin: 6px 0;
  text-align: left;
  border: 1px solid var(--border-default);
  border-radius: 8px;
  background: var(--bg-subtle);
  color: var(--text-primary);
  cursor: pointer;
  font-size: 13px;
}

.attachments button:hover {
  border-color: var(--accent);
}

.reply-actions {
  display: flex;
  gap: 9px;
  flex-wrap: wrap;
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--border-subtle);
}

.reply-actions button,
.reply-panel button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 7px 14px;
  border: 0;
  border-radius: 8px;
  color: #fff;
  background: var(--accent);
  cursor: pointer;
  font-size: 13px;
  font-weight: 500;
}

.reply-actions button.secondary {
  background: var(--bg-subtle);
  color: var(--text-primary);
  border: 1px solid var(--border-default);
}

.reply-actions button.ai-draft-btn {
  background: linear-gradient(135deg, #6366f1 0%, #8b5cf6 100%);
}

.reply-panel {
  display: grid;
  gap: 10px;
  margin-top: 14px;
}

.reply-from-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.reply-from-row label {
  font-size: 12px;
  color: var(--text-muted);
  white-space: nowrap;
}

.reply-from-select {
  flex: 1;
  padding: 7px 10px;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 8px;
  font-size: 12.5px;
}

.reply-panel input,
.reply-panel textarea {
  padding: 10px 12px;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 8px;
  font: inherit;
  font-size: 13px;
}

.reply-panel textarea {
  min-height: 140px;
  resize: vertical;
}

.reply-send-row {
  display: flex;
  align-items: center;
}

.reply-panel button.cancel {
  color: var(--text-secondary);
  background: var(--bg-subtle);
  border: 1px solid var(--border-default);
  margin-left: 8px;
}

.reply-polish-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.reply-polish-bar .polish-toggle {
  background: var(--accent-soft);
  color: var(--accent-text);
  border: 1px solid var(--ai-border);
  padding: 4px 10px;
  font-size: 12px;
}

.reply-polish-bar .polish-undo {
  background: var(--warning-bg);
  color: var(--warning-text);
  border: 1px solid var(--warning-border);
  padding: 4px 10px;
  font-size: 12px;
}

.polish-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.polish-chips button {
  background: var(--bg-surface);
  color: var(--text-secondary);
  border: 1px solid var(--border-default);
  border-radius: 999px;
  padding: 3px 9px;
  font-size: 11px;
}

.agent-box {
  margin-top: 22px;
  padding: 14px 16px;
  border: 1px solid var(--border-subtle);
  border-radius: 11px;
  background: var(--bg-subtle);
}

.agent-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.agent-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13.5px;
  color: var(--text-primary);
}

.agent-title svg {
  color: var(--accent);
}

.quick-chips {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.quick-chips button {
  border: 1px solid var(--ai-border);
  background: var(--bg-surface);
  color: var(--accent-text);
  border-radius: 999px;
  padding: 3px 10px;
  font-size: 12px;
  cursor: pointer;
}

.agent-messages {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 10px;
}

.agent-msg.user {
  display: flex;
  justify-content: flex-end;
}

.agent-msg.user .agent-bubble {
  background: var(--accent);
  color: #fff;
  border-color: transparent;
}

.agent-bubble {
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  color: var(--text-primary);
  border-radius: 9px;
  padding: 9px 12px;
  font-size: 13px;
  max-width: 92%;
}

.agent-bubble p {
  margin: 0;
  white-space: pre-wrap;
}

.tool-pills {
  margin-top: 6px;
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 11px;
  color: var(--text-muted);
}

.action-cards {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.action-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  background: var(--ai-surface);
  border: 1px solid var(--ai-border);
  border-radius: 8px;
}

.action-info small {
  display: block;
  color: var(--text-muted);
  font-size: 11px;
}

.action-btns {
  display: flex;
  gap: 6px;
}

.action-btns .confirm {
  border: 0;
  background: var(--accent);
  color: #fff;
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.action-btns .cancel {
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.action-done {
  font-size: 11px;
  font-weight: 600;
  color: var(--success-text);
}

.action-risk-badge {
  display: inline-block;
  margin-left: 6px;
  padding: 0 5px;
  border-radius: 4px;
  font-size: 10px;
  font-weight: 600;
  vertical-align: middle;
}

.action-risk-badge.low {
  background: var(--bg-subtle);
  color: var(--text-muted);
}

.action-risk-badge.medium {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.action-risk-badge.high {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.agent-input-row {
  display: flex;
  gap: 8px;
}

.agent-input-row input {
  flex: 1;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-primary);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
  outline: none;
}

.agent-input-row button {
  border: 0;
  background: var(--accent);
  color: #fff;
  border-radius: 8px;
  padding: 8px 14px;
  cursor: pointer;
}

.state {
  margin: auto;
  color: var(--text-muted);
}

.drawer-enter-active,
.drawer-leave-active {
  transition: opacity 0.2s ease;
}

.drawer-enter-from,
.drawer-leave-to {
  opacity: 0;
}

.account-pill {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--bg-subtle);
  border: 1px solid var(--border-default);
  color: var(--text-secondary);
}
</style>
