<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {
  ChevronDown,
  Columns2,
  HelpCircle,
  List,
  LogOut,
  Mail,
  Moon,
  Search,
  Settings,
  SlidersHorizontal,
  Sparkles,
  Sun,
  UserCog,
  X
} from 'lucide-vue-next'
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useTheme } from '../composables/useTheme'
import { STANDARD_FOLDER_IDS, useMailStore } from '../stores/mailStore'

defineProps<{
  layoutMode?: 'split' | 'list'
  canSplit?: boolean
}>()

const emit = defineEmits<{
  globalAgentClick: []
  helpClick: []
  settingsClick: []
  toggleLayout: []
}>()

const router = useRouter()
const mailStore = useMailStore()
const { isDark, toggleTheme } = useTheme()

const searchQuery = ref(mailStore.searchQuery)
const showAdvanced = ref(false)
const userMenuOpen = ref(false)
const userMenuRef = ref<HTMLDivElement | null>(null)

const filters = reactive({
  accountId: '' as string | number,
  sender: '',
  folder: '',
  categoryId: '' as string | number,
  read: '' as '' | 'true' | 'false',
  dateFrom: '',
  dateTo: ''
})

watch(() => mailStore.searchQuery, (val) => {
  searchQuery.value = val
})

const customCategories = computed(() =>
  mailStore.labels.filter(l => !STANDARD_FOLDER_IDS.includes(l.id))
)

const handleSearch = async () => {
  try {
    await mailStore.searchMailbox({
      keyword: searchQuery.value,
      accountId: filters.accountId ? Number(filters.accountId) : undefined,
      sender: filters.sender.trim() || undefined,
      folder: filters.folder || undefined,
      categoryId: filters.categoryId ? Number(filters.categoryId) : undefined,
      read: filters.read === '' ? undefined : filters.read === 'true',
      dateFrom: filters.dateFrom || undefined,
      dateTo: filters.dateTo || undefined
    }, 1)
    showAdvanced.value = false
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '搜索失败')
  }
}

const clearSearch = async () => {
  searchQuery.value = ''
  Object.assign(filters, {
    accountId: '',
    sender: '',
    folder: '',
    categoryId: '',
    read: '',
    dateFrom: '',
    dateTo: ''
  })
  showAdvanced.value = false
  await mailStore.clearSearch()
}

const handleLogout = () => {
  userMenuOpen.value = false
  mailStore.logout(true)
  router.push('/auth/login')
}

const toggleUserMenu = () => {
  userMenuOpen.value = !userMenuOpen.value
}

const handleClickOutside = (e: MouseEvent) => {
  if (userMenuRef.value && !userMenuRef.value.contains(e.target as Node)) {
    userMenuOpen.value = false
  }
}

onMounted(() => document.addEventListener('click', handleClickOutside))
onUnmounted(() => document.removeEventListener('click', handleClickOutside))
</script>

<template>
  <header class="topbar">
    <div class="topbar-left">
      <div class="logo">
        <span class="logo-mark">
          <Mail :size="16" :stroke-width="2.1" />
        </span>
        <span class="logo-text">SmartMail</span>
        <span class="mode-badge" :class="mailStore.aiEnabled ? 'ai' : 'basic'">
          {{ mailStore.aiEnabled ? 'AI 工作台' : '基础模式' }}
        </span>
      </div>
    </div>

    <div class="topbar-center">
      <div class="search-box">
        <Search :size="15" class="search-icon" />
        <input
          v-model="searchQuery"
          type="text"
          placeholder="搜索主题、发件人、正文或分类..."
          @keyup.enter="handleSearch"
          @keyup.esc="clearSearch"
        />
        <button
          v-if="searchQuery || mailStore.hasActiveFilters"
          class="clear-search"
          type="button"
          title="清空搜索"
          @click="clearSearch"
        >
          <X :size="14" />
        </button>
        <button
          type="button"
          class="filter-toggle"
          :class="{ active: showAdvanced }"
          title="高级筛选"
          @click="showAdvanced = !showAdvanced"
        >
          <SlidersHorizontal :size="13" />
          <span>筛选</span>
          <ChevronDown :size="12" />
        </button>
      </div>

      <div v-if="showAdvanced" class="advanced-panel">
        <div class="filter-grid">
          <label v-if="mailStore.accounts.length > 0">
            <span>所属账户</span>
            <select v-model="filters.accountId">
              <option value="">全部账户</option>
              <option v-for="acc in mailStore.accounts" :key="acc.id" :value="acc.id">
                {{ acc.displayName || acc.emailAddress }}
              </option>
            </select>
          </label>
          <label>
            <span>发件人</span>
            <input v-model="filters.sender" placeholder="如 teacher@smartmail.local" />
          </label>
          <label>
            <span>文件夹</span>
            <select v-model="filters.folder">
              <option value="">全部</option>
              <option value="INBOX">收件箱</option>
              <option value="SENT">已发送</option>
              <option value="ARCHIVE">归档</option>
              <option value="JUNK">垃圾邮件</option>
              <option value="TRASH">垃圾箱</option>
            </select>
          </label>
          <label>
            <span>分类</span>
            <select v-model="filters.categoryId">
              <option value="">全部分类</option>
              <option v-for="c in customCategories" :key="c.id" :value="c.id">{{ c.name }}</option>
            </select>
          </label>
          <label>
            <span>阅读状态</span>
            <select v-model="filters.read">
              <option value="">全部</option>
              <option value="false">仅未读</option>
              <option value="true">仅已读</option>
            </select>
          </label>
          <label>
            <span>开始日期</span>
            <input v-model="filters.dateFrom" type="date" />
          </label>
          <label>
            <span>结束日期</span>
            <input v-model="filters.dateTo" type="date" />
          </label>
        </div>
        <div class="advanced-actions">
          <button type="button" class="reset-btn" @click="clearSearch">重置</button>
          <button type="button" class="apply-btn" @click="handleSearch">应用筛选</button>
        </div>
      </div>
    </div>

    <div class="topbar-right">
      <button
        v-if="mailStore.aiEnabled"
        type="button"
        class="ai-pill-btn"
        title="打开全局 AI 助手"
        @click="emit('globalAgentClick')"
      >
        <Sparkles :size="14" />
        <span>问全邮箱</span>
      </button>

      <button
        v-if="canSplit"
        type="button"
        class="icon-button"
        :title="layoutMode === 'split' ? '切换为全宽列表视图' : '切换为三栏分屏视图'"
        @click="emit('toggleLayout')"
      >
        <List v-if="layoutMode === 'split'" :size="16" />
        <Columns2 v-else :size="16" />
      </button>

      <button
        type="button"
        class="icon-button"
        :title="isDark ? '切换为浅色模式' : '切换为深色模式'"
        @click="toggleTheme()"
      >
        <Sun v-if="isDark" :size="16" />
        <Moon v-else :size="16" />
      </button>

      <button type="button" class="icon-button" title="系统设置" @click="emit('settingsClick')">
        <Settings :size="16" />
      </button>

      <button type="button" class="icon-button" title="使用帮助" @click="emit('helpClick')">
        <HelpCircle :size="16" />
      </button>

      <div class="user-menu" ref="userMenuRef">
        <button class="avatar-button" @click="toggleUserMenu" :class="{ active: userMenuOpen }" type="button">
          <span class="avatar-placeholder">{{ mailStore.user?.name?.charAt(0).toUpperCase() || 'U' }}</span>
        </button>
        <transition name="dropdown">
          <div v-if="userMenuOpen" class="user-dropdown">
            <div class="user-info">
              <strong>{{ mailStore.user?.name || 'User' }}</strong>
              <span>{{ mailStore.user?.email || '' }}</span>
            </div>
            <button type="button" @click="userMenuOpen = false; emit('settingsClick')">
              <UserCog :size="14" />
              <span>账户与 AI 设置</span>
            </button>
            <button type="button" @click="handleLogout" class="logout-button">
              <LogOut :size="14" />
              <span>退出登录</span>
            </button>
          </div>
        </transition>
      </div>
    </div>
  </header>
</template>

<style scoped>
.topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 16px;
  height: 54px;
  background: var(--bg-surface);
  border-bottom: 1px solid var(--border-subtle);
  gap: 16px;
  position: relative;
  z-index: 50;
}

.logo {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: -0.02em;
}

.logo-mark {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: var(--accent);
  color: #fff;
  display: grid;
  place-items: center;
}

.mode-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
}

.mode-badge.ai {
  background: var(--accent-soft);
  color: var(--accent-text);
}

.mode-badge.basic {
  background: var(--bg-subtle);
  color: var(--text-secondary);
}

.topbar-center {
  flex: 1;
  max-width: 560px;
  position: relative;
}

.search-box {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 10px;
  border: 1px solid var(--border-default);
  border-radius: 10px;
  background: var(--bg-input);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.search-box:focus-within {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px var(--accent-soft);
  background: var(--bg-surface);
}

.search-icon {
  color: var(--text-muted);
  flex-shrink: 0;
}

.search-box input {
  flex: 1;
  border: none;
  background: transparent;
  outline: none;
  font-size: 13px;
  color: var(--text-primary);
  min-width: 0;
}

.search-box input::placeholder {
  color: var(--text-muted);
}

.clear-search {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  display: grid;
  place-items: center;
  padding: 2px;
  border-radius: 4px;
}

.clear-search:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.filter-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 7px;
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;
}

.filter-toggle.active {
  background: var(--accent-soft);
  color: var(--accent-text);
  border-color: var(--ai-border);
}

.advanced-panel {
  position: absolute;
  top: 44px;
  left: 0;
  right: 0;
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: 12px;
  box-shadow: var(--shadow-lg);
  padding: 16px;
  z-index: 200;
}

.filter-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
}

.filter-grid label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: var(--text-secondary);
}

.filter-grid input,
.filter-grid select {
  padding: 6px 8px;
  border: 1px solid var(--border-default);
  border-radius: 7px;
  font-size: 13px;
  background: var(--bg-input);
  color: var(--text-primary);
}

.advanced-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}

.reset-btn {
  border: 1px solid var(--border-default);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 7px;
  padding: 6px 12px;
  cursor: pointer;
  font-size: 12px;
}

.apply-btn {
  border: 0;
  background: var(--accent);
  color: #fff;
  border-radius: 7px;
  padding: 6px 14px;
  cursor: pointer;
  font-size: 12px;
  font-weight: 500;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 7px;
}

.ai-pill-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--ai-border);
  background: var(--ai-bg);
  color: var(--accent-text);
  border-radius: 999px;
  padding: 5px 12px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: transform 0.12s ease, border-color 0.15s ease;
}

.ai-pill-btn:hover {
  transform: translateY(-1px);
  border-color: var(--accent);
}

.icon-button {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border: 1px solid var(--border-subtle);
  background: var(--bg-surface);
  color: var(--text-secondary);
  border-radius: 8px;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.icon-button:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.user-menu {
  position: relative;
}

.avatar-button {
  width: 32px;
  height: 32px;
  border-radius: 8px;
  border: 1px solid transparent;
  cursor: pointer;
  background: linear-gradient(135deg, #4f46e5 0%, #7c3aed 100%);
  color: white;
  font-weight: 600;
  font-size: 13px;
  display: grid;
  place-items: center;
}

.user-dropdown {
  position: absolute;
  top: 100%;
  right: 0;
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: 10px;
  box-shadow: var(--shadow-lg);
  min-width: 215px;
  z-index: 1000;
  margin-top: 8px;
  overflow: hidden;
}

.user-info {
  padding: 12px 14px;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.user-info strong {
  font-size: 13px;
  color: var(--text-primary);
}

.user-info span {
  font-size: 12px;
  color: var(--text-muted);
}

.user-dropdown button {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 10px 14px;
  border: none;
  background: transparent;
  text-align: left;
  cursor: pointer;
  color: var(--text-secondary);
  font-size: 13px;
}

.user-dropdown button:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.logout-button {
  color: var(--danger-text) !important;
}

.dropdown-enter-active,
.dropdown-leave-active {
  transition: opacity 0.15s ease, transform 0.15s ease;
}

.dropdown-enter-from,
.dropdown-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}
</style>
