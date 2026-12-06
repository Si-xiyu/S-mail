<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { ChevronDown, ChevronUp, Paperclip, RotateCcw, Send, Sparkles, X } from 'lucide-vue-next'
import { computed, reactive, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { useMailStore } from '../stores/mailStore'
import type {
  PendingAttachment,
  PreSendCheckResponse,
  RewriteAction,
  WritingLanguage,
  WritingTone
} from '../types/mail'
import PreSendCheckModal from './PreSendCheckModal.vue'

const props = withDefaults(defineProps<{ modelValue: boolean }>(), { modelValue: false })
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const mailStore = useMailStore()

const form = reactive({ to: '', cc: '', bcc: '', subject: '', content: '' })
const selectedAccountId = ref<number | null>(null)
const attachments = ref<PendingAttachment[]>([])
const isMinimized = ref(false)
const sending = ref(false)
const checking = ref(false)
const uploading = ref(false)
const uploadPercent = ref(0)
const uploadingFileName = ref('')
const htmlMode = ref(false)
let saveTimer: number | undefined

// AI 写作面板（写邮件 + 润色）
const showAiPanel = ref(false)
const aiTab = ref<'compose' | 'rewrite'>('compose')
const aiIntent = ref('')
const aiTone = ref<WritingTone>('FORMAL')
const aiLang = ref<WritingLanguage>('ZH')
const aiContext = ref('')
const aiGenerating = ref(false)
const aiPreview = ref<{
  subject?: string
  content: string
  mode: string
  model: string
  fallbackReason?: string | null
} | null>(null)
const undoSnapshot = ref<{ subject: string; content: string } | null>(null)

// 发送前检查弹窗
const preSendVisible = ref(false)
const preSendResult = ref<PreSendCheckResponse | null>(null)

const TONE_OPTIONS: Array<{ value: WritingTone; label: string }> = [
  { value: 'FORMAL', label: '正式' },
  { value: 'FRIENDLY', label: '友好' },
  { value: 'CONCISE', label: '简洁' },
  { value: 'APOLOGY', label: '道歉' },
  { value: 'URGENT', label: '催促' }
]

const REWRITE_OPTIONS: Array<{ value: RewriteAction; label: string }> = [
  { value: 'FORMAL', label: '更正式' },
  { value: 'CONCISE', label: '更简洁' },
  { value: 'EXPAND', label: '扩写补充' },
  { value: 'PROOFREAD', label: '语法纠错' },
  { value: 'TRANSLATE_EN', label: '译为英文' },
  { value: 'TRANSLATE_ZH', label: '译为中文' }
]

const draftKey = () => `smartmail_draft_${mailStore.user?.id || 'anonymous'}`
const addresses = (value: string) => value.split(',').map(item => item.trim()).filter(Boolean)
const notifyDraftChanged = () => window.dispatchEvent(new CustomEvent('smartmail:draft-changed'))

const saveDraft = () => {
  window.clearTimeout(saveTimer)
  saveTimer = window.setTimeout(() => {
    const hasContent = Object.values(form).some(value => value.trim()) || attachments.value.length > 0
    if (hasContent) {
      localStorage.setItem(draftKey(), JSON.stringify({ ...form, attachments: attachments.value }))
    } else {
      localStorage.removeItem(draftKey())
    }
    notifyDraftChanged()
  }, 250)
}

const restoreDraft = () => {
  const raw = localStorage.getItem(draftKey())
  if (!raw) return
  try {
    const draft = JSON.parse(raw)
    form.to = draft.to || ''
    form.cc = draft.cc || ''
    form.bcc = draft.bcc || ''
    form.subject = draft.subject || ''
    form.content = draft.content || ''
    attachments.value = Array.isArray(draft.attachments) ? draft.attachments : []
  } catch {
    localStorage.removeItem(draftKey())
    notifyDraftChanged()
  }
}

const hasNoSendableAccount = computed(
  () => mailStore.accountsLoaded && mailStore.activeAccounts.length === 0
)

const syncDefaultSender = () => {
  const active = mailStore.activeAccounts
  if (!active.length) {
    selectedAccountId.value = null
    return
  }
  if (!selectedAccountId.value || !active.some(a => a.id === selectedAccountId.value)) {
    selectedAccountId.value = mailStore.defaultAccount?.id ?? active[0].id
  }
}

watch(() => props.modelValue, open => {
  if (open) {
    restoreDraft()
    syncDefaultSender()
  }
})
watch(() => mailStore.activeAccounts, syncDefaultSender, { immediate: true })
watch(form, saveDraft, { deep: true })
watch(attachments, saveDraft, { deep: true })

const insertSnippet = (before: string, after: string = '') => {
  form.content = `${form.content}${before}${after}`
  htmlMode.value = true
}

const runAiCompose = async () => {
  if (!aiIntent.value.trim()) {
    ElMessage.warning('请先输入写信需求或核心要点')
    return
  }
  aiGenerating.value = true
  try {
    const res = await apiClient.aiCompose({
      intent: aiIntent.value.trim(),
      tone: aiTone.value,
      language: aiLang.value,
      recipients: addresses(form.to),
      context: aiContext.value.trim() || undefined
    })
    aiPreview.value = {
      subject: res.subject,
      content: res.content,
      mode: res.mode,
      model: res.model,
      fallbackReason: res.fallbackReason
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : 'AI 写邮件失败')
  } finally {
    aiGenerating.value = false
  }
}

const runAiRewrite = async (action: RewriteAction) => {
  if (!form.content.trim()) {
    ElMessage.warning('请先在正文框输入需要润色的内容')
    return
  }
  aiGenerating.value = true
  try {
    const res = await apiClient.aiRewrite({
      content: form.content,
      action,
      subject: form.subject.trim() || undefined
    })
    aiPreview.value = {
      content: res.content,
      mode: res.mode,
      model: res.model,
      fallbackReason: res.fallbackReason
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : 'AI 润色失败')
  } finally {
    aiGenerating.value = false
  }
}

const applyPreview = (mode: 'replace' | 'append') => {
  if (!aiPreview.value) return
  undoSnapshot.value = { subject: form.subject, content: form.content }
  if (mode === 'replace') {
    if (aiPreview.value.subject && !form.subject.trim()) {
      form.subject = aiPreview.value.subject
    } else if (aiPreview.value.subject && aiTab.value === 'compose') {
      form.subject = aiPreview.value.subject
    }
    form.content = aiPreview.value.content
  } else {
    if (aiPreview.value.subject && !form.subject.trim()) {
      form.subject = aiPreview.value.subject
    }
    form.content = form.content.trim()
      ? `${form.content.trimEnd()}\n\n${aiPreview.value.content}`
      : aiPreview.value.content
  }
  htmlMode.value = false
  ElMessage.success(mode === 'replace' ? '已替换编辑区内容（可撤销）' : '已追加到正文（可撤销）')
}

const undoAiApply = () => {
  if (!undoSnapshot.value) return
  form.subject = undoSnapshot.value.subject
  form.content = undoSnapshot.value.content
  undoSnapshot.value = null
  ElMessage.info('已恢复到修改前内容')
}

const handleFiles = async (event: Event) => {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || [])
  if (!files.length) return
  uploading.value = true
  try {
    for (const file of files) {
      uploadingFileName.value = file.name
      uploadPercent.value = 0
      const uploaded = await apiClient.uploadPendingAttachment(file, pct => {
        uploadPercent.value = pct
      })
      attachments.value.push(uploaded)
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '附件上传失败')
  } finally {
    uploading.value = false
    uploadPercent.value = 0
    uploadingFileName.value = ''
    input.value = ''
  }
}

const removeAttachment = async (attachment: PendingAttachment) => {
  try {
    await apiClient.removePendingAttachment(attachment.pendingAttachmentId)
    attachments.value = attachments.value.filter(item => item.pendingAttachmentId !== attachment.pendingAttachmentId)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '附件移除失败')
  }
}

const clearDraft = () => {
  Object.assign(form, { to: '', cc: '', bcc: '', subject: '', content: '' })
  attachments.value = []
  htmlMode.value = false
  aiPreview.value = null
  undoSnapshot.value = null
  showAiPanel.value = false
  localStorage.removeItem(draftKey())
  notifyDraftChanged()
}

const executeSend = async () => {
  const to = addresses(form.to)
  sending.value = true
  try {
    const plainText = form.content.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim() || form.content
    const result = await mailStore.sendMessage({
      to,
      cc: addresses(form.cc),
      bcc: addresses(form.bcc),
      subject: form.subject.trim(),
      contentText: htmlMode.value ? plainText : form.content,
      contentHtml: htmlMode.value ? form.content : undefined,
      pendingAttachmentIds: attachments.value.map(item => item.pendingAttachmentId),
      accountId: selectedAccountId.value ?? undefined
    })
    if (result.delivery.failed.length) {
      ElMessage.warning(`邮件已发送，但以下地址投递失败：${result.delivery.failed.join(', ')}`)
    } else {
      ElMessage.success('邮件发送成功')
    }
    clearDraft()
    emit('update:modelValue', false)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '邮件发送失败')
  } finally {
    sending.value = false
  }
}

const handleSend = async () => {
  const to = addresses(form.to)
  if (!to.length || !form.subject.trim() || !form.content.trim()) {
    ElMessage.warning('请填写收件人、主题和正文')
    return
  }

  if (mailStore.aiEnabled && mailStore.userSettings.preSendCheckEnabled !== false) {
    checking.value = true
    try {
      const check = await apiClient.aiPreSendCheck({
        subject: form.subject.trim(),
        content: form.content,
        recipients: to,
        attachmentCount: attachments.value.length
      })
      if (check.needsAttention && check.issues?.length) {
        preSendResult.value = check
        preSendVisible.value = true
        return
      }
    } catch {
      // 静默检查异常或超时时绝不阻塞正常发信
    } finally {
      checking.value = false
    }
  }

  await executeSend()
}

const applyPreSendSuggestion = () => {
  if (!preSendResult.value) return
  undoSnapshot.value = { subject: form.subject, content: form.content }
  if (preSendResult.value.suggestedSubject) {
    form.subject = preSendResult.value.suggestedSubject
  }
  if (preSendResult.value.suggestedContent) {
    form.content = preSendResult.value.suggestedContent
    htmlMode.value = false
  }
  preSendVisible.value = false
  ElMessage.success('已采纳修改建议，请确认后再次点击发送')
}

const sendAnywayAfterCheck = async () => {
  preSendVisible.value = false
  await executeSend()
}

const discardDraft = async () => {
  await Promise.allSettled(attachments.value.map(item =>
    apiClient.removePendingAttachment(item.pendingAttachmentId)
  ))
  clearDraft()
  emit('update:modelValue', false)
}
</script>

<template>
  <transition name="compose">
    <section v-if="modelValue" class="compose-dialog" :class="{ minimized: isMinimized }">
      <header class="compose-header">
        <strong>新邮件</strong>
        <div class="header-btns">
          <button type="button" class="icon-btn" @click="isMinimized = !isMinimized">
            <ChevronUp v-if="isMinimized" :size="15" />
            <ChevronDown v-else :size="15" />
          </button>
          <button type="button" class="icon-btn" title="保存草稿并关闭" @click="emit('update:modelValue', false)">
            <X :size="15" />
          </button>
        </div>
      </header>
      <div v-if="!isMinimized" class="compose-body">
        <div v-if="mailStore.activeAccounts.length > 0" class="from-row">
          <span class="from-label">发件人</span>
          <select v-model="selectedAccountId" class="from-select" aria-label="发件账户">
            <option v-for="acc in mailStore.activeAccounts" :key="acc.id" :value="acc.id">
              {{ acc.displayName ? `${acc.displayName} <${acc.emailAddress}>` : acc.emailAddress }}
              {{ acc.isDefault ? '（默认）' : '' }}
            </option>
          </select>
        </div>
        <div v-else-if="hasNoSendableAccount" class="no-account-hint">
          当前没有可用的活跃发件邮箱，请先在设置中开通或重新授权邮箱账户。
        </div>
        <input v-model="form.to" class="field" placeholder="收件人，多个地址用逗号分隔" />
        <input v-model="form.cc" class="field" placeholder="抄送" />
        <input v-model="form.bcc" class="field" placeholder="密送" />
        <input v-model="form.subject" class="field" placeholder="主题" />

        <div class="format-bar">
          <button type="button" @click="insertSnippet('<strong>粗体文本</strong>')"><b>B</b></button>
          <button type="button" @click="insertSnippet('<em>斜体文本</em>')"><i>I</i></button>
          <button type="button" @click="insertSnippet('\n<ul><li>要点一</li></ul>')">• 列表</button>
          <button
            v-if="mailStore.aiEnabled"
            type="button"
            class="ai-write-trigger"
            :class="{ active: showAiPanel }"
            @click="showAiPanel = !showAiPanel"
          >
            <Sparkles :size="13" />
            <span>AI 写作</span>
          </button>
          <button
            v-if="undoSnapshot"
            type="button"
            class="undo-trigger"
            @click="undoAiApply"
          >
            <RotateCcw :size="13" />
            <span>撤销</span>
          </button>
          <label class="html-toggle">
            <input v-model="htmlMode" type="checkbox" /> HTML 格式
          </label>
        </div>

        <!-- 浮动 AI 写作与润色面板 -->
        <section v-if="mailStore.aiEnabled && showAiPanel" class="ai-writer-panel">
          <div class="ai-writer-tabs">
            <button type="button" :class="{ active: aiTab === 'compose' }" @click="aiTab = 'compose'">AI 写邮件</button>
            <button type="button" :class="{ active: aiTab === 'rewrite' }" @click="aiTab = 'rewrite'">AI 润色改写</button>
            <button type="button" class="ai-close" @click="showAiPanel = false">收起</button>
          </div>

          <div v-if="aiTab === 'compose'" class="ai-compose-box">
            <textarea
              v-model="aiIntent"
              rows="2"
              placeholder="一句话描述你想写的邮件，例如：向张老师请假周三下午实验课，说明补交实验报告计划"
            ></textarea>
            <div class="option-row">
              <span class="opt-label">语气：</span>
              <button
                v-for="t in TONE_OPTIONS"
                :key="t.value"
                type="button"
                class="opt-chip"
                :class="{ active: aiTone === t.value }"
                @click="aiTone = t.value"
              >
                {{ t.label }}
              </button>
              <span class="opt-label">语言：</span>
              <button type="button" class="opt-chip" :class="{ active: aiLang === 'ZH' }" @click="aiLang = 'ZH'">中文</button>
              <button type="button" class="opt-chip" :class="{ active: aiLang === 'EN' }" @click="aiLang = 'EN'">EN</button>
              <button type="button" class="ai-go-btn" :disabled="aiGenerating" @click="runAiCompose">
                {{ aiGenerating ? '生成中…' : '生成邮件' }}
              </button>
            </div>
          </div>

          <div v-else class="ai-rewrite-box">
            <div class="option-row">
              <button
                v-for="act in REWRITE_OPTIONS"
                :key="act.value"
                type="button"
                class="opt-chip"
                :disabled="aiGenerating"
                @click="runAiRewrite(act.value)"
              >
                {{ act.label }}
              </button>
            </div>
          </div>

          <div v-if="aiPreview" class="ai-preview-box">
            <div class="preview-meta">
              <span>{{ aiPreview.mode === 'llm' ? `🤖 ${aiPreview.model}` : `⚙ 规则降级（${aiPreview.fallbackReason || '未配置 Key'}）` }}</span>
            </div>
            <div v-if="aiPreview.subject" class="preview-subject">主题建议：{{ aiPreview.subject }}</div>
            <pre class="preview-content">{{ aiPreview.content }}</pre>
            <div class="preview-actions">
              <button type="button" class="apply-btn" @click="applyPreview('replace')">替换正文{{ aiPreview.subject ? '（含主题）' : '' }}</button>
              <button type="button" class="sub-btn" @click="applyPreview('append')">追加到正文</button>
              <button
                v-if="aiTab === 'compose'"
                type="button"
                class="sub-btn"
                :disabled="aiGenerating"
                @click="runAiCompose"
              >
                重新生成
              </button>
              <button v-if="undoSnapshot" type="button" class="sub-btn" @click="undoAiApply">撤销</button>
            </div>
          </div>
        </section>

        <textarea v-model="form.content" class="content" placeholder="撰写邮件（支持本地草稿自动保存）"></textarea>

        <div v-if="uploading" class="upload-progress">
          <span>正在上传 {{ uploadingFileName }} ({{ uploadPercent }}%)</span>
          <div class="bar"><div class="fill" :style="{ width: uploadPercent + '%' }" /></div>
        </div>

        <div v-if="attachments.length" class="attachment-list">
          <div v-for="attachment in attachments" :key="attachment.pendingAttachmentId" class="attachment">
            <span class="attach-name">
              <Paperclip :size="13" /> {{ attachment.fileName }} · {{ Math.max(1, Math.ceil(attachment.fileSize / 1024)) }} KB
            </span>
            <button type="button" @click="removeAttachment(attachment)">移除</button>
          </div>
        </div>

        <footer class="compose-footer">
          <button type="button" class="send-btn" :disabled="sending || checking || uploading || hasNoSendableAccount" @click="handleSend">
            <Send :size="13" />
            <span>{{ checking ? '检查中…' : sending ? '发送中…' : '发送' }}</span>
          </button>
          <label class="attach-btn" :class="{ disabled: uploading }">
            <Paperclip :size="14" />
            <span>{{ uploading ? '上传中…' : '添加附件' }}</span>
            <input type="file" multiple :disabled="uploading" @change="handleFiles" />
          </label>
          <button type="button" class="discard-btn" @click="discardDraft">丢弃草稿</button>
        </footer>
      </div>
    </section>
  </transition>

  <PreSendCheckModal
    :visible="preSendVisible"
    :result="preSendResult"
    @apply="applyPreSendSuggestion"
    @edit="preSendVisible = false"
    @send-anyway="sendAnywayAfterCheck"
  />
</template>

<style scoped>
.compose-dialog {
  position: fixed;
  right: 24px;
  bottom: 0;
  z-index: 500;
  width: 580px;
  max-width: calc(100vw - 32px);
  max-height: 92vh;
  overflow-y: auto;
  background: var(--bg-surface);
  color: var(--text-primary);
  border: 1px solid var(--border-default);
  border-bottom: 0;
  border-radius: 12px 12px 0 0;
  box-shadow: var(--shadow-lg);
}

.compose-dialog.minimized {
  width: 300px;
}

.compose-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 11px 16px;
  color: var(--text-primary);
  background: var(--bg-subtle);
  border-bottom: 1px solid var(--border-subtle);
  border-radius: 11px 11px 0 0;
}

.header-btns {
  display: flex;
  align-items: center;
  gap: 6px;
}

.icon-btn {
  border: 0;
  color: var(--text-secondary);
  background: transparent;
  cursor: pointer;
  display: grid;
  place-items: center;
  padding: 3px;
  border-radius: 5px;
}

.icon-btn:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.compose-body {
  display: flex;
  flex-direction: column;
}

.field {
  border: 0;
  border-bottom: 1px solid var(--border-subtle);
  padding: 10px 16px;
  outline: none;
  font-size: 13px;
  background: transparent;
  color: var(--text-primary);
}

.format-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 14px;
  border-bottom: 1px solid var(--border-subtle);
  background: var(--bg-subtle);
}

.format-bar button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 5px;
  padding: 3px 8px;
  cursor: pointer;
  font-size: 12px;
}

.format-bar button.ai-write-trigger {
  border-color: var(--ai-border);
  background: var(--accent-soft);
  color: var(--accent-text);
  font-weight: 600;
}

.format-bar button.ai-write-trigger.active {
  background: var(--accent);
  color: #fff;
}

.format-bar button.undo-trigger {
  border-color: var(--warning-border);
  background: var(--warning-bg);
  color: var(--warning-text);
}

.ai-writer-panel {
  background: var(--ai-bg);
  border-bottom: 1px solid var(--ai-border);
  padding: 10px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ai-writer-tabs {
  display: flex;
  gap: 6px;
  align-items: center;
}

.ai-writer-tabs button {
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 6px;
  padding: 3px 10px;
  font-size: 12px;
  cursor: pointer;
}

.ai-writer-tabs button.active {
  border-color: var(--accent);
  background: var(--accent);
  color: #fff;
}

.ai-writer-tabs .ai-close {
  margin-left: auto;
  border: 0;
  background: transparent;
  color: var(--text-muted);
}

.ai-compose-box textarea {
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 7px;
  padding: 7px 10px;
  font: inherit;
  font-size: 12px;
  resize: vertical;
}

.option-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
  margin-top: 6px;
}

.opt-label {
  font-size: 11px;
  color: var(--text-muted);
}

.opt-chip {
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 999px;
  padding: 2px 9px;
  font-size: 11px;
  cursor: pointer;
}

.opt-chip.active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent-text);
  font-weight: 600;
}

.ai-go-btn {
  margin-left: auto;
  border: 0;
  border-radius: 6px;
  padding: 4px 12px;
  background: var(--accent);
  color: #fff;
  font-size: 12px;
  cursor: pointer;
}

.ai-go-btn:disabled,
.opt-chip:disabled {
  opacity: 0.55;
}

.ai-preview-box {
  background: var(--bg-surface);
  border: 1px solid var(--ai-border);
  border-radius: 8px;
  padding: 8px 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.preview-meta {
  font-size: 11px;
  color: var(--text-muted);
}

.preview-subject {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-primary);
}

.preview-content {
  margin: 0;
  white-space: pre-wrap;
  font-family: inherit;
  font-size: 12px;
  color: var(--text-secondary);
  max-height: 120px;
  overflow-y: auto;
}

.preview-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.apply-btn {
  border: 0;
  border-radius: 6px;
  padding: 4px 10px;
  background: var(--accent);
  color: #fff;
  font-size: 11px;
  cursor: pointer;
}

.sub-btn {
  border: 1px solid var(--border-default);
  border-radius: 6px;
  padding: 4px 9px;
  background: var(--bg-surface);
  color: var(--text-secondary);
  font-size: 11px;
  cursor: pointer;
}

.html-toggle {
  margin-left: auto;
  font-size: 12px;
  color: var(--text-secondary);
  display: flex;
  align-items: center;
  gap: 4px;
}

.content {
  min-height: 190px;
  padding: 14px 16px;
  border: 0;
  resize: vertical;
  outline: none;
  font: inherit;
  font-size: 14px;
  background: transparent;
  color: var(--text-primary);
}

.upload-progress {
  padding: 6px 16px;
  font-size: 12px;
  color: var(--accent-text);
}

.upload-progress .bar {
  margin-top: 4px;
  height: 5px;
  background: var(--accent-soft);
  border-radius: 999px;
  overflow: hidden;
}

.upload-progress .fill {
  height: 100%;
  background: var(--accent);
  transition: width 0.15s;
}

.attachment-list {
  padding: 0 16px 8px;
  display: grid;
  gap: 6px;
}

.attachment {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 8px 10px;
  background: var(--bg-subtle);
  border-radius: 8px;
  font-size: 13px;
}

.attach-name {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.attachment button,
.discard-btn {
  border: 0;
  background: transparent;
  color: var(--danger-text);
  cursor: pointer;
}

.compose-footer {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border-top: 1px solid var(--border-subtle);
}

.send-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 20px;
  border: 0;
  border-radius: 8px;
  background: var(--accent);
  color: #fff;
  cursor: pointer;
  font-weight: 500;
}

.send-btn:disabled {
  opacity: 0.55;
  cursor: wait;
}

.attach-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  cursor: pointer;
  color: var(--accent-text);
  font-size: 13px;
}

.attach-btn.disabled {
  opacity: 0.55;
}

.attach-btn input {
  display: none;
}

.discard-btn {
  margin-left: auto;
}

.from-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 16px;
  border-bottom: 1px solid var(--border-subtle);
  background: var(--bg-subtle);
}

.from-label {
  font-size: 12px;
  color: var(--text-muted);
  white-space: nowrap;
}

.from-select {
  flex: 1;
  min-width: 0;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 6px;
  padding: 4px 8px;
  font-size: 12px;
  outline: none;
}

.no-account-hint {
  padding: 8px 16px;
  font-size: 12px;
  color: var(--warning-text);
  background: var(--warning-bg);
  border-bottom: 1px solid var(--warning-border);
}
</style>
