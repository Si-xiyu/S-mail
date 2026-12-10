<script setup lang="ts">
import { AlertCircle, Bot, MessageSquarePlus, PlayCircle, RefreshCw, Send, Sparkles } from 'lucide-vue-next'
import { computed, nextTick, ref, watch } from 'vue'
import type { BotSessionDetail, BotSummary } from '../../types/mail'
import BotMessageBubble from './BotMessageBubble.vue'
import { sessionKindLabel } from './format'

const props = withDefaults(
  defineProps<{
    bot?: BotSummary | null
    session?: BotSessionDetail | null
    draft?: string
    loading?: boolean
    sending?: boolean
    sendError?: string | null
    loadError?: string | null
    warning?: string | null
    pendingMessage?: string
    allowCreate?: boolean
  }>(),
  {
    bot: null,
    session: null,
    draft: '',
    loading: false,
    sending: false,
    sendError: null,
    loadError: null,
    warning: null,
    pendingMessage: '',
    allowCreate: true
  }
)

const emit = defineEmits<{
  'update:draft': [value: string]
  send: []
  retrySend: []
  createSession: []
  retryLoad: []
}>()

const bodyRef = ref<HTMLElement | null>(null)
const isRun = computed(() => props.session?.kind === 'run')
const messages = computed(() => props.session?.messages ?? [])
const isBlank = computed(
  () => !!props.session && messages.value.length === 0 && !props.pendingMessage && !props.sending
)
const canSend = computed(() => !props.sending && !isRun.value && props.draft.trim().length > 0)

const onInput = (event: Event) => {
  emit('update:draft', (event.target as HTMLTextAreaElement).value)
}

const requestSend = () => {
  if (!canSend.value) return
  emit('send')
}

watch(
  () => [props.session?.id, messages.value.length, props.pendingMessage, props.sending],
  async () => {
    await nextTick()
    const body = bodyRef.value
    if (body && typeof body.scrollTo === 'function') {
      try {
        body.scrollTo({ top: body.scrollHeight, behavior: 'smooth' })
      } catch {
        // jsdom 等环境不实现滚动，忽略即可。
      }
    }
  }
)
</script>

<template>
  <section class="conversation-panel" aria-label="Bot 对话">
    <template v-if="bot">
      <header class="conversation-header">
        <span class="bot-avatar" aria-hidden="true">
          <Bot :size="17" :stroke-width="1.5" />
        </span>
        <div class="header-copy">
          <strong>{{ bot.name }}</strong>
          <small v-if="session">{{ session.title || '新对话' }}</small>
          <small v-else>开始一段新的对话</small>
        </div>
        <span v-if="session" class="kind-badge" :class="{ run: isRun }">
          <PlayCircle v-if="isRun" :size="11" :stroke-width="1.5" aria-hidden="true" />
          {{ sessionKindLabel(session.kind) }}<template v-if="isRun"> · 即将支持</template>
        </span>
      </header>

      <div ref="bodyRef" class="conversation-body">
        <div v-if="loading && !session" class="panel-state">
          <span class="spinner" aria-hidden="true" />
          正在加载会话…
        </div>

        <div v-else-if="loadError && !session" class="panel-state error" role="alert">
          <AlertCircle :size="22" :stroke-width="1.25" aria-hidden="true" />
          <span>{{ loadError }}</span>
          <button type="button" class="secondary-button" @click="emit('retryLoad')">
            <RefreshCw :size="13" :stroke-width="1.5" />
            重试
          </button>
        </div>

        <div v-else-if="!session" class="panel-state empty">
          <MessageSquarePlus :size="30" :stroke-width="1.25" aria-hidden="true" />
          <strong v-if="allowCreate">向 {{ bot.name }} 提问</strong>
          <strong v-else>自动运行记录即将支持</strong>
          <p v-if="allowCreate">新建对话后会在这里看到消息记录。也可以从中栏选择已有会话。</p>
          <p v-else>自动化流程的触发与运行记录将在后续版本开放，当前不提供创建入口。</p>
          <button v-if="allowCreate" type="button" class="primary-button" @click="emit('createSession')">
            <Sparkles :size="14" :stroke-width="1.5" />
            开始新对话
          </button>
        </div>

        <div v-else class="message-stack">
          <div v-if="isRun" class="readonly-banner" role="note">
            <PlayCircle :size="14" :stroke-width="1.5" aria-hidden="true" />
            自动运行记录为只读展示，创建与触发将在后续版本开放。
          </div>

          <div v-if="isBlank" class="blank-hint">
            <Sparkles :size="18" :stroke-width="1.25" aria-hidden="true" />
            <span>这是新对话的第一条消息，发送后将自动生成会话标题。</span>
          </div>

          <BotMessageBubble
            v-for="message in messages"
            :key="message.id"
            :message="message"
          />

          <div v-if="pendingMessage" class="message-row user pending">
            <div class="bubble">{{ pendingMessage }}</div>
          </div>

          <div v-if="sending" class="thinking" role="status">
            <span class="spinner" aria-hidden="true" />
            {{ bot.name }} 正在思考…
          </div>

          <div v-if="warning" class="inline-banner warning" role="status">
            <AlertCircle :size="13" :stroke-width="1.5" aria-hidden="true" />
            {{ warning }}
          </div>

          <div v-if="sendError" class="inline-banner error" role="alert">
            <AlertCircle :size="13" :stroke-width="1.5" aria-hidden="true" />
            <span>{{ sendError }} 输入内容已保留。</span>
            <button type="button" class="text-button" :disabled="sending" @click="emit('retrySend')">
              <RefreshCw :size="12" :stroke-width="1.5" />
              重试
            </button>
          </div>
        </div>
      </div>

      <footer v-if="session && !isRun" class="composer">
        <textarea
          :value="draft"
          rows="1"
          placeholder="输入消息，Enter 发送，Shift + Enter 换行"
          :disabled="sending"
          @input="onInput"
          @keydown.enter.exact.prevent="requestSend"
        />
        <button
          type="button"
          class="send-button"
          :disabled="!canSend"
          aria-label="发送消息"
          @click="requestSend"
        >
          <Send :size="15" :stroke-width="1.5" />
          发送
        </button>
      </footer>
      <footer v-else-if="session" class="composer readonly">
        自动运行记录不可回复。
      </footer>
    </template>

    <div v-else class="panel-state empty">
      <Bot :size="30" :stroke-width="1.25" aria-hidden="true" />
      <strong>选择一个 Bot</strong>
      <p>左侧 Bot 列表中的会话会显示在这里。</p>
    </div>
  </section>
</template>

<style scoped>
.conversation-panel {
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-surface);
}

.conversation-header {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-surface);
}

.bot-avatar {
  flex: 0 0 auto;
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  background: var(--bg-subtle);
  color: var(--text-secondary);
}

.header-copy {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.header-copy strong {
  color: var(--text-primary);
  font-size: 13px;
  line-height: 18px;
  font-weight: 600;
}

.header-copy small {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-secondary);
  font-size: 11px;
}

.kind-badge {
  flex: 0 0 auto;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--bg-subtle);
  color: var(--text-secondary);
  font-size: 10px;
}

.kind-badge.run {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.conversation-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px;
}

.message-stack {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.readonly-banner,
.inline-banner {
  display: flex;
  align-items: center;
  gap: 6px;
  border-radius: var(--radius-sm);
  padding: 7px 10px;
  font-size: 12px;
  line-height: 1.5;
}

.readonly-banner,
.inline-banner.warning {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.inline-banner.error {
  background: var(--danger-soft);
  color: var(--danger-strong);
}

.inline-banner.error span {
  flex: 1;
}

.blank-hint {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 7px 10px;
  border: 1px dashed var(--border-strong);
  border-radius: var(--radius-sm);
  color: var(--text-tertiary);
  font-size: 12px;
}

.message-row {
  display: flex;
  width: 100%;
}

.message-row.user {
  justify-content: flex-end;
}

.message-row .bubble {
  max-width: min(78%, 680px);
  padding: 10px 13px;
  border-radius: var(--radius-lg);
  background: var(--bg-subtle);
  color: var(--text-primary);
  font-size: 13px;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.message-row.pending .bubble {
  opacity: 0.72;
}

.thinking {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--text-secondary);
  font-size: 12px;
}

.text-button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: currentColor;
  font-size: 12px;
  text-decoration: underline;
  cursor: pointer;
  padding: 0;
}

.panel-state {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 9px;
  padding: 28px;
  color: var(--text-tertiary);
  text-align: center;
}

.panel-state strong {
  color: var(--text-secondary);
  font-size: 14px;
  font-weight: 600;
}

.panel-state p {
  max-width: 360px;
  font-size: 12px;
  line-height: 1.6;
}

.panel-state.error {
  color: var(--danger);
}

.primary-button,
.secondary-button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-top: 4px;
  padding: 7px 12px;
  border-radius: var(--radius-sm);
  font-size: 12px;
  cursor: pointer;
}

.primary-button {
  border: 0;
  background: var(--accent);
  color: var(--accent-contrast);
}

.secondary-button {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
}

.composer {
  flex: 0 0 auto;
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 10px 14px;
  border-top: 1px solid var(--border);
  background: var(--bg-surface);
}

.composer textarea {
  flex: 1;
  min-height: 36px;
  max-height: 140px;
  resize: vertical;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-md);
  background: var(--bg-panel);
  color: var(--text-primary);
  padding: 8px 10px;
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.5;
}

.composer textarea:focus {
  outline: none;
  border-color: var(--accent);
}

.composer.readonly {
  justify-content: center;
  color: var(--text-tertiary);
  font-size: 12px;
}

.send-button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 8px 13px;
  border: 0;
  border-radius: var(--radius-md);
  background: var(--accent);
  color: var(--accent-contrast);
  font-size: 13px;
  cursor: pointer;
}

.send-button:disabled {
  background: var(--bg-subtle);
  color: var(--text-tertiary);
  cursor: not-allowed;
}

.spinner {
  width: 12px;
  height: 12px;
  border: 1.5px solid var(--border-strong);
  border-top-color: var(--text-tertiary);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
