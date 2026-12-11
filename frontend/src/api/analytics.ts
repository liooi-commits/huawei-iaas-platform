import { request } from './request'

export type PricingSourceType = 'HUAWEICLOUD_BSS' | 'LOCAL_REFERENCE'

export interface CostEstimateRequest {
  vcpu: number
  memoryGb: number
  systemDiskGb?: number
  systemDiskType?: 'GPSSD' | 'SSD' | 'SAS' | string
  autoMatchOfficialFlavor?: boolean
}

export interface CostEstimateResponse {
  resolvedFlavor: string
  resolvedVcpu: number
  resolvedMemoryGb: number
  officialMatch: boolean
  cloudMode: string
  compatibleWithCurrentMode: boolean
  compatibilityHint: string
  computeHourly: number
  diskHourly: number
  hourlyCost: number
  dailyCost: number
  monthlyCost: number
  pricingSource?: PricingSourceType
  pricingSourceLabel?: string
  pricingNote?: string
  fallbackReason?: string | null
}

export interface TopCostInstanceItem {
  ecsId: number
  name: string
  flavor: string
  status: string
  hourlyCost: number
  dailyCost: number
  autoShutdownEnabled: boolean
  savedIdleHours: number
}

export interface CostOverviewResponse {
  runningEcsCount: number
  stoppedEcsCount: number
  autoShutdownProtectedCount: number
  leaseProtectedCount: number
  computeHourlyCost: number
  storageHourlyCost: number
  networkHourlyCost: number
  currentHourlyCost: number
  estimatedDailyCost: number
  estimatedMonthlyCost: number
  totalSavedIdleHours: number
  totalSavedCost: number
  pricingSource?: PricingSourceType
  pricingSourceLabel?: string
  pricingNote?: string
  fallbackReason?: string | null
  topCostInstances: TopCostInstanceItem[]
}

export interface TopologyNodeItem {
  id: string
  resourceId: number
  name: string
  category: 'VPC' | 'SUBNET' | 'ECS' | 'EVS' | 'EIP' | string
  status: string
  unreadAlertCount: number
  routePath: string
  meta: Record<string, unknown>
}

export interface TopologyLinkItem {
  source: string
  target: string
  relation: string
}

export interface TopologySummary {
  vpcCount: number
  subnetCount: number
  ecsCount: number
  evsCount: number
  eipCount: number
  alertingEcsCount: number
}

export interface TopologyGraphResponse {
  nodes: TopologyNodeItem[]
  links: TopologyLinkItem[]
  summary: TopologySummary
}

export type AccountBalanceStatus = 'AVAILABLE' | 'UNAVAILABLE' | 'PERMISSION_DENIED' | 'MOCK_MODE'

export interface CloudAccountBalanceResponse {
  status: AccountBalanceStatus | string
  availableAmount: number | null
  currency: string | null
  message: string
  fromCache: boolean
  updatedAt: string
}

export function estimateCostApi(data: CostEstimateRequest, silent = true) {
  return request<CostEstimateResponse>({
    url: '/analytics/cost-estimate',
    method: 'POST',
    data,
    silent
  })
}

export function fetchCostOverviewApi(silent = false) {
  return request<CostOverviewResponse>({
    url: '/analytics/cost-overview',
    method: 'GET',
    silent
  })
}

export function fetchTopologyApi(silent = false) {
  return request<TopologyGraphResponse>({
    url: '/analytics/topology',
    method: 'GET',
    silent
  })
}

export function fetchAccountBalanceApi(silent = true) {
  return request<CloudAccountBalanceResponse>({
    url: '/analytics/account-balance',
    method: 'GET',
    silent
  })
}

export const estimateCost = estimateCostApi
export const fetchCostOverview = fetchCostOverviewApi
export const fetchTopology = fetchTopologyApi
export const fetchAccountBalance = fetchAccountBalanceApi
