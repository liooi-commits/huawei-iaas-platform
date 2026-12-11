import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import {
  fetchCloudRegionsApi,
  fetchHealthInfoApi,
  type CloudRegionStatusItem
} from '@/api/system'
import { useAuthStore } from './auth'

export const useRuntimeStore = defineStore('runtime', () => {
  const cloudMode = ref<'mock' | 'huaweicloud'>('mock')
  const region = ref<string>('cn-north-4')
  const loaded = ref(false)
  const refreshing = ref(false)
  const regions = ref<CloudRegionStatusItem[]>([])
  const regionsLoaded = ref(false)

  const isHuaweiCloud = computed(() => cloudMode.value === 'huaweicloud')
  const isMockMode = computed(() => cloudMode.value !== 'huaweicloud')
  const modeLabel = computed(() => (isHuaweiCloud.value ? '华为云实盘' : 'Mock 沙箱'))

  const activeRegionMeta = computed<CloudRegionStatusItem | null>(
    () => regions.value.find((item) => item.active) || regions.value.find((item) => item.regionId === region.value) || null
  )

  const projectIdSource = computed(() => activeRegionMeta.value?.projectSource || 'UNAVAILABLE')
  const projectIdResolved = computed(() => Boolean(activeRegionMeta.value?.available && activeRegionMeta.value?.projectId))
  const availableRegions = computed(() => regions.value.filter((item) => item.available))

  function applyCloudMode(rawMode?: string, rawRegion?: string) {
    const authStore = useAuthStore()
    const normalized = rawMode && rawMode.trim().toLowerCase() === 'huaweicloud' ? 'huaweicloud' : 'mock'
    cloudMode.value = normalized
    authStore.setCloudMode(normalized)
    if (rawRegion && rawRegion.trim()) {
      region.value = rawRegion.trim()
    }
  }

  function setRegion(newRegion?: string) {
    if (newRegion && newRegion.trim()) {
      region.value = newRegion.trim()
    }
  }

  function clearRegions() {
    regions.value = []
    regionsLoaded.value = false
  }

  async function refreshRegions(force = false) {
    const authStore = useAuthStore()
    if (!authStore.token) {
      return
    }
    if (regionsLoaded.value && !force) {
      return
    }
    try {
      const list = await fetchCloudRegionsApi(true)
      regions.value = Array.isArray(list) ? list : []
      const active = regions.value.find((item) => item.active)
      if (active?.regionId) {
        region.value = active.regionId
      }
      regionsLoaded.value = true
    } catch {
      // Fail-safe silent fallback: never block navigation or rendering
    }
  }

  async function refreshRuntime(force = false) {
    if (loaded.value && !force) {
      return
    }
    if (refreshing.value) {
      return
    }
    refreshing.value = true
    try {
      const info = await fetchHealthInfoApi()
      applyCloudMode(info?.cloudMode, info?.region)
      loaded.value = true
      await refreshRegions(force)
    } catch {
      // Safe silent fallback when backend is offline during isolated frontend preview
    } finally {
      refreshing.value = false
    }
  }

  return {
    cloudMode,
    region,
    loaded,
    regions,
    regionsLoaded,
    isHuaweiCloud,
    isMockMode,
    modeLabel,
    activeRegionMeta,
    projectIdSource,
    projectIdResolved,
    availableRegions,
    applyCloudMode,
    setRegion,
    clearRegions,
    refreshRegions,
    refreshRuntime
  }
})
