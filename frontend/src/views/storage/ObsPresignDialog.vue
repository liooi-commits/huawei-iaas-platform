<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { CopyDocument, Link } from '@element-plus/icons-vue'
import { presignObsObjectApi, type ObsObject, type ObsPresignResult } from '@/api/storage'

const props = defineProps<{
  modelValue: boolean
  bucketId: number | null
  bucketName?: string
  objectItem: ObsObject | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val)
})

const expireOptions = [
  { label: '5 分钟 (300 秒)', value: 300 },
  { label: '15 分钟 (900 秒)', value: 900 },
  { label: '1 小时 (3600 秒)', value: 3600 },
  { label: '24 小时 (86400 秒)', value: 86400 }
]

const expireSeconds = ref(900)
const loading = ref(false)
const result = ref<ObsPresignResult | null>(null)

const handleGenerate = async () => {
  if (!props.bucketId || !props.objectItem) return
  loading.value = true
  try {
    result.value = await presignObsObjectApi(props.bucketId, props.objectItem.id, expireSeconds.value)
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.modelValue, props.objectItem?.id],
  ([open]) => {
    if (open && props.bucketId && props.objectItem) {
      result.value = null
      expireSeconds.value = 900
      handleGenerate()
    }
  },
  { immediate: true }
)

const copyUrl = async () => {
  if (!result.value?.url) return
  try {
    await navigator.clipboard.writeText(result.value.url)
    ElMessage.success('预签名临时分享链接已复制到剪贴板')
  } catch {
    ElMessage.warning('浏览器剪贴板写入受限，请手动复制链接')
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="OBS 对象临时分享链接 (Presigned URL)" width="600px" destroy-on-close>
    <div v-if="objectItem" class="presign-body">
      <el-descriptions :column="2" border size="small" class="meta-desc">
        <el-descriptions-item label="所属存储桶">{{ bucketName || `#${bucketId}` }}</el-descriptions-item>
        <el-descriptions-item label="对象 Key">{{ objectItem.objectKey }}</el-descriptions-item>
      </el-descriptions>

      <div class="expire-bar">
        <span class="expire-label">有效期：</span>
        <el-select v-model="expireSeconds" style="width: 200px" @change="handleGenerate">
          <el-option
            v-for="opt in expireOptions"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
        <el-button type="primary" :loading="loading" :icon="Link" @click="handleGenerate">
          重新签名
        </el-button>
      </div>

      <div v-loading="loading" class="url-box">
        <el-alert
          v-if="result"
          type="info"
          :closable="false"
          show-icon
          class="mode-alert"
        >
          <template #title>
            签名模式：{{ result.mode }} · 到期时间：{{ result.expiresAt }}（{{ result.expireSeconds }} 秒后失效）
          </template>
        </el-alert>

        <el-input
          :model-value="result?.url || ''"
          type="textarea"
          :rows="3"
          readonly
          placeholder="正在生成临时访问签名 URL..."
        />

        <div class="copy-row">
          <el-button type="success" :disabled="!result?.url" :icon="CopyDocument" @click="copyUrl">
            复制分享链接
          </el-button>
        </div>
      </div>
    </div>

    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.presign-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.expire-bar {
  display: flex;
  align-items: center;
  gap: 10px;
}

.expire-label {
  font-size: 13px;
  color: #475569;
  font-weight: 500;
}

.mode-alert {
  margin-bottom: 10px;
}

.copy-row {
  margin-top: 10px;
  display: flex;
  justify-content: flex-end;
}
</style>
