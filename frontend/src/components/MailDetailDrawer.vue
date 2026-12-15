<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {
  Bot,
  MailOpen,
  Paperclip,
  PenLine,
  RefreshCw,
  Settings,
  Star,
  TriangleAlert,
  Undo2,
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
import { sanitizeHtml } from '../utils/sanitizeHtml'
import PreSendCheckModal from './PreSendCheckModal.vue'

const props = defineProps<{
  itemId?: number | null
  accountId?: number | null
  embedded?: boolean
}>()
const emit = defineEmits<{ close: []; openSettings: [] }>()
const mailStore = useMailStore()

const detail = ref<MailDetail | null>(null)
const workspaceDetail = ref<WorkspaceMailDetail | null>(null)
const thread = ref<ThreadMessage[]>([])
const loading = ref(false)
const loadError = ref<string | null>(null)
let loadSequence = 0
const replyMode = ref<'none' | 'reply' | 'forward'>('none')
const replyTo = ref('')
const replyContent = ref('')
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
const isDraft = computed(() => detail.value?.folder === 'DRAFTS')
const sanitizedHtml = computed(() =>
  detail.value?.contentHtml ? sanitizeHtml(detail.value.contentHtml) : ''
)

const displayCategories = computed(() => {
  if (workspaceDetail.value?.analysis?.categories?.length) {
    return workspaceDetail.value.analysis.categories
  }
  return detail.value?.categories || []
})

const clearLoadedDetail = () => {
  detail.value = null
  workspaceDetail.value = null
  thread.value = []
  agentMessages.value = []
  loadError.value = null
}

const load = async () => {
  const sequence = ++loadSequence
  const itemId = props.itemId
  const accountId = props.accountId ?? undefined
  replyMode.value = 'none'
  if (!itemId) {
    loading.value = false
    clearLoadedDetail()
    return
  }

  loading.value = true
  clearLoadedDetail()
  agentSessionId.value = `item_${itemId}_${Date.now()}`
  try {
    const [mailRes, wsRes] = await Promise.all([
      mailStore.getMailDetailByItem(itemId, true, accountId),
      mailStore.aiEnabled ? mailStore.getWorkspaceDetail(itemId, true, accountId) : Promise.resolve(null)
    ])
    if (sequence !== loadSequence) return
    if (!mailRes) {
      loadError.value = '邮件加载失败，请重试'
      return
    }

    detail.value = mailRes
    workspaceDetail.value = wsRes
    const threadRes = await mailStore.getMailThread(mailRes.mailId, true, accountId)
    if (sequence !== loadSequence) return
    thread.value = threadRes
    if (!mailRes.read && mailRes.folder !== 'DRAFTS') {
      try {
        await mailStore.markMailRead(mailRes.itemId, true)
        mailRes.read = true
      } catch (error) {
        ElMessage.error(error instanceof Error ? error.message : '更新已读状态失败')
      }
    }
  } catch (error) {
    if (sequence !== loadSequence) return
    loadError.value = error instanceof Error ? error.message : '加载邮件失败'
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}

watch([() => props.itemId, () => props.accountId], load, { immediate: true })

const startReply = () => {
  if (!detail.value) return
  replyMode.value = 'reply'
  const ownAddress = detail.value.accountEmail ?? mailStore.user?.email
  replyTo.value = detail.value.replyTo || (detail.value.senderEmail === ownAddress
    ? detail.value.recipients[0] || ''
    : detail.value.senderEmail)
  replyContent.value = ''
}

const startForward = () => {
  if (!detail.value) return
  replyMode.value = 'forward'
  replyTo.value = ''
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
    const fromAccountId = detail.value.accountId ?? workspaceDetail.value?.accountId
    const result = await mailStore.sendMessage({
      ...(fromAccountId != null ? { accountId: fromAccountId } : {}),
      to: replyTo.value.split(',').map(value => value.trim()).filter(Boolean),
      subject: isReply && !detail.value.subject.startsWith('Re:')
        ? `Re: ${detail.value.subject}`
        : isReply ? detail.value.subject : `Fwd: ${detail.value.subject}`,
      contentText: replyContent.value,
      parentMailId: isReply ? detail.value.mailId : undefined
    })
    if (isReply) {
      thread.value = await mailStore.getMailThread(detail.value.mailId, true)
    }
    replyMode.value = 'none'
    replyContent.value = ''
    replyUndoBackup.value = null
    showReplyPolish.value = false
    if (result.delivery.failed.length) {
      ElMessage.warning(`以下地址未能投递：${result.delivery.failed.join(', ')}`)
    } else if (result.delivery.submitted?.length) {
      ElMessage.success(isReply ? '回复已提交给发件服务商' : '转发已提交给发件服务商')
    } else {
      ElMessage.success(isReply ? '回复已发送' : '转发已发送')
    }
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
  // 详情缓存与这里共享同一个对象，store 会先写缓存；目标状态必须在 await 前定下，
  // 否则 await 之后读到的已经是新值，再取反会把界面翻回旧状态。
  const next = !detail.value.starred
  try {
    await mailStore.starMail(detail.value.itemId, next)
    detail.value.starred = next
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
    await apiClient.downloadAttachment(attachmentId, fileName, detail.value?.accountId ?? undefined)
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
    <div
      v-if="props.embedded || itemId"
      :class="props.embedded ? 'detail-embed' : 'drawer-overlay'"
      @click.self="!props.embedded && emit('close')"
    >
      <aside class="drawer-panel" :class="{ 'embed-panel': props.embedded }">
        <header v-if="itemId && (detail || !props.embedded)" class="drawer-header">
          <button v-if="!props.embedded" type="button" @click="emit('close')">
            <X :size="14" :stroke-width="1.5" />
            关闭
          </button>
          <div v-if="detail" class="header-actions">
            <button type="button" @click="toggleStar">
              <Star :size="14" :stroke-width="1.5" :fill="detail.starred ? 'currentColor' : 'none'" />
              {{ detail.starred ? '已标星' : '标星' }}
            </button>
            <select v-model="labelSelectValue" aria-label="添加标签" @change="assignLabel">
              <option value="">添加标签</option>
              <option v-for="label in customLabels" :key="label.id" :value="label.id">{{ label.name }}</option>
            </select>
            <button v-if="isTrash" type="button" @click="restoreMail">恢复</button>
            <button v-else-if="!isSent && !isDraft" type="button" @click="moveToJunk">移至垃圾邮件</button>
            <button type="button" class="danger-btn" @click="deleteMail">{{ isTrash ? '永久删除' : '删除' }}</button>
          </div>
        </header>

        <div v-if="loading" class="state">正在加载邮件…</div>
        <div v-else-if="loadError" class="state error-detail" role="alert">
          <TriangleAlert :size="22" :stroke-width="1.5" aria-hidden="true" />
          <span>{{ loadError }}</span>
          <button type="button" @click="load">重试</button>
        </div>
        <div v-else-if="!detail" class="state empty-detail">
          <MailOpen :size="28" :stroke-width="1.25" aria-hidden="true" />
          <span>{{ props.embedded ? '选择一封邮件开始阅读' : '邮件不存在' }}</span>
        </div>
        <div v-else class="drawer-content">
          <h1>{{ detail.subject }}</h1>
          <div class="meta">
            <span class="avatar">{{ detail.senderEmail.charAt(0).toUpperCase() }}</span>
            <div>
              <strong>{{ detail.senderEmail }}</strong>
              <small>发送至 {{ detail.recipients.join(', ') }}</small>
              <small v-if="detail.accountEmail || workspaceDetail?.accountEmail || mailStore.mailAccounts.length">
                来源 {{ detail.accountEmail || workspaceDetail?.accountEmail || '站内邮箱' }}
              </small>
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
            >
              {{ cat.name }}
              <button
                v-if="cat.id !== null"
                type="button"
                aria-label="移除标签"
                @click="removeCategory(cat.id)"
              >
                <X :size="12" :stroke-width="1.5" />
              </button>
            </span>
          </div>

          <!-- AI 智能分析卡片（AI Plugin 开启时展示） -->
          <section v-if="mailStore.aiEnabled && workspaceDetail" class="ai-card">
            <div class="ai-card-header">
              <div class="ai-title">
                <Bot :size="15" :stroke-width="1.5" aria-hidden="true" />
                <span>AI 智能分析</span>
                <span class="status-pill" :class="workspaceDetail.analysis.status.toLowerCase()">
                  {{ workspaceDetail.analysis.status }}
                </span>
                <span
                  v-if="workspaceDetail.analysis.mode === 'llm'"
                  class="engine-pill llm"
                >
                  <Bot :size="12" :stroke-width="1.5" aria-hidden="true" />
                  {{ workspaceDetail.analysis.model || workspaceDetail.analysis.provider }}
                </span>
                <button
                  v-else
                  type="button"
                  class="engine-pill rules"
                  title="点击配置自己的大模型 API"
                  @click="emit('openSettings')"
                >
                  <Settings :size="12" :stroke-width="1.5" aria-hidden="true" />
                  规则模式 · 配置 API
                </button>
              </div>
              <button type="button" class="retry-btn" :disabled="retryingAnalysis" @click="retryAnalysis">
                <RefreshCw :size="13" :stroke-width="1.5" aria-hidden="true" />
                {{ retryingAnalysis ? '分析中…' : '重新分析' }}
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
              <strong>
                <TriangleAlert :size="13" :stroke-width="1.5" aria-hidden="true" />
                安全风险提示（{{ workspaceDetail.analysis.riskLevel }}）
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
              <Paperclip :size="14" :stroke-width="1.5" aria-hidden="true" />
              {{ attachment.fileName }} · {{ Math.max(1, Math.ceil(attachment.fileSize / 1024)) }} KB
            </button>
          </section>

          <!-- 回复/转发/AI草稿按钮 -->
          <div v-if="!isDraft" class="reply-actions">
            <button type="button" @click="startReply">回复</button>
            <button type="button" class="secondary" @click="startForward">转发</button>
            <button
              v-if="mailStore.aiEnabled"
              type="button"
              class="ai-draft-btn"
              :disabled="generatingDraft"
              @click="generateAiDraft"
            >
              <PenLine :size="14" :stroke-width="1.5" aria-hidden="true" />
              {{ generatingDraft ? '生成草稿中…' : 'AI 生成回复草稿' }}
            </button>
          </div>

          <section v-if="replyMode !== 'none'" class="reply-panel">
            <small v-if="detail.accountEmail || workspaceDetail?.accountEmail">
              发件账号 {{ detail.accountEmail || workspaceDetail?.accountEmail }}
            </small>
            <input v-model="replyTo" placeholder="收件人，多个地址用逗号分隔" />
            <div v-if="mailStore.aiEnabled" class="reply-polish-bar">
              <button
                type="button"
                class="polish-toggle"
                :disabled="polishingReply"
                @click="showReplyPolish = !showReplyPolish"
              >
                <PenLine :size="13" :stroke-width="1.5" aria-hidden="true" />
                {{ polishingReply ? '润色中…' : 'AI 润色' }}
              </button>
              <button v-if="replyUndoBackup !== null" type="button" class="polish-undo" @click="undoReplyPolish">
                <Undo2 :size="13" :stroke-width="1.5" aria-hidden="true" />
                撤销润色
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
              <button type="button" class="send-button" :disabled="sending || checkingReply" @click="sendReply">
                {{ checkingReply ? '检查中…' : sending ? '发送中…' : '发送' }}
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
              <strong>
                <Bot :size="14" :stroke-width="1.5" aria-hidden="true" />
                当前邮件助手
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
                    <span v-if="msg.mode === 'llm'">
                      <Bot :size="12" :stroke-width="1.5" aria-hidden="true" />
                      {{ msg.model || 'LLM' }}
                    </span>
                    <span v-else>
                      <Settings :size="12" :stroke-width="1.5" aria-hidden="true" />
                      规则降级{{ msg.fallbackReason ? '（' + msg.fallbackReason + '）' : '' }}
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
                    <span v-for="(tc, ti) in msg.toolCalls" :key="ti">
                      <Wrench :size="11" :stroke-width="1.5" aria-hidden="true" />
                      {{ tc.tool }} ({{ tc.status }})
                    </span>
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
.detail-embed {
  width: 100%;
  height: 100%;
  min-width: 0;
  overflow: hidden;
  background: var(--bg-surface);
}

.empty-detail,
.error-detail {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  color: var(--text-tertiary);
  font-size: 12px;
}

.error-detail {
  color: var(--danger);
}

.error-detail button {
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.error-detail button:hover {
  background: var(--bg-hover);
}

.drawer-overlay {
  position: fixed;
  inset: 0;
  z-index: 300;
  display: flex;
  justify-content: flex-end;
  background: var(--backdrop);
}

.drawer-panel {
  width: min(760px, 94vw);
  max-width: 100%;
  min-width: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-surface);
  box-shadow: -12px 0 35px var(--shadow-overlay);
}

.drawer-panel.embed-panel {
  width: 100%;
  max-width: 100%;
  min-width: 0;
  height: 100%;
  box-shadow: none;
}

.drawer-header {
  min-height: 56px;
  padding: 8px 18px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  flex-shrink: 0;
  border-bottom: 1px solid var(--border);
}

.embed-panel .drawer-header {
  justify-content: flex-end;
}

.drawer-header button,
.drawer-header select {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--border-strong);
  border-radius: 7px;
  background: var(--bg-surface);
  padding: 6px 10px;
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;
}

.drawer-header select {
  max-width: 160px;
}

.danger-btn {
  color: var(--danger) !important;
  border-color: var(--danger) !important;
}

.header-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  max-width: 100%;
  min-width: 0;
}

.drawer-content {
  flex: 1;
  min-width: 0;
  overflow-y: auto;
  padding: 24px 30px 44px;
}

h1 {
  margin: 0 0 18px;
  font-size: 22px;
  color: var(--text-primary);
  overflow-wrap: anywhere;
}

.meta {
  display: grid;
  grid-template-columns: 40px minmax(0, 1fr) auto;
  gap: 12px;
  align-items: center;
}

.meta > div {
  min-width: 0;
  overflow-wrap: anywhere;
}

.meta small {
  display: block;
  margin-top: 2px;
  color: var(--text-secondary);
}

.meta time {
  color: var(--text-secondary);
  font-size: 12px;
  white-space: nowrap;
}

.avatar {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: var(--text-primary);
  background: var(--bg-subtle);
  font-weight: 600;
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
  border-radius: var(--radius-xs);
  background: var(--bg-hover);
  color: var(--text-primary);
}

.priority-pill.urgent {
  background: var(--danger-soft);
  color: var(--danger);
}

.priority-pill.high {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.category-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: var(--radius-xs);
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
  background: var(--bg-panel);
  border: 1px solid var(--border);
  border-radius: 10px;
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
  gap: 8px;
  min-width: 0;
  font-weight: 600;
  color: var(--text-primary);
  font-size: 14px;
}

.status-pill {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: var(--radius-xs);
  background: var(--bg-hover);
  color: var(--text-secondary);
}

.engine-pill {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  border: 0;
}

.msg-engine-row span,
.agent-header strong,
.retry-btn,
.risk-alert strong {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.engine-pill.llm {
  background: var(--success-soft);
  color: var(--success-strong);
}

.engine-pill.rules {
  background: var(--warning-soft);
  color: var(--warning-strong);
  cursor: pointer;
}

.fallback-banner {
  font-size: 12px;
  color: var(--warning-strong);
  background: var(--warning-soft);
  border: 1px solid var(--warning);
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
  color: var(--text-secondary);
}

.config-link-btn {
  border: 0;
  background: transparent;
  color: var(--text-primary);
  padding: 0;
  font-size: 11px;
  cursor: pointer;
  text-decoration: underline;
}

.retry-btn {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
  border-radius: 6px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.risk-alert {
  padding: 10px 12px;
  border-radius: 8px;
  margin-bottom: 10px;
  background: var(--danger-soft);
  border: 1px solid var(--danger);
  color: var(--danger);
  font-size: 13px;
}

.risk-alert.medium {
  background: var(--warning-soft);
  border-color: var(--warning);
  color: var(--warning-strong);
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
  color: var(--text-secondary);
}

.body,
.thread {
  margin-top: 22px;
  white-space: pre-wrap;
  line-height: 1.75;
  color: var(--text-primary);
  font-size: 14px;
  overflow-wrap: anywhere;
}

.html-body {
  white-space: normal;
  max-width: 100%;
  overflow-x: auto;
}

.html-body :deep(img) {
  max-width: 100%;
  height: auto;
}

.thread details {
  padding: 10px 0;
  border-bottom: 1px solid var(--border);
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
  font-size: 14px;
  margin-bottom: 8px;
}

.attachments button {
  display: block;
  width: 100%;
  padding: 9px 12px;
  margin: 6px 0;
  text-align: left;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg-panel);
  cursor: pointer;
}

.reply-actions {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--border);
}

.reply-actions button,
.reply-panel button {
  padding: 8px 16px;
  border: 0;
  border-radius: 8px;
  color: var(--bg-surface);
  background: var(--text-primary);
  cursor: pointer;
  font-size: 13px;
}

.reply-actions button.secondary {
  background: var(--border);
  color: var(--text-primary);
}

.reply-actions button.ai-draft-btn {
  background: var(--text-primary);
}

.reply-panel {
  display: grid;
  gap: 10px;
  margin-top: 14px;
}

.reply-panel input,
.reply-panel textarea {
  padding: 10px 12px;
  border: 1px solid var(--border-strong);
  border-radius: 8px;
  font: inherit;
}

.reply-panel textarea {
  min-height: 140px;
  resize: vertical;
}

.reply-panel button.cancel {
  color: var(--text-primary);
  background: var(--bg-hover);
  margin-left: 8px;
}

.reply-panel button.send-button {
  background: var(--accent);
  color: var(--accent-contrast);
}

.reply-polish-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.reply-polish-bar .polish-toggle {
  background: var(--bg-subtle);
  color: var(--text-primary);
  border: 1px solid var(--border-strong);
  padding: 4px 10px;
  font-size: 12px;
}

.reply-polish-bar .polish-undo {
  background: var(--warning-soft);
  color: var(--warning-strong);
  border: 1px solid var(--warning);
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
  color: var(--text-primary);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-xs);
  padding: 3px 9px;
  font-size: 11px;
}

.agent-box {
  margin-top: 24px;
  padding: 14px 16px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--bg-panel);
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
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: var(--radius-xs);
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
  background: var(--text-primary);
  color: var(--bg-surface);
}

.agent-bubble {
  background: var(--bg-surface);
  border: 1px solid var(--border);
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
  color: var(--text-secondary);
}

.tool-pills span {
  display: inline-flex;
  align-items: center;
  gap: 3px;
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
  background: var(--bg-subtle);
  border: 1px solid var(--border-strong);
  border-radius: 8px;
}

.action-info small {
  display: block;
  color: var(--text-secondary);
  font-size: 11px;
}

.action-btns {
  display: flex;
  gap: 6px;
}

.action-btns .confirm {
  border: 0;
  background: var(--text-primary);
  color: var(--bg-surface);
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.action-btns .cancel {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
}

.action-done {
  font-size: 11px;
  font-weight: 600;
  color: var(--success-strong);
}

.agent-input-row {
  display: flex;
  gap: 8px;
}

.agent-input-row input {
  flex: 1;
  min-width: 0;
  border: 1px solid var(--border-strong);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
}

.agent-input-row button {
  border: 0;
  background: var(--text-primary);
  color: var(--bg-surface);
  border-radius: 8px;
  padding: 8px 14px;
  cursor: pointer;
}

.state {
  margin: auto;
  color: var(--text-secondary);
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
