<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search, Upload, Download, Link, FolderOpened } from '@element-plus/icons-vue'
import { fetchMyQuotaApi, type QuotaUsage } from '@/api/quota'
import {
  deleteEvsApi,
  deleteObsBucketApi,
  deleteObsObjectApi,
  detachEvsApi,
  downloadObsObjectApi,
  fetchEvsListApi,
  fetchObsBucketsApi,
  fetchObsObjectsApi,
  formatBytes,
  type EvsSnapshotPolicyItem,
  type EvsVolume,
  type ObsBucket,
  type ObsObject
} from '@/api/storage'
import { exportResourcesCsvApi } from '@/api/export'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeStore } from '@/stores/runtime'
import DangerConfirmDialog from '@/components/DangerConfirmDialog.vue'
import PageBanner from '@/components/PageBanner.vue'
import EvsCreateDialog from './EvsCreateDialog.vue'
import EvsAttachDialog from './EvsAttachDialog.vue'
import EvsResizeDialog from './EvsResizeDialog.vue'
import EvsSnapshotCreateDialog from './EvsSnapshotCreateDialog.vue'
import EvsSnapshotPanel from './EvsSnapshotPanel.vue'
import EvsSnapshotPolicyDialog from './EvsSnapshotPolicyDialog.vue'
import EvsSnapshotPolicyPanel from './EvsSnapshotPolicyPanel.vue'
import ObsBucketCreateDialog from './ObsBucketCreateDialog.vue'
import ObsUploadDialog from './ObsUploadDialog.vue'
import ObsPresignDialog from './ObsPresignDialog.vue'

const route = useRoute()
const authStore = useAuthStore()
const runtimeStore = useRuntimeStore()
const activeTab = ref<'evs' | 'snapshots' | 'policies' | 'obs'>('evs')
const quota = ref<QuotaUsage | null>(null)
const deleteBucketGuardVisible = ref(false)
const deletingBucket = ref<ObsBucket | null>(null)
const deleteBucketLoading = ref(false)
const presignVisible = ref(false)
const presigningObject = ref<ObsObject | null>(null)

// ==================== EVS State ====================
const evsLoading = ref(false)
const evsRecords = ref<EvsVolume[]>([])
const evsTotal = ref(0)
const evsQuery = reactive({
  page: 1,
  size: 10,
  keyword: '',
  status: ''
})

const evsCreateVisible = ref(false)
const evsAttachVisible = ref(false)
const evsResizeVisible = ref(false)
const evsSnapshotCreateVisible = ref(false)
const evsPolicyDialogVisible = ref(false)
const editingPolicy = ref<EvsSnapshotPolicyItem | null>(null)
const policyTargetVolume = ref<EvsVolume | null>(null)
const policyRefreshKey = ref(0)
const exportingEvsCsv = ref(false)
const snapshotTargetVolume = ref<EvsVolume | null>(null)
const snapshotRefreshKey = ref(0)
const selectedVolume = ref<EvsVolume | null>(null)

// ==================== OBS State ====================
const bucketsLoading = ref(false)
const buckets = ref<ObsBucket[]>([])
const bucketKeyword = ref('')
const selectedBucket = ref<ObsBucket | null>(null)
const bucketCreateVisible = ref(false)

const objectsLoading = ref(false)
const objects = ref<ObsObject[]>([])
const objectsTotal = ref(0)
const objectQuery = reactive({
  page: 1,
  size: 10,
  keyword: ''
})
const uploadVisible = ref(false)
const downloadingId = ref<number | null>(null)

const evsGbPct = computed(() => {
  if (!quota.value || quota.value.maxEvsGb <= 0) return 0
  return Math.min(100, Math.round((quota.value.usedEvsGb / quota.value.maxEvsGb) * 100))
})

const evsCountPct = computed(() => {
  if (!quota.value || quota.value.maxEvsCount <= 0) return 0
  return Math.min(100, Math.round((quota.value.usedEvsCount / quota.value.maxEvsCount) * 100))
})

const obsBucketPct = computed(() => {
  if (!quota.value || quota.value.maxObsBuckets <= 0) return 0
  return Math.min(100, Math.round((quota.value.usedObsBuckets / quota.value.maxObsBuckets) * 100))
})

async function loadQuota() {
  try {
    quota.value = await fetchMyQuotaApi()
  } catch {
    // Keep existing quota state
  }
}

async function loadEvsList() {
  evsLoading.value = true
  try {
    const res = await fetchEvsListApi({
      page: evsQuery.page,
      size: evsQuery.size,
      keyword: evsQuery.keyword || undefined,
      status: evsQuery.status || undefined
    })
    evsRecords.value = res.records
    evsTotal.value = res.total
  } finally {
    evsLoading.value = false
  }
}

function handleEvsSearch() {
  evsQuery.page = 1
  void loadEvsList()
}

function openAttachDialog(volume: EvsVolume) {
  selectedVolume.value = volume
  evsAttachVisible.value = true
}

function openResizeDialog(volume: EvsVolume) {
  selectedVolume.value = volume
  evsResizeVisible.value = true
}

function openSnapshotCreateDialog(volume: EvsVolume | null) {
  snapshotTargetVolume.value = volume
  evsSnapshotCreateVisible.value = true
}

function canMutateVolume(status: string): boolean {
  return status === 'AVAILABLE' || status === 'IN_USE'
}

async function handleDetach(volume: EvsVolume) {
  await ElMessageBox.confirm(
    `确定从云主机 [${volume.attachedEcsName || volume.attachedEcsId}] 卸载云硬盘 "${volume.volumeName}" 吗？`,
    '卸载确认',
    { type: 'warning' }
  )
  await detachEvsApi(volume.id)
  ElMessage.success('云硬盘已卸载')
  snapshotRefreshKey.value++
  await Promise.all([loadEvsList(), loadQuota()])
}

async function handleDeleteEvs(volume: EvsVolume) {
  await ElMessageBox.confirm(
    `确定永久删除云硬盘 "${volume.volumeName}" (${volume.sizeGb} GB) 吗？若存在关联快照需先删除快照；此操作不可恢复。`,
    '删除确认',
    { type: 'warning' }
  )
  await deleteEvsApi(volume.id)
  ElMessage.success('云硬盘已删除')
  snapshotRefreshKey.value++
  await Promise.all([loadEvsList(), loadQuota()])
}

async function handleEvsChanged() {
  snapshotRefreshKey.value++
  policyRefreshKey.value++
  await Promise.all([loadEvsList(), loadQuota()])
}

function openPolicyDialogForVolume(volume: EvsVolume) {
  editingPolicy.value = null
  policyTargetVolume.value = volume
  evsPolicyDialogVisible.value = true
}

function openPolicyDialogFromPanel(policy?: EvsSnapshotPolicyItem | null) {
  editingPolicy.value = policy ?? null
  policyTargetVolume.value = null
  evsPolicyDialogVisible.value = true
}

async function handleExportEvsCsv() {
  exportingEvsCsv.value = true
  try {
    await exportResourcesCsvApi('evs')
  } finally {
    exportingEvsCsv.value = false
  }
}

function evsStatusTag(status: string): 'success' | 'warning' | 'info' | 'danger' {
  switch (status) {
    case 'AVAILABLE':
      return 'success'
    case 'IN_USE':
    case 'RESIZING':
      return 'warning'
    case 'ERROR':
      return 'danger'
    default:
      return 'info'
  }
}

// ==================== OBS Actions ====================

async function loadBuckets(preserveSelection = true) {
  bucketsLoading.value = true
  try {
    const res = await fetchObsBucketsApi({
      page: 1,
      size: 100,
      keyword: bucketKeyword.value || undefined
    })
    buckets.value = res.records
    if (buckets.value.length === 0) {
      selectedBucket.value = null
      objects.value = []
      objectsTotal.value = 0
      return
    }
    if (preserveSelection && selectedBucket.value) {
      const matched = buckets.value.find((b) => b.id === selectedBucket.value?.id)
      selectedBucket.value = matched ?? buckets.value[0]
    } else {
      selectedBucket.value = buckets.value[0]
    }
    if (selectedBucket.value) {
      await loadObjects()
    }
  } finally {
    bucketsLoading.value = false
  }
}

async function loadObjects() {
  if (!selectedBucket.value) {
    objects.value = []
    objectsTotal.value = 0
    return
  }
  objectsLoading.value = true
  try {
    const res = await fetchObsObjectsApi(selectedBucket.value.id, {
      page: objectQuery.page,
      size: objectQuery.size,
      keyword: objectQuery.keyword || undefined
    })
    objects.value = res.records
    objectsTotal.value = res.total
  } finally {
    objectsLoading.value = false
  }
}

function handleSelectBucket(bucket: ObsBucket | null) {
  if (!bucket) return
  selectedBucket.value = bucket
  objectQuery.page = 1
  objectQuery.keyword = ''
  void loadObjects()
}

function handleObjectSearch() {
  objectQuery.page = 1
  void loadObjects()
}

function handleDeleteBucket(bucket: ObsBucket) {
  if (bucket.objectCount > 0) {
    ElMessage.warning('存储桶内仍有对象，请先清空对象后再删除')
    return
  }
  deletingBucket.value = bucket
  deleteBucketGuardVisible.value = true
}

async function confirmDeleteBucket() {
  const bucket = deletingBucket.value
  if (!bucket) return
  deleteBucketLoading.value = true
  try {
    await deleteObsBucketApi(bucket.id)
    ElMessage.success('存储桶已删除')
    deleteBucketGuardVisible.value = false
    deletingBucket.value = null
    if (selectedBucket.value?.id === bucket.id) {
      selectedBucket.value = null
    }
    await Promise.all([loadBuckets(true), loadQuota()])
  } finally {
    deleteBucketLoading.value = false
  }
}

async function handleBucketCreated() {
  await Promise.all([loadBuckets(true), loadQuota()])
}

async function handleDownloadObject(obj: ObsObject) {
  if (!selectedBucket.value) return
  downloadingId.value = obj.id
  try {
    const fallbackName = obj.objectKey.split('/').pop() || obj.objectKey
    await downloadObsObjectApi(selectedBucket.value.id, obj.id, fallbackName)
  } finally {
    downloadingId.value = null
  }
}

function openPresignDialog(obj: ObsObject) {
  presigningObject.value = obj
  presignVisible.value = true
}

async function handleDeleteObject(obj: ObsObject) {
  if (!selectedBucket.value) return
  await ElMessageBox.confirm(`确定删除对象 "${obj.objectKey}" 吗？`, '删除对象', {
    type: 'warning'
  })
  await deleteObsObjectApi(selectedBucket.value.id, obj.id)
  ElMessage.success('对象已删除')
  await loadBuckets(true)
}

watch(
  () => route.query.tab,
  (tab) => {
    if (tab === 'evs' || tab === 'snapshots' || tab === 'policies' || tab === 'obs') {
      activeTab.value = tab
    }
  },
  { immediate: true }
)

onMounted(() => {
  void runtimeStore.refreshRuntime()
  void Promise.all([loadQuota(), loadEvsList(), loadBuckets(false)])
})
</script>

<template>
  <div class="storage-console">
    <PageBanner
      title="云存储控制台 (EVS / OBS)"
      description="统一管理云硬盘挂载、在线扩容、快照容灾回滚与对象存储安全分享"
      :icon="FolderOpened"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    />

    <el-card shadow="never">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="云硬盘 EVS" name="evs">
          <div v-if="quota" class="quota-strip">
            <div class="quota-chip">
              <div class="quota-chip-top">
                <span>EVS 容量配额</span>
                <strong>{{ quota.usedEvsGb }} / {{ quota.maxEvsGb }} GB</strong>
              </div>
              <el-progress :percentage="evsGbPct" :stroke-width="7" :show-text="false" />
            </div>
            <div class="quota-chip">
              <div class="quota-chip-top">
                <span>EVS 数量配额</span>
                <strong>{{ quota.usedEvsCount }} / {{ quota.maxEvsCount }} 块</strong>
              </div>
              <el-progress :percentage="evsCountPct" :stroke-width="7" :show-text="false" />
            </div>
          </div>

          <div class="toolbar">
            <div class="filter-group">
              <el-input
                v-model="evsQuery.keyword"
                placeholder="搜索磁盘名称 / Cloud ID"
                clearable
                style="width: 240px"
                @keyup.enter="handleEvsSearch"
                @clear="handleEvsSearch"
              >
                <template #prefix>
                  <el-icon><Search /></el-icon>
                </template>
              </el-input>
              <el-select
                v-model="evsQuery.status"
                placeholder="全部状态"
                clearable
                style="width: 155px"
                @change="handleEvsSearch"
              >
                <el-option label="可用 (AVAILABLE)" value="AVAILABLE" />
                <el-option label="已挂载 (IN_USE)" value="IN_USE" />
                <el-option label="扩容中 (RESIZING)" value="RESIZING" />
              </el-select>
              <el-button @click="handleEvsSearch">查询</el-button>
            </div>
            <div class="action-group">
              <el-button :icon="Download" :loading="exportingEvsCsv" @click="handleExportEvsCsv">
                导出 CSV
              </el-button>
              <el-button :icon="Refresh" @click="handleEvsChanged">刷新</el-button>
              <el-button type="primary" :icon="Plus" @click="evsCreateVisible = true">
                创建云硬盘
              </el-button>
            </div>
          </div>

          <el-table v-loading="evsLoading" :data="evsRecords" border stripe>
            <el-table-column label="磁盘名称 / Cloud ID" min-width="200">
              <template #default="{ row }">
                <div class="primary-text">{{ row.volumeName }}</div>
                <div class="sub-text">{{ row.cloudVolumeId }}</div>
              </template>
            </el-table-column>
            <el-table-column label="类型" width="100" prop="volumeType" />
            <el-table-column label="容量 (GB)" width="105" prop="sizeGb" />
            <el-table-column label="可用区" width="120" prop="availabilityZone" />
            <el-table-column label="状态" width="120">
              <template #default="{ row }">
                <el-tag :type="evsStatusTag(row.status)" size="small">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="挂载实例 / 挂载点" min-width="190">
              <template #default="{ row }">
                <template v-if="row.attachedEcsId">
                  <div class="primary-text">{{ row.attachedEcsName || `ECS #${row.attachedEcsId}` }}</div>
                  <div class="sub-text">{{ row.deviceName || '/dev/vdb' }}</div>
                </template>
                <span v-else class="sub-text">未挂载</span>
              </template>
            </el-table-column>
            <el-table-column v-if="authStore.isAdmin" label="所属用户" width="120" prop="ownerUsername" />
            <el-table-column label="创建时间" width="170" prop="createdAt" />
            <el-table-column label="操作" width="380" fixed="right">
              <template #default="{ row }">
                <el-button
                  size="small"
                  type="primary"
                  link
                  :disabled="row.status !== 'AVAILABLE'"
                  @click="openAttachDialog(row)"
                >
                  挂载
                </el-button>
                <el-button
                  size="small"
                  type="warning"
                  link
                  :disabled="row.status !== 'IN_USE'"
                  @click="handleDetach(row)"
                >
                  卸载
                </el-button>
                <el-tooltip
                  :disabled="canMutateVolume(row.status)"
                  content="仅 AVAILABLE 或 IN_USE 状态的云硬盘支持扩容"
                  placement="top"
                >
                  <span style="margin: 0 8px">
                    <el-button
                      size="small"
                      type="primary"
                      link
                      :disabled="!canMutateVolume(row.status)"
                      @click="openResizeDialog(row)"
                    >
                      扩容
                    </el-button>
                  </span>
                </el-tooltip>
                <el-tooltip
                  :disabled="canMutateVolume(row.status)"
                  content="仅 AVAILABLE 或 IN_USE 状态的云硬盘支持创建快照"
                  placement="top"
                >
                  <span style="margin-right: 8px">
                    <el-button
                      size="small"
                      type="success"
                      link
                      :disabled="!canMutateVolume(row.status)"
                      @click="openSnapshotCreateDialog(row)"
                    >
                      创建快照
                    </el-button>
                  </span>
                </el-tooltip>
                <el-button
                  size="small"
                  type="info"
                  link
                  :disabled="!canMutateVolume(row.status)"
                  style="margin-right: 8px"
                  @click="openPolicyDialogForVolume(row)"
                >
                  自动策略
                </el-button>
                <el-button
                  size="small"
                  type="danger"
                  link
                  :disabled="row.status === 'IN_USE' || row.status === 'RESIZING'"
                  @click="handleDeleteEvs(row)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination-wrap">
            <el-pagination
              v-model:current-page="evsQuery.page"
              v-model:page-size="evsQuery.size"
              layout="total, sizes, prev, pager, next"
              :total="evsTotal"
              :page-sizes="[10, 20, 50]"
              @current-change="loadEvsList"
              @size-change="handleEvsSearch"
            />
          </div>
        </el-tab-pane>

        <el-tab-pane label="云盘快照" name="snapshots">
          <EvsSnapshotPanel
            :volumes="evsRecords"
            :refresh-key="snapshotRefreshKey"
            @open-create-snapshot="openSnapshotCreateDialog(null)"
            @changed="handleEvsChanged"
          />
        </el-tab-pane>

        <el-tab-pane label="自动快照策略" name="policies">
          <EvsSnapshotPolicyPanel
            :refresh-key="policyRefreshKey"
            @open-create="openPolicyDialogFromPanel"
            @changed="handleEvsChanged"
          />
        </el-tab-pane>

        <el-tab-pane label="对象存储 OBS" name="obs">
          <div v-if="quota" class="quota-strip">
            <div class="quota-chip">
              <div class="quota-chip-top">
                <span>OBS 存储桶配额</span>
                <strong>{{ quota.usedObsBuckets }} / {{ quota.maxObsBuckets }} 个</strong>
              </div>
              <el-progress :percentage="obsBucketPct" :stroke-width="7" :show-text="false" />
            </div>
          </div>

          <el-row :gutter="16">
            <el-col :xs="24" :lg="9">
              <el-card shadow="never" class="split-card">
                <template #header>
                  <div class="card-header">
                    <span>存储桶列表</span>
                    <div class="action-group">
                      <el-button size="small" :icon="Refresh" @click="loadBuckets(true)" />
                      <el-button
                        size="small"
                        type="primary"
                        :icon="Plus"
                        @click="bucketCreateVisible = true"
                      >
                        新建存储桶
                      </el-button>
                    </div>
                  </div>
                </template>

                <el-input
                  v-model="bucketKeyword"
                  placeholder="过滤存储桶名称"
                  clearable
                  style="margin-bottom: 10px"
                  @keyup.enter="loadBuckets(false)"
                  @clear="loadBuckets(false)"
                />

                <el-table
                  v-loading="bucketsLoading"
                  :data="buckets"
                  highlight-current-row
                  row-key="id"
                  :current-row-key="selectedBucket?.id"
                  border
                  @current-change="handleSelectBucket"
                >
                  <el-table-column label="桶名称" min-width="140">
                    <template #default="{ row }">
                      <div class="primary-text">{{ row.bucketName }}</div>
                      <div class="sub-text">{{ row.storageClass }} · {{ row.acl }}</div>
                    </template>
                  </el-table-column>
                  <el-table-column label="对象/容量" width="110">
                    <template #default="{ row }">
                      <div>{{ row.objectCount }} 个</div>
                      <div class="sub-text">{{ formatBytes(row.totalSizeBytes) }}</div>
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="76" align="center">
                    <template #default="{ row }">
                      <el-tooltip
                        :content="row.objectCount > 0 ? '桶非空，请先删除桶内对象' : '删除空存储桶'"
                        placement="top"
                      >
                        <span>
                          <el-button
                            size="small"
                            type="danger"
                            link
                            :disabled="row.objectCount > 0"
                            @click.stop="handleDeleteBucket(row)"
                          >
                            删除
                          </el-button>
                        </span>
                      </el-tooltip>
                    </template>
                  </el-table-column>
                </el-table>
              </el-card>
            </el-col>

            <el-col :xs="24" :lg="15">
              <el-card shadow="never" class="split-card">
                <template #header>
                  <div class="card-header">
                    <span>
                      对象列表
                      <el-tag v-if="selectedBucket" size="small" type="info" style="margin-left: 8px">
                        {{ selectedBucket.bucketName }}
                      </el-tag>
                    </span>
                    <div class="action-group">
                      <el-button
                        size="small"
                        :icon="Refresh"
                        :disabled="!selectedBucket"
                        @click="loadObjects"
                      >
                        刷新
                      </el-button>
                      <el-button
                        size="small"
                        type="primary"
                        :icon="Upload"
                        :disabled="!selectedBucket"
                        @click="uploadVisible = true"
                      >
                        上传文件
                      </el-button>
                    </div>
                  </div>
                </template>

                <template v-if="selectedBucket">
                  <div class="toolbar">
                    <div class="filter-group">
                      <el-input
                        v-model="objectQuery.keyword"
                        placeholder="按对象 Key / 前缀搜索"
                        clearable
                        style="width: 240px"
                        @keyup.enter="handleObjectSearch"
                        @clear="handleObjectSearch"
                      />
                      <el-button @click="handleObjectSearch">查询</el-button>
                    </div>
                  </div>

                  <el-table v-loading="objectsLoading" :data="objects" border stripe>
                    <el-table-column label="对象 Key" min-width="180" prop="objectKey" show-overflow-tooltip />
                    <el-table-column label="大小" width="105">
                      <template #default="{ row }">
                        {{ formatBytes(row.sizeBytes) }}
                      </template>
                    </el-table-column>
                    <el-table-column label="类型" width="140" prop="contentType" show-overflow-tooltip />
                    <el-table-column label="ETag" width="120" prop="etag" show-overflow-tooltip />
                    <el-table-column label="更新时间" width="165" prop="updatedAt" />
                    <el-table-column label="操作" width="205" fixed="right">
                      <template #default="{ row }">
                        <el-button
                          size="small"
                          type="primary"
                          link
                          :icon="Download"
                          :loading="downloadingId === row.id"
                          @click="handleDownloadObject(row)"
                        >
                          下载
                        </el-button>
                        <el-button
                          size="small"
                          type="success"
                          link
                          :icon="Link"
                          @click="openPresignDialog(row)"
                        >
                          分享链接
                        </el-button>
                        <el-button
                          size="small"
                          type="danger"
                          link
                          @click="handleDeleteObject(row)"
                        >
                          删除
                        </el-button>
                      </template>
                    </el-table-column>
                  </el-table>

                  <div class="pagination-wrap">
                    <el-pagination
                      v-model:current-page="objectQuery.page"
                      v-model:page-size="objectQuery.size"
                      layout="total, prev, pager, next"
                      :total="objectsTotal"
                      @current-change="loadObjects"
                    />
                  </div>
                </template>
                <el-empty v-else description="请先在左侧选择或新建一个 OBS 存储桶" />
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <EvsCreateDialog v-model="evsCreateVisible" :quota="quota" @created="handleEvsChanged" />
    <EvsAttachDialog v-model="evsAttachVisible" :volume="selectedVolume" @attached="handleEvsChanged" />
    <EvsResizeDialog v-model="evsResizeVisible" :volume="selectedVolume" :quota="quota" @resized="handleEvsChanged" />
    <EvsSnapshotCreateDialog
      v-model="evsSnapshotCreateVisible"
      :volumes="evsRecords"
      :initial-volume="snapshotTargetVolume"
      @created="handleEvsChanged"
    />
    <EvsSnapshotPolicyDialog
      v-model="evsPolicyDialogVisible"
      :volumes="evsRecords"
      :editing-policy="editingPolicy"
      :initial-volume="policyTargetVolume"
      @saved="handleEvsChanged"
    />
    <ObsBucketCreateDialog v-model="bucketCreateVisible" @created="handleBucketCreated" />
    <ObsUploadDialog v-model="uploadVisible" :bucket="selectedBucket" @uploaded="loadBuckets(true)" />
    <ObsPresignDialog
      v-model="presignVisible"
      :bucket-id="selectedBucket?.id ?? null"
      :bucket-name="selectedBucket?.bucketName"
      :object-item="presigningObject"
    />
    <DangerConfirmDialog
      v-model="deleteBucketGuardVisible"
      resource-type="OBS 存储桶"
      :resource-name="deletingBucket?.bucketName || ''"
      warning-text="删除存储桶后，全局唯一桶名称将被释放，其他租户或用户可能重新注册。"
      :loading="deleteBucketLoading"
      @confirm="confirmDeleteBucket"
    />
  </div>
</template>

<style scoped>
.storage-console {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.quota-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 320px));
  gap: 14px;
  margin-bottom: 14px;
}
.quota-chip {
  padding: 8px 12px;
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
.split-card {
  margin-bottom: 12px;
}
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.primary-text {
  font-weight: 600;
  color: #303133;
}
.sub-text {
  font-size: 12px;
  color: #909399;
}
.pagination-wrap {
  margin-top: 14px;
  display: flex;
  justify-content: flex-end;
}
</style>
