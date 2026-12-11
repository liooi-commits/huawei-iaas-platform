<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ScaleToOriginal } from '@element-plus/icons-vue'
import { fetchQuotasApi, updateQuotaApi, type QuotaUsage } from '@/api/quota'
import PageBanner from '@/components/PageBanner.vue'

const loading = ref(false)
const records = ref<QuotaUsage[]>([])
const total = ref(0)

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  keyword: ''
})

const dialogVisible = ref(false)
const editingUser = ref<QuotaUsage | null>(null)
const form = reactive({
  maxEcsCount: 3,
  maxVcpu: 8,
  maxMemoryGb: 16,
  maxEvsCount: 5,
  maxEvsGb: 200,
  maxObsBuckets: 3,
  maxEipCount: 2,
  defaultAutoShutdownHour: 2
})

async function loadData() {
  loading.value = true
  try {
    const res = await fetchQuotasApi({
      pageNum: query.pageNum,
      pageSize: query.pageSize,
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

function openEdit(row: QuotaUsage) {
  editingUser.value = row
  form.maxEcsCount = row.maxEcsCount
  form.maxVcpu = row.maxVcpu
  form.maxMemoryGb = row.maxMemoryGb
  form.maxEvsCount = row.maxEvsCount
  form.maxEvsGb = row.maxEvsGb
  form.maxObsBuckets = row.maxObsBuckets
  form.maxEipCount = row.maxEipCount
  form.defaultAutoShutdownHour = row.defaultAutoShutdownHour
  dialogVisible.value = true
}

async function handleSave() {
  if (!editingUser.value) return
  await updateQuotaApi(editingUser.value.userId, { ...form })
  ElMessage.success('配额更新成功')
  dialogVisible.value = false
  await loadData()
}

onMounted(() => {
  loadData()
})
</script>

<template>
  <div class="quota-manage-page">
    <PageBanner
      title="用户配额与防超支策略管理"
      description="按用户账号配置 ECS、vCPU、内存、EVS、OBS 与 EIP 上限及默认夜间自动关机整点"
      :icon="ScaleToOriginal"
    />

    <el-card shadow="never">

    <el-form :inline="true" :model="query" class="filter-bar">
      <el-form-item label="用户">
        <el-input v-model="query.keyword" placeholder="用户名/昵称" clearable @keyup.enter="handleSearch" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleSearch">查询</el-button>
        <el-button @click="query.keyword = ''; handleSearch()">重置</el-button>
      </el-form-item>
    </el-form>

    <el-table v-loading="loading" :data="records" border stripe>
      <el-table-column prop="userId" label="用户ID" width="80" />
      <el-table-column prop="username" label="用户名" min-width="110" />
      <el-table-column prop="nickname" label="昵称" min-width="110" />
      <el-table-column label="ECS (已用/上限)" width="140">
        <template #default="{ row }">{{ row.usedEcsCount }} / {{ row.maxEcsCount }}</template>
      </el-table-column>
      <el-table-column label="vCPU (已用/上限)" width="140">
        <template #default="{ row }">{{ row.usedVcpu }} / {{ row.maxVcpu }}</template>
      </el-table-column>
      <el-table-column label="内存 GB (已用/上限)" width="160">
        <template #default="{ row }">{{ row.usedMemoryGb }} / {{ row.maxMemoryGb }}</template>
      </el-table-column>
      <el-table-column label="EVS GB (已用/上限)" width="160">
        <template #default="{ row }">{{ row.usedEvsGb }} / {{ row.maxEvsGb }}</template>
      </el-table-column>
      <el-table-column label="EIP (已用/上限)" width="140">
        <template #default="{ row }">{{ row.usedEipCount }} / {{ row.maxEipCount }}</template>
      </el-table-column>
      <el-table-column label="默认自动关机(小时)" width="150">
        <template #default="{ row }">
          <el-tag :type="row.defaultAutoShutdownHour > 0 ? 'success' : 'info'">
            {{ row.defaultAutoShutdownHour > 0 ? `${row.defaultAutoShutdownHour} 小时` : '不自动关机' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="110" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">调整配额</el-button>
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

    <el-dialog v-model="dialogVisible" :title="`调整配额 - ${editingUser?.username}`" width="520px">
      <el-form :model="form" label-width="150px">
        <el-form-item label="最大 ECS 数量">
          <el-input-number v-model="form.maxEcsCount" :min="editingUser?.usedEcsCount ?? 0" :max="200" />
        </el-form-item>
        <el-form-item label="最大 vCPU 核数">
          <el-input-number v-model="form.maxVcpu" :min="editingUser?.usedVcpu ?? 0" :max="1024" />
        </el-form-item>
        <el-form-item label="最大内存 (GB)">
          <el-input-number v-model="form.maxMemoryGb" :min="editingUser?.usedMemoryGb ?? 0" :max="4096" />
        </el-form-item>
        <el-form-item label="最大 EVS 数量">
          <el-input-number v-model="form.maxEvsCount" :min="editingUser?.usedEvsCount ?? 0" :max="200" />
        </el-form-item>
        <el-form-item label="最大 EVS 容量 (GB)">
          <el-input-number v-model="form.maxEvsGb" :min="editingUser?.usedEvsGb ?? 0" :max="20000" :step="10" />
        </el-form-item>
        <el-form-item label="最大 OBS 桶数量">
          <el-input-number v-model="form.maxObsBuckets" :min="editingUser?.usedObsBuckets ?? 0" :max="100" />
        </el-form-item>
        <el-form-item label="最大 EIP 数量">
          <el-input-number v-model="form.maxEipCount" :min="editingUser?.usedEipCount ?? 0" :max="100" />
        </el-form-item>
        <el-form-item label="默认自动关机 (小时)">
          <el-input-number v-model="form.defaultAutoShutdownHour" :min="0" :max="168" />
          <span class="hint-text">0 表示不自动关机</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleSave">保存配额</el-button>
      </template>
    </el-dialog>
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
.hint-text {
  margin-left: 10px;
  font-size: 12px;
  color: #909399;
}
</style>
