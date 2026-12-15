import 'element-plus/dist/index.css'
import './styles.css'

import ElementPlus from 'element-plus'
import { createPinia } from 'pinia'
import { createApp } from 'vue'
import router from './router'

import App from './App.vue'
import { initTheme } from './theme'

initTheme()

createApp(App).use(createPinia()).use(router).use(ElementPlus).mount('#app')
