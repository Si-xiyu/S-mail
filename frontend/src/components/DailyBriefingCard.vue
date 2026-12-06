<script setup lang="ts">
import { ElMessage } from 'element-plus'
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
        <span class="title">✨ 今日 AI 简报 & 待办</span>
        <span v-if="briefing" class="summary-chip">
          {{ briefing.mailCount }} 封近期邮件 · {{ briefing.unreadCount }} 未读 · {{ briefing.todos.length }} 项待办
        </span>
        <span v-else class="hint">按需生成收件箱摘要与待办清单</span>
      </div>
      <div class="bar-actions">
        <span v-if="briefing" class="mode-tag" :class="briefing.mode === 'llm' ? 'llm' : 'rules'">
          {{ briefing.mode === 'llm' ? `🤖 ${briefing.model}` : '⚙ 规则模式' }}
        </span>
        <button type="button" class="gen-btn" :disabled="loading" @click="generate">
          {{ loading ? '生成中…' : briefing ? '🔄 刷新简报' : '生成今日简报' }}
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
        <strong>📌 重点要闻</strong>
        <ul>
          <li v-for="(h, idx) in briefing.highlights" :key="idx">{{ h }}</li>
        </ul>
      </div>

      <div v-if="briefing.todos.length" class="section">
        <strong>✅ 待办事项（点击跳转邮件）</strong>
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
            <small v-if="todo.deadline" class="deadline">⏰ {{ todo.deadline }}</small>
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.briefing-card {
  margin: 10px 14px 4px;
  border: 1px solid #e0e7ff;
  border-radius: 10px;
  background: linear-gradient(180deg, #f8faff 0%, #ffffff 100%);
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
  color: #312e81;
}

.summary-chip {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
}

.hint {
  font-size: 12px;
  color: #6b7280;
}

.bar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mode-tag {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 999px;
}

.mode-tag.llm {
  background: #ecfdf5;
  color: #047857;
}

.mode-tag.rules {
  background: #fef3c7;
  color: #b45309;
}

.gen-btn {
  border: 0;
  border-radius: 7px;
  padding: 5px 11px;
  font-size: 12px;
  background: #4f46e5;
  color: #fff;
  cursor: pointer;
}

.gen-btn:disabled {
  opacity: 0.6;
}

.toggle-btn {
  border: 1px solid #d1d5db;
  background: #fff;
  color: #374151;
  border-radius: 6px;
  padding: 4px 9px;
  font-size: 12px;
  cursor: pointer;
}

.briefing-body {
  padding: 0 14px 12px;
  border-top: 1px solid #eef2ff;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.overview {
  margin: 10px 0 0;
  font-size: 13px;
  color: #1f2937;
  line-height: 1.5;
}

.fallback-note {
  font-size: 12px;
  color: #92400e;
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 6px;
  padding: 5px 10px;
}

.section strong {
  display: block;
  font-size: 12px;
  color: #374151;
  margin-bottom: 5px;
}

.section ul {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
  color: #4b5563;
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
  border: 1px solid #e5e7eb;
  background: #fff;
  border-radius: 7px;
  padding: 6px 10px;
  cursor: pointer;
  font-size: 12px;
  color: #111827;
}

.todo-item:hover:not(:disabled) {
  border-color: #6366f1;
  background: #f5f3ff;
}

.prio-pill {
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #f3f4f6;
  color: #374151;
}

.prio-pill.urgent {
  background: #fee2e2;
  color: #b91c1c;
}

.prio-pill.high {
  background: #fef3c7;
  color: #b45309;
}

.todo-title {
  flex: 1;
}

.deadline {
  color: #6b7280;
  font-size: 11px;
}
</style>
