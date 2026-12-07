import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import Sidebar from '../components/Sidebar.vue'
import { useMailStore } from '../stores/mailStore'

vi.mock('../api/client', () => ({
  listWorkspaceMailItems: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  listMailbox: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 })
}))

describe('Sidebar mailbox folders', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    const storage = new Map<string, string>()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => storage.set(key, value),
      removeItem: (key: string) => storage.delete(key)
    })
  })

  afterEach(() => vi.unstubAllGlobals())

  it('opens archive and synced drafts independently of the local compose draft', async () => {
    const store = useMailStore()
    localStorage.setItem('smartmail_draft_anonymous', JSON.stringify({ subject: 'Local draft' }))
    store.refreshDraftCount()
    const wrapper = mount(Sidebar, { global: { stubs: { 'el-dialog': true } } })
    const select = (name: string) => wrapper.findAll('button.label-item')
      .find(button => button.find('.label-name').text() === name)!

    await select('归档').trigger('click')
    await flushPromises()
    expect(store.currentLabel).toBe('ARCHIVE')
    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith('archive', undefined, undefined, 1, 20)

    await select('邮箱草稿').trigger('click')
    await flushPromises()
    expect(store.currentLabel).toBe('DRAFTS')
    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith('drafts', undefined, undefined, 1, 20)
    expect(wrapper.emitted('draftClick')).toBeUndefined()

    const localDraft = select('本地草稿')
    expect(localDraft.find('.label-count').text()).toBe('1')
    await localDraft.trigger('click')
    expect(wrapper.emitted('draftClick')).toEqual([[]])
    expect(store.currentLabel).toBe('DRAFTS')

    store.userSettings.aiEnabled = false
    await select('归档').trigger('click')
    await flushPromises()
    expect(apiClient.listMailbox).toHaveBeenCalledWith('ARCHIVE', 1, 20)
  })
})
