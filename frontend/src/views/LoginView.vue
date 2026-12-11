<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Connection, Key, Lock, Promotion, User } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeStore } from '@/stores/runtime'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()
const runtimeStore = useRuntimeStore()

const formRef = ref<FormInstance>()
const loading = ref(false)
const form = reactive({
  username: '',
  password: ''
})

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const features = [
  {
    icon: Connection,
    title: '全栈华为云 SDK 实盘对接',
    desc: 'ECS / IMS / EVS / OBS / VPC / CES 多服务双模解耦，支持只读连通诊断与存量云资源纳管。'
  },
  {
    icon: Promotion,
    title: '配额锁与租期防超支闭环',
    desc: '并发用户级配额锁、每日定时自动关机、资源租期 TTL 自动回收与配额在线扩容审批。'
  },
  {
    icon: Key,
    title: 'SSH 密钥托管与零暴露审计',
    desc: '平台内建 RSA-2048 密钥签发、三项连接预检、Web VNC 控制台及全链路敏感参数自动脱敏。'
  }
]

function fillDemo(account: 'admin' | 'student01') {
  if (account === 'admin') {
    form.username = 'admin'
    form.password = 'Admin@123456'
  } else {
    form.username = 'student01'
    form.password = 'Student@123456'
  }
}

async function handleLogin() {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  loading.value = true
  try {
    await authStore.login(form.username, form.password)
    ElMessage.success('登录成功')
    const redirect =
      typeof route.query.redirect === 'string' && route.query.redirect
        ? route.query.redirect
        : '/dashboard'
    void router.replace(redirect)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void runtimeStore.refreshRuntime()
})
</script>

<template>
  <div class="split-login-page">
    <aside class="brand-column">
      <div class="brand-grid-overlay" />
      <div class="brand-glow" />

      <div class="brand-inner">
        <div class="brand-top-row">
          <div class="brand-logo-wrap">
            <svg class="brand-svg" viewBox="0 0 36 36" fill="none" aria-hidden="true">
              <path
                d="M18 3L31 10.5V25.5L18 33L5 25.5V10.5L18 3Z"
                fill="rgba(255, 255, 255, 0.1)"
                stroke="#55bc8a"
                stroke-width="2"
              />
              <circle cx="18" cy="18" r="4.5" fill="#55bc8a" />
            </svg>
            <span class="brand-name-en">Huawei Cloud IaaS Console</span>
          </div>

          <div class="env-pill">
            <span
              class="kd-dot"
              :class="runtimeStore.isHuaweiCloud ? 'kd-dot-running' : 'kd-dot-amber'"
            />
            <span>{{ runtimeStore.modeLabel }} · {{ runtimeStore.region }}</span>
          </div>
        </div>

        <div class="brand-hero">
          <h1 class="hero-headline">华为云 IaaS 资源管控平台</h1>
          <p class="hero-sub">
            企业级轻量华为云 IaaS 资源统一管控与成本治理平台：统一身份鉴权、弹性算力交付、网络拓扑洞察与成本防超支治理。
          </p>

          <div class="feature-stack">
            <div v-for="feat in features" :key="feat.title" class="feature-card">
              <div class="feature-icon">
                <el-icon :size="18"><component :is="feat.icon" /></el-icon>
              </div>
              <div>
                <div class="feature-title">{{ feat.title }}</div>
                <div class="feature-desc">{{ feat.desc }}</div>
              </div>
            </div>
          </div>
        </div>

        <div class="brand-footer">
          <span>Spring Boot 3 · Vue 3 · Huawei Cloud SDK 3.1</span>
        </div>
      </div>
    </aside>

    <main class="auth-column">
      <div class="auth-card">
        <div class="auth-header">
          <div class="auth-kicker">CONSOLE SIGN IN</div>
          <h2 class="auth-title">登录管控控制台</h2>
          <p class="auth-subtitle">使用统一账号凭证接入您的云资源工作区</p>
        </div>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          @keyup.enter="handleLogin"
        >
          <el-form-item label="账号" prop="username">
            <el-input
              v-model="form.username"
              size="large"
              :prefix-icon="User"
              placeholder="请输入用户名"
              clearable
            />
          </el-form-item>

          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              size="large"
              :prefix-icon="Lock"
              type="password"
              show-password
              placeholder="请输入登录密码"
            />
          </el-form-item>

          <el-button
            type="primary"
            size="large"
            :loading="loading"
            class="login-submit-btn"
            @click="handleLogin"
          >
            登录控制台
          </el-button>
        </el-form>

        <div v-if="runtimeStore.isMockMode" class="demo-helper">
          <div class="demo-helper-label">Mock 沙箱演示账号快捷填充</div>
          <div class="demo-actions">
            <el-button size="small" plain @click="fillDemo('admin')">管理员 (admin)</el-button>
            <el-button size="small" plain @click="fillDemo('student01')">标准成员 (student01)</el-button>
          </div>
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.split-login-page {
  min-height: 100vh;
  display: flex;
  background: var(--kd-bg-surface, #ffffff);
}

.brand-column {
  position: relative;
  flex: 1.28;
  background: var(--kd-slate-900, #242e42);
  color: #ffffff;
  overflow: hidden;
  display: flex;
  padding: 36px 48px;
}

.brand-grid-overlay {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(255, 255, 255, 0.04) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.04) 1px, transparent 1px);
  background-size: 36px 36px;
  pointer-events: none;
}

.brand-glow {
  position: absolute;
  width: 520px;
  height: 520px;
  right: -120px;
  bottom: -140px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(85, 188, 138, 0.22) 0%, rgba(85, 188, 138, 0) 70%);
  pointer-events: none;
}

.brand-inner {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  width: 100%;
  max-width: 640px;
  margin: 0 auto;
}

.brand-top-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.brand-logo-wrap {
  display: flex;
  align-items: center;
  gap: 12px;
}

.brand-svg {
  width: 34px;
  height: 34px;
}

.brand-name-en {
  font-size: 16px;
  font-weight: 700;
  letter-spacing: 0.01em;
}

.env-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 5px 12px;
  border-radius: 100px;
  background: rgba(255, 255, 255, 0.09);
  border: 1px solid rgba(255, 255, 255, 0.16);
  font-size: 12px;
  font-weight: 500;
  color: #e6eef7;
}

.brand-hero {
  margin: auto 0;
  padding: 32px 0;
}

.hero-headline {
  margin: 0 0 14px;
  font-size: 32px;
  font-weight: 700;
  line-height: 1.25;
  letter-spacing: -0.02em;
}

.hero-sub {
  margin: 0 0 28px;
  font-size: 14px;
  line-height: 1.7;
  color: rgba(255, 255, 255, 0.76);
}

.feature-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.feature-card {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  padding: 14px 16px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(6px);
}

.feature-icon {
  width: 34px;
  height: 34px;
  border-radius: 6px;
  background: rgba(85, 188, 138, 0.18);
  color: var(--kd-green, #55bc8a);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.feature-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 4px;
}

.feature-desc {
  font-size: 12px;
  line-height: 1.55;
  color: rgba(255, 255, 255, 0.72);
}

.brand-footer {
  font-size: 12px;
  color: rgba(255, 255, 255, 0.55);
}

.auth-column {
  flex: 1;
  background: var(--kd-bg-surface, #ffffff);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 36px 32px;
}

.auth-card {
  width: 100%;
  max-width: 400px;
}

.auth-header {
  margin-bottom: 26px;
}

.auth-kicker {
  font-size: 11px;
  font-weight: 700;
  color: var(--kd-green-dark, #43a375);
  letter-spacing: 0.12em;
  margin-bottom: 6px;
}

.auth-title {
  margin: 0 0 6px;
  font-size: 24px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.auth-subtitle {
  margin: 0;
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
}

.login-submit-btn {
  width: 100%;
  margin-top: 8px;
  height: 42px;
  font-size: 14px;
}

.demo-helper {
  margin-top: 26px;
  padding: 14px 16px;
  border-radius: 6px;
  background: var(--kd-bg-subtle, #f9fbfd);
  border: 1px dashed var(--kd-border-strong, #ccd3db);
}

.demo-helper-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--kd-text-secondary, #5f708a);
  margin-bottom: 10px;
  text-align: center;
}

.demo-actions {
  display: flex;
  gap: 10px;
}

.demo-actions .el-button {
  flex: 1;
}

@media (max-width: 960px) {
  .brand-column {
    display: none;
  }
  .auth-column {
    background: var(--kd-bg-canvas, #eff4f9);
  }
  .auth-card {
    background: var(--kd-bg-surface, #ffffff);
    padding: 32px 28px;
    border-radius: 6px;
    border: 1px solid var(--kd-border, #e3e9ef);
    box-shadow: var(--kd-shadow-card, 0 4px 8px 0 rgba(36, 46, 66, 0.06));
  }
}
</style>
