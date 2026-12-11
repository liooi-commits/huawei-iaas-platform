<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createVpcApi } from '@/api/network'

const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'created'): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  vpcName: '',
  cidrBlock: '192.168.0.0/16'
})

const rules: FormRules = {
  vpcName: [
    { required: true, message: '请输入 VPC 名称', trigger: 'blur' },
    { min: 2, max: 64, message: '名称长度需在 2-64 位之间', trigger: 'blur' }
  ],
  cidrBlock: [{ required: true, message: '请输入 RFC 1918 私网 CIDR 网段', trigger: 'blur' }]
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.vpcName = `vpc-lab-${Math.floor(100 + Math.random() * 900)}`
      form.cidrBlock = '192.168.0.0/16'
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
    await createVpcApi({
      vpcName: form.vpcName.trim(),
      cidrBlock: form.cidrBlock.trim()
    })
    ElMessage.success('VPC 创建成功')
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
    title="创建虚拟私有云 (VPC)"
    width="480px"
    :close-on-click-modal="false"
    @close="close"
  >
    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
      <el-form-item label="VPC 名称" prop="vpcName">
        <el-input v-model="form.vpcName" placeholder="请输入 2-64 位 VPC 名称" />
      </el-form-item>

      <el-form-item label="网段 CIDR" prop="cidrBlock">
        <el-input v-model="form.cidrBlock" placeholder="例如 192.168.0.0/16" />
        <div class="hint">
          仅允许 RFC 1918 私网网段（10.0.0.0/8、172.16.0.0/12、192.168.0.0/16），掩码长度 8 ~ 24。
        </div>
        <div class="presets">
          <el-tag size="small" class="preset-tag" @click="form.cidrBlock = '192.168.0.0/16'">
            192.168.0.0/16
          </el-tag>
          <el-tag size="small" class="preset-tag" @click="form.cidrBlock = '10.0.0.0/16'">
            10.0.0.0/16
          </el-tag>
          <el-tag size="small" class="preset-tag" @click="form.cidrBlock = '172.16.0.0/16'">
            172.16.0.0/16
          </el-tag>
        </div>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">立即创建</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.hint {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.4;
  color: #909399;
}
.presets {
  margin-top: 6px;
  display: flex;
  gap: 8px;
}
.preset-tag {
  cursor: pointer;
}
</style>
