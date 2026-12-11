import { request, type PageResult } from './request'

export interface QuotaUsage {
  userId: number
  username: string
  nickname: string
  maxEcsCount: number
  usedEcsCount: number
  maxVcpu: number
  usedVcpu: number
  maxMemoryGb: number
  usedMemoryGb: number
  maxEvsCount: number
  usedEvsCount: number
  maxEvsGb: number
  usedEvsGb: number
  maxObsBuckets: number
  usedObsBuckets: number
  maxEipCount: number
  usedEipCount: number
  defaultAutoShutdownHour: number
}

export interface QuotaUpdatePayload {
  maxEcsCount: number
  maxVcpu: number
  maxMemoryGb: number
  maxEvsCount?: number
  maxEvsGb: number
  maxObsBuckets?: number
  maxEipCount: number
  defaultAutoShutdownHour: number
}

export function fetchMyQuotaApi() {
  return request<QuotaUsage>({
    url: '/quotas/me',
    method: 'GET'
  })
}

export function fetchQuotasApi(params: { pageNum?: number; pageSize?: number; keyword?: string }) {
  return request<PageResult<QuotaUsage>>({
    url: '/quotas',
    method: 'GET',
    params
  })
}

export function updateQuotaApi(userId: number, data: QuotaUpdatePayload) {
  return request<QuotaUsage>({
    url: `/quotas/${userId}`,
    method: 'PUT',
    data
  })
}
