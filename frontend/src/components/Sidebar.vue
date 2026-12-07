<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {
  Archive,
  Bell,
  Calendar,
  Check,
  FileEdit,
  Flame,
  HelpCircle,
  Inbox,
  Layers,
  Mail,
  Pencil,
  Plus,
  RefreshCw,
  Send,
  Settings,
  ShieldAlert,
  ShieldBan,
  Sparkles,
  Star,
  Tag,
  Trash2,
  X
} from 'lucide-vue-next'
import { computed, ref } from 'vue'
import type { Component } from 'vue'
import { SMART_VIEW_IDS, STANDARD_FOLDER_IDS, useMailStore } from '../stores/mailStore'
import type { Label } from '../types'

const mailStore = useMailStore()

const showAddTagInput = ref(false)
const newTagName = ref('')
const newTagColor = ref('#4f46e5')
const hoveredLabelId = ref<string | null>(null)

const editingLabel = ref<Label | null>(null)
const editName = ref('')
const editColor = ref('#4f46e5')
const savingEdit = ref(false)

const emit = defineEmits<{
  composeClick: []
  draftClick: []
  settingsClick: []
  globalAgentClick: []
  helpClick: []
}>()

const PRESET_COLORS = ['#4f46e5', '#0ea5e9', '#10b981', '#f59e0b', '#ec4899', '#8b5cf6', '#64748b']

const systemLabels = computed(() => {
  return STANDARD_FOLDER_IDS
    .map(id => mailStore.labels.find(l => l.id === id))
    .filter((l): l is Label => l !== undefined)
})

const smartViews = computed(() => {
  const keyMap: Record<string, string> = {
    VIEW_TODAY: 'today',
    VIEW_IMPORTANT: 'important',
    VIEW_UNREAD: 'unread',
    VIEW_JUNK: 'junk'
  }
  return SMART_VIEW_IDS.map(id => {
    const viewKey = keyMap[id]
    const view = mailStore.workspaceViews.find(v => v.key === viewKey)
    return {
      id,
      name: view?.label || viewKey,
      count: view?.count ?? 0
    }
  })
})

const customLabels = computed(() => {
  return mailStore.labels.filter(l => !STANDARD_FOLDER_IDS.includes(l.id))
})

const isProtectedLabel = (name: string) => name === 'Other' || name === 'Junk Mail'

const isActive = (labelId: string) => mailStore.currentLabel === labelId

const selectLabel = (labelId: string) => {
  if (labelId === 'DRAFTS') {
    emit('draftClick')
    return
  }
  void mailStore.selectLabel(labelId)
}

const syncingAccountId = ref<number | null>(null)

const handleSyncOneAccount = async (accountId: number) => {
  if (syncingAccountId.value !== null) return
  syncingAccountId.value = accountId
  try {
    const res = await mailStore.syncAccount(accountId)
    ElMessage.success(res.fetchedCount > 0 ? `已同步 ${res.fetchedCount} 封新邮件` : '暂无新邮件')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '同步邮箱失败')
  } finally {
    syncingAccountId.value = null
  }
}

const providerShortTag = (providerType: string) => {
  if (providerType === 'IMAP_SMTP') return 'IMAP'
  if (providerType === 'GMAIL') return 'Gmail'
  return '本地'
}

const ICON_MAP: Record<string, Component> = {
  INBOX: Inbox,
  STARRED: Star,
  SENT: Send,
  DRAFTS: FileEdit,
  ARCHIVE: Archive,
  TRASH: Trash2,
  JUNK: ShieldBan,
  VIEW_TODAY: Calendar,
  VIEW_IMPORTANT: Flame,
  VIEW_UNREAD: Bell,
  VIEW_JUNK: ShieldAlert
}

const getLabelIcon = (labelId: string): Component => ICON_MAP[labelId] || Tag

const handleAddTag = async () => {
  if (!newTagName.value.trim()) {
    ElMessage.warning('请输入分类名称')
    return
  }
  try {
    await mailStore.addLabel(newTagName.value.trim(), newTagColor.value)
    newTagName.value = ''
    showAddTagInput.value = false
    ElMessage.success('分类已创建')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '创建分类失败')
  }
}

const handleCancelAddTag = () => {
  newTagName.value = ''
  showAddTagInput.value = false
}

const openEditDialog = (label: Label) => {
  editingLabel.value = label
  editName.value = label.name
  editColor.value = label.color || '#4f46e5'
}

const saveEditLabel = async () => {
  if (!editingLabel.value || !editName.value.trim()) {
    ElMessage.warning('分类名称不能为空')
    return
  }
  savingEdit.value = true
  try {
    await mailStore.editLabel(editingLabel.value.id, editName.value.trim(), editColor.value)
    editingLabel.value = null
    ElMessage.success('分类已更新')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新分类失败')
  } finally {
    savingEdit.value = false
  }
}

const handleDeleteLabel = async (label: Label) => {
  if (!confirm(`确定删除分类 "${label.name}"？该分类下的邮件将保留在收件箱中。`)) return
  try {
    await mailStore.deleteLabel(label.id)
    hoveredLabelId.value = null
    ElMessage.success('分类已删除')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '删除分类失败')
  }
}
</script>

<template>
  <aside class="sidebar">
    <div class="compose-btn-container">
      <button class="compose-btn" @click="emit('composeClick')">
        <Plus :size="16" :stroke-width="2.2" />
        <span>写邮件</span>
      </button>

      <button
        v-if="mailStore.aiEnabled"
        type="button"
        class="global-agent-btn"
        @click="emit('globalAgentClick')"
      >
        <Sparkles :size="14" />
        <span>全局 AI 助手</span>
      </button>
    </div>

    <nav class="labels-section">
      <!-- 多邮箱账户切换 -->
      <div v-if="mailStore.accounts.length > 0" class="labels-group">
        <div class="group-header-row">
          <span class="group-title">邮箱账户</span>
          <button
            type="button"
            class="quick-add-account-btn"
            title="绑定或管理邮箱账户"
            @click="emit('settingsClick')"
          >
            + 添加
          </button>
        </div>
        <button
          type="button"
          class="label-item account-switch-btn"
          :class="{ active: mailStore.activeAccountId === null }"
          @click="mailStore.selectAccount(null)"
        >
          <Layers :size="14" class="label-icon" />
          <span class="label-name">全部邮箱</span>
          <span v-if="mailStore.unreadCount > 0" class="label-count">{{ mailStore.unreadCount }}</span>
        </button>
        <div v-for="acc in mailStore.accounts" :key="acc.id" class="account-row">
          <button
            type="button"
            class="label-item account-switch-btn"
            :class="{ active: mailStore.activeAccountId === acc.id }"
            :title="acc.lastError ? `${acc.emailAddress} (${acc.lastError})` : acc.emailAddress"
            @click="mailStore.selectAccount(acc.id)"
          >
            <span
              class="acc-status-dot"
              :class="{
                warn: acc.status === 'AUTH_EXPIRED' || acc.status === 'ERROR' || acc.syncStatus === 'ERROR',
                ok: acc.status === 'ACTIVE' && acc.syncStatus !== 'ERROR'
              }"
            />
            <span class="label-name">{{ acc.displayName || acc.emailAddress }}</span>
            <span class="acc-provider-tag">{{ providerShortTag(acc.providerType) }}</span>
            <span v-if="acc.unreadCount > 0" class="label-count">{{ acc.unreadCount }}</span>
          </button>
          <button
            v-if="acc.providerType !== 'SMARTMAIL' && acc.status === 'ACTIVE'"
            type="button"
            class="account-sync-btn"
            title="立即同步此邮箱"
            :disabled="syncingAccountId === acc.id"
            @click.stop="handleSyncOneAccount(acc.id)"
          >
            <RefreshCw :size="12" :class="{ spinning: syncingAccountId === acc.id }" />
          </button>
        </div>
      </div>

      <!-- AI 智能视图（仅 AI Workspace 模式） -->
      <div v-if="mailStore.aiEnabled" class="labels-group">
        <div class="group-title">智能视图</div>
        <button
          v-for="view in smartViews"
          :key="view.id"
          class="label-item"
          :class="{ active: isActive(view.id) }"
          @click="selectLabel(view.id)"
        >
          <component :is="getLabelIcon(view.id)" :size="15" class="label-icon" />
          <span class="label-name">{{ view.name }}</span>
          <span v-if="view.count > 0" class="label-count">{{ view.count }}</span>
        </button>
      </div>

      <!-- 系统文件夹 -->
      <div class="labels-group">
        <div class="group-title">邮箱文件夹</div>
        <button
          v-for="label in systemLabels"
          :key="label.id"
          class="label-item"
          :class="{ active: isActive(label.id) }"
          @click="selectLabel(label.id)"
        >
          <component :is="getLabelIcon(label.id)" :size="15" class="label-icon" />
          <span class="label-name">{{ label.name }}</span>
          <span v-if="label.count > 0" class="label-count">{{ label.count }}</span>
        </button>
      </div>

      <!-- 自定义分类 -->
      <div v-if="customLabels.length > 0" class="labels-group">
        <div class="group-title">分类标签</div>
        <div
          v-for="label in customLabels"
          :key="label.id"
          class="label-item custom-label"
          :class="{ active: isActive(label.id), hovered: hoveredLabelId === label.id }"
          @click="selectLabel(label.id)"
          @mouseenter="hoveredLabelId = label.id"
          @mouseleave="hoveredLabelId = null"
        >
          <span class="color-dot" :style="{ backgroundColor: label.color || '#64748b' }" />
          <span class="label-name">{{ label.name }}</span>
          <span v-if="label.count > 0" class="label-count">{{ label.count }}</span>
          <div v-if="hoveredLabelId === label.id && !isProtectedLabel(label.name)" class="label-actions">
            <button
              type="button"
              class="label-action-btn"
              title="编辑分类"
              @click.stop="openEditDialog(label)"
            >
              <Pencil :size="12" />
            </button>
            <button
              type="button"
              class="label-action-btn danger"
              title="删除分类"
              @click.stop="handleDeleteLabel(label)"
            >
              <X :size="12" />
            </button>
          </div>
        </div>
      </div>
    </nav>

    <div class="sidebar-footer">
      <div v-if="showAddTagInput" class="add-tag-input-container">
        <input
          v-model="newTagName"
          type="text"
          class="tag-input"
          placeholder="输入分类名称"
          @keyup.enter="handleAddTag"
          @keyup.esc="handleCancelAddTag"
        />
        <div class="color-picker-row">
          <button
            v-for="c in PRESET_COLORS"
            :key="c"
            type="button"
            class="color-swatch"
            :class="{ selected: newTagColor === c }"
            :style="{ backgroundColor: c }"
            @click="newTagColor = c"
          />
        </div>
        <div class="input-actions">
          <button class="action-btn confirm" @click="handleAddTag" title="确认">
            <Check :size="13" /> 确定
          </button>
          <button class="action-btn cancel" @click="handleCancelAddTag" title="取消">
            <X :size="13" /> 取消
          </button>
        </div>
      </div>
      <button v-else class="add-tag-btn" @click="showAddTagInput = true">
        <Plus :size="14" />
        <span>新建分类</span>
      </button>

      <div class="footer-buttons">
        <button class="settings-btn" title="设置" @click="emit('settingsClick')">
          <Settings :size="14" />
          <span>设置</span>
        </button>
        <button class="help-btn" title="使用帮助" @click="emit('helpClick')">
          <HelpCircle :size="14" />
          <span>帮助</span>
        </button>
      </div>
    </div>

    <el-dialog
      :model-value="Boolean(editingLabel)"
      title="编辑分类"
      width="360px"
      @update:model-value="editingLabel = null"
    >
      <div class="edit-form">
        <label>
          <span>分类名称</span>
          <input v-model="editName" class="tag-input" placeholder="分类名称" />
        </label>
        <div class="color-picker-row">
          <button
            v-for="c in PRESET_COLORS"
            :key="c"
            type="button"
            class="color-swatch"
            :class="{ selected: editColor === c }"
            :style="{ backgroundColor: c }"
            @click="editColor = c"
          />
        </div>
      </div>
      <template #footer>
        <button type="button" class="action-btn cancel" @click="editingLabel = null">取消</button>
        <button type="button" class="action-btn confirm" :disabled="savingEdit" @click="saveEditLabel">
          {{ savingEdit ? '保存中…' : '保存' }}
        </button>
      </template>
    </el-dialog>
  </aside>
</template>

<style scoped>
.sidebar {
  width: 232px;
  flex-shrink: 0;
  background: var(--bg-sidebar);
  border-right: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  padding: 14px 0;
  overflow-y: auto;
}

.compose-btn-container {
  padding: 0 12px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.compose-btn {
  width: 100%;
  padding: 9px 12px;
  background: var(--accent);
  color: white;
  border: none;
  border-radius: 9px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  transition: background-color 0.15s ease, transform 0.12s ease;
  box-shadow: var(--shadow-sm);
}

.compose-btn:hover {
  background: var(--accent-hover);
  transform: translateY(-1px);
}

.global-agent-btn {
  width: 100%;
  padding: 8px 12px;
  background: var(--ai-bg);
  color: var(--accent-text);
  border: 1px solid var(--ai-border);
  border-radius: 9px;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  transition: border-color 0.15s ease;
}

.global-agent-btn:hover {
  border-color: var(--accent);
}

.labels-section {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 0 8px;
}

.labels-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.group-header-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-right: 4px;
}

.quick-add-account-btn {
  border: 0;
  background: transparent;
  color: var(--accent-text);
  font-size: 11px;
  cursor: pointer;
  padding: 2px 6px;
  border-radius: 4px;
}

.quick-add-account-btn:hover {
  background: var(--accent-soft);
}

.account-row {
  display: flex;
  align-items: center;
  gap: 2px;
}

.account-row .account-switch-btn {
  flex: 1;
  min-width: 0;
}

.account-sync-btn {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  padding: 5px;
  border-radius: 6px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}

.account-sync-btn:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.acc-status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex-shrink: 0;
  background: var(--text-muted);
}

.acc-status-dot.ok {
  background: #10b981;
}

.acc-status-dot.warn {
  background: #ef4444;
}

.acc-provider-tag {
  font-size: 10px;
  padding: 0 4px;
  border-radius: 4px;
  background: var(--bg-subtle);
  color: var(--text-muted);
  flex-shrink: 0;
}

.spinning {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.group-title {
  padding: 6px 10px 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--text-muted);
  letter-spacing: 0.4px;
}

.label-item {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 7px 10px;
  background: transparent;
  border: none;
  border-radius: 8px;
  cursor: pointer;
  color: var(--text-secondary);
  font-size: 13px;
  transition: background-color 0.14s ease, color 0.14s ease;
  width: 100%;
  box-sizing: border-box;
}

.label-item:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.label-item.active {
  background: var(--bg-selected);
  color: var(--accent-text);
  font-weight: 600;
}

.label-icon {
  flex-shrink: 0;
}

.color-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  flex-shrink: 0;
}

.label-name {
  flex: 1;
  text-align: left;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.label-count {
  flex: 0 0 auto;
  padding: 1px 7px;
  background: var(--bg-subtle);
  border-radius: 999px;
  font-size: 11px;
  color: var(--text-muted);
}

.label-item.active .label-count {
  background: var(--accent-soft);
  color: var(--accent-text);
}

.label-actions {
  display: flex;
  gap: 3px;
}

.label-action-btn {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  padding: 3px;
  border-radius: 4px;
  display: grid;
  place-items: center;
}

.label-action-btn:hover {
  background: var(--bg-subtle);
  color: var(--text-primary);
}

.label-action-btn.danger:hover {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.sidebar-footer {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border-top: 1px solid var(--border-subtle);
  margin-top: auto;
}

.add-tag-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  padding: 7px 10px;
  background: transparent;
  border: 1px dashed var(--border-strong);
  border-radius: 8px;
  cursor: pointer;
  color: var(--accent-text);
  font-size: 13px;
  font-weight: 500;
}

.add-tag-btn:hover {
  background: var(--accent-soft);
  border-color: var(--accent);
}

.add-tag-input-container,
.edit-form {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.edit-form label {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
  color: var(--text-secondary);
}

.tag-input {
  padding: 7px 10px;
  border: 1px solid var(--border-default);
  border-radius: 7px;
  font-size: 13px;
  outline: none;
  width: 100%;
  box-sizing: border-box;
  background: var(--bg-input);
  color: var(--text-primary);
}

.color-picker-row {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.color-swatch {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  border: 2px solid transparent;
  cursor: pointer;
}

.color-swatch.selected {
  border-color: var(--text-primary);
  transform: scale(1.1);
}

.input-actions {
  display: flex;
  gap: 6px;
}

.action-btn {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 6px 10px;
  border: 1px solid var(--border-default);
  border-radius: 6px;
  background: var(--bg-surface);
  cursor: pointer;
  font-size: 12px;
  color: var(--text-secondary);
}

.action-btn.confirm {
  color: #fff;
  background: var(--accent);
  border-color: var(--accent);
}

.footer-buttons {
  display: flex;
  gap: 8px;
}

.settings-btn,
.help-btn {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  padding: 7px 8px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
  cursor: pointer;
  color: var(--text-secondary);
  font-size: 12px;
}

.settings-btn:hover,
.help-btn:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}
</style>
