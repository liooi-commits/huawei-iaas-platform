<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { fetchEcsListApi, type EcsInstance } from '@/api/ecs'
import { attachEvsApi, type EvsVolume } from '@/api/storage'

const props = defineProps<{
  modelValue: boolean
  volume: EvsVolume | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'attached'): void
}>()

const formRef = ref<FormInstance>()
const loadingEcs = ref(false)
const submitting = ref(false)
const eligibleInstances = ref<EcsInstance[]>([])

const form = reactive({
  ecsId: undefined as number | undefined,
  deviceName: '/dev/vdb'
})

const rules: FormRules = {
  ecsId: [{ required: true, message: '请选择要挂载的目标云主机', trigger: 'change' }]
}

watch(
  () => props.modelValue,
  async (open) => {
    if (open) {
      form.ecsId = undefined
      form.deviceName = '/dev/vdb'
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
      (item) => item.status === 'RUNNING' || item.status === 'STOPPED'
    )
  } finally {
    loadingEcs.value = false
  }
}

function close() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!formRef.value || !props.volume || !form.ecsId) {
    await formRef.value?.validate().catch(() => false)
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await attachEvsApi(props.volume.id, {
      ecsId: form.ecsId,
      deviceName: form.deviceName.trim() || '/dev/vdb'
    })
    ElMessage.success('云硬盘挂载成功')
    emit('attached')
    close()
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="挂载云硬盘到云主机"
    width="480px"
    :close-on-click-modal="false"
    @close="close"
  >
    <div v-if="volume" class="vol-banner">
      目标磁盘：<strong>{{ volume.volumeName }}</strong>（{{ volume.volumeType }} / {{ volume.sizeGb }} GB）
    </div>

    <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
      <el-form-item label="目标云主机" prop="ecsId">
        <el-select
          v-model="form.ecsId"
          :loading="loadingEcs"
          placeholder="请选择 RUNNING 或 STOPPED 状态的 ECS"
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

      <el-form-item label="挂载点">
        <el-input v-model="form.deviceName" placeholder="例如 /dev/vdb" />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">确认挂载</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.vol-banner {
  padding: 10px 12px;
  margin-bottom: 16px;
  border-radius: 6px;
  background: #f4f7fb;
  border: 1px solid #e4e7ed;
  font-size: 13px;
  color: #303133;
}
</style>
