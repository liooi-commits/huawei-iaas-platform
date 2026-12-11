<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createSecurityGroupApi, type VpcItem } from '@/api/network'

const props = defineProps<{
  modelValue: boolean
  vpcs: VpcItem[]
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'created'): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  sgName: '',
  vpcId: undefined as number | undefined,
  description: ''
})

const rules: FormRules = {
  sgName: [
    { required: true, message: '请输入安全组名称', trigger: 'blur' },
    { min: 2, max: 64, message: '名称长度需在 2-64 位之间', trigger: 'blur' }
  ]
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.sgName = `sg-web-${Math.floor(100 + Math.random() * 900)}`
      form.vpcId = props.vpcs[0]?.id
      form.description = ''
      formRef.value?.clearValidate()
    }
  }
)

function close() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await createSecurityGroupApi({
      sgName: form.sgName.trim(),
      vpcId: form.vpcId,
      description: form.description.trim() || undefined
    })
    ElMessage.success('安全组创建成功')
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
    title="新建安全组"
    width="480px"
    :close-on-click-modal="false"
    @close="close"
  >
    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
      <el-form-item label="安全组名称" prop="sgName">
        <el-input v-model="form.sgName" placeholder="请输入 2-64 位安全组名称" />
      </el-form-item>

      <el-form-item label="关联 VPC">
        <el-select v-model="form.vpcId" clearable placeholder="可选，选择关联 VPC" style="width: 100%">
          <el-option
            v-for="vpc in vpcs"
            :key="vpc.id"
            :label="`${vpc.vpcName} (${vpc.cidrBlock})`"
            :value="vpc.id"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="描述信息">
        <el-input
          v-model="form.description"
          type="textarea"
          :rows="2"
          maxlength="255"
          placeholder="可选，描述安全组用途"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">立即创建</el-button>
    </template>
  </el-dialog>
</template>
