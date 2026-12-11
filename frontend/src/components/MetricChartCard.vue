<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts'
import type { MetricDatapoint } from '@/api/monitor'

export interface ChartSeriesInput {
  name: string
  data: MetricDatapoint[]
  color?: string
  area?: boolean
}

const props = defineProps<{
  title: string
  unit: string
  series: ChartSeriesInput[]
  yAxisMax?: number
  loading?: boolean
  range?: string
}>()

const chartContainerRef = ref<HTMLDivElement | null>(null)
let chartInstance: echarts.ECharts | null = null
let resizeObserver: ResizeObserver | null = null

const summaries = computed(() =>
  props.series.map((s) => {
    const values = s.data
      .map((d) => d.value)
      .filter((v): v is number => v !== null && v !== undefined && Number.isFinite(v))
    if (values.length === 0) {
      return { name: s.name, latest: null as number | null, avg: null as number | null, max: null as number | null, color: s.color || '#55bc8a' }
    }
    const latest = values[values.length - 1]
    const sum = values.reduce((acc, v) => acc + v, 0)
    const max = Math.max(...values)
    return {
      name: s.name,
      latest: Number(latest.toFixed(2)),
      avg: Number((sum / values.length).toFixed(2)),
      max: Number(max.toFixed(2)),
      color: s.color || '#55bc8a'
    }
  })
)

function formatTimestamp(ts: number): string {
  const d = new Date(ts)
  const pad = (n: number) => String(n).padStart(2, '0')
  const hhmm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  if (props.range === '24h') {
    return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${hhmm}`
  }
  return hhmm
}

function renderChart() {
  if (!chartInstance) return
  const baseTimestamps = props.series[0]?.data?.map((d) => d.timestamp) ?? []
  const labels = baseTimestamps.map(formatTimestamp)

  const option: echarts.EChartsOption = {
    tooltip: {
      trigger: 'axis',
      backgroundColor: 'rgba(255, 255, 255, 0.96)',
      borderColor: '#e3e9ef',
      textStyle: { color: '#242e42', fontSize: 12 },
      valueFormatter: (val) =>
        val === null || val === undefined ? '暂无数据（实例未创建）' : `${val} ${props.unit}`
    },
    legend: {
      show: props.series.length > 1,
      top: 0,
      right: 6,
      itemWidth: 14,
      itemHeight: 8,
      textStyle: { fontSize: 12, color: '#5f708a' }
    },
    grid: {
      top: props.series.length > 1 ? 34 : 18,
      left: 14,
      right: 18,
      bottom: 10,
      containLabel: true
    },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: labels,
      axisLine: { lineStyle: { color: '#e3e9ef' } },
      axisLabel: { color: '#79879c', fontSize: 11 }
    },
    yAxis: {
      type: 'value',
      min: 0,
      max: props.yAxisMax,
      splitLine: { lineStyle: { type: 'dashed', color: '#eff4f9' } },
      axisLabel: {
        color: '#79879c',
        fontSize: 11,
        formatter: `{value} ${props.unit}`
      }
    },
    series: props.series.map((s) => {
      const color = s.color || '#55bc8a'
      return {
        name: s.name,
        type: 'line',
        smooth: true,
        connectNulls: false,
        showSymbol: false,
        symbolSize: 6,
        lineStyle: { width: 2, color },
        itemStyle: { color },
        areaStyle: s.area
          ? {
              color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
                { offset: 0, color: `${color}55` },
                { offset: 1, color: `${color}08` }
              ])
            }
          : undefined,
        data: s.data.map((d) => d.value)
      }
    })
  }

  chartInstance.setOption(option, true)
}

onMounted(() => {
  if (!chartContainerRef.value) return
  chartInstance = echarts.init(chartContainerRef.value)
  renderChart()

  resizeObserver = new ResizeObserver((entries) => {
    const entry = entries[0]
    if (!entry || !chartInstance) return
    const { width, height } = entry.contentRect
    if (width > 0 && height > 0) {
      chartInstance.resize()
    }
  })
  resizeObserver.observe(chartContainerRef.value)
})

watch(
  [() => props.series, () => props.yAxisMax, () => props.range],
  () => {
    renderChart()
  },
  { deep: true }
)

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
  <el-card shadow="never" class="metric-card">
    <template #header>
      <div class="metric-header">
        <div>
          <span class="metric-title">{{ title }}</span>
          <el-tag size="small" type="info" style="margin-left: 8px">{{ unit }}</el-tag>
        </div>
        <div class="kpi-row">
          <span v-for="item in summaries" :key="item.name" class="kpi-item">
            <span class="dot" :style="{ backgroundColor: item.color }" />
            <span v-if="summaries.length > 1" class="kpi-name">{{ item.name }}:</span>
            <strong>{{ item.latest ?? '--' }}</strong>
            <span class="kpi-sub">(均 {{ item.avg ?? '--' }} / 峰 {{ item.max ?? '--' }})</span>
          </span>
        </div>
      </div>
    </template>

    <div v-loading="loading" class="chart-wrap">
      <div ref="chartContainerRef" class="chart-canvas" />
    </div>
  </el-card>
</template>

<style scoped>
.metric-card {
  margin-bottom: 14px;
}
.metric-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.metric-title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}
.kpi-row {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  font-size: 12px;
  color: #606266;
}
.kpi-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}
.kpi-name {
  color: #606266;
}
.kpi-sub {
  color: #909399;
}
.chart-wrap {
  width: 100%;
  height: 260px;
}
.chart-canvas {
  width: 100%;
  height: 100%;
}
</style>
