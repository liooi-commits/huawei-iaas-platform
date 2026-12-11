<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import {
  fetchFinOpsWasteScanApi,
  type FinOpsWasteCategorySummary,
  type FinOpsWasteScanResponse
} from '@/api/governance'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const authStore = useAuthStore()

const loading = ref(false)
const idleDays = ref(7)
const snapshotIdleDays = ref(30)
const scan = ref<FinOpsWasteScanResponse | null>(null)
const selectedCategory = ref('')

const idleDayOptions = [
  { value: 0, label: '0 天（即时扫描）' },
  { value: 7, label: '7 天' },
  { value: 15, label: '15 天' },
  { value: 30, label: '30 天' }
]

const snapshotIdleDayOptions = [
  { value: 0, label: '0 天（即时扫描）' },
  { value: 15, label: '15 天' },
  { value: 30, label: '30 天' },
  { value: 90, label: '90 天' }
]

const filteredItems = computed(() => {
  const list = scan.value?.items || []
  if (!selectedCategory.value) return list
  return list.filter((item) => item.category === selectedCategory.value)
})

function formatMoney(val?: number | null): string {
  return Number(val ?? 0).toFixed(2)
}

function formatScannedAt(value?: string): string {
  if (!value) return '--'
  return value.replace('T', ' ').replace('Z', '').slice(0, 19)
}

function handleCategoryClick(cat: FinOpsWasteCategorySummary) {
  if (cat.count === 0 && selectedCategory.value !== cat.category) {
    return
  }
  selectedCategory.value = selectedCategory.value === cat.category ? '' : cat.category
}

async function loadWasteScan() {
  loading.value = true
  try {
    scan.value = await fetchFinOpsWasteScanApi({
      idleDays: idleDays.value,
      snapshotIdleDays: snapshotIdleDays.value
    })
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadWasteScan()
})
</script>

<template>
  <div v-loading="loading" class="finops-panel">
    <el-card shadow="never">
      <div class="finops-toolbar">
        <div class="threshold-controls">
          <div class="control-item">
            <span class="control-label">资源闲置阈值</span>
            <el-select v-model="idleDays" style="width: 170px" @change="loadWasteScan">
              <el-option
                v-for="opt in idleDayOptions"
                :key="opt.value"
                :label="opt.label"
                :value="opt.value"
              />
            </el-select>
          </div>
          <div class="control-item">
            <span class="control-label">快照留存阈值</span>
            <el-select v-model="snapshotIdleDays" style="width: 170px" @change="loadWasteScan">
              <el-option
                v-for="opt in snapshotIdleDayOptions"
                :key="opt.value"
                :label="opt.label"
                :value="opt.value"
              />
            </el-select>
          </div>
          <el-button type="primary" :icon="Refresh" :loading="loading" @click="loadWasteScan">
            重新扫描
          </el-button>
        </div>

        <div class="toolbar-meta">
          <el-tag
            size="small"
            :type="scan?.pricingSource === 'HUAWEICLOUD_BSS' ? 'success' : 'info'"
          >
            {{ scan?.pricingSourceLabel || '本地参考价估算' }}
          </el-tag>
          <span class="meta-time">扫描时间：{{ formatScannedAt(scan?.scannedAt) }}</span>
        </div>
      </div>
    </el-card>

    <div class="kpi-grid">
      <el-card shadow="never" class="kpi-card">
        <div class="kpi-label">检出闲置资源</div>
        <div class="kpi-value kd-num">{{ scan?.totalWasteCount ?? 0 }}</div>
        <div class="kpi-sub">跨 EVS / EIP / 关机 ECS / 快照</div>
      </el-card>
      <el-card shadow="never" class="kpi-card">
        <div class="kpi-label">预计每月浪费</div>
        <div class="kpi-value kd-num" style="color: #ca2621">
          ¥{{ formatMoney(scan?.totalMonthlyWaste) }}
        </div>
        <div class="kpi-sub">按 720 小时/月持续闲置推算</div>
      </el-card>
      <el-card shadow="never" class="kpi-card">
        <div class="kpi-label">预计每年可省</div>
        <div class="kpi-value kd-num" style="color: #43a375">
          ¥{{ formatMoney(scan?.totalAnnualWaste) }}
        </div>
        <div class="kpi-sub">按月度浪费 × 12 个月测算</div>
      </el-card>
      <el-card shadow="never" class="kpi-card">
        <div class="kpi-label">币种与计价来源</div>
        <div class="kpi-value-sm">{{ scan?.currency || 'CNY' }}</div>
        <div class="kpi-sub">{{ scan?.pricingSourceLabel || '本地参考价估算' }}</div>
      </el-card>
    </div>

    <div class="category-section">
      <div class="section-bar">
        <span class="section-title">4 类闲置资源拆解（点击存在浪费的分类可筛选下方明细）</span>
        <el-button
          v-if="selectedCategory"
          link
          type="primary"
          @click="selectedCategory = ''"
        >
          查看全部分类
        </el-button>
      </div>
      <div class="category-grid">
        <div
          v-for="cat in scan?.categorySummaries || []"
          :key="cat.category"
          class="cat-card"
          :class="{
            'has-waste': cat.count > 0,
            'is-selected': selectedCategory === cat.category
          }"
          @click="handleCategoryClick(cat)"
        >
          <div class="cat-top">
            <span class="cat-label">{{ cat.categoryLabel }}</span>
            <el-tag size="small" :type="cat.count > 0 ? 'warning' : 'info'" effect="plain">
              {{ cat.count }} 项
            </el-tag>
          </div>
          <div class="cat-money kd-num">¥{{ formatMoney(cat.monthlyWaste) }} <small>/ 月</small></div>
        </div>
      </div>
    </div>

    <el-card shadow="never">
      <div class="table-header">
        <span class="section-title">闲置浪费治理清单 ({{ filteredItems.length }})</span>
        <el-tag v-if="selectedCategory" closable size="small" @close="selectedCategory = ''">
          分类筛选：{{ selectedCategory }}
        </el-tag>
      </div>

      <el-empty
        v-if="!loading && (scan?.items?.length ?? 0) === 0"
        description="当前阈值下未发现闲置资源浪费，可尝试调整闲置天数阈值重新扫描"
      />
      <el-table v-else :data="filteredItems" border stripe>
        <el-table-column label="闲置类别" width="155">
          <template #default="{ row }">
            <el-tag size="small" type="warning" effect="plain">{{ row.categoryLabel }}</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="资源名称与规格" min-width="220">
          <template #default="{ row }">
            <div class="primary-text">{{ row.resourceName }}</div>
            <div class="sub-text">{{ row.specSummary }} · ID #{{ row.resourceId }}</div>
          </template>
        </el-table-column>

        <el-table-column label="已闲置天数" width="115" align="right">
          <template #default="{ row }">
            <span class="kd-num">{{ row.idleDaysActual }} 天</span>
          </template>
        </el-table-column>

        <el-table-column v-if="authStore.isAdmin" label="归属用户" width="120">
          <template #default="{ row }">
            <span>{{ row.ownerUsername }}</span>
          </template>
        </el-table-column>

        <el-table-column label="预计月浪费" width="135" align="right">
          <template #default="{ row }">
            <span class="waste-num kd-num">¥{{ formatMoney(row.estimatedMonthlyWaste) }}/月</span>
          </template>
        </el-table-column>

        <el-table-column label="优化建议" min-width="270">
          <template #default="{ row }">
            <span class="suggestion-text">{{ row.suggestion }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="110" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push(row.fixRoute)">
              前往治理
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.finops-panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.finops-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
}

.threshold-controls {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.control-item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.control-label {
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
}

.toolbar-meta {
  display: flex;
  align-items: center;
  gap: 10px;
}

.meta-time {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

@media (max-width: 1100px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.kpi-label {
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
}

.kpi-value {
  margin-top: 6px;
  font-size: 26px;
  font-weight: 700;
  color: var(--kd-text-primary, #242e42);
}

.kpi-value-sm {
  margin-top: 8px;
  font-size: 20px;
  font-weight: 700;
  color: var(--kd-text-primary, #242e42);
}

.kpi-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.category-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.section-bar,
.table-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 4px;
}

.table-header {
  margin-bottom: 12px;
}

.section-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.category-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

@media (max-width: 1100px) {
  .category-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.cat-card {
  background: var(--kd-bg-surface, #ffffff);
  border: 1px solid var(--kd-border, #e3e9ef);
  border-radius: 4px;
  padding: 14px 16px;
  transition: border-color 0.2s, box-shadow 0.2s;
}

.cat-card.has-waste {
  cursor: pointer;
}

.cat-card.has-waste:hover,
.cat-card.is-selected {
  border-color: #329dce;
  box-shadow: 0 4px 10px rgba(50, 157, 206, 0.12);
}

.cat-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.cat-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.cat-money {
  margin-top: 10px;
  font-size: 20px;
  font-weight: 700;
  color: var(--kd-text-primary, #242e42);
}

.cat-money small {
  font-size: 12px;
  font-weight: 400;
  color: var(--kd-text-muted, #79879c);
}

.primary-text {
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.sub-text {
  margin-top: 3px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.waste-num {
  font-weight: 700;
  color: #ca2621;
}

.suggestion-text {
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
  line-height: 1.45;
}
</style>
