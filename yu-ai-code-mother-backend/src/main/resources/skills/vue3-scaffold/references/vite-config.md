# vite.config.js 参考

```js
import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: './',
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  }
})
```

要点：
- `base: './'` 让构建产物在任意子路径下都能加载资源。
- 使用 `@` 别名前必须从 `node:url` 导入 `fileURLToPath` 与 `URL`，否则 `npm run build` 会报错。
- 不配置 `server.port`，由运行环境决定端口。
