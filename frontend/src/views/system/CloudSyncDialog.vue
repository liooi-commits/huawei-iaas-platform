<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import {
  fetchAsyncCloudSyncTaskApi,
  startAsyncCloudSyncApi,
  type CloudSyncTaskResult
} from '@/api/system'
import { useRuntimeStore } from '@/stores/runtime'

const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'synced', result: CloudSyncTaskResult): void
}>()

const runtimeStore = useRuntimeStore()

const resourceCatalog = [
  { code: 'KEYPAIR', label: 'SSH 密钥对', wave: 1 },
  { code: 'VPC', label: '虚拟私有云 (VPC)', wave: 1 },
  { code: 'OBS', label: '对象存储桶 (OBS)', wave: 1 },
  { code: 'SUBNET', label: '子网 (Subnet)', wave: 2 },
  { code: 'SECURITY_GROUP', label: '安全组', wave: 2 },
  { code: 'ECS', label: '云主机 (ECS)', wave: 3 },
  { code: 'EVS', label: '云硬盘 (EVS)', wave: 4 },
  { code: 'EIP', label: '弹性公网 IP (EIP)', wave: 4 }
]

const selectedTypes = ref<string[]>(resourceCatalog.map((r) => r.code))
const syncing = ref(false)
const syncTask = ref<CloudSyncTaskResult | null>(null)
let pollTimer: ReturnType<typeof setInterval> | null = null

const resourceLabelMap = computed<Record<string, string>>(() =>
  Object.fromEntries(resourceCatalog.map((item) => [item.code, item.label]))
)

const isTerminal = (status?: string) =>
  status === 'COMPLETED' || status === 'PARTIAL_SUCCESS' || status === 'FAILED'

const progressStatus = computed<'' | 'success' | 'warning' | 'exception'>(() => {
  const st = syncTask.value?.status
  if (st === 'COMPLETED') return 'success'
  if (st === 'PARTIAL_SUCCESS') return 'warning'
  if (st === 'FAILED') return 'exception'
  return ''
})

function taskStatusMeta(status?: string): { label: string; type: 'success' | 'warning' | 'danger' | 'info' } {
  if (status === 'COMPLETED') return { label: '全部完成', type: 'success' }
  if (status === 'PARTIAL_SUCCESS') return { label: '部分成功', type: 'warning' }
  if (status === 'FAILED') return { label: '同步失败', type: 'danger' }
  return { label: '异步执行中', type: 'info' }
}

function detailStatusMeta(status?: string): { label: string; type: 'success' | 'warning' | 'danger' | 'info' } {
  if (status === 'SUCCESS') return { label: '成功', type: 'success' }
  if (status === 'FAILED') return { label: '失败', type: 'danger' }
  if (status === 'RUNNING') return { label: '执行中', type: 'warning' }
  return { label: '待执行', type: 'info' }
}

function stopPolling() {
  if (pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function startPolling(taskId: string) {
  stopPolling()
  pollTimer = setInterval(async () => {
    try {
      const latest = await fetchAsyncCloudSyncTaskApi(taskId, true)
      syncTask.value = latest
      if (isTerminal(latest.status)) {
        stopPolling()
        syncing.value = false
        if (latest.region) {
          runtimeStore.setRegion(latest.region)
        }
        if (latest.status === 'COMPLETED') {
          ElMessage.success(
            `同步完成：共发现 ${latest.totalDiscovered} 项，新纳管 ${latest.totalImported} 项，更新 ${latest.totalUpdated} 项`
          )
          emit('synced', latest)
        } else if (latest.status === 'PARTIAL_SUCCESS') {
          ElMessage.warning(
            `部分资源同步完成：成功纳管 ${latest.totalImported} / 更新 ${latest.totalUpdated}，失败 ${latest.totalFailed} 项`
          )
          emit('synced', latest)
        } else {
          ElMessage.error(latest.errorMessage || '云端资源同步失败，已保留本地现有数据')
        }
      }
    } catch {
      stopPolling()
      syncing.value = false
    }
  }, 1500)
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      if (selectedTypes.value.length === 0) {
        selectedTypes.value = resourceCatalog.map((r) => r.code)
      }
      void runtimeStore.refreshRuntime()
    } else {
      stopPolling()
    }
  }
)

onBeforeUnmount(() => {
  stopPolling()
})

function closeDialog() {
  stopPolling()
  emit('update:modelValue', false)
}

function selectAllTypes() {
  selectedTypes.value = resourceCatalog.map((r) => r.code)
}

async function handleRunSync() {
  if (selectedTypes.value.length === 0) {
    ElMessage.warning('请至少选择一种要纳管的云资源类型')
    return
  }
  syncing.value = true
  try {
    const initial = await startAsyncCloudSyncApi({
      resourceTypes: selectedTypes.value
    })
    syncTask.value = initial
    if (isTerminal(initial.status)) {
      syncing.value = false
      emit('synced', initial)
      return
    }
    startPolling(initial.taskId)
  } catch (err: unknown) {
    const axiosErr = err as { response?: { status?: number; data?: { code?: number; message?: string } }; message?: string }
    const status = axiosErr?.response?.status ?? axiosErr?.response?.data?.code
    const msg = axiosErr?.response?.data?.message || axiosErr?.message || '触发异步同步失败'
    if (status === 409) {
      ElMessage.warning(msg)
      const match = msg.match(/sync-[a-zA-Z0-9]+/)
      if (match?.[0]) {
        startPolling(match[0])
        return
      }
    } else {
      ElMessage.error(msg)
    }
    syncing.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="华为云存量资源 4-Wave 异步纳管与状态对齐"
    width="840px"
    destroy-on-close
    @close="closeDialog"
  >
    <div class="sync-intro-bar">
      <div class="sync-mode-wrap">
        <span
          class="kd-pill-tag"
          :class="runtimeStore.isHuaweiCloud ? 'mode-hw' : 'mode-mock'"
        >
          <span
            class="kd-dot"
            :class="runtimeStore.isHuaweiCloud ? 'kd-dot-running' : 'kd-dot-amber'"
          />
          {{ runtimeStore.isHuaweiCloud ? '华为云实盘' : 'Mock 沙箱演练' }} · {{ runtimeStore.region }}
        </span>
        <span class="sync-desc">
          按 4-Wave 拓扑依赖分波并行拉取云端存量资源；分布式可重入锁防止并发冲突，单类失败不会清空本地记录。
        </span>
      </div>
    </div>

    <div class="type-selector-box">
      <div class="selector-head">
        <span class="selector-title">选择纳管范围（Wave 1-4 依赖序执行）</span>
        <el-button link size="small" type="primary" :disabled="syncing" @click="selectAllTypes">
          全选 8 类资源
        </el-button>
      </div>
      <el-checkbox-group v-model="selectedTypes" :disabled="syncing" class="type-checkboxes">
        <el-checkbox
          v-for="item in resourceCatalog"
          :key="item.code"
          :value="item.code"
          border
          size="small"
        >
          {{ item.label }}
        </el-checkbox>
      </el-checkbox-group>
    </div>

    <template v-if="syncTask">
      <div class="progress-card">
        <div class="progress-head">
          <div class="progress-title-row">
            <el-tag :type="taskStatusMeta(syncTask.status).type" size="small" effect="dark">
              {{ taskStatusMeta(syncTask.status).label }}
            </el-tag>
            <span class="progress-wave kd-num">
              Wave {{ syncTask.currentWave }} / {{ syncTask.totalWaves }}
            </span>
            <span class="progress-taskid kd-num">任务号：{{ syncTask.taskId }}</span>
            <el-tag v-if="syncTask.truncated" size="small" type="warning">
              触发 100 页熔断截断
            </el-tag>
          </div>
          <span class="progress-pct kd-num">{{ syncTask.progressPercent }}%</span>
        </div>
        <el-progress
          :percentage="syncTask.progressPercent"
          :status="progressStatus"
          :stroke-width="8"
          :show-text="false"
        />
      </div>

      <el-alert
        v-if="syncTask.status === 'PARTIAL_SUCCESS'"
        style="margin-top: 12px"
        type="warning"
        show-icon
        :closable="false"
        title="部分类别云端拉取失败，但已采用增量保留策略：失败类别的本地已有数据均完整保留，未执行任何删除或清空。"
      />

      <div class="kpi-strip">
        <div class="kpi-pill">
          <span class="kpi-k">总发现</span>
          <strong class="kpi-v kd-num">{{ syncTask.totalDiscovered }}</strong>
        </div>
        <div class="kpi-pill is-green">
          <span class="kpi-k">新纳管</span>
          <strong class="kpi-v kd-num">{{ syncTask.totalImported }}</strong>
        </div>
        <div class="kpi-pill is-blue">
          <span class="kpi-k">已更新</span>
          <strong class="kpi-v kd-num">{{ syncTask.totalUpdated }}</strong>
        </div>
        <div class="kpi-pill">
          <span class="kpi-k">幂等跳过</span>
          <strong class="kpi-v kd-num">{{ syncTask.totalSkipped }}</strong>
        </div>
        <div class="kpi-pill" :class="{ 'is-danger': syncTask.totalFailed > 0 }">
          <span class="kpi-k">失败</span>
          <strong class="kpi-v kd-num">{{ syncTask.totalFailed }}</strong>
        </div>
      </div>

      <el-table :data="syncTask.details" size="small" border style="margin-top: 12px">
        <el-table-column label="资源类型" min-width="160">
          <template #default="{ row }">
            <span class="type-name">{{ resourceLabelMap[row.resourceType] || row.resourceType }}</span>
            <span class="type-code"> ({{ row.resourceType }})</span>
          </template>
        </el-table-column>
        <el-table-column label="Wave" width="76" align="center">
          <template #default="{ row }">
            <span class="kd-num">W{{ row.wave ?? '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="128" align="center">
          <template #default="{ row }">
            <div style="display: inline-flex; align-items: center; gap: 4px">
              <el-tag :type="detailStatusMeta(row.status).type" size="small">
                {{ detailStatusMeta(row.status).label }}
              </el-tag>
              <el-tag v-if="row.truncated" type="warning" size="small" effect="plain">
                截断
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="discovered" label="发现" width="60" align="center" />
        <el-table-column prop="imported" label="纳管" width="60" align="center" />
        <el-table-column prop="updated" label="更新" width="60" align="center" />
        <el-table-column prop="skipped" label="跳过" width="60" align="center" />
        <el-table-column prop="failed" label="失败" width="60" align="center">
          <template #default="{ row }">
            <span :class="{ 'text-danger': row.failed > 0 }">{{ row.failed }}</span>
          </template>
        </el-table-column>
        <el-table-column label="诊断说明" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <template v-if="row.errorMessage">
              <el-tag v-if="row.errorCategory" size="small" type="danger" effect="plain" style="margin-right: 4px">
                {{ row.errorCategory }}
              </el-tag>
              <span class="text-danger">{{ row.errorMessage }}</span>
            </template>
            <span v-else class="text-muted">OK</span>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <template #footer>
      <el-button @click="closeDialog">关闭</el-button>
      <el-button
        type="primary"
        :icon="Refresh"
        :loading="syncing"
        :disabled="selectedTypes.length === 0 || syncing"
        @click="handleRunSync"
      >
        {{ syncing ? '异步纳管执行中...' : '启动异步一键纳管' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.sync-intro-bar {
  padding: 12px 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
  margin-bottom: 14px;
}

.sync-mode-wrap {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.mode-hw {
  background: var(--kd-green-soft, #e8f7ef);
  color: var(--kd-green-dark, #369a6a);
  border: 1px solid #bce8d2;
}

.mode-mock {
  background: var(--kd-amber-soft, #fef6e6);
  color: #b87307;
  border: 1px solid #f7d9a3;
}

.sync-desc {
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
}

.type-selector-box {
  padding: 12px 14px;
  border: 1px solid var(--kd-border, #e3e9ef);
  border-radius: 4px;
}

.selector-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.selector-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--kd-slate-900, #242e42);
}

.type-checkboxes {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.progress-card {
  margin-top: 14px;
  padding: 12px 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.progress-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.progress-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.progress-wave {
  font-size: 13px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.progress-taskid {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.progress-pct {
  font-size: 14px;
  font-weight: 700;
  color: var(--kd-green-dark, #369a6a);
}

.kpi-strip {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}

.kpi-pill {
  padding: 10px 12px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.kpi-pill.is-green {
  background: var(--kd-green-soft, #e8f7ef);
  border-color: #bce8d2;
}

.kpi-pill.is-blue {
  background: var(--kd-blue-soft, #eaf3f9);
  border-color: #c1dfee;
}

.kpi-pill.is-danger {
  background: var(--kd-red-soft, #fdecec);
  border-color: #f5bcbc;
}

.kpi-k {
  font-size: 11px;
  color: var(--kd-text-secondary, #5f708a);
}

.kpi-v {
  font-size: 18px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.type-name {
  font-weight: 600;
  color: var(--kd-slate-900, #242e42);
}

.type-code {
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
}

.text-danger {
  color: var(--kd-red, #ca2621);
  font-weight: 600;
}

.text-muted {
  color: var(--kd-green-dark, #369a6a);
  font-size: 12px;
}
</style>
