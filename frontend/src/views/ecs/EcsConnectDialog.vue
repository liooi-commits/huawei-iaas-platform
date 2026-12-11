<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  CircleCheckFilled,
  CircleCloseFilled,
  CopyDocument,
  Connection,
  Monitor
} from '@element-plus/icons-vue'
import {
  fetchEcsConnectGuideApi,
  openEcsRemoteConsoleApi,
  type EcsConnectGuide,
  type EcsRemoteConsoleResult
} from '@/api/ecs'

const props = defineProps<{
  modelValue: boolean
  ecsId: number | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void
}>()

const router = useRouter()
const loading = ref(false)
const guide = ref<EcsConnectGuide | null>(null)
const vncLoading = ref(false)
const vncResult = ref<EcsRemoteConsoleResult | null>(null)

const isRunning = computed(() => guide.value?.status === 'RUNNING')
const isLiveVncUrl = computed(() => {
  const url = vncResult.value?.url || ''
  return url.startsWith('http://') || url.startsWith('https://')
})

async function loadGuide() {
  if (!props.ecsId) return
  loading.value = true
  try {
    guide.value = await fetchEcsConnectGuideApi(props.ecsId)
  } finally {
    loading.value = false
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open && props.ecsId) {
      vncResult.value = null
      void loadGuide()
    }
  }
)

function closeDialog() {
  emit('update:modelValue', false)
}

function handleFix(routePath: string) {
  closeDialog()
  void router.push(routePath)
}

async function copyText(text: string, label: string) {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`已复制${label}`)
  } catch {
    ElMessage.info(`请手动复制${label}`)
  }
}

async function handleOpenWebVnc() {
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
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="`远程连接向导（Web VNC & SSH） - ${guide?.instanceName || ''}`"
    width="650px"
    destroy-on-close
    @close="closeDialog"
  >
    <div v-loading="loading" class="connect-body">
      <template v-if="guide">
        <!-- Web VNC Remote Console Bar -->
        <div class="vnc-launcher-bar">
          <div class="vnc-launcher-copy">
            <div class="vnc-launcher-title">浏览器免密 Web VNC 控制台 (noVNC)</div>
            <div class="vnc-launcher-desc">
              当 SSH 无法直连或需要排查系统启动过程时，可直接通过浏览器接入实例远程桌面。
            </div>
          </div>
          <el-tooltip
            :disabled="isRunning"
            content="仅运行中（RUNNING）实例支持 Web VNC"
            placement="top"
          >
            <span>
              <el-button
                class="vnc-slate-pill"
                :icon="Monitor"
                :loading="vncLoading"
                :disabled="!isRunning"
                @click="handleOpenWebVnc"
              >
                打开 Web VNC 控制台
              </el-button>
            </span>
          </el-tooltip>
        </div>

        <!-- Inline Live / Mock VNC Result Card -->
        <div v-if="vncResult" class="vnc-result-card" :class="{ 'is-live': isLiveVncUrl }">
          <div class="vnc-result-head">
            <span class="vnc-result-title">
              {{ isLiveVncUrl ? '华为云 noVNC 会话已就绪' : 'Web VNC 演示会话卡片（Mock 沙箱）' }}
            </span>
            <el-tag size="small" :type="isLiveVncUrl ? 'success' : 'warning'">
              {{ vncResult.protocol }} / {{ vncResult.type }}
            </el-tag>
          </div>
          <div class="vnc-meta-grid">
            <div><span class="meta-k">云端实例 ID：</span><span class="kd-num">{{ vncResult.cloudInstanceId }}</span></div>
            <div><span class="meta-k">运行模式：</span><span>{{ vncResult.cloudMode }}</span></div>
          </div>
          <div class="vnc-url-box">
            <code class="vnc-url-text">{{ vncResult.url }}</code>
            <el-button size="small" :icon="CopyDocument" @click="copyText(vncResult.url, 'Web VNC 地址')">
              复制地址
            </el-button>
          </div>
          <div v-if="vncResult.interactiveNotice" class="vnc-notice">{{ vncResult.interactiveNotice }}</div>
          <div v-if="vncResult.expiresHint" class="vnc-hint">{{ vncResult.expiresHint }}</div>
        </div>

        <el-alert
          style="margin-top: 14px"
          :title="
            guide.ready
              ? '已满足 SSH 公网连接全部前置条件，可直接复制下方命令登录。'
              : '存在前置检查未通过项，请按下方诊断提示处理后再发起 SSH 连接。'
          "
          :type="guide.ready ? 'success' : 'warning'"
          show-icon
          :closable="false"
        />

        <el-descriptions :column="2" border size="small" style="margin-top: 14px">
          <el-descriptions-item label="实例状态">{{ guide.status }}</el-descriptions-item>
          <el-descriptions-item label="登录认证">
            <el-tag size="small" :type="guide.authType === 'KEYPAIR' ? 'success' : 'info'">
              {{ guide.authType === 'KEYPAIR' ? `SSH 密钥 (${guide.keypairName || '-'})` : '登录密码' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="私网 IP">{{ guide.privateIp || '-' }}</el-descriptions-item>
          <el-descriptions-item label="公网 EIP">{{ guide.publicIp || '未绑定' }}</el-descriptions-item>
          <el-descriptions-item label="登录用户">{{ guide.username }}</el-descriptions-item>
          <el-descriptions-item label="SSH 端口">TCP / {{ guide.sshPort }}</el-descriptions-item>
        </el-descriptions>

        <div class="checks-title">连接前环境自检（3 项）</div>
        <div class="check-list">
          <div
            v-for="item in guide.checks"
            :key="item.code"
            class="check-item"
            :class="{ 'check-fail': !item.passed }"
          >
            <div class="check-left">
              <el-icon :size="18" :color="item.passed ? '#55bc8a' : '#ca2621'">
                <CircleCheckFilled v-if="item.passed" />
                <CircleCloseFilled v-else />
              </el-icon>
              <div>
                <div class="check-label">{{ item.label }}</div>
                <div class="check-msg">{{ item.message }}</div>
              </div>
            </div>
            <el-button
              v-if="!item.passed && item.fixRoute"
              size="small"
              type="primary"
              plain
              @click="handleFix(item.fixRoute)"
            >
              前往处理
            </el-button>
          </div>
        </div>

        <div class="checks-title">SSH 连接命令</div>
        <div class="cmd-box">
          <code class="cmd-text">{{ guide.sshCommand }}</code>
          <el-button size="small" type="primary" :icon="CopyDocument" @click="copyText(guide.sshCommand, 'SSH 连接命令')">
            复制命令
          </el-button>
        </div>

        <div class="tip-box">
          <el-icon><Connection /></el-icon>
          <span>
            Windows PowerShell 若无 <code>chmod</code>，请直接执行
            <code>ssh -i .\{{ guide.keypairName || 'my-key' }}.pem root@{{ guide.publicIp || 'EIP' }}</code>
            （如提示权限过宽，可在文件属性安全设置中仅保留当前用户读取权限）。
          </span>
        </div>
      </template>
    </div>

    <template #footer>
      <el-button @click="loadGuide">重新检测</el-button>
      <el-button type="primary" @click="closeDialog">关闭</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.connect-body {
  min-height: 220px;
}

.vnc-launcher-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 12px 14px;
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.vnc-launcher-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.vnc-launcher-desc {
  margin-top: 3px;
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
}

.vnc-slate-pill {
  background: var(--kd-slate-900, #242e42);
  border-color: var(--kd-slate-900, #242e42);
  color: #ffffff;
  border-radius: 999px;
  font-weight: 600;
}

.vnc-slate-pill:hover:not(:disabled) {
  background: var(--kd-slate-700, #36435c);
  border-color: var(--kd-slate-700, #36435c);
  color: #ffffff;
}

.vnc-slate-pill.is-disabled {
  opacity: 0.55;
}

.vnc-result-card {
  margin-top: 12px;
  padding: 12px 14px;
  border-radius: 4px;
  background: #f9fbfd;
  border: 1px solid #d5dee7;
}

.vnc-result-card.is-live {
  background: var(--kd-green-soft, #e8f7ef);
  border-color: #bce8d2;
}

.vnc-result-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}

.vnc-result-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.vnc-meta-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 12px;
  color: var(--kd-text-secondary, #5f708a);
  margin-bottom: 8px;
}

.meta-k {
  color: var(--kd-text-muted, #79879c);
}

.vnc-url-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 10px;
  background: #242e42;
  color: #e2e8f0;
  border-radius: 4px;
}

.vnc-url-text {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  word-break: break-all;
}

.vnc-notice {
  margin-top: 8px;
  font-size: 12px;
  color: var(--kd-slate-900, #242e42);
}

.vnc-hint {
  margin-top: 3px;
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.checks-title {
  margin: 16px 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: #303133;
}

.check-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.check-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 4px;
  background: #f5f7fa;
  border: 1px solid #e4e7ed;
}

.check-item.check-fail {
  background: #fff8f0;
  border-color: #fde2c4;
}

.check-left {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}

.check-label {
  font-size: 13px;
  font-weight: 600;
  color: #303133;
}

.check-msg {
  margin-top: 2px;
  font-size: 12px;
  color: #606266;
}

.cmd-box {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 4px;
  background: #242e42;
  color: #e2e8f0;
}

.cmd-text {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  word-break: break-all;
}

.tip-box {
  margin-top: 10px;
  display: flex;
  align-items: flex-start;
  gap: 6px;
  font-size: 12px;
  color: #606266;
  line-height: 1.5;
}
</style>
