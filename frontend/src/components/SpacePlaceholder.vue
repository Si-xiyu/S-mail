<script setup lang="ts">
import { AtSign, Bot, Bell, Layers } from 'lucide-vue-next'
import { computed } from 'vue'
import type { Component } from 'vue'

const props = defineProps<{
  space: 'agent-mail' | 'bots' | 'notifications'
}>()

const content = computed(() => {
  const map = {
    'agent-mail': {
      title: 'Agent Mail',
      left: 'Agent 地址',
      description: '按 Agent 地址审阅收件箱与已发送邮件。地址树与筛选将在后续任务接入。',
      icon: AtSign
    },
    bots: {
      title: 'Bots',
      left: 'Bot 列表',
      description: '查看 Bot 的会话与自动运行记录。会话存储与接口准备好后在此接入。',
      icon: Bot
    },
    notifications: {
      title: '通知',
      left: '通知分类',
      description: '审批、连接失败与安全事项将集中在这里处理。通知条目流接口就绪后接入。',
      icon: Bell
    }
  } satisfies Record<string, { title: string; left: string; description: string; icon: Component }>
  return map[props.space]
})
</script>

<template>
  <section class="placeholder" :aria-label="content.title">
    <aside class="placeholder-range">
      <header>
        <h1>{{ content.title }}</h1>
      </header>
      <div class="range-empty">
        <Layers :size="16" :stroke-width="1.5" aria-hidden="true" />
        <span>{{ content.left }}</span>
      </div>
    </aside>

    <div class="placeholder-list">
      <header class="list-title">{{ content.title }}</header>
      <div class="empty-body">
        <component :is="content.icon" :size="28" :stroke-width="1.25" aria-hidden="true" />
        <p>{{ content.description }}</p>
      </div>
    </div>

    <div class="placeholder-detail" aria-hidden="true">
      <span>选择左侧范围后，这里显示详情</span>
    </div>
  </section>
</template>

<style scoped>
.placeholder {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: grid;
  grid-template-columns: var(--range-width) minmax(320px, 1fr) var(--detail-width);
  background: var(--bg-app);
  overflow: hidden;
}

.placeholder-range,
.placeholder-list,
.placeholder-detail {
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-panel);
}

.placeholder-range {
  border-right: 1px solid var(--border);
}

.placeholder-range header {
  padding: 16px 14px 12px;
}

.placeholder-range h1 {
  font-size: 15px;
  line-height: 22px;
  font-weight: 600;
  color: var(--text-primary);
}

.range-empty {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0 8px;
  padding: 8px 9px;
  border-radius: var(--radius-sm);
  color: var(--text-tertiary);
  font-size: 12px;
}

.placeholder-list {
  border-right: 1px solid var(--border);
}

.list-title {
  padding: 16px 16px 12px;
  border-bottom: 1px solid var(--border);
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 600;
}

.empty-body {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 32px;
  color: var(--text-tertiary);
  text-align: center;
}

.empty-body p {
  max-width: 320px;
  font-size: 12px;
  line-height: 1.6;
}

.placeholder-detail {
  align-items: center;
  justify-content: center;
  background: var(--bg-surface);
  color: var(--text-tertiary);
  font-size: 12px;
  padding: 24px;
  text-align: center;
}
</style>
