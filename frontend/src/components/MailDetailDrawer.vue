<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { useSendUndo } from '../composables/useSendUndo'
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
import { sanitizeHtml } from '../utils/sanitizeHtml'
import PreSendCheckModal from './PreSendCheckModal.vue'

const props = defineProps<{ itemId?: number | null; fromAssistant?: boolean }>()
const emit = defineEmits<{ close: []; openSettings: [] }>()
const mailStore = useMailStore()

const detail = ref<MailDetail | null>(null)
const workspaceDetail = ref<WorkspaceMailDetail | null>(null)
const thread = ref<ThreadMessage[]>([])
const loading = ref(false)
const replyMode = ref<'none' | 'reply' | 'forward'>('none')
const replyParent = ref<Pick<ThreadMessage, 'mailId' | 'subject' | 'senderEmail'> | null>(null)
const replyDrafts = ref<Record<number, { to: string; content: string }>>({})
const replyTo = ref('')
const replyContent = ref('')
const sending = ref(false)
const { pending: pendingSend, cancel: cancelSend, waitForSend } = useSendUndo()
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
  const itemId = props.itemId
  cancelSend()
  replyMode.value = 'none'
  replyParent.value = null
  replyPreSendVisible.value = false
  if (!itemId) {
    detail.value = null
    workspaceDetail.value = null
    thread.value = []
    agentMessages.value = []
    return
  }
  loading.value = true
  agentSessionId.value = `item_${props.itemId}_${Date.now()}`
  agentMessages.value = []
  try {
    const [mailRes, wsRes] = await Promise.all([
      mailStore.getMailDetailByItem(itemId, true),
      mailStore.aiEnabled ? mailStore.getWorkspaceDetail(itemId, true) : Promise.resolve(null)
    ])
    if (props.itemId !== itemId) return
    detail.value = mailRes
    workspaceDetail.value = wsRes
    if (mailRes) {
      const messages = await mailStore.getMailThread(mailRes.mailId, true)
      if (props.itemId !== itemId) return
      thread.value = messages
      replyDrafts.value = {}
      for (const mailId of new Set([mailRes.mailId, ...messages.map(message => message.mailId)])) {
        restoreReplyDraft(mailId)
      }
      if (!mailRes.read) {
        await mailStore.markMailRead(mailRes.itemId, true)
        mailRes.read = true
      }
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载邮件失败')
  } finally {
    if (props.itemId === itemId) loading.value = false
  }
}

const replyDraftKey = (mailId: number) => `smartmail_reply_${mailStore.user?.id ?? 'anonymous'}_${mailId}`

const restoreReplyDraft = (mailId: number) => {
  try {
    const raw = localStorage.getItem(replyDraftKey(mailId))
    if (!raw) return
    const draft = JSON.parse(raw)
    if (typeof draft.to === 'string' && typeof draft.content === 'string') {
      replyDrafts.value[mailId] = draft
    }
  } catch {
    // An unavailable or invalid browser draft leaves the reply ready for new text.
  }
}

const updateReplyDraft = (mailId: number, draft?: { to: string; content: string }) => {
  if (draft) replyDrafts.value[mailId] = draft
  else delete replyDrafts.value[mailId]
  try {
    if (draft) localStorage.setItem(replyDraftKey(mailId), JSON.stringify(draft))
    else localStorage.removeItem(replyDraftKey(mailId))
  } catch {
    // Keep the in-memory draft usable when browser storage is unavailable.
  }
}

watch([replyTo, replyContent], ([to, content]) => {
  if (replyMode.value === 'reply' && replyParent.value) {
    updateReplyDraft(replyParent.value.mailId, content.trim() ? { to, content } : undefined)
  }
}, { flush: 'sync' })

watch(() => props.itemId, load, { immediate: true })

const startReply = (parent: typeof replyParent.value = detail.value) => {
  if (!parent || !detail.value || sending.value || pendingSend.value || checkingReply.value) return
  replyMode.value = 'none'
  const saved = replyDrafts.value[parent.mailId]
  replyParent.value = parent
  replyTo.value = saved?.to ?? (parent.senderEmail === mailStore.user?.email
    ? detail.value.recipients[0] || ''
    : parent.senderEmail)
  replyContent.value = saved?.content ?? ''
  replyUndoBackup.value = null
  replyMode.value = 'reply'
}

const startForward = () => {
  if (!detail.value) return
  replyParent.value = detail.value
  replyMode.value = 'forward'
  replyTo.value = ''
  replyContent.value = `\n\n---------- 转发邮件 ----------\n发件人：${detail.value.senderEmail}\n主题：${detail.value.subject}\n\n${detail.value.contentText}`
}

const generateAiDraft = async () => {
  if (!detail.value || generatingDraft.value) return
  generatingDraft.value = true
  try {
    const parent = replyMode.value === 'reply' && replyParent.value ? replyParent.value : detail.value
    const itemId = props.itemId
    const res = await apiClient.generateAiReplyDraft(parent.mailId)
    if (props.itemId !== itemId) return
    if (res.status === 'DISABLED') {
      ElMessage.warning('AI 插件当前已关闭')
      return
    }
    const draft = String(res.result?.draft || '')
    if (!draft) {
      ElMessage.warning('未能生成回复草稿')
      return
    }
    if (replyMode.value !== 'reply' || replyParent.value?.mailId !== parent.mailId) {
      startReply(parent)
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

const replySubject = () => {
  const subject = replyParent.value?.subject ?? ''
  if (replyMode.value === 'forward') return `Fwd: ${subject}`
  return /^re:/i.test(subject) ? subject : `Re: ${subject}`
}

const executeSendReply = async () => {
  if (!detail.value || !replyParent.value || sending.value || pendingSend.value) return
  const itemId = props.itemId
  const parentId = replyParent.value.mailId
  const isReply = replyMode.value === 'reply'
  const payload = {
    to: replyTo.value.split(',').map(value => value.trim()).filter(Boolean),
    subject: replySubject(),
    contentText: replyContent.value,
    parentMailId: isReply ? parentId : undefined
  }
  if (!await waitForSend() || props.itemId !== itemId) return
  sending.value = true
  try {
    const result = await mailStore.sendMessage(payload)
    if (result.delivery.failed.length) {
      ElMessage.warning(`以下地址投递失败：${result.delivery.failed.join(', ')}`)
    } else {
      ElMessage.success(isReply ? '回复已发送' : '转发已发送')
    }
    if (isReply) updateReplyDraft(parentId)
    if (props.itemId === itemId) {
      replyMode.value = 'none'
      replyContent.value = ''
      replyUndoBackup.value = null
      showReplyPolish.value = false
      if (isReply) {
        const refreshed = await mailStore.getMailThread(parentId, true)
        if (props.itemId === itemId) thread.value = refreshed
      }
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '发送失败')
  } finally {
    sending.value = false
  }
}

const sendReply = async () => {
  if (pendingSend.value || sending.value || checkingReply.value || polishingReply.value || generatingDraft.value) return
  if (!detail.value || !replyParent.value || !replyTo.value.split(',').some(value => value.trim()) || !replyContent.value.trim()) {
    ElMessage.warning('请填写收件人和正文')
    return
  }
  const itemId = props.itemId
  if (mailStore.aiEnabled && mailStore.userSettings.preSendCheckEnabled !== false) {
    checkingReply.value = true
    try {
      const check = await apiClient.aiPreSendCheck({
        subject: replySubject(),
        content: replyContent.value,
        recipients: replyTo.value.split(',').map(v => v.trim()).filter(Boolean),
        attachmentCount: 0
      })
      if (props.itemId !== itemId) return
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
  if (props.itemId === itemId) await executeSendReply()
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
  <transition name="drawer">
    <div v-if="itemId" class="drawer-overlay" @click.self="emit('close')">
      <aside class="drawer-panel">
        <header class="drawer-header">
          <button type="button" @click="emit('close')">{{ fromAssistant ? '← 返回 AI 助手' : '✕ 关闭' }}</button>
          <div v-if="detail" class="header-actions">
            <button type="button" @click="toggleStar">{{ detail.starred ? '★ 已标星' : '☆ 标星' }}</button>
            <select v-model="labelSelectValue" aria-label="添加标签" @change="assignLabel">
              <option value="">+ 添加标签</option>
              <option v-for="label in customLabels" :key="label.id" :value="label.id">{{ label.name }}</option>
            </select>
            <button v-if="isTrash" type="button" @click="restoreMail">恢复</button>
            <button v-else-if="!isSent" type="button" @click="moveToJunk">移至 Junk</button>
            <button type="button" class="danger-btn" @click="deleteMail">{{ isTrash ? '永久删除' : '删除' }}</button>
          </div>
        </header>

        <div v-if="loading" class="state">正在加载邮件…</div>
        <div v-else-if="!detail" class="state">{{ mailStore.error || '邮件不存在' }}</div>
        <div v-else class="drawer-content">
          <h1>{{ detail.subject }}</h1>
          <div class="meta">
            <span class="avatar">{{ detail.senderEmail.charAt(0).toUpperCase() }}</span>
            <div>
              <strong>{{ detail.senderEmail }}</strong>
              <small>发送至 {{ detail.recipients.join(', ') }}</small>
            </div>
            <time>{{ new Date(detail.sentAt).toLocaleString() }}</time>
          </div>

          <!-- 分类与优先级标签条 -->
          <div class="tag-strip">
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
          <section v-if="mailStore.aiEnabled && workspaceDetail" class="ai-card">
            <div class="ai-card-header">
              <div class="ai-title">
                <span>✨ AI 智能分析</span>
                <span class="status-pill" :class="workspaceDetail.analysis.status.toLowerCase()">
                  {{ workspaceDetail.analysis.status }}
                </span>
                <span
                  v-if="workspaceDetail.analysis.mode === 'llm'"
                  class="engine-pill llm"
                >
                  🤖 {{ workspaceDetail.analysis.model || workspaceDetail.analysis.provider }}
                </span>
                <button
                  v-else
                  type="button"
                  class="engine-pill rules"
                  title="点击配置自己的大模型 API"
                  @click="emit('openSettings')"
                >
                  ⚙ 规则模式 · 配置 API
                </button>
              </div>
              <button type="button" class="retry-btn" :disabled="retryingAnalysis" @click="retryAnalysis">
                {{ retryingAnalysis ? '分析中…' : '🔄 重新分析' }}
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
              <strong>⚠ 安全风险提示（{{ workspaceDetail.analysis.riskLevel }}）</strong>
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
              <button
                v-if="message.senderEmail !== mailStore.user?.email || replyDrafts[message.mailId]"
                type="button"
                :disabled="pendingSend || checkingReply || sending || generatingDraft || polishingReply"
                @click="startReply(message)"
              >{{ replyDrafts[message.mailId] ? '继续回复草稿' : '回复这封邮件' }}</button>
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
              📎 {{ attachment.fileName }} · {{ Math.max(1, Math.ceil(attachment.fileSize / 1024)) }} KB
            </button>
          </section>

          <!-- 回复/转发/AI草稿按钮 -->
          <div class="reply-actions" :inert="pendingSend || checkingReply || sending || generatingDraft || polishingReply">
            <button type="button" @click="startReply()">{{ replyDrafts[detail.mailId] ? '继续回复草稿' : '回复' }}</button>
            <button type="button" class="secondary" @click="startForward">转发</button>
            <button
              v-if="mailStore.aiEnabled"
              type="button"
              class="ai-draft-btn"
              :disabled="generatingDraft"
              @click="generateAiDraft"
            >
              {{ generatingDraft ? '生成草稿中…' : '✨ AI 生成回复草稿' }}
            </button>
          </div>

          <p v-if="pendingSend" role="status">
            邮件将在 5 秒内发送 <button type="button" @click="cancelSend">撤销发送</button>
          </p>
          <section v-if="replyMode !== 'none'" class="reply-panel" :inert="pendingSend || checkingReply || sending">
            <strong v-if="replyMode === 'reply' && replyParent">回复 {{ replyParent.subject }}</strong>
            <input v-model="replyTo" placeholder="收件人，多个地址用逗号分隔" />
            <div v-if="mailStore.aiEnabled" class="reply-polish-bar">
              <button
                type="button"
                class="polish-toggle"
                :disabled="polishingReply"
                @click="showReplyPolish = !showReplyPolish"
              >
                {{ polishingReply ? '润色中…' : '✨ AI 润色' }}
              </button>
              <button v-if="replyUndoBackup !== null" type="button" class="polish-undo" @click="undoReplyPolish">
                ↩ 撤销润色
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
            <div>
              <button type="button" :disabled="sending || checkingReply || pendingSend || generatingDraft || polishingReply" @click="sendReply">
                {{ checkingReply ? '检查中…' : sending ? '发送中…' : '发送' }}
              </button>
              <button type="button" class="cancel" @click="replyMode = 'none'">关闭编辑</button>
              <button v-if="replyMode === 'reply' && replyParent && replyDrafts[replyParent.mailId]"
                type="button" class="cancel"
                @click="updateReplyDraft(replyParent.mailId); replyMode = 'none'"
              >丢弃草稿</button>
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
              <strong>🤖 当前邮件助手</strong>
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
                    <span v-if="msg.mode === 'llm'">🤖 {{ msg.model || 'LLM' }}</span>
                    <span v-else>
                      ⚙ 规则降级{{ msg.fallbackReason ? '（' + msg.fallbackReason + '）' : '' }}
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
                    <span v-for="(tc, ti) in msg.toolCalls" :key="ti">🔧 {{ tc.tool }} ({{ tc.status }})</span>
                  </div>
                  <div v-if="msg.pendingActions && msg.pendingActions.length" class="action-cards">
                    <div v-for="act in msg.pendingActions" :key="act.actionId" class="action-card">
                      <div class="action-info">
                        <strong>{{ act.label }}</strong>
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
  background: rgba(15, 23, 42, 0.28);
}

.drawer-panel {
  width: min(760px, 94vw);
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
  box-shadow: -12px 0 35px rgba(15, 23, 42, 0.18);
}

.drawer-header {
  min-height: 56px;
  padding: 0 18px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #e5e7eb;
}

.drawer-header button,
.drawer-header select {
  border: 1px solid #d1d5db;
  border-radius: 7px;
  background: #fff;
  padding: 6px 10px;
  font-size: 12px;
  cursor: pointer;
}

.danger-btn {
  color: #dc2626 !important;
  border-color: #fecaca !important;
}

.header-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.drawer-content {
  overflow-y: auto;
  padding: 24px 30px 44px;
}

h1 {
  margin: 0 0 18px;
  font-size: 22px;
  color: #111827;
}

.meta {
  display: grid;
  grid-template-columns: 40px 1fr auto;
  gap: 12px;
  align-items: center;
}

.meta small {
  display: block;
  margin-top: 2px;
  color: #6b7280;
}

.meta time {
  color: #6b7280;
  font-size: 12px;
}

.avatar {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: #4338ca;
  background: #e0e7ff;
  font-weight: 700;
}

.tag-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 14px;
}

.priority-pill {
  font-size: 12px;
  padding: 2px 9px;
  border-radius: 999px;
  background: #f3f4f6;
  color: #374151;
}

.priority-pill.urgent {
  background: #fee2e2;
  color: #b91c1c;
}

.priority-pill.high {
  background: #fef3c7;
  color: #b45309;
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
  background: #f8faff;
  border: 1px solid #dbeafe;
  border-radius: 10px;
}

.ai-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}

.ai-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: #1e3a8a;
  font-size: 14px;
}

.status-pill {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #e0e7ff;
  color: #3730a3;
}

.engine-pill {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 0;
}

.engine-pill.llm {
  background: #ecfdf5;
  color: #047857;
}

.engine-pill.rules {
  background: #fef3c7;
  color: #b45309;
  cursor: pointer;
}

.fallback-banner {
  font-size: 12px;
  color: #92400e;
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 6px;
  padding: 6px 10px;
  margin-bottom: 10px;
}

.msg-engine-row {
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  color: #6b7280;
}

.config-link-btn {
  border: 0;
  background: transparent;
  color: #4f46e5;
  padding: 0;
  font-size: 11px;
  cursor: pointer;
  text-decoration: underline;
}

.retry-btn {
  border: 1px solid #bfdbfe;
  background: #fff;
  color: #1d4ed8;
  border-radius: 6px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.risk-alert {
  padding: 10px 12px;
  border-radius: 8px;
  margin-bottom: 10px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #991b1b;
  font-size: 13px;
}

.risk-alert.medium {
  background: #fffbeb;
  border-color: #fde68a;
  color: #92400e;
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
  color: #1f2937;
}

.summary-empty {
  font-size: 12px;
  color: #6b7280;
}

.body,
.thread {
  margin-top: 22px;
  white-space: pre-wrap;
  line-height: 1.75;
  color: #1f2937;
  font-size: 14px;
}

.html-body {
  white-space: normal;
}

.thread details {
  padding: 10px 0;
  border-bottom: 1px solid #e5e7eb;
}

.thread summary {
  cursor: pointer;
  color: #4b5563;
  font-size: 13px;
}

.attachments {
  margin-top: 22px;
}

.attachments h2 {
  font-size: 14px;
  margin-bottom: 8px;
}

.attachments button {
  display: block;
  width: 100%;
  padding: 9px 12px;
  margin: 6px 0;
  text-align: left;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  background: #f9fafb;
  cursor: pointer;
}

.reply-actions {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid #e5e7eb;
}

.reply-actions button,
.reply-panel button {
  padding: 8px 16px;
  border: 0;
  border-radius: 8px;
  color: #fff;
  background: #4f46e5;
  cursor: pointer;
  font-size: 13px;
}

.reply-actions button.secondary {
  background: #e5e7eb;
  color: #374151;
}

.reply-actions button.ai-draft-btn {
  background: #7c3aed;
}

.reply-panel {
  display: grid;
  gap: 10px;
  margin-top: 14px;
}

.reply-panel input,
.reply-panel textarea {
  padding: 10px 12px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  font: inherit;
}

.reply-panel textarea {
  min-height: 140px;
  resize: vertical;
}

.reply-panel button.cancel {
  color: #374151;
  background: #e5e7eb;
  margin-left: 8px;
}

.reply-polish-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.reply-polish-bar .polish-toggle {
  background: #eef2ff;
  color: #4338ca;
  border: 1px solid #c7d2fe;
  padding: 4px 10px;
  font-size: 12px;
}

.reply-polish-bar .polish-undo {
  background: #fffbeb;
  color: #92400e;
  border: 1px solid #fde68a;
  padding: 4px 10px;
  font-size: 12px;
}

.polish-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.polish-chips button {
  background: #fff;
  color: #374151;
  border: 1px solid #d1d5db;
  border-radius: 999px;
  padding: 3px 9px;
  font-size: 11px;
}

.agent-box {
  margin-top: 24px;
  padding: 14px 16px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fafafa;
}

.agent-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.quick-chips {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.quick-chips button {
  border: 1px solid #ddd6fe;
  background: #fff;
  color: #5b21b6;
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
  background: #4f46e5;
  color: #fff;
}

.agent-bubble {
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  padding: 8px 12px;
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
  color: #6b7280;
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
  background: #f5f3ff;
  border: 1px solid #ddd6fe;
  border-radius: 8px;
}

.action-info small {
  display: block;
  color: #6b7280;
  font-size: 11px;
}

.action-btns {
  display: flex;
  gap: 6px;
}

.action-btns .confirm {
  border: 0;
  background: #4f46e5;
  color: #fff;
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.action-btns .cancel {
  border: 1px solid #d1d5db;
  background: #fff;
  color: #374151;
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.action-done {
  font-size: 11px;
  font-weight: 600;
  color: #047857;
}

.agent-input-row {
  display: flex;
  gap: 8px;
}

.agent-input-row input {
  flex: 1;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
}

.agent-input-row button {
  border: 0;
  background: #4f46e5;
  color: #fff;
  border-radius: 8px;
  padding: 8px 14px;
  cursor: pointer;
}

.state {
  margin: auto;
  color: #6b7280;
}

.drawer-enter-active,
.drawer-leave-active {
  transition: opacity 0.2s ease;
}

.drawer-enter-from,
.drawer-leave-to {
  opacity: 0;
}
</style>
