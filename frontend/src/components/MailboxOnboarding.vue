<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { KeyRound, Mail, Plus, ShieldCheck, Sparkles } from 'lucide-vue-next'
import { computed, ref } from 'vue'
import { useMailStore } from '../stores/mailStore'

const mailStore = useMailStore()

const prefix = ref('')
const displayName = ref(mailStore.user?.name || '')
const inviteCode = ref('')
const provisioning = ref(false)

const domain = computed(() => mailStore.mailDomain || 'smartmail.local')

const gmailDescriptor = computed(() =>
  mailStore.providerDescriptors.find(d => d.providerType === 'GMAIL')
)

const imapDescriptor = computed(() =>
  mailStore.providerDescriptors.find(d => d.providerType === 'IMAP_SMTP')
)

const handleProvision = async () => {
  const cleanPrefix = prefix.value.trim().toLowerCase()
  if (cleanPrefix.length < 2) {
    ElMessage.warning('请输入至少 2 位字符的邮箱前缀')
    return
  }
  provisioning.value = true
  try {
    const created = await mailStore.provisionSmartMailAccount({
      prefix: cleanPrefix,
      displayName: displayName.value.trim() || undefined,
      inviteCode: inviteCode.value.trim() || undefined
    })
    ElMessage.success(`已开通自有邮箱：${created.emailAddress}`)
    prefix.value = ''
    inviteCode.value = ''
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '开通邮箱失败')
  } finally {
    provisioning.value = false
  }
}
</script>

<template>
  <div class="onboarding-shell">
    <div class="onboarding-card">
      <header class="onboarding-hero">
        <div class="hero-badge">
          <Sparkles :size="14" />
          <span>SmartMail 统一收件箱</span>
        </div>
        <h1>连接你的第一个邮箱账户</h1>
        <p>
          你已注册 SmartMail 应用账号（<strong>{{ mailStore.user?.email }}</strong>）。
          你可以一键开通专属自有域名邮箱，或准备接入你的真实外部邮箱。
        </p>
      </header>

      <div class="provider-grid">
        <!-- 1. SmartMail 自有域名邮箱（立即可用） -->
        <section class="provider-card featured">
          <div class="card-top">
            <div class="icon-wrap primary">
              <Mail :size="18" />
            </div>
            <span class="phase-pill ready">Phase 1 · 立即可用</span>
          </div>
          <h3>开通 SmartMail 自有邮箱</h3>
          <p class="card-desc">自定义地址前缀，立即拥有站内专属收发信地址，并支持后续绑定多个邮箱。</p>

          <form class="provision-form" @submit.prevent="handleProvision">
            <label class="field-label">
              <span>邮箱地址</span>
              <div class="address-input-row">
                <input
                  v-model="prefix"
                  type="text"
                  placeholder="例如 myname"
                  autocomplete="off"
                />
                <span class="domain-suffix">@{{ domain }}</span>
              </div>
            </label>

            <label class="field-label">
              <span>发件显示名称（可选）</span>
              <input v-model="displayName" type="text" placeholder="例如 李明轩" />
            </label>

            <label class="field-label">
              <span>开通邀请码（实例未启用可留空）</span>
              <input v-model="inviteCode" type="text" placeholder="选填" />
            </label>

            <button
              type="submit"
              class="provision-btn"
              :disabled="provisioning || !mailStore.selfProvisionEnabled"
            >
              <Plus :size="15" />
              <span>{{ provisioning ? '正在开通…' : '立即开通并进入收件箱' }}</span>
            </button>
          </form>
        </section>

        <!-- 2. Gmail OAuth 2.0（Phase 2 接入） -->
        <section class="provider-card muted-card">
          <div class="card-top">
            <div class="icon-wrap gmail">
              <ShieldCheck :size="18" />
            </div>
            <span class="phase-pill upcoming">{{ gmailDescriptor?.capabilities?.phaseHint || 'Phase 2 接入中' }}</span>
          </div>
          <h3>{{ gmailDescriptor?.capabilities?.displayName || 'Gmail (OAuth 2.0)' }}</h3>
          <p class="card-desc">
            {{ gmailDescriptor?.capabilities?.description || '通过 Google 官方 OAuth 2.0 授权接入个人或企业 Gmail，实时同步标签、会话线程与附件。' }}
          </p>
          <ul class="cap-list">
            <li>支持 Google OAuth 2.0 安全授权与刷新</li>
            <li>支持 History API 增量同步与多标签映射</li>
          </ul>
          <button type="button" class="upcoming-btn" disabled>
            Phase 2 OAuth 接入准备中
          </button>
        </section>

        <!-- 3. QQ 邮箱 / IMAP·SMTP（Phase 3 接入） -->
        <section class="provider-card muted-card">
          <div class="card-top">
            <div class="icon-wrap qq">
              <KeyRound :size="18" />
            </div>
            <span class="phase-pill upcoming">{{ imapDescriptor?.capabilities?.phaseHint || 'Phase 3 接入中' }}</span>
          </div>
          <h3>{{ imapDescriptor?.capabilities?.displayName || 'QQ 邮箱 / IMAP·SMTP' }}</h3>
          <p class="card-desc">
            {{ imapDescriptor?.capabilities?.description || '使用 QQ 邮箱地址与 16 位授权码通过加密 IMAP/SMTP 连接真实收发历史邮件与文件夹。' }}
          </p>
          <ul class="cap-list">
            <li>仅使用邮箱授权码（不收集真实 QQ 密码）</li>
            <li>支持 UID 增量同步、文件夹与附件收发</li>
          </ul>
          <button type="button" class="upcoming-btn" disabled>
            Phase 3 IMAP/SMTP 接入准备中
          </button>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
.onboarding-shell {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 28px 24px;
  background: var(--bg-app);
}

.onboarding-card {
  width: 100%;
  max-width: 980px;
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.onboarding-hero {
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

.hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  color: var(--accent-text);
  background: var(--accent-soft);
}

.onboarding-hero h1 {
  margin: 0;
  font-size: 26px;
  font-weight: 700;
  color: var(--text-primary);
}

.onboarding-hero p {
  margin: 0;
  max-width: 620px;
  font-size: 14px;
  line-height: 1.6;
  color: var(--text-secondary);
}

.provider-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

@media (max-width: 900px) {
  .provider-grid {
    grid-template-columns: 1fr;
  }
}

.provider-card {
  background: var(--bg-surface);
  border: 1px solid var(--border-default);
  border-radius: 14px;
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  box-shadow: var(--shadow-sm);
}

.provider-card.featured {
  border-color: var(--accent);
  box-shadow: var(--shadow-md);
}

.provider-card.muted-card {
  opacity: 0.9;
}

.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.icon-wrap {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.icon-wrap.primary {
  background: var(--accent-soft);
  color: var(--accent-text);
}

.icon-wrap.gmail {
  background: rgba(239, 68, 68, 0.12);
  color: #dc2626;
}

.icon-wrap.qq {
  background: rgba(14, 165, 233, 0.12);
  color: #0284c7;
}

.phase-pill {
  font-size: 11px;
  font-weight: 600;
  padding: 3px 9px;
  border-radius: 999px;
}

.phase-pill.ready {
  background: var(--success-bg);
  color: var(--success-text);
}

.phase-pill.upcoming {
  background: var(--bg-subtle);
  color: var(--text-muted);
}

.provider-card h3 {
  margin: 0;
  font-size: 16px;
  color: var(--text-primary);
}

.card-desc {
  margin: 0;
  font-size: 13px;
  line-height: 1.55;
  color: var(--text-secondary);
}

.provision-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 4px;
}

.field-label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: var(--text-secondary);
}

.field-label input {
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--border-default);
  background: var(--bg-input);
  color: var(--text-primary);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
}

.address-input-row {
  display: flex;
  align-items: stretch;
  border: 1px solid var(--border-default);
  border-radius: 8px;
  overflow: hidden;
  background: var(--bg-input);
}

.address-input-row input {
  border: 0;
  border-radius: 0;
  flex: 1;
  min-width: 0;
}

.domain-suffix {
  display: inline-flex;
  align-items: center;
  padding: 0 10px;
  font-size: 12px;
  color: var(--text-muted);
  background: var(--bg-subtle);
  border-left: 1px solid var(--border-subtle);
  white-space: nowrap;
}

.provision-btn {
  margin-top: 4px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 0;
  background: var(--accent);
  color: #fff;
  border-radius: 9px;
  padding: 10px 14px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.provision-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.cap-list {
  margin: 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12px;
  color: var(--text-muted);
  flex: 1;
}

.upcoming-btn {
  margin-top: auto;
  border: 1px dashed var(--border-default);
  background: var(--bg-subtle);
  color: var(--text-muted);
  border-radius: 9px;
  padding: 9px 12px;
  font-size: 12px;
  cursor: not-allowed;
}
</style>
