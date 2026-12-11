<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { InfoFilled, WarningFilled } from '@element-plus/icons-vue'
import { resetEcsPasswordApi, type EcsInstance } from '@/api/ecs'
import { validateHuaweiCloudPassword } from './ecsHelpers'

const props = defineProps<{
  modelValue: boolean
  instance: EcsInstance | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'updated'): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)
const form = reactive({
  newPassword: '',
  confirmPassword: ''
})

const isStopped = computed(() => props.instance?.status === 'STOPPED')

const rules: FormRules = {
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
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
    { required: true, message: '请再次确认新密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (value !== form.newPassword) {
          callback(new Error('两次输入的密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.newPassword = ''
      form.confirmPassword = ''
    }
  }
)

function closeDialog() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!formRef.value || !props.instance) return
  if (!isStopped.value) {
    ElMessage.warning('仅已关机（STOPPED）状态的云主机支持一键重置密码')
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await resetEcsPasswordApi(props.instance.id, { newPassword: form.newPassword })
    ElMessage.success('云主机密码重置成功')
    closeDialog()
    emit('updated')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="`重置密码 - ${instance?.instanceName || ''}`"
    width="490px"
    destroy-on-close
    @close="closeDialog"
  >
    <el-alert type="info" :closable="false" style="margin-bottom: 14px">
      <template #title>
        <div style="display: flex; align-items: flex-start; gap: 6px; font-size: 12px; line-height: 1.55">
          <el-icon style="margin-top: 3px; flex-shrink: 0"><InfoFilled /></el-icon>
          <div>
            华为云重置密码前置条件：实例必须处于 <strong>已关机（STOPPED）</strong> 状态，且镜像已预装
            <code>CloudResetPwdAgent</code> 插件（标准公共镜像均已内置）。系统仅安全透传至云端接口，绝不以明文持久化存储密码。
          </div>
        </div>
      </template>
    </el-alert>

    <el-alert v-if="instance && !isStopped" type="warning" :closable="false" style="margin-bottom: 14px">
      <template #title>
        <span style="display: inline-flex; align-items: center; gap: 6px; font-size: 12px">
          <el-icon><WarningFilled /></el-icon>
          当前实例状态为 {{ instance.status }}，请先关机后再重置密码。
        </span>
      </template>
    </el-alert>

    <el-form ref="formRef" :model="form" :rules="rules" label-width="95px">
      <el-form-item label="目标实例">
        <span>{{ instance?.instanceName }} ({{ instance?.cloudInstanceId }})</span>
      </el-form-item>
      <el-form-item label="新密码" prop="newPassword">
        <el-input
          v-model="form.newPassword"
          type="password"
          show-password
          placeholder="8-26 位，不含空格，至少含大写/小写/数字/符号中 3 类"
        />
      </el-form-item>
      <el-form-item label="确认密码" prop="confirmPassword">
        <el-input v-model="form.confirmPassword" type="password" show-password placeholder="请再次输入新密码" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="submitting" @click="closeDialog">取消</el-button>
      <el-button type="primary" :disabled="!isStopped" :loading="submitting" @click="handleSubmit">
        确认重置
      </el-button>
    </template>
  </el-dialog>
</template>
