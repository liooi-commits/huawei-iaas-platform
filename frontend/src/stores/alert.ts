import { defineStore } from 'pinia'
import { ref } from 'vue'
import { fetchUnreadAlertCountApi } from '@/api/monitor'
import { useAuthStore } from './auth'

export const useAlertStore = defineStore('alert', () => {
  const unreadCount = ref(0)

  async function refreshUnreadCount() {
    const authStore = useAuthStore()
    if (!authStore.isAuthenticated) {
      unreadCount.value = 0
      return
    }
    try {
      const res = await fetchUnreadAlertCountApi(true)
      unreadCount.value = res?.unreadCount ?? 0
    } catch {
      // Silently ignore when offline or unauthenticated
    }
  }

  function reset() {
    unreadCount.value = 0
  }

  return {
    unreadCount,
    refreshUnreadCount,
    reset
  }
})
