<script setup lang="ts">
import { AtSign, Plus, RefreshCw } from 'lucide-vue-next'

const emit = defineEmits<{
  openSettings: []
  refresh: []
}>()
</script>

<template>
  <section class="agent-mail-empty" aria-label="还没有 Agent 邮箱">
    <div class="empty-card">
      <span class="empty-mark" aria-hidden="true">
        <AtSign :size="26" :stroke-width="1.25" />
      </span>
      <h1>还没有 Agent 邮箱</h1>
      <p>
        Agent Mail 只展示 provider 为 NATIVE 的地址。创建一个 SMail 原生邮箱后，
        Agent 收发的邮件会集中出现在这里。
      </p>
      <p class="empty-hint">设置 → 邮箱账号 → 创建或管理原生邮箱</p>
      <div class="empty-actions">
        <button
          type="button"
          class="primary"
          data-action="create-agent-mailbox"
          @click="emit('openSettings')"
        >
          <Plus :size="14" :stroke-width="1.5" aria-hidden="true" />
          去设置创建 Agent 邮箱
        </button>
        <button type="button" class="secondary" @click="emit('refresh')">
          <RefreshCw :size="14" :stroke-width="1.5" aria-hidden="true" />
          刷新
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.agent-mail-empty {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: grid;
  place-items: center;
  padding: 32px;
  background: var(--bg-app);
}

.empty-card {
  width: min(440px, 100%);
  padding: 32px 28px;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg-surface);
  box-shadow: var(--shadow-overlay);
  text-align: center;
}

.empty-mark {
  width: 52px;
  height: 52px;
  margin: 0 auto 16px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--bg-subtle);
  color: var(--text-secondary);
}

h1 {
  margin: 0;
  color: var(--text-primary);
  font-size: 18px;
}

p {
  margin: 10px 0 0;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.7;
}

.empty-hint {
  margin-top: 6px;
  color: var(--text-tertiary);
  font-family: var(--font-mono);
  font-size: 11px;
}

.empty-actions {
  margin-top: 20px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  flex-wrap: wrap;
}

.empty-actions button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 8px 14px;
  border-radius: var(--radius-md);
  font-size: 12px;
  cursor: pointer;
}

.empty-actions .primary {
  border: 0;
  background: var(--accent);
  color: var(--accent-contrast);
}

.empty-actions .primary:hover {
  background: var(--accent-strong);
}

.empty-actions .secondary {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
}

.empty-actions .secondary:hover {
  background: var(--bg-hover);
}
</style>
