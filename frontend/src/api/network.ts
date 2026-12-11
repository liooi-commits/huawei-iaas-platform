import { request, type PageResult } from './request'

export interface VpcItem {
  id: number
  userId: number
  ownerUsername?: string
  cloudVpcId: string
  vpcName: string
  cidrBlock: string
  region: string
  status: string
  subnetCount: number
  createdAt?: string
  updatedAt?: string
}

export interface VpcCreatePayload {
  vpcName: string
  cidrBlock: string
  region?: string
}

export interface SubnetItem {
  id: number
  userId: number
  vpcId: number
  vpcName?: string
  cloudSubnetId: string
  subnetName: string
  cidrBlock: string
  gatewayIp: string
  availabilityZone?: string
  status: string
  createdAt?: string
  updatedAt?: string
}

export interface SubnetCreatePayload {
  vpcId: number
  subnetName: string
  cidrBlock: string
  gatewayIp: string
  availabilityZone?: string
}

export interface SecurityGroupItem {
  id: number
  userId: number
  ownerUsername?: string
  cloudSgId: string
  sgName: string
  vpcId?: number | null
  vpcName?: string | null
  description?: string | null
  ruleCount: number
  highRiskRuleCount?: number
  createdAt?: string
  updatedAt?: string
}

export interface SecurityGroupCreatePayload {
  sgName: string
  vpcId?: number
  description?: string
}

export interface SecurityGroupRuleItem {
  id: number
  sgId: number
  cloudRuleId: string
  direction: 'INGRESS' | 'EGRESS' | string
  ethertype: string
  protocol: 'TCP' | 'UDP' | 'ICMP' | 'ANY' | string
  portRange: string
  remoteCidr: string
  action: 'allow' | 'deny' | string
  priority: number
  riskLevel?: 'HIGH' | 'MEDIUM' | 'LOW' | string
  riskMessage?: string
  createdAt?: string
}

export interface SecurityGroupRuleTemplateItem {
  id: string
  name: string
  direction: 'INGRESS' | 'EGRESS' | string
  protocol: 'TCP' | 'UDP' | 'ICMP' | 'ANY' | string
  portRange: string
  suggestedCidr: string
  description: string
  highRiskIfOpenAll: boolean
}

export function fetchSecurityGroupRuleTemplatesApi() {
  return request<SecurityGroupRuleTemplateItem[]>({
    url: '/network/security-groups/rule-templates',
    method: 'GET'
  })
}

export interface SecurityGroupRuleCreatePayload {
  direction: 'INGRESS' | 'EGRESS'
  ethertype?: string
  protocol: 'TCP' | 'UDP' | 'ICMP' | 'ANY'
  portRange?: string
  remoteCidr: string
  action?: 'allow' | 'deny'
  priority?: number
}

export interface EipItem {
  id: number
  userId: number
  ownerUsername?: string
  cloudEipId: string
  publicIp: string
  bandwidthMbps: number
  chargeMode: 'traffic' | 'bandwidth' | string
  status: 'UNBOUND' | 'BOUND' | 'RELEASED' | 'ERROR' | string
  boundEcsId?: number | null
  boundEcsName?: string | null
  boundPrivateIp?: string | null
  createdAt?: string
  updatedAt?: string
}

export interface EipAllocatePayload {
  bandwidthMbps: number
  chargeMode: 'traffic' | 'bandwidth'
  region?: string
}

export interface EipBindPayload {
  ecsId: number
}

export function fetchVpcsApi(params: { page?: number; size?: number; keyword?: string }) {
  return request<PageResult<VpcItem>>({
    url: '/network/vpcs',
    method: 'GET',
    params
  })
}

export function createVpcApi(data: VpcCreatePayload) {
  return request<VpcItem>({
    url: '/network/vpcs',
    method: 'POST',
    data
  })
}

export function deleteVpcApi(id: number) {
  return request<void>({
    url: `/network/vpcs/${id}`,
    method: 'DELETE'
  })
}

export function fetchSubnetsApi(params: {
  page?: number
  size?: number
  vpcId?: number
  keyword?: string
}) {
  return request<PageResult<SubnetItem>>({
    url: '/network/subnets',
    method: 'GET',
    params
  })
}

export function createSubnetApi(data: SubnetCreatePayload) {
  return request<SubnetItem>({
    url: '/network/subnets',
    method: 'POST',
    data
  })
}

export function deleteSubnetApi(id: number) {
  return request<void>({
    url: `/network/subnets/${id}`,
    method: 'DELETE'
  })
}

export function fetchSecurityGroupsApi(params: { page?: number; size?: number; keyword?: string }) {
  return request<PageResult<SecurityGroupItem>>({
    url: '/network/security-groups',
    method: 'GET',
    params
  })
}

export function createSecurityGroupApi(data: SecurityGroupCreatePayload) {
  return request<SecurityGroupItem>({
    url: '/network/security-groups',
    method: 'POST',
    data
  })
}

export function deleteSecurityGroupApi(id: number) {
  return request<void>({
    url: `/network/security-groups/${id}`,
    method: 'DELETE'
  })
}

export function fetchSecurityGroupRulesApi(sgId: number) {
  return request<SecurityGroupRuleItem[]>({
    url: `/network/security-groups/${sgId}/rules`,
    method: 'GET'
  })
}

export function createSecurityGroupRuleApi(sgId: number, data: SecurityGroupRuleCreatePayload) {
  return request<SecurityGroupRuleItem>({
    url: `/network/security-groups/${sgId}/rules`,
    method: 'POST',
    data
  })
}

export function deleteSecurityGroupRuleApi(sgId: number, ruleId: number) {
  return request<void>({
    url: `/network/security-groups/${sgId}/rules/${ruleId}`,
    method: 'DELETE'
  })
}

export function fetchEipsApi(params: {
  page?: number
  size?: number
  keyword?: string
  status?: string
}) {
  return request<PageResult<EipItem>>({
    url: '/network/eips',
    method: 'GET',
    params
  })
}

export function allocateEipApi(data: EipAllocatePayload) {
  return request<EipItem>({
    url: '/network/eips',
    method: 'POST',
    data
  })
}

export function bindEipApi(id: number, data: EipBindPayload) {
  return request<EipItem>({
    url: `/network/eips/${id}/associate`,
    method: 'POST',
    data
  })
}

export function unbindEipApi(id: number) {
  return request<EipItem>({
    url: `/network/eips/${id}/disassociate`,
    method: 'POST'
  })
}

export function releaseEipApi(id: number) {
  return request<void>({
    url: `/network/eips/${id}`,
    method: 'DELETE'
  })
}
