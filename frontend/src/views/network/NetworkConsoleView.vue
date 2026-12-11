<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Connection, Download, Plus, Refresh } from '@element-plus/icons-vue'
import { fetchMyQuotaApi, type QuotaUsage } from '@/api/quota'
import { exportResourcesCsvApi } from '@/api/export'
import {
  deleteSecurityGroupApi,
  deleteSecurityGroupRuleApi,
  deleteSubnetApi,
  deleteVpcApi,
  fetchEipsApi,
  fetchSecurityGroupRulesApi,
  fetchSecurityGroupsApi,
  fetchSubnetsApi,
  fetchVpcsApi,
  releaseEipApi,
  unbindEipApi,
  type EipItem,
  type SecurityGroupItem,
  type SecurityGroupRuleItem,
  type SubnetItem,
  type VpcItem
} from '@/api/network'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeStore } from '@/stores/runtime'
import DangerConfirmDialog from '@/components/DangerConfirmDialog.vue'
import PageBanner from '@/components/PageBanner.vue'
import VpcCreateDialog from './VpcCreateDialog.vue'
import SubnetCreateDialog from './SubnetCreateDialog.vue'
import SgCreateDialog from './SgCreateDialog.vue'
import SgRuleCreateDialog from './SgRuleCreateDialog.vue'
import EipAllocateDialog from './EipAllocateDialog.vue'
import EipBindDialog from './EipBindDialog.vue'

const route = useRoute()
const authStore = useAuthStore()
const runtimeStore = useRuntimeStore()
const exportingEipCsv = ref(false)

async function handleExportEipCsv() {
  exportingEipCsv.value = true
  try {
    await exportResourcesCsvApi('eip')
  } finally {
    exportingEipCsv.value = false
  }
}
const activeTab = ref<'vpc' | 'sg' | 'eip'>('vpc')
const quota = ref<QuotaUsage | null>(null)

function syncTabFromQuery(tabParam: unknown) {
  const val = typeof tabParam === 'string' ? tabParam.toLowerCase() : ''
  if (val === 'vpc' || val === 'sg' || val === 'eip') {
    activeTab.value = val
  }
}

watch(
  () => route.query.tab,
  (tabVal) => {
    syncTabFromQuery(tabVal)
  },
  { immediate: true }
)

// ==================== Tab 1: VPC & Subnets ====================
const vpcsLoading = ref(false)
const vpcs = ref<VpcItem[]>([])
const vpcKeyword = ref('')
const selectedVpc = ref<VpcItem | null>(null)
const vpcCreateVisible = ref(false)

const subnetsLoading = ref(false)
const subnets = ref<SubnetItem[]>([])
const subnetCreateVisible = ref(false)

// ==================== Tab 2: Security Groups & Rules ====================
const sgsLoading = ref(false)
const securityGroups = ref<SecurityGroupItem[]>([])
const sgKeyword = ref('')
const selectedSg = ref<SecurityGroupItem | null>(null)
const sgCreateVisible = ref(false)

const sgRulesLoading = ref(false)
const sgRules = ref<SecurityGroupRuleItem[]>([])
const sgRuleCreateVisible = ref(false)

// ==================== Tab 3: EIP ====================
const eipsLoading = ref(false)
const eips = ref<EipItem[]>([])
const eipTotal = ref(0)
const eipQuery = reactive({
  page: 1,
  size: 10,
  keyword: '',
  status: ''
})
const eipAllocateVisible = ref(false)
const eipBindVisible = ref(false)
const selectedEip = ref<EipItem | null>(null)
const releaseGuardVisible = ref(false)
const releasingEip = ref<EipItem | null>(null)
const releaseLoading = ref(false)

const eipQuotaPct = computed(() => {
  if (!quota.value || quota.value.maxEipCount <= 0) return 0
  return Math.min(100, Math.round((quota.value.usedEipCount / quota.value.maxEipCount) * 100))
})

async function loadQuota() {
  try {
    quota.value = await fetchMyQuotaApi()
  } catch {
    // Keep existing quota state
  }
}

// -------------------- VPC & Subnets Handlers --------------------
async function loadVpcs(preserveSelection = true) {
  vpcsLoading.value = true
  try {
    const res = await fetchVpcsApi({
      page: 1,
      size: 100,
      keyword: vpcKeyword.value || undefined
    })
    vpcs.value = res.records
    if (vpcs.value.length === 0) {
      selectedVpc.value = null
      subnets.value = []
      return
    }
    if (preserveSelection && selectedVpc.value) {
      const matched = vpcs.value.find((item) => item.id === selectedVpc.value?.id)
      selectedVpc.value = matched ?? vpcs.value[0]
    } else {
      selectedVpc.value = vpcs.value[0]
    }
    await loadSubnets()
  } finally {
    vpcsLoading.value = false
  }
}

async function loadSubnets() {
  if (!selectedVpc.value) {
    subnets.value = []
    return
  }
  subnetsLoading.value = true
  try {
    const res = await fetchSubnetsApi({
      page: 1,
      size: 100,
      vpcId: selectedVpc.value.id
    })
    subnets.value = res.records
  } finally {
    subnetsLoading.value = false
  }
}

function handleSelectVpc(vpc: VpcItem | null) {
  if (!vpc) return
  selectedVpc.value = vpc
  void loadSubnets()
}

async function handleDeleteVpc(vpc: VpcItem) {
  if (vpc.subnetCount > 0) {
    ElMessage.warning('该 VPC 下仍有子网，请先删除全部子网后再删除 VPC')
    return
  }
  await ElMessageBox.confirm(`确定删除 VPC "${vpc.vpcName}" (${vpc.cidrBlock}) 吗？`, '删除确认', {
    type: 'warning'
  })
  await deleteVpcApi(vpc.id)
  ElMessage.success('VPC 已删除')
  if (selectedVpc.value?.id === vpc.id) {
    selectedVpc.value = null
  }
  await loadVpcs(true)
}

async function handleDeleteSubnet(subnet: SubnetItem) {
  await ElMessageBox.confirm(`确定删除子网 "${subnet.subnetName}" (${subnet.cidrBlock}) 吗？`, '删除确认', {
    type: 'warning'
  })
  await deleteSubnetApi(subnet.id)
  ElMessage.success('子网已删除')
  await loadVpcs(true)
}

// -------------------- Security Group Handlers --------------------
async function loadSecurityGroups(preserveSelection = true) {
  sgsLoading.value = true
  try {
    const res = await fetchSecurityGroupsApi({
      page: 1,
      size: 100,
      keyword: sgKeyword.value || undefined
    })
    securityGroups.value = res.records
    if (securityGroups.value.length === 0) {
      selectedSg.value = null
      sgRules.value = []
      return
    }
    if (preserveSelection && selectedSg.value) {
      const matched = securityGroups.value.find((item) => item.id === selectedSg.value?.id)
      selectedSg.value = matched ?? securityGroups.value[0]
    } else {
      selectedSg.value = securityGroups.value[0]
    }
    await loadSgRules()
  } finally {
    sgsLoading.value = false
  }
}

async function loadSgRules() {
  if (!selectedSg.value) {
    sgRules.value = []
    return
  }
  sgRulesLoading.value = true
  try {
    sgRules.value = await fetchSecurityGroupRulesApi(selectedSg.value.id)
  } finally {
    sgRulesLoading.value = false
  }
}

function handleSelectSg(sg: SecurityGroupItem | null) {
  if (!sg) return
  selectedSg.value = sg
  void loadSgRules()
}

async function handleDeleteSg(sg: SecurityGroupItem) {
  await ElMessageBox.confirm(`确定删除安全组 "${sg.sgName}" 及其全部规则吗？`, '删除安全组', {
    type: 'warning'
  })
  await deleteSecurityGroupApi(sg.id)
  ElMessage.success('安全组已删除')
  if (selectedSg.value?.id === sg.id) {
    selectedSg.value = null
  }
  await loadSecurityGroups(true)
}

async function handleDeleteSgRule(rule: SecurityGroupRuleItem) {
  if (!selectedSg.value) return
  await ElMessageBox.confirm(
    `确定删除 ${rule.direction} ${rule.protocol}:${rule.portRange} (${rule.remoteCidr}) 规则吗？`,
    '删除规则',
    { type: 'warning' }
  )
  await deleteSecurityGroupRuleApi(selectedSg.value.id, rule.id)
  ElMessage.success('安全组规则已删除')
  await loadSecurityGroups(true)
}

// -------------------- EIP Handlers --------------------
async function loadEips() {
  eipsLoading.value = true
  try {
    const res = await fetchEipsApi({
      page: eipQuery.page,
      size: eipQuery.size,
      keyword: eipQuery.keyword || undefined,
      status: eipQuery.status || undefined
    })
    eips.value = res.records
    eipTotal.value = res.total
  } finally {
    eipsLoading.value = false
  }
}

function handleEipSearch() {
  eipQuery.page = 1
  void loadEips()
}

function openBindDialog(eip: EipItem) {
  selectedEip.value = eip
  eipBindVisible.value = true
}

async function handleUnbindEip(eip: EipItem) {
  await ElMessageBox.confirm(
    `确定将 EIP "${eip.publicIp}" 从云主机 [${eip.boundEcsName || eip.boundEcsId}] 解绑吗？`,
    '解绑确认',
    { type: 'warning' }
  )
  await unbindEipApi(eip.id)
  ElMessage.success('EIP 已解绑')
  await loadEips()
}

function handleReleaseEip(eip: EipItem) {
  releasingEip.value = eip
  releaseGuardVisible.value = true
}

async function confirmReleaseEip() {
  const eip = releasingEip.value
  if (!eip) return
  releaseLoading.value = true
  try {
    await releaseEipApi(eip.id)
    ElMessage.success('EIP 已释放')
    releaseGuardVisible.value = false
    releasingEip.value = null
    await Promise.all([loadEips(), loadQuota()])
  } finally {
    releaseLoading.value = false
  }
}

async function handleEipQuotaChanged() {
  await Promise.all([loadEips(), loadQuota()])
}

onMounted(() => {
  void runtimeStore.refreshRuntime()
  void Promise.all([loadQuota(), loadVpcs(false), loadSecurityGroups(false), loadEips()])
})
</script>

<template>
  <div class="network-console">
    <PageBanner
      title="云网络与安全组 (VPC / EIP)"
      description="配置虚拟私有云网段与子网、快速套用安全组基线及高危规则预警、管理弹性公网 IP"
      :icon="Connection"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    />

    <el-card shadow="never">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="VPC 与子网" name="vpc">
          <el-row :gutter="16">
            <el-col :xs="24" :lg="11">
              <el-card shadow="never" class="split-card">
                <template #header>
                  <div class="card-header">
                    <span>虚拟私有云 (VPC)</span>
                    <div class="action-group">
                      <el-button size="small" :icon="Refresh" @click="loadVpcs(true)" />
                      <el-button
                        size="small"
                        type="primary"
                        :icon="Plus"
                        @click="vpcCreateVisible = true"
                      >
                        创建 VPC
                      </el-button>
                    </div>
                  </div>
                </template>

                <el-input
                  v-model="vpcKeyword"
                  placeholder="搜索 VPC 名称 / CIDR"
                  clearable
                  style="margin-bottom: 10px"
                  @keyup.enter="loadVpcs(false)"
                  @clear="loadVpcs(false)"
                />

                <el-table
                  v-loading="vpcsLoading"
                  :data="vpcs"
                  highlight-current-row
                  row-key="id"
                  :current-row-key="selectedVpc?.id"
                  border
                  @current-change="handleSelectVpc"
                >
                  <el-table-column label="VPC 名称 / CIDR" min-width="170">
                    <template #default="{ row }">
                      <div class="primary-text">{{ row.vpcName }}</div>
                      <div class="sub-text">{{ row.cidrBlock }} · {{ row.status }}</div>
                    </template>
                  </el-table-column>
                  <el-table-column label="子网数" width="80" align="center" prop="subnetCount" />
                  <el-table-column v-if="authStore.isAdmin" label="用户" width="95" prop="ownerUsername" />
                  <el-table-column label="操作" width="76" align="center">
                    <template #default="{ row }">
                      <el-button
                        size="small"
                        type="danger"
                        link
                        :disabled="row.subnetCount > 0"
                        @click.stop="handleDeleteVpc(row)"
                      >
                        删除
                      </el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </el-card>
            </el-col>

            <el-col :xs="24" :lg="13">
              <el-card shadow="never" class="split-card">
                <template #header>
                  <div class="card-header">
                    <span>
                      子网列表
                      <el-tag v-if="selectedVpc" size="small" type="info" style="margin-left: 8px">
                        {{ selectedVpc.vpcName }} ({{ selectedVpc.cidrBlock }})
                      </el-tag>
                    </span>
                    <el-button
                      size="small"
                      type="primary"
                      :icon="Plus"
                      :disabled="!selectedVpc"
                      @click="subnetCreateVisible = true"
                    >
                      创建子网
                    </el-button>
                  </div>
                </template>

                <template v-if="selectedVpc">
                  <el-table v-loading="subnetsLoading" :data="subnets" border stripe>
                    <el-table-column label="子网名称" min-width="140" prop="subnetName" />
                    <el-table-column label="CIDR 网段" width="145" prop="cidrBlock" />
                    <el-table-column label="网关 IP" width="130" prop="gatewayIp" />
                    <el-table-column label="可用区" width="115" prop="availabilityZone" />
                    <el-table-column label="操作" width="80" align="center">
                      <template #default="{ row }">
                        <el-button size="small" type="danger" link @click="handleDeleteSubnet(row)">
                          删除
                        </el-button>
                      </template>
                    </el-table-column>
                  </el-table>
                </template>
                <el-empty v-else description="请先在左侧创建或选择一个 VPC" />
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>

        <el-tab-pane label="安全组与规则" name="sg">
          <el-row :gutter="16">
            <el-col :xs="24" :lg="10">
              <el-card shadow="never" class="split-card">
                <template #header>
                  <div class="card-header">
                    <span>安全组列表</span>
                    <div class="action-group">
                      <el-button size="small" :icon="Refresh" @click="loadSecurityGroups(true)" />
                      <el-button
                        size="small"
                        type="primary"
                        :icon="Plus"
                        @click="sgCreateVisible = true"
                      >
                        新建安全组
                      </el-button>
                    </div>
                  </div>
                </template>

                <el-input
                  v-model="sgKeyword"
                  placeholder="搜索安全组名称"
                  clearable
                  style="margin-bottom: 10px"
                  @keyup.enter="loadSecurityGroups(false)"
                  @clear="loadSecurityGroups(false)"
                />

                <el-table
                  v-loading="sgsLoading"
                  :data="securityGroups"
                  highlight-current-row
                  row-key="id"
                  :current-row-key="selectedSg?.id"
                  border
                  @current-change="handleSelectSg"
                >
                  <el-table-column label="安全组名称" min-width="150">
                    <template #default="{ row }">
                      <div class="primary-text" style="display: flex; align-items: center; gap: 6px; flex-wrap: wrap">
                        <span>{{ row.sgName }}</span>
                        <el-tag
                          v-if="(row.highRiskRuleCount ?? 0) > 0"
                          type="danger"
                          size="small"
                          effect="dark"
                        >
                          高危规则 {{ row.highRiskRuleCount }} 条
                        </el-tag>
                      </div>
                      <div class="sub-text">{{ row.vpcName || '默认域' }} · {{ row.description || '无描述' }}</div>
                    </template>
                  </el-table-column>
                  <el-table-column label="规则数" width="80" align="center" prop="ruleCount" />
                  <el-table-column label="操作" width="76" align="center">
                    <template #default="{ row }">
                      <el-button
                        size="small"
                        type="danger"
                        link
                        @click.stop="handleDeleteSg(row)"
                      >
                        删除
                      </el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </el-card>
            </el-col>

            <el-col :xs="24" :lg="14">
              <el-card shadow="never" class="split-card">
                <template #header>
                  <div class="card-header">
                    <span>
                      安全组规则
                      <el-tag v-if="selectedSg" size="small" type="info" style="margin-left: 8px">
                        {{ selectedSg.sgName }}
                      </el-tag>
                    </span>
                    <el-button
                      size="small"
                      type="primary"
                      :icon="Plus"
                      :disabled="!selectedSg"
                      @click="sgRuleCreateVisible = true"
                    >
                      新增规则
                    </el-button>
                  </div>
                </template>

                <template v-if="selectedSg">
                  <el-table v-loading="sgRulesLoading" :data="sgRules" border stripe>
                    <el-table-column label="方向" width="110">
                      <template #default="{ row }">
                        <el-tag :type="row.direction === 'INGRESS' ? 'success' : 'warning'" size="small">
                          {{ row.direction === 'INGRESS' ? '入方向' : '出方向' }}
                        </el-tag>
                      </template>
                    </el-table-column>
                    <el-table-column label="策略" width="80">
                      <template #default="{ row }">
                        <el-tag :type="row.action === 'allow' ? 'primary' : 'danger'" size="small" effect="plain">
                          {{ row.action }}
                        </el-tag>
                      </template>
                    </el-table-column>
                    <el-table-column label="协议" width="80" prop="protocol" />
                    <el-table-column label="端口范围" width="105" prop="portRange" />
                    <el-table-column label="远端 CIDR" min-width="130" prop="remoteCidr" />
                    <el-table-column label="优先级" width="75" align="center" prop="priority" />
                    <el-table-column label="安全风险" width="105" align="center">
                      <template #default="{ row }">
                        <el-tooltip
                          :content="row.riskMessage || (row.riskLevel === 'HIGH' ? '存在高危公网暴露风险' : row.riskLevel === 'MEDIUM' ? '建议收窄公网来源 CIDR' : '策略配置正常')"
                          placement="top"
                        >
                          <el-tag
                            :type="row.riskLevel === 'HIGH' ? 'danger' : row.riskLevel === 'MEDIUM' ? 'warning' : 'success'"
                            size="small"
                          >
                            {{ row.riskLevel === 'HIGH' ? '高危' : row.riskLevel === 'MEDIUM' ? '中危' : '安全' }}
                          </el-tag>
                        </el-tooltip>
                      </template>
                    </el-table-column>
                    <el-table-column label="操作" width="76" align="center">
                      <template #default="{ row }">
                        <el-button size="small" type="danger" link @click="handleDeleteSgRule(row)">
                          删除
                        </el-button>
                      </template>
                    </el-table-column>
                  </el-table>
                </template>
                <el-empty v-else description="请先在左侧选择或新建安全组" />
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>

        <el-tab-pane label="弹性公网 IP（EIP）" name="eip">
          <div v-if="quota" class="quota-strip">
            <div class="quota-chip">
              <div class="quota-chip-top">
                <span>EIP 数量配额</span>
                <strong>{{ quota.usedEipCount }} / {{ quota.maxEipCount }} 个</strong>
              </div>
              <el-progress :percentage="eipQuotaPct" :stroke-width="7" :show-text="false" />
            </div>
          </div>

          <div class="toolbar">
            <div class="filter-group">
              <el-input
                v-model="eipQuery.keyword"
                placeholder="搜索公网 IP / Cloud ID"
                clearable
                style="width: 240px"
                @keyup.enter="handleEipSearch"
                @clear="handleEipSearch"
              />
              <el-select
                v-model="eipQuery.status"
                placeholder="全部状态"
                clearable
                style="width: 140px"
                @change="handleEipSearch"
              >
                <el-option label="未绑定 (UNBOUND)" value="UNBOUND" />
                <el-option label="已绑定 (BOUND)" value="BOUND" />
              </el-select>
              <el-button @click="handleEipSearch">查询</el-button>
            </div>
            <div class="action-group">
              <el-button :icon="Download" :loading="exportingEipCsv" @click="handleExportEipCsv">
                导出 CSV
              </el-button>
              <el-button :icon="Refresh" @click="handleEipQuotaChanged">刷新</el-button>
              <el-button type="primary" :icon="Plus" @click="eipAllocateVisible = true">
                申请 EIP
              </el-button>
            </div>
          </div>

          <el-table v-loading="eipsLoading" :data="eips" border stripe>
            <el-table-column label="公网 IP / Cloud ID" min-width="190">
              <template #default="{ row }">
                <div class="primary-text">{{ row.publicIp }}</div>
                <div class="sub-text">{{ row.cloudEipId }}</div>
              </template>
            </el-table-column>
            <el-table-column label="带宽 / 计费模式" width="160">
              <template #default="{ row }">
                {{ row.bandwidthMbps }} Mbps · {{ row.chargeMode }}
              </template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag :type="row.status === 'BOUND' ? 'success' : 'info'" size="small">
                  {{ row.status }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="绑定实例" min-width="190">
              <template #default="{ row }">
                <template v-if="row.boundEcsId">
                  <div class="primary-text">{{ row.boundEcsName || `ECS #${row.boundEcsId}` }}</div>
                  <div class="sub-text">私网 IP: {{ row.boundPrivateIp || '-' }}</div>
                </template>
                <span v-else class="sub-text">未绑定</span>
              </template>
            </el-table-column>
            <el-table-column v-if="authStore.isAdmin" label="所属用户" width="110" prop="ownerUsername" />
            <el-table-column label="创建时间" width="170" prop="createdAt" />
            <el-table-column label="操作" width="210" fixed="right">
              <template #default="{ row }">
                <el-button
                  size="small"
                  type="primary"
                  link
                  :disabled="row.status !== 'UNBOUND'"
                  @click="openBindDialog(row)"
                >
                  绑定 ECS
                </el-button>
                <el-button
                  size="small"
                  type="warning"
                  link
                  :disabled="row.status !== 'BOUND'"
                  @click="handleUnbindEip(row)"
                >
                  解绑
                </el-button>
                <el-button
                  size="small"
                  type="danger"
                  link
                  :disabled="row.status === 'BOUND'"
                  @click="handleReleaseEip(row)"
                >
                  释放
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination-wrap">
            <el-pagination
              v-model:current-page="eipQuery.page"
              v-model:page-size="eipQuery.size"
              layout="total, sizes, prev, pager, next"
              :total="eipTotal"
              :page-sizes="[10, 20, 50]"
              @current-change="loadEips"
              @size-change="handleEipSearch"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <VpcCreateDialog v-model="vpcCreateVisible" @created="loadVpcs(true)" />
    <SubnetCreateDialog v-model="subnetCreateVisible" :vpc="selectedVpc" @created="loadVpcs(true)" />
    <SgCreateDialog v-model="sgCreateVisible" :vpcs="vpcs" @created="loadSecurityGroups(true)" />
    <SgRuleCreateDialog
      v-model="sgRuleCreateVisible"
      :security-group="selectedSg"
      @created="loadSecurityGroups(true)"
    />
    <EipAllocateDialog v-model="eipAllocateVisible" :quota="quota" @allocated="handleEipQuotaChanged" />
    <EipBindDialog v-model="eipBindVisible" :eip="selectedEip" @bound="loadEips" />
    <DangerConfirmDialog
      v-model="releaseGuardVisible"
      resource-type="弹性公网 IP"
      :resource-name="releasingEip?.publicIp || ''"
      warning-text="释放弹性公网 IP 后该公网地址将被系统回收且无法找回。"
      confirm-button-text="确认释放"
      :loading="releaseLoading"
      @confirm="confirmReleaseEip"
    />
  </div>
</template>

<style scoped>
.network-console {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.quota-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 320px));
  gap: 14px;
  margin-bottom: 14px;
}
.quota-chip {
  padding: 8px 12px;
  border-radius: 6px;
  background: #fafafa;
  border: 1px solid #ebeef5;
}
.quota-chip-top {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  color: #606266;
  margin-bottom: 6px;
}
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.filter-group,
.action-group {
  display: flex;
  align-items: center;
  gap: 10px;
}
.split-card {
  margin-bottom: 12px;
}
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.primary-text {
  font-weight: 600;
  color: #303133;
}
.sub-text {
  font-size: 12px;
  color: #909399;
}
.pagination-wrap {
  margin-top: 14px;
  display: flex;
  justify-content: flex-end;
}
</style>
