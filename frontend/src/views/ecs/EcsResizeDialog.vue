<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { InfoFilled, WarningFilled } from '@element-plus/icons-vue'
import {
  fetchEcsResizeFlavorsApi,
  resizeEcsApi,
  type EcsCreateResponse,
  type EcsInstance,
  type EcsResizeFlavorOption,
  type EcsResizeFlavorsResponse
} from '@/api/ecs'

const props = defineProps<{
  modelValue: boolean
  instance: EcsInstance | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'submitted', res: EcsCreateResponse): void
}>()

const loading = ref(false)
const submitting = ref(false)
const data = ref<EcsResizeFlavorsResponse | null>(null)
const selectedFlavorId = ref('')

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val)
})

const selectedOption = computed<EcsResizeFlavorOption | null>(
  () => data.value?.flavors?.find((f) => f.flavorId === selectedFlavorId.value) ?? null
)

const isLiveBss = computed(() => data.value?.pricingSource === 'HUAWEICLOUD_BSS')

async function loadResizeFlavors() {
  if (!props.instance) return
  loading.value = true
  selectedFlavorId.value = ''
  try {
    const res = await fetchEcsResizeFlavorsApi(props.instance.id)
    data.value = res
    const firstSelectable = res.flavors?.find((f) => !f.current && f.available && f.quotaAllowed)
    if (firstSelectable) {
      selectedFlavorId.value = firstSelectable.flavorId
    }
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.modelValue, props.instance?.id] as const,
  ([open, id]) => {
    if (open && id) {
      void loadResizeFlavors()
    } else if (!open) {
      selectedFlavorId.value = ''
    }
  }
)

function isOptionSelectable(row: EcsResizeFlavorOption): boolean {
  return !row.current && row.available && row.quotaAllowed
}

function handleRowClick(row: EcsResizeFlavorOption) {
  if (isOptionSelectable(row)) {
    selectedFlavorId.value = row.flavorId
  }
}

function directionLabel(row: EcsResizeFlavorOption): { text: string; type: 'warning' | 'success' | 'info' } {
  const curVcpu = data.value?.currentVcpu ?? props.instance?.vcpu ?? 1
  const curMem = data.value?.currentMemoryGb ?? props.instance?.memoryGb ?? 1
  if (row.vcpu > curVcpu || row.memoryGb > curMem) {
    return { text: '升配', type: 'warning' }
  }
  if (row.vcpu < curVcpu || row.memoryGb < curMem) {
    return { text: '降配', type: 'success' }
  }
  return { text: '同级', type: 'info' }
}

function formatPrice(val?: number | null, digits = 4): string {
  const num = Number(val ?? 0)
  return `¥${num.toFixed(digits)}`
}

function formatSignedDiff(val?: number | null, digits = 4, suffix = ''): string {
  const num = Number(val ?? 0)
  const prefix = num > 0 ? '+' : num < 0 ? '-' : ''
  return `${prefix}¥${Math.abs(num).toFixed(digits)}${suffix}`
}

function diffClass(val?: number | null): string {
  const num = Number(val ?? 0)
  if (num > 0) return 'diff-up'
  if (num < 0) return 'diff-down'
  return 'diff-flat'
}

async function handleSubmit() {
  if (!props.instance || !selectedOption.value) return
  submitting.value = true
  try {
    const res = await resizeEcsApi(props.instance.id, {
      targetFlavorId: selectedOption.value.flavorId
    })
    ElMessage.success(`已提交规格变更任务（${res.taskId}）`)
    visible.value = false
    emit('submitted', res)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="`弹性变配 - ${instance?.instanceName || ''}`"
    width="860px"
    destroy-on-close
  >
    <div v-loading="loading" class="resize-body">
      <el-alert type="info" :closable="false" class="mb-12">
        <template #title>
          <span style="display: inline-flex; align-items: center; gap: 6px">
            <el-icon><InfoFilled /></el-icon>
            弹性变配仅支持已关机（STOPPED）状态实例；变更提交后实例将进入“变配中”异步状态，失败时将自动回滚至原规格与状态。
          </span>
        </template>
      </el-alert>

      <div v-if="data" class="current-summary-card">
        <div class="summary-left">
          <div class="summary-title-row">
            <span class="summary-label">当前实例规格</span>
            <el-tag size="small" :type="isLiveBss ? 'success' : 'warning'">
              {{ data.pricingSourceLabel || (isLiveBss ? '华为云 BSS 实时询价' : '本地参考价估算') }}
            </el-tag>
          </div>
          <div class="summary-spec kd-num">
            <strong>{{ data.currentFlavorId }}</strong>
            <span class="spec-sep">·</span>
            <span>{{ data.currentVcpu }} vCPU / {{ data.currentMemoryGb }} GiB</span>
          </div>
          <div v-if="data.fallbackReason" class="summary-note warning">
            {{ data.fallbackReason }}
          </div>
          <div v-else-if="data.pricingNote" class="summary-note">
            {{ data.pricingNote }}
          </div>
        </div>
        <div class="summary-price-box">
          <div class="price-item">
            <span class="price-k">当前小时单价</span>
            <strong class="price-v kd-num">{{ formatPrice(data.currentHourlyPrice, 4) }}/时</strong>
          </div>
          <div class="price-item">
            <span class="price-k">折算月度参考</span>
            <strong class="price-v kd-num">{{ formatPrice(data.currentMonthlyPrice, 2) }}/月</strong>
          </div>
        </div>
      </div>

      <template v-if="data">
        <el-empty
          v-if="!data.flavors || data.flavors.length === 0"
          description="当前规格或可用区暂无官方支持的变配目标"
          :image-size="64"
        />

        <el-table
          v-else
          :data="data.flavors"
          border
          size="small"
          max-height="360"
          row-key="flavorId"
          @row-click="handleRowClick"
        >
          <el-table-column width="50" align="center">
            <template #default="{ row }">
              <el-radio
                v-model="selectedFlavorId"
                :value="row.flavorId"
                :disabled="!isOptionSelectable(row)"
                @click.stop
              >
                <span />
              </el-radio>
            </template>
          </el-table-column>

          <el-table-column label="目标规格" min-width="195">
            <template #default="{ row }">
              <div class="flavor-cell">
                <strong class="kd-num">{{ row.flavorId }}</strong>
                <el-tag v-if="row.current" size="small" type="info">当前规格</el-tag>
                <el-tag v-else-if="!row.available" size="small" type="danger">不可用</el-tag>
              </div>
              <div class="flavor-sub">{{ row.name }}</div>
            </template>
          </el-table-column>

          <el-table-column label="资源配置" width="145">
            <template #default="{ row }">
              <div class="resource-cell">
                <span class="kd-num">{{ row.vcpu }}C / {{ row.memoryGb }}G</span>
                <el-tag size="small" :type="directionLabel(row).type" effect="plain">
                  {{ directionLabel(row).text }}
                </el-tag>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="目标参考价" width="150">
            <template #default="{ row }">
              <div class="kd-num">{{ formatPrice(row.hourlyPrice, 4) }}/时</div>
              <div class="flavor-sub kd-num">{{ formatPrice(row.monthlyPrice, 2) }}/月</div>
            </template>
          </el-table-column>

          <el-table-column label="费用差额 (小时 / 月)" min-width="165">
            <template #default="{ row }">
              <div :class="['diff-main', 'kd-num', diffClass(row.hourlyDiff)]">
                {{ formatSignedDiff(row.hourlyDiff, 4, '/时') }}
              </div>
              <div :class="['diff-sub', 'kd-num', diffClass(row.monthlyDiff)]">
                {{ formatSignedDiff(row.monthlyDiff, 2, '/月') }}
              </div>
            </template>
          </el-table-column>

          <el-table-column label="配额校验" width="125">
            <template #default="{ row }">
              <el-tag v-if="row.current" size="small" type="info">当前占用</el-tag>
              <el-tag v-else-if="!row.available" size="small" type="danger">库存受限</el-tag>
              <el-tag v-else-if="row.quotaAllowed" size="small" type="success">配额充足</el-tag>
              <el-tooltip v-else :content="row.quotaReason || '超出用户计算配额上限'" placement="top">
                <el-tag size="small" type="danger">
                  <el-icon style="vertical-align: middle; margin-right: 2px"><WarningFilled /></el-icon>
                  配额不足
                </el-tag>
              </el-tooltip>
            </template>
          </el-table-column>
        </el-table>
      </template>

      <div v-if="selectedOption" class="selected-preview">
        <span>
          已选目标：<strong class="kd-num">{{ selectedOption.flavorId }}</strong>（{{ selectedOption.vcpu }} vCPU /
          {{ selectedOption.memoryGb }} GiB）
        </span>
        <span :class="['kd-num', 'preview-diff', diffClass(selectedOption.monthlyDiff)]">
          月度预估差额：{{ formatSignedDiff(selectedOption.monthlyDiff, 2, '/月') }}
        </span>
      </div>
    </div>

    <template #footer>
      <el-button :disabled="submitting" @click="visible = false">取消</el-button>
      <el-button
        type="primary"
        :disabled="!selectedOption"
        :loading="submitting"
        @click="handleSubmit"
      >
        确认变更规格
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.resize-body {
  min-height: 220px;
}

.mb-12 {
  margin-bottom: 12px;
}

.current-summary-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  padding: 12px 16px;
  margin-bottom: 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.summary-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.summary-label {
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
}

.summary-spec {
  font-size: 15px;
  color: var(--kd-text-primary, #242e42);
}

.spec-sep {
  margin: 0 6px;
  color: var(--kd-text-muted, #79879c);
}

.summary-note {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.summary-note.warning {
  color: #b45309;
}

.summary-price-box {
  display: flex;
  gap: 20px;
  flex-shrink: 0;
}

.price-item {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}

.price-k {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.price-v {
  font-size: 15px;
  color: var(--kd-text-primary, #242e42);
}

.flavor-cell,
.resource-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.flavor-sub {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.diff-main {
  font-weight: 600;
  font-size: 13px;
}

.diff-sub {
  font-size: 12px;
}

.diff-up {
  color: var(--kd-red, #ca2621);
}

.diff-down {
  color: var(--kd-green-dark, #43a375);
}

.diff-flat {
  color: var(--kd-text-muted, #79879c);
}

.selected-preview {
  margin-top: 12px;
  padding: 10px 14px;
  border-radius: 4px;
  background: var(--kd-blue-soft, #eaf3f9);
  border: 1px solid #c7dfef;
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: var(--kd-text-primary, #242e42);
}

.preview-diff {
  font-weight: 700;
}
</style>
