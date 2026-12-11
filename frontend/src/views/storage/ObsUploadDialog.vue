<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage, type UploadFile, type UploadInstance } from 'element-plus'
import { UploadFilled } from '@element-plus/icons-vue'
import { uploadObsObjectApi, type ObsBucket } from '@/api/storage'

const props = defineProps<{
  modelValue: boolean
  bucket: ObsBucket | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'uploaded'): void
}>()

const uploadRef = ref<UploadInstance>()
const selectedFile = ref<File | null>(null)
const customObjectKey = ref('')
const uploading = ref(false)

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      selectedFile.value = null
      customObjectKey.value = ''
      uploadRef.value?.clearFiles()
    }
  }
)

function handleFileChange(file: UploadFile) {
  selectedFile.value = file.raw ?? null
  if (!customObjectKey.value && file.name) {
    customObjectKey.value = file.name
  }
}

function handleFileRemove() {
  selectedFile.value = null
}

function close() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!props.bucket) return
  if (!selectedFile.value) {
    ElMessage.warning('请先选择需要上传的文件')
    return
  }

  uploading.value = true
  try {
    await uploadObsObjectApi(props.bucket.id, selectedFile.value, customObjectKey.value)
    ElMessage.success('对象上传成功')
    emit('uploaded')
    close()
  } finally {
    uploading.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="上传对象到 OBS 存储桶"
    width="500px"
    :close-on-click-modal="false"
    @close="close"
  >
    <div v-if="bucket" class="bucket-banner">
      目标存储桶：<strong>{{ bucket.bucketName }}</strong>（{{ bucket.storageClass }} / {{ bucket.acl }}）
    </div>

    <el-form label-width="96px">
      <el-form-item label="选择文件">
        <el-upload
          ref="uploadRef"
          drag
          action="#"
          :auto-upload="false"
          :limit="1"
          :on-change="handleFileChange"
          :on-remove="handleFileRemove"
          style="width: 100%"
        >
          <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
          <div class="el-upload__text">将文件拖拽到此处，或 <em>点击选择文件</em></div>
          <template #tip>
            <div class="el-upload__tip">单次上传最大支持 50MB</div>
          </template>
        </el-upload>
      </el-form-item>

      <el-form-item label="对象 Key">
        <el-input
          v-model="customObjectKey"
          placeholder="可选，默认使用文件名，例如 docs/report.pdf"
          clearable
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="uploading" @click="handleSubmit">开始上传</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.bucket-banner {
  padding: 10px 12px;
  margin-bottom: 16px;
  border-radius: 6px;
  background: #f4f7fb;
  border: 1px solid #e4e7ed;
  font-size: 13px;
  color: #303133;
}
</style>
