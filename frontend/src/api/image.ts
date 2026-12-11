import { request } from './request'

export type PrivateImageStatus = 'ACTIVE' | 'CREATING' | 'SAVING' | 'ERROR'

export interface PrivateImageItem {
  id: number
  userId: number
  ownerUsername?: string | null
  sourceEcsId?: number | null
  sourceEcsName?: string | null
  cloudImageId: string
  name: string
  description?: string | null
  osType: string
  minDiskGb: number
  sizeMb?: number | null
  status: PrivateImageStatus | string
  createdAt?: string
  updatedAt?: string
}

export interface PrivateImageCreatePayload {
  ecsId: number
  name: string
  description?: string
}

export function fetchPrivateImagesApi(): Promise<PrivateImageItem[]> {
  return request<PrivateImageItem[]>({ url: '/images/private', method: 'get' })
}

export function createPrivateImageApi(payload: PrivateImageCreatePayload): Promise<PrivateImageItem> {
  return request<PrivateImageItem>({ url: '/images/private', method: 'post', data: payload })
}

export function deletePrivateImageApi(id: number): Promise<void> {
  return request<void>({ url: `/images/private/${id}`, method: 'delete' })
}
