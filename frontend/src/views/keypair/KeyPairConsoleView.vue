<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { CopyDocument, Download, Key, Plus, Refresh, Search, Upload } from '@element-plus/icons-vue'
import {
  createKeyPairApi,
  deleteKeyPairApi,
  fetchKeyPairsApi,
  importKeyPairApi,
  triggerPemDownload,
  type KeyPairCreateResult,
  type KeyPairItem
} from '@/api/keypair'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeStore } from '@/stores/runtime'
import DangerConfirmDialog from '@/components/DangerConfirmDialog.vue'
import PageBanner from '@/components/PageBanner.vue'

const authStore = useAuthStore()
const runtimeStore = useRuntimeStore()
const loading = ref(false)
const keypairs = ref<KeyPairItem[]>([])
const keyword = ref('')

// Create KeyPair Dialog
const createVisible = ref(false)
const createFormRef = ref<FormInstance>()
const createSubmitting = ref(false)
const createForm = reactive({ name: '' })
const createRules: FormRules = {
  name: [
    { required: true, message: '请输入密钥对名称', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_-]{2,48}$/, message: '仅支持 2-48 位字母、数字、下划线或连字符', trigger: 'blur' }
  ]
}

// One-time Private Key Modal
const privateKeyModalVisible = ref(false)
const createdResult = ref<KeyPairCreateResult | null>(null)

// Import Public Key Dialog
const importVisible = ref(false)
const importFormRef = ref<FormInstance>()
const importSubmitting = ref(false)
const importForm = reactive({ name: '', publicKey: '' })
const importRules: FormRules = {
  name: [
    { required: true, message: '请输入密钥对名称', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_-]{2,48}$/, message: '仅支持 2-48 位字母、数字、下划线或连字符', trigger: 'blur' }
  ],
  publicKey: [{ required: true, message: '请粘贴 OpenSSH 公钥内容', trigger: 'blur' }]
}

// Public Key Detail Modal
const pubKeyVisible = ref(false)
const viewingKeyPair = ref<KeyPairItem | null>(null)

// Danger Confirm Delete Dialog
const deleteDialogVisible = ref(false)
const deletingKeyPair = ref<KeyPairItem | null>(null)
const deleteLoading = ref(false)

async function loadKeyPairs() {
  loading.value = true
  try {
    keypairs.value = await fetchKeyPairsApi({
      keyword: keyword.value.trim() || undefined
    })
  } finally {
    loading.value = false
  }
}

function openCreateDialog() {
  createForm.name = ''
  createVisible.value = true
}

async function handleCreateSubmit() {
  const valid = await createFormRef.value?.validate().catch(() => false)
  if (!valid) return
  createSubmitting.value = true
  try {
    const res = await createKeyPairApi({ name: createForm.name.trim() })
    createdResult.value = res
    createVisible.value = false
    privateKeyModalVisible.value = true
    triggerPemDownload(res.privateKeyPem, res.downloadFilename)
    ElMessage.success(`密钥对 ${res.name} 创建成功，已自动触发私钥下载`)
    await loadKeyPairs()
  } finally {
    createSubmitting.value = false
  }
}

function openImportDialog() {
  importForm.name = ''
  importForm.publicKey = ''
  importVisible.value = true
}

async function handleImportSubmit() {
  const valid = await importFormRef.value?.validate().catch(() => false)
  if (!valid) return
  importSubmitting.value = true
  try {
    await importKeyPairApi({
      name: importForm.name.trim(),
      publicKey: importForm.publicKey.trim()
    })
    ElMessage.success('公钥导入成功')
    importVisible.value = false
    await loadKeyPairs()
  } finally {
    importSubmitting.value = false
  }
}

function openPublicKeyModal(row: KeyPairItem) {
  viewingKeyPair.value = row
  pubKeyVisible.value = true
}

function openDeleteGuard(row: KeyPairItem) {
  deletingKeyPair.value = row
  deleteDialogVisible.value = true
}

async function confirmDeleteKeyPair() {
  if (!deletingKeyPair.value) return
  deleteLoading.value = true
  try {
    await deleteKeyPairApi(deletingKeyPair.value.id)
    ElMessage.success(`密钥对 ${deletingKeyPair.value.name} 已删除`)
    deleteDialogVisible.value = false
    deletingKeyPair.value = null
    await loadKeyPairs()
  } finally {
    deleteLoading.value = false
  }
}

async function copyText(text: string, label: string) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`已复制${label}`)
  } catch {
    ElMessage.info(`请手动复制${label}`)
  }
}

function closePrivateKeyModal() {
  privateKeyModalVisible.value = false
  createdResult.value = null
}

onMounted(() => {
  void runtimeStore.refreshRuntime()
  void loadKeyPairs()
})
</script>

<template>
  <div class="keypair-console">
    <PageBanner
      title="SSH 密钥对管理 (KeyPair)"
      description="平台仅保管公钥与 SHA256 指纹；创建密钥对时生成的私钥仅展示并下载一次，支持一键挂载到 ECS"
      :icon="Key"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    >
      <template #extra>
        <el-button :icon="Upload" @click="openImportDialog">导入公钥</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreateDialog">创建密钥对</el-button>
      </template>
    </PageBanner>

    <el-card shadow="never">

      <div class="toolbar">
        <div class="filter-group">
          <el-input
            v-model="keyword"
            placeholder="搜索密钥对名称或 SHA256 指纹"
            clearable
            style="width: 280px"
            @keyup.enter="loadKeyPairs"
            @clear="loadKeyPairs"
          />
          <el-button type="primary" :icon="Search" @click="loadKeyPairs">查询</el-button>
        </div>
        <el-button :icon="Refresh" @click="loadKeyPairs">刷新</el-button>
      </div>

      <el-table v-loading="loading" :data="keypairs" border stripe>
        <el-table-column label="密钥对名称" min-width="170">
          <template #default="{ row }">
            <div class="name-cell">
              <el-icon color="#409eff"><Key /></el-icon>
              <span class="primary-text">{{ row.name }}</span>
            </div>
            <div class="sub-text">{{ row.cloudKeypairName }}</div>
          </template>
        </el-table-column>

        <el-table-column label="算法" width="100" align="center">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ row.algorithm }}</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="SHA256 指纹" min-width="290">
          <template #default="{ row }">
            <div class="fingerprint-cell">
              <code class="mono-text">{{ row.fingerprint }}</code>
              <el-button
                link
                size="small"
                type="primary"
                :icon="CopyDocument"
                @click="copyText(row.fingerprint, '指纹')"
              >
                复制
              </el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="关联活跃 ECS" width="120" align="center">
          <template #default="{ row }">
            <el-tag :type="row.boundEcsCount > 0 ? 'success' : 'info'" size="small">
              {{ row.boundEcsCount }} 台
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column v-if="authStore.isAdmin" prop="ownerUsername" label="所属用户" width="110" />

        <el-table-column prop="createdAt" label="创建时间" width="170" />

        <el-table-column label="操作" width="150" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openPublicKeyModal(row)">查看公钥</el-button>
            <el-button link type="danger" @click="openDeleteGuard(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- Create KeyPair Dialog -->
    <el-dialog v-model="createVisible" title="创建 SSH 密钥对 (RSA-2048)" width="440px" destroy-on-close>
      <el-form ref="createFormRef" :model="createForm" :rules="createRules" label-width="100px">
        <el-form-item label="密钥对名称" prop="name">
          <el-input
            v-model="createForm.name"
            placeholder="例如：ecs-lab-key"
            maxlength="48"
            @keyup.enter="handleCreateSubmit"
          />
        </el-form-item>
      </el-form>
      <el-alert
        title="系统将在本地安全生成 RSA-2048 密钥对并在云端注册公钥，私钥文件 (.pem) 仅提供一次下载。"
        type="info"
        show-icon
        :closable="false"
      />
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="createSubmitting" @click="handleCreateSubmit">
          生成并下载私钥
        </el-button>
      </template>
    </el-dialog>

    <!-- One-time Private Key Display Modal -->
    <el-dialog
      :model-value="privateKeyModalVisible"
      title="私钥仅展示这一次 — 请立即妥善保存"
      width="620px"
      :close-on-click-modal="false"
      @close="closePrivateKeyModal"
    >
      <el-alert
        title="安全提醒：平台数据库不会存储您的私钥！关闭此弹窗后将无法再次查看或下载该私钥文件。"
        type="warning"
        show-icon
        :closable="false"
        style="margin-bottom: 12px"
      />
      <template v-if="createdResult">
        <div class="pem-meta">
          <span>名称：<strong>{{ createdResult.name }}</strong></span>
          <span>指纹：<code class="mono-text">{{ createdResult.fingerprint }}</code></span>
        </div>
        <el-input
          :model-value="createdResult.privateKeyPem"
          type="textarea"
          :rows="10"
          readonly
          class="pem-textarea"
        />
      </template>
      <template #footer>
        <el-button
          v-if="createdResult"
          :icon="CopyDocument"
          @click="copyText(createdResult.privateKeyPem, '私钥 PEM')"
        >
          复制私钥
        </el-button>
        <el-button
          v-if="createdResult"
          type="primary"
          plain
          :icon="Download"
          @click="triggerPemDownload(createdResult.privateKeyPem, createdResult.downloadFilename)"
        >
          重新下载 {{ createdResult.downloadFilename }}
        </el-button>
        <el-button type="primary" @click="closePrivateKeyModal">我已保存并关闭</el-button>
      </template>
    </el-dialog>

    <!-- Import Public Key Dialog -->
    <el-dialog v-model="importVisible" title="导入已有 SSH 公钥" width="540px" destroy-on-close>
      <el-form ref="importFormRef" :model="importForm" :rules="importRules" label-width="100px">
        <el-form-item label="密钥对名称" prop="name">
          <el-input v-model="importForm.name" placeholder="例如：my-laptop-ed25519" maxlength="48" />
        </el-form-item>
        <el-form-item label="OpenSSH 公钥" prop="publicKey">
          <el-input
            v-model="importForm.publicKey"
            type="textarea"
            :rows="5"
            placeholder="请粘贴单行 OpenSSH 公钥，支持 ssh-rsa / ssh-ed25519 / ecdsa-sha2-nistp*"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="importVisible = false">取消</el-button>
        <el-button type="primary" :loading="importSubmitting" @click="handleImportSubmit">
          校验并导入
        </el-button>
      </template>
    </el-dialog>

    <!-- View Public Key Dialog -->
    <el-dialog v-model="pubKeyVisible" :title="`公钥详情 - ${viewingKeyPair?.name || ''}`" width="580px">
      <template v-if="viewingKeyPair">
        <div class="pem-meta">
          <span>算法：{{ viewingKeyPair.algorithm }}</span>
          <span>指纹：<code class="mono-text">{{ viewingKeyPair.fingerprint }}</code></span>
        </div>
        <el-input :model-value="viewingKeyPair.publicKey" type="textarea" :rows="5" readonly class="pem-textarea" />
      </template>
      <template #footer>
        <el-button
          v-if="viewingKeyPair"
          type="primary"
          plain
          :icon="CopyDocument"
          @click="copyText(viewingKeyPair.publicKey, '公钥')"
        >
          复制公钥
        </el-button>
        <el-button @click="pubKeyVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- Danger Confirm Delete -->
    <DangerConfirmDialog
      v-model="deleteDialogVisible"
      resource-type="SSH 密钥对"
      :resource-name="deletingKeyPair?.name || ''"
      warning-text="删除密钥对后不会中断已运行云主机的现有状态，但无法再用于新实例创建或重新关联。"
      :loading="deleteLoading"
      @confirm="confirmDeleteKeyPair"
    />
  </div>
</template>

<style scoped>
.keypair-console {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.header-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
  margin-right: 12px;
}

.page-sub {
  font-size: 12px;
  color: #909399;
}

.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 14px;
}

.filter-group,
.action-group {
  display: flex;
  align-items: center;
  gap: 10px;
}

.name-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.primary-text {
  font-weight: 600;
  color: #303133;
}

.sub-text {
  font-size: 12px;
  color: #909399;
}

.fingerprint-cell {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.mono-text {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  color: #303133;
  word-break: break-all;
}

.pem-meta {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 13px;
  color: #606266;
}

.pem-textarea :deep(textarea) {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}
</style>
