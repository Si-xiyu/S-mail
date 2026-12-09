<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Bot, Clock, ListChecks, Newspaper, RefreshCw, Settings } from 'lucide-vue-next'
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
  <section class="briefing-card">
    <div class="briefing-bar">
      <div class="bar-left" @click="briefing && (expanded = !expanded)">
        <span class="title">
          <Bot :size="14" :stroke-width="1.5" aria-hidden="true" />
          今日 AI 简报 & 待办
        </span>
        <span v-if="briefing" class="summary-chip">
          {{ briefing.mailCount }} 封近期邮件 · {{ briefing.unreadCount }} 未读 · {{ briefing.todos.length }} 项待办
        </span>
        <span v-else class="hint">按需生成收件箱摘要与待办清单</span>
      </div>
      <div class="bar-actions">
        <span v-if="briefing" class="mode-tag" :class="briefing.mode === 'llm' ? 'llm' : 'rules'">
          <Bot v-if="briefing.mode === 'llm'" :size="11" :stroke-width="1.5" aria-hidden="true" />
          <Settings v-else :size="11" :stroke-width="1.5" aria-hidden="true" />
          {{ briefing.mode === 'llm' ? briefing.model : '规则模式' }}
        </span>
        <button type="button" class="gen-btn" :disabled="loading" @click="generate">
          <RefreshCw v-if="briefing" :size="12" :stroke-width="1.5" aria-hidden="true" />
          {{ loading ? '生成中…' : briefing ? '刷新简报' : '生成今日简报' }}
        </button>
        <button v-if="briefing" type="button" class="toggle-btn" @click="expanded = !expanded">
          {{ expanded ? '收起' : '展开' }}
        </button>
      </div>
    </div>

    <div v-if="briefing && expanded" class="briefing-body">
      <p class="overview">{{ briefing.overview }}</p>

      <div v-if="briefing.mode !== 'llm' && briefing.fallbackReason && briefing.fallbackReason !== '未配置 API Key'" class="fallback-note">
        模型调用失败已自动降级：{{ briefing.fallbackReason }}
      </div>

      <div v-if="briefing.highlights.length" class="section">
        <strong>
          <Newspaper :size="13" :stroke-width="1.5" aria-hidden="true" />
          重点要闻
        </strong>
        <ul>
          <li v-for="(h, idx) in briefing.highlights" :key="idx">{{ h }}</li>
        </ul>
      </div>

      <div v-if="briefing.todos.length" class="section">
        <strong>
          <ListChecks :size="13" :stroke-width="1.5" aria-hidden="true" />
          待办事项（点击跳转邮件）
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
              <Clock :size="11" :stroke-width="1.5" aria-hidden="true" />
              {{ todo.deadline }}
            </small>
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.briefing-card {
  margin: 10px 14px 4px;
  border: 1px solid var(--accent-soft);
  border-radius: 10px;
  background: var(--bg-surface);
}

.briefing-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 14px;
  flex-wrap: wrap;
}

.bar-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  cursor: pointer;
}

.title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.summary-chip {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--accent-soft);
  color: var(--text-primary);
}

.hint {
  font-size: 12px;
  color: var(--text-secondary);
}

.bar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mode-tag {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: var(--radius-xs);
}

.mode-tag.llm {
  background: var(--success-soft);
  color: var(--success-strong);
}

.mode-tag.rules {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.gen-btn {
  border: 0;
  border-radius: 7px;
  padding: 5px 11px;
  font-size: 12px;
  background: var(--text-primary);
  color: var(--bg-surface);
  cursor: pointer;
}

.gen-btn:disabled {
  opacity: 0.6;
}

.toggle-btn {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
  border-radius: 6px;
  padding: 4px 9px;
  font-size: 12px;
  cursor: pointer;
}

.briefing-body {
  padding: 0 14px 12px;
  border-top: 1px solid var(--accent-soft);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.overview {
  margin: 10px 0 0;
  font-size: 13px;
  color: var(--text-primary);
  line-height: 1.5;
}

.fallback-note {
  font-size: 12px;
  color: var(--warning-strong);
  background: var(--warning-soft);
  border: 1px solid var(--warning);
  border-radius: 6px;
  padding: 5px 10px;
}

.section strong {
  display: block;
  font-size: 12px;
  color: var(--text-primary);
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
  gap: 8px;
  text-align: left;
  border: 1px solid var(--border);
  background: var(--bg-surface);
  border-radius: 7px;
  padding: 6px 10px;
  cursor: pointer;
  font-size: 12px;
  color: var(--text-primary);
}

.todo-item:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--accent-soft);
}

.prio-pill {
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--bg-hover);
  color: var(--text-primary);
}

.prio-pill.urgent {
  background: var(--danger-soft);
  color: var(--danger);
}

.prio-pill.high {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.todo-title {
  flex: 1;
}

.deadline {
  color: var(--text-secondary);
  font-size: 11px;
}

.title,
.mode-tag,
.gen-btn,
.section strong,
.deadline {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
</style>
