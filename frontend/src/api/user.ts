import { request, type PageResult } from './request'

export interface SysRole {
  id: number
  roleCode: string
  roleName: string
  description?: string
}

export interface UserItem {
  id: number
  username: string
  nickname: string
  email?: string
  roleId: number
  roleCode: string
  roleName: string
  status: number
  createdAt?: string
  updatedAt?: string
}

export interface UserQuery {
  pageNum?: number
  pageSize?: number
  keyword?: string
  roleCode?: string
  status?: number | ''
}

export interface UserCreatePayload {
  username: string
  password: string
  nickname: string
  email?: string
  roleId: number
  status?: number
}

export interface UserUpdatePayload {
  nickname: string
  email?: string
  roleId: number
  status: number
}

export function fetchUsersApi(params: UserQuery) {
  return request<PageResult<UserItem>>({
    url: '/users',
    method: 'GET',
    params
  })
}

export function fetchRolesApi() {
  return request<SysRole[]>({
    url: '/users/roles',
    method: 'GET'
  })
}

export function createUserApi(data: UserCreatePayload) {
  return request<UserItem>({
    url: '/users',
    method: 'POST',
    data
  })
}

export function updateUserApi(id: number, data: UserUpdatePayload) {
  return request<UserItem>({
    url: `/users/${id}`,
    method: 'PUT',
    data
  })
}

export function resetPasswordApi(id: number, newPassword: string) {
  return request<void>({
    url: `/users/${id}/reset-password`,
    method: 'PUT',
    data: { newPassword }
  })
}
