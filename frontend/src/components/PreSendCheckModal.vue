<script setup lang="ts">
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
          <strong>🛡 发送前 AI 检查提醒</strong>
          <small>检测到以下可能需要确认或优化的地方</small>
        </div>
        <span class="engine-badge">
          {{ result.mode === 'llm' ? `🤖 ${result.model || 'LLM'}` : '⚙ 规则检查' }}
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
  background: rgba(15, 23, 42, 0.36);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
}

.presend-modal {
  width: min(520px, 95vw);
  max-height: 85vh;
  overflow-y: auto;
  background: #fff;
  border-radius: 12px;
  padding: 18px 20px;
  box-shadow: 0 18px 45px rgba(15, 23, 42, 0.24);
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

.presend-header strong {
  font-size: 15px;
  color: #111827;
}

.presend-header small {
  display: block;
  color: #6b7280;
  font-size: 12px;
  margin-top: 2px;
}

.engine-badge {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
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
  background: #fffbeb;
  border: 1px solid #fde68a;
  font-size: 13px;
}

.issue-item.high {
  background: #fef2f2;
  border-color: #fecaca;
}

.sev-pill {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: rgba(0, 0, 0, 0.06);
  white-space: nowrap;
}

.issue-body p {
  margin: 4px 0 0;
  color: #4b5563;
  font-size: 12px;
}

.suggestion-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 12px;
}

.suggestion-label {
  display: block;
  font-weight: 600;
  color: #334155;
  margin-bottom: 6px;
}

.suggested-subject {
  font-weight: 600;
  margin-bottom: 6px;
  color: #1e293b;
}

.suggested-content {
  margin: 0;
  white-space: pre-wrap;
  font-family: inherit;
  color: #334155;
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
  background: #4f46e5;
  color: #fff;
}

.btn-edit {
  border: 1px solid #d1d5db;
  background: #fff;
  color: #374151;
}

.btn-send {
  border: 1px solid #f59e0b;
  background: #fffbeb;
  color: #b45309;
}
</style>
