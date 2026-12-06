import 'element-plus/dist/index.css'
import './styles.css'

import ElementPlus from 'element-plus'
import { createPinia } from 'pinia'
import { createApp } from 'vue'
import { initTheme } from './composables/useTheme'
import router from './router'

import App from './App.vue'

initTheme()
createApp(App).use(createPinia()).use(router).use(ElementPlus).mount('#app')
