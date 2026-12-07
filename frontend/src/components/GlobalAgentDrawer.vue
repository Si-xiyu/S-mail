<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Bot, Sliders, Sparkles, X } from 'lucide-vue-next'
import { ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { useMailStore } from '../stores/mailStore'
import type { AgentToolCall } from '../types/mail'

const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  openItem: [itemId: number]
  openSettings: []
}>()

const mailStore = useMailStore()

interface ChatMessage {
  role: 'user' | 'assistant'
  text: string
  mode?: string
  model?: string | null
  fallbackReason?: string | null
  source?: string
  retrievalMode?: string
  matches?: Array<{
    mailItemId?: number
    subject?: string
    senderEmail?: string
    accountEmail?: string
    folder?: string
    score?: number
    snippet?: string
  }>
}

const selectedAccountId = ref<number | null>(null)

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      selectedAccountId.value = mailStore.activeAccountId
      void mailStore.refreshAgentHealth()
    }
  }
)

const input = ref('')
const loading = ref(false)
const sessionId = `global_${Date.now()}`
const messages = ref<ChatMessage[]>([
  {
    role: 'assistant',
    text: '你好！我是 SmartMail 全局助手，可以帮你检索整个邮箱的邮件内容，比如：“最近有哪些项目或答辩相关的邮件？”'
  }
])

const QUICK_PROMPTS = [
  '最近有哪些实训或项目进度邮件？',
  '查找包含会议议程的邮件',
  '有没有需要注意的安全或验证邮件？'
]

const sendQuestion = async (question?: string) => {
  const q = (question ?? input.value).trim()
  if (!q || loading.value) return
  input.value = ''
  messages.value.push({ role: 'user', text: q })
  loading.value = true
  try {
    const res = await apiClient.chatWithAgent({
      sessionId,
      scope: 'GLOBAL',
      message: q,
      context: selectedAccountId.value !== null ? { accountId: selectedAccountId.value } : undefined
    })
    const ragTool = (res.toolCalls || []).find((t: AgentToolCall) => t.tool === 'rag_tool')
    const rawRecords = (ragTool?.output?.records as Array<Record<string, unknown>> | undefined) || []
    const retrievalMode = ragTool?.output?.retrievalMode ? String(ragTool.output.retrievalMode) : undefined
    const matches = rawRecords.map(r => ({
      mailItemId: typeof r.mailItemId === 'number' ? r.mailItemId : undefined,
      subject: String(r.subject || r.title || ''),
      senderEmail: r.senderEmail ? String(r.senderEmail) : undefined,
      accountEmail: r.accountEmail ? String(r.accountEmail) : undefined,
      folder: r.folder ? String(r.folder) : undefined,
      score: typeof r.score === 'number' ? r.score : undefined,
      snippet: r.snippet ? String(r.snippet) : undefined
    }))
    messages.value.push({
      role: 'assistant',
      text: res.answer,
      mode: res.mode,
      model: res.model,
      fallbackReason: res.fallbackReason,
      source: ragTool?.source || 'BACKEND',
      retrievalMode,
      matches
    })
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '全局助手请求失败')
  } finally {
    loading.value = false
  }
}

const openMail = (mailItemId?: number) => {
  if (!mailItemId) return
  emit('openItem', mailItemId)
  emit('update:modelValue', false)
}
</script>

<template>
  <transition name="drawer">
    <div v-if="modelValue" class="overlay" @click.self="emit('update:modelValue', false)">
      <aside class="panel">
        <header class="header">
          <div>
            <strong class="header-title">
              <Sparkles :size="15" /> 全局 AI 邮箱助手
            </strong>
            <small>跨全邮箱检索并定位邮件上下文</small>
          </div>
          <button type="button" class="close-btn" @click="emit('update:modelValue', false)">
            <X :size="15" />
          </button>
        </header>

        <div class="engine-bar" :class="mailStore.agentHealth?.llmConfigured ? 'llm' : 'rules'">
          <span v-if="mailStore.agentHealth?.llmConfigured" class="engine-label">
            <Bot :size="13" /> 当前模型：{{ mailStore.agentHealth.provider }} · {{ mailStore.agentHealth.model }}
          </span>
          <span v-else class="engine-label">
            <Sliders :size="13" /> 规则检索模式（未配置个人 API Key）
          </span>
          <button type="button" class="engine-config-btn" @click="emit('openSettings'); emit('update:modelValue', false)">
            {{ mailStore.agentHealth?.llmConfigured ? '切换模型' : '去设置 API' }}
          </button>
        </div>

        <div v-if="mailStore.accounts.length > 0" class="scope-bar">
          <span>检索范围：</span>
          <select v-model="selectedAccountId" class="scope-select">
            <option :value="null">全部已绑定邮箱</option>
            <option v-for="acc in mailStore.accounts" :key="acc.id" :value="acc.id">
              {{ acc.displayName ? `${acc.displayName} (${acc.emailAddress})` : acc.emailAddress }}
            </option>
          </select>
        </div>

        <div class="quick-prompts">
          <button v-for="p in QUICK_PROMPTS" :key="p" type="button" @click="sendQuestion(p)">{{ p }}</button>
        </div>

        <div class="chat-body">
          <div v-for="(m, idx) in messages" :key="idx" class="msg" :class="m.role">
            <div class="bubble">
              <p>{{ m.text }}</p>
              <div class="msg-meta">
                <span v-if="m.source" class="source-tag">来源: {{ m.source }}</span>
                <span v-if="m.retrievalMode" class="source-tag">{{ m.retrievalMode }}</span>
                <span v-if="m.mode === 'llm'" class="source-tag ok">
                  <Bot :size="11" /> {{ m.model || 'LLM' }}
                </span>
                <span v-else-if="m.mode === 'rules-fallback'" class="source-tag warn">
                  <Sliders :size="11" /> 规则降级{{ m.fallbackReason ? '：' + m.fallbackReason : '' }}
                </span>
              </div>
              <div v-if="m.matches && m.matches.length" class="citations">
                <button
                  v-for="(c, ci) in m.matches"
                  :key="ci"
                  type="button"
                  class="citation-card"
                  :disabled="!c.mailItemId"
                  @click="openMail(c.mailItemId)"
                >
                  <div class="citation-top">
                    <strong>[#{{ ci + 1 }}] {{ c.subject || '无主题' }}</strong>
                    <span v-if="c.score !== undefined" class="citation-score">相关度 {{ c.score.toFixed(2) }}</span>
                  </div>
                  <small>
                    <template v-if="c.accountEmail">[{{ c.accountEmail }}] </template>
                    <template v-if="c.folder">{{ c.folder }} · </template>
                    {{ c.senderEmail || '' }}
                  </small>
                  <span>{{ c.snippet }}</span>
                </button>
              </div>
            </div>
          </div>
          <div v-if="loading" class="thinking ai-pulse">正在检索并分析邮件…</div>
        </div>

        <footer class="footer">
          <input
            v-model="input"
            placeholder="输入关于全邮箱的问题..."
            @keyup.enter="sendQuestion()"
          />
          <button type="button" :disabled="loading || !input.trim()" @click="sendQuestion()">发送</button>
        </footer>
      </aside>
    </div>
  </transition>
</template>

<style scoped>
.overlay {
  position: fixed;
  inset: 0;
  z-index: 400;
  display: flex;
  justify-content: flex-end;
  background: var(--overlay-backdrop);
}

.panel {
  width: min(460px, 95vw);
  height: 100%;
  background: var(--bg-surface);
  color: var(--text-primary);
  display: flex;
  flex-direction: column;
  box-shadow: var(--shadow-lg);
  border-left: 1px solid var(--border-subtle);
}

.header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 14px 18px;
  border-bottom: 1px solid var(--border-subtle);
}

.header-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
}

.header-title svg {
  color: var(--accent);
}

.header small {
  display: block;
  color: var(--text-muted);
  font-size: 12px;
  margin-top: 2px;
}

.close-btn {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 7px;
  cursor: pointer;
}

.engine-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 7px 16px;
  font-size: 12px;
  border-bottom: 1px solid var(--border-subtle);
}

.engine-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.engine-bar.llm {
  background: var(--success-bg);
  color: var(--success-text);
}

.engine-bar.rules {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.engine-config-btn {
  border: 1px solid currentColor;
  background: transparent;
  color: inherit;
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 11px;
  cursor: pointer;
}

.quick-prompts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 10px 16px;
  border-bottom: 1px solid var(--border-subtle);
}

.quick-prompts button {
  border: 1px solid var(--ai-border);
  background: var(--ai-surface);
  color: var(--accent-text);
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.chat-body {
  flex: 1;
  overflow-y: auto;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.msg.user {
  display: flex;
  justify-content: flex-end;
}

.msg.user .bubble {
  background: var(--accent);
  color: #fff;
}

.msg.assistant .bubble {
  background: var(--bg-subtle);
  color: var(--text-primary);
  border: 1px solid var(--border-subtle);
}

.bubble {
  max-width: 90%;
  padding: 10px 12px;
  border-radius: 10px;
  font-size: 13px;
  line-height: 1.55;
}

.bubble p {
  margin: 0;
  white-space: pre-wrap;
}

.msg-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.source-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: 6px;
  font-size: 11px;
  color: var(--text-muted);
}

.source-tag.ok {
  color: var(--success-text);
}

.source-tag.warn {
  color: var(--warning-text);
}

.citations {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.citation-card {
  text-align: left;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-primary);
  border-radius: 8px;
  padding: 8px 10px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.citation-card:hover:not(:disabled) {
  border-color: var(--accent);
}

.citation-card small {
  color: var(--text-muted);
  font-size: 11px;
}

.citation-card span {
  color: var(--text-secondary);
  font-size: 12px;
}

.thinking {
  font-size: 12px;
  color: var(--accent-text);
}

.footer {
  display: flex;
  gap: 8px;
  padding: 12px 16px;
  border-top: 1px solid var(--border-subtle);
}

.footer input {
  flex: 1;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
  outline: none;
}

.footer button {
  border: 0;
  background: var(--accent);
  color: #fff;
  border-radius: 8px;
  padding: 8px 16px;
  cursor: pointer;
}

.scope-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 16px;
  border-bottom: 1px solid var(--border-subtle);
  font-size: 12px;
  color: var(--text-muted);
}

.scope-select {
  flex: 1;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 6px;
  padding: 4px 8px;
  font-size: 12px;
}

.citation-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.citation-score {
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent-text);
  flex-shrink: 0;
}

.footer button:disabled {
  opacity: 0.5;
}
</style>
