<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {
  ArrowUpRight,
  Bot,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock,
  Pin,
  RefreshCw,
  Sliders,
  Sparkles
} from 'lucide-vue-next'
import { computed, ref } from 'vue'
import { useMailStore } from '../stores/mailStore'

const emit = defineEmits<{
  selectMail: [itemId: number]
}>()

const mailStore = useMailStore()
const expanded = ref(false)

const briefing = computed(() => mailStore.dailyBriefing)
const loading = computed(() => mailStore.briefingLoading)

const generate = async () => {
  try {
    await mailStore.generateDailyBriefing()
    expanded.value = true
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '生成简报失败')
  }
}

const openTodo = (mailItemId?: number | null) => {
  if (typeof mailItemId === 'number') {
    emit('selectMail', mailItemId)
  }
}

const priorityLabel = (priority: string) => {
  const map: Record<string, string> = { URGENT: '紧急', HIGH: '高', NORMAL: '普通', LOW: '低' }
  return map[priority] || priority
}
</script>

<template>
  <section class="briefing-card" :class="{ 'ai-pulse': loading }">
    <div class="briefing-bar">
      <div class="bar-left" @click="briefing && (expanded = !expanded)">
        <span class="title">
          <Sparkles :size="14" />
          <span>今日 AI 简报 & 待办</span>
        </span>
        <span v-if="briefing" class="summary-chip">
          {{ briefing.mailCount }} 封 · {{ briefing.unreadCount }} 未读 · {{ briefing.todos.length }} 待办
        </span>
        <span v-else class="hint">按需汇总收件箱要闻与待办</span>
      </div>
      <div class="bar-actions">
        <span v-if="briefing" class="mode-tag" :class="briefing.mode === 'llm' ? 'llm' : 'rules'">
          <Bot v-if="briefing.mode === 'llm'" :size="11" />
          <Sliders v-else :size="11" />
          <span>{{ briefing.mode === 'llm' ? briefing.model : '规则模式' }}</span>
        </span>
        <button type="button" class="gen-btn" :disabled="loading" @click="generate">
          <RefreshCw v-if="briefing || loading" :size="12" :class="{ spinning: loading }" />
          <Sparkles v-else :size="12" />
          <span>{{ loading ? '生成中…' : briefing ? '刷新' : '生成简报' }}</span>
        </button>
        <button v-if="briefing" type="button" class="toggle-btn" @click="expanded = !expanded">
          <ChevronUp v-if="expanded" :size="13" />
          <ChevronDown v-else :size="13" />
          <span>{{ expanded ? '收起' : '展开' }}</span>
        </button>
      </div>
    </div>

    <div v-if="briefing && expanded" class="briefing-body">
      <p class="overview">{{ briefing.overview }}</p>

      <div v-if="briefing.mode !== 'llm' && briefing.fallbackReason && briefing.fallbackReason !== '未配置 API Key'" class="fallback-note">
        模型调用失败已自动降级：{{ briefing.fallbackReason }}
      </div>

      <div v-if="briefing.highlights.length" class="section">
        <strong class="section-label">
          <Pin :size="12" /> 重点要闻
        </strong>
        <ul>
          <li v-for="(h, idx) in briefing.highlights" :key="idx">{{ h }}</li>
        </ul>
      </div>

      <div v-if="briefing.todos.length" class="section">
        <strong class="section-label">
          <CheckCircle2 :size="12" /> 待办事项（点击跳转）
        </strong>
        <div class="todo-list">
          <button
            v-for="(todo, idx) in briefing.todos"
            :key="idx"
            type="button"
            class="todo-item"
            :disabled="!todo.mailItemId"
            @click="openTodo(todo.mailItemId)"
          >
            <span class="prio-pill" :class="todo.priority.toLowerCase()">{{ priorityLabel(todo.priority) }}</span>
            <span class="todo-title">{{ todo.title }}</span>
            <small v-if="todo.deadline" class="deadline">
              <Clock :size="11" /> {{ todo.deadline }}
            </small>
            <ArrowUpRight v-if="todo.mailItemId" :size="13" class="jump-icon" />
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.briefing-card {
  margin: 10px 12px 6px;
  border: 1px solid var(--ai-border);
  border-radius: 10px;
  background: var(--ai-bg);
}

.briefing-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 9px 12px;
  flex-wrap: wrap;
}

.bar-left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  cursor: pointer;
}

.title {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  font-weight: 600;
  color: var(--accent-text);
}

.summary-chip {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent-text);
}

.hint {
  font-size: 12px;
  color: var(--text-muted);
}

.bar-actions {
  display: flex;
  align-items: center;
  gap: 6px;
}

.mode-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 999px;
}

.mode-tag.llm {
  background: var(--success-bg);
  color: var(--success-text);
}

.mode-tag.rules {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.gen-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  border-radius: 7px;
  padding: 5px 10px;
  font-size: 12px;
  font-weight: 500;
  background: var(--accent);
  color: #fff;
  cursor: pointer;
}

.gen-btn:disabled {
  opacity: 0.6;
}

.spinning {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.toggle-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 6px;
  padding: 4px 8px;
  font-size: 12px;
  cursor: pointer;
}

.briefing-body {
  padding: 0 12px 12px;
  border-top: 1px solid var(--ai-border);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.overview {
  margin: 10px 0 0;
  font-size: 12.5px;
  color: var(--text-primary);
  line-height: 1.55;
}

.fallback-note {
  font-size: 12px;
  color: var(--warning-text);
  background: var(--warning-bg);
  border: 1px solid var(--warning-border);
  border-radius: 6px;
  padding: 5px 10px;
}

.section-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--text-secondary);
  margin-bottom: 5px;
}

.section ul {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
  color: var(--text-secondary);
  line-height: 1.6;
}

.todo-list {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.todo-item {
  display: flex;
  align-items: center;
  gap: 7px;
  text-align: left;
  border: 1px solid var(--border-subtle);
  background: var(--bg-surface);
  border-radius: 8px;
  padding: 6px 10px;
  cursor: pointer;
  font-size: 12px;
  color: var(--text-primary);
  transition: border-color 0.14s ease, background-color 0.14s ease;
}

.todo-item:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--bg-hover);
}

.prio-pill {
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--bg-subtle);
  color: var(--text-secondary);
  flex-shrink: 0;
}

.prio-pill.urgent {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.prio-pill.high {
  background: var(--warning-bg);
  color: var(--warning-text);
}

.todo-title {
  flex: 1;
}

.deadline {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  color: var(--text-muted);
  font-size: 11px;
  flex-shrink: 0;
}

.jump-icon {
  color: var(--text-muted);
  flex-shrink: 0;
}
</style>
