<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, ref } from 'vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { SMART_VIEW_IDS, STANDARD_FOLDER_IDS, useMailStore } from '../stores/mailStore'
import type { Label } from '../types'

const mailStore = useMailStore()
const mailboxAdminStore = useMailboxAdminStore()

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
  accountsClick: []
  nativeClick: []
  accessClick: []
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
  void mailStore.selectLabel(labelId)
}

const getLabelIcon = (labelId: string) => {
  const icons: Record<string, string> = {
    INBOX: '📥',
    STARRED: '⭐',
    SENT: '📤',
    DRAFTS: '📄',
    ARCHIVE: '📦',
    TRASH: '🗑️',
    JUNK: '🚫',
    VIEW_TODAY: '📅',
    VIEW_IMPORTANT: '🔥',
    VIEW_UNREAD: '🔔',
    VIEW_JUNK: '🛡️'
  }
  return icons[labelId] || '🏷️'
}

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
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <line x1="12" y1="5" x2="12" y2="19" />
          <line x1="5" y1="12" x2="19" y2="12" />
        </svg>
        <span>写邮件</span>
      </button>

      <button
        v-if="mailStore.aiEnabled"
        type="button"
        class="global-agent-btn"
        @click="emit('globalAgentClick')"
      >
        <span>✨ 全局 AI 助手</span>
      </button>
    </div>

    <nav class="labels-section">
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
          <span class="label-icon">{{ getLabelIcon(view.id) }}</span>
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
          <span class="label-icon">{{ getLabelIcon(label.id) }}</span>
          <span class="label-name">{{ label.name }}</span>
          <span v-if="label.count > 0" class="label-count">{{ label.count }}</span>
        </button>
        <button class="label-item" type="button" @click="emit('draftClick')">
          <span class="label-icon" aria-hidden="true">✏️</span>
          <span class="label-name">本地草稿</span>
          <span v-if="mailStore.localDraftCount" class="label-count">{{ mailStore.localDraftCount }}</span>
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
            >✎</button>
            <button
              type="button"
              class="label-action-btn danger"
              title="删除分类"
              @click.stop="handleDeleteLabel(label)"
            >✕</button>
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
          <button class="action-btn confirm" @click="handleAddTag" title="确认">✓ 确定</button>
          <button class="action-btn cancel" @click="handleCancelAddTag" title="取消">✕ 取消</button>
        </div>
      </div>
      <button v-else class="add-tag-btn" @click="showAddTagInput = true">
        <span>+ 新建分类</span>
      </button>

      <button class="add-tag-btn" type="button" @click="emit('accountsClick')">邮箱账号</button>
      <button class="add-tag-btn" type="button" @click="emit('nativeClick')">原生邮箱</button>
      <button class="add-tag-btn access-btn" type="button" @click="emit('accessClick')">
        <span>Key 与发信审批</span>
        <span v-if="mailboxAdminStore.pendingApprovalCount > 0" class="pending-badge">
          {{ mailboxAdminStore.pendingApprovalCount }}
        </span>
      </button>
      <div class="footer-buttons">
        <button class="settings-btn" title="设置" @click="emit('settingsClick')">
          ⚙ 设置
        </button>
        <button class="help-btn" title="使用帮助" @click="emit('helpClick')">
          ❓ 帮助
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
  width: 244px;
  flex-shrink: 0;
  background: #fff;
  border-right: 1px solid #e5e7eb;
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
  padding: 10px 12px;
  background: linear-gradient(135deg, #4f46e5 0%, #6366f1 100%);
  color: white;
  border: none;
  border-radius: 10px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  transition: transform 0.15s, box-shadow 0.15s;
  box-shadow: 0 2px 6px rgba(79, 70, 229, 0.25);
}

.compose-btn:hover {
  transform: translateY(-1px);
  box-shadow: 0 4px 10px rgba(79, 70, 229, 0.35);
}

.global-agent-btn {
  width: 100%;
  padding: 8px 12px;
  background: #f5f3ff;
  color: #5b21b6;
  border: 1px solid #ddd6fe;
  border-radius: 10px;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background 0.15s;
}

.global-agent-btn:hover {
  background: #ede9fe;
}

.labels-section {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 0 8px;
}

.labels-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.group-title {
  padding: 6px 10px 4px;
  font-size: 11px;
  font-weight: 600;
  color: #9ca3af;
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
  color: #374151;
  font-size: 13px;
  transition: background 0.15s;
  width: 100%;
  box-sizing: border-box;
}

.label-item:hover {
  background: #f3f4f6;
}

.label-item.active {
  background: #eef2ff;
  color: #4338ca;
  font-weight: 600;
}

.label-icon {
  flex: 0 0 18px;
  text-align: center;
  font-size: 15px;
}

.color-dot {
  width: 10px;
  height: 10px;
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
  padding: 1px 6px;
  background: #f3f4f6;
  border-radius: 10px;
  font-size: 11px;
  color: #6b7280;
}

.label-item.active .label-count {
  background: #e0e7ff;
  color: #4338ca;
}

.label-actions {
  display: flex;
  gap: 4px;
}

.label-action-btn {
  border: 0;
  background: transparent;
  color: #6b7280;
  cursor: pointer;
  padding: 2px 4px;
  border-radius: 4px;
  font-size: 12px;
}

.label-action-btn:hover {
  background: #e5e7eb;
  color: #111827;
}

.label-action-btn.danger:hover {
  background: #fee2e2;
  color: #dc2626;
}

.sidebar-footer {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border-top: 1px solid #e5e7eb;
  margin-top: auto;
}

.add-tag-btn {
  padding: 7px 10px;
  background: transparent;
  border: 1px dashed #cbd5e1;
  border-radius: 8px;
  cursor: pointer;
  color: #4f46e5;
  font-size: 13px;
  font-weight: 500;
}

.add-tag-btn:hover {
  background: #f5f3ff;
  border-color: #6366f1;
}

.access-btn {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.pending-badge {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: #dc2626;
  color: #fff;
  font-size: 11px;
  line-height: 18px;
  text-align: center;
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
  color: #374151;
}

.tag-input {
  padding: 7px 10px;
  border: 1px solid #c7d2fe;
  border-radius: 6px;
  font-size: 13px;
  outline: none;
  width: 100%;
  box-sizing: border-box;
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
  border-color: #111827;
  transform: scale(1.1);
}

.input-actions {
  display: flex;
  gap: 6px;
}

.action-btn {
  flex: 1;
  padding: 6px 10px;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  background: white;
  cursor: pointer;
  font-size: 12px;
}

.action-btn.confirm {
  color: #fff;
  background: #4f46e5;
  border-color: #4f46e5;
}

.action-btn.cancel {
  color: #4b5563;
}

.footer-buttons {
  display: flex;
  gap: 8px;
}

.settings-btn,
.help-btn {
  flex: 1;
  padding: 7px 8px;
  background: #f9fafb;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  cursor: pointer;
  color: #4b5563;
  font-size: 12px;
}

.settings-btn:hover,
.help-btn:hover {
  background: #f3f4f6;
  color: #111827;
}
</style>
