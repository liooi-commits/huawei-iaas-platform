import { downloadBlob, request, type PageResult } from './request'

export type EvsStatus = 'CREATING' | 'AVAILABLE' | 'IN_USE' | 'RESIZING' | 'DELETING' | 'DELETED' | 'ERROR'

export interface EvsVolume {
  id: number
  userId: number
  ownerUsername?: string
  cloudVolumeId: string
  volumeName: string
  volumeType: 'SSD' | 'SAS' | 'GPSSD' | string
  sizeGb: number
  availabilityZone?: string
  status: EvsStatus | string
  attachedEcsId?: number | null
  attachedEcsName?: string | null
  deviceName?: string | null
  createdAt?: string
  updatedAt?: string
}

export interface EvsListQuery {
  page?: number
  size?: number
  keyword?: string
  status?: string
  ownerUserId?: number
}

export interface EvsCreatePayload {
  name: string
  volumeType: 'SSD' | 'SAS' | 'GPSSD'
  sizeGb: number
  availabilityZone?: string
}

export interface EvsAttachPayload {
  ecsId: number
  deviceName?: string
}

export interface EvsResizePayload {
  newSizeGb: number
}

export interface EvsResizeResponse {
  volumeId: number
  volumeName: string
  previousSizeGb: number
  newSizeGb: number
  status: string
  onlineExpanded: boolean
  osResizeHint?: string | null
}

export interface EvsSnapshotItem {
  id: number
  userId: number
  ownerUsername?: string | null
  volumeId: number
  volumeName?: string | null
  volumeStatus?: string | null
  volumeSizeGb?: number | null
  cloudSnapshotId: string
  name: string
  description?: string | null
  sizeGb: number
  status: string
  createdAt?: string
  updatedAt?: string
}

export interface EvsSnapshotCreatePayload {
  name: string
  description?: string
}

export interface ObsBucket {
  id: number
  userId: number
  ownerUsername?: string
  bucketName: string
  region: string
  storageClass: 'STANDARD' | 'WARM' | 'COLD' | string
  acl: 'PRIVATE' | 'PUBLIC_READ' | string
  objectCount: number
  totalSizeBytes: number
  createdAt?: string
  updatedAt?: string
}

export interface ObsBucketCreatePayload {
  bucketName: string
  region?: string
  storageClass?: 'STANDARD' | 'WARM' | 'COLD'
  acl?: 'PRIVATE' | 'PUBLIC_READ'
}

export interface ObsObject {
  id: number
  bucketId: number
  userId: number
  objectKey: string
  sizeBytes: number
  contentType?: string
  etag?: string
  createdAt?: string
  updatedAt?: string
}

export interface ObsPresignResult {
  bucketId: number
  objectId: number
  objectKey: string
  url: string
  expireSeconds: number
  expiresAt: string
  mode: string
}

export function fetchEvsListApi(params: EvsListQuery) {
  return request<PageResult<EvsVolume>>({
    url: '/evs',
    method: 'GET',
    params
  })
}

export function createEvsApi(data: EvsCreatePayload) {
  return request<EvsVolume>({
    url: '/evs',
    method: 'POST',
    data
  })
}

export function attachEvsApi(id: number, data: EvsAttachPayload) {
  return request<EvsVolume>({
    url: `/evs/${id}/attach`,
    method: 'POST',
    data
  })
}

export function detachEvsApi(id: number) {
  return request<EvsVolume>({
    url: `/evs/${id}/detach`,
    method: 'POST'
  })
}

export function deleteEvsApi(id: number) {
  return request<void>({
    url: `/evs/${id}`,
    method: 'DELETE'
  })
}

export function resizeEvsVolumeApi(id: number, data: EvsResizePayload) {
  return request<EvsResizeResponse>({
    url: `/evs/${id}/resize`,
    method: 'POST',
    data
  })
}

export function fetchEvsSnapshotsApi(volumeId?: number) {
  return request<EvsSnapshotItem[]>({
    url: '/evs/snapshots',
    method: 'GET',
    params: volumeId ? { volumeId } : undefined
  })
}

export function createEvsSnapshotApi(volumeId: number, data: EvsSnapshotCreatePayload) {
  return request<EvsSnapshotItem>({
    url: `/evs/${volumeId}/snapshots`,
    method: 'POST',
    data
  })
}

export function rollbackEvsSnapshotApi(snapshotId: number) {
  return request<EvsSnapshotItem>({
    url: `/evs/snapshots/${snapshotId}/rollback`,
    method: 'POST'
  })
}

export function deleteEvsSnapshotApi(snapshotId: number) {
  return request<void>({
    url: `/evs/snapshots/${snapshotId}`,
    method: 'DELETE'
  })
}

export type SnapshotPolicyFrequency = 'DAILY' | 'WEEKLY'

export interface EvsSnapshotPolicyItem {
  id: number
  userId: number
  ownerUsername?: string | null
  volumeId: number
  volumeName?: string
  volumeStatus?: string
  volumeSizeGb?: number | null
  currentSnapshotCount?: number
  policyName: string
  frequency: SnapshotPolicyFrequency | string
  dayOfWeek?: number | null
  runHour: number
  maxRetainCount: number
  enabled: boolean
  lastRunAt?: string | null
  lastRunStatus?: 'SUCCESS' | 'FAILED' | string | null
  lastRunMessage?: string | null
  createdAt?: string
  updatedAt?: string
}

export interface EvsSnapshotPolicyUpsertPayload {
  policyName: string
  frequency: SnapshotPolicyFrequency
  dayOfWeek?: number | null
  runHour: number
  maxRetainCount: number
  enabled: boolean
}

export function fetchSnapshotPoliciesApi() {
  return request<EvsSnapshotPolicyItem[]>({
    url: '/evs/snapshot-policies',
    method: 'GET'
  })
}

export function upsertSnapshotPolicyApi(volumeId: number, data: EvsSnapshotPolicyUpsertPayload) {
  return request<EvsSnapshotPolicyItem>({
    url: `/evs/${volumeId}/snapshot-policy`,
    method: 'POST',
    data
  })
}

export function toggleSnapshotPolicyApi(policyId: number, enabled: boolean) {
  return request<EvsSnapshotPolicyItem>({
    url: `/evs/snapshot-policies/${policyId}/toggle`,
    method: 'PUT',
    data: { enabled }
  })
}

export function deleteSnapshotPolicyApi(policyId: number) {
  return request<void>({
    url: `/evs/snapshot-policies/${policyId}`,
    method: 'DELETE'
  })
}

export function runSnapshotPolicyNowApi(policyId: number) {
  return request<EvsSnapshotPolicyItem>({
    url: `/evs/snapshot-policies/${policyId}/run-now`,
    method: 'POST'
  })
}

export function fetchObsBucketsApi(params: { page?: number; size?: number; keyword?: string }) {
  return request<PageResult<ObsBucket>>({
    url: '/obs/buckets',
    method: 'GET',
    params
  })
}

export function createObsBucketApi(data: ObsBucketCreatePayload) {
  return request<ObsBucket>({
    url: '/obs/buckets',
    method: 'POST',
    data
  })
}

export function deleteObsBucketApi(bucketId: number) {
  return request<void>({
    url: `/obs/buckets/${bucketId}`,
    method: 'DELETE'
  })
}

export function fetchObsObjectsApi(
  bucketId: number,
  params: { page?: number; size?: number; keyword?: string }
) {
  return request<PageResult<ObsObject>>({
    url: `/obs/buckets/${bucketId}/objects`,
    method: 'GET',
    params
  })
}

export function uploadObsObjectApi(bucketId: number, file: File, objectKey?: string) {
  const formData = new FormData()
  formData.append('file', file)
  if (objectKey && objectKey.trim()) {
    formData.append('objectKey', objectKey.trim())
  }
  return request<ObsObject>({
    url: `/obs/buckets/${bucketId}/objects/upload`,
    method: 'POST',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

export function downloadObsObjectApi(bucketId: number, objectId: number, fallbackFileName: string) {
  return downloadBlob(
    {
      url: `/obs/buckets/${bucketId}/objects/${objectId}/download`,
      method: 'GET'
    },
    fallbackFileName
  )
}

export function deleteObsObjectApi(bucketId: number, objectId: number) {
  return request<void>({
    url: `/obs/buckets/${bucketId}/objects/${objectId}`,
    method: 'DELETE'
  })
}

export function presignObsObjectApi(bucketId: number, objectId: number, expireSeconds = 900) {
  return request<ObsPresignResult>({
    url: `/obs/buckets/${bucketId}/objects/${objectId}/presign`,
    method: 'POST',
    data: { expireSeconds }
  })
}

export function formatBytes(bytes?: number | null): string {
  if (!bytes || bytes <= 0) {
    return '0 B'
  }
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let val = bytes
  let idx = 0
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024
    idx++
  }
  return idx === 0 ? `${val} B` : `${val.toFixed(2)} ${units[idx]}`
}
