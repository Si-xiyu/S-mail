<script setup lang="ts">
import { Bot, Mail, PenSquare, Settings, Sparkles } from 'lucide-vue-next'
import { computed } from 'vue'
import { useMailStore } from '../stores/mailStore'

const emit = defineEmits<{
  composeClick: []
  globalAgentClick: []
  settingsClick: []
}>()

const mailStore = useMailStore()

const engineSummary = computed(() => {
  if (!mailStore.aiEnabled) return '基础邮箱模式'
  if (mailStore.agentHealth?.llmConfigured) {
    return `${mailStore.agentHealth.provider} · ${mailStore.agentHealth.model}`
  }
  return '规则引擎模式（未配置 API Key）'
})
</script>

<template>
  <section class="empty-reading-pane">
    <div class="empty-card">
      <div class="emblem">
        <Mail :size="26" :stroke-width="1.75" />
      </div>
      <h2>选择一封邮件开始阅读</h2>
      <p class="subtitle">
        当前列表共 <strong>{{ mailStore.total }}</strong> 封邮件，未读 <strong>{{ mailStore.unreadCount }}</strong> 封。
      </p>

      <div class="engine-pill" :class="mailStore.agentHealth?.llmConfigured ? 'llm' : 'rules'">
        <Bot :size="14" />
        <span>{{ engineSummary }}</span>
      </div>

      <div class="quick-grid">
        <button type="button" class="quick-card primary" @click="emit('composeClick')">
          <PenSquare :size="17" />
          <div>
            <strong>撰写新邮件</strong>
            <small>支持 AI 写邮件与发送前检查</small>
          </div>
        </button>

        <button
          v-if="mailStore.aiEnabled"
          type="button"
          class="quick-card"
          @click="emit('globalAgentClick')"
        >
          <Sparkles :size="17" />
          <div>
            <strong>问全邮箱助手</strong>
            <small>跨全邮箱检索与综合归纳</small>
          </div>
        </button>

        <button type="button" class="quick-card" @click="emit('settingsClick')">
          <Settings :size="17" />
          <div>
            <strong>模型与系统设置</strong>
            <small>配置个人 API Key 与外观偏好</small>
          </div>
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.empty-reading-pane {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--bg-app);
  padding: 28px;
  overflow-y: auto;
}

.empty-card {
  width: min(460px, 100%);
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  border-radius: 14px;
  padding: 28px 24px;
  text-align: center;
  box-shadow: var(--shadow-sm);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

.emblem {
  width: 52px;
  height: 52px;
  border-radius: 14px;
  background: var(--accent-soft);
  color: var(--accent);
  display: grid;
  place-items: center;
  margin-bottom: 4px;
}

h2 {
  font-size: 17px;
  font-weight: 600;
  color: var(--text-primary);
}

.subtitle {
  font-size: 13px;
  color: var(--text-muted);
}

.subtitle strong {
  color: var(--text-primary);
}

.engine-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  padding: 4px 11px;
  border-radius: 999px;
  margin: 4px 0 8px;
}

.engine-pill.llm {
  background: var(--success-bg);
  color: var(--success-text);
}

.engine-pill.rules {
  background: var(--bg-subtle);
  color: var(--text-secondary);
}

.quick-grid {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 4px;
}

.quick-card {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  text-align: left;
  padding: 11px 14px;
  border-radius: 10px;
  border: 1px solid var(--border-subtle);
  background: var(--bg-surface);
  color: var(--text-primary);
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, transform 0.12s ease;
}

.quick-card:hover {
  border-color: var(--border-strong);
  background: var(--bg-hover);
}

.quick-card.primary {
  border-color: var(--ai-border);
  background: var(--ai-bg);
}

.quick-card.primary svg {
  color: var(--accent);
}

.quick-card strong {
  display: block;
  font-size: 13px;
  font-weight: 600;
}

.quick-card small {
  display: block;
  font-size: 12px;
  color: var(--text-muted);
  margin-top: 1px;
}
</style>
