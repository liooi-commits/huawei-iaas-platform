<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { WarningFilled } from '@element-plus/icons-vue'
import {
  changeEcsOsApi,
  fetchEcsSpecsApi,
  reinstallEcsOsApi,
  type EcsAuthType,
  type EcsCreateResponse,
  type EcsInstance,
  type EcsSpec,
  type ImageOption
} from '@/api/ecs'
import { fetchKeyPairsApi, type KeyPairItem } from '@/api/keypair'
import DangerConfirmDialog from '@/components/DangerConfirmDialog.vue'
import { validateHuaweiCloudPassword } from './ecsHelpers'

const props = defineProps<{
  modelValue: boolean
  instance: EcsInstance | null
  initialMode?: 'reinstall' | 'change'
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'submitted', res: EcsCreateResponse, action: 'REINSTALL_OS' | 'CHANGE_OS'): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val)
})

const formRef = ref<FormInstance>()
const loadingCatalog = ref(false)
const submitting = ref(false)
const dangerConfirmVisible = ref(false)
const mode = ref<'reinstall' | 'change'>('reinstall')
const specs = ref<EcsSpec>({ flavors: [], images: [] })
const keypairs = ref<KeyPairItem[]>([])
const collapseActive = ref<string[]>([])

const form = reactive({
  imageId: '',
  authType: 'KEYPAIR' as EcsAuthType,
  keypairId: undefined as number | undefined,
  adminPassword: '',
  confirmPassword: '',
  userDataTemplate: '',
  userData: ''
})

const currentDiskGb = computed(() => props.instance?.systemDiskGb ?? 40)
const userDataTemplates = computed(() => specs.value.userDataTemplates ?? [])
const selectedImage = computed<ImageOption | null>(
  () => specs.value.images.find((img) => img.imageId === form.imageId) ?? null
)

function isImageDiskTooSmall(img: ImageOption): boolean {
  const minRequired = img.minDiskGb ?? 40
  return minRequired > currentDiskGb.value
}

const rules: FormRules = {
  imageId: [
    {
      validator: (_rule, value, callback) => {
        if (mode.value === 'change' && !value) {
          callback(new Error('请选择目标操作系统镜像'))
          return
        }
        if (mode.value === 'change' && selectedImage.value && isImageDiskTooSmall(selectedImage.value)) {
          callback(
            new Error(
              `该镜像最低要求系统盘 ${selectedImage.value.minDiskGb} GiB，当前实例仅 ${currentDiskGb.value} GiB`
            )
          )
          return
        }
        callback()
      },
      trigger: 'change'
    }
  ],
  keypairId: [
    {
      validator: (_rule, value, callback) => {
        if (form.authType === 'KEYPAIR' && !value) {
          callback(new Error('请选择 SSH 密钥对'))
        } else {
          callback()
        }
      },
      trigger: 'change'
    }
  ],
  adminPassword: [
    {
      validator: (_rule, value, callback) => {
        if (form.authType !== 'PASSWORD') {
          callback()
          return
        }
        const err = validateHuaweiCloudPassword(value || '')
        if (err) {
          callback(new Error(err))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    {
      validator: (_rule, value, callback) => {
        if (form.authType !== 'PASSWORD') {
          callback()
          return
        }
        if (!value) {
          callback(new Error('请再次确认系统密码'))
        } else if (value !== form.adminPassword) {
          callback(new Error('两次输入的密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

async function loadCatalogAndKeys() {
  loadingCatalog.value = true
  try {
    const [specRes, kpRes] = await Promise.all([fetchEcsSpecsApi(false), fetchKeyPairsApi()])
    specs.value = specRes
    keypairs.value = kpRes || []

    if (form.authType === 'KEYPAIR' && !form.keypairId && keypairs.value.length > 0) {
      const existingKpId = props.instance?.keypairId
      const found = keypairs.value.find((k) => k.id === existingKpId)
      form.keypairId = found ? found.id : keypairs.value[0].id
    }

    if (mode.value === 'change' && !form.imageId && specRes.images?.length) {
      const compatible = specRes.images.find(
        (img) => !isImageDiskTooSmall(img) && img.imageId !== props.instance?.imageId
      )
      const fallback = specRes.images.find((img) => !isImageDiskTooSmall(img))
      form.imageId = compatible?.imageId || fallback?.imageId || ''
    }
  } finally {
    loadingCatalog.value = false
  }
}

watch(
  () => [props.modelValue, props.instance?.id, props.initialMode] as const,
  ([open]) => {
    if (open && props.instance) {
      mode.value = props.initialMode ?? 'reinstall'
      form.imageId = ''
      form.authType = props.instance.authType === 'KEYPAIR' ? 'KEYPAIR' : 'KEYPAIR'
      form.keypairId = props.instance.keypairId ?? undefined
      form.adminPassword = ''
      form.confirmPassword = ''
      form.userDataTemplate = ''
      form.userData = ''
      collapseActive.value = []
      dangerConfirmVisible.value = false
      void loadCatalogAndKeys()
    }
  }
)

watch(mode, (nextMode) => {
  if (nextMode === 'change' && !form.imageId && specs.value.images?.length) {
    const compatible = specs.value.images.find(
      (img) => !isImageDiskTooSmall(img) && img.imageId !== props.instance?.imageId
    )
    const fallback = specs.value.images.find((img) => !isImageDiskTooSmall(img))
    form.imageId = compatible?.imageId || fallback?.imageId || ''
  }
})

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

async function handlePrepareSubmit() {
  if (!formRef.value || !props.instance) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  if (form.userData && form.userData.length > 16384) {
    ElMessage.warning('Cloud-Init 初始化脚本长度不能超过 16384 字符')
    return
  }
  dangerConfirmVisible.value = true
}

async function confirmOsOperation() {
  if (!props.instance) return
  submitting.value = true
  try {
    const commonPayload = {
      authType: form.authType,
      keypairId: form.authType === 'KEYPAIR' ? form.keypairId : undefined,
      adminPassword: form.authType === 'PASSWORD' ? form.adminPassword : undefined,
      userDataTemplate: form.userDataTemplate || undefined,
      userData: form.userData.trim() ? form.userData : undefined
    }
    if (mode.value === 'change') {
      const res = await changeEcsOsApi(props.instance.id, {
        imageId: form.imageId,
        ...commonPayload
      })
      ElMessage.success(`已提交切换操作系统任务（${res.taskId}）`)
      dangerConfirmVisible.value = false
      visible.value = false
      emit('submitted', res, 'CHANGE_OS')
    } else {
      const res = await reinstallEcsOsApi(props.instance.id, commonPayload)
      ElMessage.success(`已提交重装操作系统任务（${res.taskId}）`)
      dangerConfirmVisible.value = false
      visible.value = false
      emit('submitted', res, 'REINSTALL_OS')
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="`重装 / 切换操作系统 - ${instance?.instanceName || ''}`"
    width="660px"
    destroy-on-close
  >
    <div v-loading="loadingCatalog">
      <el-alert type="warning" :closable="false" class="mb-14">
        <template #title>
          <span style="display: inline-flex; align-items: center; gap: 6px">
            <el-icon><WarningFilled /></el-icon>
            高危提示：重装或切换操作系统会彻底格式化系统盘并清除盘内所有数据（数据盘保持挂载），请确认已备份关键数据。
          </span>
        </template>
      </el-alert>

      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-form-item label="操作模式">
          <el-radio-group v-model="mode">
            <el-radio-button value="reinstall">重装原系统</el-radio-button>
            <el-radio-button value="change">切换镜像</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="当前镜像">
          <span class="kd-num">{{ instance?.imageId || '-' }}</span>
          <span class="sub-hint">（当前系统盘：{{ currentDiskGb }} GiB）</span>
        </el-form-item>

        <el-form-item v-if="mode === 'change'" label="目标镜像" prop="imageId">
          <el-select v-model="form.imageId" placeholder="请选择兼容的公共镜像" style="width: 100%" filterable>
            <el-option
              v-for="img in specs.images"
              :key="img.imageId"
              :label="`${img.name} (${img.osType}${img.osVersion ? ' ' + img.osVersion : ''})`"
              :value="img.imageId"
              :disabled="isImageDiskTooSmall(img)"
            >
              <div class="img-opt-row">
                <span>{{ img.name }}</span>
                <span class="img-opt-meta">
                  最低 {{ img.minDiskGb ?? 40 }} GiB
                  <el-tag v-if="isImageDiskTooSmall(img)" size="small" type="danger">系统盘不足</el-tag>
                </span>
              </div>
            </el-option>
          </el-select>
        </el-form-item>

        <el-form-item label="登录凭证">
          <el-radio-group v-model="form.authType">
            <el-radio-button value="KEYPAIR">SSH 密钥对（推荐）</el-radio-button>
            <el-radio-button value="PASSWORD">设置管理员密码</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item v-if="form.authType === 'KEYPAIR'" label="选择密钥对" prop="keypairId">
          <el-select
            v-model="form.keypairId"
            placeholder="请选择 SSH 密钥对"
            style="width: 100%"
            filterable
          >
            <el-option
              v-for="kp in keypairs"
              :key="kp.id"
              :label="`${kp.name} (${kp.algorithm} · ${kp.fingerprint})`"
              :value="kp.id"
            />
          </el-select>
          <div v-if="keypairs.length === 0" class="sub-hint warning">
            当前暂无可用 SSH 密钥对，请先前往“SSH 密钥对”页面创建/导入，或切换为密码登录。
          </div>
        </el-form-item>

        <template v-else>
          <el-form-item label="root 新密码" prop="adminPassword">
            <el-input
              v-model="form.adminPassword"
              type="password"
              show-password
              placeholder="8-26 位，不含空格，至少含大写/小写/数字/符号中 3 类"
            />
          </el-form-item>
          <el-form-item label="确认新密码" prop="confirmPassword">
            <el-input
              v-model="form.confirmPassword"
              type="password"
              show-password
              placeholder="请再次输入新密码"
            />
          </el-form-item>
        </template>

        <el-collapse v-model="collapseActive" class="userdata-collapse">
          <el-collapse-item title="Cloud-Init 初始化脚本（可选）" name="userdata">
            <el-form-item label="预置模板">
              <el-select
                v-model="form.userDataTemplate"
                placeholder="可选套用标准初始化脚本"
                clearable
                style="width: 100%"
                @change="applyUserDataTemplate"
              >
                <el-option
                  v-for="tpl in userDataTemplates"
                  :key="tpl.id"
                  :label="`${tpl.name} - ${tpl.description}`"
                  :value="tpl.id"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="脚本内容">
              <el-input
                v-model="form.userData"
                type="textarea"
                :rows="5"
                maxlength="16384"
                show-word-limit
                placeholder="#!/bin/bash&#10;# 留空表示不注入新的 Cloud-Init 脚本"
              />
            </el-form-item>
          </el-collapse-item>
        </el-collapse>
      </el-form>
    </div>

    <template #footer>
      <el-button :disabled="submitting" @click="visible = false">取消</el-button>
      <el-button type="danger" :loading="submitting" @click="handlePrepareSubmit">
        {{ mode === 'change' ? '下一步：确认切换系统' : '下一步：确认重装系统' }}
      </el-button>
    </template>

    <DangerConfirmDialog
      v-model="dangerConfirmVisible"
      :title="mode === 'change' ? '高危操作确认：切换操作系统' : '高危操作确认：重装操作系统'"
      resource-type="云主机系统盘"
      :resource-name="instance?.instanceName || ''"
      :warning-text="
        mode === 'change'
          ? `即将把实例系统镜像切换为 ${selectedImage?.name || form.imageId}，系统盘原有数据将被彻底清空且无法恢复！`
          : '即将重装当前实例操作系统，系统盘原有数据将被彻底清空且无法恢复！'
      "
      :confirm-button-text="mode === 'change' ? '确认切换系统' : '确认重装系统'"
      :loading="submitting"
      @confirm="confirmOsOperation"
    />
  </el-dialog>
</template>

<style scoped>
.mb-14 {
  margin-bottom: 14px;
}

.sub-hint {
  margin-left: 8px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.sub-hint.warning {
  margin-left: 0;
  margin-top: 4px;
  color: #b45309;
}

.img-opt-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  width: 100%;
  gap: 8px;
}

.img-opt-meta {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.userdata-collapse {
  margin-top: 6px;
}
</style>
