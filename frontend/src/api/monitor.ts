import { request, type PageResult } from './request'

export type MetricName =
  | 'cpu_util'
  | 'disk_read_bytes_rate'
  | 'disk_write_bytes_rate'
  | 'network_incoming_bytes_rate'
  | 'network_outgoing_bytes_rate'

export type MetricRange = '15m' | '1h' | '6h' | '24h'
export type ComparisonOperator = 'GT' | 'GTE' | 'LT' | 'LTE'
export type AlertSeverity = 'INFO' | 'WARNING' | 'CRITICAL'

export interface MetricDatapoint {
  timestamp: number
  value: number | null
}

export interface MetricSeries {
  metricName: MetricName | string
  label: string
  unit: string
  latestValue: number
  avgValue: number
  maxValue: number
  datapoints: MetricDatapoint[]
}

export interface EcsMetricsResponse {
  ecsId: number
  cloudInstanceId: string
  instanceName: string
  status: string
  range: MetricRange | string
  fetchedAt: string
  createdAt?: string | null
  monitoringStartAt?: string | null
  mockLoadProfile?: string
  metrics: MetricSeries[]
}

export type MockLoadProfileType = 'NORMAL' | 'CPU_SPIKE' | 'DISK_IO_SPIKE' | 'NET_SPIKE'

export interface MockLoadProfileResponse {
  ecsId: number
  profile: MockLoadProfileType | string
  mockModeEnabled: boolean
}

export interface AlertRuleItem {
  id: number
  userId: number
  ownerUsername?: string
  name: string
  ecsId: number
  ecsName?: string
  metricName: MetricName | string
  metricLabel?: string
  unit?: string
  comparisonOp: ComparisonOperator | string
  threshold: number
  severity: AlertSeverity | string
  periodSeconds: number
  enabled: boolean
  createdAt?: string
  updatedAt?: string
}

export interface AlertRuleCreatePayload {
  name: string
  ecsId: number
  metricName: MetricName | string
  comparisonOp: ComparisonOperator
  threshold: number
  severity?: AlertSeverity
  periodSeconds?: number
  enabled?: boolean
}

export interface AlertRuleUpdatePayload {
  name?: string
  metricName?: MetricName | string
  comparisonOp?: ComparisonOperator
  threshold?: number
  severity?: AlertSeverity
  periodSeconds?: number
  enabled?: boolean
}

export type AlertHandleStatus = 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED'

export interface AlertRecordItem {
  id: number
  ruleId: number
  ruleName?: string
  userId: number
  ownerUsername?: string
  ecsId: number
  ecsName?: string
  metricName: MetricName | string
  metricLabel?: string
  unit?: string
  currentValue: number
  thresholdValue: number
  severity: AlertSeverity | string
  message: string
  isRead: boolean
  handleStatus?: AlertHandleStatus | string
  handledBy?: string | null
  handleNote?: string | null
  handledAt?: string | null
  triggeredAt: string
}

export interface AlertEvaluateResult {
  evaluatedRules: number
  triggeredAlerts: number
}

export interface UnreadAlertCountResponse {
  unreadCount: number
}

export const METRIC_OPTIONS: Array<{
  value: MetricName
  label: string
  unit: string
}> = [
  { value: 'cpu_util', label: 'CPU 利用率', unit: '%' },
  { value: 'disk_read_bytes_rate', label: '磁盘读速率', unit: 'KB/s' },
  { value: 'disk_write_bytes_rate', label: '磁盘写速率', unit: 'KB/s' },
  { value: 'network_incoming_bytes_rate', label: '网络入带宽', unit: 'KB/s' },
  { value: 'network_outgoing_bytes_rate', label: '网络出带宽', unit: 'KB/s' }
]

export const OPERATOR_LABELS: Record<string, string> = {
  GT: '>',
  GTE: '>=',
  LT: '<',
  LTE: '<='
}

export function fetchEcsMetricsApi(
  ecsId: number,
  params: { range?: MetricRange; forceRefresh?: boolean } = {}
) {
  return request<EcsMetricsResponse>({
    url: `/monitor/ecs/${ecsId}/metrics`,
    method: 'GET',
    params
  })
}

export function fetchAlertRulesApi(params: {
  page?: number
  size?: number
  ecsId?: number
  metricName?: string
  enabled?: number
}) {
  return request<PageResult<AlertRuleItem>>({
    url: '/monitor/alert-rules',
    method: 'GET',
    params
  })
}

export function createAlertRuleApi(data: AlertRuleCreatePayload) {
  return request<AlertRuleItem>({
    url: '/monitor/alert-rules',
    method: 'POST',
    data
  })
}

export function updateAlertRuleApi(id: number, data: AlertRuleUpdatePayload) {
  return request<AlertRuleItem>({
    url: `/monitor/alert-rules/${id}`,
    method: 'PUT',
    data
  })
}

export function deleteAlertRuleApi(id: number) {
  return request<void>({
    url: `/monitor/alert-rules/${id}`,
    method: 'DELETE'
  })
}

export function evaluateAlertRulesApi() {
  return request<AlertEvaluateResult>({
    url: '/monitor/alert-rules/evaluate',
    method: 'POST'
  })
}

export function fetchAlertRecordsApi(
  params: {
    page?: number
    size?: number
    isRead?: number
    status?: string
    severity?: string
    ecsId?: number
    handleStatus?: string
  },
  silent = false
) {
  return request<PageResult<AlertRecordItem>>({
    url: '/monitor/alerts',
    method: 'GET',
    params,
    silent
  })
}

export function handleAlertApi(
  id: number,
  data: { handleStatus: AlertHandleStatus; handleNote?: string }
) {
  return request<AlertRecordItem>({
    url: `/monitor/alerts/${id}/handle`,
    method: 'PUT',
    data
  })
}

export function fetchUnreadAlertCountApi(silent = true) {
  return request<UnreadAlertCountResponse>({
    url: '/monitor/alerts/unread-count',
    method: 'GET',
    silent
  })
}

export function markAlertReadApi(id: number) {
  return request<void>({
    url: `/monitor/alerts/${id}/read`,
    method: 'PUT'
  })
}

export function markAllAlertsReadApi() {
  return request<{ updatedCount: number }>({
    url: '/monitor/alerts/read-all',
    method: 'PUT'
  })
}

export function fetchMockLoadProfileApi(ecsId: number, silent = true) {
  return request<MockLoadProfileResponse>({
    url: `/monitor/ecs/${ecsId}/mock-load`,
    method: 'GET',
    silent
  })
}

export function injectMockLoadApi(ecsId: number, profile: MockLoadProfileType) {
  return request<MockLoadProfileResponse>({
    url: `/monitor/ecs/${ecsId}/mock-load`,
    method: 'POST',
    data: { profile }
  })
}

export const fetchMockLoadProfile = fetchMockLoadProfileApi
export const injectMockLoad = injectMockLoadApi
