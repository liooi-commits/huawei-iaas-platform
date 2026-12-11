<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type TableInstance } from 'element-plus'
import {
  ArrowDown,
  Download,
  Plus,
  Refresh,
  Search,
  List,
  Loading,
  Lock,
  Monitor,
  PriceTag,
  View
} from '@element-plus/icons-vue'
import {
  batchEcsActionApi,
  deleteEcsApi,
  fetchEcsListApi,
  rebootEcsApi,
  startEcsApi,
  stopEcsApi,
  syncEcsStatusApi,
  updateEcsDeletionProtectionApi,
  type EcsBatchActionResult,
  type EcsCreateResponse,
  type EcsInstance
} from '@/api/ecs'
import { fetchMyQuotaApi, type QuotaUsage } from '@/api/quota'
import { exportResourcesCsvApi } from '@/api/export'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeStore } from '@/stores/runtime'
import { useTaskPoller } from '@/composables/useTaskPoller'
import DangerConfirmDialog from '@/components/DangerConfirmDialog.vue'
import PageBanner from '@/components/PageBanner.vue'
import EcsCreateDialog from './EcsCreateDialog.vue'
import EcsAutoShutdownDialog from './EcsAutoShutdownDialog.vue'
import EcsResetPasswordDialog from './EcsResetPasswordDialog.vue'
import EcsResizeDialog from './EcsResizeDialog.vue'
import EcsOsDialog from './EcsOsDialog.vue'
import EcsLeaseDialog from './EcsLeaseDialog.vue'
import EcsConnectDialog from './EcsConnectDialog.vue'
import EcsTagsDialog from './EcsTagsDialog.vue'
import EcsOverviewDrawer from './EcsOverviewDrawer.vue'
import AsyncTaskDrawer from './AsyncTaskDrawer.vue'
import PrivateImageCreateDialog from '../image/PrivateImageCreateDialog.vue'
import {
  ecsStatusLabel,
  ecsStatusTagType,
  ecsTaskActionLabel,
  isEcsSpinningStatus,
  isEcsTransitioning
} from './ecsHelpers'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const runtimeStore = useRuntimeStore()
const loading = ref(false)
const records = ref<EcsInstance[]>([])
const total = ref(0)
const quota = ref<QuotaUsage | null>(null)
const tableRef = ref<TableInstance>()
const selectedRows = ref<EcsInstance[]>([])

const query = reactive({
  page: 1,
  size: 10,
  keyword: '',
  status: '',
  tagKey: '',
  tagValue: ''
})

const createVisible = ref(false)
const initialPrivateImageId = ref<number | null>(null)
const shutdownVisible = ref(false)
const leaseVisible = ref(false)
const resetPwdVisible = ref(false)
const resizeVisible = ref(false)
const osDialogVisible = ref(false)
const privateImageDialogVisible = ref(false)
const connectVisible = ref(false)
const connectEcsId = ref<number | null>(null)
const tagsVisible = ref(false)
const tagsTarget = ref<EcsInstance | null>(null)
const overviewVisible = ref(false)
const overviewEcsId = ref<number | null>(null)
const overviewRefreshKey = ref(0)
const taskDrawerVisible = ref(false)
const exportingCsv = ref(false)
const selectedInstance = ref<EcsInstance | null>(null)

const batchLoading = ref(false)
const batchResult = ref<EcsBatchActionResult | null>(null)
const batchShutdownVisible = ref(false)
const batchShutdownEnabled = ref(true)
const batchShutdownHour = ref(23)
const syncingId = ref<number | null>(null)

const deleteGuardVisible = ref(false)
const deletingInstance = ref<EcsInstance | null>(null)
const deleteLoading = ref(false)

async function loadQuota() {
  try {
    quota.value = await fetchMyQuotaApi()
  } catch {
    // Keep existing quota state
  }
}

async function loadList(forceRefresh = false) {
  loading.value = true
  try {
    const res = await fetchEcsListApi({
      page: query.page,
      size: query.size,
      keyword: query.keyword || undefined,
      status: query.status || undefined,
      tagKey: query.tagKey.trim() || undefined,
      tagValue: query.tagValue.trim() || undefined,
      forceRefresh
    })
    records.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

const { activeTasks, activeCount, trackTask, resumePendingTasks } = useTaskPoller({
  onTaskSettled: async () => {
    overviewRefreshKey.value++
    await Promise.all([loadList(true), loadQuota()])
  }
})

function handleSearch() {
  query.page = 1
  void loadList(false)
}

function handleForceRefresh() {
  void Promise.all([loadList(true), loadQuota()])
}

function handleResetQuery() {
  query.keyword = ''
  query.status = ''
  query.tagKey = ''
  query.tagValue = ''
  query.page = 1
  void loadList(false)
}

function handleSelectionChange(rows: EcsInstance[]) {
  selectedRows.value = rows
}

function clearSelection() {
  selectedRows.value = []
  tableRef.value?.clearSelection()
}

function openTagsDialog(row: EcsInstance) {
  tagsTarget.value = row
  tagsVisible.value = true
}

function openOverviewDrawer(row: EcsInstance) {
  overviewEcsId.value = row.id
  overviewVisible.value = true
}

async function handleSyncStatus(row: EcsInstance) {
  syncingId.value = row.id
  try {
    const res = await syncEcsStatusApi(row.id)
    if (res.drifted) {
      ElMessage.warning(`${row.instanceName} 状态漂移：${res.previousStatus} -> ${res.currentStatus}`)
    } else {
      ElMessage.success(`${row.instanceName} 云端状态一致 (${res.currentStatus})`)
    }
    await loadList(true)
  } finally {
    syncingId.value = null
  }
}

async function executeBatchAction(
  action: 'START' | 'STOP' | 'SET_AUTO_SHUTDOWN',
  autoShutdownEnabled?: boolean,
  autoShutdownHour?: number
) {
  if (selectedRows.value.length === 0) return
  if (action === 'START' || action === 'STOP') {
    const label = action === 'START' ? '批量开机' : '批量关机'
    const ok = await ElMessageBox.confirm(
      `确认对已选中的 ${selectedRows.value.length} 台云主机执行${label}操作吗？`,
      '批量操作确认',
      { type: 'warning' }
    )
      .then(() => true)
      .catch(() => false)
    if (!ok) return
  }

  batchLoading.value = true
  try {
    const res = await batchEcsActionApi({
      ecsIds: selectedRows.value.map((r) => r.id),
      action,
      autoShutdownEnabled,
      autoShutdownHour
    })
    batchResult.value = res
    if (res.failedCount === 0) {
      ElMessage.success(`批量操作全部成功（${res.succeededCount}/${res.total}）`)
    } else {
      ElMessage.warning(`批量操作部分完成：成功 ${res.succeededCount}，失败 ${res.failedCount}`)
    }
    clearSelection()
    await loadList(true)
  } finally {
    batchLoading.value = false
  }
}

async function confirmBatchAutoShutdown() {
  batchShutdownVisible.value = false
  await executeBatchAction(
    'SET_AUTO_SHUTDOWN',
    batchShutdownEnabled.value,
    batchShutdownEnabled.value ? batchShutdownHour.value : undefined
  )
}

async function handleCreated(res: EcsCreateResponse) {
  trackTask(res.taskId, {
    resourceType: 'ECS',
    resourceId: res.instanceId,
    action: 'CREATE',
    status: res.status,
    progress: 10
  })
  await Promise.all([loadList(true), loadQuota()])
}

async function handlePowerAction(row: EcsInstance, action: 'start' | 'stop') {
  if (action === 'start') {
    await startEcsApi(row.id)
    ElMessage.success(`云主机 ${row.instanceName} 已开机`)
  } else {
    await stopEcsApi(row.id)
    ElMessage.success(`云主机 ${row.instanceName} 已关机`)
  }
  overviewRefreshKey.value++
  await loadList(true)
}

async function handleReboot(row: EcsInstance, rebootType: 'SOFT' | 'HARD' = 'SOFT') {
  if (row.status !== 'RUNNING') {
    ElMessage.warning('仅运行中实例支持重启')
    return
  }
  if (rebootType === 'HARD') {
    const confirmed = await ElMessageBox.confirm(
      `强制硬重启相当于直接断电重启，可能导致 ${row.instanceName} 内存中的未持久化数据丢失，确认继续吗？`,
      '强制硬重启风险警告',
      {
        type: 'warning',
        confirmButtonText: '确认硬重启',
        cancelButtonText: '取消'
      }
    )
      .then(() => true)
      .catch(() => false)
    if (!confirmed) return
  }
  const res = await rebootEcsApi(row.id, { type: rebootType })
  ElMessage.success(`已提交${rebootType === 'HARD' ? '硬' : '软'}重启任务（${res.taskId}）`)
  trackTask(res.taskId, {
    resourceType: 'ECS',
    resourceId: row.id,
    action: 'REBOOT',
    status: res.status,
    progress: 10
  })
  overviewRefreshKey.value++
  await loadList(true)
}

function openResizeDialog(row: EcsInstance) {
  selectedInstance.value = row
  resizeVisible.value = true
}

function openOsDialog(row: EcsInstance) {
  selectedInstance.value = row
  osDialogVisible.value = true
}

async function handleResizeSubmitted(res: EcsCreateResponse) {
  trackTask(res.taskId, {
    resourceType: 'ECS',
    resourceId: res.instanceId,
    action: 'RESIZE',
    status: res.status,
    progress: 10
  })
  overviewRefreshKey.value++
  await Promise.all([loadList(true), loadQuota()])
}

async function handleOsSubmitted(res: EcsCreateResponse, action: 'REINSTALL_OS' | 'CHANGE_OS') {
  trackTask(res.taskId, {
    resourceType: 'ECS',
    resourceId: res.instanceId,
    action,
    status: res.status,
    progress: 10
  })
  overviewRefreshKey.value++
  await loadList(true)
}

function openAutoShutdown(row: EcsInstance) {
  selectedInstance.value = row
  shutdownVisible.value = true
}

function openLeaseDialog(row: EcsInstance) {
  selectedInstance.value = row
  leaseVisible.value = true
}

function openResetPassword(row: EcsInstance) {
  selectedInstance.value = row
  resetPwdVisible.value = true
}

function openCreateImageDialog(row: EcsInstance) {
  selectedInstance.value = row
  privateImageDialogVisible.value = true
}

async function handleExportEcsCsv() {
  exportingCsv.value = true
  try {
    await exportResourcesCsvApi('ecs')
  } finally {
    exportingCsv.value = false
  }
}

function consumeCreateFromPrivateImageQuery() {
  const raw = route.query.createFromPrivateImageId
  const val = Array.isArray(raw) ? raw[0] : raw
  const parsed = Number(val)
  if (val && Number.isFinite(parsed) && parsed > 0) {
    initialPrivateImageId.value = parsed
    createVisible.value = true
    const nextQuery = { ...route.query }
    delete nextQuery.createFromPrivateImageId
    void router.replace({ query: nextQuery })
  }
}

function handleMoreActionCommand(row: EcsInstance, command: string) {
  switch (command) {
    case 'soft-reboot':
      void handleReboot(row, 'SOFT')
      break
    case 'hard-reboot':
      void handleReboot(row, 'HARD')
      break
    case 'resize':
      openResizeDialog(row)
      break
    case 'os':
      openOsDialog(row)
      break
    case 'reset-pwd':
      openResetPassword(row)
      break
    case 'create-image':
      openCreateImageDialog(row)
      break
    case 'connect':
      openConnectGuide(row)
      break
    case 'sync':
      void handleSyncStatus(row)
      break
    case 'lease':
      openLeaseDialog(row)
      break
    case 'auto-shutdown':
      openAutoShutdown(row)
      break
    case 'protection':
      void handleToggleDeletionProtection(row)
      break
  }
}

function openConnectGuide(row: EcsInstance) {
  connectEcsId.value = row.id
  connectVisible.value = true
}

async function handleToggleDeletionProtection(row: EcsInstance) {
  const nextState = !row.deletionProtection
  const updated = await updateEcsDeletionProtectionApi(row.id, nextState)
  row.deletionProtection = updated.deletionProtection
  ElMessage.success(nextState ? `已为 ${row.instanceName} 开启删除保护` : `已关闭 ${row.instanceName} 的删除保护`)
}

function openDeleteGuard(row: EcsInstance) {
  if (row.deletionProtection) {
    ElMessage.warning('该云主机已开启删除保护，请先关闭删除保护后再执行删除')
    return
  }
  deletingInstance.value = row
  deleteGuardVisible.value = true
}

function formatLeaseExpire(val?: string | null): string {
  if (!val) return ''
  return val.replace('T', ' ').slice(5, 16)
}

async function confirmDeleteEcs() {
  const row = deletingInstance.value
  if (!row) return
  deleteLoading.value = true
  try {
    const res = await deleteEcsApi(row.id)
    ElMessage.success(`已提交删除任务（${res.taskId}）`)
    deleteGuardVisible.value = false
    deletingInstance.value = null
    trackTask(res.taskId, {
      resourceType: 'ECS',
      resourceId: row.id,
      action: 'DELETE',
      status: res.status,
      progress: 10
    })
    await loadList(true)
  } finally {
    deleteLoading.value = false
  }
}

function isTransitioning(status: string): boolean {
  return isEcsTransitioning(status)
}

function statusTagType(status: string) {
  return ecsStatusTagType(status)
}

function formatHour(hour?: number | null): string {
  if (hour === null || hour === undefined) return '22:00'
  return `${String(hour).padStart(2, '0')}:00`
}

function pct(used: number, max: number): number {
  if (!max || max <= 0) return 0
  return Math.min(100, Math.round((used / max) * 100))
}

const quotaSummary = computed(() => {
  const q = quota.value
  if (!q) return []
  return [
    { label: 'ECS 实例', used: q.usedEcsCount, max: q.maxEcsCount, unit: '台' },
    { label: 'vCPU', used: q.usedVcpu, max: q.maxVcpu, unit: '核' },
    { label: '内存', used: q.usedMemoryGb, max: q.maxMemoryGb, unit: 'GB' }
  ]
})

onMounted(async () => {
  consumeCreateFromPrivateImageQuery()
  await Promise.all([runtimeStore.refreshRuntime(), loadList(false), loadQuota(), resumePendingTasks()])
})

watch(
  () => route.query.createFromPrivateImageId,
  () => {
    consumeCreateFromPrivateImageQuery()
  }
)
</script>

<template>
  <div class="ecs-console">
    <PageBanner
      title="云主机 (ECS) 控制台"
      description="统一管理弹性云服务器实例生命周期、SSH/Web VNC 远程接入、防误删保护及资源租期续期"
      :icon="Monitor"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    >
      <template #extra>
        <el-button :icon="Download" :loading="exportingCsv" @click="handleExportEcsCsv">导出 CSV</el-button>
        <el-badge :value="activeCount" :hidden="activeCount === 0">
          <el-button :icon="List" @click="taskDrawerVisible = true">异步任务</el-button>
        </el-badge>
        <el-button type="primary" :icon="Plus" @click="createVisible = true">创建云主机</el-button>
      </template>
    </PageBanner>

    <!-- Quota Summary Strip -->
    <el-card shadow="never" class="quota-strip">
      <div class="quota-strip-grid">
        <div v-for="item in quotaSummary" :key="item.label" class="quota-chip">
          <div class="quota-chip-top">
            <span>{{ item.label }}</span>
            <strong class="kd-num">{{ item.used }} / {{ item.max }} {{ item.unit }}</strong>
          </div>
          <el-progress :percentage="pct(item.used, item.max)" :stroke-width="6" :show-text="false" />
        </div>
        <div v-if="quotaSummary.length === 0" class="muted">配额加载中...</div>
      </div>
    </el-card>

    <!-- Active Async Task Banner -->
    <el-alert
      v-if="activeCount > 0"
      type="info"
      :closable="false"
      class="task-banner"
    >
      <template #title>
        <div class="banner-inner">
          <div class="banner-list">
            <el-icon class="is-loading"><Loading /></el-icon>
            <span>当前有 {{ activeCount }} 个云主机异步任务正在执行：</span>
            <el-tag
              v-for="t in activeTasks"
              :key="t.taskId"
              size="small"
              type="warning"
              style="margin-left: 6px"
            >
              {{ ecsTaskActionLabel(t.action) }} #{{ t.resourceId ?? '-' }} ({{ t.status }})
            </el-tag>
          </div>
          <el-button link type="primary" @click="taskDrawerVisible = true">查看任务详情</el-button>
        </div>
      </template>
    </el-alert>

    <!-- Main Console Card -->
    <el-card shadow="never">

      <el-form :inline="true" :model="query" class="filter-bar">
        <el-form-item label="关键词">
          <el-input
            v-model="query.keyword"
            placeholder="实例名称/私网IP/Cloud ID"
            clearable
            @keyup.enter="handleSearch"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 155px">
            <el-option label="CREATING (创建中)" value="CREATING" />
            <el-option label="RUNNING (运行中)" value="RUNNING" />
            <el-option label="STOPPED (已关机)" value="STOPPED" />
            <el-option label="REBOOTING (重启中)" value="REBOOTING" />
            <el-option label="RESIZING (变配中)" value="RESIZING" />
            <el-option label="REINSTALLING (重装中)" value="REINSTALLING" />
            <el-option label="CHANGING_OS (换镜像)" value="CHANGING_OS" />
            <el-option label="DELETING (删除中)" value="DELETING" />
            <el-option label="ERROR (异常)" value="ERROR" />
          </el-select>
        </el-form-item>
        <el-form-item label="标签键">
          <el-input
            v-model="query.tagKey"
            placeholder="如 env"
            clearable
            style="width: 120px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>
        <el-form-item label="标签值">
          <el-input
            v-model="query.tagValue"
            placeholder="如 dev"
            clearable
            style="width: 120px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
          <el-button :icon="Refresh" @click="handleForceRefresh">强制刷新</el-button>
          <el-button @click="handleResetQuery">重置</el-button>
        </el-form-item>
      </el-form>

      <div v-if="selectedRows.length > 0" class="batch-bar">
        <span class="batch-info">已选中 <strong>{{ selectedRows.length }}</strong> 台云主机</span>
        <div class="batch-actions">
          <el-button
            size="small"
            type="success"
            :loading="batchLoading"
            @click="executeBatchAction('START')"
          >
            批量开机
          </el-button>
          <el-button
            size="small"
            type="warning"
            :loading="batchLoading"
            @click="executeBatchAction('STOP')"
          >
            批量关机
          </el-button>
          <el-button
            size="small"
            type="primary"
            :loading="batchLoading"
            @click="batchShutdownVisible = true"
          >
            批量定时关机
          </el-button>
          <el-button size="small" @click="clearSelection">取消选择</el-button>
        </div>
      </div>

      <el-alert
        v-if="batchResult"
        :type="batchResult.failedCount === 0 ? 'success' : 'warning'"
        show-icon
        closable
        style="margin-bottom: 12px"
        @close="batchResult = null"
      >
        <template #title>
          批量动作 {{ batchResult.action }} 执行结果：成功 {{ batchResult.succeededCount }} / {{ batchResult.total }}
          <span v-if="batchResult.failedCount > 0">
            （失败项：{{
              batchResult.items
                .filter((i) => !i.success)
                .map((i) => `${i.instanceName}: ${i.message}`)
                .join('；')
            }}）
          </span>
        </template>
      </el-alert>

      <el-table
        ref="tableRef"
        v-loading="loading"
        :data="records"
        border
        stripe
        @selection-change="handleSelectionChange"
      >
        <el-table-column type="selection" width="46" />
        <el-table-column label="实例名称 / 认证 / 标签" min-width="245">
          <template #default="{ row }">
            <div class="inst-name" style="display: flex; align-items: center; gap: 6px; flex-wrap: wrap">
              <el-button
                link
                type="primary"
                style="font-weight: 600; padding: 0; height: auto"
                @click="openOverviewDrawer(row)"
              >
                {{ row.instanceName }}
              </el-button>
              <el-tag v-if="row.deletionProtection" size="small" type="warning" effect="plain">
                <el-icon style="vertical-align: middle; margin-right: 2px"><Lock /></el-icon>
                防误删
              </el-tag>
            </div>
            <div class="inst-sub">{{ row.cloudInstanceId }}</div>
            <div class="inst-sub" style="display: flex; flex-wrap: wrap; gap: 4px; align-items: center; margin-top: 3px">
              <el-tag size="small" :type="row.authType === 'KEYPAIR' ? 'success' : 'info'" effect="plain">
                {{ row.authType === 'KEYPAIR' ? `密钥: ${row.keypairName || '-'}` : '密码登录' }}
              </el-tag>
              <template v-if="row.tags && Object.keys(row.tags).length > 0">
                <el-tag
                  v-for="[tKey, tVal] in Object.entries(row.tags).slice(0, 2)"
                  :key="tKey"
                  size="small"
                  effect="plain"
                >
                  {{ tKey }}={{ tVal }}
                </el-tag>
                <span v-if="Object.keys(row.tags).length > 2" class="inst-sub">
                  +{{ Object.keys(row.tags).length - 2 }}
                </span>
              </template>
              <el-button link size="small" type="primary" :icon="PriceTag" @click="openTagsDialog(row)">
                标签
              </el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="规格配置" min-width="210">
          <template #default="{ row }">
            <div>{{ row.flavorId }} · {{ row.vcpu }}C / {{ row.memoryGb }}GB</div>
            <div class="inst-sub">系统盘 {{ row.systemDiskGb ?? 40 }}GB ({{ row.systemDiskType ?? 'GPSSD' }}) · {{ row.imageId }}</div>
          </template>
        </el-table-column>

        <el-table-column label="网络 / IP" min-width="165">
          <template #default="{ row }">
            <div>私网: {{ row.privateIp || '-' }}</div>
            <div v-if="row.publicIp" class="inst-sub" style="color: #409eff">公网: {{ row.publicIp }}</div>
            <div class="inst-sub">{{ row.vpcName || '默认网络' }}</div>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="175">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)">
              <el-icon v-if="isEcsSpinningStatus(row.status)" class="is-loading" style="margin-right: 3px">
                <Loading />
              </el-icon>
              {{ ecsStatusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="定时关机策略" width="140">
          <template #default="{ row }">
            <el-button
              link
              :type="row.autoShutdownEnabled ? 'success' : 'info'"
              :disabled="isTransitioning(row.status)"
              @click="openAutoShutdown(row)"
            >
              {{ row.autoShutdownEnabled ? `每日 ${formatHour(row.autoShutdownHour)}` : '未开启' }}
            </el-button>
          </template>
        </el-table-column>

        <el-table-column label="资源租期" width="165">
          <template #default="{ row }">
            <el-button
              link
              :type="row.leaseExpireAt ? (row.leaseAction === 'DELETE' ? 'warning' : 'primary') : 'info'"
              :disabled="isTransitioning(row.status)"
              @click="openLeaseDialog(row)"
            >
              <template v-if="row.leaseExpireAt">
                {{ formatLeaseExpire(row.leaseExpireAt) }} ({{ row.leaseAction === 'DELETE' ? '删除' : '关机' }})
              </template>
              <template v-else>永久有效</template>
            </el-button>
          </template>
        </el-table-column>

        <el-table-column v-if="authStore.isAdmin" prop="ownerUsername" label="所属用户" width="110" />

        <el-table-column prop="createdAt" label="创建时间" min-width="165" />

        <el-table-column label="操作" width="290" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :icon="View" @click="openOverviewDrawer(row)">详情</el-button>
            <el-button
              link
              type="success"
              :disabled="row.status !== 'STOPPED'"
              @click="handlePowerAction(row, 'start')"
            >
              开机
            </el-button>
            <el-button
              link
              type="warning"
              :disabled="row.status !== 'RUNNING'"
              @click="handlePowerAction(row, 'stop')"
            >
              关机
            </el-button>
            <el-dropdown
              trigger="click"
              style="margin-left: 8px; vertical-align: middle"
              @command="(cmd: string) => handleMoreActionCommand(row, cmd)"
            >
              <el-button link type="primary">
                更多操作
                <el-icon style="margin-left: 2px"><ArrowDown /></el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="soft-reboot" :disabled="row.status !== 'RUNNING'">
                    <el-tooltip
                      :disabled="row.status === 'RUNNING'"
                      content="仅运行中实例支持重启"
                      placement="left"
                    >
                      <span>软重启 (SOFT)</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item command="hard-reboot" :disabled="row.status !== 'RUNNING'">
                    <el-tooltip
                      :disabled="row.status === 'RUNNING'"
                      content="仅运行中实例支持重启"
                      placement="left"
                    >
                      <span style="color: #d97706">硬重启 (HARD)</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item divided command="resize" :disabled="row.status !== 'STOPPED'">
                    <el-tooltip
                      :disabled="row.status === 'STOPPED'"
                      content="请先关机后再变更规格"
                      placement="left"
                    >
                      <span>弹性变配</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item command="os" :disabled="row.status !== 'STOPPED'">
                    <el-tooltip
                      :disabled="row.status === 'STOPPED'"
                      content="请先关机后再重装或切换系统"
                      placement="left"
                    >
                      <span style="color: #ca2621">重装 / 切换系统</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item command="reset-pwd" :disabled="row.status !== 'STOPPED'">
                    <el-tooltip
                      :disabled="row.status === 'STOPPED'"
                      content="请先关机后再重置密码"
                      placement="left"
                    >
                      <span>重置密码</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item command="create-image" :disabled="row.status !== 'STOPPED'">
                    <el-tooltip
                      :disabled="row.status === 'STOPPED'"
                      content="请先关机后再制作私有镜像"
                      placement="left"
                    >
                      <span>制作私有镜像</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item divided command="connect" :disabled="isTransitioning(row.status)">
                    连接向导 / VNC
                  </el-dropdown-item>
                  <el-dropdown-item command="sync" :disabled="isTransitioning(row.status)">
                    同步云端状态
                  </el-dropdown-item>
                  <el-dropdown-item command="lease" :disabled="isTransitioning(row.status)">
                    租期续期 / 到期动作
                  </el-dropdown-item>
                  <el-dropdown-item command="auto-shutdown" :disabled="isTransitioning(row.status)">
                    定时关机策略
                  </el-dropdown-item>
                  <el-dropdown-item command="protection" :disabled="isTransitioning(row.status)">
                    {{ row.deletionProtection ? '关闭防误删保护' : '开启防误删保护' }}
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <el-tooltip
              v-if="row.deletionProtection"
              content="已开启删除保护，请先关闭"
              placement="top"
            >
              <span style="margin-left: 8px">
                <el-button link type="danger" disabled>删除</el-button>
              </span>
            </el-tooltip>
            <el-button
              v-else
              link
              type="danger"
              style="margin-left: 8px"
              :disabled="isTransitioning(row.status)"
              @click="openDeleteGuard(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrap">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.size"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @current-change="loadList(false)"
          @size-change="handleSearch"
        />
      </div>
    </el-card>

    <EcsCreateDialog
      v-model="createVisible"
      :quota="quota"
      :initial-private-image-id="initialPrivateImageId"
      @update:model-value="(val) => { if (!val) initialPrivateImageId = null }"
      @created="handleCreated"
    />
    <EcsAutoShutdownDialog v-model="shutdownVisible" :instance="selectedInstance" @updated="loadList(true)" />
    <EcsLeaseDialog v-model="leaseVisible" :instance="selectedInstance" @updated="loadList(true)" />
    <EcsResetPasswordDialog v-model="resetPwdVisible" :instance="selectedInstance" @updated="loadList(true); overviewRefreshKey++" />
    <EcsResizeDialog v-model="resizeVisible" :instance="selectedInstance" @submitted="handleResizeSubmitted" />
    <EcsOsDialog v-model="osDialogVisible" :instance="selectedInstance" @submitted="handleOsSubmitted" />
    <PrivateImageCreateDialog v-model="privateImageDialogVisible" :instance="selectedInstance" />
    <EcsConnectDialog v-model="connectVisible" :ecs-id="connectEcsId" />
    <EcsTagsDialog v-model="tagsVisible" :ecs="tagsTarget" @updated="loadList(true); overviewRefreshKey++" />
    <EcsOverviewDrawer
      v-model="overviewVisible"
      :ecs-id="overviewEcsId"
      :refresh-key="overviewRefreshKey"
      @synced="loadList(true)"
      @open-connect-guide="openConnectGuide"
      @open-resize="openResizeDialog"
      @open-os-dialog="openOsDialog"
      @open-reset-password="openResetPassword"
      @open-create-image="openCreateImageDialog"
      @reboot="handleReboot"
    />
    <el-dialog v-model="batchShutdownVisible" title="批量设置每日定时关机" width="420px" destroy-on-close>
      <el-form label-width="110px">
        <el-form-item label="影响实例数">
          <span>{{ selectedRows.length }} 台已选云主机</span>
        </el-form-item>
        <el-form-item label="开启定时关机">
          <el-switch v-model="batchShutdownEnabled" />
        </el-form-item>
        <el-form-item v-if="batchShutdownEnabled" label="每日关机整点">
          <el-input-number v-model="batchShutdownHour" :min="0" :max="23" />
          <span style="margin-left: 8px; color: #909399; font-size: 12px">时 (00:00 ~ 23:00)</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batchShutdownVisible = false">取消</el-button>
        <el-button type="primary" :loading="batchLoading" @click="confirmBatchAutoShutdown">确认应用</el-button>
      </template>
    </el-dialog>
    <DangerConfirmDialog
      v-model="deleteGuardVisible"
      resource-type="云主机"
      :resource-name="deletingInstance?.instanceName || ''"
      warning-text="删除云主机将触发异步销毁任务并清理相关计算资源，此操作不可恢复。"
      :loading="deleteLoading"
      @confirm="confirmDeleteEcs"
    />
    <AsyncTaskDrawer v-model="taskDrawerVisible" :active-tasks="activeTasks" />
  </div>
</template>

<style scoped>
.ecs-console {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.quota-strip-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 16px;
}
.quota-chip {
  padding: 6px 10px;
  border-radius: 6px;
  background: #fafafa;
  border: 1px solid #ebeef5;
}
.quota-chip-top {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  color: #606266;
  margin-bottom: 6px;
}
.task-banner {
  border: 1px solid #d9ecff;
}
.banner-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
}
.banner-list {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}
.console-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.header-actions {
  display: flex;
  gap: 12px;
  align-items: center;
}
.filter-bar {
  margin-bottom: 10px;
}
.inst-name {
  font-weight: 600;
  color: #303133;
}
.inst-sub {
  font-size: 12px;
  color: #909399;
}
.muted {
  font-size: 13px;
  color: #909399;
}
.batch-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 14px;
  margin-bottom: 12px;
  border-radius: 6px;
  background: #ecf5ff;
  border: 1px solid #b3d8ff;
}
.batch-info {
  font-size: 13px;
  color: #303133;
}
.batch-actions {
  display: flex;
  gap: 8px;
  align-items: center;
}
.pagination-wrap {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
</style>
