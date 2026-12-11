import { request, type PageResult } from './request'
import type {
  EipItem,
  SecurityGroupItem,
  SecurityGroupRuleItem,
  SubnetItem,
  VpcItem
} from './network'
import type { EvsVolume } from './storage'
import type { AlertRecordItem } from './monitor'
import type { AuditLogItem } from './audit'

export type EcsStatus =
  | 'CREATING'
  | 'RUNNING'
  | 'STOPPED'
  | 'REBOOTING'
  | 'RESIZING'
  | 'REINSTALLING'
  | 'CHANGING_OS'
  | 'DELETING'
  | 'DELETED'
  | 'ERROR'
export type EcsAuthType = 'KEYPAIR' | 'PASSWORD'

export interface EcsInstance {
  id: number
  userId: number
  ownerUsername?: string
  cloudInstanceId: string
  instanceName: string
  region: string
  flavorId: string
  vcpu: number
  memoryGb: number
  systemDiskGb?: number
  systemDiskType?: 'GPSSD' | 'SSD' | 'SAS' | string
  imageId: string
  vpcId?: number | null
  subnetId?: number | null
  securityGroupId?: number | null
  vpcName?: string | null
  subnetName?: string | null
  securityGroupName?: string | null
  authType?: EcsAuthType | string
  keypairId?: number | null
  keypairName?: string | null
  deletionProtection?: boolean
  userDataTemplate?: string | null
  hasUserData?: boolean
  privateIp?: string
  publicIp?: string
  status: EcsStatus | string
  autoShutdownEnabled: boolean
  autoShutdownHour?: number | null
  autoShutdownAt?: string | null
  leaseExpireAt?: string | null
  leaseAction?: 'STOP' | 'DELETE' | string
  lastStartedAt?: string | null
  savedIdleHours?: number
  remark?: string
  tags?: Record<string, string>
  createdAt?: string
  updatedAt?: string
}

export interface EcsListQuery {
  page?: number
  size?: number
  keyword?: string
  status?: string
  ownerUserId?: number
  forceRefresh?: boolean
  tagKey?: string
  tagValue?: string
}

export interface FlavorOption {
  flavorId: string
  name: string
  vcpu: number
  memoryGb: number
  hourlyPrice?: number
  description: string
}

export interface AvailabilityZoneOption {
  code: string
  name: string
  available: boolean
}

export interface ImageOption {
  imageId: string
  name: string
  osType: string
  osVersion?: string | null
  minDiskGb?: number | null
  source?: string | null
}

export interface EcsCustomOptions {
  vcpuOptions: number[]
  memoryOptions: number[]
  diskTypes: string[]
  minSystemDiskGb: number
  maxSystemDiskGb: number
  leasePresets: number[]
  maxLeaseHoursForUser?: number
  maxLeaseHoursForAdmin?: number
  defaultLeaseAction?: 'STOP' | 'DELETE' | string
}

export interface UserDataTemplateItem {
  id: string
  name: string
  description: string
  script: string
}

export interface EcsSpec {
  cloudMode?: string
  region?: string
  defaultAuthType?: EcsAuthType | string
  flavors: FlavorOption[]
  images: ImageOption[]
  availabilityZones?: AvailabilityZoneOption[]
  customOptions?: EcsCustomOptions
  officialFlavorMap?: FlavorOption[]
  userDataTemplates?: UserDataTemplateItem[]
}

export interface EcsCreatePayload {
  instanceName: string
  region?: string
  availabilityZone?: string
  flavorId?: string
  vcpu?: number
  memoryGb?: number
  systemDiskGb?: number
  systemDiskType?: 'GPSSD' | 'SSD' | 'SAS'
  autoMatchOfficialFlavor?: boolean
  imageId?: string
  privateImageId?: number
  authType?: EcsAuthType
  keypairId?: number
  vpcId?: number
  subnetId?: number
  securityGroupId?: number
  autoCreateDefaultNetwork?: boolean
  allocateEip?: boolean
  eipBandwidthMbps?: number
  deletionProtection?: boolean
  userData?: string
  userDataTemplate?: string
  adminPassword?: string
  autoShutdownEnabled?: boolean
  autoShutdownHour?: number
  permanent?: boolean
  leaseHours?: number | null
  leaseAction?: 'STOP' | 'DELETE'
  remark?: string
  tags?: Record<string, string>
}

export interface EcsLeasePayload {
  permanent?: boolean
  leaseHours?: number | null
  extendHours?: number | null
  leaseAction?: 'STOP' | 'DELETE'
}

export interface EcsLeaseRenewPayload {
  extendHours: number
  leaseAction?: 'STOP' | 'DELETE'
}

export interface EcsRemoteConsoleResult {
  ecsId: number
  instanceName: string
  cloudInstanceId: string
  url: string
  protocol: string
  type: string
  cloudMode: string
  interactiveNotice: string
  expiresHint: string
}

export interface EcsCreateResponse {
  taskId: string
  instanceId: number
  status: string
}

export interface EcsResetPasswordPayload {
  newPassword: string
}

export interface EcsRebootPayload {
  type?: 'SOFT' | 'HARD'
}

export interface EcsResizePayload {
  targetFlavorId: string
  mode?: string
}

export interface EcsReinstallOsPayload {
  authType?: EcsAuthType
  adminPassword?: string
  keypairId?: number
  userData?: string
  userDataTemplate?: string
}

export interface EcsChangeOsPayload {
  imageId: string
  authType?: EcsAuthType
  adminPassword?: string
  keypairId?: number
  userData?: string
  userDataTemplate?: string
}

export interface EcsResizeFlavorOption {
  flavorId: string
  name: string
  vcpu: number
  memoryGb: number
  current: boolean
  available: boolean
  quotaAllowed: boolean
  quotaReason?: string | null
  hourlyPrice: number
  monthlyPrice: number
  hourlyDiff: number
  monthlyDiff: number
  pricingSource?: string | null
  pricingSourceLabel?: string | null
  pricingNote?: string | null
}

export interface EcsResizeFlavorsResponse {
  ecsId: number
  instanceName: string
  currentFlavorId: string
  currentVcpu: number
  currentMemoryGb: number
  currentHourlyPrice: number
  currentMonthlyPrice: number
  pricingSource?: string | null
  pricingSourceLabel?: string | null
  pricingNote?: string | null
  fallbackReason?: string | null
  flavors: EcsResizeFlavorOption[]
}

export interface EcsAutoShutdownPayload {
  autoShutdownEnabled: boolean
  autoShutdownHour?: number | null
}

export interface EcsConnectCheckItem {
  code: string
  label: string
  passed: boolean
  message: string
  fixRoute: string
}

export interface EcsConnectGuide {
  ecsId: number
  instanceName: string
  status: string
  authType: string
  keypairName?: string | null
  username: string
  publicIp?: string | null
  privateIp?: string | null
  sshPort: number
  ready: boolean
  sshCommand: string
  checks: EcsConnectCheckItem[]
}

export interface EcsBatchActionPayload {
  ecsIds: number[]
  action: 'START' | 'STOP' | 'SET_AUTO_SHUTDOWN'
  autoShutdownEnabled?: boolean
  autoShutdownHour?: number
}

export interface EcsBatchActionItemResult {
  ecsId: number
  instanceName: string
  success: boolean
  message: string
}

export interface EcsBatchActionResult {
  action: string
  total: number
  succeededCount: number
  failedCount: number
  items: EcsBatchActionItemResult[]
}

export interface EcsOverview {
  instance: EcsInstance
  vpc?: VpcItem | null
  subnet?: SubnetItem | null
  securityGroup?: SecurityGroupItem | null
  securityGroupRules: SecurityGroupRuleItem[]
  attachedVolumes: EvsVolume[]
  boundEip?: EipItem | null
  connectGuide: EcsConnectGuide
  recentAlerts: AlertRecordItem[]
  recentAuditLogs: AuditLogItem[]
}

export interface EcsSyncStatus {
  ecsId: number
  instanceName: string
  previousStatus: string
  currentStatus: string
  drifted: boolean
  syncedAt: string
  message: string
}

export function fetchEcsListApi(params: EcsListQuery) {
  return request<PageResult<EcsInstance>>({
    url: '/ecs',
    method: 'GET',
    params
  })
}

export function fetchEcsDetailApi(id: number) {
  return request<EcsInstance>({
    url: `/ecs/${id}`,
    method: 'GET'
  })
}

export function fetchEcsSpecsApi(forceRefresh = false) {
  return request<EcsSpec>({
    url: '/ecs/specs',
    method: 'GET',
    params: { forceRefresh }
  })
}

export function createEcsApi(data: EcsCreatePayload) {
  return request<EcsCreateResponse>({
    url: '/ecs',
    method: 'POST',
    data
  })
}

export function startEcsApi(id: number) {
  return request<EcsInstance>({
    url: `/ecs/${id}/start`,
    method: 'POST'
  })
}

export function stopEcsApi(id: number) {
  return request<EcsInstance>({
    url: `/ecs/${id}/stop`,
    method: 'POST'
  })
}

export function fetchEcsResizeFlavorsApi(id: number) {
  return request<EcsResizeFlavorsResponse>({
    url: `/ecs/${id}/resize-flavors`,
    method: 'GET'
  })
}

export function resizeEcsApi(id: number, data: EcsResizePayload) {
  return request<EcsCreateResponse>({
    url: `/ecs/${id}/resize`,
    method: 'POST',
    data
  })
}

export function rebootEcsApi(id: number, data: EcsRebootPayload = { type: 'SOFT' }) {
  return request<EcsCreateResponse>({
    url: `/ecs/${id}/reboot`,
    method: 'POST',
    data
  })
}

export function reinstallEcsOsApi(id: number, data: EcsReinstallOsPayload) {
  return request<EcsCreateResponse>({
    url: `/ecs/${id}/reinstall-os`,
    method: 'POST',
    data
  })
}

export function changeEcsOsApi(id: number, data: EcsChangeOsPayload) {
  return request<EcsCreateResponse>({
    url: `/ecs/${id}/change-os`,
    method: 'POST',
    data
  })
}

export function resetEcsPasswordApi(id: number, data: EcsResetPasswordPayload) {
  return request<void>({
    url: `/ecs/${id}/reset-password`,
    method: 'POST',
    data
  })
}

export function updateEcsAutoShutdownApi(id: number, data: EcsAutoShutdownPayload) {
  return request<EcsInstance>({
    url: `/ecs/${id}/auto-shutdown`,
    method: 'PUT',
    data
  })
}

export function updateEcsLeaseApi(id: number, data: EcsLeasePayload) {
  return request<EcsInstance>({
    url: `/ecs/${id}/lease`,
    method: 'PUT',
    data
  })
}

export function renewEcsLeaseApi(id: number, data: EcsLeaseRenewPayload) {
  return request<EcsInstance>({
    url: `/ecs/${id}/lease/renew`,
    method: 'POST',
    data
  })
}

export function openEcsRemoteConsoleApi(id: number) {
  return request<EcsRemoteConsoleResult>({
    url: `/ecs/${id}/remote-console`,
    method: 'POST'
  })
}

export function updateEcsDeletionProtectionApi(id: number, enabled: boolean) {
  return request<EcsInstance>({
    url: `/ecs/${id}/deletion-protection`,
    method: 'PUT',
    data: { enabled }
  })
}

export function fetchEcsConnectGuideApi(id: number) {
  return request<EcsConnectGuide>({
    url: `/ecs/${id}/connect-guide`,
    method: 'GET'
  })
}

export function deleteEcsApi(id: number) {
  return request<EcsCreateResponse>({
    url: `/ecs/${id}`,
    method: 'DELETE'
  })
}

export function updateEcsTagsApi(id: number, tags: Record<string, string>) {
  return request<EcsInstance>({
    url: `/ecs/${id}/tags`,
    method: 'PUT',
    data: { tags }
  })
}

export function batchEcsActionApi(data: EcsBatchActionPayload) {
  return request<EcsBatchActionResult>({
    url: '/ecs/batch-action',
    method: 'POST',
    data
  })
}

export function fetchEcsOverviewApi(id: number) {
  return request<EcsOverview>({
    url: `/ecs/${id}/overview`,
    method: 'GET'
  })
}

export function syncEcsStatusApi(id: number) {
  return request<EcsSyncStatus>({
    url: `/ecs/${id}/sync-status`,
    method: 'POST'
  })
}

export const updateEcsLease = updateEcsLeaseApi
