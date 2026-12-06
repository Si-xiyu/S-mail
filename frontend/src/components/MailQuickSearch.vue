<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { searchMailbox } from '../api/client'
import type { MailboxItem } from '../types/mail'

const open = defineModel<boolean>({ required: true })
const emit = defineEmits<{ selectMail: [itemId: number] }>()

const query = ref('')
const input = ref<HTMLInputElement>()
const recent = ref<string[]>([])
const results = ref<MailboxItem[]>([])
const activeIndex = ref(0)
const loading = ref(false)
const error = ref('')
const keyword = computed(() => query.value.trim())
const optionCount = computed(() => keyword.value ? results.value.length : recent.value.length)
const activeOption = computed(() => optionCount.value ? `quick-mail-option-${activeIndex.value}` : undefined)

watch([open, keyword], ([visible, text], _, onCleanup) => {
  results.value = []
  error.value = ''
  activeIndex.value = 0
  loading.value = visible && Boolean(text)
  if (!loading.value) return

  let outdated = false
  const timer = window.setTimeout(async () => {
    try {
      const response = await searchMailbox({ keyword: text, pageSize: 8 })
      if (!outdated) results.value = response.records
    } catch (cause) {
      if (!outdated) error.value = cause instanceof Error ? cause.message : '搜索失败'
    } finally {
      if (!outdated) loading.value = false
    }
  }, 250)
  onCleanup(() => {
    outdated = true
    window.clearTimeout(timer)
  })
}, { flush: 'sync' })

const move = (offset: number) => {
  if (!optionCount.value) return
  activeIndex.value = (activeIndex.value + offset + optionCount.value) % optionCount.value
  void nextTick(() => document.getElementById(activeOption.value ?? '')?.scrollIntoView?.({ block: 'nearest' }))
}

const chooseMail = (mail: MailboxItem) => {
  recent.value = [keyword.value, ...recent.value.filter(value => value !== keyword.value)].slice(0, 5)
  open.value = false
  query.value = ''
  emit('selectMail', mail.itemId)
}

const chooseActive = () => {
  if (!optionCount.value) return
  if (keyword.value) chooseMail(results.value[activeIndex.value])
  else query.value = recent.value[activeIndex.value]
}

const focusInput = () => {
  input.value?.focus()
  input.value?.select()
}
</script>

<template>
  <el-dialog
    v-model="open"
    title="快捷搜索"
    width="min(560px, 92vw)"
    append-to-body
    @opened="focusInput"
  >
    <input
      ref="input"
      v-model="query"
      class="quick-search-input"
      aria-label="搜索所有邮件"
      role="combobox"
      aria-autocomplete="list"
      aria-controls="quick-mail-results"
      :aria-expanded="optionCount > 0"
      :aria-activedescendant="activeOption"
      placeholder="搜索主题、发件人或正文"
      @keydown.down.prevent="move(1)"
      @keydown.up.prevent="move(-1)"
      @keydown.enter.prevent="!$event.isComposing && chooseActive()"
    />
    <p v-if="loading" role="status">正在搜索…</p>
    <p v-else-if="error" role="alert">{{ error }}</p>
    <p v-else-if="keyword && !results.length" role="status">未找到匹配的邮件</p>
    <p v-else-if="!keyword && recent.length">最近搜索</p>

    <ul id="quick-mail-results" class="quick-search-results" role="listbox" aria-label="快捷搜索结果">
      <template v-if="keyword">
        <li
          v-for="(mail, index) in results"
          :id="`quick-mail-option-${index}`"
          :key="mail.itemId"
          role="option"
          :aria-selected="activeIndex === index"
          @mousedown.prevent
          @click="chooseMail(mail)"
        >
          <strong>{{ mail.subject || '无主题' }}</strong>
          <small>{{ mail.senderEmail }} · {{ mail.preview }}</small>
        </li>
      </template>
      <template v-else>
        <li
          v-for="(text, index) in recent"
          :id="`quick-mail-option-${index}`"
          :key="text"
          role="option"
          :aria-selected="activeIndex === index"
          @mousedown.prevent
          @click="query = text; focusInput()"
        >{{ text }}</li>
      </template>
    </ul>
  </el-dialog>
</template>

<style scoped>
.quick-search-input {
  box-sizing: border-box;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid #9ca3af;
  border-radius: 6px;
  font: inherit;
}

.quick-search-results {
  max-height: 320px;
  overflow-y: auto;
  list-style: none;
  margin: 8px 0 0;
  padding: 0;
}

.quick-search-results li {
  display: grid;
  gap: 4px;
  border-radius: 6px;
  padding: 8px 10px;
  cursor: pointer;
}

.quick-search-results small {
  color: #4b5563;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.quick-search-results li[aria-selected="true"],
.quick-search-results li:hover {
  background: #eef2ff;
}
</style>
