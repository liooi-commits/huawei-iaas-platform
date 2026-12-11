<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import type { EcsInstance } from '@/api/ecs'
import { createPrivateImageApi, type PrivateImageItem } from '@/api/image'
import { ecsStatusLabel, ecsStatusTagType } from '@/views/ecs/ecsHelpers'

const props = defineProps<{
  modelValue: boolean
  instance: EcsInstance | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'created', image: PrivateImageItem): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)
const form = reactive({
  name: '',
  description: ''
})

const rules: FormRules = {
  name: [
    { required: true, message: '请输入私有镜像名称', trigger: 'blur' },
    { min: 2, max: 64, message: '镜像名称长度需在 2-64 个字符之间', trigger: 'blur' }
  ],
  description: [{ max: 255, message: '镜像描述长度不能超过 255 个字符', trigger: 'blur' }]
}

const isStopped = computed(() => props.instance?.status === 'STOPPED')
const minDiskGb = computed(() => Math.max(40, props.instance?.systemDiskGb || 40))

function defaultImageName(instance: EcsInstance | null): string {
  const base = (instance?.instanceName || 'ecs').trim()
  const suffix = '-img'
  const maxBaseLen = Math.max(1, 64 - suffix.length)
  return `${base.slice(0, maxBaseLen)}${suffix}`
}

watch(
  () => [props.modelValue, props.instance?.id],
  ([open]) => {
    if (open) {
      form.name = defaultImageName(props.instance)
      form.description = ''
    }
  }
)

function closeDialog() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!props.instance) return
  if (!isStopped.value) {
    ElMessage.warning('请先关机后再制作私有镜像')
    return
  }
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    const created = await createPrivateImageApi({
      ecsId: props.instance.id,
      name: form.name.trim(),
      description: form.description.trim() || undefined
    })
    ElMessage.success(`私有镜像「${created.name}」制作已提交，可在“私有镜像”中查看或克隆建机`)
    closeDialog()
    emit('created', created)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="从关机云主机制作私有镜像"
    width="540px"
    destroy-on-close
    @close="closeDialog"
  >
    <div v-if="instance" class="dialog-stack">
      <el-alert
        v-if="!isStopped"
        type="warning"
        show-icon
        :closable="false"
        title="请先关机后再制作私有镜像"
        description="为确保操作系统盘文件系统一致性，仅已关机 (STOPPED) 状态的云主机允许创建整机/系统盘私有镜像。"
      />
      <el-alert
        v-else
        type="info"
        show-icon
        :closable="false"
        :title="`源实例已关机 · 新镜像最小系统盘要求 ${minDiskGb} GiB`"
        description="私有镜像将保留当前系统盘环境与配置；后续使用该镜像克隆建机时，新实例系统盘将自动不低于此下限。"
      />

      <el-descriptions :column="2" border size="small" class="source-summary">
        <el-descriptions-item label="源云主机">{{ instance.instanceName }}</el-descriptions-item>
        <el-descriptions-item label="当前状态">
          <el-tag size="small" :type="ecsStatusTagType(instance.status)">
            {{ ecsStatusLabel(instance.status) }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="操作系统">{{ instance.imageId }}</el-descriptions-item>
        <el-descriptions-item label="源系统盘">
          <span class="kd-num">{{ minDiskGb }} GiB ({{ instance.systemDiskType || 'GPSSD' }})</span>
        </el-descriptions-item>
      </el-descriptions>

      <el-form ref="formRef" :model="form" :rules="rules" label-width="104px">
        <el-form-item label="镜像名称" prop="name">
          <el-input
            v-model="form.name"
            placeholder="请输入 2-64 位私有镜像名称"
            maxlength="64"
            show-word-limit
          />
        </el-form-item>
        <el-form-item label="镜像描述" prop="description">
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="3"
            placeholder="可选，记录基础环境、已安装软件或用途说明（最多 255 字）"
            maxlength="255"
            show-word-limit
          />
        </el-form-item>
      </el-form>
    </div>

    <template #footer>
      <el-button @click="closeDialog">取消</el-button>
      <el-button
        type="primary"
        :loading="submitting"
        :disabled="!instance || !isStopped"
        @click="handleSubmit"
      >
        确认制作私有镜像
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.dialog-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.source-summary {
  margin-top: 2px;
}
</style>
