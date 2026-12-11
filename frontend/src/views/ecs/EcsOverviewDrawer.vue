<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { CopyDocument, Loading, Monitor, Refresh } from '@element-plus/icons-vue'
import {
  fetchEcsOverviewApi,
  openEcsRemoteConsoleApi,
  syncEcsStatusApi,
  type EcsInstance,
  type EcsOverview,
  type EcsRemoteConsoleResult
} from '@/api/ecs'
import { ecsStatusLabel, ecsStatusTagType, isEcsSpinningStatus } from './ecsHelpers'

const props = defineProps<{
  modelValue: boolean
  ecsId: number | null
  refreshKey?: number
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'synced'): void
  (e: 'openConnectGuide', instance: EcsInstance): void
  (e: 'openResize', instance: EcsInstance): void
  (e: 'openOsDialog', instance: EcsInstance): void
  (e: 'openResetPassword', instance: EcsInstance): void
  (e: 'openCreateImage', instance: EcsInstance): void
  (e: 'reboot', instance: EcsInstance, rebootType: 'SOFT' | 'HARD'): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val)
})

const activeTab = ref('overview')
const loading = ref(false)
const syncing = ref(false)
const vncLoading = ref(false)
const vncResult = ref<EcsRemoteConsoleResult | null>(null)
const overview = ref<EcsOverview | null>(null)

const isRunning = computed(() => overview.value?.instance?.status === 'RUNNING')
const isStopped = computed(() => overview.value?.instance?.status === 'STOPPED')
const isLiveVncUrl = computed(() => {
  const url = vncResult.value?.url || ''
  return url.startsWith('http://') || url.startsWith('https://')
})

const loadOverview = async () => {
  if (!props.ecsId) return
  loading.value = true
  try {
    overview.value = await fetchEcsOverviewApi(props.ecsId)
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.modelValue, props.ecsId],
  ([open, id]) => {
    if (open && id) {
      activeTab.value = 'overview'
      vncResult.value = null
      void loadOverview()
    }
  },
  { immediate: true }
)

watch(
  () => props.refreshKey,
  () => {
    if (props.modelValue && props.ecsId) {
      void loadOverview()
    }
  }
)

const handleSyncStatus = async () => {
  if (!props.ecsId) return
  syncing.value = true
  try {
    const res = await syncEcsStatusApi(props.ecsId)
    if (res.drifted) {
      ElMessage.warning(`检测到云端状态漂移：${res.previousStatus} -> ${res.currentStatus}（${res.message}）`)
    } else {
      ElMessage.success(`云端状态一致：${res.currentStatus}（${res.message}）`)
    }
    await loadOverview()
    emit('synced')
  } finally {
    syncing.value = false
  }
}

const handleOpenWebVnc = async () => {
  if (!props.ecsId || !isRunning.value) return
  vncLoading.value = true
  try {
    const res = await openEcsRemoteConsoleApi(props.ecsId)
    vncResult.value = res
    if (res.url && (res.url.startsWith('http://') || res.url.startsWith('https://'))) {
      window.open(res.url, '_blank', 'noopener,noreferrer')
      ElMessage.success('已获取华为云 Web VNC 控制台地址并在新标签页打开')
    } else {
      ElMessage.info('已生成 Mock Web VNC 演示会话信息')
    }
  } finally {
    vncLoading.value = false
  }
}

const copyText = async (text?: string, label = '内容') => {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`${label}已复制`)
  } catch {
    ElMessage.warning('剪贴板写入受限，请手动复制')
  }
}

const riskTagType = (risk?: string) => {
  if (risk === 'HIGH') return 'danger'
  if (risk === 'MEDIUM') return 'warning'
  return 'success'
}

const statusTagType = (status?: string) => ecsStatusTagType(status)

const severityTagType = (severity?: string) => {
  if (severity === 'CRITICAL') return 'danger'
  if (severity === 'WARNING') return 'warning'
  return 'info'
}
</script>

<template>
  <el-drawer
    v-model="visible"
    size="740px"
    destroy-on-close
  >
    <template #header>
      <div class="drawer-header">
        <div class="header-title">
          <span class="title-main">ECS 实例全景视图</span>
          <el-tag v-if="overview?.instance" :type="statusTagType(overview.instance.status)" size="small">
            <el-icon v-if="isEcsSpinningStatus(overview.instance.status)" class="is-loading" style="margin-right: 3px">
              <Loading />
            </el-icon>
            {{ ecsStatusLabel(overview.instance.status) }}
          </el-tag>
          <span v-if="overview?.instance" class="title-sub">{{ overview.instance.instanceName }}</span>
        </div>
        <div class="header-actions">
          <el-tooltip
            :disabled="isRunning"
            content="仅运行中（RUNNING）实例支持 Web VNC"
            placement="bottom"
          >
            <span>
              <el-button
                size="small"
                class="vnc-slate-pill"
                :icon="Monitor"
                :loading="vncLoading"
                :disabled="!isRunning"
                @click="handleOpenWebVnc"
              >
                Web VNC
              </el-button>
            </span>
          </el-tooltip>
          <el-button
            size="small"
            type="primary"
            plain
            :icon="Refresh"
            :loading="syncing"
            @click="handleSyncStatus"
          >
            同步云端状态
          </el-button>
        </div>
      </div>
    </template>

    <div v-loading="loading" class="drawer-body">
      <div v-if="vncResult" class="vnc-session-card" :class="{ 'is-live': isLiveVncUrl }">
        <div class="vnc-head">
          <span class="vnc-title">
            {{ isLiveVncUrl ? '华为云 noVNC 会话已就绪' : 'Web VNC 演示会话（Mock 沙箱）' }}
          </span>
          <el-tag size="small" :type="isLiveVncUrl ? 'success' : 'warning'">
            {{ vncResult.protocol }} / {{ vncResult.type }}
          </el-tag>
        </div>
        <div class="vnc-url-row">
          <code>{{ vncResult.url }}</code>
          <el-button size="small" :icon="CopyDocument" @click="copyText(vncResult.url, 'Web VNC 地址')">复制</el-button>
        </div>
        <div v-if="vncResult.interactiveNotice" class="vnc-note">{{ vncResult.interactiveNotice }}</div>
        <div v-if="vncResult.expiresHint" class="vnc-hint">{{ vncResult.expiresHint }}</div>
      </div>

      <template v-if="overview">
        <div class="lifecycle-toolbar">
          <span class="toolbar-label">生命周期维护</span>
          <div class="toolbar-btns">
            <el-tooltip :disabled="isRunning" content="仅运行中实例支持重启" placement="top">
              <span>
                <el-button
                  size="small"
                  :disabled="!isRunning"
                  @click="emit('reboot', overview.instance, 'SOFT')"
                >
                  软重启
                </el-button>
              </span>
            </el-tooltip>
            <el-tooltip :disabled="isRunning" content="仅运行中实例支持重启" placement="top">
              <span>
                <el-button
                  size="small"
                  type="warning"
                  plain
                  :disabled="!isRunning"
                  @click="emit('reboot', overview.instance, 'HARD')"
                >
                  硬重启
                </el-button>
              </span>
            </el-tooltip>
            <el-tooltip :disabled="isStopped" content="请先关机后再变更规格" placement="top">
              <span>
                <el-button
                  size="small"
                  type="primary"
                  plain
                  :disabled="!isStopped"
                  @click="emit('openResize', overview.instance)"
                >
                  弹性变配
                </el-button>
              </span>
            </el-tooltip>
            <el-tooltip :disabled="isStopped" content="请先关机后再重装或切换系统" placement="top">
              <span>
                <el-button
                  size="small"
                  type="danger"
                  plain
                  :disabled="!isStopped"
                  @click="emit('openOsDialog', overview.instance)"
                >
                  重装 / 切换系统
                </el-button>
              </span>
            </el-tooltip>
            <el-tooltip :disabled="isStopped" content="请先关机后再重置密码" placement="top">
              <span>
                <el-button
                  size="small"
                  :disabled="!isStopped"
                  @click="emit('openResetPassword', overview.instance)"
                >
                  重置密码
                </el-button>
              </span>
            </el-tooltip>
            <el-tooltip :disabled="isStopped" content="请先关机后再制作私有镜像" placement="top">
              <span>
                <el-button
                  size="small"
                  :disabled="!isStopped"
                  @click="emit('openCreateImage', overview.instance)"
                >
                  制作私有镜像
                </el-button>
              </span>
            </el-tooltip>
          </div>
        </div>

        <el-tabs v-model="activeTab">
          <el-tab-pane label="概览与网络" name="overview">
            <el-descriptions title="计算与治理信息" :column="2" border size="small">
              <el-descriptions-item label="Cloud ID">{{ overview.instance.cloudInstanceId }}</el-descriptions-item>
              <el-descriptions-item label="规格 / 资源">
                {{ overview.instance.flavorId }}（{{ overview.instance.vcpu }}C / {{ overview.instance.memoryGb }}G）
              </el-descriptions-item>
              <el-descriptions-item label="系统盘">
                {{ overview.instance.systemDiskGb || 40 }} GiB · {{ overview.instance.systemDiskType || 'GPSSD' }}
              </el-descriptions-item>
              <el-descriptions-item label="认证方式">
                {{ overview.instance.authType === 'KEYPAIR' ? `密钥对 (${overview.instance.keypairName || '-'})` : '密码登录' }}
              </el-descriptions-item>
              <el-descriptions-item label="删除保护">
                <el-tag size="small" :type="overview.instance.deletionProtection ? 'warning' : 'info'">
                  {{ overview.instance.deletionProtection ? '已开启保护' : '未开启' }}
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="租约过期">
                {{ overview.instance.leaseExpireAt ? `${overview.instance.leaseExpireAt} (${overview.instance.leaseAction || 'STOP'})` : '永久有效' }}
              </el-descriptions-item>
              <el-descriptions-item label="私网 / 公网 IP" :span="2">
                私网 {{ overview.instance.privateIp || '-' }} · 公网 {{ overview.instance.publicIp || '未绑定' }}
              </el-descriptions-item>
              <el-descriptions-item label="实例标签" :span="2">
                <template v-if="overview.instance.tags && Object.keys(overview.instance.tags).length > 0">
                  <el-tag
                    v-for="(val, key) in overview.instance.tags"
                    :key="key"
                    size="small"
                    class="tag-pill"
                  >
                    {{ key }}={{ val }}
                  </el-tag>
                </template>
                <span v-else class="muted-text">暂无标签</span>
              </el-descriptions-item>
            </el-descriptions>

            <div class="section-block">
              <div class="section-title">所属网络与安全组</div>
              <el-descriptions :column="2" border size="small">
                <el-descriptions-item label="所属 VPC">
                  {{ overview.vpc ? `${overview.vpc.vpcName} (${overview.vpc.cidrBlock})` : '未绑定 / 默认域' }}
                </el-descriptions-item>
                <el-descriptions-item label="所属子网">
                  {{ overview.subnet ? `${overview.subnet.subnetName} (${overview.subnet.cidrBlock})` : '未绑定' }}
                </el-descriptions-item>
                <el-descriptions-item label="安全组" :span="2">
                  <template v-if="overview.securityGroup">
                    {{ overview.securityGroup.sgName }}（共 {{ overview.securityGroup.ruleCount }} 条规则
                    <span v-if="(overview.securityGroup.highRiskRuleCount || 0) > 0" class="danger-text">
                      ，含 {{ overview.securityGroup.highRiskRuleCount }} 条高危规则
                    </span>
                    ）
                  </template>
                  <span v-else>未绑定安全组</span>
                </el-descriptions-item>
              </el-descriptions>

              <el-table
                v-if="overview.securityGroupRules?.length"
                :data="overview.securityGroupRules"
                size="small"
                border
                class="sub-table"
              >
                <el-table-column label="方向" width="82" prop="direction" />
                <el-table-column label="协议/端口" width="110">
                  <template #default="{ row }">{{ row.protocol }} / {{ row.portRange }}</template>
                </el-table-column>
                <el-table-column label="远端 CIDR" min-width="120" prop="remoteCidr" />
                <el-table-column label="动作" width="70" prop="action" />
                <el-table-column label="风险评估" min-width="160">
                  <template #default="{ row }">
                    <el-tooltip :content="row.riskMessage || '安全配置合规'" placement="top">
                      <el-tag :type="riskTagType(row.riskLevel)" size="small">
                        {{ row.riskLevel || 'LOW' }}
                      </el-tag>
                    </el-tooltip>
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </el-tab-pane>

          <el-tab-pane label="存储与连接" name="storage">
            <div class="section-title">弹性公网 IP (EIP)</div>
            <el-descriptions v-if="overview.boundEip" :column="3" border size="small" class="mb-14">
              <el-descriptions-item label="公网 IP">{{ overview.boundEip.publicIp }}</el-descriptions-item>
              <el-descriptions-item label="带宽">{{ overview.boundEip.bandwidthMbps }} Mbps</el-descriptions-item>
              <el-descriptions-item label="计费模式">{{ overview.boundEip.chargeMode }}</el-descriptions-item>
            </el-descriptions>
            <el-empty v-else description="当前未绑定弹性公网 IP" :image-size="56" />

            <div class="section-title">已挂载 EVS 云硬盘 ({{ overview.attachedVolumes?.length || 0 }})</div>
            <el-table :data="overview.attachedVolumes || []" size="small" border class="mb-14">
              <el-table-column label="磁盘名称" prop="volumeName" min-width="130" />
              <el-table-column label="类型" prop="volumeType" width="90" />
              <el-table-column label="容量" width="90">
                <template #default="{ row }">{{ row.sizeGb }} GiB</template>
              </el-table-column>
              <el-table-column label="挂载点" prop="deviceName" width="110" />
              <el-table-column label="状态" prop="status" width="90" />
            </el-table>

            <div class="section-title">SSH 连接预检</div>
            <div class="ssh-box">
              <div class="ssh-cmd-row">
                <code>{{ overview.connectGuide.sshCommand }}</code>
                <el-button size="small" :icon="CopyDocument" @click="copyText(overview.connectGuide.sshCommand, 'SSH 登录命令')">复制</el-button>
              </div>
              <div class="ssh-checks">
                <el-tag
                  v-for="chk in overview.connectGuide.checks"
                  :key="chk.code"
                  :type="chk.passed ? 'success' : 'warning'"
                  size="small"
                >
                  {{ chk.label }}：{{ chk.passed ? '通过' : '未就绪' }}
                </el-tag>
              </div>
              <div class="ssh-footer">
                <el-button
                  size="small"
                  type="primary"
                  plain
                  @click="emit('openConnectGuide', overview.instance)"
                >
                  打开完整远程连接向导
                </el-button>
              </div>
            </div>
          </el-tab-pane>

          <el-tab-pane label="监控与告警" name="monitor">
            <div class="section-title">最近告警记录</div>
            <el-table :data="overview.recentAlerts || []" size="small" border>
              <el-table-column label="告警规则" prop="ruleName" min-width="120" />
              <el-table-column label="指标" prop="metricName" min-width="110" />
              <el-table-column label="级别" width="90">
                <template #default="{ row }">
                  <el-tag :type="severityTagType(row.severity)" size="small">{{ row.severity }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="触发值 / 阈值" width="120">
                <template #default="{ row }">{{ row.triggeredValue }} / {{ row.threshold }}</template>
              </el-table-column>
              <el-table-column label="时间" prop="triggeredAt" min-width="140" />
            </el-table>
          </el-tab-pane>

          <el-tab-pane label="操作审计" name="audit">
            <div class="section-title">最近关联审计日志</div>
            <el-table :data="overview.recentAuditLogs || []" size="small" border>
              <el-table-column label="动作" prop="action" min-width="110" />
              <el-table-column label="请求" min-width="170">
                <template #default="{ row }">{{ row.requestMethod }} {{ row.requestUri }}</template>
              </el-table-column>
              <el-table-column label="结果" width="85">
                <template #default="{ row }">
                  <el-tag :type="row.status === 'SUCCESS' ? 'success' : 'danger'" size="small">
                    {{ row.status }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="耗时" width="75">
                <template #default="{ row }">{{ row.costMs }}ms</template>
              </el-table-column>
              <el-table-column label="时间" prop="createdAt" min-width="140" />
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </template>
    </div>
  </el-drawer>
</template>

<style scoped>
.drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding-right: 12px;
  gap: 8px;
}

.header-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.vnc-slate-pill {
  background: var(--kd-slate-900, #242e42);
  border-color: var(--kd-slate-900, #242e42);
  color: #ffffff;
  border-radius: 999px;
}

.vnc-slate-pill.is-disabled {
  opacity: 0.55;
}

.vnc-session-card {
  margin-bottom: 14px;
  padding: 12px 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.vnc-session-card.is-live {
  background: var(--kd-green-soft, #e8f7ef);
  border-color: #bce8d2;
}

.vnc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.vnc-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.vnc-url-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  background: #242e42;
  color: #e2e8f0;
  border-radius: 4px;
  font-size: 12px;
}

.vnc-url-row code {
  word-break: break-all;
}

.vnc-note {
  margin-top: 6px;
  font-size: 12px;
  color: var(--kd-slate-900, #242e42);
}

.vnc-hint {
  margin-top: 2px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.title-main {
  font-size: 16px;
  font-weight: 600;
  color: #1e293b;
}

.title-sub {
  font-size: 13px;
  color: #64748b;
}

.drawer-body {
  min-height: 240px;
}

.section-block {
  margin-top: 16px;
}

.section-title {
  font-size: 13px;
  font-weight: 600;
  color: #334155;
  margin-bottom: 8px;
}

.sub-table {
  margin-top: 10px;
}

.tag-pill {
  margin-right: 6px;
  margin-bottom: 4px;
}

.muted-text {
  color: #94a3b8;
  font-size: 12px;
}

.danger-text {
  color: #dc2626;
  font-weight: 600;
}

.mb-14 {
  margin-bottom: 14px;
}

.ssh-box {
  padding: 12px;
  border-radius: 8px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
}

.ssh-cmd-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 10px;
  background: #0f172a;
  color: #e2e8f0;
  border-radius: 6px;
  font-size: 12px;
  margin-bottom: 10px;
  overflow-x: auto;
}

.ssh-checks {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 10px;
}

.ssh-footer {
  display: flex;
  justify-content: flex-end;
}

.lifecycle-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 10px 12px;
  margin-bottom: 12px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.toolbar-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--kd-text-secondary, #5f708a);
}

.toolbar-btns {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
</style>
