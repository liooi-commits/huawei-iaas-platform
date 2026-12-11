<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import { Refresh } from '@element-plus/icons-vue'
import {
  fetchSecurityComplianceApi,
  type SecurityComplianceResponse,
  type SecurityComplianceRuleSummary
} from '@/api/governance'
import { useAuthStore } from '@/stores/auth'

const props = defineProps<{
  active: boolean
}>()

const router = useRouter()
const authStore = useAuthStore()

const loading = ref(false)
const report = ref<SecurityComplianceResponse | null>(null)
const severityFilter = ref<'ALL' | 'HIGH' | 'MEDIUM' | 'LOW'>('ALL')
const selectedRuleCode = ref<string>('')

const gaugeRef = ref<HTMLDivElement | null>(null)
let gaugeChart: echarts.ECharts | null = null
let resizeObserver: ResizeObserver | null = null

const gradeMeta = computed(() => {
  const grade = report.value?.grade || 'GOOD'
  switch (grade) {
    case 'EXCELLENT':
      return { label: '优秀', color: '#55bc8a', tagType: 'success' as const }
    case 'GOOD':
      return { label: '良好', color: '#329dce', tagType: 'primary' as const }
    case 'WARNING':
      return { label: '警告', color: '#f5a623', tagType: 'warning' as const }
    default:
      return { label: '高危', color: '#ca2621', tagType: 'danger' as const }
  }
})

const filteredFindings = computed(() => {
  const list = report.value?.findings || []
  return list.filter((item) => {
    if (severityFilter.value !== 'ALL' && item.severity !== severityFilter.value) {
      return false
    }
    if (selectedRuleCode.value && item.ruleCode !== selectedRuleCode.value) {
      return false
    }
    return true
  })
})

function severityLabel(severity: string): string {
  switch (severity) {
    case 'HIGH':
      return '高危'
    case 'MEDIUM':
      return '中危'
    case 'LOW':
      return '低危'
    default:
      return severity
  }
}

function severityTagType(severity: string): 'danger' | 'warning' | 'info' {
  switch (severity) {
    case 'HIGH':
      return 'danger'
    case 'MEDIUM':
      return 'warning'
    default:
      return 'info'
  }
}

function resourceTypeLabel(resourceType: string): string {
  switch (resourceType) {
    case 'SECURITY_GROUP':
      return '安全组'
    case 'OBS_BUCKET':
      return 'OBS 存储桶'
    case 'ECS':
      return '云主机 ECS'
    default:
      return resourceType
  }
}

function formatCheckedAt(value?: string): string {
  if (!value) return '--'
  return value.replace('T', ' ').replace('Z', '').slice(0, 19)
}

function handleRuleCardClick(rule: SecurityComplianceRuleSummary) {
  if (rule.passed && selectedRuleCode.value !== rule.ruleCode) {
    return
  }
  selectedRuleCode.value = selectedRuleCode.value === rule.ruleCode ? '' : rule.ruleCode
}

function renderGauge() {
  if (!gaugeRef.value || !report.value) return
  if (!gaugeChart) {
    gaugeChart = echarts.init(gaugeRef.value)
  }
  const score = report.value.score
  const meta = gradeMeta.value

  gaugeChart.setOption({
    series: [
      {
        type: 'gauge',
        startAngle: 205,
        endAngle: -25,
        min: 0,
        max: 100,
        radius: '92%',
        center: ['50%', '58%'],
        progress: {
          show: true,
          roundCap: true,
          width: 14,
          itemStyle: { color: meta.color }
        },
        axisLine: {
          roundCap: true,
          lineStyle: {
            width: 14,
            color: [[1, '#e8eef5']]
          }
        },
        pointer: {
          show: true,
          length: '55%',
          width: 5,
          itemStyle: { color: meta.color }
        },
        anchor: {
          show: true,
          showAbove: true,
          size: 10,
          itemStyle: { borderWidth: 3, borderColor: meta.color }
        },
        axisTick: { show: false },
        splitLine: { length: 8, lineStyle: { width: 2, color: '#cbd5e1' } },
        axisLabel: {
          distance: 18,
          color: '#79879c',
          fontSize: 11
        },
        title: {
          offsetCenter: [0, '36%'],
          fontSize: 13,
          fontWeight: 600,
          color: meta.color
        },
        detail: {
          valueAnimation: true,
          offsetCenter: [0, '10%'],
          fontSize: 30,
          fontWeight: 700,
          color: '#242e42',
          formatter: '{value}'
        },
        data: [
          {
            value: score,
            name: `合规评级 · ${meta.label}`
          }
        ]
      }
    ]
  })
}

const handleWindowResize = () => {
  gaugeChart?.resize()
}

function bindResizeObserver() {
  if (!gaugeRef.value) return
  if (!resizeObserver) {
    resizeObserver = new ResizeObserver(() => {
      gaugeChart?.resize()
    })
    resizeObserver.observe(gaugeRef.value)
  }
}

async function loadSecurityCheck() {
  loading.value = true
  try {
    report.value = await fetchSecurityComplianceApi()
    await nextTick()
    renderGauge()
    bindResizeObserver()
  } finally {
    loading.value = false
  }
}

watch(
  () => props.active,
  async (isActive) => {
    if (isActive && report.value) {
      await nextTick()
      renderGauge()
      gaugeChart?.resize()
    }
  }
)

onMounted(() => {
  window.addEventListener('resize', handleWindowResize)
  void loadSecurityCheck()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleWindowResize)
  resizeObserver?.disconnect()
  resizeObserver = null
  gaugeChart?.dispose()
  gaugeChart = null
})
</script>

<template>
  <div v-loading="loading" class="secops-panel">
    <div class="secops-hero-grid">
      <el-card shadow="never" class="gauge-card">
        <div class="gauge-header">
          <span class="section-title">安全合规健康度评分</span>
          <el-tag v-if="report" size="small" :type="gradeMeta.tagType">
            {{ report.grade }} · {{ gradeMeta.label }}
          </el-tag>
        </div>
        <div ref="gaugeRef" class="gauge-canvas" />
        <div class="gauge-foot">
          <span>评分规则：100 分起扣（高危 -15/项上限60 · 中危 -8/项上限30 · 低危 -3/项上限10）</span>
        </div>
      </el-card>

      <div class="kpi-panel">
        <div class="kpi-toolbar">
          <div class="meta-line">
            <span>最近体检时间：</span>
            <strong class="kd-num">{{ formatCheckedAt(report?.checkedAt) }}</strong>
          </div>
          <el-button type="primary" :icon="Refresh" :loading="loading" @click="loadSecurityCheck">
            重新体检
          </el-button>
        </div>

        <div class="kpi-cards-grid">
          <el-card shadow="never" class="kpi-card">
            <div class="kpi-label">已扫描资源数</div>
            <div class="kpi-value kd-num">{{ report?.scannedResourceCount ?? 0 }}</div>
            <div class="kpi-sub">安全组 / OBS 存储桶 / 云主机</div>
          </el-card>
          <el-card shadow="never" class="kpi-card">
            <div class="kpi-label">合规基线通过</div>
            <div class="kpi-value kd-num">
              {{ report?.passedRuleCount ?? 0 }} / {{ report?.totalRuleCount ?? 5 }}
            </div>
            <div class="kpi-sub">5 项企业安全合规基线</div>
          </el-card>
          <el-card shadow="never" class="kpi-card is-danger">
            <div class="kpi-label">高危风险项</div>
            <div class="kpi-value kd-num" style="color: #ca2621">{{ report?.highRiskCount ?? 0 }}</div>
            <div class="kpi-sub">公网暴露与匿名存储权限</div>
          </el-card>
          <el-card shadow="never" class="kpi-card is-warning">
            <div class="kpi-label">中 / 低危风险项</div>
            <div class="kpi-value kd-num" style="color: #d97706">
              {{ report?.mediumRiskCount ?? 0 }} / {{ report?.lowRiskCount ?? 0 }}
            </div>
            <div class="kpi-sub">保护开关、口令登录与长租闲置</div>
          </el-card>
        </div>
      </div>
    </div>

    <div class="rules-section">
      <div class="section-bar">
        <span class="section-title">5 项合规基线巡检明细（点击未通过基线可筛选下方风险项）</span>
        <el-button
          v-if="selectedRuleCode"
          link
          type="primary"
          @click="selectedRuleCode = ''"
        >
          清除基线筛选
        </el-button>
      </div>
      <div class="rules-grid">
        <div
          v-for="rule in report?.ruleSummaries || []"
          :key="rule.ruleCode"
          class="rule-card"
          :class="{
            'is-failed': !rule.passed,
            'is-selected': selectedRuleCode === rule.ruleCode
          }"
          @click="handleRuleCardClick(rule)"
        >
          <div class="rule-card-top">
            <el-tag size="small" :type="severityTagType(rule.severity)" effect="plain">
              {{ severityLabel(rule.severity) }}
            </el-tag>
            <el-tag size="small" :type="rule.passed ? 'success' : 'danger'">
              {{ rule.passed ? '已通过' : `存在 ${rule.affectedCount} 项风险` }}
            </el-tag>
          </div>
          <div class="rule-name">{{ rule.ruleName }}</div>
          <div class="rule-code">{{ rule.ruleCode }}</div>
        </div>
      </div>
    </div>

    <el-card shadow="never">
      <div class="table-toolbar">
        <div class="filter-left">
          <span class="section-title">安全风险发现列表 ({{ filteredFindings.length }})</span>
          <el-tag v-if="selectedRuleCode" closable size="small" @close="selectedRuleCode = ''">
            基线：{{ selectedRuleCode }}
          </el-tag>
        </div>
        <el-radio-group v-model="severityFilter" size="small">
          <el-radio-button value="ALL">全部</el-radio-button>
          <el-radio-button value="HIGH">高危</el-radio-button>
          <el-radio-button value="MEDIUM">中危</el-radio-button>
          <el-radio-button value="LOW">低危</el-radio-button>
        </el-radio-group>
      </div>

      <el-empty
        v-if="!loading && (report?.findings?.length ?? 0) === 0"
        description="当前云环境各项安全基线全部通过"
      />
      <el-empty
        v-else-if="!loading && filteredFindings.length === 0"
        description="当前筛选条件下暂无安全风险项"
      />
      <el-table v-else :data="filteredFindings" border stripe>
        <el-table-column label="风险级别" width="96" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="severityTagType(row.severity)">
              {{ severityLabel(row.severity) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="资源类型与名称" min-width="210">
          <template #default="{ row }">
            <div class="resource-head">
              <el-tag size="small" effect="plain" type="info">
                {{ resourceTypeLabel(row.resourceType) }}
              </el-tag>
              <span class="primary-text">{{ row.resourceName }}</span>
            </div>
            <div class="sub-text">资源 ID #{{ row.resourceId }}</div>
          </template>
        </el-table-column>

        <el-table-column v-if="authStore.isAdmin" label="归属用户" width="120">
          <template #default="{ row }">
            <span>{{ row.ownerUsername }}</span>
          </template>
        </el-table-column>

        <el-table-column label="问题说明" min-width="280">
          <template #default="{ row }">
            <div class="finding-title">{{ row.title }}</div>
            <div class="finding-detail">{{ row.detail }}</div>
          </template>
        </el-table-column>

        <el-table-column label="整改建议" min-width="250">
          <template #default="{ row }">
            <span class="remediation-text">{{ row.remediation }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="110" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push(row.fixRoute)">
              立即整改
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.secops-panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.secops-hero-grid {
  display: grid;
  grid-template-columns: 360px 1fr;
  gap: 16px;
}

@media (max-width: 1024px) {
  .secops-hero-grid {
    grid-template-columns: 1fr;
  }
}

.gauge-card {
  display: flex;
  flex-direction: column;
}

.gauge-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.gauge-canvas {
  width: 100%;
  height: 220px;
}

.gauge-foot {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
  text-align: center;
}

.kpi-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.kpi-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: var(--kd-bg-surface, #ffffff);
  border: 1px solid var(--kd-border, #e3e9ef);
  border-radius: 4px;
  padding: 12px 16px;
}

.meta-line {
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
}

.kpi-cards-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  flex: 1;
}

.kpi-card {
  display: flex;
  flex-direction: column;
  justify-content: center;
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

.kpi-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.rules-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.section-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.section-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.rules-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}

@media (max-width: 1200px) {
  .rules-grid {
    grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  }
}

.rule-card {
  background: var(--kd-bg-surface, #ffffff);
  border: 1px solid var(--kd-border, #e3e9ef);
  border-radius: 4px;
  padding: 12px;
  transition: border-color 0.2s, box-shadow 0.2s;
}

.rule-card.is-failed {
  cursor: pointer;
  border-color: #f3c4c2;
}

.rule-card.is-failed:hover,
.rule-card.is-selected {
  border-color: #329dce;
  box-shadow: 0 4px 10px rgba(50, 157, 206, 0.12);
}

.rule-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.rule-name {
  margin-top: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
  line-height: 1.4;
}

.rule-code {
  margin-top: 4px;
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
}

.table-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
  gap: 10px;
  flex-wrap: wrap;
}

.filter-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.resource-head {
  display: flex;
  align-items: center;
  gap: 6px;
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

.finding-title {
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.finding-detail {
  margin-top: 3px;
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
  line-height: 1.45;
}

.remediation-text {
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
  line-height: 1.5;
}
</style>
