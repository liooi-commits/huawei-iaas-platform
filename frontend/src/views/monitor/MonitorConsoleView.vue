<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, ElNotification } from 'element-plus'
import { Bell, Check, DataAnalysis, Plus, Refresh } from '@element-plus/icons-vue'
import { fetchEcsListApi, type EcsInstance } from '@/api/ecs'
import {
  deleteAlertRuleApi,
  evaluateAlertRulesApi,
  fetchAlertRecordsApi,
  fetchAlertRulesApi,
  fetchEcsMetricsApi,
  fetchMockLoadProfileApi,
  handleAlertApi,
  injectMockLoadApi,
  markAlertReadApi,
  markAllAlertsReadApi,
  METRIC_OPTIONS,
  OPERATOR_LABELS,
  updateAlertRuleApi,
  type AlertHandleStatus,
  type AlertRecordItem,
  type AlertRuleItem,
  type EcsMetricsResponse,
  type MetricRange,
  type MockLoadProfileType
} from '@/api/monitor'
import MetricChartCard, { type ChartSeriesInput } from '@/components/MetricChartCard.vue'
import PageBanner from '@/components/PageBanner.vue'
import { useAlertStore } from '@/stores/alert'
import { useRuntimeStore } from '@/stores/runtime'
import AlertRuleDialog from './AlertRuleDialog.vue'

const route = useRoute()
const router = useRouter()
const alertStore = useAlertStore()
const runtimeStore = useRuntimeStore()

type MonitorTab = 'metrics' | 'rules' | 'alerts'
const activeTab = ref<MonitorTab>('metrics')

const instances = ref<EcsInstance[]>([])

// ==================== Tab 1: CES Metrics ====================
const selectedEcsId = ref<number | undefined>(undefined)
const selectedRange = ref<MetricRange>('1h')
const metricsLoading = ref(false)
const metricsData = ref<EcsMetricsResponse | null>(null)
const autoRefresh = ref(false)
let autoRefreshTimer: ReturnType<typeof setInterval> | null = null
const mockModeEnabled = ref(false)
const mockLoadProfile = ref<MockLoadProfileType>('NORMAL')
const injectingLoad = ref(false)

const selectedEcs = computed(() =>
  instances.value.find((item) => item.id === selectedEcsId.value) ?? null
)

function findSeries(metricName: string) {
  return metricsData.value?.metrics.find((m) => m.metricName === metricName)
}

const cpuChartSeries = computed<ChartSeriesInput[]>(() => {
  const cpu = findSeries('cpu_util')
  return [
    {
      name: 'CPU 利用率',
      data: cpu?.datapoints ?? [],
      color: '#55bc8a',
      area: true
    }
  ]
})

const diskChartSeries = computed<ChartSeriesInput[]>(() => {
  const read = findSeries('disk_read_bytes_rate')
  const write = findSeries('disk_write_bytes_rate')
  return [
    { name: '磁盘读速率', data: read?.datapoints ?? [], color: '#242e42' },
    { name: '磁盘写速率', data: write?.datapoints ?? [], color: '#f5a623' }
  ]
})

const networkChartSeries = computed<ChartSeriesInput[]>(() => {
  const incoming = findSeries('network_incoming_bytes_rate')
  const outgoing = findSeries('network_outgoing_bytes_rate')
  return [
    { name: '网络入带宽', data: incoming?.datapoints ?? [], color: '#3385b0' },
    { name: '网络出带宽', data: outgoing?.datapoints ?? [], color: '#ca2621' }
  ]
})

async function loadInstances() {
  const res = await fetchEcsListApi({ page: 1, size: 100 })
  instances.value = res.records.filter((item) => item.status !== 'DELETED')
  if (!selectedEcsId.value && instances.value.length > 0) {
    const running = instances.value.find((item) => item.status === 'RUNNING')
    selectedEcsId.value = running ? running.id : instances.value[0].id
  }
}

async function loadMockLoadProfile() {
  if (!selectedEcsId.value || runtimeStore.isHuaweiCloud) {
    mockModeEnabled.value = false
    return
  }
  try {
    const res = await fetchMockLoadProfileApi(selectedEcsId.value, true)
    mockModeEnabled.value = res.mockModeEnabled && !runtimeStore.isHuaweiCloud
    if (res.profile) {
      mockLoadProfile.value = res.profile as MockLoadProfileType
    }
  } catch {
    mockModeEnabled.value = false
  }
}

async function handleInjectMockLoad(profile: MockLoadProfileType) {
  if (!selectedEcsId.value) return
  injectingLoad.value = true
  try {
    const res = await injectMockLoadApi(selectedEcsId.value, profile)
    mockModeEnabled.value = res.mockModeEnabled
    mockLoadProfile.value = (res.profile as MockLoadProfileType) || profile
    ElMessage.success(`已切换演练负载模式为 ${profile}，正在刷新监控曲线`)
    await loadMetrics(true)
  } finally {
    injectingLoad.value = false
  }
}

async function loadMetrics(forceRefresh = false) {
  if (!selectedEcsId.value) {
    metricsData.value = null
    mockModeEnabled.value = false
    return
  }
  metricsLoading.value = true
  try {
    const [res] = await Promise.all([
      fetchEcsMetricsApi(selectedEcsId.value, {
        range: selectedRange.value,
        forceRefresh
      }),
      loadMockLoadProfile()
    ])
    metricsData.value = res
    if (res.mockLoadProfile) {
      mockLoadProfile.value = res.mockLoadProfile as MockLoadProfileType
    }
  } finally {
    metricsLoading.value = false
  }
}

function handleRangeChange(range: MetricRange) {
  selectedRange.value = range
  void loadMetrics(false)
}

function handleEcsChange() {
  void loadMetrics(false)
}

function clearAutoRefreshTimer() {
  if (autoRefreshTimer !== null) {
    clearInterval(autoRefreshTimer)
    autoRefreshTimer = null
  }
}

watch(autoRefresh, (enabled) => {
  clearAutoRefreshTimer()
  if (enabled) {
    autoRefreshTimer = setInterval(() => {
      if (activeTab.value === 'metrics' && selectedEcsId.value) {
        void loadMetrics(true)
      }
    }, 30000)
  }
})

// ==================== Tab 2: Alert Rules ====================
const rulesLoading = ref(false)
const rules = ref<AlertRuleItem[]>([])
const rulesTotal = ref(0)
const rulesQuery = reactive({
  page: 1,
  size: 10,
  ecsId: undefined as number | undefined,
  metricName: '',
  enabled: undefined as number | undefined
})
const ruleDialogVisible = ref(false)
const ruleDialogMode = ref<'create' | 'edit'>('create')
const editingRule = ref<AlertRuleItem | null>(null)
const evaluating = ref(false)

async function loadRules() {
  rulesLoading.value = true
  try {
    const res = await fetchAlertRulesApi({
      page: rulesQuery.page,
      size: rulesQuery.size,
      ecsId: rulesQuery.ecsId,
      metricName: rulesQuery.metricName || undefined,
      enabled: rulesQuery.enabled
    })
    rules.value = res.records
    rulesTotal.value = res.total
  } finally {
    rulesLoading.value = false
  }
}

function handleRulesSearch() {
  rulesQuery.page = 1
  void loadRules()
}

function openCreateRuleDialog() {
  ruleDialogMode.value = 'create'
  editingRule.value = null
  ruleDialogVisible.value = true
}

function openEditRuleDialog(rule: AlertRuleItem) {
  ruleDialogMode.value = 'edit'
  editingRule.value = rule
  ruleDialogVisible.value = true
}

async function handleToggleRule(rule: AlertRuleItem, enabled: boolean) {
  try {
    await updateAlertRuleApi(rule.id, { enabled })
    rule.enabled = enabled
    ElMessage.success(enabled ? '告警规则已启用' : '告警规则已停用')
  } catch {
    rule.enabled = !enabled
  }
}

async function handleDeleteRule(rule: AlertRuleItem) {
  await ElMessageBox.confirm(`确定删除告警规则 "${rule.name}" 吗？`, '删除确认', {
    type: 'warning'
  })
  await deleteAlertRuleApi(rule.id)
  ElMessage.success('告警规则已删除')
  await loadRules()
}

async function handleEvaluateNow() {
  evaluating.value = true
  try {
    const res = await evaluateAlertRulesApi()
    ElNotification({
      title: '告警规则检测完成',
      message: `本次共评估 ${res.evaluatedRules} 条规则，新触发 ${res.triggeredAlerts} 条告警。`,
      type: res.triggeredAlerts > 0 ? 'warning' : 'success'
    })
    await alertStore.refreshUnreadCount()
    if (res.triggeredAlerts > 0) {
      await loadAlerts()
    }
  } finally {
    evaluating.value = false
  }
}

// ==================== Tab 3: Alert Records ====================
const alertsLoading = ref(false)
const alerts = ref<AlertRecordItem[]>([])
const alertsTotal = ref(0)
const alertsQuery = reactive({
  page: 1,
  size: 10,
  status: '',
  severity: '',
  handleStatus: '',
  ecsId: undefined as number | undefined
})

const handleDialogVisible = ref(false)
const handlingAlert = ref<AlertRecordItem | null>(null)
const handleSubmitting = ref(false)
const handleNoteInput = ref('')

async function loadAlerts() {
  alertsLoading.value = true
  try {
    const res = await fetchAlertRecordsApi({
      page: alertsQuery.page,
      size: alertsQuery.size,
      status: alertsQuery.status || undefined,
      severity: alertsQuery.severity || undefined,
      handleStatus: alertsQuery.handleStatus || undefined,
      ecsId: alertsQuery.ecsId
    })
    alerts.value = res.records
    alertsTotal.value = res.total
  } finally {
    alertsLoading.value = false
  }
}

function handleAlertsSearch() {
  alertsQuery.page = 1
  void loadAlerts()
}

async function handleMarkRead(record: AlertRecordItem) {
  await markAlertReadApi(record.id)
  record.isRead = true
  ElMessage.success('已标记为已读')
  await alertStore.refreshUnreadCount()
}

async function handleMarkAllRead() {
  const res = await markAllAlertsReadApi()
  ElMessage.success(`已将 ${res.updatedCount} 条未读告警标为已读`)
  await Promise.all([loadAlerts(), alertStore.refreshUnreadCount()])
}

function alertHandleTagType(handleStatus?: string): 'danger' | 'primary' | 'success' {
  if (handleStatus === 'RESOLVED') return 'success'
  if (handleStatus === 'ACKNOWLEDGED') return 'primary'
  return 'danger'
}

function alertHandleLabel(handleStatus?: string): string {
  if (handleStatus === 'RESOLVED') return '已解决'
  if (handleStatus === 'ACKNOWLEDGED') return '已确认'
  return '未处理'
}

async function quickUpdateAlertHandle(record: AlertRecordItem, targetStatus: AlertHandleStatus) {
  const updated = await handleAlertApi(record.id, { handleStatus: targetStatus })
  record.handleStatus = updated.handleStatus
  record.handledBy = updated.handledBy
  record.handleNote = updated.handleNote
  record.handledAt = updated.handledAt
  ElMessage.success(`告警状态已更新为「${alertHandleLabel(targetStatus)}」`)
}

function openResolveDialog(record: AlertRecordItem) {
  handlingAlert.value = record
  handleNoteInput.value = record.handleNote || ''
  handleDialogVisible.value = true
}

async function confirmResolveAlert() {
  const record = handlingAlert.value
  if (!record) return
  handleSubmitting.value = true
  try {
    const updated = await handleAlertApi(record.id, {
      handleStatus: 'RESOLVED',
      handleNote: handleNoteInput.value.trim() || undefined
    })
    record.handleStatus = updated.handleStatus
    record.handledBy = updated.handledBy
    record.handleNote = updated.handleNote
    record.handledAt = updated.handledAt
    handleDialogVisible.value = false
    handlingAlert.value = null
    ElMessage.success('告警已标记为「已解决」')
  } finally {
    handleSubmitting.value = false
  }
}

function severityTagType(severity: string): 'info' | 'warning' | 'danger' {
  switch (severity) {
    case 'CRITICAL':
      return 'danger'
    case 'WARNING':
      return 'warning'
    default:
      return 'info'
  }
}

function syncTabFromRoute() {
  const qTab = route.query.tab
  if (qTab === 'metrics' || qTab === 'rules' || qTab === 'alerts') {
    activeTab.value = qTab
  }
}

watch(
  () => route.query.tab,
  () => {
    syncTabFromRoute()
    if (activeTab.value === 'alerts') {
      void loadAlerts()
    } else if (activeTab.value === 'rules') {
      void loadRules()
    }
  }
)

watch(activeTab, (tab) => {
  if (route.query.tab !== tab) {
    void router.replace({ path: '/monitor', query: { ...route.query, tab } })
  }
  if (tab === 'alerts') {
    void loadAlerts()
  } else if (tab === 'rules') {
    void loadRules()
  }
})

onMounted(async () => {
  syncTabFromRoute()
  await runtimeStore.refreshRuntime()
  await loadInstances()
  await Promise.all([loadMetrics(false), loadRules(), loadAlerts(), alertStore.refreshUnreadCount()])
})

onBeforeUnmount(() => {
  clearAutoRefreshTimer()
})
</script>

<template>
  <div class="monitor-console">
    <PageBanner
      title="云监控与告警中心 (CES)"
      description="查看实例 CPU / 磁盘 / 网络时序指标、配置多维阈值规则并实时处置站内告警"
      :icon="DataAnalysis"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    />

    <el-card shadow="never">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="云主机监控大盘" name="metrics">
          <div class="toolbar">
            <div class="filter-group">
              <el-select
                v-model="selectedEcsId"
                placeholder="请选择云主机"
                style="width: 260px"
                @change="handleEcsChange"
              >
                <el-option
                  v-for="ecs in instances"
                  :key="ecs.id"
                  :label="`${ecs.instanceName} (${ecs.status} · ${ecs.privateIp || '无IP'})`"
                  :value="ecs.id"
                />
              </el-select>

              <el-radio-group :model-value="selectedRange" @update:model-value="(v: string | number | boolean | undefined) => handleRangeChange(String(v) as MetricRange)">
                <el-radio-button value="15m">15 分钟</el-radio-button>
                <el-radio-button value="1h">1 小时</el-radio-button>
                <el-radio-button value="6h">6 小时</el-radio-button>
                <el-radio-button value="24h">24 小时</el-radio-button>
              </el-radio-group>
            </div>

            <div class="action-group">
              <el-switch v-model="autoRefresh" active-text="自动刷新(30s)" />
              <el-button :icon="Refresh" :disabled="!selectedEcsId" @click="loadMetrics(false)">
                刷新
              </el-button>
              <el-button
                type="primary"
                plain
                :disabled="!selectedEcsId"
                @click="loadMetrics(true)"
              >
                强制刷新
              </el-button>
            </div>
          </div>

          <div v-if="selectedEcsId && mockModeEnabled && !runtimeStore.isHuaweiCloud" class="mock-load-bar">
            <div class="mock-load-left">
              <span class="mock-load-label">演练压测模式（Mock）:</span>
              <el-radio-group
                :model-value="mockLoadProfile"
                size="small"
                :disabled="injectingLoad"
                @update:model-value="(v: string | number | boolean | undefined) => handleInjectMockLoad(String(v) as MockLoadProfileType)"
              >
                <el-radio-button value="NORMAL">正常负载</el-radio-button>
                <el-radio-button value="CPU_SPIKE">CPU 飙升 (~92%)</el-radio-button>
                <el-radio-button value="DISK_IO_SPIKE">磁盘 I/O 突发</el-radio-button>
                <el-radio-button value="NET_SPIKE">网络流量洪峰</el-radio-button>
              </el-radio-group>
            </div>
            <el-button
              size="small"
              type="warning"
              plain
              :loading="evaluating"
              @click="handleEvaluateNow"
            >
              立即触发告警检测
            </el-button>
          </div>

          <el-alert
            v-if="selectedEcsId && metricsData?.createdAt"
            :title="`实例创建于 ${metricsData.createdAt.replace('T', ' ').slice(0, 19)}，创建时间之前的历史时段无监控数据（曲线呈空档截断）。`"
            type="info"
            show-icon
            :closable="false"
            style="margin-bottom: 14px"
          />

          <el-alert
            v-if="selectedEcs && selectedEcs.status !== 'RUNNING'"
            :title="`当前云主机 [${selectedEcs.instanceName}] 状态为 ${selectedEcs.status}，监控曲线展示零值基线。`"
            type="info"
            show-icon
            :closable="false"
            style="margin-bottom: 14px"
          />

          <template v-if="selectedEcsId">
            <MetricChartCard
              title="CPU 使用率 (cpu_util)"
              unit="%"
              :series="cpuChartSeries"
              :y-axis-max="100"
              :loading="metricsLoading"
              :range="selectedRange"
            />
            <el-row :gutter="14">
              <el-col :xs="24" :lg="12">
                <MetricChartCard
                  title="磁盘读写速率 (disk_read / write_bytes_rate)"
                  unit="KB/s"
                  :series="diskChartSeries"
                  :loading="metricsLoading"
                  :range="selectedRange"
                />
              </el-col>
              <el-col :xs="24" :lg="12">
                <MetricChartCard
                  title="网络流入 / 流出带宽 (network_incoming / outgoing)"
                  unit="KB/s"
                  :series="networkChartSeries"
                  :loading="metricsLoading"
                  :range="selectedRange"
                />
              </el-col>
            </el-row>
          </template>
          <el-empty v-else description="暂无可监控的云主机，请先前往 ECS 控制台创建实例" />
        </el-tab-pane>

        <el-tab-pane label="告警规则管理" name="rules">
          <div class="toolbar">
            <div class="filter-group">
              <el-select
                v-model="rulesQuery.ecsId"
                placeholder="全部云主机"
                clearable
                style="width: 200px"
                @change="handleRulesSearch"
              >
                <el-option
                  v-for="ecs in instances"
                  :key="ecs.id"
                  :label="ecs.instanceName"
                  :value="ecs.id"
                />
              </el-select>
              <el-select
                v-model="rulesQuery.metricName"
                placeholder="全部指标"
                clearable
                style="width: 180px"
                @change="handleRulesSearch"
              >
                <el-option
                  v-for="m in METRIC_OPTIONS"
                  :key="m.value"
                  :label="m.label"
                  :value="m.value"
                />
              </el-select>
              <el-select
                v-model="rulesQuery.enabled"
                placeholder="全部状态"
                clearable
                style="width: 120px"
                @change="handleRulesSearch"
              >
                <el-option label="已启用" :value="1" />
                <el-option label="已停用" :value="0" />
              </el-select>
            </div>

            <div class="action-group">
              <el-button
                type="warning"
                plain
                :icon="DataAnalysis"
                :loading="evaluating"
                @click="handleEvaluateNow"
              >
                立即检测
              </el-button>
              <el-button type="primary" :icon="Plus" @click="openCreateRuleDialog">
                新建告警规则
              </el-button>
            </div>
          </div>

          <el-table v-loading="rulesLoading" :data="rules" border stripe>
            <el-table-column label="规则名称" min-width="150" prop="name" />
            <el-table-column label="目标云主机" min-width="140">
              <template #default="{ row }">
                {{ row.ecsName || `ECS #${row.ecsId}` }}
              </template>
            </el-table-column>
            <el-table-column label="监控指标" min-width="140">
              <template #default="{ row }">
                <div>{{ row.metricLabel || row.metricName }}</div>
                <div class="sub-text">{{ row.metricName }}</div>
              </template>
            </el-table-column>
            <el-table-column label="触发条件" width="140">
              <template #default="{ row }">
                <el-tag type="info" size="small">
                  {{ OPERATOR_LABELS[row.comparisonOp] || row.comparisonOp }} {{ row.threshold }} {{ row.unit }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="级别" width="105">
              <template #default="{ row }">
                <el-tag :type="severityTagType(row.severity)" size="small">{{ row.severity }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="启用状态" width="100" align="center">
              <template #default="{ row }">
                <el-switch
                  :model-value="row.enabled"
                  @change="(val: string | number | boolean) => handleToggleRule(row, Boolean(val))"
                />
              </template>
            </el-table-column>
            <el-table-column label="更新时间" width="170" prop="updatedAt" />
            <el-table-column label="操作" width="130" fixed="right">
              <template #default="{ row }">
                <el-button size="small" type="primary" link @click="openEditRuleDialog(row)">
                  编辑
                </el-button>
                <el-button size="small" type="danger" link @click="handleDeleteRule(row)">
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination-wrap">
            <el-pagination
              v-model:current-page="rulesQuery.page"
              v-model:page-size="rulesQuery.size"
              layout="total, sizes, prev, pager, next"
              :total="rulesTotal"
              @current-change="loadRules"
              @size-change="handleRulesSearch"
            />
          </div>
        </el-tab-pane>

        <el-tab-pane name="alerts">
          <template #label>
            <span class="tab-badge-label">
              <el-icon><Bell /></el-icon>
              <span>站内告警记录</span>
              <el-badge
                v-if="alertStore.unreadCount > 0"
                :value="alertStore.unreadCount"
                :max="99"
                style="margin-left: 6px"
              />
            </span>
          </template>

          <div class="toolbar">
            <div class="filter-group">
              <el-select
                v-model="alertsQuery.status"
                placeholder="全部读取状态"
                clearable
                style="width: 140px"
                @change="handleAlertsSearch"
              >
                <el-option label="未读 (UNREAD)" value="UNREAD" />
                <el-option label="已读 (READ)" value="READ" />
              </el-select>
              <el-select
                v-model="alertsQuery.severity"
                placeholder="全部告警级别"
                clearable
                style="width: 140px"
                @change="handleAlertsSearch"
              >
                <el-option label="INFO" value="INFO" />
                <el-option label="WARNING" value="WARNING" />
                <el-option label="CRITICAL" value="CRITICAL" />
              </el-select>
              <el-select
                v-model="alertsQuery.handleStatus"
                placeholder="全部处理状态"
                clearable
                style="width: 140px"
                @change="handleAlertsSearch"
              >
                <el-option label="未处理" value="OPEN" />
                <el-option label="已确认" value="ACKNOWLEDGED" />
                <el-option label="已解决" value="RESOLVED" />
              </el-select>
              <el-select
                v-model="alertsQuery.ecsId"
                placeholder="全部云主机"
                clearable
                style="width: 190px"
                @change="handleAlertsSearch"
              >
                <el-option
                  v-for="ecs in instances"
                  :key="ecs.id"
                  :label="ecs.instanceName"
                  :value="ecs.id"
                />
              </el-select>
            </div>

            <div class="action-group">
              <el-button :icon="Refresh" @click="loadAlerts">刷新</el-button>
              <el-button
                type="primary"
                plain
                :icon="Check"
                :disabled="alertStore.unreadCount === 0"
                @click="handleMarkAllRead"
              >
                全部标为已读
              </el-button>
            </div>
          </div>

          <el-table v-loading="alertsLoading" :data="alerts" border stripe>
            <el-table-column label="状态" width="90" align="center">
              <template #default="{ row }">
                <el-tag :type="row.isRead ? 'info' : 'danger'" size="small">
                  {{ row.isRead ? '已读' : '未读' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="级别" width="105">
              <template #default="{ row }">
                <el-tag :type="severityTagType(row.severity)" size="small">{{ row.severity }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="规则 / 云主机" min-width="160">
              <template #default="{ row }">
                <div class="primary-text">{{ row.ruleName || `规则 #${row.ruleId}` }}</div>
                <div class="sub-text">{{ row.ecsName || `ECS #${row.ecsId}` }}</div>
              </template>
            </el-table-column>
            <el-table-column label="实测值 / 阈值" width="160">
              <template #default="{ row }">
                <strong>{{ row.currentValue }} {{ row.unit }}</strong>
                <span class="sub-text"> (阈值 {{ row.thresholdValue }} {{ row.unit }})</span>
              </template>
            </el-table-column>
            <el-table-column label="告警详情" min-width="230" prop="message" show-overflow-tooltip />
            <el-table-column label="处置状态" min-width="175">
              <template #default="{ row }">
                <el-tag
                  size="small"
                  :type="alertHandleTagType(row.handleStatus)"
                >
                  {{ alertHandleLabel(row.handleStatus) }}
                </el-tag>
                <div v-if="row.handledBy" class="sub-text">
                  {{ row.handledBy }} · {{ (row.handledAt || '').replace('T', ' ').slice(5, 16) }}
                </div>
                <div v-if="row.handleNote" class="sub-text" :title="row.handleNote">
                  {{ row.handleNote }}
                </div>
              </template>
            </el-table-column>
            <el-table-column label="触发时间" width="165" prop="triggeredAt" />
            <el-table-column label="操作" width="215" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.handleStatus !== 'ACKNOWLEDGED' && row.handleStatus !== 'RESOLVED'"
                  size="small"
                  type="primary"
                  link
                  @click="quickUpdateAlertHandle(row, 'ACKNOWLEDGED')"
                >
                  确认
                </el-button>
                <el-button
                  v-if="row.handleStatus !== 'RESOLVED'"
                  size="small"
                  type="success"
                  link
                  @click="openResolveDialog(row)"
                >
                  解决
                </el-button>
                <el-button
                  v-if="row.handleStatus === 'ACKNOWLEDGED' || row.handleStatus === 'RESOLVED'"
                  size="small"
                  type="warning"
                  link
                  @click="quickUpdateAlertHandle(row, 'OPEN')"
                >
                  重新打开
                </el-button>
                <el-button
                  v-if="!row.isRead"
                  size="small"
                  type="info"
                  link
                  @click="handleMarkRead(row)"
                >
                  标已读
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination-wrap">
            <el-pagination
              v-model:current-page="alertsQuery.page"
              v-model:page-size="alertsQuery.size"
              layout="total, sizes, prev, pager, next"
              :total="alertsTotal"
              @current-change="loadAlerts"
              @size-change="handleAlertsSearch"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <AlertRuleDialog
      v-model="ruleDialogVisible"
      :mode="ruleDialogMode"
      :rule="editingRule"
      :instances="instances"
      @saved="loadRules"
    />

    <el-dialog
      v-model="handleDialogVisible"
      title="标记告警为已解决"
      width="460px"
      destroy-on-close
    >
      <el-form label-width="88px">
        <el-form-item label="目标告警">
          <span>{{ handlingAlert?.ruleName || `告警 #${handlingAlert?.id}` }}</span>
        </el-form-item>
        <el-form-item label="处置备注">
          <el-input
            v-model="handleNoteInput"
            type="textarea"
            :rows="3"
            placeholder="可选，记录排查定位结论或已实施的恢复措施（最多 255 字）"
            maxlength="255"
            show-word-limit
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="handleDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="handleSubmitting" @click="confirmResolveAlert">确认解决</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.monitor-console {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.mock-load-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 14px;
  margin-bottom: 14px;
  background: #fdf6ec;
  border: 1px solid #faecd8;
  border-radius: 6px;
}
.mock-load-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.mock-load-label {
  font-size: 13px;
  font-weight: 600;
  color: #e6a23c;
}
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 14px;
}
.filter-group,
.action-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.tab-badge-label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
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
