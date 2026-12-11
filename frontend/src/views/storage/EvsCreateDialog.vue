<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createEvsApi } from '@/api/storage'
import type { QuotaUsage } from '@/api/quota'

const props = defineProps<{
  modelValue: boolean
  quota: QuotaUsage | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'created'): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  name: '',
  volumeType: 'GPSSD' as 'SSD' | 'SAS' | 'GPSSD',
  sizeGb: 40,
  availabilityZone: 'cn-north-4a'
})

const rules: FormRules = {
  name: [
    { required: true, message: '请输入云硬盘名称', trigger: 'blur' },
    { min: 2, max: 64, message: '名称长度需在 2-64 位之间', trigger: 'blur' }
  ],
  volumeType: [{ required: true, message: '请选择磁盘类型', trigger: 'change' }],
  sizeGb: [{ required: true, message: '请输入容量大小', trigger: 'change' }]
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.name = `evs-disk-${Math.floor(100 + Math.random() * 900)}`
      form.volumeType = 'GPSSD'
      form.sizeGb = 40
      form.availabilityZone = 'cn-north-4a'
      formRef.value?.clearValidate()
    }
  }
)

const quotaExceededWarning = computed(() => {
  if (!props.quota) return ''
  const projectedCount = props.quota.usedEvsCount + 1
  const projectedGb = props.quota.usedEvsGb + (form.sizeGb || 0)
  const msgs: string[] = []
  if (projectedCount > props.quota.maxEvsCount) {
    msgs.push(`磁盘数量将达 ${projectedCount}/${props.quota.maxEvsCount} 块`)
  }
  if (projectedGb > props.quota.maxEvsGb) {
    msgs.push(`总容量将达 ${projectedGb}/${props.quota.maxEvsGb} GB`)
  }
  return msgs.length > 0 ? `预计超出当前配额：${msgs.join('，')}` : ''
})

function close() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await createEvsApi({
      name: form.name.trim(),
      volumeType: form.volumeType,
      sizeGb: form.sizeGb,
      availabilityZone: form.availabilityZone.trim() || undefined
    })
    ElMessage.success('云硬盘创建成功')
    emit('created')
    close()
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="创建云硬盘 (EVS)"
    width="500px"
    :close-on-click-modal="false"
    @close="close"
  >
    <el-alert
      v-if="quotaExceededWarning"
      :title="quotaExceededWarning"
      type="warning"
      show-icon
      :closable="false"
      style="margin-bottom: 14px"
    />

    <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
      <el-form-item label="磁盘名称" prop="name">
        <el-input v-model="form.name" placeholder="请输入 2-64 位磁盘名称" />
      </el-form-item>

      <el-form-item label="磁盘类型" prop="volumeType">
        <el-radio-group v-model="form.volumeType">
          <el-radio-button value="SSD">超高 IO (SSD)</el-radio-button>
          <el-radio-button value="GPSSD">通用型 SSD (GPSSD)</el-radio-button>
          <el-radio-button value="SAS">高 IO (SAS)</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="容量 (GB)" prop="sizeGb">
        <el-input-number v-model="form.sizeGb" :min="10" :max="2000" :step="10" />
        <span class="hint-text">支持 10 ~ 2000 GB</span>
      </el-form-item>

      <el-form-item label="可用区">
        <el-select v-model="form.availabilityZone" style="width: 100%">
          <el-option label="cn-north-4a" value="cn-north-4a" />
          <el-option label="cn-north-4b" value="cn-north-4b" />
          <el-option label="cn-north-4c" value="cn-north-4c" />
        </el-select>
      </el-form-item>

      <div v-if="quota" class="quota-summary">
        当前已用：{{ quota.usedEvsGb }} / {{ quota.maxEvsGb }} GB，新建后预计：
        <strong>{{ quota.usedEvsGb + (form.sizeGb || 0) }} / {{ quota.maxEvsGb }} GB</strong>
      </div>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">立即创建</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.hint-text {
  margin-left: 10px;
  font-size: 12px;
  color: #909399;
}
.quota-summary {
  margin-left: 100px;
  font-size: 13px;
  color: #606266;
}
</style>
