<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Plus, User } from '@element-plus/icons-vue'
import {
  createUserApi,
  fetchRolesApi,
  fetchUsersApi,
  resetPasswordApi,
  updateUserApi,
  type SysRole,
  type UserItem
} from '@/api/user'
import { useAuthStore } from '@/stores/auth'
import PageBanner from '@/components/PageBanner.vue'

const authStore = useAuthStore()
const loading = ref(false)
const records = ref<UserItem[]>([])
const total = ref(0)
const roles = ref<SysRole[]>([])

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  keyword: '',
  roleCode: '',
  status: '' as number | ''
})

const dialogVisible = ref(false)
const isEdit = ref(false)
const editingId = ref<number | null>(null)
const formRef = ref<FormInstance>()
const form = reactive({
  username: '',
  password: '',
  nickname: '',
  email: '',
  roleId: 2,
  status: 1
})

const resetVisible = ref(false)
const resetTarget = ref<UserItem | null>(null)
const resetFormRef = ref<FormInstance>()
const resetForm = reactive({ newPassword: '' })

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, min: 6, message: '密码至少6位', trigger: 'blur' }],
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }],
  roleId: [{ required: true, message: '请选择角色', trigger: 'change' }]
}

const resetRules: FormRules = {
  newPassword: [{ required: true, min: 6, message: '新密码至少6位', trigger: 'blur' }]
}

async function loadData() {
  loading.value = true
  try {
    const res = await fetchUsersApi({
      pageNum: query.pageNum,
      pageSize: query.pageSize,
      keyword: query.keyword || undefined,
      roleCode: query.roleCode || undefined,
      status: query.status === '' ? undefined : query.status
    })
    records.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

async function loadRoles() {
  roles.value = await fetchRolesApi()
}

function handleSearch() {
  query.pageNum = 1
  loadData()
}

function handleResetQuery() {
  query.keyword = ''
  query.roleCode = ''
  query.status = ''
  query.pageNum = 1
  loadData()
}

function openCreate() {
  isEdit.value = false
  editingId.value = null
  form.username = ''
  form.password = ''
  form.nickname = ''
  form.email = ''
  form.roleId = roles.value.find((r) => r.roleCode === 'USER')?.id ?? 2
  form.status = 1
  dialogVisible.value = true
}

function openEdit(row: UserItem) {
  isEdit.value = true
  editingId.value = row.id
  form.username = row.username
  form.password = ''
  form.nickname = row.nickname
  form.email = row.email || ''
  form.roleId = row.roleId
  form.status = row.status
  dialogVisible.value = true
}

async function handleSubmit() {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  if (isEdit.value && editingId.value !== null) {
    await updateUserApi(editingId.value, {
      nickname: form.nickname,
      email: form.email || undefined,
      roleId: form.roleId,
      status: form.status
    })
    ElMessage.success('用户已更新')
  } else {
    await createUserApi({
      username: form.username,
      password: form.password,
      nickname: form.nickname,
      email: form.email || undefined,
      roleId: form.roleId,
      status: form.status
    })
    ElMessage.success('用户创建成功，已初始化默认配额')
  }
  dialogVisible.value = false
  await loadData()
}

async function handleStatusToggle(row: UserItem, nextStatus: number) {
  try {
    await updateUserApi(row.id, {
      nickname: row.nickname,
      email: row.email || undefined,
      roleId: row.roleId,
      status: nextStatus
    })
    ElMessage.success(nextStatus === 1 ? '已启用' : '已禁用')
  } catch {
    await loadData()
  }
}

function openResetPwd(row: UserItem) {
  resetTarget.value = row
  resetForm.newPassword = ''
  resetVisible.value = true
}

async function handleResetPwdSubmit() {
  if (!resetFormRef.value || !resetTarget.value) return
  const valid = await resetFormRef.value.validate().catch(() => false)
  if (!valid) return
  await resetPasswordApi(resetTarget.value.id, resetForm.newPassword)
  ElMessage.success('密码重置成功')
  resetVisible.value = false
}

onMounted(async () => {
  await Promise.all([loadRoles(), loadData()])
})
</script>

<template>
  <PageBanner
    title="用户管理 (RBAC)"
    description="管理系统登录账号、管理员与标准成员角色权限、账户启停与密码重置"
    :icon="User"
  >
    <template #extra>
      <el-button type="primary" :icon="Plus" @click="openCreate">新增用户</el-button>
    </template>
  </PageBanner>

  <el-card shadow="never">

    <el-form :inline="true" :model="query" class="filter-bar">
      <el-form-item label="关键词">
        <el-input v-model="query.keyword" placeholder="用户名/昵称/邮箱" clearable @keyup.enter="handleSearch" />
      </el-form-item>
      <el-form-item label="角色">
        <el-select v-model="query.roleCode" placeholder="全部角色" clearable style="width: 140px">
          <el-option label="管理员 (ADMIN)" value="ADMIN" />
          <el-option label="普通用户 (USER)" value="USER" />
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 120px">
          <el-option label="启用" :value="1" />
          <el-option label="禁用" :value="0" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleSearch">查询</el-button>
        <el-button @click="handleResetQuery">重置</el-button>
      </el-form-item>
    </el-form>

    <el-table v-loading="loading" :data="records" border stripe>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="username" label="用户名" min-width="120" />
      <el-table-column prop="nickname" label="昵称" min-width="120" />
      <el-table-column prop="email" label="邮箱" min-width="160" />
      <el-table-column label="角色" width="140">
        <template #default="{ row }">
          <el-tag :type="row.roleCode === 'ADMIN' ? 'danger' : 'primary'">
            {{ row.roleName || row.roleCode }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-switch
            v-model="row.status"
            :active-value="1"
            :inactive-value="0"
            :disabled="row.id === authStore.userInfo?.id"
            @change="(val: string | number | boolean) => handleStatusToggle(row, Number(val))"
          />
        </template>
      </el-table-column>
      <el-table-column prop="createdAt" label="创建时间" min-width="170" />
      <el-table-column label="操作" width="170" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="warning" @click="openResetPwd(row)">重置密码</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrap">
      <el-pagination
        v-model:current-page="query.pageNum"
        v-model:page-size="query.pageSize"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        @current-change="loadData"
        @size-change="handleSearch"
      />
    </div>

    <el-dialog v-model="dialogVisible" :title="isEdit ? '编辑用户' : '新增用户'" width="460px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" :disabled="isEdit" placeholder="请输入登录账号" />
        </el-form-item>
        <el-form-item v-if="!isEdit" label="初始密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="至少6位密码" />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname">
          <el-input v-model="form.nickname" placeholder="请输入用户姓名或昵称" />
        </el-form-item>
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" placeholder="可选邮箱地址" />
        </el-form-item>
        <el-form-item label="角色" prop="roleId">
          <el-select v-model="form.roleId" style="width: 100%">
            <el-option v-for="r in roles" :key="r.id" :label="`${r.roleName} (${r.roleCode})`" :value="r.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-radio-group v-model="form.status" :disabled="isEdit && editingId === authStore.userInfo?.id">
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">禁用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleSubmit">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="resetVisible" title="重置用户密码" width="400px">
      <el-form ref="resetFormRef" :model="resetForm" :rules="resetRules" label-width="85px">
        <el-form-item label="目标账号">
          <span>{{ resetTarget?.username }}</span>
        </el-form-item>
        <el-form-item label="新密码" prop="newPassword">
          <el-input v-model="resetForm.newPassword" type="password" show-password placeholder="请输入新密码（至少6位）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="resetVisible = false">取消</el-button>
        <el-button type="primary" @click="handleResetPwdSubmit">确认重置</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<style scoped>
.toolbar-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.filter-bar {
  margin-bottom: 12px;
}
.pagination-wrap {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
</style>
