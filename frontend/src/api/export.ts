import { downloadCsvFile } from '@/utils/csvExport'

export function exportResourcesCsvApi(type: 'ecs' | 'evs' | 'eip') {
  return downloadCsvFile('/export/resources', { type }, `resources-${type}.csv`)
}

export function exportAuditLogsCsvApi(params?: { module?: string; action?: string }) {
  return downloadCsvFile('/export/audit-logs', params, 'audit-logs.csv')
}

export function exportCloudApiLogsCsvApi(params?: { serviceName?: string; success?: boolean }) {
  return downloadCsvFile('/export/cloud-api-logs', params, 'cloud-api-logs.csv')
}
