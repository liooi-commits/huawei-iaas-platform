<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { CopyDocument, Download, Refresh } from '@element-plus/icons-vue'
import { fetchCloudApiLogsApi, type CloudApiLogItem } from '@/api/system'
import { exportCloudApiLogsCsvApi } from '@/api/export'

const serviceOptions = ['IAM', 'ECS', 'IMS', 'EVS', 'VPC', 'EIP', 'OBS', 'CES', 'BSS']
const categoryOptions = [
  { value: 'OK', label: '正常 (OK)' },
  { value: 'MISSING_CREDENTIALS', label: '缺少凭证' },
  { value: 'AUTH_FAILED', label: 'AK/SK 鉴权失败' },
  { value: 'IAM_PERMISSION_DENIED', label: 'IAM 权限不足' },
  { value: 'PROJECT_REGION_MISMATCH', label: 'Project/Region 不匹配' },
  { value: 'RATE_LIMITED', label: '触发限流' },
  { value: 'API_ERROR', label: '接口异常' }
]

const loading = ref(false)
const exportingCloudApiCsv = ref(false)
const records = ref<CloudApiLogItem[]>([])
const total = ref(0)
const drawerVisible = ref(false)
const currentLog = ref<CloudApiLogItem | null>(null)

const query = reactive<{
  pageNum: number
  pageSize: number
  serviceName: string
  successFilter: '' | 'true' | 'false'
  errorCategory: string
  keyword: string
}>({
  pageNum: 1,
  pageSize: 20,
  serviceName: '',
  successFilter: '',
  errorCategory: '',
  keyword: ''
})

const filteredRecords = computed(() => {
  if (!query.errorCategory) {
    return records.value
  }
  return records.value.filter((item) => item.errorCategory === query.errorCategory)
})

async function loadData() {
  loading.value = true
  try {
    const success =
      query.successFilter === 'true'
        ? true
        : query.successFilter === 'false'
          ? false
          : undefined
    const res = await fetchCloudApiLogsApi({
      pageNum: query.pageNum,
      pageSize: query.pageSize,
      serviceName: query.serviceName || undefined,
      success,
      keyword: query.keyword.trim() || undefined
    })
    records.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  query.pageNum = 1
  void loadData()
}

function handleReset() {
  query.serviceName = ''
  query.successFilter = ''
  query.errorCategory = ''
  query.keyword = ''
  query.pageNum = 1
  void loadData()
}

function openDetail(row: CloudApiLogItem) {
  currentLog.value = row
  drawerVisible.value = true
}

async function copyRequestId(requestId?: string | null) {
  if (!requestId) return
  try {
    await navigator.clipboard.writeText(requestId)
    ElMessage.success(`已复制 X-Request-Id: ${requestId}`)
  } catch {
    ElMessage.info(`X-Request-Id: ${requestId}`)
  }
}

async function handleExportCloudApiCsv() {
  exportingCloudApiCsv.value = true
  try {
    const success =
      query.successFilter === 'true'
        ? true
        : query.successFilter === 'false'
          ? false
          : undefined
    await exportCloudApiLogsCsvApi({
      serviceName: query.serviceName || undefined,
      success
    })
  } finally {
    exportingCloudApiCsv.value = false
  }
}

onMounted(() => {
  void loadData()
})
</script>

<template>
  <div class="cloud-api-log-panel">
    <el-form :inline="true" :model="query" class="filter-bar">
      <el-form-item label="云服务">
        <el-select v-model="query.serviceName" placeholder="全部服务" clearable style="width: 120px">
          <el-option v-for="svc in serviceOptions" :key="svc" :label="svc" :value="svc" />
        </el-select>
      </el-form-item>
      <el-form-item label="结果">
        <el-select v-model="query.successFilter" placeholder="全部" clearable style="width: 105px">
          <el-option label="成功" value="true" />
          <el-option label="失败" value="false" />
        </el-select>
      </el-form-item>
      <el-form-item label="错误分类">
        <el-select v-model="query.errorCategory" placeholder="全部分类" clearable style="width: 170px">
          <el-option
            v-for="cat in categoryOptions"
            :key="cat.value"
            :label="cat.label"
            :value="cat.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="关键词">
        <el-input
          v-model="query.keyword"
          placeholder="X-Request-Id / 操作 / 错误码"
          clearable
          style="width: 210px"
          @keyup.enter="handleSearch"
        />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleSearch">查询</el-button>
        <el-button @click="handleReset">重置</el-button>
        <el-button :icon="Refresh" @click="loadData">刷新</el-button>
        <el-button :icon="Download" :loading="exportingCloudApiCsv" @click="handleExportCloudApiCsv">
          导出 CSV
        </el-button>
      </el-form-item>
    </el-form>

    <el-table v-loading="loading" :data="filteredRecords" border stripe size="small">
      <el-table-column prop="createdAt" label="调用时间" width="166">
        <template #default="{ row }">
          <span class="kd-num">{{ (row.createdAt || '').replace('T', ' ').slice(0, 19) }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="cloudMode" label="模式" width="102" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.cloudMode === 'huaweicloud' ? 'success' : 'info'" effect="plain">
            {{ row.cloudMode }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="serviceName" label="服务" width="84" align="center">
        <template #default="{ row }">
          <el-tag size="small" effect="plain">{{ row.serviceName }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="region" label="地域" width="108">
        <template #default="{ row }">
          <span class="kd-num">{{ row.region || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="operation" label="操作 (Operation)" min-width="160" show-overflow-tooltip />
      <el-table-column prop="httpStatus" label="HTTP" width="70" align="center">
        <template #default="{ row }">
          <span class="kd-num">{{ row.httpStatus ?? '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="结果" width="110" align="center">
        <template #default="{ row }">
          <div style="display: inline-flex; align-items: center; gap: 4px">
            <el-tag :type="row.success ? 'success' : 'danger'" size="small">
              {{ row.success ? '成功' : '失败' }}
            </el-tag>
            <el-tag v-if="row.retryCount > 0" size="small" type="warning" effect="plain">
              重试{{ row.retryCount }}
            </el-tag>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="耗时" width="82" align="right">
        <template #default="{ row }">
          <span class="kd-num">{{ row.latencyMs }} ms</span>
        </template>
      </el-table-column>
      <el-table-column label="X-Request-Id" min-width="190">
        <template #default="{ row }">
          <div v-if="row.requestId" class="req-id-cell">
            <span class="req-id-text kd-num" :title="row.requestId">{{ row.requestId }}</span>
            <el-button
              link
              size="small"
              type="primary"
              :icon="CopyDocument"
              title="复制 X-Request-Id"
              @click="copyRequestId(row.requestId)"
            />
          </div>
          <span v-else class="text-muted">-</span>
        </template>
      </el-table-column>
      <el-table-column prop="errorCategory" label="错误分类" width="150" show-overflow-tooltip>
        <template #default="{ row }">
          <el-tag
            v-if="row.errorCategory"
            size="small"
            :type="row.errorCategory === 'OK' ? 'success' : 'danger'"
            effect="plain"
          >
            {{ row.errorCategory }}
          </el-tag>
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column label="详情" width="70" fixed="right" align="center">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openDetail(row)">查看</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrap">
      <el-pagination
        v-model:current-page="query.pageNum"
        v-model:page-size="query.pageSize"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @current-change="loadData"
        @size-change="handleSearch"
      />
    </div>

    <el-drawer v-model="drawerVisible" title="云端 API 调用详情" size="480px">
      <template v-if="currentLog">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="日志 ID">{{ currentLog.id }}</el-descriptions-item>
          <el-descriptions-item label="服务 / 操作">
            {{ currentLog.serviceName }} · {{ currentLog.operation }}
          </el-descriptions-item>
          <el-descriptions-item label="模式 / 地域">
            {{ currentLog.cloudMode }} / {{ currentLog.region || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="触发人">{{ currentLog.triggeredBy || 'SYSTEM' }}</el-descriptions-item>
          <el-descriptions-item label="状态 / HTTP / 重试">
            {{ currentLog.success ? '成功' : '失败' }} / HTTP {{ currentLog.httpStatus ?? '-' }} / 重试
            {{ currentLog.retryCount }} 次
          </el-descriptions-item>
          <el-descriptions-item label="总耗时">{{ currentLog.latencyMs }} ms</el-descriptions-item>
          <el-descriptions-item label="X-Request-Id">
            <span class="kd-num">{{ currentLog.requestId || '-' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="错误码 / 分类">
            {{ currentLog.errorCode || '-' }} / {{ currentLog.errorCategory || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="调用时间">{{ currentLog.createdAt }}</el-descriptions-item>
        </el-descriptions>

        <div v-if="currentLog.errorMessage" class="err-box-wrap">
          <div class="err-box-title">脱敏错误信息（排查摘要）</div>
          <pre class="err-box-pre">{{ currentLog.errorMessage }}</pre>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.filter-bar {
  margin-bottom: 12px;
}

.req-id-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.req-id-text {
  font-size: 12px;
  max-width: 145px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.text-muted {
  color: var(--kd-text-muted, #79879c);
}

.pagination-wrap {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}

.err-box-wrap {
  margin-top: 16px;
}

.err-box-title {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--kd-slate-900, #242e42);
}

.err-box-pre {
  background: #fff8f8;
  border: 1px solid #f2c0be;
  border-radius: 4px;
  padding: 12px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--kd-red, #ca2621);
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
