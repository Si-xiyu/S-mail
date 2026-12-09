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
          <li><strong>站内邮件收发</strong>：支持收件人（TO）、抄送（CC）、密送（BCC）、会话线程与本地自动保存草稿。</li>
          <li><strong>附件体验</strong>：写信时选择文件即刻上传为待绑定附件，发送时自动绑定，详情页一键安全下载。</li>
          <li><strong>高级搜索与批量操作</strong>：顶部支持按发件人、文件夹、分类、已读状态与日期范围组合筛选；勾选列表复选框可批量已读/标星/删除。</li>
        </ul>
      </section>

      <section>
        <h4>AI 工作台模式（可随时开关）</h4>
        <ul>
          <li><strong>自动分析管道</strong>：收信后后台异步生成摘要、分类、Junk 判断、优先级和钓鱼风险提示，不阻塞邮件投递。</li>
          <li><strong>当前邮件助手</strong>：在邮件详情抽屉中，可一键生成回复草稿、追问待办事项，或通过交互式确认卡片修改优先级/分类。</li>
          <li><strong>基础模式降级</strong>：在“设置 → AI 插件配置”关闭 AI Plugin 后，系统自动切回纯净的基础邮箱模式。</li>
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
  color: var(--text-primary);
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
  background: var(--bg-hover);
  padding: 1px 6px;
  border-radius: 4px;
}

.done-btn {
  border: 0;
  background: var(--text-primary);
  color: var(--bg-surface);
  padding: 8px 18px;
  border-radius: 8px;
  cursor: pointer;
}
</style>
