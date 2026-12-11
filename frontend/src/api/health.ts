import { request } from './request'

export interface HealthInfo {
  status: string
  cloudMode: string
  appName: string
  timestamp: number
}

export function fetchHealth() {
  return request<HealthInfo>({
    url: '/health',
    method: 'GET'
  })
}
