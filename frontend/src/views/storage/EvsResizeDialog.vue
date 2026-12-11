<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { InfoFilled } from '@element-plus/icons-vue'
import { resizeEvsVolumeApi, type EvsResizeResponse, type EvsVolume } from '@/api/storage'
import type { QuotaUsage } from '@/api/quota'

const props = defineProps<{
  modelValue: boolean
  volume: EvsVolume | null
  quota?: QuotaUsage | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'resized', res: EvsResizeResponse): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val)
})

const submitting = ref(false)
const newSizeGb = ref(50)

const currentSizeGb = computed(() => props.volume?.sizeGb ?? 40)
const minTargetGb = computed(() => currentSizeGb.value + 1)
const deltaGb = computed(() => Math.max(0, newSizeGb.value - currentSizeGb.value))
const isInUse = computed(() => props.volume?.status === 'IN_USE')
const remainingQuotaGb = computed(() => {
  if (!props.quota) return null
  return Math.max(0, props.quota.maxEvsGb - props.quota.usedEvsGb)
})
const exceedsQuota = computed(
  () => remainingQuotaGb.value !== null && deltaGb.value > remainingQuotaGb.value
)

watch(
  () => [props.modelValue, props.volume?.id] as const,
  ([open]) => {
    if (open && props.volume) {
      newSizeGb.value = Math.min(32768, (props.volume.sizeGb ?? 40) + 10)
    }
  }
)

function addStep(stepGb: number) {
  const base = Math.max(currentSizeGb.value, newSizeGb.value)
  newSizeGb.value = Math.min(32768, base + stepGb)
}

async function handleSubmit() {
  if (!props.volume) return
  if (newSizeGb.value <= currentSizeGb.value) {
    ElMessage.warning('目标容量必须大于当前容量')
    return
  }
  if (exceedsQuota.value) {
    ElMessage.warning(`新增容量超出当前可用存储配额（剩余 ${remainingQuotaGb.value} GB）`)
    return
  }

  submitting.value = true
  try {
    const res = await resizeEvsVolumeApi(props.volume.id, { newSizeGb: newSizeGb.value })
    ElMessage.success(`云硬盘 ${res.volumeName} 已扩容至 ${res.newSizeGb} GB`)
    visible.value = false
    emit('resized', res)

    if (res.onlineExpanded && res.osResizeHint) {
      await ElMessageBox.alert(res.osResizeHint, '在线扩容后续操作系统指引', {
        type: 'info',
        confirmButtonText: '我知道了'
      })
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="`云硬盘扩容 - ${volume?.volumeName || ''}`"
    width="520px"
    destroy-on-close
  >
    <div v-if="volume" class="resize-body">
      <el-alert v-if="isInUse" type="info" :closable="false" class="mb-14">
        <template #title>
          <div class="alert-row">
            <el-icon style="margin-top: 2px; flex-shrink: 0"><InfoFilled /></el-icon>
            <span>
              挂载中在线扩容仅扩大块设备容量，扩容完成后需登录云主机执行分区与文件系统扩展（例如
              <code>growpart</code> 与 <code>resize2fs</code>/<code>xfs_growfs</code>）。
            </span>
          </div>
        </template>
      </el-alert>

      <div class="vol-summary">
        <div class="vol-row">
          <div>
            <div class="vol-name">{{ volume.volumeName }}</div>
            <div class="vol-sub kd-num">{{ volume.cloudVolumeId }} · {{ volume.volumeType }}</div>
          </div>
          <el-tag :type="isInUse ? 'warning' : 'success'" size="small">
            {{ isInUse ? '已挂载 (IN_USE)' : '可用 (AVAILABLE)' }}
          </el-tag>
        </div>
        <div class="vol-size-line">
          <span>当前容量：<strong class="kd-num">{{ currentSizeGb }} GB</strong></span>
          <span v-if="remainingQuotaGb !== null" class="vol-sub kd-num">
            剩余可用配额：{{ remainingQuotaGb }} GB
          </span>
        </div>
      </div>

      <el-form label-width="105px" style="margin-top: 16px">
        <el-form-item label="目标容量">
          <div class="size-controls">
            <el-input-number
              v-model="newSizeGb"
              :min="minTargetGb"
              :max="32768"
              :step="10"
              style="width: 180px"
            />
            <span class="unit-label">GB</span>
            <el-tag type="primary" effect="plain" class="kd-num">
              新增容量 +{{ deltaGb }} GiB
            </el-tag>
          </div>
        </el-form-item>

        <el-form-item label="快捷增量">
          <div class="step-btns">
            <el-button size="small" @click="addStep(10)">+10G</el-button>
            <el-button size="small" @click="addStep(50)">+50G</el-button>
            <el-button size="small" @click="addStep(100)">+100G</el-button>
          </div>
        </el-form-item>
      </el-form>

      <div v-if="exceedsQuota" class="quota-warn">
        新增容量 (+{{ deltaGb }} GB) 超出当前用户剩余 EVS 存储配额 ({{ remainingQuotaGb }} GB)。
      </div>
    </div>

    <template #footer>
      <el-button :disabled="submitting" @click="visible = false">取消</el-button>
      <el-button
        type="primary"
        :disabled="!volume || deltaGb <= 0 || exceedsQuota"
        :loading="submitting"
        @click="handleSubmit"
      >
        确认扩容
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.mb-14 {
  margin-bottom: 14px;
}

.alert-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  font-size: 12px;
  line-height: 1.5;
}

.vol-summary {
  padding: 12px 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.vol-row {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
}

.vol-name {
  font-weight: 600;
  color: var(--kd-text-primary, #242e42);
}

.vol-sub {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.vol-size-line {
  margin-top: 8px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
}

.size-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.unit-label {
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
}

.step-btns {
  display: flex;
  gap: 8px;
}

.quota-warn {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kd-red, #ca2621);
}
</style>
