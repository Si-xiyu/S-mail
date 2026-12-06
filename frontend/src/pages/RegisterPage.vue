<script setup lang="ts">
import { ElMessage } from 'element-plus'
import type { FormInstance } from 'element-plus'
import { Mail, Moon, ShieldCheck, Sparkles, Sun } from 'lucide-vue-next'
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
  username: '',
  password: '',
  confirmPassword: ''
})

const loading = ref(false)

const validatePassword = (rule: any, value: any, callback: any) => {
  if (value === '') {
    callback(new Error('请输入确认密码'))
  } else if (value !== form.value.password) {
    callback(new Error('两次输入密码不一致'))
  } else {
    callback()
  }
}

const rules = {
  email: [
    { required: true, message: '请输入邮箱地址', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 2, max: 20, message: '用户名长度在 2 到 20 个字符之间', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, message: '密码长度至少为 6 个字符', trigger: 'blur' }
  ],
  confirmPassword: [{ validator: validatePassword, trigger: 'blur' }]
}

const handleRegister = async () => {
  if (!formRef.value) return

  await formRef.value.validate(async (valid) => {
    if (!valid) return

    loading.value = true
    try {
      await mailStore.register(form.value.email, form.value.username, form.value.password)
      ElMessage.success('注册成功，正在跳转...')
      router.push('/mail')
    } catch (error) {
      ElMessage.error(error instanceof Error ? error.message : '注册失败，请稍后重试')
    } finally {
      loading.value = false
    }
  })
}

const goToLogin = () => {
  router.push('/auth/login')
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

        <h1>创建属于你的<br />智能邮箱账号</h1>
        <p class="lead">
          注册后即可体验站内高速收发、自定义标签体系与可随时切换的 AI 智能工作台。
        </p>

        <div class="feature-list">
          <div class="feature-item">
            <span class="feat-icon"><Sparkles :size="16" /></span>
            <div>
              <strong>开箱即用的双模式体验</strong>
              <small>未填 API Key 可使用内置规则引擎，填入个人 Key 秒切真实大模型</small>
            </div>
          </div>
          <div class="feature-item">
            <span class="feat-icon"><ShieldCheck :size="16" /></span>
            <div>
              <strong>安全可靠的数据隔离</strong>
              <small>钓鱼风险识别、附件安全校验与每用户独立加密存储</small>
            </div>
          </div>
        </div>
      </div>
    </aside>

    <main class="form-pane">
      <div class="auth-card">
        <div class="card-head">
          <h2>创建账户</h2>
          <p>填写以下信息完成 SmartMail 注册</p>
        </div>

        <el-form ref="formRef" :model="form" :rules="rules" @keyup.enter="handleRegister">
          <el-form-item prop="email">
            <el-input
              v-model="form.email"
              placeholder="邮箱地址"
              clearable
              type="email"
              size="large"
            />
          </el-form-item>

          <el-form-item prop="username">
            <el-input
              v-model="form.username"
              placeholder="用户名"
              clearable
              size="large"
            />
          </el-form-item>

          <el-form-item prop="password">
            <el-input
              v-model="form.password"
              placeholder="密码（至少 6 个字符）"
              type="password"
              show-password
              clearable
              size="large"
            />
          </el-form-item>

          <el-form-item prop="confirmPassword">
            <el-input
              v-model="form.confirmPassword"
              placeholder="确认密码"
              type="password"
              show-password
              clearable
              size="large"
            />
          </el-form-item>

          <el-button type="primary" size="large" :loading="loading" @click="handleRegister" class="submit-btn">
            注 册
          </el-button>
        </el-form>

        <div class="switch-link">
          <span>已有账户？</span>
          <el-button link @click="goToLogin" type="primary">去登录</el-button>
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

@media (max-width: 900px) {
  .auth-shell {
    grid-template-columns: 1fr;
  }

  .brand-pane {
    display: none;
  }
}
</style>
