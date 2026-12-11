import { defineStore } from 'pinia'
import { ref } from 'vue'
import { fetchPendingQuotaRequestCountApi } from '@/api/quotaRequest'
import { useAuthStore } from './auth'

export const useQuotaRequestStore = defineStore('quotaRequest', () => {
  const pendingCount = ref(0)

  async function refreshPendingCount() {
    const authStore = useAuthStore()
    if (!authStore.isAuthenticated) {
      pendingCount.value = 0
      return
    }
    try {
      const res = await fetchPendingQuotaRequestCountApi(true)
      pendingCount.value = res?.pendingCount ?? 0
    } catch {
      // Silently ignore when offline or unauthenticated
    }
  }

  function reset() {
    pendingCount.value = 0
  }

  return {
    pendingCount,
    refreshPendingCount,
    reset
  }
})
