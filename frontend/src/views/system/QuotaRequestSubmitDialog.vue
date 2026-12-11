<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { fetchMyQuotaApi, type QuotaUsage } from '@/api/quota'
import { submitQuotaRequestApi } from '@/api/quotaRequest'

const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'submitted'): void
}>()

const formRef = ref<FormInstance>()
const loadingQuota = ref(false)
const submitting = ref(false)
const currentQuota = ref<QuotaUsage | null>(null)

const form = reactive({
  requestedMaxEcsCount: 1,
  requestedMaxVcpu: 1,
  requestedMaxMemoryGb: 1,
  requestedMaxEvsGb: 10,
  requestedMaxEipCount: 1,
  reason: ''
})

const rules: FormRules = {
  reason: [
    { required: true, message: '请填写扩容申请理由', trigger: 'blur' },
    { max: 500, message: '申请理由不能超过 500 个字符', trigger: 'blur' }
  ]
}

const deltas = computed(() => {
  const q = currentQuota.value
  if (!q) {
    return { ecs: 0, vcpu: 0, mem: 0, evs: 0, eip: 0 }
  }
  return {
    ecs: form.requestedMaxEcsCount - q.maxEcsCount,
    vcpu: form.requestedMaxVcpu - q.maxVcpu,
    mem: form.requestedMaxMemoryGb - q.maxMemoryGb,
    evs: form.requestedMaxEvsGb - q.maxEvsGb,
    eip: form.requestedMaxEipCount - q.maxEipCount
  }
})

const hasIncrease = computed(() => {
  const d = deltas.value
  return d.ecs > 0 || d.vcpu > 0 || d.mem > 0 || d.evs > 0 || d.eip > 0
})

async function initForm() {
  form.reason = ''
  loadingQuota.value = true
  try {
    const q = await fetchMyQuotaApi()
    currentQuota.value = q
    form.requestedMaxEcsCount = q.maxEcsCount
    form.requestedMaxVcpu = q.maxVcpu
    form.requestedMaxMemoryGb = q.maxMemoryGb
    form.requestedMaxEvsGb = q.maxEvsGb
    form.requestedMaxEipCount = q.maxEipCount
  } finally {
    loadingQuota.value = false
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      void initForm()
    }
  }
)

function closeDialog() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!hasIncrease.value) {
    ElMessage.warning('请至少调高一项配额上限后再提交申请')
    return
  }
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await submitQuotaRequestApi({
      requestedMaxEcsCount: form.requestedMaxEcsCount,
      requestedMaxVcpu: form.requestedMaxVcpu,
      requestedMaxMemoryGb: form.requestedMaxMemoryGb,
      requestedMaxEvsGb: form.requestedMaxEvsGb,
      requestedMaxEipCount: form.requestedMaxEipCount,
      reason: form.reason.trim()
    })
    ElMessage.success('配额扩容申请已提交，请等待管理员审批')
    closeDialog()
    emit('submitted')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="申请配额扩容"
    width="560px"
    destroy-on-close
    @close="closeDialog"
  >
    <el-form
      ref="formRef"
      v-loading="loadingQuota"
      :model="form"
      :rules="rules"
      label-width="140px"
    >
      <el-alert
        title="仅支持向上申请扩容，不支持降低当前配额；提交后需管理员审批生效。"
        type="info"
        show-icon
        :closable="false"
        style="margin-bottom: 14px"
      />

      <el-form-item label="最大 ECS 实例数">
        <div class="quota-input-row">
          <el-input-number
            v-model="form.requestedMaxEcsCount"
            :min="currentQuota?.maxEcsCount ?? 1"
            :max="100"
          />
          <span class="current-hint">当前: {{ currentQuota?.maxEcsCount ?? '-' }} 台</span>
          <el-tag v-if="deltas.ecs > 0" size="small" type="success">+{{ deltas.ecs }} 台</el-tag>
        </div>
      </el-form-item>

      <el-form-item label="最大 vCPU 核数">
        <div class="quota-input-row">
          <el-input-number
            v-model="form.requestedMaxVcpu"
            :min="currentQuota?.maxVcpu ?? 1"
            :max="512"
          />
          <span class="current-hint">当前: {{ currentQuota?.maxVcpu ?? '-' }} 核</span>
          <el-tag v-if="deltas.vcpu > 0" size="small" type="success">+{{ deltas.vcpu }} 核</el-tag>
        </div>
      </el-form-item>

      <el-form-item label="最大内存容量 (GB)">
        <div class="quota-input-row">
          <el-input-number
            v-model="form.requestedMaxMemoryGb"
            :min="currentQuota?.maxMemoryGb ?? 1"
            :max="2048"
          />
          <span class="current-hint">当前: {{ currentQuota?.maxMemoryGb ?? '-' }} GB</span>
          <el-tag v-if="deltas.mem > 0" size="small" type="success">+{{ deltas.mem }} GB</el-tag>
        </div>
      </el-form-item>

      <el-form-item label="最大云硬盘 (GB)">
        <div class="quota-input-row">
          <el-input-number
            v-model="form.requestedMaxEvsGb"
            :min="currentQuota?.maxEvsGb ?? 10"
            :max="20480"
            :step="50"
          />
          <span class="current-hint">当前: {{ currentQuota?.maxEvsGb ?? '-' }} GB</span>
          <el-tag v-if="deltas.evs > 0" size="small" type="success">+{{ deltas.evs }} GB</el-tag>
        </div>
      </el-form-item>

      <el-form-item label="最大 EIP 数量">
        <div class="quota-input-row">
          <el-input-number
            v-model="form.requestedMaxEipCount"
            :min="currentQuota?.maxEipCount ?? 1"
            :max="100"
          />
          <span class="current-hint">当前: {{ currentQuota?.maxEipCount ?? '-' }} 个</span>
          <el-tag v-if="deltas.eip > 0" size="small" type="success">+{{ deltas.eip }} 个</el-tag>
        </div>
      </el-form-item>

      <el-form-item label="扩容申请理由" prop="reason">
        <el-input
          v-model="form.reason"
          type="textarea"
          :rows="3"
          maxlength="500"
          show-word-limit
          placeholder="请说明配额扩容的业务用途，例如：部署微服务集群需要额外 2 台 4C8G 实例"
        />
      </el-form-item>

      <el-alert
        v-if="!loadingQuota && !hasIncrease"
        title="提示：当前所有配额项均未调高，请至少提升一项资源上限。"
        type="warning"
        show-icon
        :closable="false"
      />
    </el-form>

    <template #footer>
      <el-button @click="closeDialog">取消</el-button>
      <el-button
        type="primary"
        :loading="submitting"
        :disabled="!hasIncrease"
        @click="handleSubmit"
      >
        提交扩容申请
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.quota-input-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.current-hint {
  font-size: 12px;
  color: #909399;
}
</style>
