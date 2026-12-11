<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import {
  createSecurityGroupRuleApi,
  fetchSecurityGroupRuleTemplatesApi,
  type SecurityGroupItem,
  type SecurityGroupRuleTemplateItem
} from '@/api/network'
import { useRuntimeStore } from '@/stores/runtime'

const props = defineProps<{
  modelValue: boolean
  securityGroup: SecurityGroupItem | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'created'): void
}>()

const runtimeStore = useRuntimeStore()
const formRef = ref<FormInstance>()
const submitting = ref(false)
const templatesLoading = ref(false)
const templates = ref<SecurityGroupRuleTemplateItem[]>([])

const form = reactive({
  direction: 'INGRESS' as 'INGRESS' | 'EGRESS',
  protocol: 'TCP' as 'TCP' | 'UDP' | 'ICMP' | 'ANY',
  portRange: '80',
  remoteCidr: '0.0.0.0/0',
  action: 'allow' as 'allow' | 'deny',
  priority: 1
})

const isPortDisabled = computed(() => form.protocol === 'ICMP' || form.protocol === 'ANY')

const sensitivePorts = [22, 3389, 3306, 5432, 6379, 27017]

const isSensitivePortRange = (portRange: string): boolean => {
  const cleaned = portRange.trim().toUpperCase()
  if (!cleaned) return false
  if (cleaned === 'ALL' || cleaned === 'ANY' || cleaned === '*') return true
  if (cleaned.includes('-')) {
    const [startStr, endStr] = cleaned.split('-')
    const start = Number(startStr)
    const end = Number(endStr)
    if (!Number.isNaN(start) && !Number.isNaN(end)) {
      return sensitivePorts.some((p) => p >= start && p <= end)
    }
  }
  const single = Number(cleaned)
  return !Number.isNaN(single) && sensitivePorts.includes(single)
}

const highRiskWarning = computed(() => {
  if (form.action !== 'allow' || form.direction !== 'INGRESS') return ''
  if (form.remoteCidr.trim() !== '0.0.0.0/0') return ''
  const upperPort = form.portRange.trim().toUpperCase()
  if (form.protocol === 'ANY' || upperPort === 'ALL' || upperPort === 'ANY') {
    return '高危风险警告：入方向对 0.0.0.0/0 放行全部协议/全部端口，主机将完全暴露在公网！'
  }
  if (isSensitivePortRange(form.portRange)) {
    return `高危风险警告：入方向将敏感端口 (${form.portRange}) 对 0.0.0.0/0 开放，建议收窄为可信源 IP/32 或内网段！`
  }
  return ''
})

const rules: FormRules = {
  direction: [{ required: true, message: '请选择规则方向', trigger: 'change' }],
  protocol: [{ required: true, message: '请选择协议类型', trigger: 'change' }],
  remoteCidr: [{ required: true, message: '请输入远端 CIDR', trigger: 'blur' }]
}

async function loadTemplates() {
  if (templates.value.length > 0) return
  templatesLoading.value = true
  try {
    templates.value = await fetchSecurityGroupRuleTemplatesApi()
  } catch {
    templates.value = []
  } finally {
    templatesLoading.value = false
  }
}

async function applyTemplate(tpl: SecurityGroupRuleTemplateItem) {
  const dir = (tpl.direction?.toUpperCase() === 'EGRESS' ? 'EGRESS' : 'INGRESS') as 'INGRESS' | 'EGRESS'
  const proto = (['TCP', 'UDP', 'ICMP', 'ANY'].includes(tpl.protocol?.toUpperCase())
    ? tpl.protocol.toUpperCase()
    : 'TCP') as 'TCP' | 'UDP' | 'ICMP' | 'ANY'
  form.direction = dir
  form.action = 'allow'
  form.protocol = proto
  form.remoteCidr = tpl.suggestedCidr || '0.0.0.0/0'
  await nextTick()
  form.portRange = proto === 'ICMP' || proto === 'ANY' ? 'ALL' : tpl.portRange || '80'
  ElMessage.info(`已填充模板：${tpl.name}`)
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.direction = 'INGRESS'
      form.protocol = 'TCP'
      form.portRange = '80'
      form.remoteCidr = '0.0.0.0/0'
      form.action = 'allow'
      form.priority = 1
      formRef.value?.clearValidate()
      void runtimeStore.refreshRuntime()
      void loadTemplates()
    }
  }
)

watch(
  () => runtimeStore.isHuaweiCloud,
  (hw) => {
    if (hw && form.action === 'deny') {
      form.action = 'allow'
    }
  }
)

watch(
  () => form.protocol,
  (protocol, prev) => {
    if (protocol === 'ICMP' || protocol === 'ANY') {
      form.portRange = 'ALL'
    } else if ((prev === 'ICMP' || prev === 'ANY') && form.portRange === 'ALL') {
      form.portRange = '80'
    }
  }
)

function close() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!formRef.value || !props.securityGroup) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await createSecurityGroupRuleApi(props.securityGroup.id, {
      direction: form.direction,
      ethertype: 'IPv4',
      protocol: form.protocol,
      portRange: isPortDisabled.value ? 'ALL' : form.portRange.trim(),
      remoteCidr: form.remoteCidr.trim(),
      action: runtimeStore.isHuaweiCloud ? 'allow' : form.action,
      priority: form.priority
    })
    ElMessage.success('安全组规则已添加')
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
    title="添加安全组规则"
    width="560px"
    :close-on-click-modal="false"
    @close="close"
  >
    <div v-if="securityGroup" class="sg-banner">
      目标安全组：<strong>{{ securityGroup.sgName }}</strong>
    </div>

    <div v-loading="templatesLoading" class="template-box">
      <div class="template-title">常用端口快速模板：</div>
      <div class="template-list">
        <el-tooltip
          v-for="tpl in templates"
          :key="tpl.id"
          :content="tpl.description"
          placement="top"
        >
          <el-button
            size="small"
            :type="tpl.highRiskIfOpenAll ? 'warning' : 'primary'"
            plain
            @click="applyTemplate(tpl)"
          >
            {{ tpl.name }}
          </el-button>
        </el-tooltip>
      </div>
    </div>

    <el-alert
      v-if="highRiskWarning"
      type="error"
      :title="highRiskWarning"
      show-icon
      :closable="false"
      class="risk-alert"
    />

    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
      <el-form-item label="方向" prop="direction">
        <el-radio-group v-model="form.direction">
          <el-radio-button value="INGRESS">入方向 (INGRESS)</el-radio-button>
          <el-radio-button value="EGRESS">出方向 (EGRESS)</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="策略动作">
        <el-radio-group v-model="form.action">
          <el-radio-button value="allow">允许 (allow)</el-radio-button>
          <el-radio-button value="deny" :disabled="runtimeStore.isHuaweiCloud">拒绝 (deny)</el-radio-button>
        </el-radio-group>
        <div v-if="runtimeStore.isHuaweiCloud" class="hint">
          华为云经典 VPC v2 安全组仅支持白名单放行（ALLOW）策略，默认拒绝未匹配流量。
        </div>
      </el-form-item>

      <el-form-item label="协议类型" prop="protocol">
        <el-select v-model="form.protocol" style="width: 100%">
          <el-option label="TCP" value="TCP" />
          <el-option label="UDP" value="UDP" />
          <el-option label="ICMP" value="ICMP" />
          <el-option label="全部协议 (ANY)" value="ANY" />
        </el-select>
      </el-form-item>

      <el-form-item label="端口范围">
        <el-input
          v-model="form.portRange"
          :disabled="isPortDisabled"
          placeholder="例如 22、80、8080-8090 或 ALL"
        />
        <div class="hint">TCP/UDP 支持单端口（如 80）、范围（如 8080-8090）或 ALL。</div>
      </el-form-item>

      <el-form-item label="远端 CIDR" prop="remoteCidr">
        <el-input v-model="form.remoteCidr" placeholder="例如 0.0.0.0/0 或 192.168.1.0/24" />
      </el-form-item>

      <el-form-item label="优先级">
        <el-input-number v-model="form.priority" :min="1" :max="100" />
        <span class="priority-hint">范围 1 ~ 100，数值越小优先级越高</span>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">确认添加</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.sg-banner {
  padding: 10px 12px;
  margin-bottom: 12px;
  border-radius: 6px;
  background: #f4f7fb;
  border: 1px solid #e4e7ed;
  font-size: 13px;
  color: #303133;
}
.template-box {
  margin-bottom: 14px;
  padding: 10px 12px;
  border-radius: 6px;
  background: #f8fafc;
  border: 1px dashed #cbd5e1;
}
.template-title {
  font-size: 12px;
  color: #475569;
  font-weight: 600;
  margin-bottom: 8px;
}
.template-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.risk-alert {
  margin-bottom: 14px;
}
.hint {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
}
.priority-hint {
  margin-left: 10px;
  font-size: 12px;
  color: #909399;
}
</style>
