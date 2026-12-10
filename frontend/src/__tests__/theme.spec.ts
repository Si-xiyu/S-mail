import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const storage = new Map<string, string>()

const installBrowserStubs = () => {
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => storage.get(key) ?? null,
    setItem: (key: string, value: string) => storage.set(key, value),
    removeItem: (key: string) => storage.delete(key),
    clear: () => storage.clear()
  })
  vi.stubGlobal('matchMedia', vi.fn().mockImplementation((query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
    addListener: vi.fn(),
    removeListener: vi.fn(),
    dispatchEvent: vi.fn()
  })))
}

describe('theme tokens', () => {
  beforeEach(() => {
    vi.resetModules()
    storage.clear()
    document.documentElement.removeAttribute('data-theme')
    installBrowserStubs()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('follows the system by default and persists a manual choice', async () => {
    const theme = await import('../theme')
    theme.initTheme()
    expect(document.documentElement.dataset.theme).toBe('light')

    theme.setThemeMode('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(storage.get(theme.THEME_STORAGE_KEY)).toBe('dark')

    vi.resetModules()
    const restored = await import('../theme')
    restored.initTheme()
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(restored.useTheme().mode.value).toBe('dark')
  })

  it('cycles system → light → dark → system', async () => {
    const theme = await import('../theme')
    theme.initTheme()
    theme.cycleThemeMode()
    expect(theme.useTheme().mode.value).toBe('light')
    theme.cycleThemeMode()
    expect(theme.useTheme().mode.value).toBe('dark')
    theme.cycleThemeMode()
    expect(theme.useTheme().mode.value).toBe('system')
  })
})
