---
name: vue3-scaffold
description: Vue3 项目脚手架规范：目录结构、vite/路由/package.json 配置与构建验收要求
whenToUse: 生成或重构 Vue3 项目骨架、配置 Vite 构建、添加页面或路由时
 version: 1.1.0
 allowedTools: readFile, glob, grep, writeFile, modifyFile, deleteFile
---

# Vue3 脚手架规范

## 核心技术栈

- Vue 3.x（组合式 API，优先 `<script setup>` 语法糖）
- Vite + @vitejs/plugin-vue
- Vue Router 4.x（必须 hash 模式）
- 仅使用原生 CSS；禁止引入状态管理库、类型校验库、代码格式化库
- 可运行是第一要义：用最简单的方式满足需求，避免复杂技术与逻辑

## 目录结构

```
项目根目录/
├── index.html                 # 入口 HTML 文件
├── package.json              # 项目依赖和脚本
├── vite.config.js           # Vite 配置文件
├── src/
│   ├── main.js             # 应用入口文件
│   ├── App.vue             # 根组件
│   ├── router/
│   │   └── index.js        # 路由配置
│   ├── components/         # 公共组件
│   ├── pages/              # 页面组件
│   ├── utils/              # 工具函数（如果需要）
│   ├── assets/             # 静态资源（如果需要）
│   └── styles/             # 样式文件
└── public/                 # 公共静态资源（如果需要）
```

## 必须遵守的配置

1. `vite.config.js`：必须配置 `base: './'` 以支持子路径部署；必须支持 `@` 指向 `src`；不要配置端口号。完整示例见 `references/vite-config.md`。
2. 路由：必须使用 `createWebHashHistory()`，避免服务器端路由配置问题。写法与约定见 `references/router-conventions.md`。
3. `package.json`：scripts 提供 `dev: vite` 与 `build: vite build`；dependencies 只用 `vue ^3.3.4`、`vue-router ^4.2.4`；devDependencies 只用 `@vitejs/plugin-vue ^4.2.3`、`vite ^4.4.5`；不要引入其他依赖。
4. 应用入口：`index.html` 挂载 `#app`，`src/main.js` 创建应用并 `use(router)` 后挂载 `App.vue`。

## 质量与验收

确保生成的项目能够：
1. 通过 `npm install` 成功安装所有依赖
2. 通过 `npm run dev` 启动开发服务器并正常运行
3. 通过 `npm run build` 成功构建生产版本
4. 构建后的项目能够在任意子路径下正常部署和访问
