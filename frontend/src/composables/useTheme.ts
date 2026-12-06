import { computed, ref } from 'vue'

export type ThemeMode = 'light' | 'dark'

const STORAGE_KEY = 'smartmail_theme'
const theme = ref<ThemeMode>('light')

function applyThemeAttr(mode: ThemeMode): void {
  if (typeof document !== 'undefined') {
    document.documentElement.setAttribute('data-theme', mode)
  }
}

export function initTheme(): ThemeMode {
  let resolved: ThemeMode = 'light'
  if (typeof window !== 'undefined') {
    try {
      const saved = window.localStorage.getItem(STORAGE_KEY)
      if (saved === 'dark' || saved === 'light') {
        resolved = saved
      }
    } catch {
      resolved = 'light'
    }
  }
  theme.value = resolved
  applyThemeAttr(resolved)
  return resolved
}

export function useTheme() {
  const isDark = computed(() => theme.value === 'dark')

  const setTheme = (mode: ThemeMode): void => {
    theme.value = mode
    applyThemeAttr(mode)
    if (typeof window !== 'undefined') {
      try {
        window.localStorage.setItem(STORAGE_KEY, mode)
      } catch {
        // ignore storage quota errors
      }
    }
  }

  const toggleTheme = (): ThemeMode => {
    const next: ThemeMode = theme.value === 'dark' ? 'light' : 'dark'
    setTheme(next)
    return next
  }

  return {
    theme,
    isDark,
    setTheme,
    toggleTheme
  }
}
