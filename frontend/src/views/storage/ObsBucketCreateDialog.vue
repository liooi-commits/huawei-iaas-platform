<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createObsBucketApi } from '@/api/storage'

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
  bucketName: '',
  storageClass: 'STANDARD' as 'STANDARD' | 'WARM' | 'COLD',
  acl: 'PRIVATE' as 'PRIVATE' | 'PUBLIC_READ'
})

const rules: FormRules = {
  bucketName: [
    { required: true, message: '请输入存储桶名称', trigger: 'blur' },
    {
      pattern: /^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$/,
      message: '需为 3-63 位小写字母、数字或中划线，且以字母或数字开头结尾',
      trigger: 'blur'
    }
  ]
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.bucketName = ''
      form.storageClass = 'STANDARD'
      form.acl = 'PRIVATE'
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
    await createObsBucketApi({
      bucketName: form.bucketName.trim(),
      storageClass: form.storageClass,
      acl: form.acl
    })
    ElMessage.success('OBS 存储桶创建成功')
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
    title="新建 OBS 存储桶"
    width="480px"
    :close-on-click-modal="false"
    @close="close"
  >
    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
      <el-form-item label="存储桶名称" prop="bucketName">
        <el-input v-model="form.bucketName" placeholder="例如 iaas-lab-bucket-01" />
        <div class="hint">仅允许 3-63 位小写字母、数字与中划线（-），不能以中划线开头或结尾。</div>
      </el-form-item>

      <el-form-item label="存储类别">
        <el-select v-model="form.storageClass" style="width: 100%">
          <el-option label="标准存储 (STANDARD)" value="STANDARD" />
          <el-option label="低频访问存储 (WARM)" value="WARM" />
          <el-option label="归档存储 (COLD)" value="COLD" />
        </el-select>
      </el-form-item>

      <el-form-item label="读写权限">
        <el-radio-group v-model="form.acl">
          <el-radio-button value="PRIVATE">私有 (PRIVATE)</el-radio-button>
          <el-radio-button value="PUBLIC_READ">公共读 (PUBLIC_READ)</el-radio-button>
        </el-radio-group>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">确认创建</el-button>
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
</style>
