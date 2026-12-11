<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Refresh, Search, Tickets } from '@element-plus/icons-vue'
import {
  approveQuotaRequestApi,
  fetchQuotaRequestsApi,
  rejectQuotaRequestApi,
  type QuotaRequestItem
} from '@/api/quotaRequest'
import { useAuthStore } from '@/stores/auth'
import { useQuotaRequestStore } from '@/stores/quotaRequest'
import { useRuntimeStore } from '@/stores/runtime'
import PageBanner from '@/components/PageBanner.vue'
import QuotaRequestSubmitDialog from './QuotaRequestSubmitDialog.vue'

const authStore = useAuthStore()
const quotaRequestStore = useQuotaRequestStore()
const runtimeStore = useRuntimeStore()

const loading = ref(false)
const records = ref<QuotaRequestItem[]>([])
const total = ref(0)
const submitDialogVisible = ref(false)

const query = reactive({
  page: 1,
  size: 10,
  status: '',
  keyword: ''
})

// Approval / Rejection dialog state
const reviewDialogVisible = ref(false)
const reviewMode = ref<'approve' | 'reject'>('approve')
const reviewingItem = ref<QuotaRequestItem | null>(null)
const reviewComment = ref('')
const reviewSubmitting = ref(false)

const hasPendingOwnRequest = computed(() => {
  const uid = authStore.userInfo?.id
  if (!authStore.isAdmin && quotaRequestStore.pendingCount > 0) {
    return true
  }
  return records.value.some((item) => item.userId === uid && item.status === 'PENDING')
})

async function loadList() {
  loading.value = true
  try {
    const res = await fetchQuotaRequestsApi({
      page: query.page,
      size: query.size,
      status: query.status || undefined,
      keyword: query.keyword.trim() || undefined
    })
    records.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  query.page = 1
  void loadList()
}

function handleReset() {
  query.status = ''
  query.keyword = ''
  query.page = 1
  void loadList()
}

async function handleSubmitted() {
  await Promise.all([loadList(), quotaRequestStore.refreshPendingCount()])
}

function openApproveDialog(row: QuotaRequestItem) {
  reviewingItem.value = row
  reviewMode.value = 'approve'
  reviewComment.value = ''
  reviewDialogVisible.value = true
}

function openRejectDialog(row: QuotaRequestItem) {
  reviewingItem.value = row
  reviewMode.value = 'reject'
  reviewComment.value = ''
  reviewDialogVisible.value = true
}

async function handleConfirmReview() {
  if (!reviewingItem.value) return
  const comment = reviewComment.value.trim()
  if (reviewMode.value === 'reject' && !comment) {
    ElMessage.warning('驳回申请时必须填写驳回原因')
    return
  }

  reviewSubmitting.value = true
  try {
    if (reviewMode.value === 'approve') {
      await approveQuotaRequestApi(reviewingItem.value.id, {
        reviewComment: comment || undefined
      })
      ElMessage.success(`已通过 ${reviewingItem.value.username} 的配额扩容申请`)
    } else {
      await rejectQuotaRequestApi(reviewingItem.value.id, {
        reviewComment: comment
      })
      ElMessage.success(`已驳回 ${reviewingItem.value.username} 的配额扩容申请`)
    }
    reviewDialogVisible.value = false
    await Promise.all([loadList(), quotaRequestStore.refreshPendingCount()])
  } finally {
    reviewSubmitting.value = false
  }
}

function statusTagType(status: string): 'warning' | 'success' | 'danger' | 'info' {
  if (status === 'APPROVED') return 'success'
  if (status === 'REJECTED') return 'danger'
  if (status === 'PENDING') return 'warning'
  return 'info'
}

function statusLabel(status: string): string {
  if (status === 'APPROVED') return '已通过'
  if (status === 'REJECTED') return '已驳回'
  if (status === 'PENDING') return '待审批'
  return status
}

function formatDiffTags(row: QuotaRequestItem) {
  return [
    {
      label: `ECS: ${row.currentMaxEcsCount}→${row.requestedMaxEcsCount}`,
      changed: row.requestedMaxEcsCount > row.currentMaxEcsCount
    },
    {
      label: `vCPU: ${row.currentMaxVcpu}→${row.requestedMaxVcpu}`,
      changed: row.requestedMaxVcpu > row.currentMaxVcpu
    },
    {
      label: `内存: ${row.currentMaxMemoryGb}→${row.requestedMaxMemoryGb}G`,
      changed: row.requestedMaxMemoryGb > row.currentMaxMemoryGb
    },
    {
      label: `EVS: ${row.currentMaxEvsGb}→${row.requestedMaxEvsGb}G`,
      changed: row.requestedMaxEvsGb > row.currentMaxEvsGb
    },
    {
      label: `EIP: ${row.currentMaxEipCount}→${row.requestedMaxEipCount}`,
      changed: row.requestedMaxEipCount > row.currentMaxEipCount
    }
  ]
}

onMounted(async () => {
  await Promise.all([runtimeStore.refreshRuntime(), loadList(), quotaRequestStore.refreshPendingCount()])
})
</script>

<template>
  <div class="quota-request-page">
    <PageBanner
      title="配额扩容申请与审批中心"
      :description="authStore.isAdmin ? '管理员可查看并审批全平台用户的扩容申请' : '用户可提交配额扩容工单并跟踪审批进度'"
      :icon="Tickets"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    >
      <template #extra>
        <el-button
          type="primary"
          :icon="Plus"
          :disabled="hasPendingOwnRequest"
          @click="submitDialogVisible = true"
        >
          提交扩容申请
        </el-button>
      </template>
    </PageBanner>

    <el-card shadow="never">

      <el-alert
        v-if="hasPendingOwnRequest"
        title="您当前已有待审批（PENDING）的配额扩容申请，待管理员处理完成前暂不能重复提交。"
        type="info"
        show-icon
        :closable="false"
        style="margin-bottom: 14px"
      />

      <div class="filter-toolbar">
        <div class="filter-left">
          <el-select
            v-model="query.status"
            placeholder="申请状态"
            clearable
            style="width: 150px"
            @change="handleSearch"
          >
            <el-option label="全部状态" value="" />
            <el-option label="待审批 (PENDING)" value="PENDING" />
            <el-option label="已通过 (APPROVED)" value="APPROVED" />
            <el-option label="已驳回 (REJECTED)" value="REJECTED" />
          </el-select>

          <el-input
            v-model="query.keyword"
            placeholder="搜索用户名或申请理由"
            clearable
            style="width: 240px"
            @keyup.enter="handleSearch"
          />

          <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
          <el-button @click="handleReset">重置</el-button>
        </div>

        <el-button :icon="Refresh" @click="loadList">刷新</el-button>
      </div>

      <el-table v-loading="loading" :data="records" border stripe>
        <el-table-column prop="id" label="工单ID" width="80" align="center" />

        <el-table-column v-if="authStore.isAdmin" label="申请人" width="140">
          <template #default="{ row }">
            <div class="primary-text">{{ row.nickname || row.username }}</div>
            <div class="sub-text">@{{ row.username }}</div>
          </template>
        </el-table-column>

        <el-table-column label="配额调整详情 (当前 → 申请)" min-width="320">
          <template #default="{ row }">
            <div class="diff-tags">
              <el-tag
                v-for="item in formatDiffTags(row)"
                :key="item.label"
                size="small"
                :type="item.changed ? 'primary' : 'info'"
                :effect="item.changed ? 'light' : 'plain'"
              >
                {{ item.label }}
              </el-tag>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="reason" label="申请理由" min-width="200" show-overflow-tooltip />

        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" size="small">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="审批反馈" min-width="200">
          <template #default="{ row }">
            <template v-if="row.reviewerUsername">
              <div class="primary-text">{{ row.reviewerUsername }}</div>
              <div class="sub-text">{{ row.reviewComment || '无备注' }}</div>
              <div v-if="row.reviewedAt" class="sub-text">{{ row.reviewedAt }}</div>
            </template>
            <span v-else class="sub-text">-</span>
          </template>
        </el-table-column>

        <el-table-column prop="createdAt" label="提交时间" width="165" />

        <el-table-column v-if="authStore.isAdmin" label="审批操作" width="140" fixed="right" align="center">
          <template #default="{ row }">
            <template v-if="row.status === 'PENDING'">
              <el-button link type="success" @click="openApproveDialog(row)">通过</el-button>
              <el-button link type="danger" @click="openRejectDialog(row)">驳回</el-button>
            </template>
            <span v-else class="sub-text">已处理</span>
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
          @current-change="loadList"
          @size-change="handleSearch"
        />
      </div>
    </el-card>

    <QuotaRequestSubmitDialog v-model="submitDialogVisible" @submitted="handleSubmitted" />

    <el-dialog
      v-model="reviewDialogVisible"
      :title="reviewMode === 'approve' ? '通过配额扩容申请' : '驳回配额扩容申请'"
      width="460px"
    >
      <div v-if="reviewingItem" class="review-summary">
        <div>申请人：<strong>{{ reviewingItem.nickname || reviewingItem.username }}</strong></div>
        <div style="margin-top: 6px">申请理由：{{ reviewingItem.reason }}</div>
      </div>

      <el-form label-width="90px" style="margin-top: 14px">
        <el-form-item :label="reviewMode === 'approve' ? '审批意见' : '驳回原因'" :required="reviewMode === 'reject'">
          <el-input
            v-model="reviewComment"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="reviewMode === 'approve' ? '选填，例如：同意扩容用于集群部署' : '必填，请填写明确的驳回理由'"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="reviewDialogVisible = false">取消</el-button>
        <el-button
          :type="reviewMode === 'approve' ? 'success' : 'danger'"
          :loading="reviewSubmitting"
          @click="handleConfirmReview"
        >
          {{ reviewMode === 'approve' ? '确认通过并生效' : '确认驳回' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.quota-request-page {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.header-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
  margin-right: 12px;
}

.page-sub {
  font-size: 12px;
  color: #909399;
}

.filter-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 14px;
}

.filter-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.diff-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.primary-text {
  font-weight: 500;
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

.review-summary {
  background: #f5f7fa;
  padding: 10px 14px;
  border-radius: 6px;
  font-size: 13px;
  color: #303133;
}
</style>
