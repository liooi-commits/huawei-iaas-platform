<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import type { EcsInstance } from '@/api/ecs'
import {
  createAlertRuleApi,
  METRIC_OPTIONS,
  updateAlertRuleApi,
  type AlertRuleItem,
  type AlertSeverity,
  type ComparisonOperator,
  type MetricName
} from '@/api/monitor'

const props = defineProps<{
  modelValue: boolean
  mode: 'create' | 'edit'
  rule: AlertRuleItem | null
  instances: EcsInstance[]
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'saved'): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  name: '',
  ecsId: undefined as number | undefined,
  metricName: 'cpu_util' as MetricName,
  comparisonOp: 'GT' as ComparisonOperator,
  threshold: 80,
  severity: 'WARNING' as AlertSeverity,
  periodSeconds: 300,
  enabled: true
})

const currentMetricUnit = computed(() => {
  return METRIC_OPTIONS.find((item) => item.value === form.metricName)?.unit ?? '%'
})

const rules: FormRules = {
  name: [
    { required: true, message: '请输入告警规则名称', trigger: 'blur' },
    { max: 128, message: '规则名称长度不能超过 128 个字符', trigger: 'blur' }
  ],
  ecsId: [{ required: true, message: '请选择目标云主机', trigger: 'change' }],
  metricName: [{ required: true, message: '请选择监控指标', trigger: 'change' }],
  comparisonOp: [{ required: true, message: '请选择比较运算符', trigger: 'change' }],
  threshold: [{ required: true, message: '请输入告警阈值', trigger: 'change' }]
}

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return
    if (props.mode === 'edit' && props.rule) {
      form.name = props.rule.name
      form.ecsId = props.rule.ecsId
      form.metricName = props.rule.metricName as MetricName
      form.comparisonOp = (props.rule.comparisonOp as ComparisonOperator) || 'GT'
      form.threshold = Number(props.rule.threshold ?? 80)
      form.severity = (props.rule.severity as AlertSeverity) || 'WARNING'
      form.periodSeconds = props.rule.periodSeconds || 300
      form.enabled = Boolean(props.rule.enabled)
    } else {
      form.name = `cpu-high-${Math.floor(100 + Math.random() * 900)}`
      form.ecsId = props.instances[0]?.id
      form.metricName = 'cpu_util'
      form.comparisonOp = 'GT'
      form.threshold = 80
      form.severity = 'WARNING'
      form.periodSeconds = 300
      form.enabled = true
    }
    formRef.value?.clearValidate()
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
    if (props.mode === 'edit' && props.rule) {
      await updateAlertRuleApi(props.rule.id, {
        name: form.name.trim(),
        metricName: form.metricName,
        comparisonOp: form.comparisonOp,
        threshold: form.threshold,
        severity: form.severity,
        periodSeconds: form.periodSeconds,
        enabled: form.enabled
      })
      ElMessage.success('告警规则已更新')
    } else {
      if (!form.ecsId) {
        ElMessage.warning('请选择目标云主机')
        return
      }
      await createAlertRuleApi({
        name: form.name.trim(),
        ecsId: form.ecsId,
        metricName: form.metricName,
        comparisonOp: form.comparisonOp,
        threshold: form.threshold,
        severity: form.severity,
        periodSeconds: form.periodSeconds,
        enabled: form.enabled
      })
      ElMessage.success('告警规则创建成功')
    }
    emit('saved')
    close()
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="mode === 'edit' ? '编辑告警规则' : '新建 CES 告警规则'"
    width="520px"
    :close-on-click-modal="false"
    @close="close"
  >
    <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
      <el-form-item label="规则名称" prop="name">
        <el-input v-model="form.name" placeholder="例如 CPU 高负载告警" />
      </el-form-item>

      <el-form-item label="目标云主机" prop="ecsId">
        <el-select
          v-model="form.ecsId"
          :disabled="mode === 'edit'"
          placeholder="选择需要监控的云主机"
          style="width: 100%"
        >
          <el-option
            v-for="ecs in instances"
            :key="ecs.id"
            :label="`${ecs.instanceName} (${ecs.status})`"
            :value="ecs.id"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="监控指标" prop="metricName">
        <el-select v-model="form.metricName" style="width: 100%">
          <el-option
            v-for="item in METRIC_OPTIONS"
            :key="item.value"
            :label="`${item.label} (${item.unit})`"
            :value="item.value"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="触发条件" required>
        <div class="condition-row">
          <el-select v-model="form.comparisonOp" style="width: 120px">
            <el-option label="大于 (>)" value="GT" />
            <el-option label="大于等于 (>=)" value="GTE" />
            <el-option label="小于 (<)" value="LT" />
            <el-option label="小于等于 (<=)" value="LTE" />
          </el-select>
          <el-input-number v-model="form.threshold" :min="0" :precision="2" :step="5" />
          <el-tag type="info">{{ currentMetricUnit }}</el-tag>
        </div>
      </el-form-item>

      <el-form-item label="告警级别">
        <el-radio-group v-model="form.severity">
          <el-radio-button value="INFO">提示 (INFO)</el-radio-button>
          <el-radio-button value="WARNING">警告 (WARNING)</el-radio-button>
          <el-radio-button value="CRITICAL">严重 (CRITICAL)</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="评估周期">
        <el-input-number v-model="form.periodSeconds" :min="60" :step="60" />
        <span class="unit-hint">秒</span>
      </el-form-item>

      <el-form-item label="立即启用">
        <el-switch v-model="form.enabled" />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">
        {{ mode === 'edit' ? '保存修改' : '确认创建' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.condition-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.unit-hint {
  margin-left: 8px;
  font-size: 13px;
  color: #606266;
}
</style>
