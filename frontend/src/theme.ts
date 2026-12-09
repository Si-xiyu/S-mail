import { computed, readonly, ref } from 'vue'

export type ThemeMode = 'system' | 'light' | 'dark'
export type ResolvedTheme = 'light' | 'dark'

const STORAGE_KEY = 'smartmail_theme'
export const LIST_DENSITY_STORAGE_KEY = 'smartmail_list_density'
const VALID_MODES: ThemeMode[] = ['system', 'light', 'dark']

const readStoredMode = (): ThemeMode => {
  try {
    const stored = localStorage.getItem(STORAGE_KEY) as ThemeMode | null
    return stored && VALID_MODES.includes(stored) ? stored : 'system'
  } catch {
    return 'system'
  }
}

const systemPrefersDark = ref(false)
const mode = ref<ThemeMode>(readStoredMode())
let mediaQuery: MediaQueryList | null = null
let initialized = false

const resolvedTheme = computed<ResolvedTheme>(() => {
  if (mode.value === 'system') return systemPrefersDark.value ? 'dark' : 'light'
  return mode.value
})

const syncMediaPreference = () => {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return
  mediaQuery = window.matchMedia('(prefers-color-scheme: dark)')
  systemPrefersDark.value = mediaQuery.matches
}

const applyTheme = () => {
  if (typeof document === 'undefined') return
  const resolved = resolvedTheme.value
  document.documentElement.dataset.theme = resolved
  document.documentElement.style.colorScheme = resolved
}

const handleSystemChange = (event: MediaQueryListEvent) => {
  systemPrefersDark.value = event.matches
  if (mode.value === 'system') applyTheme()
}

export const applyListDensity = () => {
  document.documentElement.dataset.listDensity =
    localStorage.getItem(LIST_DENSITY_STORAGE_KEY) === 'compact' ? 'compact' : 'comfortable'
}

const handleAppearanceStorage = (event: StorageEvent) => {
  if (event.key === STORAGE_KEY || event.key === null) {
    mode.value = readStoredMode()
    applyTheme()
  }
  if (event.key === LIST_DENSITY_STORAGE_KEY || event.key === null) applyListDensity()
}

export const initTheme = () => {
  if (initialized) {
    applyTheme()
    return
  }
  initialized = true
  syncMediaPreference()
  mediaQuery?.addEventListener?.('change', handleSystemChange)
  window.addEventListener('storage', handleAppearanceStorage)
  applyListDensity()
  applyTheme()
}

export const setThemeMode = (next: ThemeMode) => {
  mode.value = next
  try {
    localStorage.setItem(STORAGE_KEY, next)
  } catch {
    // A private-mode storage failure must not block theme switching.
  }
  applyTheme()
}

export const cycleThemeMode = () => {
  const next: ThemeMode = mode.value === 'system' ? 'light' : mode.value === 'light' ? 'dark' : 'system'
  setThemeMode(next)
}

export const useTheme = () => ({
  mode: readonly(mode),
  resolvedTheme: readonly(resolvedTheme),
  setThemeMode,
  cycleThemeMode
})

export const THEME_STORAGE_KEY = STORAGE_KEY
