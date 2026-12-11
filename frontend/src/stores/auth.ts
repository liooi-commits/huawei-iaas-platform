import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { fetchMeApi, loginApi, logoutApi, type UserInfo } from '@/api/auth'

const TOKEN_KEY = 'iaas_access_token'
const USER_INFO_KEY = 'iaas_user_info'

function loadStoredUserInfo(): UserInfo | null {
  const raw = localStorage.getItem(USER_INFO_KEY)
  if (!raw) {
    return null
  }
  try {
    return JSON.parse(raw) as UserInfo
  } catch {
    localStorage.removeItem(USER_INFO_KEY)
    return null
  }
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(localStorage.getItem(TOKEN_KEY) || '')
  const userInfo = ref<UserInfo | null>(loadStoredUserInfo())
  const cloudMode = ref<'MOCK' | 'HUAWEICLOUD'>('MOCK')

  const isAuthenticated = computed(() => Boolean(token.value))
  const isAdmin = computed(() => userInfo.value?.roleCode?.toUpperCase() === 'ADMIN')
  const username = computed(() => userInfo.value?.username || '')
  const nickname = computed(() => userInfo.value?.nickname || userInfo.value?.username || '未登录')

  function hasPermission(perm: string): boolean {
    if (isAdmin.value) {
      return true
    }
    return userInfo.value?.permissions?.includes(perm) ?? false
  }

  function setToken(newToken: string) {
    token.value = newToken
    if (newToken) {
      localStorage.setItem(TOKEN_KEY, newToken)
    } else {
      localStorage.removeItem(TOKEN_KEY)
    }
  }

  function setUserInfo(info: UserInfo | null) {
    userInfo.value = info
    if (info) {
      localStorage.setItem(USER_INFO_KEY, JSON.stringify(info))
    } else {
      localStorage.removeItem(USER_INFO_KEY)
    }
  }

  function clearAuth() {
    setToken('')
    setUserInfo(null)
  }

  function setCloudMode(mode: string) {
    cloudMode.value = mode.toLowerCase() === 'huaweicloud' ? 'HUAWEICLOUD' : 'MOCK'
  }

  async function login(account: string, password: string) {
    const res = await loginApi({ username: account, password })
    setToken(res.token)
    setUserInfo(res.userInfo)
    return res
  }

  async function fetchMe() {
    if (!token.value) {
      return null
    }
    const info = await fetchMeApi()
    setUserInfo(info)
    return info
  }

  async function logout() {
    try {
      if (token.value) {
        await logoutApi()
      }
    } catch {
      // Clear local auth even if server session already expired
    } finally {
      clearAuth()
    }
  }

  return {
    token,
    userInfo,
    cloudMode,
    isAuthenticated,
    isAdmin,
    username,
    nickname,
    hasPermission,
    setToken,
    setUserInfo,
    clearAuth,
    setCloudMode,
    login,
    fetchMe,
    logout
  }
})
