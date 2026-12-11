<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Clock, Lock, RefreshRight } from '@element-plus/icons-vue'
import { renewEcsLeaseApi, updateEcsLeaseApi, type EcsInstance } from '@/api/ecs'
import { useAuthStore } from '@/stores/auth'

const props = defineProps<{
  modelValue: boolean
  instance: EcsInstance | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'updated'): void
}>()

const authStore = useAuthStore()
const submitting = ref(false)
const activeTab = ref<'renew' | 'reset' | 'permanent'>('renew')

const roleMaxHours = computed(() => (authStore.isAdmin ? 720 : 168))

const renewPresets = computed(() =>
  [2, 24, 72].filter((h) => h <= roleMaxHours.value)
)

const resetPresets = computed(() =>
  [2, 6, 12, 24, 72, 168].filter((h) => h <= roleMaxHours.value)
)

const form = reactive<{
  extendHours: number
  leaseHours: number
  leaseAction: 'STOP' | 'DELETE'
}>({
  extendHours: 24,
  leaseHours: 24,
  leaseAction: 'STOP'
})

const currentExpireText = computed(() => {
  if (!props.instance?.leaseExpireAt) return '永久有效（未设置到期时间）'
  return props.instance.leaseExpireAt.replace('T', ' ').slice(0, 19)
})

const currentActionText = computed(() => {
  if (!props.instance?.leaseExpireAt) return '无自动触发动作'
  return props.instance.leaseAction === 'DELETE' ? '到期自动释放（销毁实例）' : '到期自动关机（保留数据）'
})

function formatDateTime(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

const projectedRenewExpireText = computed(() => {
  const hours = Math.max(1, Math.min(roleMaxHours.value, Number(form.extendHours) || 1))
  const now = new Date()
  let base = now
  if (props.instance?.leaseExpireAt) {
    const parsed = new Date(props.instance.leaseExpireAt)
    if (!Number.isNaN(parsed.getTime()) && parsed.getTime() > now.getTime()) {
      base = parsed
    }
  }
  const projected = new Date(base.getTime() + hours * 3600 * 1000)
  return formatDateTime(projected)
})

const projectedResetExpireText = computed(() => {
  const hours = Math.max(1, Math.min(roleMaxHours.value, Number(form.leaseHours) || 1))
  const projected = new Date(Date.now() + hours * 3600 * 1000)
  return formatDateTime(projected)
})

watch(
  () => props.modelValue,
  (open) => {
    if (open && props.instance) {
      activeTab.value = 'renew'
      form.extendHours = Math.min(24, roleMaxHours.value)
      form.leaseHours = Math.min(24, roleMaxHours.value)
      form.leaseAction = props.instance.leaseAction === 'DELETE' ? 'DELETE' : 'STOP'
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
    if (activeTab.value === 'renew') {
      const extendHours = Math.max(1, Math.min(roleMaxHours.value, Math.round(form.extendHours)))
      await renewEcsLeaseApi(props.instance.id, {
        extendHours,
        leaseAction: form.leaseAction
      })
      ElMessage.success(`租期已快速续期 +${extendHours} 小时`)
    } else if (activeTab.value === 'reset') {
      const leaseHours = Math.max(1, Math.min(roleMaxHours.value, Math.round(form.leaseHours)))
      await updateEcsLeaseApi(props.instance.id, {
        permanent: false,
        leaseHours,
        leaseAction: form.leaseAction
      })
      ElMessage.success(`已重设租期（自现在起 ${leaseHours} 小时）`)
    } else {
      await updateEcsLeaseApi(props.instance.id, {
        permanent: true,
        leaseAction: form.leaseAction
      })
      ElMessage.success('已切换为永久有效（不限租期）')
    }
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
    :title="`租期续期与管理 - ${instance?.instanceName || ''}`"
    width="560px"
    destroy-on-close
    @close="closeDialog"
  >
    <div class="lease-status-card">
      <div class="status-row">
        <span class="status-label">当前租期状态</span>
        <span class="status-value kd-num">{{ currentExpireText }}</span>
      </div>
      <div class="status-row">
        <span class="status-label">到期触发动作</span>
        <span class="status-value">{{ currentActionText }}</span>
      </div>
    </div>

    <el-tabs v-model="activeTab" class="lease-tabs">
      <el-tab-pane name="renew">
        <template #label>
          <span class="tab-label">
            <el-icon><RefreshRight /></el-icon>
            快速续期
          </span>
        </template>

        <el-form :model="form" label-width="110px">
          <el-form-item label="快捷追加时长">
            <div class="preset-group">
              <el-button
                v-for="h in renewPresets"
                :key="h"
                size="small"
                :type="form.extendHours === h ? 'primary' : 'default'"
                :plain="form.extendHours !== h"
                @click="form.extendHours = h"
              >
                +{{ h }} 小时
              </el-button>
            </div>
          </el-form-item>

          <el-form-item label="自定义续期">
            <el-input-number v-model="form.extendHours" :min="1" :max="roleMaxHours" :step="1" />
            <span class="unit-hint">小时（上限 {{ roleMaxHours }} 小时）</span>
          </el-form-item>

          <el-form-item label="预计新到期">
            <div class="preview-pill kd-num">{{ projectedRenewExpireText }}</div>
            <div class="preview-sub">
              {{ instance?.leaseExpireAt ? '在当前未过期到期时间基础上向后顺延，若已过期则从现在起算' : '当前为永久实例，续期后将从现在起转为限时租约' }}
            </div>
          </el-form-item>

          <el-form-item label="到期处理动作">
            <el-radio-group v-model="form.leaseAction">
              <el-radio value="STOP">到期自动关机（保留数据）</el-radio>
              <el-radio value="DELETE">到期自动释放（高危：销毁实例）</el-radio>
            </el-radio-group>
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <el-tab-pane name="reset">
        <template #label>
          <span class="tab-label">
            <el-icon><Clock /></el-icon>
            重设租期
          </span>
        </template>

        <el-form :model="form" label-width="110px">
          <el-form-item label="租期预设">
            <div class="preset-group">
              <el-button
                v-for="h in resetPresets"
                :key="h"
                size="small"
                :type="form.leaseHours === h ? 'primary' : 'default'"
                :plain="form.leaseHours !== h"
                @click="form.leaseHours = h"
              >
                {{ h }} 小时
              </el-button>
            </div>
          </el-form-item>

          <el-form-item label="自定义时长">
            <el-input-number v-model="form.leaseHours" :min="1" :max="roleMaxHours" :step="1" />
            <span class="unit-hint">小时（自本次保存起重新计算，范围 1~{{ roleMaxHours }}h）</span>
          </el-form-item>

          <el-form-item label="预计新到期">
            <div class="preview-pill kd-num">{{ projectedResetExpireText }}</div>
          </el-form-item>

          <el-form-item label="到期处理动作">
            <el-radio-group v-model="form.leaseAction">
              <el-radio value="STOP">到期自动关机（保留数据）</el-radio>
              <el-radio value="DELETE">到期自动释放（高危：销毁实例）</el-radio>
            </el-radio-group>
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <el-tab-pane name="permanent">
        <template #label>
          <span class="tab-label">
            <el-icon><Lock /></el-icon>
            设为永久
          </span>
        </template>

        <el-alert
          title="将实例切换为“永久（不限租期）”"
          description="切换后系统将清空该实例的资源租约到期时间（leaseExpireAt），后台租约回收调度器不会因租期届满自动关机或销毁该云主机（每日定时关机策略仍可独立生效）。"
          type="info"
          show-icon
          :closable="false"
        />
      </el-tab-pane>
    </el-tabs>

    <el-alert
      v-if="activeTab !== 'permanent' && form.leaseAction === 'DELETE'"
      title="高危提示：选择“到期自动释放”后，实例将在租期届满时由后台调度器自动销毁，请提前备份业务数据。"
      type="warning"
      show-icon
      :closable="false"
      style="margin-top: 12px"
    />

    <template #footer>
      <el-button @click="closeDialog">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSave">
        {{ activeTab === 'renew' ? '确认快速续期' : activeTab === 'reset' ? '确认重设租期' : '确认设为永久' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.lease-status-card {
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
  border-radius: 4px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.status-row {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
}

.status-label {
  color: var(--kd-text-secondary, #5f708a);
}

.status-value {
  color: var(--kd-slate-900, #242e42);
  font-weight: 600;
}

.lease-tabs {
  margin-top: 14px;
}

.tab-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.preset-group {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.unit-hint {
  margin-left: 10px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.preview-pill {
  display: inline-block;
  padding: 4px 10px;
  border-radius: 4px;
  background: var(--kd-green-soft, #e8f7ef);
  color: var(--kd-green-dark, #369a6a);
  font-size: 13px;
  font-weight: 600;
}

.preview-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
  line-height: 1.4;
}
</style>
