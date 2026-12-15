<script setup lang="ts">
import { Bell, Bot, KeyRound, Mail, Palette, Settings } from 'lucide-vue-next'
import { onMounted, ref, watch } from 'vue'
import AccessControlDialog from '../components/AccessControlDialog.vue'
import MailAccountsDialog from '../components/MailAccountsDialog.vue'
import NativeMailboxDialog from '../components/NativeMailboxDialog.vue'
import SettingsDialog from '../components/SettingsDialog.vue'
import { useMailStore } from '../stores/mailStore'
import { applyListDensity, LIST_DENSITY_STORAGE_KEY, useTheme } from '../theme'
import type { ThemeMode } from '../theme'

const tabs = [
  { id: 'general', label: '通用', icon: Settings },
  { id: 'appearance', label: '外观', icon: Palette },
  { id: 'accounts', label: '邮箱账户', icon: Mail },
  { id: 'agent', label: 'Agent', icon: Bot },
  { id: 'keys', label: 'Mail Key', icon: KeyRound },
  { id: 'notifications', label: '通知', icon: Bell }
] as const
const active = ref<(typeof tabs)[number]['id']>('general')
const accountId = ref<number>()
const nativeVisible = ref(false)
const accountError = ref(false)
const mailStore = useMailStore()
const { mode, setThemeMode } = useTheme()
const notificationTypes = ['待审批发信', 'Key 即将过期', '连接或 API 失败', '自动运行失败', '安全与访问']

function preference(key: string, fallback: string) {
  const value = ref(localStorage.getItem(key) ?? fallback)
  watch(value, next => localStorage.setItem(key, next))
  return value
}

const timeZone = preference('smartmail_time_zone', 'system')
const defaultMailbox = preference('smartmail_default_mailbox', '')
const density = preference(LIST_DENSITY_STORAGE_KEY, 'comfortable')
watch(density, applyListDensity)
const notificationPreferences = notificationTypes.map((label, index) => ({
  label,
  value: preference('smartmail_notification_' + index, 'on')
}))

async function reloadAccounts() {
  accountError.value = false
  try {
    await mailStore.reloadMailAccounts()
  } catch {
    accountError.value = true
  }
}

function manageKeys(id: number) {
  accountId.value = id
  active.value = 'keys'
}

onMounted(reloadAccounts)
</script>

<template>
  <main class="settings-page">
    <header><h1>设置</h1></header>
    <div class="settings-layout">
      <nav aria-label="设置分类">
        <button
          v-for="tab in tabs"
          :key="tab.id"
          type="button"
          :aria-current="active === tab.id ? 'page' : undefined"
          @click="active = tab.id"
        >
          <component :is="tab.icon" :size="18" aria-hidden="true" />
          {{ tab.label }}
        </button>
      </nav>
      <section class="settings-content" aria-labelledby="settings-heading">
        <h2 id="settings-heading">{{ tabs.find(tab => tab.id === active)?.label }}</h2>
        <p v-if="accountError && (active === 'general' || active === 'keys')" role="alert">
          无法读取邮箱账户。<button type="button" @click="reloadAccounts">重试</button>
        </p>

        <template v-if="active === 'general'">
          <label class="field">语言 <select disabled><option>简体中文</option></select></label>
          <label class="field">时区
            <select v-model="timeZone">
              <option value="system">跟随系统</option>
              <option value="Asia/Shanghai">北京时间</option>
              <option value="UTC">UTC</option>
            </select>
          </label>
          <label class="field">默认邮箱
            <select v-model="defaultMailbox">
              <option value="">自动选择</option>
              <option v-for="account in mailStore.mailAccounts" :key="account.id" :value="String(account.id)">
                {{ account.email }}
              </option>
            </select>
          </label>
          <p class="hint">时区和默认邮箱保存在此浏览器。应用到工作区即将支持。</p>
          <SettingsDialog embedded model-value section="account" :poll-interval="30" :last-synced-at="null" :syncing="false" />
        </template>

        <template v-else-if="active === 'appearance'">
          <label class="field">主题
            <select :value="mode" @change="setThemeMode(($event.target as HTMLSelectElement).value as ThemeMode)">
              <option value="system">跟随系统</option>
              <option value="light">亮色</option>
              <option value="dark">暗色</option>
            </select>
          </label>
          <label class="field">列表密度
            <select v-model="density">
              <option value="comfortable">舒适</option>
              <option value="compact">紧凑</option>
            </select>
          </label>
        </template>

        <template v-else-if="active === 'accounts'">
          <MailAccountsDialog embedded model-value @native-click="nativeVisible = !nativeVisible" />
          <NativeMailboxDialog
            v-if="nativeVisible"
            embedded
            model-value
            @manage-keys="manageKeys"
            @accounts-changed="reloadAccounts"
          />
        </template>

        <template v-else-if="active === 'agent'">
          <h3>Bot 列表与绑定的 Key</h3>
          <p class="hint">即将支持</p>
          <h3>自动化流程</h3>
          <p class="hint">即将支持</p>
          <SettingsDialog embedded model-value section="ai" :poll-interval="30" :last-synced-at="null" :syncing="false" />
        </template>

        <template v-else-if="active === 'keys'">
          <p class="hint">现有 Key 按外部使用显示。Bot 绑定即将支持。</p>
          <AccessControlDialog embedded model-value :initial-account-id="accountId" />
        </template>

        <template v-else>
          <p class="hint">偏好保存在此浏览器。按分类过滤通知即将支持。</p>
          <label v-for="item in notificationPreferences" :key="item.label" class="field">
            {{ item.label }}
            <input v-model="item.value.value" type="checkbox" role="switch" true-value="on" false-value="off" />
          </label>
        </template>
      </section>
    </div>
  </main>
</template>

<style scoped>
.settings-page { min-height: 100vh; background: var(--bg-panel); color: var(--text-primary); }
header { padding: 16px 24px; border-bottom: 1px solid var(--border); background: var(--bg-surface); }
h1 { margin: 0; font-size: 22px; }
.settings-layout { display: grid; grid-template-columns: 176px minmax(0, 820px); gap: 24px; padding: 24px; }
nav { display: grid; gap: 4px; align-content: start; }
nav button {
  display: flex; align-items: center; gap: 10px; text-align: left;
  padding: 10px 12px; border: 0; border-radius: var(--radius-xs);
  background: transparent; color: var(--text-primary); cursor: pointer;
}
nav button:hover, nav button[aria-current] { background: var(--bg-hover); }
nav button:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
.settings-content { padding: 24px; background: var(--bg-surface); border: 1px solid var(--border); border-radius: 12px; }
h2 { margin: 0 0 20px; }
.field { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 0; border-bottom: 1px solid var(--border); }
select { max-width: 65%; padding: 6px 8px; border: 1px solid var(--border-strong); border-radius: var(--radius-xs); background: var(--bg-surface); color: var(--text-primary); }
.hint { color: var(--text-secondary); }
@media (max-width: 640px) {
  .settings-layout { grid-template-columns: minmax(0, 1fr); gap: 12px; padding: 12px; }
  nav { display: flex; flex-wrap: wrap; }
  .settings-content { padding: 16px; }
}
</style>
