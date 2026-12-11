<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createSubnetApi, type VpcItem } from '@/api/network'

const props = defineProps<{
  modelValue: boolean
  vpc: VpcItem | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
  (e: 'created'): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  subnetName: '',
  cidrBlock: '',
  gatewayIp: '',
  availabilityZone: 'cn-north-4a'
})

const rules: FormRules = {
  subnetName: [
    { required: true, message: '请输入子网名称', trigger: 'blur' },
    { min: 2, max: 64, message: '名称长度需在 2-64 位之间', trigger: 'blur' }
  ],
  cidrBlock: [{ required: true, message: '请输入子网 CIDR', trigger: 'blur' }],
  gatewayIp: [{ required: true, message: '请输入子网网关 IP', trigger: 'blur' }]
}

watch(
  () => props.modelValue,
  (open) => {
    if (open && props.vpc) {
      form.subnetName = `subnet-lab-${Math.floor(100 + Math.random() * 900)}`
      const prefix = props.vpc.cidrBlock.split('.').slice(0, 2).join('.')
      form.cidrBlock = `${prefix}.1.0/24`
      form.gatewayIp = `${prefix}.1.1`
      form.availabilityZone = 'cn-north-4a'
      formRef.value?.clearValidate()
    }
  }
)

function close() {
  emit('update:modelValue', false)
}

async function handleSubmit() {
  if (!formRef.value || !props.vpc) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await createSubnetApi({
      vpcId: props.vpc.id,
      subnetName: form.subnetName.trim(),
      cidrBlock: form.cidrBlock.trim(),
      gatewayIp: form.gatewayIp.trim(),
      availabilityZone: form.availabilityZone.trim() || undefined
    })
    ElMessage.success('子网创建成功')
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
    title="创建子网"
    width="500px"
    :close-on-click-modal="false"
    @close="close"
  >
    <div v-if="vpc" class="vpc-banner">
      所属 VPC：<strong>{{ vpc.vpcName }}</strong>（网段：{{ vpc.cidrBlock }}）
    </div>

    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
      <el-form-item label="子网名称" prop="subnetName">
        <el-input v-model="form.subnetName" placeholder="请输入 2-64 位子网名称" />
      </el-form-item>

      <el-form-item label="子网 CIDR" prop="cidrBlock">
        <el-input v-model="form.cidrBlock" placeholder="例如 192.168.1.0/24" />
        <div class="hint">子网网段必须属于所属 VPC CIDR，且不得与同 VPC 下已有子网网段重叠。</div>
      </el-form-item>

      <el-form-item label="网关 IP" prop="gatewayIp">
        <el-input v-model="form.gatewayIp" placeholder="例如 192.168.1.1" />
        <div class="hint">网关 IP 必须为子网 CIDR 内的合法主机地址（非网络地址或广播地址）。</div>
      </el-form-item>

      <el-form-item label="可用区">
        <el-select v-model="form.availabilityZone" style="width: 100%">
          <el-option label="cn-north-4a" value="cn-north-4a" />
          <el-option label="cn-north-4b" value="cn-north-4b" />
          <el-option label="cn-north-4c" value="cn-north-4c" />
        </el-select>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">立即创建</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.vpc-banner {
  padding: 10px 12px;
  margin-bottom: 16px;
  border-radius: 6px;
  background: #f4f7fb;
  border: 1px solid #e4e7ed;
  font-size: 13px;
  color: #303133;
}
.hint {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.4;
  color: #909399;
}
</style>
