<script setup lang="ts">
import { Bot, KeyRound, Plus, RefreshCw } from 'lucide-vue-next'
import { computed } from 'vue'
import type { BotSummary } from '../../types/mail'

const props = withDefaults(
  defineProps<{
    bots: BotSummary[]
    selectedBotId?: string | null
    loading?: boolean
    error?: string | null
  }>(),
  { selectedBotId: null, loading: false, error: null }
)

const emit = defineEmits<{
  selectBot: [botId: string]
  retry: []
}>()

const selectedBot = computed(
  () => props.bots.find(bot => bot.id === props.selectedBotId) ?? null
)
</script>

<template>
  <aside class="range-panel" aria-label="Bot 列表">
    <header class="panel-header">
      <h1>Bots</h1>
      <button
        type="button"
        class="icon-button"
        disabled
        title="新建 Bot 即将支持"
        aria-label="新建 Bot（即将支持）"
      >
        <Plus :size="15" :stroke-width="1.5" />
      </button>
    </header>

    <div class="bot-list" role="list">
      <button
        v-for="bot in bots"
        :key="bot.id"
        type="button"
        class="bot-row"
        :class="{ active: bot.id === selectedBotId }"
        role="listitem"
        :aria-current="bot.id === selectedBotId ? 'true' : undefined"
        @click="emit('selectBot', bot.id)"
      >
        <span class="bot-avatar" aria-hidden="true">
          <Bot :size="16" :stroke-width="1.5" />
        </span>
        <span class="bot-copy">
          <strong>{{ bot.name }}</strong>
          <small v-if="bot.description">{{ bot.description }}</small>
        </span>
      </button>

      <div v-if="loading && !bots.length" class="list-state">
        <span class="spinner" aria-hidden="true" />
        正在加载 Bot…
      </div>

      <div v-else-if="error && !bots.length" class="list-state error" role="alert">
        <span>{{ error }}</span>
        <button type="button" class="text-button" @click="emit('retry')">
          <RefreshCw :size="13" :stroke-width="1.5" />
          重试
        </button>
      </div>

      <div v-else-if="!bots.length" class="list-state">暂无可用 Bot</div>
    </div>

    <section v-if="selectedBot" class="bot-detail" aria-label="Bot 详情">
      <h2>{{ selectedBot.name }}</h2>
      <p v-if="selectedBot.description">{{ selectedBot.description }}</p>
      <div class="detail-row">
        <KeyRound :size="13" :stroke-width="1.5" aria-hidden="true" />
        <span>可访问的邮箱由 Mail Key 绑定决定，可在设置 › Agent 中查看。</span>
      </div>
    </section>
  </aside>
</template>

<style scoped>
.range-panel {
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-panel);
  border-right: 1px solid var(--border);
}

.panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 16px 14px 10px;
}

.panel-header h1 {
  color: var(--text-primary);
  font-size: 15px;
  line-height: 22px;
  font-weight: 600;
}

.icon-button {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
}

.icon-button:disabled {
  color: var(--text-tertiary);
  cursor: not-allowed;
}

.bot-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 2px 8px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.bot-row {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  width: 100%;
  padding: 8px 9px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
}

.bot-row:hover {
  background: var(--bg-hover);
}

.bot-row.active {
  background: var(--bg-hover);
}

.bot-avatar {
  flex: 0 0 auto;
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  background: var(--bg-subtle);
  color: var(--text-secondary);
}

.bot-row.active .bot-avatar {
  background: var(--bg-surface);
  color: var(--text-primary);
}

.bot-copy {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.bot-copy strong {
  font-size: 13px;
  font-weight: 600;
  line-height: 18px;
}

.bot-copy small {
  color: var(--text-secondary);
  font-size: 11px;
  line-height: 1.5;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.list-state {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 12px 9px;
  color: var(--text-tertiary);
  font-size: 12px;
}

.list-state.error {
  flex-direction: column;
  align-items: flex-start;
  color: var(--danger);
}

.text-button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--text-primary);
  font-size: 12px;
  padding: 0;
  text-decoration: underline;
  cursor: pointer;
}

.spinner {
  width: 11px;
  height: 11px;
  border: 1.5px solid var(--border-strong);
  border-top-color: var(--text-tertiary);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

.bot-detail {
  flex: 0 0 auto;
  margin: 8px;
  padding: 11px 10px;
  border-top: 1px solid var(--border);
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.bot-detail h2 {
  color: var(--text-secondary);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.bot-detail p {
  color: var(--text-tertiary);
  font-size: 11px;
  line-height: 1.55;
}

.detail-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  color: var(--text-tertiary);
  font-size: 11px;
  line-height: 1.5;
}

.detail-row svg {
  flex: 0 0 auto;
  margin-top: 1px;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
