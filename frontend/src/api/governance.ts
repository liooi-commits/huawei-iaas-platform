import { request } from './request'

export type SecuritySeverity = 'HIGH' | 'MEDIUM' | 'LOW'
export type SecurityGrade = 'EXCELLENT' | 'GOOD' | 'WARNING' | 'CRITICAL'

export interface SecurityComplianceRuleSummary {
  ruleCode: string
  ruleName: string
  severity: SecuritySeverity | string
  passed: boolean
  affectedCount: number
}

export interface SecurityComplianceFinding {
  ruleCode: string
  severity: SecuritySeverity | string
  resourceType: 'SECURITY_GROUP' | 'OBS_BUCKET' | 'ECS' | string
  resourceId: number
  resourceName: string
  ownerUsername: string
  title: string
  detail: string
  remediation: string
  fixRoute: string
}

export interface SecurityComplianceResponse {
  score: number
  grade: SecurityGrade | string
  checkedAt: string
  scannedResourceCount: number
  totalRuleCount: number
  passedRuleCount: number
  highRiskCount: number
  mediumRiskCount: number
  lowRiskCount: number
  ruleSummaries: SecurityComplianceRuleSummary[]
  findings: SecurityComplianceFinding[]
}

export type FinOpsWasteCategory = 'ORPHAN_EVS' | 'IDLE_EIP' | 'STOPPED_ECS' | 'AGED_SNAPSHOT'

export interface FinOpsWasteCategorySummary {
  category: FinOpsWasteCategory | string
  categoryLabel: string
  count: number
  monthlyWaste: number
}

export interface FinOpsWasteItem {
  category: FinOpsWasteCategory | string
  categoryLabel: string
  resourceType: 'EVS' | 'EIP' | 'ECS' | 'EVS_SNAPSHOT' | string
  resourceId: number
  resourceName: string
  ownerUsername: string
  specSummary: string
  idleDaysActual: number
  estimatedMonthlyWaste: number
  suggestion: string
  fixRoute: string
}

export interface FinOpsWasteScanResponse {
  scannedAt: string
  idleDays: number
  snapshotIdleDays: number
  totalWasteCount: number
  totalMonthlyWaste: number
  totalAnnualWaste: number
  currency: string
  pricingSource: string
  pricingSourceLabel: string
  categorySummaries: FinOpsWasteCategorySummary[]
  items: FinOpsWasteItem[]
}

export function fetchSecurityComplianceApi(params?: {
  userId?: number
}): Promise<SecurityComplianceResponse> {
  return request<SecurityComplianceResponse>({
    url: '/governance/security-check',
    method: 'get',
    params
  })
}

export function fetchFinOpsWasteScanApi(params?: {
  userId?: number
  idleDays?: number
  snapshotIdleDays?: number
}): Promise<FinOpsWasteScanResponse> {
  return request<FinOpsWasteScanResponse>({
    url: '/governance/waste-scan',
    method: 'get',
    params
  })
}
