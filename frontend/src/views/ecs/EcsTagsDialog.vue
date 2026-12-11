<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Delete, Plus } from '@element-plus/icons-vue'
import { updateEcsTagsApi, type EcsInstance } from '@/api/ecs'

interface TagEntry {
  key: string
  value: string
}

const props = defineProps<{
  modelValue: boolean
  ecs: EcsInstance | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'updated', ecs: EcsInstance): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val)
})

const entries = ref<TagEntry[]>([])
const saving = ref(false)

const presets: TagEntry[] = [
  { key: 'env', value: 'dev' },
  { key: 'team', value: 'graduation' },
  { key: 'course', value: 'cloud-lab' }
]

watch(
  () => [props.modelValue, props.ecs?.id],
  ([open]) => {
    if (open && props.ecs) {
      const source = props.ecs.tags || {}
      entries.value = Object.entries(source).map(([key, value]) => ({ key, value }))
    }
  },
  { immediate: true }
)

const addRow = () => {
  if (entries.value.length >= 10) {
    ElMessage.warning('单台云主机最多配置 10 组标签')
    return
  }
  entries.value.push({ key: '', value: '' })
}

const applyPreset = (preset: TagEntry) => {
  const existing = entries.value.find((item) => item.key.trim() === preset.key)
  if (existing) {
    existing.value = preset.value
    return
  }
  if (entries.value.length >= 10) {
    ElMessage.warning('单台云主机最多配置 10 组标签')
    return
  }
  entries.value.push({ ...preset })
}

const removeRow = (index: number) => {
  entries.value.splice(index, 1)
}

const handleSave = async () => {
  if (!props.ecs) return
  const payload: Record<string, string> = {}
  for (const item of entries.value) {
    const k = item.key.trim()
    const v = item.value.trim()
    if (!k && !v) continue
    if (!k) {
      ElMessage.warning('存在标签值为空或标签键缺失，请填写完整标签 Key')
      return
    }
    if (Object.prototype.hasOwnProperty.call(payload, k)) {
      ElMessage.warning(`存在重复的标签键：${k}`)
      return
    }
    payload[k] = v
  }
  saving.value = true
  try {
    const updated = await updateEcsTagsApi(props.ecs.id, payload)
    ElMessage.success('实例标签已更新')
    emit('updated', updated)
    visible.value = false
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="编辑实例标签 (Tags)" width="540px" destroy-on-close>
    <div v-if="ecs" class="tags-body">
      <div class="target-banner">
        目标实例：<strong>{{ ecs.instanceName }}</strong>（最多 10 组键值标签，可用于快速筛选）
      </div>

      <div class="preset-bar">
        <span class="preset-label">快捷标签：</span>
        <el-button
          v-for="preset in presets"
          :key="preset.key"
          size="small"
          plain
          @click="applyPreset(preset)"
        >
          {{ preset.key }}={{ preset.value }}
        </el-button>
      </div>

      <div class="tag-rows">
        <div v-if="entries.length === 0" class="empty-tip">
          暂无标签，点击下方“添加标签”或上方快捷标签即可配置。
        </div>
        <div v-for="(row, idx) in entries" :key="idx" class="tag-row">
          <el-input v-model="row.key" placeholder="标签键 (如 env)" maxlength="32" />
          <span class="eq">=</span>
          <el-input v-model="row.value" placeholder="标签值 (如 prod)" maxlength="64" />
          <el-button type="danger" link :icon="Delete" @click="removeRow(idx)" />
        </div>
      </div>

      <div>
        <el-button :icon="Plus" size="small" @click="addRow">添加标签</el-button>
      </div>
    </div>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="handleSave">保存标签</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.tags-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.target-banner {
  padding: 10px 12px;
  border-radius: 6px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  font-size: 13px;
  color: #334155;
}

.preset-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.preset-label {
  font-size: 12px;
  color: #64748b;
}

.tag-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.tag-row {
  display: grid;
  grid-template-columns: 1fr auto 1fr auto;
  gap: 8px;
  align-items: center;
}

.eq {
  color: #94a3b8;
  font-weight: 600;
}

.empty-tip {
  padding: 16px;
  text-align: center;
  border: 1px dashed #cbd5e1;
  border-radius: 6px;
  font-size: 12px;
  color: #94a3b8;
}
</style>
