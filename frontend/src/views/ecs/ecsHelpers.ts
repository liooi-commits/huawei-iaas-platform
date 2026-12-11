export const ECS_TRANSITIONING_STATUSES = new Set([
  'CREATING',
  'REBOOTING',
  'RESIZING',
  'REINSTALLING',
  'CHANGING_OS',
  'DELETING',
  'DELETED'
])

export function isEcsTransitioning(status?: string | null): boolean {
  if (!status) return false
  return ECS_TRANSITIONING_STATUSES.has(status.toUpperCase())
}

export function isEcsSpinningStatus(status?: string | null): boolean {
  if (!status) return false
  const upper = status.toUpperCase()
  return (
    upper === 'CREATING' ||
    upper === 'REBOOTING' ||
    upper === 'RESIZING' ||
    upper === 'REINSTALLING' ||
    upper === 'CHANGING_OS' ||
    upper === 'DELETING'
  )
}

export function ecsStatusLabel(status?: string | null): string {
  switch (status?.toUpperCase()) {
    case 'CREATING':
      return '创建中 (CREATING)'
    case 'RUNNING':
      return '运行中 (RUNNING)'
    case 'STOPPED':
      return '已关机 (STOPPED)'
    case 'REBOOTING':
      return '重启中 (REBOOTING)'
    case 'RESIZING':
      return '变配中 (RESIZING)'
    case 'REINSTALLING':
      return '重装系统中 (REINSTALLING)'
    case 'CHANGING_OS':
      return '切换系统中 (CHANGING_OS)'
    case 'DELETING':
      return '删除中 (DELETING)'
    case 'DELETED':
      return '已删除 (DELETED)'
    case 'ERROR':
      return '异常 (ERROR)'
    default:
      return status || '未知'
  }
}

export function ecsStatusTagType(status?: string | null): 'success' | 'info' | 'warning' | 'danger' {
  switch (status?.toUpperCase()) {
    case 'RUNNING':
      return 'success'
    case 'STOPPED':
      return 'info'
    case 'CREATING':
    case 'REBOOTING':
    case 'RESIZING':
    case 'REINSTALLING':
    case 'CHANGING_OS':
    case 'DELETING':
      return 'warning'
    case 'ERROR':
      return 'danger'
    default:
      return 'info'
  }
}

export function ecsTaskActionLabel(action?: string | null): string {
  switch (action?.toUpperCase()) {
    case 'CREATE':
      return '创建实例'
    case 'DELETE':
      return '删除实例'
    case 'RESIZE':
      return '变更规格'
    case 'REBOOT':
      return '重启实例'
    case 'REINSTALL_OS':
      return '重装系统'
    case 'CHANGE_OS':
      return '切换系统'
    default:
      return action || '异步任务'
  }
}

/**
 * Validates password against Huawei Cloud ECS rules:
 * - 8 to 26 characters
 * - no whitespace
 * - at least 3 of: uppercase, lowercase, digits, special symbols (ASCII 33..126)
 */
export function validateHuaweiCloudPassword(password: string): string | null {
  if (!password) {
    return '请输入密码'
  }
  if (password.length < 8 || password.length > 26) {
    return '密码长度需在 8-26 位之间'
  }
  if (/\s/.test(password)) {
    return '密码不能包含空格或空白字符'
  }
  const hasUpper = /[A-Z]/.test(password)
  const hasLower = /[a-z]/.test(password)
  const hasDigit = /\d/.test(password)
  const hasSymbol = /[^A-Za-z0-9\s]/.test(password)
  const categories = [hasUpper, hasLower, hasDigit, hasSymbol].filter(Boolean).length
  if (categories < 3) {
    return '需至少包含大写字母、小写字母、数字和特殊符号中的 3 类'
  }
  return null
}
