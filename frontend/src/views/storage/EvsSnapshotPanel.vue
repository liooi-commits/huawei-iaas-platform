<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import {
  deleteEvsSnapshotApi,
  fetchEvsSnapshotsApi,
  rollbackEvsSnapshotApi,
  type EvsSnapshotItem,
  type EvsVolume
} from '@/api/storage'
import { useAuthStore } from '@/stores/auth'
import DangerConfirmDialog from '@/components/DangerConfirmDialog.vue'

const props = defineProps<{
  volumes: EvsVolume[]
  refreshKey?: number
}>()

const emit = defineEmits<{
  (e: 'openCreateSnapshot'): void
  (e: 'changed'): void
}>()

const authStore = useAuthStore()
const loading = ref(false)
const snapshots = ref<EvsSnapshotItem[]>([])
const filterVolumeId = ref<number | undefined>(undefined)

const confirmVisible = ref(false)
const confirmAction = ref<'rollback' | 'delete'>('rollback')
const targetSnapshot = ref<EvsSnapshotItem | null>(null)
const actionLoading = ref(false)

const eligibleVolumeCount = computed(
  () => (props.volumes || []).filter((v) => v.status === 'AVAILABLE' || v.status === 'IN_USE').length
)

async function loadSnapshots() {
  loading.value = true
  try {
    snapshots.value = await fetchEvsSnapshotsApi(filterVolumeId.value)
  } finally {
    loading.value = false
  }
}

watch(
  () => props.refreshKey,
  () => {
    void loadSnapshots()
  }
)

onMounted(() => {
  void loadSnapshots()
})

function snapshotStatusTag(status: string): 'success' | 'warning' | 'danger' | 'info' {
  switch (status?.toUpperCase()) {
    case 'AVAILABLE':
      return 'success'
    case 'CREATING':
    case 'ROLLING_BACK':
      return 'warning'
    case 'ERROR':
      return 'danger'
    default:
      return 'info'
  }
}

function volumeStatusTag(status?: string | null): 'success' | 'warning' | 'info' | 'danger' {
  if (status === 'AVAILABLE') return 'success'
  if (status === 'IN_USE') return 'warning'
  if (status === 'ERROR') return 'danger'
  return 'info'
}

function openRollbackConfirm(snap: EvsSnapshotItem) {
  if (snap.volumeStatus !== 'AVAILABLE') {
    ElMessage.warning('请先卸载云硬盘后再执行快照回滚')
    return
  }
  targetSnapshot.value = snap
  confirmAction.value = 'rollback'
  confirmVisible.value = true
}

function openDeleteConfirm(snap: EvsSnapshotItem) {
  targetSnapshot.value = snap
  confirmAction.value = 'delete'
  confirmVisible.value = true
}

async function executeConfirmedAction() {
  const snap = targetSnapshot.value
  if (!snap) return
  actionLoading.value = true
  try {
    if (confirmAction.value === 'rollback') {
      await rollbackEvsSnapshotApi(snap.id)
      ElMessage.success(`快照 "${snap.name}" 已成功回滚至源云硬盘`)
    } else {
      await deleteEvsSnapshotApi(snap.id)
      ElMessage.success(`快照 "${snap.name}" 已删除`)
    }
    confirmVisible.value = false
    targetSnapshot.value = null
    await loadSnapshots()
    emit('changed')
  } finally {
    actionLoading.value = false
  }
}
</script>

<template>
  <div class="snapshot-panel">
    <div class="toolbar">
      <div class="filter-group">
        <el-select
          v-model="filterVolumeId"
          placeholder="按源云硬盘筛选"
          clearable
          filterable
          style="width: 240px"
          @change="loadSnapshots"
        >
          <el-option
            v-for="vol in volumes"
            :key="vol.id"
            :label="`${vol.volumeName} (${vol.sizeGb} GB)`"
            :value="vol.id"
          />
        </el-select>
        <el-button :icon="Refresh" @click="loadSnapshots">刷新</el-button>
      </div>
      <div class="action-group">
        <el-tooltip
          :disabled="eligibleVolumeCount > 0"
          content="暂无可用或已挂载状态的云硬盘"
          placement="top"
        >
          <span>
            <el-button
              type="primary"
              :icon="Plus"
              :disabled="eligibleVolumeCount === 0"
              @click="emit('openCreateSnapshot')"
            >
              新建快照
            </el-button>
          </span>
        </el-tooltip>
      </div>
    </div>

    <el-table v-loading="loading" :data="snapshots" border stripe>
      <el-table-column label="快照名称 / Cloud ID" min-width="210">
        <template #default="{ row }">
          <div class="primary-text">{{ row.name }}</div>
          <div class="sub-text kd-num">{{ row.cloudSnapshotId }}</div>
          <div v-if="row.description" class="sub-text">{{ row.description }}</div>
        </template>
      </el-table-column>

      <el-table-column label="源云硬盘" min-width="210">
        <template #default="{ row }">
          <div class="vol-line">
            <span class="primary-text">{{ row.volumeName || `云硬盘 #${row.volumeId}` }}</span>
            <el-tag v-if="row.volumeStatus" :type="volumeStatusTag(row.volumeStatus)" size="small">
              {{ row.volumeStatus }}
            </el-tag>
          </div>
          <div v-if="row.volumeSizeGb" class="sub-text kd-num">当前盘容量 {{ row.volumeSizeGb }} GB</div>
        </template>
      </el-table-column>

      <el-table-column label="快照容量 (GB)" width="120">
        <template #default="{ row }">
          <span class="kd-num">{{ row.sizeGb }} GiB</span>
        </template>
      </el-table-column>

      <el-table-column label="状态" width="120">
        <template #default="{ row }">
          <el-tag :type="snapshotStatusTag(row.status)" size="small">{{ row.status }}</el-tag>
        </template>
      </el-table-column>

      <el-table-column v-if="authStore.isAdmin" label="归属用户" width="120" prop="ownerUsername" />

      <el-table-column label="创建时间" width="170" prop="createdAt" />

      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }">
          <el-tooltip
            :disabled="row.volumeStatus === 'AVAILABLE' && row.status === 'AVAILABLE'"
            :content="
              row.volumeStatus !== 'AVAILABLE'
                ? '请先卸载云硬盘后再执行快照回滚'
                : '当前快照状态不允许回滚'
            "
            placement="top"
          >
            <span style="margin-right: 10px">
              <el-button
                size="small"
                type="warning"
                link
                :disabled="row.volumeStatus !== 'AVAILABLE' || row.status !== 'AVAILABLE'"
                @click="openRollbackConfirm(row)"
              >
                回滚
              </el-button>
            </span>
          </el-tooltip>

          <el-button
            size="small"
            type="danger"
            link
            :disabled="row.status === 'CREATING' || row.status === 'ROLLING_BACK'"
            @click="openDeleteConfirm(row)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <DangerConfirmDialog
      v-model="confirmVisible"
      :title="confirmAction === 'rollback' ? '高危操作确认：回滚云硬盘快照' : '高危删除确认：删除云硬盘快照'"
      resource-type="EVS 快照"
      :resource-name="targetSnapshot?.name || ''"
      :warning-text="
        confirmAction === 'rollback'
          ? `回滚后源云硬盘 (${targetSnapshot?.volumeName || ''}) 的数据将被完全覆盖为该快照时间点状态，此操作不可撤销！`
          : '删除后该时间点快照数据将无法恢复，请确认不再需要后再执行删除。'
      "
      :confirm-button-text="confirmAction === 'rollback' ? '确认回滚快照' : '确认删除快照'"
      :loading="actionLoading"
      @confirm="executeConfirmedAction"
    />
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}

.filter-group,
.action-group {
  display: flex;
  align-items: center;
  gap: 10px;
}

.vol-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.primary-text {
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.sub-text {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}
</style>
