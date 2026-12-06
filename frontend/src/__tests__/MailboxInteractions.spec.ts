import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import * as api from '../api/client'
import ComposeDialog from '../components/ComposeDialog.vue'
import MailQuickSearch from '../components/MailQuickSearch.vue'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailDetail, ThreadMessage } from '../types/mail'
type SearchResults = Awaited<ReturnType<typeof api.searchMailbox>>

vi.mock('../api/client', () => ({ searchMailbox: vi.fn() }))

beforeEach(() => {
  const drafts = new Map<string, string>()
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => drafts.get(key) ?? null,
    setItem: (key: string, value: string) => drafts.set(key, value),
    removeItem: (key: string) => drafts.delete(key)
  })
  vi.clearAllMocks()
  vi.useFakeTimers()
  setActivePinia(createPinia())
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

const results = (itemId: number, subject: string): SearchResults => ({
  page: 1, pageSize: 8, total: 1,
  records: [{
    itemId, mailId: itemId, subject, senderEmail: 'teacher@smartmail.local',
    preview: '搜索结果', read: false, starred: false, folder: 'INBOX',
    hasAttachment: false, priority: 'NORMAL', receivedAt: '2026-12-06T00:00:00Z'
  }]
})

it('ignores a stale quick-search response and opens the keyboard-selected result', async () => {
  let resolveOld!: (value: SearchResults) => void
  vi.mocked(api.searchMailbox)
    .mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
    .mockResolvedValueOnce(results(42, '答辩安排'))
  const view = mount(MailQuickSearch, {
    props: { modelValue: true },
    global: { stubs: { 'el-dialog': { template: '<div><slot /></div>' } } }
  })
  const input = view.get('input')
  await input.setValue('早期')
  await vi.advanceTimersByTimeAsync(250)
  await input.setValue('答辩')
  await vi.advanceTimersByTimeAsync(250)
  resolveOld(results(12, '过期结果'))
  await flushPromises()
  expect(view.text()).toContain('答辩安排')
  expect(view.text()).not.toContain('过期结果')
  await input.trigger('keydown', { key: 'Enter' })
  expect(view.emitted('selectMail')).toEqual([[42]])
  view.unmount()
})

it('keeps the draft on undo and sends exactly once after the subsequent window', async () => {
  const store = useMailStore()
  store.userSettings.aiEnabled = false
  const send = vi.spyOn(store, 'sendMessage').mockResolvedValue({
    mailId: 1, messageNo: 'SM-1', delivery: { delivered: ['teacher@smartmail.local'], failed: [] }
  })
  const view = mount(ComposeDialog, { props: { modelValue: true } })
  await view.get('input[placeholder^="收件人"]').setValue('teacher@smartmail.local')
  await view.get('input[placeholder="主题"]').setValue('答辩')
  const body = view.get('textarea')
  await body.setValue('请查收')
  await view.get('.send-btn').trigger('click')
  await vi.advanceTimersByTimeAsync(4000)
  expect(send).not.toHaveBeenCalled()
  await view.get('.send-status button').trigger('click')
  await vi.advanceTimersByTimeAsync(1000)
  expect(send).not.toHaveBeenCalled()
  expect(body.element.value).toBe('请查收')
  await view.get('.send-btn').trigger('click')
  await vi.advanceTimersByTimeAsync(5000)
  expect(send).toHaveBeenCalledTimes(1)
  expect(send).toHaveBeenCalledWith(expect.objectContaining({ contentText: '请查收' }))
  view.unmount()
})

it('restores distinct reply drafts after switching messages in a thread', async () => {
  const store = useMailStore()
  store.userSettings.aiEnabled = false
  const first: MailDetail = {
    itemId: 1, mailId: 1, messageNo: 'SM-1', subject: '安排', senderEmail: 'teacher@smartmail.local',
    recipients: [], read: true, folder: 'INBOX', priority: 'NORMAL', contentText: '第一封',
    attachments: [], contentHtml: null, starred: false, aiResults: [], sentAt: '2026-12-06T00:00:00Z'
  }
  const thread: ThreadMessage[] = [
    { ...first, parentMailId: null, threadId: 1 },
    { ...first, mailId: 2, contentText: '第二封', parentMailId: 1, threadId: 1 }
  ]
  vi.spyOn(store, 'getMailDetailByItem').mockResolvedValue(first)
  vi.spyOn(store, 'getMailThread').mockResolvedValue(thread)
  const view = mount(MailDetailDrawer, { props: { itemId: 1 } })
  await flushPromises()
  const threadButtons = () => view.findAll('.thread details button')
  await threadButtons()[0].trigger('click')
  await view.get('.reply-panel textarea').setValue('第一封的回复')
  await threadButtons()[1].trigger('click')
  expect(view.get<HTMLTextAreaElement>('.reply-panel textarea').element.value).toBe('')
  await view.get('.reply-panel textarea').setValue('第二封的回复')
  await threadButtons()[0].trigger('click')
  expect(view.get<HTMLTextAreaElement>('.reply-panel textarea').element.value).toBe('第一封的回复')
  view.unmount()
  const reopened = mount(MailDetailDrawer, { props: { itemId: 1 } })
  await flushPromises()
  await reopened.findAll('.thread details button')[1].trigger('click')
  expect(reopened.get<HTMLTextAreaElement>('.reply-panel textarea').element.value).toBe('第二封的回复')
  reopened.unmount()
})
