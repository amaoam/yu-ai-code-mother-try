/**
 * 环境变量配置
 */

// API 基础地址
export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8123/api'

// 静态资源网关地址（线上版本：/static/{deployKey}/**）
export const STATIC_BASE_URL = `${API_BASE_URL}/static`

// 应用部署网关地址（默认与后端 /static 网关同源）
export const DEPLOY_DOMAIN = import.meta.env.VITE_DEPLOY_DOMAIN || STATIC_BASE_URL

// 获取部署应用的完整URL（尾部带斜杠，保证页面内相对资源路径正确）
export const getDeployUrl = (deployKey: string) => {
  const base = DEPLOY_DOMAIN.replace(/\/+$/, '')
  return `${base}/${deployKey}/`
}

// 获取生成期预览URL（后端 /static/preview/{codeGenType}_{appId}/**，Vue 读取最近一次成功构建的 dist）
export const getStaticPreviewUrl = (codeGenType: string, appId: string) => {
  return `${STATIC_BASE_URL}/preview/${codeGenType}_${appId}/`
}
