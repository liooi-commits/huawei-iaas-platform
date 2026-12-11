import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { ElMessage } from 'element-plus'
import MainLayout from '@/layout/MainLayout.vue'
import { useAuthStore } from '@/stores/auth'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/LoginView.vue'),
    meta: { title: '登录', public: true }
  },
  {
    path: '/',
    component: MainLayout,
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'Dashboard',
        component: () => import('@/views/DashboardView.vue'),
        meta: { title: '总览 Dashboard' }
      },
      {
        path: 'ecs',
        name: 'Ecs',
        component: () => import('@/views/ecs/EcsConsoleView.vue'),
        meta: { title: '云主机 ECS' }
      },
      {
        path: 'images/private',
        name: 'PrivateImages',
        component: () => import('@/views/image/PrivateImageView.vue'),
        meta: { title: '私有镜像' }
      },
      {
        path: 'keypairs',
        name: 'KeyPairs',
        component: () => import('@/views/keypair/KeyPairConsoleView.vue'),
        meta: { title: 'SSH 密钥对' }
      },
      {
        path: 'storage',
        name: 'Storage',
        component: () => import('@/views/storage/StorageConsoleView.vue'),
        meta: { title: '云存储 EVS/OBS' }
      },
      {
        path: 'network',
        name: 'Network',
        component: () => import('@/views/network/NetworkConsoleView.vue'),
        meta: { title: '云网络 VPC/安全组/EIP' }
      },
      {
        path: 'monitor',
        name: 'Monitor',
        component: () => import('@/views/monitor/MonitorConsoleView.vue'),
        meta: { title: '监控告警 CES' }
      },
      {
        path: 'governance',
        name: 'GovernanceCenter',
        component: () => import('@/views/governance/GovernanceCenterView.vue'),
        meta: { title: '安全与成本治理' }
      },
      {
        path: 'topology',
        name: 'Topology',
        component: () => import('@/views/topology/TopologyView.vue'),
        meta: { title: '资源拓扑' }
      },
      {
        path: 'quota-requests',
        name: 'QuotaRequests',
        component: () => import('@/views/system/QuotaRequestView.vue'),
        meta: { title: '配额审批' }
      },
      {
        path: 'system/users',
        name: 'UserManage',
        component: () => import('@/views/system/UserManageView.vue'),
        meta: { title: '用户管理', requiresAdmin: true }
      },
      {
        path: 'system/quotas',
        name: 'QuotaManage',
        component: () => import('@/views/system/QuotaManageView.vue'),
        meta: { title: '配额管理', requiresAdmin: true }
      },
      {
        path: 'system/audit-logs',
        name: 'AuditLogs',
        component: () => import('@/views/system/AuditLogView.vue'),
        meta: { title: '审计日志' }
      },
      {
        path: 'admin',
        redirect: '/system/audit-logs'
      }
    ]
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach((to) => {
  const authStore = useAuthStore()
  if (to.meta.public) {
    if (to.path === '/login' && authStore.isAuthenticated) {
      return '/dashboard'
    }
    return true
  }

  if (!authStore.isAuthenticated) {
    return {
      path: '/login',
      query: { redirect: to.fullPath }
    }
  }

  if (to.meta.requiresAdmin && !authStore.isAdmin) {
    ElMessage.warning('无权访问管理员页面')
    return '/dashboard'
  }

  return true
})

export default router
