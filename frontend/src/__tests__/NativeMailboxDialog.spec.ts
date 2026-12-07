import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import NativeMailboxDialog from '../components/NativeMailboxDialog.vue'
import type { NativeMailbox } from '../types/mail'

vi.mock('../api/client', () => ({
  ApiError: class ApiError extends Error {
    constructor(message: string, public readonly status?: number) {
      super(message)
    }
  },
  listNativeMailboxes: vi.fn(),
  createNativeMailbox: vi.fn(),
  deleteNativeMailbox: vi.fn()
}))

const mailbox = (overrides: Partial<NativeMailbox> = {}): NativeMailbox => ({
  id: 12,
  accountId: 34,
  address: 'review@smail.local',
  localPart: 'review',
  displayName: 'Review Agent',
  domain: 'smail.local',
  status: 'ACTIVE',
  generation: 1,
  createdAt: '2026-12-07T08:00:00',
  deletedAt: null,
  ...overrides
})

const mountDialog = () => mount(NativeMailboxDialog, {
  props: { modelValue: true },
  global: {
    stubs: {
      'el-dialog': { template: '<div class="dialog-stub"><slot /></div>' }
    }
  }
})

const buttonByText = (wrapper: ReturnType<typeof mountDialog>, text: string) =>
  wrapper.findAll('button').find(button => button.text().includes(text))!

describe('NativeMailboxDialog', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    vi.mocked(apiClient.listNativeMailboxes).mockResolvedValue([mailbox()])
  })

  it('lists native mailboxes and offers key management per mailbox', async () => {
    const wrapper = mountDialog()
    await flushPromises()

    expect(wrapper.text()).toContain('review@smail.local')
    expect(wrapper.text()).toContain('使用中')
    expect(wrapper.text()).toContain('邮箱内部 ID：12')
    expect(wrapper.text()).toContain('账号 ID：34')

    await buttonByText(wrapper, '发 Key').trigger('click')
    expect(wrapper.emitted('manageKeys')).toEqual([[34]])
  })

  it('creates a native mailbox from a local part without third-party binding', async () => {
    vi.mocked(apiClient.createNativeMailbox).mockResolvedValue(mailbox({
      id: 13,
      accountId: 35,
      address: 'agent@smail.local',
      localPart: 'agent',
      displayName: 'Agent'
    }))

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[aria-label="原生邮箱地址前缀"]').setValue('agent')
    await wrapper.find('input[placeholder="例如 Review Agent"]').setValue('Agent')
    await wrapper.find('form.create-form').trigger('submit')
    await flushPromises()

    expect(apiClient.createNativeMailbox).toHaveBeenCalledWith({ localPart: 'agent', displayName: 'Agent' })
    expect(wrapper.text()).toContain('agent@smail.local')
  })

  it('rejects invalid local parts locally before calling the server', async () => {
    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[aria-label="原生邮箱地址前缀"]').setValue('bad..address')
    await wrapper.find('form.create-form').trigger('submit')
    await flushPromises()

    expect(apiClient.createNativeMailbox).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('不能包含连续的点')
  })

  it('requires the exact full address before permanent deletion', async () => {
    vi.mocked(apiClient.deleteNativeMailbox).mockResolvedValue({
      id: 12,
      address: 'review@smail.local',
      status: 'DELETED',
      alreadyDeleted: false,
      deletedAt: '2026-12-07T09:00:00',
      revokedKeyCount: 2,
      cancelledApprovalCount: 1,
      purgedMailCount: 7
    })

    const wrapper = mountDialog()
    await flushPromises()

    await buttonByText(wrapper, '永久删除').trigger('click')
    const input = wrapper.find('input[aria-label="确认删除 review@smail.local"]')
    await input.setValue('wrong@smail.local')
    await buttonByText(wrapper, '确认永久删除').trigger('click')
    await flushPromises()

    expect(apiClient.deleteNativeMailbox).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('输入的完整地址与待删除邮箱不一致')

    await input.setValue('review@smail.local')
    await buttonByText(wrapper, '确认永久删除').trigger('click')
    await flushPromises()

    expect(apiClient.deleteNativeMailbox).toHaveBeenCalledWith(12, 'review@smail.local')
    expect(wrapper.text()).toContain('删除结果')
    expect(wrapper.text()).toContain('已撤销 Key：2 把')
    expect(wrapper.text()).toContain('已取消待审批：1 条')
    expect(wrapper.text()).toContain('已清除邮件：7 封')
  })

  it('keeps the mailbox and allows retry when deletion is interrupted', async () => {
    vi.mocked(apiClient.deleteNativeMailbox)
      .mockRejectedValueOnce(new Error('删除清理未完成，请重试'))
      .mockResolvedValueOnce({
        id: 12,
        address: 'review@smail.local',
        status: 'DELETED',
        alreadyDeleted: false,
        deletedAt: '2026-12-07T09:00:00'
      })

    const wrapper = mountDialog()
    await flushPromises()

    await buttonByText(wrapper, '永久删除').trigger('click')
    await wrapper.find('input[aria-label="确认删除 review@smail.local"]').setValue('review@smail.local')
    await buttonByText(wrapper, '确认永久删除').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('删除清理未完成，请重试')
    expect(wrapper.text()).toContain('review@smail.local')

    await buttonByText(wrapper, '确认永久删除').trigger('click')
    await flushPromises()

    expect(apiClient.deleteNativeMailbox).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('删除结果')
  })

  it('allows retrying a mailbox left in DELETING with the same internal id', async () => {
    vi.mocked(apiClient.listNativeMailboxes).mockResolvedValue([mailbox({ status: 'DELETING' })])
    vi.mocked(apiClient.deleteNativeMailbox).mockResolvedValue({
      id: 12,
      address: 'review@smail.local',
      status: 'DELETED',
      alreadyDeleted: false,
      deletedAt: '2026-12-07T09:00:00'
    })

    const wrapper = mountDialog()
    await flushPromises()

    await buttonByText(wrapper, '继续删除').trigger('click')
    await wrapper.find('input[aria-label="确认删除 review@smail.local"]').setValue('review@smail.local')
    await buttonByText(wrapper, '确认永久删除').trigger('click')
    await flushPromises()

    expect(apiClient.deleteNativeMailbox).toHaveBeenCalledWith(12, 'review@smail.local')
  })

  it('uses a stable message when the server returns an empty conflict body', async () => {
    vi.mocked(apiClient.createNativeMailbox).mockRejectedValue(
      new apiClient.ApiError('', 409)
    )

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[aria-label="原生邮箱地址前缀"]').setValue('review')
    await wrapper.find('form.create-form').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain('该地址已被占用，请更换地址前缀')
  })

  it('surfaces duplicate address conflicts from the server', async () => {
    vi.mocked(apiClient.createNativeMailbox).mockRejectedValue(new Error('该地址已被占用'))

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[aria-label="原生邮箱地址前缀"]').setValue('review')
    await wrapper.find('form.create-form').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain('该地址已被占用')
  })
})
