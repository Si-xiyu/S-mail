<script setup lang="ts">
import {
  Bell,
  Bot,
  HelpCircle,
  LogOut,
  Mail,
  Monitor,
  Moon,
  Settings,
  ShieldCheck,
  Sun,
  UserRound,
  X,
  AtSign
} from 'lucide-vue-next'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useNotificationCenterStore } from '../stores/notificationCenter'
import { useMailStore } from '../stores/mailStore'
import { useTheme, type ThemeMode } from '../theme'

export type WorkspaceSpace = 'core' | 'agent-mail' | 'bots'

const props = defineProps<{
  activeSpace: WorkspaceSpace
  approvalsActive?: boolean
  pendingCount?: number
}>()

const emit = defineEmits<{
  helpClick: []
}>()

const router = useRouter()
const mailStore = useMailStore()
const notificationsStore = useNotificationCenterStore()
const { mode, resolvedTheme, setThemeMode } = useTheme()
const accountOpen = ref(false)
const accountRef = ref<HTMLElement | null>(null)
const bellRef = ref<HTMLButtonElement | null>(null)

const primarySpaces = [
  { id: 'core' as const, label: 'Core', to: '/mail/core', icon: Mail },
  { id: 'agent-mail' as const, label: 'Agent Mail', to: '/mail/agent-mail', icon: AtSign },
  { id: 'bots' as const, label: 'Bots', to: '/mail/bots', icon: Bot }
]

const pendingCountText = computed(() => {
  const count = props.pendingCount ?? 0
  return count > 99 ? '99+' : String(count)
})

const toggleNotifications = () => {
  notificationsStore.toggle()
}

// 抽屉收起后把焦点还给铃铛，键盘用户不会丢失位置。
watch(() => notificationsStore.isOpen, open => {
  if (open) return
  void nextTick(() => bellRef.value?.focus())
})

const displayName = computed(() => mailStore.user?.name || '账户')
const displayEmail = computed(() => mailStore.user?.email || '未登录')
const avatarLetter = computed(() => displayName.value.trim().charAt(0).toUpperCase() || 'S')

const themeOptions: Array<{ value: ThemeMode; label: string; icon: typeof Sun }> = [
  { value: 'system', label: '跟随系统', icon: Monitor },
  { value: 'light', label: '亮色', icon: Sun },
  { value: 'dark', label: '暗色', icon: Moon }
]

const themeIcon = computed(() => {
  if (mode.value === 'system') return Monitor
  return resolvedTheme.value === 'dark' ? Moon : Sun
})

const themeTitle = computed(() => {
  if (mode.value === 'system') return `主题：跟随系统（当前${resolvedTheme.value === 'dark' ? '暗色' : '亮色'}）`
  return `主题：${mode.value === 'dark' ? '暗色' : '亮色'}`
})

const toggleTheme = () => {
  setThemeMode(resolvedTheme.value === 'dark' ? 'light' : 'dark')
}

const closeAccount = () => {
  accountOpen.value = false
}

const toggleAccount = () => {
  accountOpen.value = !accountOpen.value
}

const handleClickOutside = (event: MouseEvent) => {
  if (accountRef.value && !accountRef.value.contains(event.target as Node)) {
    closeAccount()
  }
}

const handleEscape = (event: KeyboardEvent) => {
  if (event.key === 'Escape') closeAccount()
}

const openSettings = () => {
  closeAccount()
  window.open('/settings', '_blank', 'popup,noopener,width=1080,height=780')
}

const openHelp = () => {
  closeAccount()
  emit('helpClick')
}

const logout = () => {
  closeAccount()
  notificationsStore.reset()
  mailStore.logout(true)
  void router.push('/auth/login')
}

onMounted(() => {
  document.addEventListener('click', handleClickOutside)
  document.addEventListener('keydown', handleEscape)
})

onUnmounted(() => {
  document.removeEventListener('click', handleClickOutside)
  document.removeEventListener('keydown', handleEscape)
})
</script>

<template>
  <nav class="rail" aria-label="工作台导航">
    <div class="rail-top">
      <RouterLink to="/mail/core" class="brand" aria-label="SMail 首页" title="SMail">
        <Mail :size="20" :stroke-width="1.5" />
      </RouterLink>

      <div class="space-list">
        <RouterLink
          v-for="space in primarySpaces"
          :key="space.id"
          :to="space.to"
          class="rail-item"
          :class="{ active: props.activeSpace === space.id }"
          :aria-current="props.activeSpace === space.id ? 'page' : undefined"
          :aria-label="space.label"
          :title="space.label"
        >
          <component :is="space.icon" :size="19" :stroke-width="1.5" />
          <span>{{ space.label }}</span>
        </RouterLink>
      </div>
    </div>

    <div class="rail-bottom">
      <RouterLink
        to="/mail/approvals"
        class="rail-item rail-utility"
        :class="{ active: props.approvalsActive }"
        :aria-current="props.approvalsActive ? 'page' : undefined"
        aria-label="发信审批"
        title="发信审批"
      >
        <ShieldCheck :size="19" :stroke-width="1.5" />
        <span class="utility-label">发信审批</span>
        <span
          v-if="(props.pendingCount ?? 0) > 0"
          class="count-badge"
          :aria-label="`${props.pendingCount} 项待审批`"
        >{{ pendingCountText }}</span>
      </RouterLink>

      <button
        ref="bellRef"
        type="button"
        class="rail-item rail-utility"
        :class="{ active: notificationsStore.isOpen }"
        aria-label="通知"
        title="通知"
        aria-controls="notifications-drawer"
        :aria-expanded="notificationsStore.isOpen"
        @click="toggleNotifications"
      >
        <Bell :size="19" :stroke-width="1.5" />
        <span class="utility-label">通知</span>
      </button>

      <button type="button" class="rail-item rail-utility" aria-label="设置" title="设置" @click="openSettings">
        <Settings :size="19" :stroke-width="1.5" />
        <span class="utility-label">设置</span>
      </button>

      <button
        type="button"
        class="rail-item rail-utility"
        :aria-label="themeTitle"
        :title="themeTitle"
        @click="toggleTheme"
      >
        <component :is="themeIcon" :size="19" :stroke-width="1.5" />
        <span class="utility-label">外观</span>
      </button>

      <div ref="accountRef" class="account-anchor">
        <button
          type="button"
          class="avatar-button"
          :class="{ active: accountOpen }"
          aria-label="账户"
          :aria-expanded="accountOpen"
          @click.stop="toggleAccount"
        >
          <span>{{ avatarLetter }}</span>
        </button>

        <transition name="account-card">
          <div v-if="accountOpen" class="account-card" role="dialog" aria-label="账户卡片">
            <div class="account-head">
              <span class="account-avatar">{{ avatarLetter }}</span>
              <div class="account-identity">
                <strong>{{ displayName }}</strong>
                <span class="account-email">{{ displayEmail }}</span>
              </div>
              <button type="button" class="close-card" aria-label="关闭账户卡片" @click="closeAccount">
                <X :size="14" :stroke-width="1.5" />
              </button>
            </div>

            <dl class="account-meta">
              <div>
                <dt>当前设备</dt>
                <dd>本机浏览器</dd>
              </div>
              <div>
                <dt>同步状态</dt>
                <dd>仅本机</dd>
              </div>
            </dl>

            <div class="theme-section" aria-label="主题设置">
              <span class="theme-label">外观</span>
              <div class="theme-options">
                <button
                  v-for="option in themeOptions"
                  :key="option.value"
                  type="button"
                  class="theme-option"
                  :class="{ active: mode === option.value }"
                  @click="setThemeMode(option.value)"
                >
                  <component :is="option.icon" :size="13" :stroke-width="1.5" />
                  {{ option.label }}
                </button>
              </div>
            </div>

            <div class="account-actions">
              <button type="button" @click="openSettings">
                <Settings :size="14" :stroke-width="1.5" />
                设置
              </button>
              <button type="button" @click="openHelp">
                <HelpCircle :size="14" :stroke-width="1.5" />
                帮助
              </button>
              <button type="button" class="logout" @click="logout">
                <LogOut :size="14" :stroke-width="1.5" />
                退出登录
              </button>
            </div>
          </div>
        </transition>
      </div>
    </div>
  </nav>
</template>

<style scoped>
.rail {
  width: var(--rail-width);
  flex: 0 0 var(--rail-width);
  height: 100%;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: 8px 0 12px;
  background: var(--bg-panel);
  border-right: 1px solid var(--border);
  z-index: 20;
}

.rail-top,
.rail-bottom {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}

.brand {
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  margin-bottom: 10px;
  border-radius: var(--radius-md);
  color: var(--text-primary);
}

.space-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.rail-item {
  position: relative;
  width: 44px;
  height: 44px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  transition: background 160ms ease-out, color 160ms ease-out;
}

.rail-item span:not(.count-badge):not(.utility-label) {
  display: none;
}

.rail-item:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.rail-item.active {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.rail-item:focus-visible,
.avatar-button:focus-visible {
  box-shadow: var(--focus-ring);
}

.rail-utility {
  height: 40px;
  width: 40px;
}

.utility-label {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
}

.count-badge {
  position: absolute;
  top: 3px;
  right: 3px;
  min-width: 15px;
  height: 15px;
  padding: 0 4px;
  border-radius: 999px;
  background: var(--text-secondary);
  color: var(--bg-surface);
  font-size: 9px;
  line-height: 15px;
  font-weight: 600;
  text-align: center;
}

.account-anchor {
  position: relative;
  margin-top: 4px;
}

.avatar-button {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border: 1px solid var(--border-strong);
  border-radius: 50%;
  background: var(--bg-hover);
  color: var(--text-primary);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.avatar-button:hover,
.avatar-button.active {
  background: var(--bg-subtle);
}

.account-card {
  position: absolute;
  left: 10px;
  bottom: 0;
  width: 268px;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg-surface);
  box-shadow: var(--shadow-overlay);
  z-index: 100;
}

.account-head {
  display: flex;
  align-items: center;
  gap: 9px;
}

.account-avatar {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--bg-hover);
  color: var(--text-primary);
  font-size: 12px;
  font-weight: 600;
  flex-shrink: 0;
}

.account-identity {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
}

.account-identity strong {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.account-email {
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.close-card {
  border: 0;
  background: transparent;
  color: var(--text-tertiary);
  cursor: pointer;
  padding: 2px;
  display: inline-grid;
  place-items: center;
}

.account-meta {
  display: grid;
  gap: 5px;
  margin: 12px 0;
  padding: 9px 0;
  border-top: 1px solid var(--border);
  border-bottom: 1px solid var(--border);
}

.account-meta div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.account-meta dt {
  color: var(--text-tertiary);
  font-size: 11px;
}

.account-meta dd {
  color: var(--text-secondary);
  font-size: 11px;
}

.theme-section {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 12px;
}

.theme-label {
  color: var(--text-tertiary);
  font-size: 11px;
}

.theme-options {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 4px;
}

.theme-option {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  font-size: 11px;
  padding: 5px 4px;
  cursor: pointer;
}

.theme-option:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.theme-option.active {
  background: var(--bg-hover);
  color: var(--text-primary);
  border-color: var(--border-strong);
}

.account-actions {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.account-actions button {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  padding: 6px 7px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}

.account-actions button:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.account-actions button.logout {
  color: var(--danger);
}

.account-card-enter-active,
.account-card-leave-active {
  transition: opacity 160ms ease-out, transform 160ms ease-out;
}

.account-card-enter-from,
.account-card-leave-to {
  opacity: 0;
  transform: translateY(4px);
}
</style>
