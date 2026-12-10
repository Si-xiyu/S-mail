<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import type {
  BotMessageView,
  BotSessionDetail,
  BotSessionFilter,
  BotSessionSummary,
  BotSummary
} from '../types/mail'
import BotConversation from '../views/bots/BotConversation.vue'
import BotListPanel from '../views/bots/BotListPanel.vue'
import BotSessionList from '../views/bots/BotSessionList.vue'

const props = withDefaults(
  defineProps<{
    initialBotId?: string | null
    initialSessionId?: number | null
  }>(),
  { initialBotId: null, initialSessionId: null }
)

const emit = defineEmits<{
  selectBot: [botId: string]
  selectSession: [sessionId: number, botId: string, replace: boolean]
  filterChange: [filter: BotSessionFilter]
}>()

const bots = ref<BotSummary[]>([])
const botsLoading = ref(false)
const botsError = ref<string | null>(null)
const selectedBotId = ref<string | null>(props.initialBotId || null)

const sessions = ref<BotSessionSummary[]>([])
const filter = ref<BotSessionFilter>('all')
const sessionsLoading = ref(false)
const sessionsError = ref<string | null>(null)

const selectedSessionId = ref<number | null>(props.initialSessionId ?? null)
const sessionDetail = ref<BotSessionDetail | null>(null)
const detailLoading = ref(false)
const detailError = ref<string | null>(null)

const creatingSession = ref(false)
const draft = ref('')
const sending = ref(false)
const sendError = ref<string | null>(null)
const sendWarning = ref<string | null>(null)
const pendingMessage = ref('')

// 旧聊天接口的 action session 字符串，必须与 C2 的 botSessionId 分开。
const actionSessionId = ref(newActionSessionId())
const pendingInitialSessionId = ref<number | null>(props.initialSessionId ?? null)

let botsToken = 0
let sessionsToken = 0
let detailToken = 0

const selectedBot = computed(
  () => bots.value.find(bot => bot.id === selectedBotId.value) ?? null
)

function newActionSessionId(): string {
  return `bot_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 8)}`
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

function toSummary(detail: BotSessionDetail): BotSessionSummary {
  const last = detail.messages[detail.messages.length - 1]
  return {
    id: detail.id,
    botId: detail.botId,
    title: detail.title,
    kind: detail.kind,
    preview: last ? last.content.slice(0, 80) : null,
    lastMessageRole: last?.role ?? null,
    lastMessageAt: detail.lastMessageAt,
    createdAt: detail.createdAt,
    updatedAt: detail.updatedAt
  }
}

function resetConversation() {
  selectedSessionId.value = null
  sessionDetail.value = null
  detailError.value = null
  draft.value = ''
  sendError.value = null
  sendWarning.value = null
  pendingMessage.value = ''
  detailToken += 1
}

async function loadBots() {
  const token = ++botsToken
  botsLoading.value = true
  botsError.value = null
  try {
    const list = await apiClient.listBots()
    if (token !== botsToken) return
    bots.value = list

    const preferred =
      (props.initialBotId && list.some(bot => bot.id === props.initialBotId) ? props.initialBotId : null)
      ?? (selectedBotId.value && list.some(bot => bot.id === selectedBotId.value) ? selectedBotId.value : null)
      ?? list[0]?.id
      ?? null

    if (preferred !== selectedBotId.value) {
      selectedBotId.value = preferred
      resetConversation()
    }
    if (preferred) {
      await loadSessions({ autoSelect: true })
    }
  } catch (error) {
    if (token !== botsToken) return
    botsError.value = errorMessage(error, '加载 Bot 列表失败')
  } finally {
    if (token === botsToken) botsLoading.value = false
  }
}

async function selectBot(botId: string) {
  if (!botId) return
  if (botId === selectedBotId.value) {
    if (!sessions.value.length) await loadSessions({ autoSelect: true })
    return
  }
  selectedBotId.value = botId
  resetConversation()
  pendingInitialSessionId.value = null
  emit('selectBot', botId)
  await loadSessions({ autoSelect: true })
}

async function loadSessions(options: { autoSelect?: boolean } = {}) {
  const botId = selectedBotId.value
  if (!botId) return
  const token = ++sessionsToken
  sessionsLoading.value = true
  sessionsError.value = null

  try {
    const list = await apiClient.listBotSessions(botId, filter.value)
    if (token !== sessionsToken || botId !== selectedBotId.value) return
    sessions.value = list

    const preferred = pendingInitialSessionId.value
    if (preferred !== null && list.some(session => session.id === preferred)) {
      pendingInitialSessionId.value = null
      await selectSession(preferred, true)
      return
    }

    if (selectedSessionId.value !== null && list.some(session => session.id === selectedSessionId.value)) {
      return
    }

    if (options.autoSelect !== false && list.length) {
      await selectSession(list[0].id, true)
      return
    }

    if (selectedSessionId.value !== null) {
      resetConversation()
    }
  } catch (error) {
    if (token !== sessionsToken) return
    sessions.value = []
    sessionsError.value = errorMessage(error, '加载会话列表失败')
  } finally {
    if (token === sessionsToken) sessionsLoading.value = false
  }
}

async function selectSession(sessionId: number, replace = false) {
  const changingSession = selectedSessionId.value !== sessionId
  if (changingSession) {
    draft.value = ''
    sendError.value = null
    sendWarning.value = null
    pendingMessage.value = ''
    actionSessionId.value = newActionSessionId()
  }
  selectedSessionId.value = sessionId
  detailLoading.value = true
  detailError.value = null
  const token = ++detailToken

  try {
    const detail = await apiClient.getBotSession(sessionId)
    if (token !== detailToken || selectedSessionId.value !== sessionId) return
    sessionDetail.value = detail
    emit('selectSession', sessionId, detail.botId, replace)
  } catch (error) {
    if (token !== detailToken) return
    sessionDetail.value = null
    detailError.value = errorMessage(error, '加载会话失败')
  } finally {
    if (token === detailToken) detailLoading.value = false
  }
}

async function createSession(): Promise<BotSessionDetail | null> {
  const botId = selectedBotId.value
  if (!botId) return null
  const detail = await apiClient.createBotSession(botId, { kind: 'chat' })
  sessions.value = [toSummary(detail), ...sessions.value.filter(session => session.id !== detail.id)]
  selectedSessionId.value = detail.id
  sessionDetail.value = detail
  detailError.value = null
  detailLoading.value = false
  detailToken += 1
  actionSessionId.value = newActionSessionId()
  return detail
}

async function startNewSession() {
  if (!selectedBotId.value || creatingSession.value) return
  creatingSession.value = true
  sessionsError.value = null
  sendError.value = null
  sendWarning.value = null
  pendingMessage.value = ''
  if (filter.value !== 'all') {
    filter.value = 'all'
    emit('filterChange', 'all')
  }

  try {
    const detail = await createSession()
    if (!detail) return
    draft.value = ''
    emit('selectSession', detail.id, detail.botId, false)
    await loadSessions({ autoSelect: false })
  } catch (error) {
    sessionsError.value = errorMessage(error, '新建会话失败')
  } finally {
    creatingSession.value = false
  }
}

async function refreshDetail(sessionId: number) {
  const token = ++detailToken
  try {
    const detail = await apiClient.getBotSession(sessionId)
    if (token !== detailToken || selectedSessionId.value !== sessionId) return
    sessionDetail.value = detail
    detailError.value = null
  } catch {
    // 保留发送成功后先展示的本地消息，刷新失败不覆盖用户刚看到的内容。
  }
}

async function sendMessage() {
  const botId = selectedBotId.value
  const message = draft.value.trim()
  if (!botId || !message || sending.value) return

  sending.value = true
  sendError.value = null
  sendWarning.value = null
  pendingMessage.value = message

  try {
    if (!sessionDetail.value || selectedSessionId.value !== sessionDetail.value.id) {
      const created = await createSession()
      if (!created) throw new Error('无法创建会话')
    }
    const session = sessionDetail.value
    if (!session) throw new Error('无法创建会话')

    const targetSessionId = session.id
    const res = await apiClient.chatWithAgent({
      sessionId: actionSessionId.value || newActionSessionId(),
      scope: 'GLOBAL',
      message,
      botSessionId: targetSessionId
    })

    const persistedSessionId =
      typeof res.botSessionId === 'number' ? res.botSessionId : targetSessionId
    const now = new Date().toISOString()
    const userMessage: BotMessageView = {
      id: -Date.now(),
      role: 'user',
      content: message,
      createdAt: now
    }
    const assistantMessage: BotMessageView = {
      id: -Date.now() - 1,
      role: 'assistant',
      content: res.answer || '（Bot 未返回内容）',
      toolCalls: res.toolCalls,
      createdAt: now
    }
    const base = sessionDetail.value?.id === persistedSessionId
      ? sessionDetail.value
      : session
    selectedSessionId.value = persistedSessionId
    sessionDetail.value = {
      ...base,
      id: persistedSessionId,
      messages: [...base.messages, userMessage, assistantMessage],
      lastMessageAt: now,
      updatedAt: now
    }

    draft.value = ''
    pendingMessage.value = ''

    if (res.retryable) {
      sendWarning.value = '回复已生成，但助手消息未能完整保存；刷新后以服务端记录为准。'
      await loadSessions({ autoSelect: false })
      return
    }

    await Promise.all([refreshDetail(persistedSessionId), loadSessions({ autoSelect: false })])
  } catch (error) {
    // 失败时保留输入内容，重试会继续使用当前 Bot 会话。
    sendError.value = errorMessage(error, '发送失败，请稍后重试')
  } finally {
    sending.value = false
    pendingMessage.value = ''
  }
}

async function handleFilter(next: BotSessionFilter) {
  if (filter.value === next) return
  filter.value = next
  emit('filterChange', next)
  await loadSessions({ autoSelect: true })
}

function retrySessions() {
  void loadSessions({ autoSelect: true })
}

function retryDetail() {
  if (selectedSessionId.value !== null) {
    void selectSession(selectedSessionId.value)
    return
  }
  void loadSessions({ autoSelect: true })
}

watch(
  () => props.initialBotId,
  value => {
    if (!value || value === selectedBotId.value) return
    void selectBot(value)
  }
)

watch(
  () => props.initialSessionId,
  value => {
    if (value === null || value === undefined || value === selectedSessionId.value) return
    if (filter.value === 'run') filter.value = 'all'
    pendingInitialSessionId.value = value
    void loadSessions({ autoSelect: true })
  }
)

onMounted(() => {
  void loadBots()
})
</script>

<template>
  <section class="bots-space" aria-label="Bots 空间">
    <BotListPanel
      :bots="bots"
      :selected-bot-id="selectedBotId"
      :loading="botsLoading"
      :error="botsError"
      @select-bot="selectBot"
      @retry="loadBots"
    />

    <BotSessionList
      :sessions="sessions"
      :filter="filter"
      :selected-session-id="selectedSessionId"
      :loading="sessionsLoading"
      :error="sessionsError"
      :creating="creatingSession"
      :bot-name="selectedBot?.name || ''"
      @update:filter="handleFilter"
      @select-session="selectSession"
      @create-session="startNewSession"
      @retry="retrySessions"
    />

    <BotConversation
      :bot="selectedBot"
      :session="sessionDetail"
      :draft="draft"
      :loading="detailLoading"
      :sending="sending"
      :send-error="sendError"
      :load-error="detailError"
      :warning="sendWarning"
      :pending-message="pendingMessage"
      :allow-create="filter !== 'run'"
      @update:draft="draft = $event"
      @send="sendMessage"
      @retry-send="sendMessage"
      @create-session="startNewSession"
      @retry-load="retryDetail"
    />
  </section>
</template>

<style scoped>
.bots-space {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: grid;
  grid-template-columns: var(--range-width) minmax(300px, 380px) minmax(0, 1fr);
  background: var(--bg-app);
  overflow: hidden;
}

@media (max-width: 1100px) {
  .bots-space {
    grid-template-columns: var(--range-width) minmax(280px, 330px) minmax(0, 1fr);
  }
}
</style>
