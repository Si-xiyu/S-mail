<script setup lang="ts">
import { ElMessage } from 'element-plus'
import type { FormInstance } from 'element-plus'
import { Columns2, KeyRound, Mail, Moon, Sparkles, Sun } from 'lucide-vue-next'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useTheme } from '../composables/useTheme'
import { useMailStore } from '../stores/mailStore'

const router = useRouter()
const mailStore = useMailStore()
const { isDark, toggleTheme } = useTheme()
const formRef = ref<FormInstance>()

const form = ref({
  email: '',
  password: ''
})

const loading = ref(false)

const rules = {
  email: [
    { required: true, message: '请输入邮箱地址', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const handleLogin = async () => {
  if (!formRef.value) return

  await formRef.value.validate(async (valid) => {
    if (!valid) return

    loading.value = true
    try {
      await mailStore.login(form.value.email, form.value.password)
      ElMessage.success('登录成功')
      router.push('/mail')
    } catch (error) {
      const errorMsg = error instanceof Error ? error.message : '登录失败'
      ElMessage.error(errorMsg)
    } finally {
      loading.value = false
    }
  })
}

const goToRegister = () => {
  router.push('/auth/register')
}

const fillDemoAccount = (email: string) => {
  form.value.email = email
  form.value.password = 'Password123!'
}
</script>

<template>
  <div class="auth-shell">
    <button
      type="button"
      class="theme-corner-btn"
      :title="isDark ? '切换浅色模式' : '切换深色模式'"
      @click="toggleTheme()"
    >
      <Sun v-if="isDark" :size="16" />
      <Moon v-else :size="16" />
    </button>

    <aside class="brand-pane">
      <div class="brand-content">
        <div class="brand-badge">
          <span class="brand-icon"><Mail :size="18" /></span>
          <strong>SmartMail</strong>
          <span class="ver-tag">AI Workspace</span>
        </div>

        <h1>更专注、更聪明的<br />下一代智能邮件工作台</h1>
        <p class="lead">
          融合极简三栏阅读体验、个人 BYOK 加密大模型与静默发信质检，让每天的邮件处理更轻松有序。
        </p>

        <div class="feature-list">
          <div class="feature-item">
            <span class="feat-icon"><KeyRound :size="16" /></span>
            <div>
              <strong>BYOK 个人密钥安全隔离</strong>
              <small>支持 DeepSeek / 通义千问 / OpenAI / 本地 Ollama，AES-GCM 加密保存</small>
            </div>
          </div>
          <div class="feature-item">
            <span class="feat-icon"><Sparkles :size="16" /></span>
            <div>
              <strong>AI 写信、润色与静默发信检查</strong>
              <small>一句话起草、多风格改写、每日收件箱简报与防漏传附件提醒</small>
            </div>
          </div>
          <div class="feature-item">
            <span class="feat-icon"><Columns2 :size="16" /></span>
            <div>
              <strong>三栏分屏阅读 · 深浅色双主题</strong>
              <small>高效悬停标星/已读/删除，支持一键切回纯净基础邮箱模式</small>
            </div>
          </div>
        </div>
      </div>
    </aside>

    <main class="form-pane">
      <div class="auth-card">
        <div class="card-head">
          <h2>欢迎回来</h2>
          <p>登录你的 SmartMail 账号继续使用</p>
        </div>

        <el-form ref="formRef" :model="form" :rules="rules" @keyup.enter="handleLogin">
          <el-form-item prop="email">
            <el-input
              v-model="form.email"
              placeholder="邮箱地址"
              clearable
              type="email"
              size="large"
            />
          </el-form-item>

          <el-form-item prop="password">
            <el-input
              v-model="form.password"
              placeholder="密码"
              type="password"
              show-password
              clearable
              size="large"
            />
          </el-form-item>

          <el-button type="primary" size="large" :loading="loading" @click="handleLogin" class="submit-btn">
            登 录
          </el-button>
        </el-form>

        <div class="switch-link">
          <span>还没有账户？</span>
          <el-button link @click="goToRegister" type="primary">去注册</el-button>
        </div>

        <div class="demo-box">
          <p>快速体验演示账号（密码：<code>Password123!</code>）</p>
          <div class="demo-buttons">
            <button type="button" @click="fillDemoAccount('demo@smartmail.local')">demo@smartmail.local</button>
            <button type="button" @click="fillDemoAccount('teacher@smartmail.local')">teacher@smartmail.local</button>
            <button type="button" @click="fillDemoAccount('alice@smartmail.local')">alice@smartmail.local</button>
          </div>
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.auth-shell {
  min-height: 100vh;
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  background: var(--bg-app);
  color: var(--text-primary);
  position: relative;
}

.theme-corner-btn {
  position: fixed;
  top: 18px;
  right: 18px;
  z-index: 20;
  width: 34px;
  height: 34px;
  border-radius: 9px;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  display: grid;
  place-items: center;
  cursor: pointer;
}

.brand-pane {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 48px 56px;
  background-color: var(--bg-sidebar);
  background-image:
    radial-gradient(circle at 18% 22%, rgba(79, 70, 229, 0.14), transparent 45%),
    radial-gradient(circle at 82% 80%, rgba(139, 92, 246, 0.11), transparent 42%);
  border-right: 1px solid var(--border-subtle);
}

.brand-content {
  max-width: 460px;
}

.brand-badge {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 24px;
}

.brand-icon {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: var(--accent);
  color: #fff;
  display: grid;
  place-items: center;
}

.brand-badge strong {
  font-size: 18px;
  letter-spacing: -0.02em;
}

.ver-tag {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent-text);
}

.brand-content h1 {
  font-size: 30px;
  line-height: 1.3;
  font-weight: 700;
  letter-spacing: -0.025em;
  color: var(--text-primary);
  margin-bottom: 14px;
}

.lead {
  font-size: 14px;
  line-height: 1.7;
  color: var(--text-secondary);
  margin-bottom: 28px;
}

.feature-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.feature-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 11px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
}

.feat-icon {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: var(--accent-soft);
  color: var(--accent-text);
  display: grid;
  place-items: center;
  flex-shrink: 0;
}

.feature-item strong {
  display: block;
  font-size: 13px;
  color: var(--text-primary);
}

.feature-item small {
  display: block;
  font-size: 12px;
  color: var(--text-muted);
  margin-top: 2px;
}

.form-pane {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 24px;
}

.auth-card {
  width: 100%;
  max-width: 400px;
  padding: 34px 32px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  border-radius: 14px;
  box-shadow: var(--shadow-md);
}

.card-head {
  margin-bottom: 24px;
}

.card-head h2 {
  font-size: 22px;
  font-weight: 700;
  color: var(--text-primary);
  margin-bottom: 6px;
}

.card-head p {
  font-size: 13px;
  color: var(--text-muted);
}

:deep(.el-form-item) {
  margin-bottom: 16px;
}

.submit-btn {
  width: 100%;
  font-size: 15px;
  font-weight: 600;
  margin-top: 4px;
}

.switch-link {
  margin-top: 16px;
  text-align: center;
  font-size: 13px;
  color: var(--text-muted);
}

.demo-box {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px dashed var(--border-default);
  text-align: center;
  font-size: 12px;
  color: var(--text-muted);
}

.demo-box p {
  margin-bottom: 10px;
}

.demo-box code {
  background: var(--bg-subtle);
  color: var(--text-primary);
  padding: 1px 6px;
  border-radius: 4px;
}

.demo-buttons {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 6px;
}

.demo-buttons button {
  border: 1px solid var(--ai-border);
  background: var(--accent-soft);
  color: var(--accent-text);
  border-radius: 7px;
  padding: 5px 9px;
  font-size: 11.5px;
  cursor: pointer;
}

.demo-buttons button:hover {
  border-color: var(--accent);
}

@media (max-width: 900px) {
  .auth-shell {
    grid-template-columns: 1fr;
  }

  .brand-pane {
    display: none;
  }
}
</style>
