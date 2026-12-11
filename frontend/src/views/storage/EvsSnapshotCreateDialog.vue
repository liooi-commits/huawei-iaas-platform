<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { InfoFilled } from '@element-plus/icons-vue'
import {
  createEvsSnapshotApi,
  type EvsSnapshotItem,
  type EvsVolume
} from '@/api/storage'

const props = defineProps<{
  modelValue: boolean
  volumes: EvsVolume[]
  initialVolume?: EvsVolume | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'created', snap: EvsSnapshotItem): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val)
})

const formRef = ref<FormInstance>()
const submitting = ref(false)
const form = reactive({
  volumeId: undefined as number | undefined,
  name: '',
  description: ''
})

const eligibleVolumes = computed(() =>
  (props.volumes || []).filter((v) => v.status === 'AVAILABLE' || v.status === 'IN_USE')
)

const selectedVolume = computed(
  () =>
    props.initialVolume ??
    eligibleVolumes.value.find((v) => v.id === form.volumeId) ??
    null
)

const rules: FormRules = {
  volumeId: [{ required: true, message: '请选择源云硬盘', trigger: 'change' }],
  name: [
    { required: true, message: '请输入快照名称', trigger: 'blur' },
    { min: 2, max: 64, message: '快照名称长度需在 2-64 位之间', trigger: 'blur' }
  ],
  description: [{ max: 255, message: '快照描述长度不能超过 255 位', trigger: 'blur' }]
}

watch(
  () => [props.modelValue, props.initialVolume?.id] as const,
  ([open]) => {
    if (open) {
      form.volumeId = props.initialVolume?.id ?? eligibleVolumes.value[0]?.id
      const baseName = props.initialVolume?.volumeName || 'evs'
      const ts = new Date().toISOString().slice(5, 16).replace(/[-:T]/g, '')
      form.name = `snap-${baseName}-${ts}`.slice(0, 64)
      form.description = ''
    }
  }
)

async function handleSubmit() {
  if (!formRef.value || !form.volumeId) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    const snap = await createEvsSnapshotApi(form.volumeId, {
      name: form.name.trim(),
      description: form.description.trim() || undefined
    })
    ElMessage.success(`快照 "${snap.name}" 创建成功`)
    visible.value = false
    emit('created', snap)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    title="创建云硬盘快照"
    width="490px"
    destroy-on-close
  >
    <el-alert
      v-if="selectedVolume?.status === 'IN_USE'"
      type="info"
      :closable="false"
      style="margin-bottom: 14px"
    >
      <template #title>
        <div style="display: flex; align-items: flex-start; gap: 6px; font-size: 12px; line-height: 1.5">
          <el-icon style="margin-top: 2px; flex-shrink: 0"><InfoFilled /></el-icon>
          <span>
            源云硬盘处于挂载状态（IN_USE），系统将自动启用在线快照（force=true）以生成崩溃一致性快照；建议在业务低峰期执行。
          </span>
        </div>
      </template>
    </el-alert>

    <el-form ref="formRef" :model="form" :rules="rules" label-width="95px">
      <el-form-item label="源云硬盘" prop="volumeId">
        <el-select
          v-model="form.volumeId"
          :disabled="Boolean(initialVolume)"
          placeholder="请选择可用或已挂载的云硬盘"
          style="width: 100%"
          filterable
        >
          <el-option
            v-for="vol in eligibleVolumes"
            :key="vol.id"
            :label="`${vol.volumeName} (${vol.sizeGb} GB · ${vol.status})`"
            :value="vol.id"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="快照名称" prop="name">
        <el-input v-model="form.name" placeholder="请输入 2-64 位快照名称" clearable />
      </el-form-item>

      <el-form-item label="快照描述" prop="description">
        <el-input
          v-model="form.description"
          type="textarea"
          :rows="3"
          maxlength="255"
          show-word-limit
          placeholder="可选填写快照用途说明，例如变更前数据保护"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button :disabled="submitting" @click="visible = false">取消</el-button>
      <el-button
        type="primary"
        :disabled="!form.volumeId"
        :loading="submitting"
        @click="handleSubmit"
      >
        确认创建
      </el-button>
    </template>
  </el-dialog>
</template>
