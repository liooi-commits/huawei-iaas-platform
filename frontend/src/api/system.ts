import { request, type PageResult } from './request'

export interface HealthInfoResponse {
  status: string
  cloudMode: string
  region?: string
  appName?: string
  timestamp?: number
}

export interface CloudRegionStatusItem {
  regionId: string
  displayName: string
  projectId: string | null
  projectName: string | null
  projectSource: 'CONFIGURED' | 'IAM_AUTO_DISCOVERED' | 'UNAVAILABLE' | string
  active: boolean
  available: boolean
}

export interface CloudConnectivityServiceProbe {
  serviceName: string
  status: 'UP' | 'MOCK' | 'WARN' | 'DOWN' | string
  latencyMs: number
  message: string
  diagnosticCategory?: string
  remediationHint?: string
}

export interface CloudConnectivityResult {
  cloudMode: string
  region: string
  projectIdConfigured: boolean
  akConfigured: boolean
  skConfigured: boolean
  overallStatus: 'UP' | 'HEALTHY' | 'MOCK_READY' | 'DEGRADED' | 'DOWN' | string
  diagnosticSummary?: string
  checkedAt: string
  totalLatencyMs: number
  discoveredProjectCount?: number
  matchedProjectId?: string | null
  availableRegions?: string[]
  projectIdSource?: 'CONFIGURED' | 'IAM_AUTO_DISCOVERED' | 'MISSING' | string
  services: CloudConnectivityServiceProbe[]
}

export interface CloudResourceSyncRequest {
  resourceTypes?: string[]
  ownerUserId?: number
}

export interface ResourceSyncDetailItem {
  resourceType: string
  wave?: number
  discovered: number
  imported: number
  updated: number
  skipped: number
  failed: number
  truncated?: boolean
  status: 'PENDING' | 'RUNNING' | 'SUCCESS' | 'FAILED' | string
  errorCategory?: string | null
  errorMessage?: string | null
}

export interface CloudResourceSyncResult {
  taskId?: string
  status?: string
  progressPercent?: number
  currentWave?: number
  truncated?: boolean
  cloudMode: string
  region: string
  ownerUserId: number
  syncedAt: string
  totalDiscovered: number
  totalImported: number
  totalUpdated: number
  totalSkipped: number
  totalFailed: number
  details: ResourceSyncDetailItem[]
}

export interface CloudSyncTaskResult {
  taskId: string
  status: 'RUNNING' | 'COMPLETED' | 'PARTIAL_SUCCESS' | 'FAILED' | string
  progressPercent: number
  currentWave: number
  totalWaves: number
  cloudMode: string
  region: string
  ownerUserId: number
  startedAt: string
  finishedAt?: string | null
  totalDiscovered: number
  totalImported: number
  totalUpdated: number
  totalSkipped: number
  totalFailed: number
  truncated: boolean
  errorMessage?: string | null
  details: ResourceSyncDetailItem[]
}

export interface CloudApiLogItem {
  id: number
  serviceName: string
  operation: string
  region?: string | null
  cloudMode: string
  success: boolean
  httpStatus?: number | null
  errorCode?: string | null
  errorCategory?: string | null
  errorMessage?: string | null
  requestId?: string | null
  retryCount: number
  latencyMs: number
  triggeredBy?: string | null
  createdAt: string
}

export interface CloudApiLogQuery {
  pageNum?: number
  pageSize?: number
  serviceName?: string
  success?: boolean
  keyword?: string
  startTime?: string
  endTime?: string
}

export function fetchHealthInfoApi() {
  return request<HealthInfoResponse>({
    url: '/health',
    method: 'GET',
    silent: true
  })
}

export function fetchCloudRegionsApi(silent = true) {
  return request<CloudRegionStatusItem[]>({
    url: '/system/cloud-regions',
    method: 'GET',
    silent
  })
}

export function checkCloudConnectivityApi() {
  return request<CloudConnectivityResult>({
    url: '/system/cloud-connectivity',
    method: 'POST'
  })
}

export function syncCloudResourcesApi(payload?: CloudResourceSyncRequest) {
  return request<CloudResourceSyncResult>({
    url: '/system/cloud-sync',
    method: 'POST',
    data: payload ?? {}
  })
}

export function startAsyncCloudSyncApi(payload?: CloudResourceSyncRequest) {
  return request<CloudSyncTaskResult>({
    url: '/system/cloud-sync/async',
    method: 'POST',
    data: payload ?? {},
    silent: true
  })
}

export function fetchAsyncCloudSyncTaskApi(taskId: string, silent = true) {
  return request<CloudSyncTaskResult>({
    url: `/system/cloud-sync/${encodeURIComponent(taskId)}`,
    method: 'GET',
    silent
  })
}

export function fetchCloudApiLogsApi(params: CloudApiLogQuery) {
  return request<PageResult<CloudApiLogItem>>({
    url: '/system/cloud-api-logs',
    method: 'GET',
    params
  })
}
