<template>
  <div class="plan-card" :class="`plan-${status.toLowerCase()}`">
    <div class="plan-header">
      <div class="plan-title">
        <FileTextOutlined />
        <span>执行计划</span>
        <a-tag :color="statusColor">{{ statusText }}</a-tag>
      </div>
      <span class="plan-id">{{ planId }}</span>
    </div>
    <div class="plan-body">
      <MarkdownRenderer :content="plan" />
    </div>
    <div v-if="status === 'PENDING'" class="plan-actions">
      <a-button type="primary" size="small" @click="emit('approve')">批准执行</a-button>
      <a-button size="small" @click="emit('reject')">拒绝</a-button>
      <span class="plan-hint">批准前不会对项目文件做任何修改</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { FileTextOutlined } from '@ant-design/icons-vue'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

type PlanStatus = 'PENDING' | 'APPROVED' | 'REJECTED'

const props = defineProps<{
  planId: string
  plan: string
  status: PlanStatus
}>()

const emit = defineEmits<{
  (e: 'approve'): void
  (e: 'reject'): void
}>()

const statusText = computed(() => {
  if (props.status === 'APPROVED') return '已批准'
  if (props.status === 'REJECTED') return '已拒绝'
  return '等待批准'
})

const statusColor = computed(() => {
  if (props.status === 'APPROVED') return 'green'
  if (props.status === 'REJECTED') return 'red'
  return 'blue'
})
</script>

<style scoped>
.plan-card {
  margin-top: 12px;
  border: 1px solid #d9e6f2;
  border-radius: 8px;
  background: #f7fbff;
  overflow: hidden;
}

.plan-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 14px;
  background: #eaf4ff;
  border-bottom: 1px solid #d9e6f2;
}

.plan-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: #1f4e79;
}

.plan-id {
  font-family: 'Monaco', 'Menlo', monospace;
  font-size: 12px;
  color: #8c9aa8;
}

.plan-body {
  padding: 10px 14px;
  max-height: 360px;
  overflow-y: auto;
}

.plan-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  border-top: 1px solid #d9e6f2;
  background: #ffffff;
}

.plan-hint {
  margin-left: 4px;
  font-size: 12px;
  color: #8c9aa8;
}

.plan-rejected {
  opacity: 0.75;
}
</style>
