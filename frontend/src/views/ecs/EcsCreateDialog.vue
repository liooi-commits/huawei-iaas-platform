<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Delete, Key, Plus, Refresh } from '@element-plus/icons-vue'
import {
  createEcsApi,
  fetchEcsSpecsApi,
  type EcsAuthType,
  type EcsCreateResponse,
  type EcsSpec,
  type ImageOption
} from '@/api/ecs'
import { estimateCostApi, type CostEstimateResponse } from '@/api/analytics'
import { fetchPrivateImagesApi, type PrivateImageItem } from '@/api/image'
import { createKeyPairApi, fetchKeyPairsApi, triggerPemDownload, type KeyPairItem } from '@/api/keypair'
import {
  fetchSecurityGroupsApi,
  fetchSubnetsApi,
  fetchVpcsApi,
  type SecurityGroupItem,
  type SubnetItem,
  type VpcItem
} from '@/api/network'
import type { QuotaUsage } from '@/api/quota'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeStore } from '@/stores/runtime'

const props = defineProps<{
  modelValue: boolean
  quota: QuotaUsage | null
  initialPrivateImageId?: number | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'created', res: EcsCreateResponse): void
}>()

const authStore = useAuthStore()
const runtimeStore = useRuntimeStore()

const formRef = ref<FormInstance>()
const loadingSpecs = ref(false)
const loadingPrivateImages = ref(false)
const submitting = ref(false)
const estimatingCost = ref(false)
const specMode = ref<'custom' | 'preset'>('custom')
const imageSourceMode = ref<'public' | 'private'>('public')
const autoAdjustedMinDiskNotice = ref<number | null>(null)
const specs = ref<EcsSpec>({ flavors: [], images: [] })
const privateImages = ref<PrivateImageItem[]>([])
const costEstimate = ref<CostEstimateResponse | null>(null)
let estimateTimer: ReturnType<typeof setTimeout> | null = null

const keypairs = ref<KeyPairItem[]>([])
const vpcs = ref<VpcItem[]>([])
const subnets = ref<SubnetItem[]>([])
const securityGroups = ref<SecurityGroupItem[]>([])

const quickKeyVisible = ref(false)
const quickKeyName = ref('')
const quickKeyCreating = ref(false)
const collapseActive = ref<string[]>([])

interface TagRow {
  key: string
  value: string
}

const form = reactive({
  instanceName: '',
  availabilityZone: '',
  flavorId: '',
  vcpu: 2,
  memoryGb: 4,
  systemDiskGb: 40,
  systemDiskType: 'GPSSD' as 'GPSSD' | 'SSD' | 'SAS',
  autoMatchOfficialFlavor: true,
  imageId: '',
  privateImageId: undefined as number | undefined,
  authType: 'KEYPAIR' as EcsAuthType,
  keypairId: undefined as number | undefined,
  adminPassword: '',
  confirmPassword: '',
  vpcId: undefined as number | undefined,
  subnetId: undefined as number | undefined,
  securityGroupId: undefined as number | undefined,
  autoCreateDefaultNetwork: true,
  allocateEip: false,
  eipBandwidthMbps: 5,
  deletionProtection: false,
  userDataTemplate: '',
  userData: '',
  autoShutdownEnabled: true,
  autoShutdownHour: 22,
  permanent: true,
  leaseHours: 24,
  leaseAction: 'STOP' as 'STOP' | 'DELETE',
  remark: ''
})

const tagRows = ref<TagRow[]>([])

const hourOptions = Array.from({ length: 24 }, (_, h) => ({
  value: h,
  label: `${String(h).padStart(2, '0')}:00`
}))

const diskTypeLabels: Record<string, string> = {
  GPSSD: '通用型 SSD (GPSSD)',
  SSD: '超高 IO (SSD)',
  SAS: '高 IO (SAS)'
}

const availabilityZones = computed(() => specs.value.availabilityZones ?? [])
const vcpuOptions = computed(() => specs.value.customOptions?.vcpuOptions ?? [1, 2, 4, 8])
const memoryOptions = computed(() => specs.value.customOptions?.memoryOptions ?? [1, 2, 4, 8, 16])
const diskTypes = computed(() => specs.value.customOptions?.diskTypes ?? ['GPSSD', 'SSD', 'SAS'])
const minSystemDiskGb = computed(() => specs.value.customOptions?.minSystemDiskGb ?? 40)
const maxSystemDiskGb = computed(() => specs.value.customOptions?.maxSystemDiskGb ?? 200)
const maxLeaseHours = computed(() =>
  authStore.isAdmin
    ? (specs.value.customOptions?.maxLeaseHoursForAdmin ?? 720)
    : (specs.value.customOptions?.maxLeaseHoursForUser ?? 168)
)
const leasePresets = computed(() => {
  const base = specs.value.customOptions?.leasePresets ?? [2, 6, 12, 24, 72, 168]
  const filtered = base.filter((h) => Number(h) >= 1 && Number(h) <= maxLeaseHours.value)
  return filtered.length > 0 ? filtered : [2, 6, 12, 24, 72, 168].filter((h) => h <= maxLeaseHours.value)
})
const userDataTemplates = computed(() => specs.value.userDataTemplates ?? [])
const selectedImage = computed<ImageOption | null>(
  () => specs.value.images.find((img) => img.imageId === form.imageId) ?? null
)
const activePrivateImages = computed(() =>
  privateImages.value.filter((item) => item.status === 'ACTIVE')
)
const selectedPrivateImage = computed<PrivateImageItem | null>(
  () => privateImages.value.find((item) => item.id === form.privateImageId) ?? null
)
const effectiveMinDiskGb = computed(() => {
  const imgMin =
    imageSourceMode.value === 'private'
      ? (selectedPrivateImage.value?.minDiskGb ?? 0)
      : (selectedImage.value?.minDiskGb ?? 0)
  return Math.min(maxSystemDiskGb.value, Math.max(minSystemDiskGb.value, imgMin))
})
const showHuaweiNetworkWarning = computed(
  () => runtimeStore.isHuaweiCloud && !form.autoCreateDefaultNetwork && (!form.vpcId || !form.subnetId)
)

const filteredSubnets = computed(() => {
  if (!form.vpcId) return subnets.value
  return subnets.value.filter((s) => s.vpcId === form.vpcId)
})

const passwordStrengthHint = computed(() => {
  const pwd = form.adminPassword
  if (!pwd) return '8-32 位字符，建议包含大小写字母、数字与特殊符号'
  let score = 0
  if (pwd.length >= 8) score++
  if (/[A-Z]/.test(pwd) && /[a-z]/.test(pwd)) score++
  if (/\d/.test(pwd)) score++
  if (/[^a-zA-Z0-9]/.test(pwd)) score++
  if (score >= 4) return '密码强度：高'
  if (score >= 3) return '密码强度：中'
  return '密码强度：偏弱，建议补充大小写字母与数字'
})

const eipQuotaExceeded = computed(() => {
  if (!form.allocateEip || !props.quota) return false
  return props.quota.usedEipCount + 1 > props.quota.maxEipCount
})

const rules: FormRules = {
  instanceName: [
    { required: true, message: '请输入云主机名称', trigger: 'blur' },
    { min: 2, max: 64, message: '名称长度需在 2-64 位之间', trigger: 'blur' }
  ],
  imageId: [
    {
      validator: (_rule, _val, callback) => {
        if (imageSourceMode.value === 'public' && !form.imageId) {
          callback(new Error('请选择操作系统镜像'))
          return
        }
        if (imageSourceMode.value === 'private' && !form.privateImageId) {
          callback(new Error('请选择可用的私有镜像'))
          return
        }
        callback()
      },
      trigger: 'change'
    }
  ],
  remark: [{ max: 255, message: '备注长度不能超过 255 位', trigger: 'blur' }]
}

const selectedFlavor = computed(() =>
  specs.value.flavors.find((f) => f.flavorId === form.flavorId) ?? null
)

const effectiveSpec = computed(() => {
  if (specMode.value === 'preset' && selectedFlavor.value) {
    return {
      vcpu: selectedFlavor.value.vcpu,
      memoryGb: selectedFlavor.value.memoryGb
    }
  }
  return {
    vcpu: costEstimate.value?.resolvedVcpu ?? form.vcpu,
    memoryGb: costEstimate.value?.resolvedMemoryGb ?? form.memoryGb
  }
})

const quotaProjection = computed(() => {
  const q = props.quota
  if (!q) return null
  const addVcpu = effectiveSpec.value.vcpu
  const addMem = effectiveSpec.value.memoryGb
  const nextEcs = q.usedEcsCount + 1
  const nextVcpu = q.usedVcpu + addVcpu
  const nextMem = q.usedMemoryGb + addMem
  const warnings: string[] = []
  if (nextEcs > q.maxEcsCount) warnings.push(`ECS 实例数 (${nextEcs}/${q.maxEcsCount})`)
  if (nextVcpu > q.maxVcpu) warnings.push(`vCPU (${nextVcpu}/${q.maxVcpu})`)
  if (nextMem > q.maxMemoryGb) warnings.push(`内存 (${nextMem}/${q.maxMemoryGb} GB)`)
  if (eipQuotaExceeded.value) warnings.push(`EIP (${q.usedEipCount + 1}/${q.maxEipCount})`)

  return {
    nextEcs,
    maxEcs: q.maxEcsCount,
    nextVcpu,
    maxVcpu: q.maxVcpu,
    nextMem,
    maxMem: q.maxMemoryGb,
    exceeded: warnings.length > 0,
    warningText: warnings.length > 0 ? `预计超出配额：${warnings.join('、')}` : ''
  }
})

function imageSourceLabel(source?: string | null): string {
  const s = (source || '').toLowerCase()
  if (s === 'ims' || s === 'huaweicloud' || s.includes('ims')) return 'IMS 公共镜像'
  return 'Mock 镜像'
}

function isImsSource(source?: string | null): boolean {
  const s = (source || '').toLowerCase()
  return s === 'ims' || s === 'huaweicloud' || s.includes('ims')
}

function handleImageChange(imageId: string) {
  autoAdjustedMinDiskNotice.value = null
  const img = specs.value.images.find((item) => item.imageId === imageId)
  if (img?.minDiskGb && form.systemDiskGb < img.minDiskGb) {
    const target = Math.min(maxSystemDiskGb.value, Math.max(minSystemDiskGb.value, img.minDiskGb))
    form.systemDiskGb = target
    ElMessage.info(`所选镜像最小系统盘要求 ${img.minDiskGb} GB，已自动为您调整系统盘大小`)
  }
}

function handlePrivateImageChange(privateId?: number) {
  form.privateImageId = privateId
  const img = privateImages.value.find((item) => item.id === privateId)
  if (!img) {
    autoAdjustedMinDiskNotice.value = null
    return
  }
  const minReq = Math.min(maxSystemDiskGb.value, Math.max(40, minSystemDiskGb.value, img.minDiskGb || 40))
  if (form.systemDiskGb < minReq) {
    form.systemDiskGb = minReq
  }
  autoAdjustedMinDiskNotice.value = minReq
}

function handleImageSourceModeChange(mode: 'public' | 'private') {
  imageSourceMode.value = mode
  if (mode === 'private') {
    if (form.privateImageId) {
      handlePrivateImageChange(form.privateImageId)
    } else if (activePrivateImages.value.length > 0) {
      handlePrivateImageChange(activePrivateImages.value[0].id)
    } else {
      autoAdjustedMinDiskNotice.value = null
    }
  } else {
    autoAdjustedMinDiskNotice.value = null
    if (form.imageId) {
      handleImageChange(form.imageId)
    }
  }
}

function applySpecsPayload(data: EcsSpec) {
  specs.value = data
  if (data.region) {
    runtimeStore.setRegion(data.region)
  }
  const azList = data.availabilityZones ?? []
  if (azList.length > 0) {
    const exists = azList.some((az) => az.code === form.availabilityZone)
    if (!form.availabilityZone || !exists) {
      const firstAvail = azList.find((az) => az.available) ?? azList[0]
      form.availabilityZone = firstAvail.code
    }
  }
  if (data.flavors.length > 0 && (!form.flavorId || !data.flavors.some((f) => f.flavorId === form.flavorId))) {
    form.flavorId = data.flavors[0].flavorId
  }
  if (data.images.length > 0 && (!form.imageId || !data.images.some((i) => i.imageId === form.imageId))) {
    form.imageId = data.images[0].imageId
  }
  const minRequired = Math.max(
    data.customOptions?.minSystemDiskGb ?? 40,
    specs.value.images.find((i) => i.imageId === form.imageId)?.minDiskGb ?? 0
  )
  if (form.systemDiskGb < minRequired) {
    form.systemDiskGb = Math.min(data.customOptions?.maxSystemDiskGb ?? 200, minRequired)
  }
}

async function refreshSpecsCatalog() {
  loadingSpecs.value = true
  try {
    const data = await fetchEcsSpecsApi(true)
    applySpecsPayload(data)
    ElMessage.success('已刷新云端可用区、规格与镜像目录')
  } finally {
    loadingSpecs.value = false
  }
}

function handleFlavorChange(flavorId: string) {
  const matched = specs.value.flavors.find((f) => f.flavorId === flavorId)
  if (matched) {
    form.vcpu = matched.vcpu
    form.memoryGb = matched.memoryGb
  }
}

function handleSpecModeChange(mode: string | number | boolean | undefined) {
  if (mode === 'preset') {
    if (!form.flavorId && specs.value.flavors.length > 0) {
      form.flavorId = specs.value.flavors[0].flavorId
    }
    if (form.flavorId) {
      handleFlavorChange(form.flavorId)
    }
  }
}

function handleVpcChange(vpcId: number | undefined) {
  if (form.subnetId) {
    const sub = subnets.value.find((s) => s.id === form.subnetId)
    if (!sub || (vpcId && sub.vpcId !== vpcId)) {
      form.subnetId = undefined
    }
  }
  if (!vpcId) {
    form.autoCreateDefaultNetwork = true
  } else {
    form.autoCreateDefaultNetwork = false
  }
}

function selectLeaseMode(isPermanent: boolean, hours?: number) {
  form.permanent = isPermanent
  if (!isPermanent && hours && hours >= 1) {
    form.leaseHours = Math.min(maxLeaseHours.value, hours)
  }
}

function applyUserDataTemplate(templateId: string) {
  if (!templateId) {
    form.userDataTemplate = ''
    form.userData = ''
    return
  }
  const tpl = userDataTemplates.value.find((t) => t.id === templateId)
  if (tpl) {
    form.userDataTemplate = tpl.id
    form.userData = tpl.script
  }
}

function addTagRow() {
  if (tagRows.value.length >= 10) {
    ElMessage.warning('单台云主机最多绑定 10 个标签')
    return
  }
  tagRows.value.push({ key: '', value: '' })
}

function removeTagRow(index: number) {
  tagRows.value.splice(index, 1)
}

async function handleQuickCreateKeyPair() {
  const name = quickKeyName.value.trim()
  if (!/^[a-zA-Z0-9_-]{2,48}$/.test(name)) {
    ElMessage.warning('密钥对名称仅支持 2-48 位字母、数字、下划线或连字符')
    return
  }
  quickKeyCreating.value = true
  try {
    const created = await createKeyPairApi({ name })
    triggerPemDownload(created.privateKeyPem, created.downloadFilename)
    ElMessage.success(`已生成密钥对 ${created.name} 并自动下载 ${created.downloadFilename}，请妥善保管私钥`)
    quickKeyVisible.value = false
    quickKeyName.value = ''
    keypairs.value = await fetchKeyPairsApi()
    form.keypairId = created.id
  } finally {
    quickKeyCreating.value = false
  }
}

function clearEstimateTimer() {
  if (estimateTimer) {
    clearTimeout(estimateTimer)
    estimateTimer = null
  }
}

async function runCostEstimate() {
  const targetVcpu = specMode.value === 'preset' && selectedFlavor.value ? selectedFlavor.value.vcpu : form.vcpu
  const targetMem = specMode.value === 'preset' && selectedFlavor.value ? selectedFlavor.value.memoryGb : form.memoryGb
  estimatingCost.value = true
  try {
    costEstimate.value = await estimateCostApi(
      {
        vcpu: targetVcpu,
        memoryGb: targetMem,
        systemDiskGb: form.systemDiskGb,
        systemDiskType: form.systemDiskType,
        autoMatchOfficialFlavor: specMode.value === 'preset' ? true : form.autoMatchOfficialFlavor
      },
      true
    )
  } catch {
    // Keep last estimate on transient failure
  } finally {
    estimatingCost.value = false
  }
}

function scheduleCostEstimate() {
  if (!props.modelValue) return
  clearEstimateTimer()
  estimateTimer = setTimeout(() => {
    void runCostEstimate()
  }, 250)
}

async function loadAuxiliaryOptions() {
  loadingPrivateImages.value = true
  const [kpRes, vpcRes, subRes, sgRes, privImgRes] = await Promise.allSettled([
    fetchKeyPairsApi(),
    fetchVpcsApi({ page: 1, size: 100 }),
    fetchSubnetsApi({ page: 1, size: 100 }),
    fetchSecurityGroupsApi({ page: 1, size: 100 }),
    fetchPrivateImagesApi()
  ])
  loadingPrivateImages.value = false
  if (kpRes.status === 'fulfilled') {
    keypairs.value = kpRes.value
    if (!form.keypairId && keypairs.value.length > 0) {
      form.keypairId = keypairs.value[0].id
    }
  }
  if (vpcRes.status === 'fulfilled') vpcs.value = vpcRes.value.records
  if (subRes.status === 'fulfilled') subnets.value = subRes.value.records
  if (sgRes.status === 'fulfilled') securityGroups.value = sgRes.value.records
  if (privImgRes.status === 'fulfilled') {
    privateImages.value = privImgRes.value
  }
}

async function initDialog() {
  form.instanceName = ''
  form.availabilityZone = ''
  form.adminPassword = ''
  form.confirmPassword = ''
  form.authType = 'KEYPAIR'
  form.keypairId = undefined
  form.vpcId = undefined
  form.subnetId = undefined
  form.securityGroupId = undefined
  form.autoCreateDefaultNetwork = true
  form.allocateEip = false
  form.eipBandwidthMbps = 5
  form.deletionProtection = false
  form.userDataTemplate = ''
  form.userData = ''
  form.remark = ''
  form.privateImageId = props.initialPrivateImageId ?? undefined
  imageSourceMode.value = props.initialPrivateImageId ? 'private' : 'public'
  autoAdjustedMinDiskNotice.value = null
  tagRows.value = []
  collapseActive.value = []
  specMode.value = 'custom'
  form.vcpu = 2
  form.memoryGb = 4
  form.systemDiskGb = minSystemDiskGb.value
  form.systemDiskType = 'GPSSD'
  form.autoMatchOfficialFlavor = true
  form.permanent = true
  form.leaseHours = Math.min(24, maxLeaseHours.value)
  form.leaseAction = specs.value.customOptions?.defaultLeaseAction === 'DELETE' ? 'DELETE' : 'STOP'

  const defaultHour = props.quota?.defaultAutoShutdownHour ?? 2
  form.autoShutdownEnabled = defaultHour > 0
  form.autoShutdownHour = defaultHour > 0 ? defaultHour % 24 : 22

  if (specs.value.flavors.length === 0 || (specs.value.availabilityZones ?? []).length === 0) {
    loadingSpecs.value = true
    try {
      const data = await fetchEcsSpecsApi(false)
      applySpecsPayload(data)
    } finally {
      loadingSpecs.value = false
    }
  } else {
    applySpecsPayload(specs.value)
  }
  await loadAuxiliaryOptions()
  if (props.initialPrivateImageId) {
    imageSourceMode.value = 'private'
    const matched = activePrivateImages.value.find((item) => item.id === props.initialPrivateImageId)
    if (matched) {
      handlePrivateImageChange(matched.id)
    } else {
      form.privateImageId = undefined
      ElMessage.warning('指定的私有镜像不存在或当前不可用，请重新选择可用私有镜像')
    }
  }
  void runCostEstimate()
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      void initDialog()
    } else {
      clearEstimateTimer()
    }
  }
)

watch(
  [
    () => specMode.value,
    () => form.vcpu,
    () => form.memoryGb,
    () => form.systemDiskGb,
    () => form.systemDiskType,
    () => form.autoMatchOfficialFlavor,
    () => form.flavorId
  ],
  () => {
    scheduleCostEstimate()
  }
)

onBeforeUnmount(() => {
  clearEstimateTimer()
})

function closeDialog() {
  clearEstimateTimer()
  emit('update:modelValue', false)
}

function buildValidatedTags(): Record<string, string> | undefined {
  const result: Record<string, string> = {}
  for (const row of tagRows.value) {
    const k = row.key.trim()
    const v = row.value.trim()
    if (!k && !v) continue
    if (!/^[a-zA-Z0-9._-]{1,32}$/.test(k)) {
      throw new Error(`标签键格式非法（仅支持 1-32 位字母/数字/._-）: ${k || '(空)'}`)
    }
    if (!v || v.length > 48) {
      throw new Error(`标签值不能为空且不超过 48 个字符 (key=${k})`)
    }
    result[k] = v
  }
  return Object.keys(result).length > 0 ? result : undefined
}

async function handleSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  if (specMode.value === 'preset' && !form.flavorId) {
    ElMessage.warning('请选择快捷模板规格')
    return
  }

  if (form.authType === 'KEYPAIR') {
    if (!form.keypairId) {
      ElMessage.warning('请选择或一键生成 SSH 密钥对')
      return
    }
  } else {
    if (!form.adminPassword || form.adminPassword.length < 8 || form.adminPassword.length > 32) {
      ElMessage.warning('初始登录密码长度需在 8-32 位之间')
      return
    }
    if (form.adminPassword !== form.confirmPassword) {
      ElMessage.warning('两次输入的密码不一致')
      return
    }
  }

  let parsedTags: Record<string, string> | undefined
  try {
    parsedTags = buildValidatedTags()
  } catch (err) {
    ElMessage.warning(err instanceof Error ? err.message : '标签格式非法')
    return
  }

  if (quotaProjection.value?.exceeded) {
    ElMessage.warning(quotaProjection.value.warningText)
    return
  }

  submitting.value = true
  try {
    const resolvedLeaseHours = form.permanent
      ? undefined
      : Math.max(1, Math.min(maxLeaseHours.value, Math.round(form.leaseHours || 1)))
    const res = await createEcsApi({
      instanceName: form.instanceName.trim(),
      region: specs.value.region || runtimeStore.region,
      availabilityZone: form.availabilityZone || undefined,
      flavorId: specMode.value === 'preset' ? form.flavorId : undefined,
      vcpu: specMode.value === 'preset' && selectedFlavor.value ? selectedFlavor.value.vcpu : form.vcpu,
      memoryGb: specMode.value === 'preset' && selectedFlavor.value ? selectedFlavor.value.memoryGb : form.memoryGb,
      systemDiskGb: form.systemDiskGb,
      systemDiskType: form.systemDiskType,
      autoMatchOfficialFlavor: specMode.value === 'custom' ? form.autoMatchOfficialFlavor : true,
      imageId: imageSourceMode.value === 'public' ? form.imageId : undefined,
      privateImageId: imageSourceMode.value === 'private' ? form.privateImageId : undefined,
      authType: form.authType,
      keypairId: form.authType === 'KEYPAIR' ? form.keypairId : undefined,
      adminPassword: form.authType === 'PASSWORD' ? form.adminPassword : undefined,
      vpcId: form.vpcId,
      subnetId: form.subnetId,
      securityGroupId: form.securityGroupId,
      autoCreateDefaultNetwork: form.vpcId ? false : form.autoCreateDefaultNetwork,
      allocateEip: form.allocateEip,
      eipBandwidthMbps: form.allocateEip ? form.eipBandwidthMbps : undefined,
      deletionProtection: form.deletionProtection,
      userDataTemplate: form.userDataTemplate || undefined,
      userData: form.userData.trim() ? form.userData : undefined,
      autoShutdownEnabled: form.autoShutdownEnabled,
      autoShutdownHour: form.autoShutdownEnabled ? form.autoShutdownHour : undefined,
      permanent: form.permanent,
      leaseHours: resolvedLeaseHours,
      leaseAction: form.permanent ? undefined : form.leaseAction,
      remark: form.remark.trim() || undefined,
      tags: parsedTags
    })
    ElMessage.success(`云主机创建任务已提交（${res.taskId}）`)
    closeDialog()
    emit('created', res)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="创建弹性云主机 (ECS)"
    width="760px"
    destroy-on-close
    @close="closeDialog"
  >
    <el-form
      ref="formRef"
      v-loading="loadingSpecs"
      :model="form"
      :rules="rules"
      label-width="120px"
    >
      <el-form-item label="云主机名称" prop="instanceName">
        <el-input v-model="form.instanceName" placeholder="例如：web-lab-01" maxlength="64" show-word-limit />
      </el-form-item>

      <el-form-item label="地域与可用区">
        <div class="inline-row">
          <el-tag size="small" type="info" effect="plain">
            地域：{{ specs.region || runtimeStore.region }}
          </el-tag>
          <el-select
            v-model="form.availabilityZone"
            placeholder="自动选择可用区"
            style="flex: 1"
            clearable
          >
            <el-option
              v-for="az in availabilityZones"
              :key="az.code"
              :label="`${az.name} (${az.code})${az.available ? '' : ' · 资源紧张'}`"
              :value="az.code"
              :disabled="!az.available"
            />
          </el-select>
          <el-button
            size="small"
            :icon="Refresh"
            :loading="loadingSpecs"
            @click="refreshSpecsCatalog"
          >
            刷新云端目录
          </el-button>
        </div>
      </el-form-item>

      <el-form-item label="规格模式">
        <el-radio-group v-model="specMode" @change="handleSpecModeChange">
          <el-radio-button value="custom">自定义配置</el-radio-button>
          <el-radio-button value="preset">快捷模板</el-radio-button>
        </el-radio-group>
        <el-tag v-if="specs.cloudMode" size="small" type="info" style="margin-left: 10px">
          云驱动: {{ specs.cloudMode }}
        </el-tag>
      </el-form-item>

      <template v-if="specMode === 'custom'">
        <el-form-item label="vCPU 核数">
          <div class="chip-group">
            <el-button
              v-for="cpu in vcpuOptions"
              :key="cpu"
              size="small"
              :type="form.vcpu === cpu ? 'primary' : 'default'"
              :plain="form.vcpu !== cpu"
              @click="form.vcpu = cpu"
            >
              {{ cpu }} 核
            </el-button>
          </div>
        </el-form-item>

        <el-form-item label="内存容量">
          <div class="chip-group">
            <el-button
              v-for="mem in memoryOptions"
              :key="mem"
              size="small"
              :type="form.memoryGb === mem ? 'primary' : 'default'"
              :plain="form.memoryGb !== mem"
              @click="form.memoryGb = mem"
            >
              {{ mem }} GB
            </el-button>
          </div>
        </el-form-item>

        <el-form-item label="官方规格匹配">
          <el-switch
            v-model="form.autoMatchOfficialFlavor"
            active-text="自动向上匹配华为云官方规格"
            inactive-text="保留自定义规格"
          />
        </el-form-item>
      </template>

      <el-form-item v-else label="快捷模板">
        <el-select
          v-model="form.flavorId"
          placeholder="请选择计算规格"
          style="width: 100%"
          @change="handleFlavorChange"
        >
          <el-option
            v-for="f in specs.flavors"
            :key="f.flavorId"
            :label="`${f.name} (${f.vcpu}C / ${f.memoryGb}G)${f.hourlyPrice ? ` · ¥${f.hourlyPrice.toFixed(2)}/h` : ''} - ${f.description}`"
            :value="f.flavorId"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="系统盘类型">
        <el-radio-group v-model="form.systemDiskType">
          <el-radio-button v-for="dt in diskTypes" :key="dt" :value="dt">
            {{ diskTypeLabels[dt] || dt }}
          </el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="系统盘大小">
        <div class="slider-row">
          <el-slider
            v-model="form.systemDiskGb"
            :min="effectiveMinDiskGb"
            :max="maxSystemDiskGb"
            :step="10"
            style="flex: 1"
          />
          <el-input-number
            v-model="form.systemDiskGb"
            :min="effectiveMinDiskGb"
            :max="maxSystemDiskGb"
            :step="10"
            size="small"
            style="width: 110px"
          />
          <span class="unit-label">GB</span>
        </div>
        <div v-if="imageSourceMode === 'private' && autoAdjustedMinDiskNotice" style="margin-top: 6px">
          <el-tag type="warning" effect="plain" size="small">
            已按私有镜像要求将系统盘下限调整为 {{ autoAdjustedMinDiskNotice }} GiB
          </el-tag>
        </div>
        <div
          v-else-if="imageSourceMode === 'public' && selectedImage?.minDiskGb"
          class="field-hint"
        >
          所选镜像要求最小系统盘 ≥ {{ selectedImage.minDiskGb }} GB
        </div>
      </el-form-item>

      <!-- Real-time cost estimate & Huawei Cloud compatibility card -->
      <div v-loading="estimatingCost" class="cost-card">
        <div class="cost-card-header">
          <span class="cost-title">实时费用与规格兼容性预估</span>
          <div v-if="costEstimate" class="cost-tags">
            <span
              v-if="costEstimate.pricingSourceLabel"
              class="kd-pill-tag pricing-badge"
              :class="
                costEstimate.pricingSource === 'HUAWEICLOUD_BSS'
                  ? 'is-bss'
                  : costEstimate.fallbackReason
                    ? 'is-fallback'
                    : 'is-ref'
              "
            >
              <span
                class="kd-dot"
                :class="
                  costEstimate.pricingSource === 'HUAWEICLOUD_BSS'
                    ? 'kd-dot-running'
                    : costEstimate.fallbackReason
                      ? 'kd-dot-amber'
                      : 'kd-dot-muted'
                "
              />
              {{ costEstimate.pricingSourceLabel }}
            </span>
            <el-tag size="small" :type="costEstimate.officialMatch ? 'success' : 'warning'">
              {{ costEstimate.officialMatch ? '官方规格匹配' : '自定义组合规格' }}
            </el-tag>
            <el-tag size="small" :type="costEstimate.compatibleWithCurrentMode ? 'success' : 'danger'">
              {{ costEstimate.compatibleWithCurrentMode ? '当前云模式兼容' : '真实云需匹配官方规格' }}
            </el-tag>
          </div>
        </div>
        <template v-if="costEstimate">
          <div class="cost-price-row">
            <span class="price-main kd-num">¥{{ costEstimate.hourlyCost.toFixed(4) }} <small>/ 小时</small></span>
            <span class="price-sub kd-num">预估日费 ¥{{ costEstimate.dailyCost.toFixed(2) }}</span>
            <span class="price-sub kd-num">预估月费 ¥{{ costEstimate.monthlyCost.toFixed(2) }}</span>
            <span class="price-sub">
              解析规格: {{ costEstimate.resolvedFlavor }} ({{ costEstimate.resolvedVcpu }}C/{{ costEstimate.resolvedMemoryGb }}G)
            </span>
          </div>
          <div class="cost-hint">
            计算 ¥{{ costEstimate.computeHourly.toFixed(4) }}/h + 系统盘 ¥{{ costEstimate.diskHourly.toFixed(4) }}/h ·
            {{ costEstimate.compatibilityHint }}
          </div>
          <div v-if="costEstimate.pricingNote" class="pricing-note-caption">
            {{ costEstimate.pricingNote }}
          </div>
          <el-alert
            v-if="costEstimate.fallbackReason"
            style="margin-top: 8px"
            type="warning"
            show-icon
            :closable="false"
            :title="costEstimate.fallbackReason"
          />
        </template>
      </div>

      <el-form-item label="操作系统镜像" prop="imageId" style="margin-top: 14px">
        <div style="width: 100%">
          <el-radio-group
            :model-value="imageSourceMode"
            size="small"
            style="margin-bottom: 10px"
            @change="(val: unknown) => handleImageSourceModeChange(val as 'public' | 'private')"
          >
            <el-radio-button value="public">公共镜像</el-radio-button>
            <el-radio-button value="private">我的私有镜像 ({{ activePrivateImages.length }})</el-radio-button>
          </el-radio-group>
        </div>

        <template v-if="imageSourceMode === 'public'">
          <el-select
            v-model="form.imageId"
            placeholder="请选择镜像"
            filterable
            style="width: 100%"
            @change="handleImageChange"
          >
            <el-option
              v-for="img in specs.images"
              :key="img.imageId"
              :label="`${img.name} (${img.osType})`"
              :value="img.imageId"
            >
              <div class="img-option-row">
                <span class="img-option-name">{{ img.name }}</span>
                <div class="img-option-tags">
                  <el-tag size="small" :type="isImsSource(img.source) ? 'success' : 'info'" effect="plain">
                    {{ imageSourceLabel(img.source) }}
                  </el-tag>
                  <span class="img-min-disk">≥{{ img.minDiskGb || 40 }}GB</span>
                </div>
              </div>
            </el-option>
          </el-select>
          <div v-if="selectedImage" class="field-hint">
            镜像来源：<el-tag size="small" :type="isImsSource(selectedImage.source) ? 'success' : 'info'" effect="plain">{{ imageSourceLabel(selectedImage.source) }}</el-tag>
            <span v-if="selectedImage.osVersion" style="margin-left: 8px">版本：{{ selectedImage.osVersion }}</span>
            <span v-if="selectedImage.minDiskGb" style="margin-left: 8px">最小系统盘：{{ selectedImage.minDiskGb }} GB</span>
          </div>
        </template>

        <template v-else>
          <el-select
            v-model="form.privateImageId"
            placeholder="请选择可用的私有镜像"
            filterable
            :loading="loadingPrivateImages"
            style="width: 100%"
            @change="(val: unknown) => handlePrivateImageChange(val as number)"
          >
            <el-option
              v-for="img in activePrivateImages"
              :key="img.id"
              :label="`${img.name} (${img.osType || 'Linux'})`"
              :value="img.id"
            >
              <div class="img-option-row">
                <span class="img-option-name">{{ img.name }}</span>
                <div class="img-option-tags">
                  <el-tag size="small" type="success" effect="plain">{{ img.osType || 'Linux' }}</el-tag>
                  <span class="img-min-disk">≥{{ img.minDiskGb }} GiB</span>
                </div>
              </div>
            </el-option>
          </el-select>
          <div v-if="activePrivateImages.length === 0 && !loadingPrivateImages" class="field-hint">
            暂无可用 (ACTIVE) 私有镜像，可先在「云主机 ECS」中将实例关机后制作私有镜像。
          </div>
          <div v-else-if="selectedPrivateImage" class="field-hint">
            镜像来源：<el-tag size="small" type="success" effect="plain">私有镜像</el-tag>
            <span v-if="selectedPrivateImage.sourceEcsName" style="margin-left: 8px">
              源实例：{{ selectedPrivateImage.sourceEcsName }}
            </span>
            <span style="margin-left: 8px">最小系统盘：{{ selectedPrivateImage.minDiskGb }} GiB</span>
            <span v-if="selectedPrivateImage.description" style="margin-left: 8px">
              备注：{{ selectedPrivateImage.description }}
            </span>
          </div>
        </template>
      </el-form-item>

      <!-- Section 1: Login Auth -->
      <el-divider content-position="left">登录凭证（推荐 SSH 密钥对）</el-divider>

      <el-form-item label="登录方式">
        <el-radio-group v-model="form.authType">
          <el-radio-button value="KEYPAIR">SSH 密钥对（推荐）</el-radio-button>
          <el-radio-button value="PASSWORD">自定义密码</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item v-if="form.authType === 'KEYPAIR'" label="选择密钥对">
        <div class="inline-row">
          <el-select
            v-model="form.keypairId"
            placeholder="请选择 SSH 密钥对"
            style="flex: 1"
            clearable
          >
            <el-option
              v-for="kp in keypairs"
              :key="kp.id"
              :label="`${kp.name} (${kp.algorithm} · ${kp.fingerprint})`"
              :value="kp.id"
            />
          </el-select>
          <el-button type="primary" plain :icon="Key" @click="quickKeyVisible = true">
            一键生成密钥对
          </el-button>
        </div>
        <div v-if="keypairs.length === 0" class="field-hint warning">
          当前账号尚无 SSH 密钥对，点击右侧“一键生成密钥对”即可自动下载 .pem 并选中。
        </div>
      </el-form-item>

      <template v-else>
        <el-form-item label="初始登录密码">
          <el-input
            v-model="form.adminPassword"
            type="password"
            show-password
            placeholder="8-32 位字符，建议包含大小写字母和数字"
          />
          <div class="field-hint">{{ passwordStrengthHint }}</div>
        </el-form-item>
        <el-form-item label="确认登录密码">
          <el-input
            v-model="form.confirmPassword"
            type="password"
            show-password
            placeholder="请再次输入初始密码"
          />
        </el-form-item>
      </template>

      <!-- Section 2: Network & Auto-EIP -->
      <el-divider content-position="left">网络与公网装配</el-divider>

      <el-row :gutter="12">
        <el-col :span="8">
          <el-form-item label="VPC" label-width="60px">
            <el-select
              v-model="form.vpcId"
              placeholder="自动装配"
              clearable
              style="width: 100%"
              @change="handleVpcChange"
            >
              <el-option v-for="v in vpcs" :key="v.id" :label="`${v.vpcName} (${v.cidrBlock})`" :value="v.id" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="8">
          <el-form-item label="子网" label-width="60px">
            <el-select v-model="form.subnetId" placeholder="自动装配" clearable style="width: 100%">
              <el-option
                v-for="s in filteredSubnets"
                :key="s.id"
                :label="`${s.subnetName} (${s.cidrBlock})`"
                :value="s.id"
              />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="8">
          <el-form-item label="安全组" label-width="65px">
            <el-select v-model="form.securityGroupId" placeholder="自动装配" clearable style="width: 100%">
              <el-option v-for="sg in securityGroups" :key="sg.id" :label="sg.sgName" :value="sg.id" />
            </el-select>
          </el-form-item>
        </el-col>
      </el-row>

      <el-form-item v-if="!form.vpcId" label="默认网络装配">
        <el-switch
          v-model="form.autoCreateDefaultNetwork"
          active-text="未指定 VPC 时自动装配 default-vpc / 子网 / 放行 SSH 22 安全组"
        />
        <el-alert
          v-if="showHuaweiNetworkWarning"
          style="margin-top: 8px"
          type="warning"
          show-icon
          :closable="false"
          title="华为云实盘提示：关闭自动装配且未选定 VPC 与子网时，无法完成网卡创建。请先选择目标 VPC/子网或保持自动装配开启。"
        />
      </el-form-item>

      <el-form-item label="自动绑定 EIP">
        <div class="inline-row">
          <el-switch
            v-model="form.allocateEip"
            active-text="创建后自动申请并绑定公网 EIP"
            inactive-text="暂不分配公网 IP"
          />
        </div>
        <div v-if="form.allocateEip" class="slider-row" style="margin-top: 8px">
          <span class="unit-label">公网带宽：</span>
          <el-slider v-model="form.eipBandwidthMbps" :min="1" :max="300" style="flex: 1" />
          <el-input-number v-model="form.eipBandwidthMbps" :min="1" :max="300" size="small" style="width: 110px" />
          <span class="unit-label">Mbps</span>
        </div>
        <div v-if="eipQuotaExceeded" class="field-hint warning">
          当前 EIP 已用 {{ quota?.usedEipCount }}/{{ quota?.maxEipCount }} 个，开启自动分配将超出配额！
        </div>
      </el-form-item>

      <!-- Section 3: Cloud-Init User-Data -->
      <el-collapse v-model="collapseActive" style="margin-bottom: 14px">
        <el-collapse-item title="开机初始化脚本（Cloud-Init User-Data，选填）" name="userdata">
          <div class="chip-group" style="margin-bottom: 8px">
            <el-button
              v-for="tpl in userDataTemplates"
              :key="tpl.id"
              size="small"
              :type="form.userDataTemplate === tpl.id ? 'primary' : 'default'"
              :plain="form.userDataTemplate !== tpl.id"
              @click="applyUserDataTemplate(tpl.id)"
            >
              {{ tpl.name }}
            </el-button>
            <el-button size="small" @click="applyUserDataTemplate('')">清空</el-button>
          </div>
          <el-input
            v-model="form.userData"
            type="textarea"
            :rows="5"
            maxlength="16384"
            show-word-limit
            class="mono-textarea"
            placeholder="#!/bin/bash&#10;apt-get update && apt-get install -y nginx"
          />
        </el-collapse-item>
      </el-collapse>

      <!-- Section 4: Lease, Protection & Tags -->
      <el-form-item label="资源租期模式">
        <el-radio-group v-model="form.permanent">
          <el-radio-button :value="true">永久（不限租期）</el-radio-button>
          <el-radio-button :value="false">定时租期</el-radio-button>
        </el-radio-group>
        <span class="unit-label" style="margin-left: 10px">
          {{ form.permanent ? '不会触发租期回收（支持创建后随时设置/续期）' : `有效时长 1~${maxLeaseHours} 小时` }}
        </span>
      </el-form-item>

      <template v-if="!form.permanent">
        <el-form-item label="租期时长">
          <div class="chip-group">
            <el-button
              v-for="h in leasePresets"
              :key="h"
              size="small"
              :type="form.leaseHours === h ? 'primary' : 'default'"
              :plain="form.leaseHours !== h"
              @click="selectLeaseMode(false, h)"
            >
              {{ h }} 小时
            </el-button>
          </div>
        </el-form-item>

        <el-form-item label="精确时长与策略">
          <div class="lease-inline">
            <el-input-number v-model="form.leaseHours" :min="1" :max="maxLeaseHours" size="small" style="width: 110px" />
            <span class="unit-label">小时后（上限 {{ maxLeaseHours }}h）</span>
            <el-radio-group v-model="form.leaseAction" size="small">
              <el-radio-button value="STOP">到期自动关机（保数据）</el-radio-button>
              <el-radio-button value="DELETE">到期自动释放（高危：销毁实例）</el-radio-button>
            </el-radio-group>
          </div>
          <el-alert
            v-if="form.leaseAction === 'DELETE'"
            style="margin-top: 8px"
            type="warning"
            show-icon
            :closable="false"
            title="高危提醒：选择“到期自动释放”将在租期届满时销毁云主机实例与系统盘，建议常规业务场景优先选择“到期自动关机”。"
          />
        </el-form-item>
      </template>

      <el-form-item label="定时自动关机">
        <div class="shutdown-row">
          <el-switch v-model="form.autoShutdownEnabled" active-text="开启" inactive-text="关闭" />
          <el-select
            v-if="form.autoShutdownEnabled"
            v-model="form.autoShutdownHour"
            style="width: 140px; margin-left: 16px"
          >
            <el-option v-for="h in hourOptions" :key="h.value" :label="`每日 ${h.label}`" :value="h.value" />
          </el-select>
        </div>
      </el-form-item>

      <el-form-item label="开启删除保护">
        <el-switch
          v-model="form.deletionProtection"
          active-text="开启防误删锁（删除前需显式关闭）"
          inactive-text="未开启"
        />
      </el-form-item>

      <el-form-item label="资源标签 (Tags)">
        <div class="tags-editor">
          <div v-for="(tag, idx) in tagRows" :key="idx" class="tag-row">
            <el-input v-model="tag.key" size="small" placeholder="键 e.g. env" style="width: 150px" maxlength="32" />
            <span>:</span>
            <el-input v-model="tag.value" size="small" placeholder="值 e.g. prod" style="width: 180px" maxlength="48" />
            <el-button size="small" link type="danger" :icon="Delete" @click="removeTagRow(idx)" />
          </div>
          <el-button size="small" plain :icon="Plus" @click="addTagRow">
            添加标签 ({{ tagRows.length }}/10)
          </el-button>
        </div>
      </el-form-item>

      <el-form-item label="备注信息" prop="remark">
        <el-input v-model="form.remark" placeholder="选填，例如：核心业务运行环境" maxlength="255" />
      </el-form-item>

      <el-alert
        v-if="quotaProjection"
        :title="
          quotaProjection.exceeded
            ? quotaProjection.warningText
            : `创建后预计配额占用：ECS ${quotaProjection.nextEcs}/${quotaProjection.maxEcs} · vCPU ${quotaProjection.nextVcpu}/${quotaProjection.maxVcpu} · 内存 ${quotaProjection.nextMem}/${quotaProjection.maxMem} GB`
        "
        :type="quotaProjection.exceeded ? 'error' : 'info'"
        show-icon
        :closable="false"
      />
    </el-form>

    <!-- Inline Quick KeyPair Generation Modal -->
    <el-dialog v-model="quickKeyVisible" title="一键生成 SSH 密钥对" width="400px" append-to-body>
      <el-input
        v-model="quickKeyName"
        placeholder="输入密钥名称（2-48位字母数字_-），如 lab-key-01"
        maxlength="48"
        @keyup.enter="handleQuickCreateKeyPair"
      />
      <template #footer>
        <el-button @click="quickKeyVisible = false">取消</el-button>
        <el-button type="primary" :loading="quickKeyCreating" @click="handleQuickCreateKeyPair">
          生成、下载并选中
        </el-button>
      </template>
    </el-dialog>

    <template #footer>
      <el-button @click="closeDialog">取消</el-button>
      <el-button
        type="primary"
        :loading="submitting"
        :disabled="Boolean(quotaProjection?.exceeded)"
        @click="handleSubmit"
      >
        提交创建任务
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.chip-group {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.inline-row {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
}

.slider-row {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 14px;
}

.unit-label {
  font-size: 12px;
  color: #606266;
}

.field-hint {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
}

.field-hint.warning {
  color: #e6a23c;
}

.cost-card {
  margin-left: 20px;
  padding: 12px 14px;
  border-radius: 6px;
  background: #f5f8ff;
  border: 1px solid #d9e6ff;
}

.cost-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.cost-title {
  font-size: 13px;
  font-weight: 600;
  color: #1f2d3d;
}

.cost-tags {
  display: flex;
  gap: 6px;
}

.cost-price-row {
  margin-top: 8px;
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 14px;
}

.price-main {
  font-size: 18px;
  font-weight: 700;
  color: #409eff;
}

.price-main small {
  font-size: 12px;
  font-weight: 400;
  color: #606266;
}

.price-sub {
  font-size: 12px;
  color: #606266;
}

.cost-hint {
  margin-top: 6px;
  font-size: 12px;
  color: #606266;
}

.lease-inline,
.shutdown-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.tags-editor {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.tag-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mono-textarea :deep(textarea) {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}

.img-option-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}

.img-option-name {
  overflow: hidden;
  text-overflow: ellipsis;
}

.img-option-tags {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.img-min-disk {
  font-size: 11px;
  color: #79879c;
}

.pricing-badge.is-bss {
  background: var(--kd-green-soft, #eaf7f0);
  color: var(--kd-green-dark, #43a375);
  border: 1px solid #bce8d2;
}

.pricing-badge.is-fallback {
  background: var(--kd-amber-soft, #fef6e6);
  color: #9c6514;
  border: 1px solid #f7d9a3;
}

.pricing-badge.is-ref {
  background: var(--kd-bg-canvas, #eff4f9);
  color: var(--kd-text-secondary, #5f708a);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.pricing-note-caption {
  margin-top: 4px;
  font-size: 11px;
  color: var(--kd-text-muted, #79879c);
  line-height: 1.4;
}
</style>
