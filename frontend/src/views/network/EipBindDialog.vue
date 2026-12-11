<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { fetchEcsListApi, type EcsInstance } from '@/api/ecs'
import { bindEipApi, type EipItem } from '@/api/network'

const props = defineProps<{
  modelValue: boolean
  eip: EipItem | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'bound'): void
}>()

const formRef = ref<FormInstance>()
const loadingEcs = ref(false)
const submitting = ref(false)
const eligibleInstances = ref<EcsInstance[]>([])

const form = reactive({
  ecsId: undefined as number | undefined
})

const rules: FormRules = {
  ecsId: [{ required: true, message: '请选择目标云主机', trigger: 'change' }]
}

watch(
  () => props.modelValue,
  async (open) => {
    if (open) {
      form.ecsId = undefined
      formRef.value?.clearValidate()
      await loadEligibleInstances()
    }
  }
)

async function loadEligibleInstances() {
  loadingEcs.value = true
  try {
    const res = await fetchEcsListApi({ page: 1, size: 100, forceRefresh: true })
    eligibleInstances.value = res.records.filter(
      (item) => (item.status === 'RUNNING' || item.status === 'STOPPED') && !item.publicIp
    )
  } finally {
    loadingEcs.value = false
  }
}

function close() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!formRef.value || !props.eip || !form.ecsId) {
    await formRef.value?.validate().catch(() => false)
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await bindEipApi(props.eip.id, { ecsId: form.ecsId })
    ElMessage.success('EIP 绑定成功')
    emit('bound')
    close()
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="绑定 EIP 到云主机"
    width="480px"
    :close-on-click-modal="false"
    @close="close"
  >
    <div v-if="eip" class="eip-banner">
      待绑定 EIP：<strong>{{ eip.publicIp }}</strong>（{{ eip.bandwidthMbps }} Mbps）
    </div>

    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
      <el-form-item label="目标云主机" prop="ecsId">
        <el-select
          v-model="form.ecsId"
          :loading="loadingEcs"
          placeholder="请选择未绑定公网 IP 的 RUNNING/STOPPED 云主机"
          style="width: 100%"
        >
          <el-option
            v-for="ecs in eligibleInstances"
            :key="ecs.id"
            :label="`${ecs.instanceName} (${ecs.status} · ${ecs.privateIp || '无私网IP'})`"
            :value="ecs.id"
          />
        </el-select>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">确认绑定</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.eip-banner {
  padding: 10px 12px;
  margin-bottom: 16px;
  border-radius: 6px;
  background: #f4f7fb;
  border: 1px solid #e4e7ed;
  font-size: 13px;
  color: #303133;
}
</style>
