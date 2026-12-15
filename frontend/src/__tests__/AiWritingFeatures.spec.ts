import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import DailyBriefingCard from '../components/DailyBriefingCard.vue'
import PreSendCheckModal from '../components/PreSendCheckModal.vue'
import { useMailStore } from '../stores/mailStore'

vi.mock('../api/client', () => ({
  getDailyBriefing: vi.fn().mockResolvedValue({
    overview: '今日有 1 封高优课程邮件待处理。',
    highlights: ['系统架构终稿提交提醒'],
    todos: [
      {
        title: '提交体系结构实验终稿',
        deadline: '今晚 22:00',
        priority: 'URGENT',
        mailItemId: 88,
        subject: '实验终稿提醒'
      }
    ],
    mailCount: 3,
    unreadCount: 1,
    mode: 'llm',
    provider: 'DEEPSEEK',
    model: 'deepseek-chat'
  }),
  listMailbox: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  listWorkspaceMailItems: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  getWorkspaceViews: vi.fn().mockResolvedValue({ views: [], folders: [], categories: [] }),
  pollNotifications: vi.fn().mockResolvedValue({
    unreadCount: 0, newMailCount: 0, inboxCount: 0, junkCount: 0, unreadByLabel: {}, cursor: ''
  })
}))

describe('AI Writing, Briefing & PreSendCheck components', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('DailyBriefingCard fetches briefing on demand and navigates on todo click', async () => {
    const store = useMailStore()
    store.user = { id: '1', email: 'demo@smartmail.local', name: '李明轩' }

    const wrapper = mount(DailyBriefingCard)
    // Does not auto-burn tokens on mount
    expect(apiClient.getDailyBriefing).not.toHaveBeenCalled()

    await wrapper.find('button.gen-btn').trigger('click')
    await flushPromises()

    expect(apiClient.getDailyBriefing).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('今日有 1 封高优课程邮件待处理。')
    expect(wrapper.text()).toContain('提交体系结构实验终稿')

    await wrapper.find('button.todo-item').trigger('click')
    expect(wrapper.emitted('selectMail')).toEqual([[88]])
  })

  it('PreSendCheckModal shows issues and emits apply or sendAnyway', async () => {
    const wrapper = mount(PreSendCheckModal, {
      props: {
        visible: true,
        result: {
          needsAttention: true,
          issues: [
            {
              type: 'MISSING_ATTACHMENT',
              severity: 'HIGH',
              message: '正文提到附件但未上传附件',
              suggestion: '请添加附件后再发送'
            }
          ],
          suggestedSubject: '项目设计文档（含附件）',
          suggestedContent: '您好，项目设计文档见附件，请查收。',
          mode: 'llm',
          model: 'deepseek-chat'
        }
      }
    })

    expect(wrapper.text()).toContain('正文提到附件但未上传附件')
    expect(wrapper.text()).toContain('一键采纳修改')

    await wrapper.find('button.btn-apply').trigger('click')
    expect(wrapper.emitted('apply')).toBeTruthy()

    await wrapper.find('button.btn-send').trigger('click')
    expect(wrapper.emitted('sendAnyway')).toBeTruthy()
  })
})
