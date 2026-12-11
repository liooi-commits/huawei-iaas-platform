import { request, type PageResult } from './request'

export type QuotaRequestStatus = 'PENDING' | 'APPROVED' | 'REJECTED'

export interface QuotaRequestItem {
  id: number
  userId: number
  username: string
  nickname: string
  currentMaxEcsCount: number
  currentMaxVcpu: number
  currentMaxMemoryGb: number
  currentMaxEvsGb: number
  currentMaxEipCount: number
  requestedMaxEcsCount: number
  requestedMaxVcpu: number
  requestedMaxMemoryGb: number
  requestedMaxEvsGb: number
  requestedMaxEipCount: number
  reason: string
  status: QuotaRequestStatus | string
  reviewerId?: number | null
  reviewerUsername?: string | null
  reviewComment?: string | null
  reviewedAt?: string | null
  createdAt?: string
  updatedAt?: string
}

export interface QuotaRequestCreatePayload {
  requestedMaxEcsCount: number
  requestedMaxVcpu: number
  requestedMaxMemoryGb: number
  requestedMaxEvsGb: number
  requestedMaxEipCount: number
  reason: string
}

export interface QuotaRequestReviewPayload {
  reviewComment?: string
}

export function submitQuotaRequestApi(data: QuotaRequestCreatePayload) {
  return request<QuotaRequestItem>({
    url: '/quota-requests',
    method: 'POST',
    data
  })
}

export function fetchQuotaRequestsApi(params: {
  page?: number
  size?: number
  status?: string
  keyword?: string
}) {
  return request<PageResult<QuotaRequestItem>>({
    url: '/quota-requests',
    method: 'GET',
    params
  })
}

export function fetchPendingQuotaRequestCountApi(silent = true) {
  return request<{ pendingCount: number }>({
    url: '/quota-requests/pending-count',
    method: 'GET',
    silent
  })
}

export function approveQuotaRequestApi(id: number, data?: QuotaRequestReviewPayload) {
  return request<QuotaRequestItem>({
    url: `/quota-requests/${id}/approve`,
    method: 'PUT',
    data: data ?? {}
  })
}

export function rejectQuotaRequestApi(id: number, data: QuotaRequestReviewPayload) {
  return request<QuotaRequestItem>({
    url: `/quota-requests/${id}/reject`,
    method: 'PUT',
    data
  })
}
