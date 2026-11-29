import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
// 设计规范变量与 Element Plus 主题覆盖，须在 Element Plus 样式之后
import './styles/tokens.css'
import './styles/global.css'
import App from './App.vue'
import router from './router'
import { vCan } from './directives/can'

// pinia 要先于 router 安装：路由守卫里会用 auth store
createApp(App)
  .use(createPinia())
  .use(router)
  .use(ElementPlus, { locale: zhCn })
  .directive('can', vCan)
  .mount('#app')
