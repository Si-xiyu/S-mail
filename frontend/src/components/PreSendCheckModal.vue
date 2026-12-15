<script setup lang="ts">
import { Bot, Settings, ShieldAlert } from 'lucide-vue-next'
import type { PreSendCheckResponse } from '../types/mail'

defineProps<{
  visible: boolean
  result: PreSendCheckResponse | null
}>()

const emit = defineEmits<{
  apply: []
  edit: []
  sendAnyway: []
}>()

const severityLabel = (sev: string) => {
  if (sev === 'HIGH') return '重要提醒'
  if (sev === 'LOW') return '建议'
  return '注意'
}
</script>

<template>
  <div v-if="visible && result" class="presend-overlay" @click.self="emit('edit')">
    <div class="presend-modal" role="dialog" aria-label="发送前 AI 检查提醒">
      <header class="presend-header">
        <div>
          <strong>
            <ShieldAlert :size="14" :stroke-width="1.5" aria-hidden="true" />
            发送前 AI 检查提醒
          </strong>
          <small>检测到以下可能需要确认或优化的地方</small>
        </div>
        <span class="engine-badge">
          <Bot v-if="result.mode === 'llm'" :size="11" :stroke-width="1.5" aria-hidden="true" />
          <Settings v-else :size="11" :stroke-width="1.5" aria-hidden="true" />
          {{ result.mode === 'llm' ? (result.model || 'LLM') : '规则检查' }}
        </span>
      </header>

      <ul class="issue-list">
        <li v-for="(issue, idx) in result.issues" :key="idx" class="issue-item" :class="issue.severity.toLowerCase()">
          <span class="sev-pill">{{ severityLabel(issue.severity) }}</span>
          <div class="issue-body">
            <strong>{{ issue.message }}</strong>
            <p v-if="issue.suggestion">{{ issue.suggestion }}</p>
          </div>
        </li>
      </ul>

      <div v-if="result.suggestedSubject || result.suggestedContent" class="suggestion-box">
        <span class="suggestion-label">AI 修改建议预览：</span>
        <div v-if="result.suggestedSubject" class="suggested-subject">
          主题：{{ result.suggestedSubject }}
        </div>
        <pre v-if="result.suggestedContent" class="suggested-content">{{ result.suggestedContent }}</pre>
      </div>

      <footer class="presend-footer">
        <button
          v-if="result.suggestedSubject || result.suggestedContent"
          type="button"
          class="btn-apply"
          @click="emit('apply')"
        >
          一键采纳修改
        </button>
        <button type="button" class="btn-edit" @click="emit('edit')">返回编辑</button>
        <button type="button" class="btn-send" @click="emit('sendAnyway')">忽略并直接发送</button>
      </footer>
    </div>
  </div>
</template>

<style scoped>
.presend-overlay {
  position: fixed;
  inset: 0;
  z-index: 900;
  background: var(--shadow-overlay);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
}

.presend-modal {
  width: min(520px, 95vw);
  max-height: 85vh;
  overflow-y: auto;
  background: var(--bg-surface);
  border-radius: 12px;
  padding: 18px 20px;
  box-shadow: 0 18px 45px var(--shadow-overlay);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.presend-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
}

.presend-header strong,
.engine-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.presend-header strong {
  font-size: 15px;
  color: var(--text-primary);
}

.presend-header small {
  display: block;
  color: var(--text-secondary);
  font-size: 12px;
  margin-top: 2px;
}

.engine-badge {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: var(--radius-xs);
  background: var(--bg-subtle);
  color: var(--text-secondary);
  white-space: nowrap;
}

.issue-list {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.issue-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--warning-soft);
  border: 1px solid var(--warning);
  font-size: 13px;
}

.issue-item.high {
  background: var(--danger-soft);
  border-color: var(--danger);
}

.sev-pill {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--border);
  white-space: nowrap;
}

.issue-body p {
  margin: 4px 0 0;
  color: var(--text-secondary);
  font-size: 12px;
}

.suggestion-box {
  background: var(--bg-panel);
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 12px;
}

.suggestion-label {
  display: block;
  font-weight: 600;
  color: var(--text-secondary);
  margin-bottom: 6px;
}

.suggested-subject {
  font-weight: 600;
  margin-bottom: 6px;
  color: var(--text-primary);
}

.suggested-content {
  margin: 0;
  white-space: pre-wrap;
  font-family: inherit;
  color: var(--text-secondary);
  max-height: 150px;
  overflow-y: auto;
}

.presend-footer {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 4px;
}

.presend-footer button {
  border-radius: 7px;
  padding: 7px 14px;
  font-size: 13px;
  cursor: pointer;
}

.btn-apply {
  border: 0;
  background: var(--text-primary);
  color: var(--bg-surface);
}

.btn-edit {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
}

.btn-send {
  border: 1px solid var(--warning);
  background: var(--warning-soft);
  color: var(--warning-strong);
}
</style>
