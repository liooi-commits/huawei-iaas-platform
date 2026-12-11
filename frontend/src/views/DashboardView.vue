<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import { ElMessage } from 'element-plus'
import {
  Connection,
  DataLine,
  Document,
  FolderOpened,
  Key,
  Monitor,
  Odometer,
  Plus,
  Share
} from '@element-plus/icons-vue'
import PageBanner from '@/components/PageBanner.vue'
import CloudSyncDialog from '@/views/system/CloudSyncDialog.vue'
import { useAuthStore } from '@/stores/auth'
import { useAlertStore } from '@/stores/alert'
import { useRuntimeStore } from '@/stores/runtime'
import { fetchMyQuotaApi, type QuotaUsage } from '@/api/quota'
import { fetchEcsListApi } from '@/api/ecs'
import { fetchEvsListApi } from '@/api/storage'
import { fetchEipsApi } from '@/api/network'
import { fetchAlertRecordsApi, type AlertRecordItem } from '@/api/monitor'
import {
  fetchAccountBalanceApi,
  fetchCostOverviewApi,
  type CloudAccountBalanceResponse,
  type CostOverviewResponse
} from '@/api/analytics'
import { checkCloudConnectivityApi, type CloudConnectivityResult } from '@/api/system'

const router = useRouter()
const authStore = useAuthStore()
const alertStore = useAlertStore()
const runtimeStore = useRuntimeStore()

const loading = ref(false)
const quota = ref<QuotaUsage | null>(authStore.userInfo?.quota ?? null)
const ecsTotalCount = ref(0)
const ecsRunningCount = ref(0)
const evsTotalCount = ref(0)
const eipTotalCount = ref(0)
const recentAlerts = ref<AlertRecordItem[]>([])
const costOverview = ref<CostOverviewResponse | null>(null)
const accountBalance = ref<CloudAccountBalanceResponse | null>(null)
const connectivityLoading = ref(false)
const connectivityResult = ref<CloudConnectivityResult | null>(null)
const cloudSyncVisible = ref(false)

const chartContainerRef = ref<HTMLDivElement | null>(null)
let costChart: echarts.ECharts | null = null
let chartResizeObserver: ResizeObserver | null = null

async function handleCheckConnectivity() {
  connectivityLoading.value = true
  try {
    const res = await checkCloudConnectivityApi()
    connectivityResult.value = res
    if (res.region) {
      runtimeStore.setRegion(res.region)
    }
    if (res.overallStatus === 'UP' || res.overallStatus === 'HEALTHY') {
      ElMessage.success('华为云 7 服务只读连通性自检全部通过')
    } else {
      ElMessage.warning('已完成连通性自检，部分或全部云服务存在诊断告警，请查看修复建议')
    }
  } finally {
    connectivityLoading.value = false
  }
}

function projectIdSourceLabel(source?: string): string {
  if (source === 'CONFIGURED') return '环境变量指定'
  if (source === 'IAM_AUTO_DISCOVERED') return 'IAM 自动发现'
  return '未解析'
}

function balanceStatusMeta(status?: string): { label: string; badgeClass: string; dotClass: string } {
  if (status === 'AVAILABLE') {
    return { label: '现金余额可用', badgeClass: 'badge-emerald', dotClass: 'kd-dot-running' }
  }
  if (status === 'PERMISSION_DENIED') {
    return { label: '缺少 BSS 权限', badgeClass: 'badge-danger', dotClass: 'kd-dot-danger' }
  }
  if (status === 'MOCK_MODE') {
    return { label: '沙箱模拟', badgeClass: 'badge-amber', dotClass: 'kd-dot-amber' }
  }
  return { label: '暂不可用', badgeClass: 'badge-slate', dotClass: 'kd-dot-muted' }
}

function formatBalanceAmount(bal: CloudAccountBalanceResponse | null): string {
  if (!bal || bal.status !== 'AVAILABLE' || bal.availableAmount === null || bal.availableAmount === undefined) {
    return '--'
  }
  const symbol = !bal.currency || bal.currency === 'CNY' ? '¥' : `${bal.currency} `
  return `${symbol}${Number(bal.availableAmount).toFixed(2)}`
}

function calcPercent(used: number, max: number): number {
  if (!max || max <= 0) return 0
  return Math.min(100, Math.round((used / max) * 100))
}

function quotaBarColor(pct: number): string {
  if (pct >= 90) return '#ca2621'
  if (pct >= 70) return '#f5a623'
  return '#55bc8a'
}

const quotaItems = computed(() => {
  const q = quota.value
  if (!q) return []
  return [
    { label: 'ECS 实例数', used: q.usedEcsCount, max: q.maxEcsCount, unit: '台' },
    { label: 'vCPU 核数', used: q.usedVcpu, max: q.maxVcpu, unit: '核' },
    { label: '内存容量', used: q.usedMemoryGb, max: q.maxMemoryGb, unit: 'GB' },
    { label: 'EVS 云硬盘', used: q.usedEvsGb, max: q.maxEvsGb, unit: 'GB' },
    { label: '弹性公网 IP', used: q.usedEipCount, max: q.maxEipCount, unit: '个' }
  ]
})

const quickLinks = [
  { title: '云主机 ECS', path: '/ecs', icon: Monitor },
  { title: 'SSH 密钥对', path: '/keypairs', icon: Key },
  { title: '云存储 EVS/OBS', path: '/storage', icon: FolderOpened },
  { title: '云网络 VPC/EIP', path: '/network', icon: Connection },
  { title: '监控与告警', path: '/monitor', icon: DataLine },
  { title: '审计日志', path: '/system/audit-logs', icon: Document }
]

const categoryLabelMap: Record<string, string> = {
  OK: '正常',
  MISSING_CREDENTIALS: '缺少凭证',
  AUTH_FAILED: 'AK/SK 鉴权失败',
  IAM_PERMISSION_DENIED: 'IAM 权限不足',
  PROJECT_REGION_MISMATCH: 'Project/Region 不匹配',
  RATE_LIMITED: '接口限流',
  API_ERROR: '调用异常'
}

function probeTagType(status: string): 'success' | 'warning' | 'danger' | 'info' {
  if (status === 'UP' || status === 'HEALTHY') return 'success'
  if (status === 'DEGRADED' || status === 'WARN') return 'warning'
  if (status === 'DOWN') return 'danger'
  return 'info'
}

function severityTagType(severity: string): 'info' | 'warning' | 'danger' {
  if (severity === 'CRITICAL') return 'danger'
  if (severity === 'WARNING') return 'warning'
  return 'info'
}

function ecsStatusTagType(status: string): 'success' | 'warning' | 'danger' | 'info' {
  if (status === 'RUNNING') return 'success'
  if (status === 'ERROR') return 'danger'
  if (status === 'CREATING' || status === 'DELETING' || status === 'REBOOTING') return 'warning'
  return 'info'
}

function renderCostChart() {
  if (!costOverview.value || !chartContainerRef.value) return
  if (!costChart) {
    costChart = echarts.init(chartContainerRef.value)
  }
  const ov = costOverview.value
  const computeVal = Number((ov.computeHourlyCost || 0).toFixed(4))
  const storageVal = Number((ov.storageHourlyCost || 0).toFixed(4))
  const networkVal = Number((ov.networkHourlyCost || 0).toFixed(4))

  costChart.setOption({
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (params: Array<{ name: string; value: number }>) => {
        const item = params?.[0]
        if (!item) return ''
        return `${item.name}: ¥${Number(item.value).toFixed(4)} / h`
      }
    },
    grid: {
      left: 16,
      right: 64,
      top: 12,
      bottom: 8,
      containLabel: true
    },
    xAxis: {
      type: 'value',
      splitLine: { lineStyle: { color: '#e3e9ef', type: 'dashed' } },
      axisLabel: { color: '#79879c', fontSize: 11 }
    },
    yAxis: {
      type: 'category',
      data: ['公网 EIP', '存储 EVS', '计算 ECS'],
      axisLine: { lineStyle: { color: '#e3e9ef' } },
      axisTick: { show: false },
      axisLabel: { color: '#242e42', fontSize: 12, fontWeight: 500 }
    },
    series: [
      {
        name: '小时开销',
        type: 'bar',
        barWidth: 16,
        data: [
          { value: networkVal, itemStyle: { color: '#3385b0', borderRadius: [0, 4, 4, 0] } },
          { value: storageVal, itemStyle: { color: '#242e42', borderRadius: [0, 4, 4, 0] } },
          { value: computeVal, itemStyle: { color: '#55bc8a', borderRadius: [0, 4, 4, 0] } }
        ],
        label: {
          show: true,
          position: 'right',
          color: '#5f708a',
          fontSize: 11,
          formatter: (p: { value: number }) => `¥${Number(p.value).toFixed(4)}`
        }
      }
    ]
  })
}

watch(costOverview, async (val) => {
  if (val) {
    await nextTick()
    renderCostChart()
    if (chartContainerRef.value && !chartResizeObserver) {
      chartResizeObserver = new ResizeObserver(() => {
        costChart?.resize()
      })
      chartResizeObserver.observe(chartContainerRef.value)
    }
  }
})

onBeforeUnmount(() => {
  chartResizeObserver?.disconnect()
  chartResizeObserver = null
  costChart?.dispose()
  costChart = null
})

async function loadDashboardData() {
  loading.value = true
  try {
    const [quotaRes, ecsRes, evsRes, eipRes, alertsRes, costRes] = await Promise.allSettled([
      fetchMyQuotaApi(),
      fetchEcsListApi({ page: 1, size: 100 }),
      fetchEvsListApi({ page: 1, size: 1 }),
      fetchEipsApi({ page: 1, size: 1 }),
      fetchAlertRecordsApi({ page: 1, size: 5 }, true),
      fetchCostOverviewApi(true),
      alertStore.refreshUnreadCount()
    ])

    if (quotaRes.status === 'fulfilled') quota.value = quotaRes.value
    if (ecsRes.status === 'fulfilled') {
      ecsTotalCount.value = ecsRes.value.total
      ecsRunningCount.value = ecsRes.value.records.filter((i) => i.status === 'RUNNING').length
    }
    if (evsRes.status === 'fulfilled') evsTotalCount.value = evsRes.value.total
    if (eipRes.status === 'fulfilled') eipTotalCount.value = eipRes.value.total
    if (alertsRes.status === 'fulfilled') recentAlerts.value = alertsRes.value.records
    if (costRes.status === 'fulfilled') costOverview.value = costRes.value

    if (authStore.isAdmin) {
      try {
        accountBalance.value = await fetchAccountBalanceApi(true)
      } catch {
        accountBalance.value = {
          status: 'UNAVAILABLE',
          availableAmount: null,
          currency: null,
          message: '暂无法获取华为云费用中心账户余额',
          fromCache: false,
          updatedAt: ''
        }
      }
    }
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  void runtimeStore.refreshRuntime()
  await loadDashboardData()
})
</script>

<template>
  <div class="dashboard-wrap">
    <PageBanner
      title="平台总览"
      description="实时掌握华为云 IaaS 计算、存储、网络配额、费用开销与告警健康状态"
      :icon="Odometer"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    >
      <template #extra>
        <el-button v-if="authStore.isAdmin" @click="cloudSyncVisible = true">
          同步云端存量资源
        </el-button>
        <el-button type="primary" :icon="Plus" @click="router.push('/ecs')">
          创建云主机
        </el-button>
        <el-button :icon="Share" @click="router.push('/topology')">
          资源拓扑
        </el-button>
      </template>
    </PageBanner>

    <div class="dashboard-grid">
      <!-- Left Main Column (2fr) -->
      <div class="main-col">
        <!-- 1. Resource Situation Card -->
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>资源运行态势</span>
              <span class="header-sub">点击卡片进入对应资源控制台</span>
            </div>
          </template>
          <div class="kpi-tiles">
            <div class="kpi-tile" @click="router.push('/ecs')">
              <div class="kpi-tile-head">
                <span class="kpi-tile-label">云主机 ECS</span>
                <span class="kd-dot" :class="ecsRunningCount > 0 ? 'kd-dot-running' : 'kd-dot-muted'" />
              </div>
              <div class="kpi-tile-num kd-num">
                {{ ecsRunningCount }} <span class="kpi-slash">/ {{ ecsTotalCount }} 台</span>
              </div>
              <div class="kpi-tile-foot">运行中 / 活跃总数</div>
            </div>

            <div class="kpi-tile" @click="router.push('/storage')">
              <div class="kpi-tile-head">
                <span class="kpi-tile-label">云硬盘 EVS</span>
                <span class="kd-dot kd-dot-running" />
              </div>
              <div class="kpi-tile-num kd-num">
                {{ evsTotalCount }} <span class="kpi-slash">块</span>
              </div>
              <div class="kpi-tile-foot">已用 {{ quota?.usedEvsGb ?? 0 }} GB</div>
            </div>

            <div class="kpi-tile" @click="router.push('/network')">
              <div class="kpi-tile-head">
                <span class="kpi-tile-label">弹性公网 IP</span>
                <span class="kd-dot kd-dot-amber" />
              </div>
              <div class="kpi-tile-num kd-num">
                {{ eipTotalCount }} <span class="kpi-slash">/ {{ quota?.maxEipCount ?? 0 }}</span>
              </div>
              <div class="kpi-tile-foot">公网配额占用</div>
            </div>

            <div class="kpi-tile" @click="router.push({ path: '/monitor', query: { tab: 'alerts' } })">
              <div class="kpi-tile-head">
                <span class="kpi-tile-label">未读站内告警</span>
                <span
                  class="kd-dot"
                  :class="alertStore.unreadCount > 0 ? 'kd-dot-danger' : 'kd-dot-running'"
                />
              </div>
              <div
                class="kpi-tile-num kd-num"
                :class="{ 'is-danger': alertStore.unreadCount > 0 }"
              >
                {{ alertStore.unreadCount }} <span class="kpi-slash">条</span>
              </div>
              <div class="kpi-tile-foot">点击前往告警中心</div>
            </div>
          </div>
        </el-card>

        <!-- 2. Quota Overview Card -->
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>防超支配额使用概览</span>
              <el-button size="small" type="primary" plain @click="router.push('/quota-requests')">
                申请配额扩容
              </el-button>
            </div>
          </template>

          <div v-loading="loading" class="quota-grid">
            <div v-for="item in quotaItems" :key="item.label" class="quota-tile">
              <div class="quota-tile-top">
                <span class="quota-tile-label">{{ item.label }}</span>
                <span class="quota-tile-val kd-num">{{ item.used }} / {{ item.max }} {{ item.unit }}</span>
              </div>
              <el-progress
                :percentage="calcPercent(item.used, item.max)"
                :color="quotaBarColor(calcPercent(item.used, item.max))"
                :stroke-width="8"
                :show-text="false"
              />
            </div>
          </div>
          <el-empty v-if="!loading && quotaItems.length === 0" description="暂无配额数据" :image-size="48" />
        </el-card>

        <!-- 3. Cost Estimation & Savings Board -->
        <el-card v-if="costOverview" shadow="never">
          <template #header>
            <div class="card-header">
              <div class="cost-title-stack">
                <span>费用估算与防超支省钱看板</span>
                <span v-if="costOverview.pricingNote" class="cost-pricing-subnote">
                  {{ costOverview.pricingNote }}
                </span>
              </div>
              <div class="cost-header-pills">
                <el-tooltip
                  v-if="costOverview.pricingSourceLabel"
                  :content="costOverview.pricingNote || costOverview.pricingSourceLabel"
                  placement="top"
                >
                  <span
                    class="kd-pill-tag"
                    :class="
                      costOverview.pricingSource === 'HUAWEICLOUD_BSS'
                        ? 'badge-emerald'
                        : costOverview.fallbackReason
                          ? 'badge-amber'
                          : 'badge-slate'
                    "
                  >
                    <span
                      class="kd-dot"
                      :class="
                        costOverview.pricingSource === 'HUAWEICLOUD_BSS'
                          ? 'kd-dot-running'
                          : costOverview.fallbackReason
                            ? 'kd-dot-amber'
                            : 'kd-dot-muted'
                      "
                    />
                    {{ costOverview.pricingSourceLabel }}
                  </span>
                </el-tooltip>
                <span class="kd-pill-tag badge-emerald">
                  <span class="kd-dot kd-dot-running" />
                  运行 {{ costOverview.runningEcsCount }} 台 · 关机 {{ costOverview.stoppedEcsCount }} 台
                </span>
              </div>
            </div>
          </template>

          <el-alert
            v-if="costOverview.fallbackReason"
            style="margin-bottom: 12px"
            type="warning"
            show-icon
            :closable="false"
            :title="costOverview.fallbackReason"
          />

          <div v-if="authStore.isAdmin && accountBalance" class="balance-tri-strip">
            <div class="balance-left">
              <div class="balance-head">
                <span class="balance-title">华为云账户可用余额（BSS）</span>
                <span class="kd-pill-tag" :class="balanceStatusMeta(accountBalance.status).badgeClass">
                  <span class="kd-dot" :class="balanceStatusMeta(accountBalance.status).dotClass" />
                  {{ balanceStatusMeta(accountBalance.status).label }}
                </span>
                <el-tag
                  v-if="accountBalance.status === 'AVAILABLE'"
                  size="small"
                  effect="plain"
                  :type="accountBalance.fromCache ? 'info' : 'success'"
                >
                  {{ accountBalance.fromCache ? '缓存命中' : '实时查询' }}
                </el-tag>
              </div>
              <div class="balance-msg">{{ accountBalance.message }}</div>
            </div>
            <div class="balance-right">
              <div
                class="balance-amount kd-num"
                :class="{ 'is-unavailable': accountBalance.status !== 'AVAILABLE' }"
              >
                {{ formatBalanceAmount(accountBalance) }}
              </div>
              <div v-if="accountBalance.updatedAt" class="balance-time kd-num">
                更新于 {{ accountBalance.updatedAt.replace('T', ' ').slice(0, 19) }}
              </div>
            </div>
          </div>

          <div class="cost-metrics-row">
            <div class="cost-metric-box">
              <div class="cost-label">当前小时开销</div>
              <div class="cost-val kd-num">¥{{ costOverview.currentHourlyCost.toFixed(4) }}/h</div>
              <div class="cost-sub kd-num">
                ECS ¥{{ costOverview.computeHourlyCost.toFixed(4) }} · EVS ¥{{ costOverview.storageHourlyCost.toFixed(4) }}
              </div>
            </div>
            <div class="cost-metric-box">
              <div class="cost-label">预估日耗 / 月耗</div>
              <div class="cost-val kd-num">¥{{ costOverview.estimatedDailyCost.toFixed(2) }}/天</div>
              <div class="cost-sub kd-num">
                按当前负载月耗 ¥{{ costOverview.estimatedMonthlyCost.toFixed(2) }}
              </div>
            </div>
            <div class="cost-metric-box is-savings">
              <div class="cost-label">定时关机累计省钱</div>
              <div class="cost-val kd-num">¥{{ costOverview.totalSavedCost.toFixed(2) }}</div>
              <div class="cost-sub kd-num">累计省下 {{ costOverview.totalSavedIdleHours }} 闲置小时</div>
            </div>
            <div class="cost-metric-box">
              <div class="cost-label">防超支守护覆盖</div>
              <div class="cost-val kd-num">
                {{ costOverview.autoShutdownProtectedCount }} / {{ costOverview.leaseProtectedCount }}
              </div>
              <div class="cost-sub">定时关机 / 租期守护台数</div>
            </div>
          </div>

          <div class="chart-section">
            <div class="sub-block-header">
              <span class="kd-section-title">实时费用构成分布（¥/小时）</span>
            </div>
            <div ref="chartContainerRef" class="cost-chart-box" />
          </div>

          <div class="top-instances-section">
            <div class="sub-block-header">
              <span class="kd-section-title">高开销云主机 Top 5</span>
              <el-button size="small" type="primary" link @click="router.push('/ecs')">
                管理 ECS
              </el-button>
            </div>
            <el-table
              v-if="costOverview.topCostInstances.length > 0"
              :data="costOverview.topCostInstances"
              size="small"
            >
              <el-table-column label="实例名称" prop="name" min-width="140" />
              <el-table-column label="规格" prop="flavor" width="125" />
              <el-table-column label="状态" width="96" align="center">
                <template #default="{ row }">
                  <el-tag :type="ecsStatusTagType(row.status)" size="small">{{ row.status }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="小时开销" width="110">
                <template #default="{ row }">
                  <span class="kd-num">¥{{ row.hourlyCost.toFixed(4) }}/h</span>
                </template>
              </el-table-column>
              <el-table-column label="已省闲置" width="90" align="center">
                <template #default="{ row }">
                  <span class="kd-num">{{ row.savedIdleHours }} h</span>
                </template>
              </el-table-column>
            </el-table>
            <el-empty v-else description="暂无云主机费用排行数据" :image-size="44" />
          </div>
        </el-card>
      </div>

      <!-- Right Rail Column (1fr) -->
      <div class="rail-col">
        <!-- 1. Slate Hero Environment Card -->
        <div class="env-hero-card">
          <div class="env-hero-top">
            <div class="hero-mode-row">
              <span
                class="kd-dot"
                :class="runtimeStore.isHuaweiCloud ? 'kd-dot-running' : 'kd-dot-amber'"
              />
              <span class="hero-mode-title">{{ runtimeStore.modeLabel }}</span>
            </div>
            <div class="hero-region kd-num">区域 Region：{{ runtimeStore.region }}</div>
            <div class="hero-account">
              <span>{{ authStore.nickname }}</span>
              <span class="hero-role-pill">{{ authStore.isAdmin ? 'ADMIN 管理员' : 'USER 标准成员' }}</span>
            </div>
          </div>

          <div class="env-hero-body">
            <div class="kv-row">
              <span class="kv-label">自动关机默认策略</span>
              <span class="kv-val kd-num">
                {{ quota?.defaultAutoShutdownHour ? `每日 ${String(quota.defaultAutoShutdownHour).padStart(2, '0')}:00` : '未启用' }}
              </span>
            </div>
            <div class="kv-row">
              <span class="kv-label">定时关机守护</span>
              <span class="kv-val kd-num">{{ costOverview?.autoShutdownProtectedCount ?? 0 }} 台</span>
            </div>
            <div class="kv-row">
              <span class="kv-label">资源租期守护</span>
              <span class="kv-val kd-num">{{ costOverview?.leaseProtectedCount ?? 0 }} 台</span>
            </div>

            <div class="rail-quick-links">
              <button
                v-for="linkItem in quickLinks"
                :key="linkItem.path"
                type="button"
                class="rail-link-pill"
                @click="router.push(linkItem.path)"
              >
                <el-icon :size="14"><component :is="linkItem.icon" /></el-icon>
                <span>{{ linkItem.title }}</span>
              </button>
            </div>
          </div>
        </div>

        <!-- 2. Recent Alerts Timeline Card -->
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>最新站内告警动态</span>
              <el-button
                size="small"
                type="primary"
                link
                @click="router.push({ path: '/monitor', query: { tab: 'alerts' } })"
              >
                查看全部
              </el-button>
            </div>
          </template>

          <div v-if="recentAlerts.length > 0" class="alert-feed">
            <div v-for="alert in recentAlerts" :key="alert.id" class="alert-feed-item">
              <div class="alert-feed-top">
                <el-tag :type="severityTagType(alert.severity)" size="small">{{ alert.severity }}</el-tag>
                <span class="alert-time kd-num">{{ alert.triggeredAt }}</span>
              </div>
              <div class="alert-msg">{{ alert.message }}</div>
            </div>
          </div>
          <el-empty v-else description="暂无告警记录，系统平稳运行" :image-size="48" />
        </el-card>

        <!-- 3. Admin-Only 7-Service Huawei Cloud Connectivity Probes -->
        <el-card v-if="authStore.isAdmin" shadow="never">
          <template #header>
            <div class="card-header">
              <span>华为云 7 服务连通自检</span>
              <div style="display: flex; align-items: center; gap: 6px; flex-wrap: wrap">
                <el-button
                  size="small"
                  link
                  type="primary"
                  @click="router.push({ path: '/system/audit-logs', query: { tab: 'cloud-api' } })"
                >
                  调用日志
                </el-button>
                <el-button size="small" @click="cloudSyncVisible = true">
                  纳管云端资源
                </el-button>
                <el-button
                  type="primary"
                  size="small"
                  :icon="Connection"
                  :loading="connectivityLoading"
                  @click="handleCheckConnectivity"
                >
                  立即检测
                </el-button>
              </div>
            </div>
          </template>

          <div v-if="connectivityResult" class="probe-wrap">
            <div class="probe-meta-strip">
              <el-tag :type="probeTagType(connectivityResult.overallStatus)" size="small" effect="dark">
                {{ connectivityResult.overallStatus }} · {{ connectivityResult.totalLatencyMs }}ms
              </el-tag>
              <el-tag size="small" :type="connectivityResult.projectIdConfigured ? 'success' : 'danger'">
                Project: {{ connectivityResult.projectIdConfigured ? '已解析' : '缺失' }}
              </el-tag>
              <el-tag size="small" type="info" effect="plain">
                {{ projectIdSourceLabel(connectivityResult.projectIdSource) }}
              </el-tag>
              <el-tag size="small" :type="connectivityResult.akConfigured ? 'success' : 'danger'">
                AK: {{ connectivityResult.akConfigured ? '已配' : '缺失' }}
              </el-tag>
              <el-tag size="small" :type="connectivityResult.skConfigured ? 'success' : 'danger'">
                SK: {{ connectivityResult.skConfigured ? '已配' : '缺失' }}
              </el-tag>
            </div>

            <div class="iam-discovery-box">
              <div class="iam-discovery-row">
                <span>IAM 发现项目：<strong class="kd-num">{{ connectivityResult.discoveredProjectCount ?? 0 }}</strong> 个</span>
                <span>匹配 Project ID：<strong class="kd-num">{{ connectivityResult.matchedProjectId || '未匹配' }}</strong></span>
              </div>
              <div v-if="connectivityResult.availableRegions && connectivityResult.availableRegions.length > 0" class="iam-region-chips">
                <span class="iam-region-label">可用地域：</span>
                <el-tag
                  v-for="reg in connectivityResult.availableRegions"
                  :key="reg"
                  size="small"
                  effect="plain"
                  :type="reg === connectivityResult.region ? 'success' : 'info'"
                >
                  {{ reg }}
                </el-tag>
              </div>
            </div>

            <div v-if="connectivityResult.diagnosticSummary" class="diag-summary">
              {{ connectivityResult.diagnosticSummary }}
            </div>

            <div class="probe-list">
              <div
                v-for="svc in connectivityResult.services"
                :key="svc.serviceName"
                class="probe-item"
                :class="{ 'is-failed': svc.status !== 'UP' }"
              >
                <div class="probe-item-head">
                  <div class="probe-svc-left">
                    <span
                      class="kd-dot"
                      :class="svc.status === 'UP' ? 'kd-dot-running' : 'kd-dot-danger'"
                    />
                    <span class="probe-svc-name">{{ svc.serviceName }}</span>
                  </div>
                  <div class="probe-svc-right">
                    <el-tag
                      v-if="svc.diagnosticCategory"
                      :type="probeTagType(svc.status)"
                      size="small"
                      effect="plain"
                    >
                      {{ categoryLabelMap[svc.diagnosticCategory] || svc.diagnosticCategory }}
                    </el-tag>
                    <span class="probe-latency kd-num">{{ svc.latencyMs }}ms</span>
                  </div>
                </div>
                <div class="probe-msg">{{ svc.message }}</div>
                <div v-if="svc.status !== 'UP' && svc.remediationHint" class="probe-hint">
                  建议：{{ svc.remediationHint }}
                </div>
              </div>
            </div>
          </div>

          <el-empty
            v-else
            description="点击“立即检测”对 IAM / ECS / IMS / EVS / OBS / VPC_EIP / CES 执行只读连通性与凭证诊断"
            :image-size="48"
          />
        </el-card>
      </div>
    </div>

    <CloudSyncDialog
      v-if="authStore.isAdmin"
      v-model="cloudSyncVisible"
      @synced="loadDashboardData"
    />
  </div>
</template>

<style scoped>
.dashboard-wrap {
  display: flex;
  flex-direction: column;
}

.dashboard-grid {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(320px, 1fr);
  gap: 16px;
  align-items: start;
}

.main-col,
.rail-col {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}

.header-sub {
  font-size: 12px;
  font-weight: 400;
  color: var(--kd-text-muted, #79879c);
}

.kpi-tiles {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.kpi-tile {
  padding: 14px 16px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s, background-color 0.15s;
}

.kpi-tile:hover {
  background: var(--kd-bg-surface, #ffffff);
  border-color: var(--kd-slate-700, #4a5974);
  box-shadow: var(--kd-shadow-card, 0 4px 8px 0 rgba(36, 46, 66, 0.06));
}

.kpi-tile-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.kpi-tile-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--kd-text-secondary, #5f708a);
}

.kpi-tile-num {
  font-size: 22px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
  line-height: 1.2;
}

.kpi-tile-num.is-danger {
  color: var(--kd-red, #ca2621);
}

.kpi-slash {
  font-size: 13px;
  font-weight: 500;
  color: var(--kd-text-muted, #79879c);
}

.kpi-tile-foot {
  margin-top: 6px;
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
}

.quota-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 12px;
}

.quota-tile {
  padding: 12px 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.quota-tile-top {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 6px;
  margin-bottom: 8px;
}

.quota-tile-label {
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
  font-weight: 500;
}

.quota-tile-val {
  font-size: 13px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.badge-emerald {
  background: var(--kd-green-soft, #eaf7f0);
  color: var(--kd-green-dark, #43a375);
  border: 1px solid #bce8d2;
}

.badge-amber {
  background: var(--kd-amber-soft, #fef6e6);
  color: #9c6514;
  border: 1px solid #f7d9a3;
}

.badge-slate {
  background: var(--kd-bg-canvas, #eff4f9);
  color: var(--kd-text-secondary, #5f708a);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.badge-danger {
  background: var(--kd-red-soft, #fdecec);
  color: var(--kd-red, #ca2621);
  border: 1px solid #f5bcbc;
}

.balance-tri-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 14px;
  margin-bottom: 12px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.balance-left {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.balance-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.balance-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--kd-slate-900, #242e42);
}

.balance-msg {
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
}

.balance-right {
  text-align: right;
  flex-shrink: 0;
}

.balance-amount {
  font-size: 20px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.balance-amount.is-unavailable {
  color: var(--kd-text-muted, #79879c);
}

.balance-time {
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
  margin-top: 2px;
}

.iam-discovery-box {
  padding: 8px 10px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
}

.iam-discovery-row {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 8px;
}

.iam-discovery-row strong {
  color: var(--kd-slate-900, #242e42);
}

.iam-region-chips {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
}

.iam-region-label {
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
}

.cost-title-stack {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.cost-pricing-subnote {
  font-size: 11px;
  font-weight: 400;
  color: var(--kd-text-muted, #79879c);
}

.cost-header-pills {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.cost-metrics-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.cost-metric-box {
  padding: 12px 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.cost-metric-box.is-savings {
  background: var(--kd-green-soft, #eaf7f0);
  border-color: #bce8d2;
}

.cost-label {
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
  font-weight: 500;
}

.cost-metric-box.is-savings .cost-label,
.cost-metric-box.is-savings .cost-val,
.cost-metric-box.is-savings .cost-sub {
  color: var(--kd-green-dark, #43a375);
}

.cost-val {
  margin: 6px 0 4px;
  font-size: 18px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.cost-sub {
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
}

.chart-section,
.top-instances-section {
  margin-top: 16px;
}

.sub-block-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.cost-chart-box {
  width: 100%;
  height: 160px;
}

/* Right Rail Hero Card */
.env-hero-card {
  border-radius: 4px;
  border: 1px solid var(--kd-border, #e3e9ef);
  box-shadow: var(--kd-shadow-card, 0 4px 8px 0 rgba(36, 46, 66, 0.06));
  overflow: hidden;
  background: var(--kd-bg-surface, #ffffff);
}

.env-hero-top {
  background: var(--kd-slate-900, #242e42);
  color: #ffffff;
  padding: 18px 20px;
}

.hero-mode-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.hero-mode-title {
  font-size: 16px;
  font-weight: 700;
}

.hero-region {
  font-size: 12px;
  color: rgba(255, 255, 255, 0.75);
  margin-bottom: 12px;
}

.hero-account {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
  font-size: 13px;
  font-weight: 600;
}

.hero-role-pill {
  font-size: 11px;
  padding: 2px 9px;
  border-radius: 100px;
  background: rgba(85, 188, 138, 0.2);
  color: #8ee3b9;
  font-weight: 600;
}

.env-hero-body {
  padding: 14px 20px 18px;
}

.kv-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 7px 0;
  border-bottom: 1px solid var(--kd-border, #e3e9ef);
  font-size: 12px;
}

.kv-label {
  color: var(--kd-text-secondary, #5f708a);
}

.kv-val {
  color: var(--kd-slate-900, #242e42);
  font-weight: 600;
}

.rail-quick-links {
  margin-top: 14px;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.rail-link-pill {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 7px 10px;
  border-radius: 100px;
  border: 1px solid var(--kd-border, #e3e9ef);
  background: var(--kd-bg-subtle, #f9fbfd);
  color: var(--kd-slate-800, #36435c);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.15s, border-color 0.15s;
}

.rail-link-pill:hover {
  background: var(--kd-bg-canvas, #eff4f9);
  border-color: var(--kd-slate-700, #4a5974);
}

/* Alerts Feed */
.alert-feed {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.alert-feed-item {
  padding: 10px 12px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.alert-feed-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 5px;
}

.alert-time {
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
}

.alert-msg {
  font-size: 12px;
  color: var(--kd-slate-800, #36435c);
  line-height: 1.45;
}

/* 6-Service Connectivity Probes */
.probe-wrap {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.probe-meta-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.diag-summary {
  padding: 8px 10px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
  font-size: 12px;
  color: var(--kd-slate-800, #36435c);
  line-height: 1.5;
}

.probe-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.probe-item {
  padding: 9px 11px;
  border-radius: 4px;
  border: 1px solid var(--kd-border, #e3e9ef);
  background: var(--kd-bg-surface, #ffffff);
}

.probe-item.is-failed {
  border-color: #f2c0be;
  background: #fff8f8;
}

.probe-item-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.probe-svc-left,
.probe-svc-right {
  display: flex;
  align-items: center;
  gap: 6px;
}

.probe-svc-name {
  font-size: 12px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.probe-latency {
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
}

.probe-msg {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
  line-height: 1.4;
}

.probe-hint {
  margin-top: 5px;
  padding-top: 5px;
  border-top: 1px dashed #f2c0be;
  font-size: 11px;
  color: var(--kd-red, #ca2621);
  line-height: 1.4;
}

@media (max-width: 1100px) {
  .dashboard-grid {
    grid-template-columns: 1fr;
  }
  .kpi-tiles,
  .cost-metrics-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
