<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { updateEcsAutoShutdownApi, type EcsInstance } from '@/api/ecs'

const props = defineProps<{
  modelValue: boolean
  instance: EcsInstance | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'updated'): void
}>()

const submitting = ref(false)
const form = reactive({
  autoShutdownEnabled: true,
  autoShutdownHour: 22
})

const hourOptions = Array.from({ length: 24 }, (_, h) => ({
  value: h,
  label: `${String(h).padStart(2, '0')}:00`
}))

watch(
  () => props.modelValue,
  (open) => {
    if (open && props.instance) {
      form.autoShutdownEnabled = props.instance.autoShutdownEnabled
      form.autoShutdownHour = props.instance.autoShutdownHour ?? 22
    }
  }
)

function closeDialog() {
  emit('update:modelValue', false)
}

async function handleSave() {
  if (!props.instance) return
  submitting.value = true
  try {
    await updateEcsAutoShutdownApi(props.instance.id, {
      autoShutdownEnabled: form.autoShutdownEnabled,
      autoShutdownHour: form.autoShutdownEnabled ? form.autoShutdownHour : null
    })
    ElMessage.success('定时自动关机策略已更新')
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
    :title="`定时自动关机策略 - ${instance?.instanceName || ''}`"
    width="420px"
    @close="closeDialog"
  >
    <el-form :model="form" label-width="110px">
      <el-form-item label="启用自动关机">
        <el-switch v-model="form.autoShutdownEnabled" active-text="开启" inactive-text="关闭" />
      </el-form-item>
      <el-form-item v-if="form.autoShutdownEnabled" label="每日关机时间">
        <el-select v-model="form.autoShutdownHour" style="width: 100%">
          <el-option v-for="h in hourOptions" :key="h.value" :label="`每日 ${h.label}`" :value="h.value" />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="closeDialog">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSave">保存</el-button>
    </template>
  </el-dialog>
</template>
