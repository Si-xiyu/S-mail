<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { STANDARD_FOLDER_IDS, useMailStore } from '../stores/mailStore'

const emit = defineEmits<{
  globalAgentClick: []
  accessClick: []
  helpClick: []
  settingsClick: []
}>()

const router = useRouter()
const mailStore = useMailStore()
const mailboxAdminStore = useMailboxAdminStore()

const searchQuery = ref(mailStore.searchQuery)
const showAdvanced = ref(false)
const userMenuOpen = ref(false)
const userMenuRef = ref<HTMLDivElement | null>(null)

const filters = reactive({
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
        <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#4f46e5" stroke-width="2">
          <rect x="2" y="4" width="20" height="16" rx="2" />
          <path d="m22 6-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 6" />
        </svg>
        <span>SmartMail</span>
        <span class="mode-badge" :class="mailStore.aiEnabled ? 'ai' : 'basic'">
          {{ mailStore.aiEnabled ? 'AI 工作台' : '基础模式' }}
        </span>
      </div>
    </div>

    <div class="topbar-center">
      <div class="search-box">
        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#6b7280" stroke-width="2">
          <circle cx="11" cy="11" r="8" />
          <path d="m21 21-4.35-4.35" />
        </svg>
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
        >✕</button>
        <button
          type="button"
          class="filter-toggle"
          :class="{ active: showAdvanced }"
          title="高级筛选"
          @click="showAdvanced = !showAdvanced"
        >筛选 ▾</button>
      </div>

      <div v-if="showAdvanced" class="advanced-panel">
        <div class="filter-grid">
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
              <option value="DRAFTS">邮箱草稿</option>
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
      >✨ 问全邮箱</button>

      <button type="button" class="icon-button access-button" title="Key 与发信审批" @click="emit('accessClick')">
        🔑
        <span v-if="mailboxAdminStore.pendingApprovalCount > 0" class="pending-badge">
          {{ mailboxAdminStore.pendingApprovalCount }}
        </span>
      </button>
      <button type="button" class="icon-button" title="设置" @click="emit('settingsClick')">⚙</button>
      <button type="button" class="icon-button" title="帮助" @click="emit('helpClick')">❓</button>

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
            <button type="button" @click="userMenuOpen = false; emit('settingsClick')">账户与 AI 设置</button>
            <button type="button" @click="handleLogout" class="logout-button">退出登录</button>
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
  height: 60px;
  background: #fff;
  border-bottom: 1px solid #e5e7eb;
  gap: 16px;
  position: relative;
  z-index: 50;
}

.logo {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 17px;
  font-weight: 700;
  color: #111827;
}

.mode-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
}

.mode-badge.ai {
  background: #eef2ff;
  color: #4f46e5;
}

.mode-badge.basic {
  background: #f3f4f6;
  color: #4b5563;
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
  padding: 6px 12px;
  border: 1px solid #e5e7eb;
  border-radius: 20px;
  background: #f9fafb;
}

.search-box input {
  flex: 1;
  border: none;
  background: transparent;
  outline: none;
  font-size: 13px;
}

.clear-search {
  border: 0;
  background: transparent;
  color: #6b7280;
  cursor: pointer;
}

.filter-toggle {
  border: 1px solid #e5e7eb;
  background: #fff;
  color: #4b5563;
  border-radius: 12px;
  padding: 3px 9px;
  font-size: 12px;
  cursor: pointer;
}

.filter-toggle.active {
  background: #eef2ff;
  color: #4338ca;
  border-color: #c7d2fe;
}

.advanced-panel {
  position: absolute;
  top: 46px;
  left: 0;
  right: 0;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  box-shadow: 0 12px 30px rgba(15, 23, 42, 0.12);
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
  color: #4b5563;
}

.filter-grid input,
.filter-grid select {
  padding: 6px 8px;
  border: 1px solid #d1d5db;
  border-radius: 6px;
  font-size: 13px;
}

.advanced-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}

.reset-btn {
  border: 1px solid #d1d5db;
  background: #fff;
  border-radius: 6px;
  padding: 6px 12px;
  cursor: pointer;
}

.apply-btn {
  border: 0;
  background: #4f46e5;
  color: #fff;
  border-radius: 6px;
  padding: 6px 14px;
  cursor: pointer;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ai-pill-btn {
  border: 1px solid #ddd6fe;
  background: #f5f3ff;
  color: #5b21b6;
  border-radius: 16px;
  padding: 6px 12px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.ai-pill-btn:hover {
  background: #ede9fe;
}

.icon-button {
  width: 34px;
  height: 34px;
  border: 1px solid #e5e7eb;
  background: #fff;
  border-radius: 50%;
  cursor: pointer;
  font-size: 14px;
}

.icon-button:hover {
  background: #f3f4f6;
}

.access-button {
  position: relative;
}

.pending-badge {
  position: absolute;
  top: -4px;
  right: -4px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: #dc2626;
  color: #fff;
  font-size: 10px;
  line-height: 16px;
  text-align: center;
}

.user-menu {
  position: relative;
}

.avatar-button {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  border: 2px solid transparent;
  cursor: pointer;
  background: linear-gradient(135deg, #4f46e5 0%, #7c3aed 100%);
  color: white;
  font-weight: 600;
  font-size: 14px;
}

.user-dropdown {
  position: absolute;
  top: 100%;
  right: 0;
  background: white;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.12);
  min-width: 210px;
  z-index: 1000;
  margin-top: 8px;
  overflow: hidden;
}

.user-info {
  padding: 12px 14px;
  border-bottom: 1px solid #e5e7eb;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.user-info strong {
  font-size: 14px;
  color: #111827;
}

.user-info span {
  font-size: 12px;
  color: #6b7280;
}

.user-dropdown button {
  display: block;
  width: 100%;
  padding: 10px 14px;
  border: none;
  background: transparent;
  text-align: left;
  cursor: pointer;
  color: #374151;
  font-size: 13px;
}

.user-dropdown button:hover {
  background: #f3f4f6;
}

.logout-button {
  color: #dc2626 !important;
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
