<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { reactive, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { useMailStore } from '../stores/mailStore'
import type { PendingAttachment } from '../types/mail'

const props = withDefaults(defineProps<{ modelValue: boolean }>(), { modelValue: false })
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const mailStore = useMailStore()

const form = reactive({ to: '', cc: '', bcc: '', subject: '', content: '' })
const attachments = ref<PendingAttachment[]>([])
const isMinimized = ref(false)
const sending = ref(false)
const uploading = ref(false)
const uploadPercent = ref(0)
const uploadingFileName = ref('')
const htmlMode = ref(false)
let saveTimer: number | undefined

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

watch(() => props.modelValue, open => {
  if (open) restoreDraft()
})
watch(form, saveDraft, { deep: true })
watch(attachments, saveDraft, { deep: true })

const insertSnippet = (before: string, after: string = '') => {
  form.content = `${form.content}${before}${after}`
  htmlMode.value = true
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
  localStorage.removeItem(draftKey())
  notifyDraftChanged()
}

const handleSend = async () => {
  const to = addresses(form.to)
  if (!to.length || !form.subject.trim() || !form.content.trim()) {
    ElMessage.warning('请填写收件人、主题和正文')
    return
  }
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
      pendingAttachmentIds: attachments.value.map(item => item.pendingAttachmentId)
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
        <div>
          <button type="button" class="icon-btn" @click="isMinimized = !isMinimized">{{ isMinimized ? '▲' : '▼' }}</button>
          <button type="button" class="icon-btn" title="保存草稿并关闭" @click="emit('update:modelValue', false)">✕</button>
        </div>
      </header>
      <div v-if="!isMinimized" class="compose-body">
        <input v-model="form.to" class="field" placeholder="收件人，多个地址用逗号分隔" />
        <input v-model="form.cc" class="field" placeholder="抄送" />
        <input v-model="form.bcc" class="field" placeholder="密送" />
        <input v-model="form.subject" class="field" placeholder="主题" />

        <div class="format-bar">
          <button type="button" @click="insertSnippet('<strong>粗体文本</strong>')"><b>B</b></button>
          <button type="button" @click="insertSnippet('<em>斜体文本</em>')"><i>I</i></button>
          <button type="button" @click="insertSnippet('\n<ul><li>要点一</li></ul>')">• 列表</button>
          <label class="html-toggle">
            <input v-model="htmlMode" type="checkbox" /> HTML 格式
          </label>
        </div>

        <textarea v-model="form.content" class="content" placeholder="撰写邮件（支持本地草稿自动保存）"></textarea>

        <div v-if="uploading" class="upload-progress">
          <span>正在上传 {{ uploadingFileName }} ({{ uploadPercent }}%)</span>
          <div class="bar"><div class="fill" :style="{ width: uploadPercent + '%' }" /></div>
        </div>

        <div v-if="attachments.length" class="attachment-list">
          <div v-for="attachment in attachments" :key="attachment.pendingAttachmentId" class="attachment">
            <span>📎 {{ attachment.fileName }} · {{ Math.max(1, Math.ceil(attachment.fileSize / 1024)) }} KB</span>
            <button type="button" @click="removeAttachment(attachment)">移除</button>
          </div>
        </div>

        <footer class="compose-footer">
          <button type="button" class="send-btn" :disabled="sending || uploading" @click="handleSend">
            {{ sending ? '发送中…' : '发送' }}
          </button>
          <label class="attach-btn" :class="{ disabled: uploading }">
            {{ uploading ? '上传中…' : '📎 添加附件' }}
            <input type="file" multiple :disabled="uploading" @change="handleFiles" />
          </label>
          <button type="button" class="discard-btn" @click="discardDraft">丢弃草稿</button>
        </footer>
      </div>
    </section>
  </transition>
</template>

<style scoped>
.compose-dialog {
  position: fixed;
  right: 24px;
  bottom: 0;
  z-index: 500;
  width: 540px;
  max-width: calc(100vw - 32px);
  background: #fff;
  border: 1px solid #dfe3e8;
  border-bottom: 0;
  border-radius: 12px 12px 0 0;
  box-shadow: 0 -8px 30px rgba(15, 23, 42, 0.16);
}

.compose-dialog.minimized {
  width: 300px;
}

.compose-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 16px;
  color: #fff;
  background: #312e81;
  border-radius: 11px 11px 0 0;
}

.icon-btn {
  border: 0;
  color: inherit;
  background: transparent;
  cursor: pointer;
}

.compose-body {
  display: flex;
  flex-direction: column;
}

.field {
  border: 0;
  border-bottom: 1px solid #e5e7eb;
  padding: 10px 16px;
  outline: none;
  font-size: 13px;
}

.format-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 14px;
  border-bottom: 1px solid #f3f4f6;
  background: #fafafa;
}

.format-bar button {
  border: 1px solid #e5e7eb;
  background: #fff;
  border-radius: 4px;
  padding: 2px 8px;
  cursor: pointer;
  font-size: 12px;
}

.html-toggle {
  margin-left: auto;
  font-size: 12px;
  color: #4b5563;
  display: flex;
  align-items: center;
  gap: 4px;
}

.content {
  min-height: 200px;
  padding: 14px 16px;
  border: 0;
  resize: vertical;
  outline: none;
  font: inherit;
  font-size: 14px;
}

.upload-progress {
  padding: 6px 16px;
  font-size: 12px;
  color: #4338ca;
}

.upload-progress .bar {
  margin-top: 4px;
  height: 5px;
  background: #e0e7ff;
  border-radius: 999px;
  overflow: hidden;
}

.upload-progress .fill {
  height: 100%;
  background: #4f46e5;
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
  gap: 12px;
  padding: 8px 10px;
  background: #f3f4f6;
  border-radius: 8px;
  font-size: 13px;
}

.attachment button,
.discard-btn {
  border: 0;
  background: transparent;
  color: #dc2626;
  cursor: pointer;
}

.compose-footer {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border-top: 1px solid #e5e7eb;
}

.send-btn {
  padding: 8px 22px;
  border: 0;
  border-radius: 8px;
  background: #4f46e5;
  color: #fff;
  cursor: pointer;
}

.send-btn:disabled {
  opacity: 0.55;
  cursor: wait;
}

.attach-btn {
  cursor: pointer;
  color: #4338ca;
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
</style>
