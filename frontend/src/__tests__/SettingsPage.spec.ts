import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import SettingsPage from '../pages/SettingsPage.vue'

const { reloadMailAccounts } = vi.hoisted(() => ({
  reloadMailAccounts: vi.fn().mockResolvedValue(undefined)
}))

vi.mock('../stores/mailStore', () => ({
  useMailStore: () => ({ mailAccounts: [], reloadMailAccounts })
}))

beforeEach(() => {
  vi.stubGlobal('localStorage', { getItem: () => null, setItem: vi.fn() })
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.clearAllMocks()
})

describe('SettingsPage', () => {
  it('switches all six sections and opens account and key controls inline', async () => {
    const page = mount(SettingsPage, {
      global: {
        stubs: {
          SettingsDialog: true,
          MailAccountsDialog: true,
          NativeMailboxDialog: true,
          AccessControlDialog: true
        }
      }
    })
    await flushPromises()
    expect(reloadMailAccounts).toHaveBeenCalledOnce()

    const headings = ['通用', '外观', '邮箱账户', 'Agent', 'Mail Key', '通知']
    const buttons = page.findAll('nav button')
    expect(buttons.map(button => button.text())).toEqual(headings)
    for (const [index, button] of buttons.entries()) {
      await button.trigger('click')
      expect(page.get('h2').text()).toBe(headings[index])
      expect(button.attributes('aria-current')).toBe('page')
      if (headings[index] === '邮箱账户') {
        expect(page.get('mail-accounts-dialog-stub').attributes('embedded')).toBe('true')
      }
      if (headings[index] === 'Mail Key') {
        expect(page.get('access-control-dialog-stub').attributes('embedded')).toBe('true')
      }
    }
    expect(page.findAll('input[role="switch"]')).toHaveLength(5)
    page.unmount()
  })
})
