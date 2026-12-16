<template>
  <a-modal
    :open="open"
    title="记忆管理"
    :width="860"
    :footer="null"
    @cancel="handleClose"
  >
    <div class="memory-toolbar">
      <a-radio-group
        v-model:value="activeTab"
        button-style="solid"
        size="small"
        @change="handleScopeChange"
      >
        <a-radio-button value="project">项目记忆</a-radio-button>
        <a-radio-button value="user">用户偏好</a-radio-button>
      </a-radio-group>
      <div class="memory-toolbar-right">
        <a-button type="primary" size="small" @click="openCreateForm">新增记忆</a-button>
        <a-button size="small" :loading="loading" @click="refresh">刷新</a-button>
        <a-checkbox v-model:checked="showAll">显示已失效/已删除</a-checkbox>
        <a-checkbox v-model:checked="showHistory">查看变更历史</a-checkbox>
      </div>
    </div>
    <div class="memory-tip">
      项目记忆只作用于当前应用；用户偏好跨项目生效。记忆仅在每次运行开始时读取快照，运行中的修改在下次对话生效。
    </div>
    <div v-if="editorVisible" class="memory-editor">
      <div class="editor-title">{{ editingId ? '更正记忆' : '新增记忆' }}</div>
      <a-form layout="vertical" :model="form">
        <a-form-item v-if="!editingId" label="分类">
          <a-select v-model:value="form.section" :options="sectionOptions" placeholder="请选择分类" />
        </a-form-item>
        <a-form-item v-if="!editingId" label="主题（可选）">
          <a-input v-model:value="form.topic" :maxlength="80" placeholder="如：前端框架、部署方式" />
        </a-form-item>
        <a-form-item v-else label="主题">
          <span>{{ editingTopic || '（未命名）' }}</span>
        </a-form-item>
        <a-form-item label="内容" required>
          <a-textarea
            v-model:value="form.content"
            :rows="3"
            :maxlength="2000"
            show-count
            placeholder="要记住的内容"
          />
        </a-form-item>
        <a-form-item label="重要度（1-5）">
          <a-input-number v-model:value="form.importance" :min="1" :max="5" />
        </a-form-item>
      </a-form>
      <div class="editor-actions">
        <a-button type="primary" size="small" :loading="submitting" @click="submitForm">保存</a-button>
        <a-button size="small" @click="closeEditor">取消</a-button>
      </div>
    </div>
    <a-spin :spinning="loading">
      <template v-if="showHistory">
        <a-empty v-if="historyRecords.length === 0" description="暂无变更历史" />
        <div v-else class="memory-list">
          <div v-for="(record, index) in historyRecords" :key="index" class="memory-item history-item">
            <div class="memory-head">
              <a-tag>{{ actionLabel(record.action) }}</a-tag>
              <a-tag color="blue">{{ sectionLabel(record.section) }}</a-tag>
              <span class="memory-topic">{{ record.topic || '（未命名）' }}</span>
              <span class="memory-time">{{ formatTime(record.timestamp) }}</span>
            </div>
            <div class="memory-content">{{ record.content }}</div>
            <div v-if="record.note" class="memory-note">{{ record.note }}</div>
          </div>
        </div>
      </template>
      <template v-else>
        <a-empty v-if="visibleEntries.length === 0" description="暂无记忆" />
        <div v-else class="memory-list">
          <div v-for="entry in visibleEntries" :key="entry.id" class="memory-item">
            <div class="memory-head">
              <a-tag color="blue">{{ sectionLabel(entry.section) }}</a-tag>
              <a-tag :color="statusColor(entry.status)">{{ statusLabel(entry.status) }}</a-tag>
              <span class="memory-topic">{{ entry.topic || '（未命名）' }}</span>
              <span class="memory-time">重要度 {{ entry.importance ?? '-' }}</span>
            </div>
            <div class="memory-content">{{ entry.content }}</div>
            <div class="memory-foot">
              <span class="memory-meta">
                {{ sourceLabel(entry.source) }} · 更新于 {{ formatTime(entry.updatedAt || entry.createdAt) }}
              </span>
              <span class="memory-actions">
                <template v-if="entry.status === 'PENDING'">
                  <a-button type="primary" size="small" @click="confirmEntry(entry)">确认</a-button>
                  <a-button size="small" @click="rejectEntry(entry)">拒绝</a-button>
                </template>
                <a-button
                  v-if="entry.status === 'ACTIVE' || entry.status === 'SUPERSEDED'"
                  size="small"
                  @click="openEditForm(entry)"
                >
                  更正
                </a-button>
                <a-popconfirm
                  v-if="entry.status !== 'DELETED'"
                  title="确定删除这条记忆吗？"
                  @confirm="deleteEntry(entry)"
                >
                  <a-button size="small" danger>删除</a-button>
                </a-popconfirm>
              </span>
            </div>
          </div>
        </div>
      </template>
    </a-spin>
  </a-modal>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import dayjs from 'dayjs'
import {
  listProjectMemory,
  getProjectMemoryHistory,
  listUserMemory,
  getUserMemoryHistory,
  writeProjectMemory,
  writeUserMemory,
  correctProjectMemory,
  correctUserMemory,
  deleteProjectMemory,
  deleteUserMemory,
  confirmProjectMemory,
  rejectProjectMemory,
  confirmUserMemory,
  rejectUserMemory,
} from '@/api/memoryController'

interface Props {
  open: boolean
  appId: number
}

const props = defineProps<Props>()
const emit = defineEmits<{ (e: 'update:open', value: boolean): void }>()

type Scope = 'project' | 'user'

const PROJECT_SECTIONS = [
  { value: 'TECH', label: '技术栈与约定' },
  { value: 'STRUCTURE', label: '目录职责' },
  { value: 'PITFALL', label: '已知坑' },
  { value: 'PROGRESS', label: '已完成与待办' },
  { value: 'REQUIREMENT', label: '用户显式要求' },
]
const USER_SECTIONS = [{ value: 'PREFERENCE', label: '用户偏好' }]
const SECTION_LABELS: Record<string, string> = {
  TECH: '技术栈与约定',
  STRUCTURE: '目录职责',
  PITFALL: '已知坑',
  PROGRESS: '已完成与待办',
  REQUIREMENT: '用户显式要求',
  PREFERENCE: '用户偏好',
}
const STATUS_LABELS: Record<string, string> = {
  ACTIVE: '生效中',
  PENDING: '待确认',
  SUPERSEDED: '已被替代',
  DELETED: '已删除',
  REJECTED: '已拒绝',
}
const STATUS_COLORS: Record<string, string> = {
  ACTIVE: 'green',
  PENDING: 'orange',
  SUPERSEDED: 'default',
  DELETED: 'default',
  REJECTED: 'red',
}
const SOURCE_LABELS: Record<string, string> = {
  USER_EXPLICIT: '用户/工具显式写入',
  COMPACTION_CANDIDATE: '压缩摘要候选',
}
const ACTION_LABELS: Record<string, string> = {
  WRITE: '写入',
  CANDIDATE: '抽取候选',
  SUPERSEDE: '覆盖旧结论',
  CORRECT: '更正',
  DELETE: '删除',
  CONFIRM: '确认',
  REJECT: '拒绝',
}

const activeTab = ref<Scope>('project')
const loading = ref(false)
const submitting = ref(false)
const showAll = ref(false)
const showHistory = ref(false)
const allEntries = ref<API.MemoryEntry[]>([])
const allHistory = ref<API.MemoryHistoryRecord[]>([])

const editorVisible = ref(false)
const editingId = ref<string | null>(null)
const editingTopic = ref('')
const form = reactive({
  section: 'TECH',
  topic: '',
  content: '',
  importance: 3,
})

const sectionOptions = computed(() => (activeTab.value === 'project' ? PROJECT_SECTIONS : USER_SECTIONS))

const visibleEntries = computed(() => {
  const entries = showAll.value
    ? allEntries.value
    : allEntries.value.filter((e) => e.status === 'ACTIVE' || e.status === 'PENDING')
  return [...entries].sort((a, b) => {
    const rank = (s?: string) => (s === 'PENDING' ? 0 : s === 'ACTIVE' ? 1 : 2)
    return rank(a.status) - rank(b.status)
  })
})

const historyRecords = computed(() => [...allHistory.value].reverse())

const sectionLabel = (section?: string) => (section ? SECTION_LABELS[section] || section : '-')
const statusLabel = (status?: string) => (status ? STATUS_LABELS[status] || status : '-')
const statusColor = (status?: string) => (status ? STATUS_COLORS[status] || 'default' : 'default')
const sourceLabel = (source?: string) => (source ? SOURCE_LABELS[source] || source : '-')
const actionLabel = (action?: string) => (action ? ACTION_LABELS[action] || action : '-')
const formatTime = (time?: string) => {
  if (!time) {
    return '-'
  }
  const parsed = dayjs(time)
  return parsed.isValid() ? parsed.format('YYYY-MM-DD HH:mm:ss') : time
}

const errorMessage = (data: { message?: string }, fallback: string) => {
  if (data.message) {
    message.error(data.message)
  } else {
    message.error(fallback)
  }
}

const refresh = async () => {
  if (activeTab.value === 'project' && !props.appId) {
    allEntries.value = []
    allHistory.value = []
    return
  }
  loading.value = true
  try {
    if (activeTab.value === 'project') {
      const [listRes, historyRes] = await Promise.all([
        listProjectMemory({ appId: props.appId }),
        getProjectMemoryHistory({ appId: props.appId }),
      ])
      if (listRes.data.code === 0) {
        allEntries.value = listRes.data.data || []
      } else {
        errorMessage(listRes.data, '加载项目记忆失败')
      }
      if (historyRes.data.code === 0) {
        allHistory.value = historyRes.data.data || []
      }
    } else {
      const [listRes, historyRes] = await Promise.all([
        listUserMemory(),
        getUserMemoryHistory(),
      ])
      if (listRes.data.code === 0) {
        allEntries.value = listRes.data.data || []
      } else {
        errorMessage(listRes.data, '加载用户偏好失败')
      }
      if (historyRes.data.code === 0) {
        allHistory.value = historyRes.data.data || []
      }
    }
  } catch (error) {
    console.error('加载记忆失败：', error)
    message.error('加载记忆失败')
  } finally {
    loading.value = false
  }
}

const handleScopeChange = () => {
  closeEditor()
  refresh()
}

const handleClose = () => {
  emit('update:open', false)
}

const openCreateForm = () => {
  editingId.value = null
  editingTopic.value = ''
  form.section = sectionOptions.value[0]?.value || 'PREFERENCE'
  form.topic = ''
  form.content = ''
  form.importance = 3
  editorVisible.value = true
}

const openEditForm = (entry: API.MemoryEntry) => {
  editingId.value = entry.id || null
  editingTopic.value = entry.topic || ''
  form.section = entry.section || sectionOptions.value[0]?.value || 'PREFERENCE'
  form.topic = entry.topic || ''
  form.content = entry.content || ''
  form.importance = entry.importance ?? 3
  editorVisible.value = true
}

const closeEditor = () => {
  editorVisible.value = false
  editingId.value = null
  editingTopic.value = ''
}

const submitForm = async () => {
  const content = form.content.trim()
  if (!content) {
    message.warning('请输入记忆内容')
    return
  }
  if (!editingId.value && !form.section) {
    message.warning('请选择分类')
    return
  }
  submitting.value = true
  try {
    let res
    if (editingId.value) {
      if (activeTab.value === 'project') {
        res = await correctProjectMemory({
          appId: props.appId,
          id: editingId.value,
          content,
          importance: form.importance,
        })
      } else {
        res = await correctUserMemory({
          id: editingId.value,
          content,
          importance: form.importance,
        })
      }
    } else if (activeTab.value === 'project') {
      res = await writeProjectMemory({
        appId: props.appId,
        section: form.section,
        topic: form.topic.trim(),
        content,
        importance: form.importance,
      })
    } else {
      res = await writeUserMemory({
        section: 'PREFERENCE',
        topic: form.topic.trim(),
        content,
        importance: form.importance,
      })
    }
    if (res.data.code === 0) {
      message.success(editingId.value ? '更正成功' : '保存成功')
      closeEditor()
      await refresh()
    } else {
      errorMessage(res.data, '保存失败')
    }
  } catch (error) {
    console.error('保存记忆失败：', error)
    message.error('保存记忆失败')
  } finally {
    submitting.value = false
  }
}

const confirmEntry = async (entry: API.MemoryEntry) => {
  if (!entry.id) return
  try {
    const res = activeTab.value === 'project'
      ? await confirmProjectMemory({ appId: props.appId, id: entry.id })
      : await confirmUserMemory({ id: entry.id })
    if (res.data.code === 0) {
      message.success('已确认生效')
      await refresh()
    } else {
      errorMessage(res.data, '确认失败')
    }
  } catch (error) {
    console.error('确认记忆失败：', error)
    message.error('确认失败')
  }
}

const rejectEntry = async (entry: API.MemoryEntry) => {
  if (!entry.id) return
  try {
    const res = activeTab.value === 'project'
      ? await rejectProjectMemory({ appId: props.appId, id: entry.id })
      : await rejectUserMemory({ id: entry.id })
    if (res.data.code === 0) {
      message.success('已拒绝')
      await refresh()
    } else {
      errorMessage(res.data, '拒绝失败')
    }
  } catch (error) {
    console.error('拒绝记忆失败：', error)
    message.error('拒绝失败')
  }
}

const deleteEntry = async (entry: API.MemoryEntry) => {
  if (!entry.id) return
  try {
    const res = activeTab.value === 'project'
      ? await deleteProjectMemory({ appId: props.appId, id: entry.id })
      : await deleteUserMemory({ id: entry.id })
    if (res.data.code === 0) {
      message.success('删除成功')
      await refresh()
    } else {
      errorMessage(res.data, '删除失败')
    }
  } catch (error) {
    console.error('删除记忆失败：', error)
    message.error('删除失败')
  }
}

watch(
  () => props.open,
  (open) => {
    if (open) {
      showHistory.value = false
      closeEditor()
      refresh()
    }
  },
)

watch(
  () => props.appId,
  () => {
    if (props.open) {
      refresh()
    }
  },
)
</script>

<style scoped>
.memory-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.memory-toolbar-right {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.memory-tip {
  margin: 10px 0;
  padding: 8px 12px;
  background: #f6f8fa;
  border-radius: 6px;
  color: #666;
  font-size: 12px;
  line-height: 1.6;
}
.memory-editor {
  margin-bottom: 12px;
  padding: 12px;
  border: 1px solid #e8e8e8;
  border-radius: 8px;
  background: #fafafa;
}
.editor-title {
  margin-bottom: 8px;
  font-weight: 600;
}
.editor-actions {
  display: flex;
  gap: 8px;
}
.memory-list {
  max-height: 420px;
  overflow-y: auto;
}
.memory-item {
  padding: 10px 12px;
  margin-bottom: 8px;
  border: 1px solid #eee;
  border-radius: 8px;
  background: #fff;
}
.memory-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 6px;
}
.memory-topic {
  font-weight: 600;
  color: #1a1a1a;
}
.memory-time {
  margin-left: auto;
  color: #999;
  font-size: 12px;
}
.memory-content {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.6;
  color: #333;
}
.memory-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}
.memory-meta {
  color: #999;
  font-size: 12px;
}
.memory-actions {
  display: flex;
  gap: 6px;
}
.memory-note {
  margin-top: 6px;
  color: #8c8c8c;
  font-size: 12px;
}
</style>
