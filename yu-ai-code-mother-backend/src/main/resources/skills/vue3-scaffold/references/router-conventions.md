# 路由约定（hash 模式）

```js
import { createRouter, createWebHashHistory } from 'vue-router'
import Home from '@/pages/Home.vue'

const routes = [
  { path: '/', name: 'home', component: Home },
  { path: '/about', name: 'about', component: () => import('@/pages/About.vue') }
]

const router = createRouter({
  history: createWebHashHistory(),
  routes,
  scrollBehavior() {
    return { top: 0 }
  }
})

export default router
```

约定：
- 每个路由都必须有对应页面组件（放 `src/pages/`），页面可独立打开且无控制台报错。
- 导航使用 `<router-link to="...">`，入口组件中放置 `<router-view />`。
- 导航栏、页脚等跨页面复用的结构放 `src/components/`。
- 页面内图片与静态资源使用相对路径或 `import`，不要以 `/` 开头引用，保证子路径部署可用。
