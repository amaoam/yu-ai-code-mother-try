// @ts-ignore
/* eslint-disable */
import request from '@/request'

/** 项目记忆列表 GET /app/memory/project/list */
export async function listProjectMemory(params: API.memoryProjectParams, options?: { [key: string]: any }) {
  return request<API.BaseResponseListMemoryEntry>('/app/memory/project/list', {
    method: 'GET',
    params: { ...params },
    ...(options || {}),
  })
}

/** 项目记忆变更历史 GET /app/memory/project/history */
export async function getProjectMemoryHistory(params: API.memoryProjectParams, options?: { [key: string]: any }) {
  return request<API.BaseResponseListMemoryHistoryRecord>('/app/memory/project/history', {
    method: 'GET',
    params: { ...params },
    ...(options || {}),
  })
}

/** 用户偏好列表 GET /app/memory/user/list */
export async function listUserMemory(options?: { [key: string]: any }) {
  return request<API.BaseResponseListMemoryEntry>('/app/memory/user/list', {
    method: 'GET',
    ...(options || {}),
  })
}

/** 用户偏好变更历史 GET /app/memory/user/history */
export async function getUserMemoryHistory(options?: { [key: string]: any }) {
  return request<API.BaseResponseListMemoryHistoryRecord>('/app/memory/user/history', {
    method: 'GET',
    ...(options || {}),
  })
}

/** 写入项目记忆 POST /app/memory/project/write */
export async function writeProjectMemory(body: API.MemoryWriteRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseMemoryEntry>('/app/memory/project/write', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 写入用户偏好 POST /app/memory/user/write */
export async function writeUserMemory(body: API.MemoryWriteRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseMemoryEntry>('/app/memory/user/write', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 更正项目记忆 POST /app/memory/project/correct */
export async function correctProjectMemory(body: API.MemoryUpdateRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseMemoryEntry>('/app/memory/project/correct', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 更正用户偏好 POST /app/memory/user/correct */
export async function correctUserMemory(body: API.MemoryUpdateRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseMemoryEntry>('/app/memory/user/correct', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 删除项目记忆 POST /app/memory/project/delete */
export async function deleteProjectMemory(body: API.MemoryEntryRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseBoolean>('/app/memory/project/delete', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 删除用户偏好 POST /app/memory/user/delete */
export async function deleteUserMemory(body: API.MemoryEntryRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseBoolean>('/app/memory/user/delete', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 确认项目记忆候选 POST /app/memory/project/confirm */
export async function confirmProjectMemory(body: API.MemoryEntryRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseMemoryEntry>('/app/memory/project/confirm', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 拒绝项目记忆候选 POST /app/memory/project/reject */
export async function rejectProjectMemory(body: API.MemoryEntryRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseBoolean>('/app/memory/project/reject', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 确认用户偏好候选 POST /app/memory/user/confirm */
export async function confirmUserMemory(body: API.MemoryEntryRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseMemoryEntry>('/app/memory/user/confirm', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}

/** 拒绝用户偏好候选 POST /app/memory/user/reject */
export async function rejectUserMemory(body: API.MemoryEntryRequest, options?: { [key: string]: any }) {
  return request<API.BaseResponseBoolean>('/app/memory/user/reject', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: body,
    ...(options || {}),
  })
}
