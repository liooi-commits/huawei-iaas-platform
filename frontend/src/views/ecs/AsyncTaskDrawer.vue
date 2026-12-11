<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { fetchTaskListApi, type AsyncTask } from '@/api/task'
import { ecsTaskActionLabel } from './ecsHelpers'

const props = defineProps<{
  modelValue: boolean
  activeTasks: AsyncTask[]
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
}>()

const loading = ref(false)
const records = ref<AsyncTask[]>([])
const total = ref(0)
const query = reactive({
  pageNum: 1,
  pageSize: 10,
  status: ''
})

async function loadHistory() {
  loading.value = true
  try {
    const page = await fetchTaskListApi({
      pageNum: query.pageNum,
      pageSize: query.pageSize,
      resourceType: 'ECS',
      status: query.status || undefined
    })
    records.value = page.records
    total.value = page.total
  } finally {
    loading.value = false
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      void loadHistory()
    }
  }
)

function statusTagType(status: string) {
  switch (status) {
    case 'SUCCESS':
      return 'success'
    case 'FAILED':
      return 'danger'
    case 'RUNNING':
      return 'warning'
    default:
      return 'info'
  }
}

function closeDrawer() {
  emit('update:modelValue', false)
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    title="ECS 异步任务追踪"
    size="680px"
    @close="closeDrawer"
  >
    <div v-if="activeTasks.length > 0" class="active-section">
      <div class="section-title">进行中的轮询任务 ({{ activeTasks.length }})</div>
      <el-card v-for="t in activeTasks" :key="t.taskId" shadow="never" class="active-card">
        <div class="active-row">
          <div>
            <strong>{{ ecsTaskActionLabel(t.action) }}</strong>
            <span class="muted"> · {{ t.taskId }} (资源 ID: {{ t.resourceId ?? '-' }})</span>
          </div>
          <el-tag :type="statusTagType(t.status)" size="small">{{ t.status }}</el-tag>
        </div>
        <el-progress :percentage="t.progress" :stroke-width="8" style="margin-top: 8px" />
      </el-card>
    </div>

    <div class="history-toolbar">
      <span class="section-title">任务历史记录</span>
      <div class="toolbar-actions">
        <el-select
          v-model="query.status"
          placeholder="全部状态"
          clearable
          size="small"
          style="width: 130px"
          @change="query.pageNum = 1; loadHistory()"
        >
          <el-option label="PENDING" value="PENDING" />
          <el-option label="RUNNING" value="RUNNING" />
          <el-option label="SUCCESS" value="SUCCESS" />
          <el-option label="FAILED" value="FAILED" />
        </el-select>
        <el-button size="small" :icon="Refresh" @click="loadHistory">刷新</el-button>
      </div>
    </div>

    <el-table v-loading="loading" :data="records" border stripe size="small">
      <el-table-column prop="taskId" label="任务号" min-width="145" />
      <el-table-column prop="action" label="动作" width="85" />
      <el-table-column prop="resourceId" label="实例ID" width="75" />
      <el-table-column label="状态" width="95">
        <template #default="{ row }">
          <el-tag :type="statusTagType(row.status)" size="small">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="errorMsg" label="结果 / 异常信息" min-width="170" show-overflow-tooltip />
      <el-table-column prop="updatedAt" label="更新时间" min-width="155" />
    </el-table>

    <div class="pagination-wrap">
      <el-pagination
        v-model:current-page="query.pageNum"
        v-model:page-size="query.pageSize"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, prev, pager, next"
        small
        @current-change="loadHistory"
      />
    </div>
  </el-drawer>
</template>

<style scoped>
.active-section {
  margin-bottom: 18px;
}
.section-title {
  font-weight: 600;
  font-size: 14px;
  color: #303133;
  margin-bottom: 10px;
}
.active-card {
  margin-bottom: 8px;
}
.active-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.muted {
  color: #909399;
  font-size: 12px;
}
.history-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}
.toolbar-actions {
  display: flex;
  gap: 8px;
}
.pagination-wrap {
  margin-top: 12px;
  display: flex;
  justify-content: flex-end;
}
</style>
