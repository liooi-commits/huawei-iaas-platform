<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search, VideoPlay } from '@element-plus/icons-vue'
import {
  deleteSnapshotPolicyApi,
  fetchSnapshotPoliciesApi,
  runSnapshotPolicyNowApi,
  toggleSnapshotPolicyApi,
  type EvsSnapshotPolicyItem
} from '@/api/storage'
import { useAuthStore } from '@/stores/auth'

const props = defineProps<{
  refreshKey?: number
}>()

const emit = defineEmits<{
  (e: 'changed'): void
  (e: 'openCreate', policy?: EvsSnapshotPolicyItem | null): void
}>()

const authStore = useAuthStore()
const loading = ref(false)
const policies = ref<EvsSnapshotPolicyItem[]>([])
const keyword = ref('')
const togglingId = ref<number | null>(null)
const runningId = ref<number | null>(null)

const weekDayLabels: Record<number, string> = {
  1: '周一',
  2: '周二',
  3: '周三',
  4: '周四',
  5: '周五',
  6: '周六',
  7: '周日'
}

const filteredPolicies = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return policies.value
  return policies.value.filter(
    (p) =>
      p.policyName.toLowerCase().includes(kw) ||
      (p.volumeName || '').toLowerCase().includes(kw)
  )
})

function formatSchedule(row: EvsSnapshotPolicyItem): string {
  const hourStr = `${String(row.runHour).padStart(2, '0')}:00`
  if (row.frequency === 'WEEKLY') {
    return `每${weekDayLabels[row.dayOfWeek || 1] || '周一'} ${hourStr}`
  }
  return `每日 ${hourStr}`
}

function formatDateTime(val?: string | null): string {
  if (!val) return '--'
  return val.replace('T', ' ').slice(0, 19)
}

async function loadPolicies() {
  loading.value = true
  try {
    policies.value = await fetchSnapshotPoliciesApi()
  } finally {
    loading.value = false
  }
}

async function handleToggle(row: EvsSnapshotPolicyItem, nextEnabled: boolean) {
  togglingId.value = row.id
  try {
    const updated = await toggleSnapshotPolicyApi(row.id, nextEnabled)
    row.enabled = updated.enabled
    ElMessage.success(nextEnabled ? `已启用策略「${row.policyName}」` : `已暂停策略「${row.policyName}」`)
  } finally {
    togglingId.value = null
  }
}

async function handleRunNow(row: EvsSnapshotPolicyItem) {
  runningId.value = row.id
  try {
    const updated = await runSnapshotPolicyNowApi(row.id)
    ElMessage.success(updated.lastRunMessage || `策略「${row.policyName}」已执行完成`)
    await loadPolicies()
    emit('changed')
  } finally {
    runningId.value = null
  }
}

async function handleDelete(row: EvsSnapshotPolicyItem) {
  await ElMessageBox.confirm(`确认删除自动快照策略「${row.policyName}」吗？（已生成的快照不受影响）`, '删除确认', {
    type: 'warning'
  })
  await deleteSnapshotPolicyApi(row.id)
  ElMessage.success('自动快照策略已删除')
  await loadPolicies()
}

watch(
  () => props.refreshKey,
  () => {
    void loadPolicies()
  }
)

onMounted(() => {
  void loadPolicies()
})
</script>

<template>
  <div class="snapshot-policy-panel">
    <div class="toolbar">
      <div class="filter-group">
        <el-input
          v-model="keyword"
          placeholder="搜索策略名称或云硬盘名称"
          clearable
          style="width: 260px"
          :prefix-icon="Search"
        />
      </div>
      <div class="action-group">
        <el-button :icon="Refresh" @click="loadPolicies">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="emit('openCreate', null)">
          新建自动快照策略
        </el-button>
      </div>
    </div>

    <el-table v-loading="loading" :data="filteredPolicies" border stripe>
      <el-table-column label="策略名称" prop="policyName" min-width="150" />

      <el-table-column label="绑定云硬盘" min-width="200">
        <template #default="{ row }">
          <div class="primary-text">{{ row.volumeName || `EVS #${row.volumeId}` }}</div>
          <div class="sub-text">
            <el-tag size="small" effect="plain" type="info">{{ row.volumeStatus || '--' }}</el-tag>
            <span v-if="row.volumeSizeGb" style="margin-left: 6px">{{ row.volumeSizeGb }} GiB</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="执行计划" width="135">
        <template #default="{ row }">
          <span class="kd-num">{{ formatSchedule(row) }}</span>
        </template>
      </el-table-column>

      <el-table-column label="保留配额" width="115" align="center">
        <template #default="{ row }">
          <span class="kd-num">{{ row.currentSnapshotCount ?? 0 }} / {{ row.maxRetainCount }}</span>
        </template>
      </el-table-column>

      <el-table-column label="启用状态" width="95" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.enabled"
            :loading="togglingId === row.id"
            @change="(val: unknown) => handleToggle(row, Boolean(val))"
          />
        </template>
      </el-table-column>

      <el-table-column label="最近执行" min-width="230">
        <template #default="{ row }">
          <div v-if="row.lastRunAt" class="last-run-cell">
            <div class="last-run-top">
              <el-tag
                size="small"
                :type="row.lastRunStatus === 'SUCCESS' ? 'success' : 'danger'"
              >
                {{ row.lastRunStatus || '--' }}
              </el-tag>
              <span class="sub-text kd-num">{{ formatDateTime(row.lastRunAt) }}</span>
            </div>
            <div v-if="row.lastRunMessage" class="sub-text" :title="row.lastRunMessage">
              {{ row.lastRunMessage }}
            </div>
          </div>
          <span v-else class="sub-text">尚未执行</span>
        </template>
      </el-table-column>

      <el-table-column v-if="authStore.isAdmin" label="所属用户" width="110" prop="ownerUsername" />

      <el-table-column label="操作" width="210" fixed="right">
        <template #default="{ row }">
          <el-button
            link
            type="success"
            size="small"
            :icon="VideoPlay"
            :loading="runningId === row.id"
            @click="handleRunNow(row)"
          >
            立即执行
          </el-button>
          <el-button link type="primary" size="small" @click="emit('openCreate', row)">
            编辑
          </el-button>
          <el-button link type="danger" size="small" @click="handleDelete(row)">
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 14px;
  gap: 10px;
  flex-wrap: wrap;
}

.filter-group,
.action-group {
  display: flex;
  align-items: center;
  gap: 8px;
}

.primary-text {
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.sub-text {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
  margin-top: 2px;
}

.last-run-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.last-run-top {
  display: flex;
  align-items: center;
  gap: 6px;
}
</style>
