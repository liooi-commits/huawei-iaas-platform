<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Odometer,
  Monitor,
  FolderOpened,
  Connection,
  DataLine,
  Fold,
  Expand,
  User,
  ScaleToOriginal,
  Document,
  SwitchButton,
  Bell,
  Share,
  Tickets,
  Key,
  ArrowDown,
  Picture,
  Lock
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useAlertStore } from '@/stores/alert'
import { useQuotaRequestStore } from '@/stores/quotaRequest'
import { useRuntimeStore } from '@/stores/runtime'

interface NavItem {
  path: string
  label: string
  icon: unknown
  badge?: number
}

interface NavGroup {
  title: string
  items: NavItem[]
}

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const alertStore = useAlertStore()
const quotaRequestStore = useQuotaRequestStore()
const runtimeStore = useRuntimeStore()

const isCollapsed = ref(false)

const activeMenu = computed(() => route.path)
const currentPageTitle = computed(() => String(route.meta?.title || '控制台总览'))
const avatarInitial = computed(() => {
  const name = authStore.nickname || authStore.username || 'U'
  return name.trim().slice(0, 1).toUpperCase()
})

const navGroups = computed<NavGroup[]>(() => {
  const groups: NavGroup[] = [
    {
      title: '总览与洞察',
      items: [
        { path: '/dashboard', label: '控制台总览', icon: Odometer },
        { path: '/topology', label: '资源拓扑', icon: Share }
      ]
    },
    {
      title: '计算与凭证',
      items: [
        { path: '/ecs', label: '云主机 ECS', icon: Monitor },
        { path: '/images/private', label: '私有镜像', icon: Picture },
        { path: '/keypairs', label: 'SSH 密钥对', icon: Key }
      ]
    },
    {
      title: '存储与网络',
      items: [
        { path: '/storage', label: '云存储 EVS/OBS', icon: FolderOpened },
        { path: '/network', label: '云网络 VPC/EIP', icon: Connection }
      ]
    },
    {
      title: '监控与治理',
      items: [
        { path: '/monitor', label: '监控与告警', icon: DataLine },
        { path: '/governance', label: '治理中心', icon: Lock },
        {
          path: '/quota-requests',
          label: '配额审批',
          icon: Tickets,
          badge: quotaRequestStore.pendingCount > 0 ? quotaRequestStore.pendingCount : undefined
        }
      ]
    }
  ]

  const systemItems: NavItem[] = []
  if (authStore.isAdmin) {
    systemItems.push({ path: '/system/users', label: '用户管理', icon: User })
    systemItems.push({ path: '/system/quotas', label: '配额管理', icon: ScaleToOriginal })
  }
  systemItems.push({ path: '/system/audit-logs', label: '操作审计日志', icon: Document })

  groups.push({
    title: '系统管理',
    items: systemItems
  })
  return groups
})

function navigateTo(path: string) {
  if (route.path !== path) {
    void router.push(path)
  }
}

async function handleLogout() {
  await authStore.logout()
  alertStore.reset()
  quotaRequestStore.reset()
  runtimeStore.clearRegions()
  ElMessage.success('已退出登录')
  void router.replace('/login')
}

function projectSourceLabel(source?: string) {
  if (source === 'CONFIGURED') return '环境变量指定'
  if (source === 'IAM_AUTO_DISCOVERED') return 'IAM 自动发现'
  return '未解析'
}

function projectSourceTagType(source?: string): 'success' | 'primary' | 'warning' {
  if (source === 'CONFIGURED') return 'success'
  if (source === 'IAM_AUTO_DISCOVERED') return 'primary'
  return 'warning'
}

function handleUserCommand(cmd: string) {
  if (cmd === 'logout') {
    void handleLogout()
  }
}

onMounted(async () => {
  await runtimeStore.refreshRuntime()
  if (authStore.token) {
    try {
      await Promise.all([
        authStore.fetchMe(),
        alertStore.refreshUnreadCount(),
        quotaRequestStore.refreshPendingCount(),
        runtimeStore.refreshRegions(true)
      ])
    } catch {
      // 401 handled by interceptor
    }
  }
})
</script>

<template>
  <el-container class="kd-layout-root">
    <el-aside :width="isCollapsed ? '64px' : '232px'" class="kd-sidebar">
      <div class="sidebar-scroll">
        <div v-for="group in navGroups" :key="group.title" class="nav-group">
          <div v-if="!isCollapsed" class="nav-group-title">{{ group.title }}</div>
          <div v-else class="nav-group-divider" />

          <el-tooltip
            v-for="item in group.items"
            :key="item.path"
            :content="item.label"
            placement="right"
            :disabled="!isCollapsed"
          >
            <button
              type="button"
              class="nav-item"
              :class="{ 'is-active': activeMenu === item.path, 'is-collapsed': isCollapsed }"
              @click="navigateTo(item.path)"
            >
              <span class="nav-accent" />
              <el-icon class="nav-icon"><component :is="item.icon" /></el-icon>
              <span v-if="!isCollapsed" class="nav-label">{{ item.label }}</span>
              <el-badge
                v-if="!isCollapsed && item.badge"
                :value="item.badge"
                :max="99"
                class="nav-badge"
              />
            </button>
          </el-tooltip>
        </div>
      </div>
    </el-aside>

    <el-container direction="vertical" class="kd-right-shell">
      <el-header class="kd-topbar">
        <div class="topbar-left">
          <div class="brand-lockup" @click="navigateTo('/dashboard')">
            <svg class="brand-emblem" viewBox="0 0 28 28" fill="none" aria-hidden="true">
              <path
                d="M14 2.5L24.5 8.5V19.5L14 25.5L3.5 19.5V8.5L14 2.5Z"
                fill="#242e42"
              />
              <path
                d="M14 7.2L20.2 10.8V17.2L14 20.8L7.8 17.2V10.8L14 7.2Z"
                stroke="#55bc8a"
                stroke-width="2"
              />
              <circle cx="14" cy="14" r="2.3" fill="#55bc8a" />
            </svg>
            <span class="brand-wordmark">Huawei Cloud IaaS</span>
          </div>

          <span class="topbar-sep" />

          <button
            type="button"
            class="collapse-btn"
            :title="isCollapsed ? '展开导航栏' : '收起导航栏'"
            @click="isCollapsed = !isCollapsed"
          >
            <el-icon :size="16">
              <Expand v-if="isCollapsed" />
              <Fold v-else />
            </el-icon>
          </button>

          <span class="route-crumb">{{ currentPageTitle }}</span>
        </div>

        <div class="topbar-right">
          <el-popover trigger="click" placement="bottom-end" :width="340">
            <template #reference>
              <button
                type="button"
                class="runtime-capsule is-clickable"
                :class="runtimeStore.isHuaweiCloud ? 'is-live' : 'is-mock'"
                :title="`点击查看区域与 Project ID 元数据（${runtimeStore.modeLabel} · ${runtimeStore.region}）`"
              >
                <span
                  class="kd-dot"
                  :class="runtimeStore.isHuaweiCloud ? 'kd-dot-running' : 'kd-dot-amber'"
                />
                <span>{{ runtimeStore.modeLabel }} · {{ runtimeStore.region }}</span>
                <el-icon :size="11" class="capsule-caret"><ArrowDown /></el-icon>
              </button>
            </template>

            <div class="region-popover-body">
              <div class="region-pop-head">
                <span class="region-pop-title">云环境与地域元数据</span>
                <el-tag size="small" effect="plain" type="info">只读</el-tag>
              </div>
              <div class="region-pop-row">
                <span class="region-pop-k">运行模式</span>
                <el-tag
                  size="small"
                  :type="runtimeStore.isHuaweiCloud ? 'success' : 'warning'"
                >
                  {{ runtimeStore.modeLabel }} ({{ runtimeStore.cloudMode }})
                </el-tag>
              </div>
              <div class="region-pop-row">
                <span class="region-pop-k">活跃地域</span>
                <span class="region-pop-v kd-num">
                  {{ runtimeStore.activeRegionMeta?.displayName || runtimeStore.region }}
                  ({{ runtimeStore.region }})
                </span>
              </div>
              <div class="region-pop-row">
                <span class="region-pop-k">Project ID 来源</span>
                <el-tag
                  size="small"
                  :type="projectSourceTagType(runtimeStore.projectIdSource)"
                >
                  {{ projectSourceLabel(runtimeStore.projectIdSource) }}
                </el-tag>
              </div>
              <div class="region-pop-row">
                <span class="region-pop-k">Project ID 状态</span>
                <span class="region-pop-v kd-num">
                  {{
                    runtimeStore.projectIdResolved
                      ? `已解析 (${runtimeStore.activeRegionMeta?.projectId})`
                      : '未解析'
                  }}
                </span>
              </div>
              <div class="region-pop-regions">
                <div class="region-pop-k" style="margin-bottom: 6px">
                  已发现可用地域 ({{ runtimeStore.availableRegions.length }})
                </div>
                <div v-if="runtimeStore.availableRegions.length > 0" class="region-tag-wrap">
                  <el-tag
                    v-for="item in runtimeStore.availableRegions"
                    :key="item.regionId"
                    size="small"
                    :type="item.active ? 'success' : 'info'"
                    :effect="item.active ? 'dark' : 'plain'"
                  >
                    {{ item.displayName }} ({{ item.regionId }})
                  </el-tag>
                </div>
                <div v-else class="region-empty-tip">暂无可用地域或未配置 IAM 凭据</div>
              </div>
            </div>
          </el-popover>

          <el-tooltip content="查看站内告警中心" placement="bottom">
            <el-badge
              :value="alertStore.unreadCount"
              :hidden="alertStore.unreadCount === 0"
              :max="99"
              class="alert-bell-badge"
            >
              <el-button
                circle
                size="small"
                :icon="Bell"
                @click="router.push({ path: '/monitor', query: { tab: 'alerts' } })"
              />
            </el-badge>
          </el-tooltip>

          <el-dropdown trigger="click" @command="handleUserCommand">
            <button type="button" class="user-pill">
              <span class="user-avatar">{{ avatarInitial }}</span>
              <span class="user-name">{{ authStore.nickname }}</span>
              <span class="user-role-tag" :class="{ 'is-admin': authStore.isAdmin }">
                {{ authStore.isAdmin ? '管理员' : '标准成员' }}
              </span>
              <el-icon :size="12" class="user-caret"><ArrowDown /></el-icon>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>
                  账号：{{ authStore.username || '-' }}
                </el-dropdown-item>
                <el-dropdown-item divided command="logout" :icon="SwitchButton">
                  退出登录
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>

      <el-main class="kd-main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.kd-layout-root {
  height: 100vh;
  background-color: var(--kd-bg-canvas, #eff4f9);
}

.kd-right-shell {
  min-width: 0;
  height: 100vh;
}

.kd-topbar {
  height: 56px;
  background: var(--kd-bg-surface, #ffffff);
  border-bottom: 1px solid var(--kd-border, #e3e9ef);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 20px;
  z-index: 20;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.brand-lockup {
  display: flex;
  align-items: center;
  gap: 9px;
  cursor: pointer;
  user-select: none;
}

.brand-emblem {
  width: 26px;
  height: 26px;
  flex-shrink: 0;
}

.brand-wordmark {
  font-size: 15px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
  letter-spacing: -0.01em;
  white-space: nowrap;
}

.topbar-sep {
  width: 1px;
  height: 16px;
  background-color: var(--kd-border, #e3e9ef);
}

.collapse-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border: 1px solid var(--kd-border, #e3e9ef);
  border-radius: 4px;
  background: var(--kd-bg-subtle, #f9fbfd);
  color: var(--kd-slate-700, #4a5974);
  cursor: pointer;
  transition: background-color 0.15s, border-color 0.15s;
}

.collapse-btn:hover {
  background: var(--kd-bg-canvas, #eff4f9);
  border-color: var(--kd-border-strong, #ccd3db);
}

.route-crumb {
  font-size: 13px;
  font-weight: 600;
  color: var(--kd-text-secondary, #5f708a);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.runtime-capsule {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 4px 12px;
  border-radius: 100px;
  font-size: 12px;
  font-weight: 600;
  border: 1px solid var(--kd-border, #e3e9ef);
  background: var(--kd-bg-subtle, #f9fbfd);
  color: var(--kd-slate-800, #36435c);
  white-space: nowrap;
}

.runtime-capsule.is-live {
  background: var(--kd-green-soft, #eaf7f0);
  border-color: #bce8d2;
  color: var(--kd-green-dark, #43a375);
}

.runtime-capsule.is-mock {
  background: #fef8eb;
  border-color: #f6dfad;
  color: #9c6514;
}

.runtime-capsule.is-clickable {
  cursor: pointer;
  transition: box-shadow 0.15s, border-color 0.15s;
}

.runtime-capsule.is-clickable:hover {
  box-shadow: 0 2px 6px rgba(36, 46, 66, 0.08);
}

.capsule-caret {
  opacity: 0.7;
}

.region-popover-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.region-pop-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--kd-border, #e3e9ef);
}

.region-pop-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
}

.region-pop-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}

.region-pop-k {
  color: var(--kd-text-secondary, #5f708a);
  font-size: 12px;
}

.region-pop-v {
  color: var(--kd-slate-900, #242e42);
  font-weight: 600;
  max-width: 190px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.region-pop-regions {
  padding-top: 6px;
  border-top: 1px solid var(--kd-border, #e3e9ef);
}

.region-tag-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.region-empty-tip {
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
}

.user-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 10px 4px 5px;
  border-radius: 100px;
  border: 1px solid var(--kd-border, #e3e9ef);
  background: var(--kd-bg-surface, #ffffff);
  color: var(--kd-slate-900, #242e42);
  cursor: pointer;
  transition: border-color 0.15s, background-color 0.15s;
}

.user-pill:hover {
  background: var(--kd-bg-subtle, #f9fbfd);
  border-color: var(--kd-border-strong, #ccd3db);
}

.user-avatar {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--kd-slate-900, #242e42);
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.user-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--kd-slate-900, #242e42);
}

.user-role-tag {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 100px;
  background: var(--kd-bg-canvas, #eff4f9);
  color: var(--kd-text-secondary, #5f708a);
  font-weight: 500;
}

.user-role-tag.is-admin {
  background: var(--kd-slate-900, #242e42);
  color: #ffffff;
}

.user-caret {
  color: var(--kd-text-muted, #79879c);
}

.kd-sidebar {
  background: var(--kd-bg-subtle, #f9fbfd);
  border-right: 1px solid var(--kd-border, #e3e9ef);
  transition: width 0.2s ease;
  overflow-x: hidden;
  overflow-y: auto;
  height: 100vh;
}

.sidebar-scroll {
  padding: 14px 10px 24px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.nav-group {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.nav-group-title {
  padding: 2px 10px 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--kd-text-muted, #79879c);
  letter-spacing: 0.04em;
  text-transform: uppercase;
}

.nav-group-divider {
  height: 1px;
  background: var(--kd-border, #e3e9ef);
  margin: 2px 8px 6px;
}

.nav-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  height: 36px;
  padding: 0 12px;
  border: 1px solid transparent;
  border-radius: 4px;
  background: transparent;
  color: var(--kd-slate-700, #4a5974);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  text-align: left;
  transition: background-color 0.15s, color 0.15s, box-shadow 0.15s;
}

.nav-item.is-collapsed {
  justify-content: center;
  padding: 0;
}

.nav-item:hover {
  background: var(--kd-bg-hover, #f2f6fa);
  color: var(--kd-slate-900, #242e42);
}

.nav-item.is-active {
  background: var(--kd-bg-surface, #ffffff);
  color: var(--kd-slate-900, #242e42);
  font-weight: 600;
  border-color: var(--kd-border, #e3e9ef);
  box-shadow: 0 2px 6px rgba(36, 46, 66, 0.08);
}

.nav-accent {
  position: absolute;
  left: 0;
  top: 6px;
  bottom: 6px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: transparent;
}

.nav-item.is-active .nav-accent {
  background: var(--kd-green, #55bc8a);
}

.nav-icon {
  font-size: 16px;
  flex-shrink: 0;
}

.nav-label {
  flex: 1;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.nav-badge {
  margin-left: auto;
}

.kd-main {
  padding: 20px 24px;
  background-color: var(--kd-bg-canvas, #eff4f9);
  overflow-y: auto;
  flex: 1;
}
</style>
