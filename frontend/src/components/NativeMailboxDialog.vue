<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, ref, resolveComponent, watch } from 'vue'
import { ApiError } from '../api/client'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import type { NativeMailbox } from '../types/mail'

const props = defineProps<{ modelValue: boolean
  embedded?: boolean }>()
const dialog = resolveComponent('el-dialog')
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  manageKeys: [accountId: number]
  accountsChanged: []
}>()

const adminStore = useMailboxAdminStore()

const prefix = ref('')
const displayName = ref('')
const createError = ref('')
const deletingId = ref<number | string | null>(null)
const deleteConfirm = ref('')
const deleteError = ref('')
const deleteBusyId = ref<number | string | null>(null)

const RESERVED = new Set(['postmaster', 'abuse', 'admin', 'root', 'mailer-daemon', 'no-reply', 'noreply'])

const nativeMailboxes = computed(() => adminStore.nativeMailboxes)
const deletingMailbox = computed(() =>
  nativeMailboxes.value.find(mailbox => mailbox.id === deletingId.value) || null)

const domain = computed(() => {
  const existing = nativeMailboxes.value.find(mailbox => mailbox.address.includes('@'))
  return existing?.address.split('@')[1] || ''
})

const validateLocalPart = (value: string): string => {
  const local = value.trim().toLowerCase()
  if (!local) return '请填写邮箱地址前缀'
  if (local.length > 64) return '地址前缀不能超过 64 个字符'
  if (!/^[a-z0-9._-]+$/.test(local)) return '地址前缀只能包含小写字母、数字、点、下划线和短横线'
  if (local.startsWith('.') || local.endsWith('.')) return '地址前缀不能以点开头或结尾'
  if (local.includes('..')) return '地址前缀不能包含连续的点'
  if (RESERVED.has(local)) return '该地址前缀为系统保留字，请换一个'
  return ''
}

const load = async () => {
  try {
    await adminStore.loadNativeMailboxes()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法读取原生邮箱')
  }
}

watch(() => props.modelValue, open => {
  if (!open) return
  prefix.value = ''
  displayName.value = ''
  deleteConfirm.value = ''
  deleteError.value = ''
  createError.value = ''
  deletingId.value = null
  adminStore.clearDeleteResult()
  void load()
}, { immediate: true })

watch(() => props.modelValue, open => {
  if (!open) deletingId.value = null
})

const createMailbox = async () => {
  const localPart = prefix.value.trim().toLowerCase()
  const validation = validateLocalPart(localPart)
  createError.value = validation
  if (validation) return
  try {
    const mailbox = await adminStore.createNativeMailbox({
      localPart,
      displayName: displayName.value.trim() || undefined
    })
    prefix.value = ''
    displayName.value = ''
    emit('accountsChanged')
    ElMessage.success(`已创建 ${mailbox.address}`)
  } catch (error) {
    createError.value = error instanceof ApiError && error.status === 409
      ? '该地址已被占用，请更换地址前缀'
      : error instanceof Error ? error.message : '创建原生邮箱失败'
  }
}

const canDelete = (mailbox: NativeMailbox) => mailbox.status === 'ACTIVE' || mailbox.status === 'DELETING'

const startDelete = (mailbox: NativeMailbox) => {
  if (deleteBusyId.value !== null || !canDelete(mailbox)) return
  deletingId.value = mailbox.id
  deleteConfirm.value = ''
  deleteError.value = ''
  adminStore.clearDeleteResult()
}

const cancelDelete = () => {
  deletingId.value = null
  deleteConfirm.value = ''
  deleteError.value = ''
}

const confirmDelete = async (mailbox: NativeMailbox) => {
  if (deleteConfirm.value.trim().toLowerCase() !== mailbox.address.toLowerCase()) {
    deleteError.value = '输入的完整地址与待删除邮箱不一致，请重新输入'
    return
  }
  deleteBusyId.value = mailbox.id
  deleteError.value = ''
  try {
    const result = await adminStore.deleteNativeMailbox(mailbox.id, mailbox.address)
    deletingId.value = null
    deleteConfirm.value = ''
    emit('accountsChanged')
    ElMessage.success(result.alreadyDeleted
      ? `${result.address} 此前已完成删除`
      : `${result.address} 已永久删除`)
  } catch (error) {
    deleteError.value = error instanceof ApiError && error.status === 409
      ? '删除仍在进行中，请保留本页并重试'
      : error instanceof Error ? error.message : '永久删除失败，可重试'
  } finally {
    deleteBusyId.value = null
  }
}

const statusLabel = (status: string) => ({
  ACTIVE: '使用中',
  DELETING: '删除中',
  DELETED: '已删除'
} as Record<string, string>)[status] || status

const formatTime = (value?: string | null) =>
  value ? new Date(value).toLocaleString() : '—'

const emitManageKeys = (mailbox: NativeMailbox) => {
  emit('manageKeys', mailbox.accountId)
}
</script>

<template>
  <component
    :is="embedded ? 'section' : dialog"
    v-bind="embedded ? {} : { modelValue, title: 'SMail 原生邮箱', width: 'min(760px, 96vw)' }"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <p class="intro">
      原生邮箱由 SMail Server 管理，不需要绑定 Gmail 或 QQ。创建后即可签发 Key，通过 SMail Core 收发公网邮件。
    </p>

    <section class="create-section">
      <h3>创建原生邮箱</h3>
      <form class="create-form" @submit.prevent="createMailbox">
        <label>
          <span>地址前缀</span>
          <div class="address-input">
            <input
              v-model="prefix"
              type="text"
              maxlength="64"
              placeholder="例如 review"
              aria-label="原生邮箱地址前缀"
              :disabled="adminStore.creatingNative"
            />
            <span class="domain-suffix">@{{ domain || '（域名由服务端配置）' }}</span>
          </div>
        </label>
        <label>
          <span>显示名称（可选）</span>
          <input
            v-model="displayName"
            type="text"
            maxlength="64"
            placeholder="例如 Review Agent"
            :disabled="adminStore.creatingNative"
          />
        </label>
        <button type="submit" class="primary-btn" :disabled="adminStore.creatingNative">
          {{ adminStore.creatingNative ? '创建中…' : '创建邮箱' }}
        </button>
      </form>
      <p class="hint">地址由小写字母、数字、点、下划线和短横线组成，不能以点开头或结尾。域名由服务端配置。</p>
      <p v-if="createError" class="error-text" role="alert">{{ createError }}</p>
    </section>

    <section class="list-section">
      <div class="list-head">
        <h3>我的原生邮箱（{{ nativeMailboxes.length }}）</h3>
        <button type="button" class="link-btn" :disabled="adminStore.nativeLoading" @click="load">
          {{ adminStore.nativeLoading ? '读取中…' : '刷新' }}
        </button>
      </div>
      <p v-if="adminStore.nativeError" class="error-text">{{ adminStore.nativeError }}</p>
      <p v-else-if="nativeMailboxes.length === 0" class="empty-hint">还没有创建原生邮箱。</p>
      <ul v-else class="mailbox-list">
        <li v-for="mailbox in nativeMailboxes" :key="mailbox.id" class="mailbox-card">
          <div class="mailbox-head">
            <div class="mailbox-title">
              <strong>{{ mailbox.address }}</strong>
              <span class="status-chip" :class="`status-${mailbox.status.toLowerCase()}`">
                {{ statusLabel(mailbox.status) }}
              </span>
              <span v-if="mailbox.generation && mailbox.generation > 1" class="generation-tag">
                第 {{ mailbox.generation }} 次创建
              </span>
            </div>
            <div class="mailbox-actions">
              <button
                type="button"
                class="secondary-btn"
                :disabled="mailbox.status !== 'ACTIVE'"
                @click="emitManageKeys(mailbox)"
              >发 Key</button>
              <button
                type="button"
                class="danger-btn"
                :disabled="!canDelete(mailbox) || deleteBusyId !== null"
                @click="startDelete(mailbox)"
              >{{ mailbox.status === 'DELETING' ? '继续删除' : '永久删除' }}</button>
            </div>
          </div>
          <div class="mailbox-meta">
            <span v-if="mailbox.displayName">显示名称：{{ mailbox.displayName }}</span>
            <span>邮箱内部 ID：{{ mailbox.id }}</span>
            <span v-if="mailbox.accountId !== mailbox.id">账号 ID：{{ mailbox.accountId }}</span>
            <span>创建时间：{{ formatTime(mailbox.createdAt) }}</span>
          </div>

          <div v-if="deletingMailbox && deletingMailbox.id === mailbox.id" class="delete-panel">
            <p class="delete-warning">
              永久删除会清除该邮箱的邮件和附件、撤销全部 Key、取消待审批发信，并从邮件服务移除收件地址。此操作不可恢复。
            </p>
            <label>
              <span>请输入完整邮箱地址 <strong>{{ mailbox.address }}</strong> 以确认</span>
              <input
                v-model="deleteConfirm"
                type="text"
                :placeholder="mailbox.address"
                :aria-label="`确认删除 ${mailbox.address}`"
                :disabled="deleteBusyId === mailbox.id"
              />
            </label>
            <p v-if="deleteError" class="error-text" role="alert">{{ deleteError }}</p>
            <div class="delete-actions">
              <button
                type="button"
                class="danger-btn"
                :disabled="deleteBusyId === mailbox.id"
                @click="confirmDelete(mailbox)"
              >{{ deleteBusyId === mailbox.id ? '删除中…' : '确认永久删除' }}</button>
              <button type="button" class="link-btn" :disabled="deleteBusyId === mailbox.id" @click="cancelDelete">取消</button>
            </div>
          </div>
        </li>
      </ul>
    </section>

    <section v-if="adminStore.lastDeleteResult" class="delete-result" role="status">
      <h3>删除结果</h3>
      <p><strong>{{ adminStore.lastDeleteResult.address }}</strong> 已永久删除。</p>
      <ul>
        <li>状态：{{ adminStore.lastDeleteResult.status }}<span v-if="adminStore.lastDeleteResult.alreadyDeleted">（此前已完成）</span></li>
        <li>完成时间：{{ formatTime(adminStore.lastDeleteResult.deletedAt) }}</li>
        <li v-if="adminStore.lastDeleteResult.revokedKeyCount !== undefined">
          已撤销 Key：{{ adminStore.lastDeleteResult.revokedKeyCount }} 把
        </li>
        <li v-if="adminStore.lastDeleteResult.cancelledApprovalCount !== undefined">
          已取消待审批：{{ adminStore.lastDeleteResult.cancelledApprovalCount }} 条
        </li>
        <li v-if="adminStore.lastDeleteResult.purgedMailCount !== undefined">
          已清除邮件：{{ adminStore.lastDeleteResult.purgedMailCount }} 封
        </li>
      </ul>
      <button type="button" class="link-btn" @click="adminStore.clearDeleteResult()">关闭</button>
    </section>
  </component>
</template>

<style scoped>
.intro { margin: 0 0 14px; color: var(--text-secondary); font-size: 13px; line-height: 1.6; }
.create-section, .list-section { border-top: 1px solid var(--border); padding-top: 14px; margin-top: 14px; }
.create-section h3, .list-section h3, .delete-result h3 { margin: 0 0 10px; font-size: 14px; color: var(--text-primary); }
.create-form { display: grid; grid-template-columns: minmax(220px, 1fr) minmax(180px, 1fr) auto; gap: 10px; align-items: end; }
.create-form label { display: grid; gap: 4px; font-size: 12px; color: var(--text-secondary); }
.create-form input {
  border: 1px solid var(--border-strong);
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
  box-sizing: border-box;
  width: 100%;
}
.address-input { display: flex; align-items: center; gap: 6px; }
.domain-suffix { font-size: 12px; color: var(--text-secondary); white-space: nowrap; }
.hint { margin: 8px 0 0; color: var(--text-secondary); font-size: 12px; line-height: 1.5; }
.error-text { color: var(--danger); font-size: 12px; margin: 6px 0 0; }
.primary-btn, .secondary-btn, .danger-btn {
  border-radius: 8px;
  min-height: 34px;
  padding: 0 12px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.primary-btn { border: 0; background: var(--text-primary); color: var(--bg-surface); }
.secondary-btn { border: 1px solid var(--border-strong); background: var(--bg-surface); color: var(--text-secondary); }
.danger-btn { border: 1px solid var(--danger); background: var(--danger-soft); color: var(--danger); }
.primary-btn:disabled, .secondary-btn:disabled, .danger-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.list-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.link-btn { border: 0; background: transparent; color: var(--text-primary); font-size: 12px; cursor: pointer; padding: 0; }
.empty-hint { color: var(--text-secondary); font-size: 13px; }
.mailbox-list { list-style: none; margin: 10px 0 0; padding: 0; display: grid; gap: 10px; }
.mailbox-card { border: 1px solid var(--border); border-radius: 10px; padding: 12px; }
.mailbox-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.mailbox-title { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.mailbox-actions { display: flex; gap: 8px; }
.status-chip { padding: 1px 8px; border-radius: var(--radius-xs); font-size: 11px; background: var(--bg-hover); color: var(--text-secondary); }
.status-chip.status-active { background: var(--success-soft); color: var(--success-strong); }
.status-chip.status-deleting { background: var(--warning-soft); color: var(--warning-strong); }
.generation-tag { padding: 1px 6px; border-radius: 4px; background: var(--bg-subtle); color: var(--text-secondary); font-size: 11px; }
.mailbox-meta { display: flex; flex-wrap: wrap; gap: 4px 14px; margin-top: 6px; font-size: 12px; color: var(--text-secondary); }
.delete-panel { margin-top: 10px; padding-top: 10px; border-top: 1px dashed var(--danger); }
.delete-warning { margin: 0 0 8px; color: var(--danger); font-size: 12px; line-height: 1.6; }
.delete-panel label { display: grid; gap: 4px; font-size: 12px; color: var(--text-secondary); }
.delete-panel input {
  border: 1px solid var(--danger);
  border-radius: 6px;
  min-height: 34px;
  padding: 4px 8px;
  font: inherit;
  max-width: 340px;
}
.delete-actions { display: flex; align-items: center; gap: 10px; margin-top: 8px; }
.delete-result { margin-top: 14px; border: 1px solid var(--success); background: var(--success-soft); border-radius: 10px; padding: 12px; color: var(--success-strong); }
.delete-result p { margin: 0 0 6px; font-size: 13px; }
.delete-result ul { margin: 0 0 8px; padding-left: 18px; font-size: 12px; line-height: 1.7; }
</style>
