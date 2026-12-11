import { request } from './request'
import type { QuotaUsage } from './quota'

export interface LoginPayload {
  username: string
  password: string
}

export interface UserInfo {
  id: number
  username: string
  nickname: string
  email?: string
  roleCode: 'ADMIN' | 'USER' | string
  roleName: string
  permissions: string[]
  quota?: QuotaUsage
}

export interface LoginResult {
  token: string
  expiresIn: number
  userInfo: UserInfo
}

export function loginApi(data: LoginPayload) {
  return request<LoginResult>({
    url: '/auth/login',
    method: 'POST',
    data
  })
}

export function logoutApi() {
  return request<void>({
    url: '/auth/logout',
    method: 'POST'
  })
}

export function fetchMeApi() {
  return request<UserInfo>({
    url: '/auth/me',
    method: 'GET'
  })
}
