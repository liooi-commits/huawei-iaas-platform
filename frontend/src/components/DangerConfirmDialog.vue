<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { CopyDocument, WarningFilled } from '@element-plus/icons-vue'

const props = withDefaults(
  defineProps<{
    modelValue: boolean
    title?: string
    resourceType: string
    resourceName: string
    warningText?: string
    confirmButtonText?: string
    loading?: boolean
  }>(),
  {
    title: '高危删除确认',
    warningText: '',
    confirmButtonText: '确认删除',
    loading: false
  }
)

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'confirm'): void
}>()

const confirmInput = ref('')

const isMatched = computed(
  () => Boolean(props.resourceName) && confirmInput.value === props.resourceName
)

watch(
  () => props.modelValue,
  () => {
    confirmInput.value = ''
  }
)

function closeDialog() {
  confirmInput.value = ''
  emit('update:modelValue', false)
}

async function copyResourceName() {
  if (!props.resourceName) return
  try {
    await navigator.clipboard.writeText(props.resourceName)
    ElMessage.success(`已复制${props.resourceType}名称`)
  } catch {
    ElMessage.info('请手动选中并复制资源名称')
  }
}

function handleConfirm() {
  if (!isMatched.value || props.loading) return
  emit('confirm')
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="480px"
    destroy-on-close
    @close="closeDialog"
  >
    <div class="danger-banner">
      <el-icon class="danger-icon" :size="20"><WarningFilled /></el-icon>
      <div>
        <div class="danger-title">即将执行不可逆操作：删除{{ resourceType }}</div>
        <div class="danger-desc">
          {{ warningText || `删除后该${resourceType}数据与关联配置将无法恢复，请仔细核对后再继续。` }}
        </div>
      </div>
    </div>

    <div class="target-box">
      <span class="target-label">请输入目标{{ resourceType }}名称以确认：</span>
      <el-button size="small" plain type="danger" :icon="CopyDocument" @click="copyResourceName">
        <code class="target-code">{{ resourceName }}</code>
      </el-button>
    </div>

    <el-input
      v-model="confirmInput"
      :placeholder="`请输入 ${resourceName}`"
      clearable
      @keyup.enter="handleConfirm"
    />

    <template #footer>
      <el-button :disabled="loading" @click="closeDialog">取消</el-button>
      <el-button
        type="danger"
        :disabled="!isMatched"
        :loading="loading"
        @click="handleConfirm"
      >
        {{ confirmButtonText }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.danger-banner {
  display: flex;
  gap: 10px;
  padding: 12px 14px;
  border-radius: 6px;
  background: #fef0f0;
  border: 1px solid #fbc4c4;
  color: #f56c6c;
  margin-bottom: 14px;
}

.danger-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.danger-title {
  font-weight: 600;
  font-size: 14px;
  color: #c45656;
}

.danger-desc {
  margin-top: 4px;
  font-size: 12px;
  color: #606266;
  line-height: 1.5;
}

.target-box {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 13px;
  color: #303133;
}

.target-code {
  font-family: Consolas, Monaco, monospace;
  font-weight: 600;
}
</style>
