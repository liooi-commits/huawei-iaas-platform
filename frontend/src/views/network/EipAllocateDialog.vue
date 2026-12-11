<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { allocateEipApi } from '@/api/network'
import type { QuotaUsage } from '@/api/quota'

const props = defineProps<{
  modelValue: boolean
  quota: QuotaUsage | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'allocated'): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  bandwidthMbps: 5,
  chargeMode: 'traffic' as 'traffic' | 'bandwidth'
})

const rules: FormRules = {
  bandwidthMbps: [{ required: true, message: '请设置带宽大小', trigger: 'change' }]
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.bandwidthMbps = 5
      form.chargeMode = 'traffic'
      formRef.value?.clearValidate()
    }
  }
)

const quotaExceededWarning = computed(() => {
  if (!props.quota) return ''
  const projected = props.quota.usedEipCount + 1
  if (projected > props.quota.maxEipCount) {
    return `预计超出 EIP 配额：申请后将达 ${projected} / ${props.quota.maxEipCount} 个`
  }
  return ''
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
    await allocateEipApi({
      bandwidthMbps: form.bandwidthMbps,
      chargeMode: form.chargeMode
    })
    ElMessage.success('弹性公网 IP 申请成功')
    emit('allocated')
    close()
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="申请弹性公网 IP (EIP)"
    width="460px"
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

    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
      <el-form-item label="计费模式">
        <el-radio-group v-model="form.chargeMode">
          <el-radio-button value="traffic">按流量计费 (traffic)</el-radio-button>
          <el-radio-button value="bandwidth">按带宽计费 (bandwidth)</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="带宽 (Mbps)" prop="bandwidthMbps">
        <el-input-number v-model="form.bandwidthMbps" :min="1" :max="300" />
        <span class="hint">范围 1 ~ 300 Mbps</span>
      </el-form-item>

      <div v-if="quota" class="quota-summary">
        当前 EIP 配额：<strong>{{ quota.usedEipCount }} / {{ quota.maxEipCount }} 个</strong>
      </div>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">立即申请</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.hint {
  margin-left: 10px;
  font-size: 12px;
  color: #909399;
}
.quota-summary {
  margin-left: 96px;
  font-size: 13px;
  color: #606266;
}
</style>
