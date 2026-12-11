<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import { ElMessage } from 'element-plus'
import { Download, Refresh, Share, WarningFilled } from '@element-plus/icons-vue'
import {
  fetchTopologyApi,
  type TopologyGraphResponse,
  type TopologyNodeItem
} from '@/api/analytics'
import { fetchAlertRecordsApi } from '@/api/monitor'
import { fetchSecurityComplianceApi } from '@/api/governance'
import PageBanner from '@/components/PageBanner.vue'
import EcsOverviewDrawer from '@/views/ecs/EcsOverviewDrawer.vue'

const router = useRouter()

const loading = ref(false)
const topologyData = ref<TopologyGraphResponse | null>(null)
const selectedCategories = ref<string[]>(['VPC', 'SUBNET', 'ECS', 'EVS', 'EIP'])
const selectedVpcId = ref<string>('ALL')
const layoutMode = ref<'force' | 'circular'>('force')
const detailDrawerVisible = ref(false)
const selectedNode = ref<TopologyNodeItem | null>(null)
const ecsOverviewVisible = ref(false)
const selectedEcsId = ref<number | null>(null)
const ecsOverviewRefreshKey = ref(0)
const openAlertCountsByEcsId = ref<Record<number, number>>({})
const highRiskByEcsId = ref<Record<number, string[]>>({})

const chartContainerRef = ref<HTMLElement | null>(null)
let chartInstance: echarts.ECharts | null = null
let resizeObserver: ResizeObserver | null = null

const categoryConfigs: Record<
  string,
  { label: string; color: string; symbol: string; symbolSize: number }
> = {
  VPC: { label: 'VPC 网络', color: '#242e42', symbol: 'roundRect', symbolSize: 50 },
  SUBNET: { label: '子网', color: '#3385b0', symbol: 'rect', symbolSize: 40 },
  ECS: { label: '云主机 ECS', color: '#55bc8a', symbol: 'circle', symbolSize: 46 },
  EVS: { label: '云硬盘 EVS', color: '#f5a623', symbol: 'diamond', symbolSize: 34 },
  EIP: { label: '弹性公网 IP', color: '#6c5ce7', symbol: 'triangle', symbolSize: 34 }
}

const relationLabels: Record<string, string> = {
  CONTAINS: '包含',
  HOSTS: '部署',
  ATTACHED_DISK: '挂载',
  BOUND_EIP: '绑定'
}

const metaFieldLabels: Record<string, string> = {
  cloudVpcId: '云端 VPC ID',
  cidrBlock: '网段 CIDR',
  region: '所属区域',
  vpcId: '所属 VPC ID',
  cloudSubnetId: '云端子网 ID',
  gatewayIp: '网关 IP',
  availabilityZone: '可用区',
  cloudInstanceId: '云端实例 ID',
  flavorId: '实例规格',
  vcpu: 'vCPU 核数',
  memoryGb: '内存容量 (GB)',
  systemDiskGb: '系统盘容量 (GB)',
  systemDiskType: '系统盘类型',
  privateIp: '私网 IP',
  publicIp: '公网 IP',
  leaseExpireAt: '租期到期时间',
  leaseAction: '到期处理策略',
  cloudVolumeId: '云端磁盘 ID',
  volumeType: '磁盘类型',
  sizeGb: '磁盘容量 (GB)',
  deviceName: '挂载设备路径',
  attachedEcsId: '挂载 ECS ID',
  cloudEipId: '云端 EIP ID',
  bandwidthMbps: '带宽上限 (Mbps)',
  chargeMode: '计费模式',
  boundEcsId: '绑定 ECS ID'
}

const categoryFilterOptions = [
  { value: 'VPC', label: 'VPC' },
  { value: 'SUBNET', label: '子网' },
  { value: 'ECS', label: '云主机 ECS' },
  { value: 'EVS', label: '云硬盘 EVS' },
  { value: 'EIP', label: '弹性公网 IP' }
]

const vpcFilterOptions = computed(() => {
  const nodes = topologyData.value?.nodes || []
  return nodes
    .filter((n) => n.category === 'VPC')
    .map((n) => ({ value: n.id, label: n.name }))
})

const filteredGraph = computed(() => {
  const raw = topologyData.value
  if (!raw) {
    return { nodes: [] as TopologyNodeItem[], links: [] as TopologyGraphResponse['links'] }
  }
  let candidateNodes = raw.nodes
  if (selectedVpcId.value !== 'ALL') {
    const allowedIds = new Set<string>([selectedVpcId.value])
    const adjacency = new Map<string, string[]>()
    for (const l of raw.links) {
      if (!adjacency.has(l.source)) adjacency.set(l.source, [])
      adjacency.get(l.source)!.push(l.target)
    }
    const queue = [selectedVpcId.value]
    while (queue.length > 0) {
      const current = queue.shift()!
      for (const next of adjacency.get(current) || []) {
        if (!allowedIds.has(next)) {
          allowedIds.add(next)
          queue.push(next)
        }
      }
    }
    candidateNodes = raw.nodes.filter((n) => allowedIds.has(n.id))
  }
  const catSet = new Set(selectedCategories.value)
  const nodes = candidateNodes.filter((n) => catSet.has(n.category))
  const idSet = new Set(nodes.map((n) => n.id))
  const links = raw.links.filter((l) => idSet.has(l.source) && idSet.has(l.target))
  return { nodes, links }
})

const selectedNodeMetaEntries = computed(() => {
  if (!selectedNode.value?.meta) return []
  return Object.entries(selectedNode.value.meta)
    .filter(([, val]) => val !== null && val !== undefined && val !== '')
    .map(([key, val]) => ({
      key,
      label: metaFieldLabels[key] || key,
      value: formatMetaValue(key, val)
    }))
})

function formatMetaValue(key: string, val: unknown): string {
  if (key === 'leaseExpireAt' && typeof val === 'string') {
    return val.replace('T', ' ').slice(0, 19)
  }
  if (key === 'leaseAction') {
    return val === 'DELETE' ? '到期自动释放 (DELETE)' : '到期自动关机 (STOP)'
  }
  if (key === 'chargeMode') {
    return val === 'bandwidth' ? '按固定带宽计费' : '按流量计费'
  }
  return String(val)
}

function statusTagType(status: string): 'success' | 'warning' | 'danger' | 'info' {
  if (status === 'RUNNING' || status === 'ACTIVE' || status === 'OK' || status === 'BOUND' || status === 'IN_USE') {
    return 'success'
  }
  if (status === 'ERROR') return 'danger'
  if (status === 'CREATING' || status === 'DELETING' || status === 'REBOOTING') return 'warning'
  return 'info'
}

function buildTooltipHtml(node: TopologyNodeItem): string {
  const cfg = categoryConfigs[node.category]
  const lines = [
    `<strong>${node.name}</strong> (${cfg?.label || node.category})`,
    `状态：${node.status}`
  ]
  const openAlerts = node.category === 'ECS' ? (openAlertCountsByEcsId.value[node.resourceId] || 0) : 0
  const riskNotes = node.category === 'ECS' ? (highRiskByEcsId.value[node.resourceId] || []) : []
  if (node.unreadAlertCount > 0 || openAlerts > 0) {
    lines.push(`<span style="color:#ca2621;font-weight:600">未读/待处置告警：${Math.max(node.unreadAlertCount, openAlerts)} 条</span>`)
  }
  if (riskNotes.length > 0) {
    lines.push(`<span style="color:#ca2621;font-weight:600">安全合规风险：${riskNotes.join('、')}</span>`)
  }
  const meta = node.meta || {}
  if (meta.cidrBlock) lines.push(`CIDR：${meta.cidrBlock}`)
  if (meta.privateIp) lines.push(`私网 IP：${meta.privateIp}`)
  if (meta.publicIp) lines.push(`公网 IP：${meta.publicIp}`)
  if (meta.flavorId) lines.push(`规格：${meta.flavorId} (${meta.vcpu ?? '-'}C/${meta.memoryGb ?? '-'}G)`)
  if (meta.sizeGb) lines.push(`容量：${meta.sizeGb} GB`)
  if (meta.bandwidthMbps) lines.push(`带宽：${meta.bandwidthMbps} Mbps`)
  lines.push(
    node.category === 'ECS'
      ? '<span style="color:#329dce;font-size:11px">点击节点打开 720px ECS 全景抽屉</span>'
      : '<span style="color:#909399;font-size:11px">点击节点查看详情与跳转</span>'
  )
  return lines.join('<br/>')
}

function ensureChart(): echarts.ECharts | null {
  if (!chartContainerRef.value) return null
  if (!chartInstance) {
    chartInstance = echarts.init(chartContainerRef.value)
    chartInstance.on('click', (params) => {
      if (params.dataType === 'node' && params.data && typeof params.data === 'object') {
        const rawNode = (params.data as { rawNode?: TopologyNodeItem }).rawNode
        if (rawNode) {
          if (rawNode.category === 'ECS' && rawNode.resourceId) {
            selectedEcsId.value = rawNode.resourceId
            ecsOverviewRefreshKey.value++
            ecsOverviewVisible.value = true
          } else {
            selectedNode.value = rawNode
            detailDrawerVisible.value = true
          }
        }
      }
    })
  }
  return chartInstance
}

function renderTopologyChart() {
  const { nodes, links } = filteredGraph.value
  if (nodes.length === 0) {
    if (chartInstance) {
      chartInstance.clear()
    }
    return
  }

  const chart = ensureChart()
  if (!chart) return

  const categoryKeys = ['VPC', 'SUBNET', 'ECS', 'EVS', 'EIP']
  const categories = categoryKeys.map((key) => ({
    name: categoryConfigs[key].label,
    itemStyle: { color: categoryConfigs[key].color }
  }))

  const chartNodes = nodes.map((n) => {
    const cfg = categoryConfigs[n.category] ?? {
      label: n.category,
      color: '#909399',
      symbol: 'circle',
      symbolSize: 36
    }
    const openAlerts = n.category === 'ECS' ? (openAlertCountsByEcsId.value[n.resourceId] || 0) : 0
    const hasRisk = n.category === 'ECS' && (highRiskByEcsId.value[n.resourceId]?.length ?? 0) > 0
    const alertBadgeCount = Math.max(n.unreadAlertCount || 0, openAlerts)
    const isAlerting = n.category === 'ECS' && (alertBadgeCount > 0 || hasRisk)
    return {
      id: n.id,
      name: n.name,
      category: categoryKeys.indexOf(n.category),
      symbol: cfg.symbol,
      symbolSize: isAlerting ? cfg.symbolSize + 8 : cfg.symbolSize,
      draggable: true,
      rawNode: n,
      itemStyle: isAlerting
        ? {
            color: '#fdecec',
            borderColor: '#ca2621',
            borderWidth: 3,
            shadowBlur: 14,
            shadowColor: 'rgba(202, 38, 33, 0.45)'
          }
        : {
            color: cfg.color,
            borderColor: '#ffffff',
            borderWidth: 2
          },
      label: {
        show: true,
        position: 'bottom' as const,
        color: isAlerting ? '#ca2621' : '#242e42',
        fontWeight: isAlerting ? ('bold' as const) : ('normal' as const),
        fontSize: 12,
        formatter: () => {
          if (alertBadgeCount > 0) return `${n.name} [告警 ${alertBadgeCount}]`
          if (hasRisk) return `${n.name} [风险]`
          return n.name
        }
      }
    }
  })

  const chartLinks = links.map((l) => ({
    source: l.source,
    target: l.target,
    relation: l.relation,
    label: {
      show: true,
      formatter: relationLabels[l.relation] || l.relation,
      fontSize: 11,
      color: '#909399'
    },
    lineStyle: {
      color: l.relation === 'BOUND_EIP' ? '#6c5ce7' : '#c0c4cc',
      width: 1.6,
      curveness: layoutMode.value === 'circular' ? 0.2 : 0.08
    }
  }))

  const option: echarts.EChartsOption = {
    tooltip: {
      trigger: 'item',
      backgroundColor: 'rgba(255, 255, 255, 0.96)',
      borderColor: '#dcdfe6',
      textStyle: { color: '#303133', fontSize: 12 },
      formatter: (params: unknown) => {
        const p = params as { dataType?: string; data?: { rawNode?: TopologyNodeItem; relation?: string; source?: string; target?: string } }
        if (p.dataType === 'node' && p.data?.rawNode) {
          return buildTooltipHtml(p.data.rawNode)
        }
        if (p.dataType === 'edge' && p.data?.relation) {
          return `关联关系：${relationLabels[p.data.relation] || p.data.relation}`
        }
        return ''
      }
    },
    legend: [
      {
        data: categories.map((c) => c.name),
        top: 8,
        left: 12
      }
    ],
    series: [
      {
        name: 'IaaS 资源拓扑',
        type: 'graph',
        layout: layoutMode.value,
        data: chartNodes,
        links: chartLinks,
        categories,
        roam: true,
        draggable: true,
        edgeSymbol: ['none', 'arrow'],
        edgeSymbolSize: [4, 9],
        emphasis: {
          focus: 'adjacency',
          lineStyle: { width: 3 }
        },
        force: {
          repulsion: 460,
          edgeLength: [110, 190],
          gravity: 0.08
        },
        circular: {
          rotateLabel: false
        }
      }
    ]
  }

  chart.setOption(option, true)
  chart.resize()
}

async function loadTopology() {
  loading.value = true
  try {
    const [topoRes, alertRes, secRes] = await Promise.allSettled([
      fetchTopologyApi(),
      fetchAlertRecordsApi({ page: 1, size: 100, handleStatus: 'OPEN' }, true),
      fetchSecurityComplianceApi()
    ])
    if (topoRes.status === 'fulfilled') {
      topologyData.value = topoRes.value
      if (
        selectedVpcId.value !== 'ALL' &&
        !topoRes.value.nodes.some((n) => n.id === selectedVpcId.value)
      ) {
        selectedVpcId.value = 'ALL'
      }
    }
    const alertMap: Record<number, number> = {}
    if (alertRes.status === 'fulfilled') {
      for (const rec of alertRes.value.records || []) {
        if (rec.ecsId) {
          alertMap[rec.ecsId] = (alertMap[rec.ecsId] || 0) + 1
        }
      }
    }
    openAlertCountsByEcsId.value = alertMap

    const riskMap: Record<number, string[]> = {}
    if (secRes.status === 'fulfilled') {
      for (const finding of secRes.value.findings || []) {
        if (finding.resourceType === 'ECS' && finding.resourceId) {
          if (!riskMap[finding.resourceId]) riskMap[finding.resourceId] = []
          riskMap[finding.resourceId].push(finding.title)
        }
      }
    }
    highRiskByEcsId.value = riskMap

    await nextTick()
    renderTopologyChart()
  } finally {
    loading.value = false
  }
}

function exportTopologyPng() {
  if (!chartInstance) {
    ElMessage.warning('拓扑画布尚未就绪')
    return
  }
  const url = chartInstance.getDataURL({
    type: 'png',
    pixelRatio: 2,
    backgroundColor: '#ffffff'
  })
  const link = document.createElement('a')
  link.href = url
  link.download = 'iaas-topology.png'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  ElMessage.success('已导出高清拓扑图 iaas-topology.png')
}

function goModule(path: string) {
  detailDrawerVisible.value = false
  void router.push(path)
}

function goNodeAlerts() {
  detailDrawerVisible.value = false
  void router.push({
    path: '/monitor',
    query: {
      tab: 'alerts',
      ecsId: selectedNode.value ? String(selectedNode.value.resourceId) : undefined
    }
  })
}

watch(
  [() => selectedCategories.value, () => layoutMode.value, () => selectedVpcId.value],
  async () => {
    await nextTick()
    renderTopologyChart()
  },
  { deep: true }
)

onMounted(async () => {
  if (chartContainerRef.value) {
    resizeObserver = new ResizeObserver((entries) => {
      const entry = entries[0]
      if (!entry || !chartInstance) return
      const { width, height } = entry.contentRect
      if (width > 0 && height > 0) {
        chartInstance.resize()
      }
    })
    resizeObserver.observe(chartContainerRef.value)
  }
  await loadTopology()
})

onBeforeUnmount(() => {
  if (resizeObserver) {
    resizeObserver.disconnect()
    resizeObserver = null
  }
  if (chartInstance) {
    chartInstance.dispose()
    chartInstance = null
  }
})
</script>

<template>
  <div class="topology-page">
    <PageBanner
      title="IaaS 云资源关联拓扑图"
      description="直观呈现 VPC → 子网 → 云主机 ECS ↔ EVS 云硬盘 / EIP 公网 IP 的实时关联与告警健康状态"
      :icon="Share"
    >
      <template v-if="topologyData" #extra>
        <div class="summary-badges">
          <el-tag type="primary" effect="plain">VPC {{ topologyData.summary.vpcCount }}</el-tag>
          <el-tag type="info" effect="plain">子网 {{ topologyData.summary.subnetCount }}</el-tag>
          <el-tag type="success" effect="plain">ECS {{ topologyData.summary.ecsCount }}</el-tag>
          <el-tag type="warning" effect="plain">EVS {{ topologyData.summary.evsCount }}</el-tag>
          <el-tag effect="plain">EIP {{ topologyData.summary.eipCount }}</el-tag>
          <el-tag :type="topologyData.summary.alertingEcsCount > 0 ? 'danger' : 'info'" effect="dark">
            <el-icon v-if="topologyData.summary.alertingEcsCount > 0" style="vertical-align: middle; margin-right: 3px">
              <WarningFilled />
            </el-icon>
            告警主机 {{ topologyData.summary.alertingEcsCount }}
          </el-tag>
        </div>
      </template>
    </PageBanner>

    <el-card shadow="never">

      <div class="control-bar">
        <div class="filter-left">
          <el-select v-model="selectedVpcId" size="small" style="width: 170px">
            <el-option label="全部 VPC" value="ALL" />
            <el-option
              v-for="vpc in vpcFilterOptions"
              :key="vpc.value"
              :label="vpc.label"
              :value="vpc.value"
            />
          </el-select>
          <span class="control-label">节点类型：</span>
          <el-checkbox-group v-model="selectedCategories" size="small">
            <el-checkbox-button v-for="opt in categoryFilterOptions" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </el-checkbox-button>
          </el-checkbox-group>
          <span class="risk-legend">
            <i class="risk-dot" /> 存在告警或高危风险
          </span>
        </div>

        <div class="control-right">
          <el-radio-group v-model="layoutMode" size="small">
            <el-radio-button value="force">力导向布局</el-radio-button>
            <el-radio-button value="circular">环形布局</el-radio-button>
          </el-radio-group>
          <el-button
            size="small"
            :icon="Download"
            :disabled="filteredGraph.nodes.length === 0"
            @click="exportTopologyPng"
          >
            导出高清 PNG
          </el-button>
          <el-button size="small" :icon="Refresh" :loading="loading" @click="loadTopology">
            刷新拓扑
          </el-button>
        </div>
      </div>

      <div v-loading="loading" class="canvas-wrapper">
        <div
          v-show="filteredGraph.nodes.length > 0"
          ref="chartContainerRef"
          class="topology-canvas"
        />
        <el-empty
          v-if="!loading && filteredGraph.nodes.length === 0"
          description="当前筛选条件下暂无可展示的云资源节点"
          style="padding: 80px 0"
        >
          <el-button type="primary" @click="goModule('/ecs')">前往创建 ECS 云主机</el-button>
          <el-button @click="goModule('/network')">前往配置 VPC 网络</el-button>
        </el-empty>
      </div>
    </el-card>

    <el-drawer
      v-model="detailDrawerVisible"
      :title="`资源节点详情 - ${selectedNode?.name || ''}`"
      size="420px"
    >
      <template v-if="selectedNode">
        <el-alert
          v-if="selectedNode.unreadAlertCount > 0"
          :title="`该云主机存在 ${selectedNode.unreadAlertCount} 条未读监控告警，请及时前往告警中心排查。`"
          type="error"
          show-icon
          :closable="false"
          style="margin-bottom: 16px"
        />

        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="节点 ID">{{ selectedNode.id }}</el-descriptions-item>
          <el-descriptions-item label="资源名称">{{ selectedNode.name }}</el-descriptions-item>
          <el-descriptions-item label="资源类型">
            <el-tag size="small">{{ categoryConfigs[selectedNode.category]?.label || selectedNode.category }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="运行状态">
            <el-tag size="small" :type="statusTagType(selectedNode.status)">{{ selectedNode.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item
            v-for="entry in selectedNodeMetaEntries"
            :key="entry.key"
            :label="entry.label"
          >
            {{ entry.value }}
          </el-descriptions-item>
        </el-descriptions>

        <div class="drawer-actions">
          <el-button type="primary" @click="goModule(selectedNode.routePath)">
            前往对应控制台 ({{ selectedNode.routePath }})
          </el-button>
          <el-button
            v-if="selectedNode.unreadAlertCount > 0"
            type="danger"
            plain
            @click="goNodeAlerts"
          >
            查看未读告警 ({{ selectedNode.unreadAlertCount }})
          </el-button>
        </div>
      </template>
    </el-drawer>

    <EcsOverviewDrawer
      v-model="ecsOverviewVisible"
      :ecs-id="selectedEcsId"
      :refresh-key="ecsOverviewRefreshKey"
      @synced="loadTopology"
      @open-connect-guide="() => goModule('/ecs')"
      @open-resize="() => goModule('/ecs')"
      @open-os-dialog="() => goModule('/ecs')"
      @open-reset-password="() => goModule('/ecs')"
      @open-create-image="() => goModule('/ecs')"
      @reboot="() => goModule('/ecs')"
    />
  </div>
</template>

<style scoped>
.topology-page {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.top-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.title-wrap {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
}

.page-sub {
  font-size: 12px;
  color: #909399;
}

.summary-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.control-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 14px;
  padding-bottom: 12px;
  border-bottom: 1px solid #ebeef5;
}

.filter-left,
.control-right {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.control-label {
  font-size: 13px;
  color: #606266;
}

.risk-legend {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #ca2621;
  font-weight: 500;
}

.risk-dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #fdecec;
  border: 2px solid #ca2621;
}

.canvas-wrapper {
  min-height: 540px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  background: #fafcff;
}

.topology-canvas {
  width: 100%;
  height: 560px;
}

.drawer-actions {
  margin-top: 20px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
</style>
