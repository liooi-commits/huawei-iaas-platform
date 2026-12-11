<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Document, Download } from '@element-plus/icons-vue'
import { fetchAuditLogsApi, type AuditLogItem } from '@/api/audit'
import { exportAuditLogsCsvApi } from '@/api/export'
import PageBanner from '@/components/PageBanner.vue'
import CloudApiLogPanel from '@/views/system/CloudApiLogPanel.vue'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const activeTab = ref<'audit' | 'cloud-api'>(
  authStore.isAdmin && route.query.tab === 'cloud-api' ? 'cloud-api' : 'audit'
)

watch(
  () => route.query.tab,
  (tab) => {
    if (authStore.isAdmin && tab === 'cloud-api') {
      activeTab.value = 'cloud-api'
    } else if (tab === 'audit') {
      activeTab.value = 'audit'
    }
  }
)

function handleTabChange(name: string | number) {
  const target = name === 'cloud-api' ? 'cloud-api' : 'audit'
  if (route.query.tab !== target) {
    void router.replace({ path: route.path, query: { ...route.query, tab: target } })
  }
}

const loading = ref(false)
const records = ref<AuditLogItem[]>([])
const total = ref(0)

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  module: '',
  status: '',
  keyword: ''
})

const drawerVisible = ref(false)
const exportingAuditCsv = ref(false)
const currentLog = ref<AuditLogItem | null>(null)

async function handleExportAuditCsv() {
  exportingAuditCsv.value = true
  try {
    await exportAuditLogsCsvApi({
      module: query.module || undefined
    })
  } finally {
    exportingAuditCsv.value = false
  }
}

async function loadData() {
  loading.value = true
  try {
    const res = await fetchAuditLogsApi({
      pageNum: query.pageNum,
      pageSize: query.pageSize,
      module: query.module || undefined,
      status: query.status || undefined,
      keyword: query.keyword || undefined
    })
    records.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  query.pageNum = 1
  loadData()
}

function handleReset() {
  query.module = ''
  query.status = ''
  query.keyword = ''
  query.pageNum = 1
  loadData()
}

function openDetail(row: AuditLogItem) {
  currentLog.value = row
  drawerVisible.value = true
}

function formatParams(raw?: string): string {
  if (!raw) return '{}'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

onMounted(() => {
  loadData()
})
</script>

<template>
  <div class="audit-log-page">
    <PageBanner
      title="操作审计日志"
      description="全链路追踪平台管理与云资源关键操作（敏感凭证参数自动脱敏）"
      :icon="Document"
    />

    <el-card shadow="never">
      <el-tabs
        v-if="authStore.isAdmin"
        v-model="activeTab"
        class="log-tabs"
        @tab-change="handleTabChange"
      >
        <el-tab-pane label="操作审计日志" name="audit" />
        <el-tab-pane label="云端调用日志" name="cloud-api" />
      </el-tabs>

      <template v-if="!authStore.isAdmin || activeTab === 'audit'">
        <el-form :inline="true" :model="query" class="filter-bar">
      <el-form-item label="模块">
        <el-select v-model="query.module" placeholder="全部模块" clearable style="width: 140px">
          <el-option label="AUTH" value="AUTH" />
          <el-option label="USER" value="USER" />
          <el-option label="QUOTA" value="QUOTA" />
          <el-option label="ECS" value="ECS" />
          <el-option label="EVS" value="EVS" />
          <el-option label="OBS" value="OBS" />
          <el-option label="NETWORK" value="NETWORK" />
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 120px">
          <el-option label="SUCCESS" value="SUCCESS" />
          <el-option label="FAIL" value="FAIL" />
        </el-select>
      </el-form-item>
      <el-form-item label="关键词">
        <el-input v-model="query.keyword" placeholder="账号/动作/路径" clearable @keyup.enter="handleSearch" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleSearch">查询</el-button>
        <el-button @click="handleReset">重置</el-button>
        <el-button
          v-if="authStore.isAdmin"
          :icon="Download"
          :loading="exportingAuditCsv"
          @click="handleExportAuditCsv"
        >
          导出 CSV
        </el-button>
      </el-form-item>
    </el-form>

    <el-table v-loading="loading" :data="records" border stripe>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="username" label="操作账号" width="110" />
      <el-table-column prop="module" label="模块" width="100" />
      <el-table-column prop="action" label="动作" min-width="140" />
      <el-table-column label="请求接口" min-width="200">
        <template #default="{ row }">
          <el-tag size="small" effect="plain" style="margin-right: 6px">{{ row.requestMethod }}</el-tag>
          <span>{{ row.requestUri }}</span>
        </template>
      </el-table-column>
      <el-table-column label="结果" width="100">
        <template #default="{ row }">
          <el-tag :type="row.status === 'SUCCESS' ? 'success' : 'danger'">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="耗时" width="90">
        <template #default="{ row }">{{ row.costMs }} ms</template>
      </el-table-column>
      <el-table-column prop="clientIp" label="客户端IP" width="130" />
      <el-table-column prop="createdAt" label="时间" min-width="170" />
      <el-table-column label="详情" width="80" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">查看</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrap">
      <el-pagination
        v-model:current-page="query.pageNum"
        v-model:page-size="query.pageSize"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        @current-change="loadData"
        @size-change="handleSearch"
      />
    </div>

    <el-drawer v-model="drawerVisible" title="审计日志详情" size="460px">
      <template v-if="currentLog">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="操作用户">{{ currentLog.username || '-' }} (ID: {{ currentLog.userId ?? '-' }})</el-descriptions-item>
          <el-descriptions-item label="模块 / 动作">{{ currentLog.module }} / {{ currentLog.action }}</el-descriptions-item>
          <el-descriptions-item label="请求方法 & 路径">{{ currentLog.requestMethod }} {{ currentLog.requestUri }}</el-descriptions-item>
          <el-descriptions-item label="状态 & 响应码">{{ currentLog.status }} ({{ currentLog.responseCode }})</el-descriptions-item>
          <el-descriptions-item label="耗时">{{ currentLog.costMs }} ms</el-descriptions-item>
          <el-descriptions-item label="客户端 IP">{{ currentLog.clientIp || '-' }}</el-descriptions-item>
          <el-descriptions-item v-if="currentLog.errorMsg" label="错误信息">
            <span style="color: #f56c6c">{{ currentLog.errorMsg }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <div class="param-title">脱敏请求参数</div>
        <pre class="param-pre">{{ formatParams(currentLog.requestParams) }}</pre>
      </template>
    </el-drawer>
      </template>

      <CloudApiLogPanel v-else-if="authStore.isAdmin && activeTab === 'cloud-api'" />
    </el-card>
  </div>
</template>

<style scoped>
.filter-bar {
  margin-bottom: 12px;
}
.pagination-wrap {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
.param-title {
  margin: 16px 0 8px;
  font-weight: 600;
  color: #303133;
}
.param-pre {
  background: #f5f7fa;
  border: 1px solid #e4e7ed;
  border-radius: 6px;
  padding: 12px;
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
