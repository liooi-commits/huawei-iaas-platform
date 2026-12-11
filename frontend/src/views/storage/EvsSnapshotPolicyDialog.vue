<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import {
  upsertSnapshotPolicyApi,
  type EvsSnapshotPolicyItem,
  type EvsVolume,
  type SnapshotPolicyFrequency
} from '@/api/storage'

const props = defineProps<{
  modelValue: boolean
  volumes: EvsVolume[]
  editingPolicy?: EvsSnapshotPolicyItem | null
  initialVolume?: EvsVolume | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved', policy: EvsSnapshotPolicyItem): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  volumeId: undefined as number | undefined,
  policyName: '',
  frequency: 'DAILY' as SnapshotPolicyFrequency,
  dayOfWeek: 1,
  runHour: 2,
  maxRetainCount: 7,
  enabled: true
})

const weekDayOptions = [
  { value: 1, label: '每周一' },
  { value: 2, label: '每周二' },
  { value: 3, label: '每周三' },
  { value: 4, label: '每周四' },
  { value: 5, label: '每周五' },
  { value: 6, label: '每周六' },
  { value: 7, label: '每周日' }
]

const hourOptions = Array.from({ length: 24 }, (_, idx) => ({
  value: idx,
  label: `${String(idx).padStart(2, '0')}:00`
}))

const rules: FormRules = {
  volumeId: [{ required: true, message: '请选择目标云硬盘', trigger: 'change' }],
  policyName: [
    { required: true, message: '请输入策略名称', trigger: 'blur' },
    { min: 2, max: 64, message: '策略名称长度需在 2-64 个字符之间', trigger: 'blur' }
  ],
  runHour: [{ required: true, message: '请选择执行整点', trigger: 'change' }],
  maxRetainCount: [{ required: true, message: '请设置最大保留份数', trigger: 'change' }]
}

const selectableVolumes = computed(() =>
  props.volumes.filter((v) => v.status === 'AVAILABLE' || v.status === 'IN_USE')
)

const isEditing = computed(() => Boolean(props.editingPolicy?.id))

watch(
  () => [props.modelValue, props.editingPolicy?.id, props.initialVolume?.id],
  ([open]) => {
    if (!open) return
    if (props.editingPolicy) {
      form.volumeId = props.editingPolicy.volumeId
      form.policyName = props.editingPolicy.policyName
      form.frequency = props.editingPolicy.frequency === 'WEEKLY' ? 'WEEKLY' : 'DAILY'
      form.dayOfWeek = props.editingPolicy.dayOfWeek || 1
      form.runHour = props.editingPolicy.runHour
      form.maxRetainCount = props.editingPolicy.maxRetainCount
      form.enabled = Boolean(props.editingPolicy.enabled)
      return
    }
    const targetVol = props.initialVolume ?? selectableVolumes.value[0] ?? null
    form.volumeId = targetVol?.id
    form.policyName = targetVol ? `${targetVol.volumeName}-auto` : ''
    form.frequency = 'DAILY'
    form.dayOfWeek = 1
    form.runHour = 2
    form.maxRetainCount = 7
    form.enabled = true
  }
)

function closeDialog() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid || !form.volumeId) return

  submitting.value = true
  try {
    const saved = await upsertSnapshotPolicyApi(form.volumeId, {
      policyName: form.policyName.trim(),
      frequency: form.frequency,
      dayOfWeek: form.frequency === 'WEEKLY' ? form.dayOfWeek : null,
      runHour: form.runHour,
      maxRetainCount: form.maxRetainCount,
      enabled: form.enabled
    })
    ElMessage.success(`自动快照策略「${saved.policyName}」已保存`)
    closeDialog()
    emit('saved', saved)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="isEditing ? '编辑自动快照策略' : '配置云硬盘自动快照策略'"
    width="540px"
    destroy-on-close
    @close="closeDialog"
  >
    <el-alert
      type="info"
      show-icon
      :closable="false"
      style="margin-bottom: 14px"
      title="每块云硬盘支持绑定一条自动快照与轮转清理策略"
      description="当历史快照总份数超出保留上限时，系统将自动删除时间最早的旧快照以控制存储开销。"
    />

    <el-form ref="formRef" :model="form" :rules="rules" label-width="112px">
      <el-form-item label="目标云硬盘" prop="volumeId">
        <el-select
          v-model="form.volumeId"
          placeholder="请选择 AVAILABLE / IN_USE 状态的云硬盘"
          :disabled="isEditing"
          filterable
          style="width: 100%"
        >
          <el-option
            v-for="vol in selectableVolumes"
            :key="vol.id"
            :label="`${vol.volumeName} (${vol.sizeGb} GiB · ${vol.status})`"
            :value="vol.id"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="策略名称" prop="policyName">
        <el-input
          v-model="form.policyName"
          placeholder="请输入 2-64 位策略名称"
          maxlength="64"
          show-word-limit
        />
      </el-form-item>

      <el-form-item label="执行频率">
        <el-radio-group v-model="form.frequency">
          <el-radio-button value="DAILY">每日执行</el-radio-button>
          <el-radio-button value="WEEKLY">每周执行</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item v-if="form.frequency === 'WEEKLY'" label="每周执行日">
        <el-select v-model="form.dayOfWeek" style="width: 180px">
          <el-option
            v-for="opt in weekDayOptions"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="执行整点" prop="runHour">
        <el-select v-model="form.runHour" style="width: 180px">
          <el-option
            v-for="opt in hourOptions"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="最大保留份数" prop="maxRetainCount">
        <el-input-number v-model="form.maxRetainCount" :min="1" :max="30" />
        <span class="hint-text">超出后自动轮转删除最早快照（1-30 份）</span>
      </el-form-item>

      <el-form-item label="启用状态">
        <el-switch v-model="form.enabled" />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="closeDialog">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">保存策略</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.hint-text {
  margin-left: 10px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}
</style>
