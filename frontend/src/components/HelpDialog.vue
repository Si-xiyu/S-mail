<script setup lang="ts">
defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
}>()
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="SmartMail 使用指南与常见问题"
    width="560px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="help-content">
      <section>
        <h4>核心工作流</h4>
        <ul>
          <li><strong>三栏极简工作台</strong>：宽屏默认三栏分屏阅读（左侧导航、中间邮件列表、右侧详情与助手），顶部支持一键切换分屏/列表视图与浅色/深色模式。</li>
          <li><strong>站内邮件收发</strong>：支持收件人（TO）、抄送（CC）、密送（BCC）、会话线程、本地草稿自动保存与悬停快捷标星/已读/删除。</li>
          <li><strong>高级搜索与批量操作</strong>：顶部支持按发件人、文件夹、分类、已读状态与日期范围组合筛选；勾选复选框可批量已读/标星/移动/删除。</li>
        </ul>
      </section>

      <section>
        <h4>AI 工作台模式（支持个人 BYOK API Key）</h4>
        <ul>
          <li><strong>自定义大模型</strong>：在「系统设置 → AI 插件配置」填入自己的 DeepSeek / 通义千问 / 硅基流动 / OpenAI / Ollama 接口即可启用真实大模型推理。</li>
          <li><strong>AI 写作与发信质检</strong>：写信弹窗与回复框提供 AI 写邮件与润色改写；点击发送时静默检查漏传附件、错别字与礼仪风险。</li>
          <li><strong>今日简报与助手</strong>：收件箱顶部可按需生成今日 AI 简报与可跳转待办；详情页与全局助手支持上下文问答及确认卡片执行操作。</li>
        </ul>
      </section>

      <section>
        <h4>默认演示账号</h4>
        <p>账号：<code>demo@smartmail.local</code> / <code>teacher@smartmail.local</code> / <code>alice@smartmail.local</code></p>
        <p>统一密码：<code>Password123!</code></p>
      </section>
    </div>

    <template #footer>
      <button type="button" class="done-btn" @click="emit('update:modelValue', false)">知道了</button>
    </template>
  </el-dialog>
</template>

<style scoped>
.help-content {
  display: flex;
  flex-direction: column;
  gap: 14px;
  font-size: 13px;
  color: var(--text-secondary);
  line-height: 1.65;
}

h4 {
  margin: 0 0 6px;
  color: var(--text-primary);
  font-size: 14px;
}

ul {
  margin: 0;
  padding-left: 18px;
}

p {
  margin: 2px 0;
}

code {
  background: var(--bg-subtle);
  color: var(--text-primary);
  padding: 1px 6px;
  border-radius: 4px;
}

.done-btn {
  border: 0;
  background: var(--accent);
  color: #fff;
  padding: 8px 18px;
  border-radius: 8px;
  cursor: pointer;
}
</style>
