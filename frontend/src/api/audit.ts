import { request, type PageResult } from './request'

export interface AuditLogItem {
  id: number
  userId?: number
  username?: string
  module: string
  action: string
  requestMethod: string
  requestUri: string
  requestParams?: string
  status: 'SUCCESS' | 'FAIL' | string
  responseCode: number
  errorMsg?: string
  clientIp?: string
  costMs: number
  createdAt: string
}

export interface AuditLogQuery {
  pageNum?: number
  pageSize?: number
  module?: string
  status?: string
  keyword?: string
  startTime?: string
  endTime?: string
}

export function fetchAuditLogsApi(params: AuditLogQuery) {
  return request<PageResult<AuditLogItem>>({
    url: '/audit-logs',
    method: 'GET',
    params
  })
}
