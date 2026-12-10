import { createRouter, createWebHistory, RouteRecordRaw, NavigationGuardNext, RouteLocationNormalized } from 'vue-router'
import { useMailStore } from './stores/mailStore'
import AuthLayout from './pages/AuthLayout.vue'
import LoginPage from './pages/LoginPage.vue'
import RegisterPage from './pages/RegisterPage.vue'
import MailApp from './pages/MailApp.vue'

const routes: RouteRecordRaw[] = [
  {
    path: '/settings',
    component: () => import('./pages/SettingsPage.vue'),
    beforeEnter: () => useMailStore().user ? true : '/auth/login'
  },
  {
    path: '/auth',
    component: AuthLayout,
    children: [
      {
        path: 'login',
        component: LoginPage
      },
      {
        path: 'register',
        component: RegisterPage
      }
    ]
  },
  {
    path: '/mail',
    redirect: to => ({ path: '/mail/core', query: to.query })
  },
  {
    path: '/mail/core/:accountId?/:folder?/:itemId?',
    name: 'mail-core',
    component: MailApp,
    meta: { space: 'core' }
  },
  {
    path: '/mail/agent-mail',
    name: 'mail-agent-mail',
    component: MailApp,
    meta: { space: 'agent-mail' }
  },
  {
    path: '/mail/bots/:botId?/:sessionId?',
    name: 'mail-bots',
    component: MailApp,
    meta: { space: 'bots' }
  },
  {
    path: '/mail/notifications',
    name: 'mail-notifications',
    component: MailApp,
    meta: { space: 'notifications' }
  },
  {
    path: '/mail/approvals',
    name: 'mail-approvals',
    component: MailApp,
    meta: { space: 'approvals' }
  },
  {
    path: '/mail/:pathMatch(.*)*',
    redirect: to => ({ path: '/mail/core', query: to.query })
  },
  {
    path: '/',
    redirect: () => {
      const token = localStorage.getItem('smartmail_token')
      return token ? '/mail/core' : '/auth/login'
    }
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

// 路由守卫：认证检查
router.beforeEach(
  async (to: RouteLocationNormalized, from: RouteLocationNormalized, next: NavigationGuardNext) => {
    const mailStore = useMailStore()
    let token = localStorage.getItem('smartmail_token')

    if (!token && mailStore.user) {
      mailStore.logout()
    }

    // 初始化用户信息
    if (token && !mailStore.user) {
      const restored = await mailStore.initializeUser()
      if (!restored && to.path.startsWith('/mail')) {
        next('/auth/login')
        return
      }
      token = localStorage.getItem('smartmail_token')
    }

    // 访问认证页面时，如果已登录则重定向到邮件应用
    if (to.path.startsWith('/auth') && token) {
      next('/mail/core')
      return
    }

    // 访问邮件应用时，如果未登录则重定向到登录页面
    if (to.path.startsWith('/mail') && !token) {
      mailStore.logout()
      next('/auth/login')
      return
    }

    next()
  }
)

export default router
