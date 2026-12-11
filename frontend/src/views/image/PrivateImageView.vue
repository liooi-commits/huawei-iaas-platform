<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CopyDocument, Monitor, Picture, Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  deletePrivateImageApi,
  fetchPrivateImagesApi,
  type PrivateImageItem
} from '@/api/image'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeStore } from '@/stores/runtime'
import DangerConfirmDialog from '@/components/DangerConfirmDialog.vue'
import PageBanner from '@/components/PageBanner.vue'

const router = useRouter()
const authStore = useAuthStore()
const runtimeStore = useRuntimeStore()

const loading = ref(false)
const images = ref<PrivateImageItem[]>([])
const keyword = ref('')
const statusFilter = ref<'ALL' | 'ACTIVE' | 'CREATING' | 'SAVING' | 'ERROR'>('ALL')

const deleteDialogVisible = ref(false)
const deletingImage = ref<PrivateImageItem | null>(null)
const deleteLoading = ref(false)

let pollTimer: ReturnType<typeof setInterval> | null = null

const filteredImages = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return images.value.filter((item) => {
    if (statusFilter.value !== 'ALL' && item.status !== statusFilter.value) {
      return false
    }
    if (!kw) return true
    return (
      item.name.toLowerCase().includes(kw) ||
      item.cloudImageId.toLowerCase().includes(kw) ||
      (item.sourceEcsName || '').toLowerCase().includes(kw) ||
      (item.description || '').toLowerCase().includes(kw)
    )
  })
})

function hasInProgressImage(list: PrivateImageItem[]): boolean {
  return list.some((item) => item.status === 'CREATING' || item.status === 'SAVING')
}

function stopPollTimer() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function syncPollTimer() {
  if (hasInProgressImage(images.value)) {
    if (!pollTimer) {
      pollTimer = setInterval(() => {
        void loadImages(true)
      }, 3000)
    }
  } else {
    stopPollTimer()
  }
}

async function loadImages(silent = false) {
  if (!silent) {
    loading.value = true
  }
  try {
    images.value = await fetchPrivateImagesApi()
    syncPollTimer()
  } finally {
    if (!silent) {
      loading.value = false
    }
  }
}

function statusLabel(status: string): string {
  switch (status) {
    case 'ACTIVE':
      return '可用'
    case 'CREATING':
      return '制作中'
    case 'SAVING':
      return '保存中'
    case 'ERROR':
      return '异常'
    default:
      return status
  }
}

function statusTagType(status: string): 'success' | 'warning' | 'danger' | 'info' {
  switch (status) {
    case 'ACTIVE':
      return 'success'
    case 'CREATING':
    case 'SAVING':
      return 'warning'
    case 'ERROR':
      return 'danger'
    default:
      return 'info'
  }
}

function formatSizeMb(sizeMb?: number | null): string {
  if (!sizeMb || sizeMb <= 0) return '--'
  if (sizeMb >= 1024) {
    return `${(sizeMb / 1024).toFixed(1)} GiB`
  }
  return `${sizeMb} MiB`
}

function formatDateTime(value?: string): string {
  if (!value) return '--'
  return value.replace('T', ' ').slice(0, 19)
}

async function copyText(text: string, label: string) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`已复制${label}`)
  } catch {
    ElMessage.info(`请手动复制${label}`)
  }
}

function handleCloneCreate(row: PrivateImageItem) {
  if (row.status !== 'ACTIVE') {
    ElMessage.warning('仅可用 (ACTIVE) 状态的私有镜像支持克隆建机')
    return
  }
  void router.push({
    path: '/ecs',
    query: { createFromPrivateImageId: String(row.id) }
  })
}

function openDeleteGuard(row: PrivateImageItem) {
  if (row.status === 'CREATING' || row.status === 'SAVING') {
    ElMessage.warning('正在制作或保存中的私有镜像暂不可删除')
    return
  }
  deletingImage.value = row
  deleteDialogVisible.value = true
}

async function confirmDeleteImage() {
  const row = deletingImage.value
  if (!row) return
  deleteLoading.value = true
  try {
    await deletePrivateImageApi(row.id)
    ElMessage.success(`已删除私有镜像「${row.name}」`)
    deleteDialogVisible.value = false
    deletingImage.value = null
    await loadImages()
  } finally {
    deleteLoading.value = false
  }
}

onMounted(() => {
  void runtimeStore.refreshRuntime()
  void loadImages()
})

onUnmounted(() => {
  stopPollTimer()
})
</script>

<template>
  <div class="private-image-console">
    <PageBanner
      title="私有镜像管理 (IMS)"
      description="从已关机云主机生成系统盘私有镜像，支持按镜像最小系统盘基线一键克隆创建新弹性云主机"
      :icon="Picture"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    >
      <template #extra>
        <el-button :icon="Refresh" @click="loadImages(false)">刷新列表</el-button>
        <el-button type="primary" :icon="Monitor" @click="router.push('/ecs')">前往云主机制作</el-button>
      </template>
    </PageBanner>

    <el-card shadow="never">
      <div class="toolbar">
        <div class="filter-group">
          <el-input
            v-model="keyword"
            placeholder="搜索镜像名称、云端 ID、源实例或描述"
            clearable
            style="width: 280px"
            :prefix-icon="Search"
          />
          <el-select v-model="statusFilter" style="width: 140px">
            <el-option label="全部状态" value="ALL" />
            <el-option label="可用 (ACTIVE)" value="ACTIVE" />
            <el-option label="制作中" value="CREATING" />
            <el-option label="保存中" value="SAVING" />
            <el-option label="异常" value="ERROR" />
          </el-select>
        </div>
        <span class="summary-count">共 {{ filteredImages.length }} 个私有镜像</span>
      </div>

      <el-table v-loading="loading" :data="filteredImages" border stripe>
        <el-table-column label="镜像名称 / 云端 ID" min-width="230">
          <template #default="{ row }">
            <div class="name-cell">
              <el-icon color="#329dce"><Picture /></el-icon>
              <span class="primary-text">{{ row.name }}</span>
            </div>
            <div class="sub-id-row">
              <code class="mono-text">{{ row.cloudImageId }}</code>
              <el-button
                link
                size="small"
                type="primary"
                :icon="CopyDocument"
                @click="copyText(row.cloudImageId, '镜像 ID')"
              />
            </div>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="110" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="statusTagType(row.status)">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="来源云主机" min-width="150">
          <template #default="{ row }">
            <span v-if="row.sourceEcsName">{{ row.sourceEcsName }}</span>
            <span v-else-if="row.sourceEcsId" class="muted">ECS #{{ row.sourceEcsId }}</span>
            <span v-else class="muted">--</span>
          </template>
        </el-table-column>

        <el-table-column label="操作系统" width="110" align="center">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" type="info">{{ row.osType || 'Linux' }}</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="最小系统盘" width="115" align="right">
          <template #default="{ row }">
            <span class="kd-num">{{ row.minDiskGb }} GiB</span>
          </template>
        </el-table-column>

        <el-table-column label="镜像容量" width="110" align="right">
          <template #default="{ row }">
            <span class="kd-num">{{ formatSizeMb(row.sizeMb) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="描述" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.description">{{ row.description }}</span>
            <span v-else class="muted">--</span>
          </template>
        </el-table-column>

        <el-table-column v-if="authStore.isAdmin" label="归属用户" width="120">
          <template #default="{ row }">
            <span>{{ row.ownerUsername || `#${row.userId}` }}</span>
          </template>
        </el-table-column>

        <el-table-column label="创建时间" width="165">
          <template #default="{ row }">
            <span class="kd-num">{{ formatDateTime(row.createdAt) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="170" fixed="right">
          <template #default="{ row }">
            <el-tooltip
              :disabled="row.status === 'ACTIVE'"
              content="仅可用 (ACTIVE) 状态的私有镜像支持克隆建机"
              placement="top"
            >
              <span>
                <el-button
                  link
                  type="primary"
                  :icon="Plus"
                  :disabled="row.status !== 'ACTIVE'"
                  @click="handleCloneCreate(row)"
                >
                  克隆建机
                </el-button>
              </span>
            </el-tooltip>
            <el-tooltip
              :disabled="row.status !== 'CREATING' && row.status !== 'SAVING'"
              content="制作中的镜像暂不可删除"
              placement="top"
            >
              <span style="margin-left: 10px">
                <el-button
                  link
                  type="danger"
                  :disabled="row.status === 'CREATING' || row.status === 'SAVING'"
                  @click="openDeleteGuard(row)"
                >
                  删除
                </el-button>
              </span>
            </el-tooltip>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <DangerConfirmDialog
      v-model="deleteDialogVisible"
      resource-type="私有镜像"
      :resource-name="deletingImage?.name || ''"
      warning-text="删除私有镜像将同时移除云端及本地镜像记录；若有正在基于此镜像创建或重装的云主机将拒绝删除。"
      :loading="deleteLoading"
      @confirm="confirmDeleteImage"
    />
  </div>
</template>

<style scoped>
.private-image-console {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
  gap: 12px;
  flex-wrap: wrap;
}

.filter-group {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.summary-count {
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
}

.name-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.primary-text {
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.sub-id-row {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 2px;
}

.mono-text {
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
}

.muted {
  color: var(--kd-text-muted, #79879c);
}
</style>
