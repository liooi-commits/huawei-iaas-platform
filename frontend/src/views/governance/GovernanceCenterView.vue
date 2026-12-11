<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Lock } from '@element-plus/icons-vue'
import { useRuntimeStore } from '@/stores/runtime'
import PageBanner from '@/components/PageBanner.vue'
import SecOpsCompliancePanel from './SecOpsCompliancePanel.vue'
import FinOpsWastePanel from './FinOpsWastePanel.vue'

const route = useRoute()
const router = useRouter()
const runtimeStore = useRuntimeStore()

const activeTab = ref<'security' | 'finops'>('security')

function syncTabFromQuery() {
  activeTab.value = route.query.tab === 'finops' ? 'finops' : 'security'
}

function handleTabChange(name: string | number) {
  const nextTab = name === 'finops' ? 'finops' : 'security'
  if (route.query.tab !== nextTab) {
    void router.replace({ query: { ...route.query, tab: nextTab } })
  }
}

watch(
  () => route.query.tab,
  () => {
    syncTabFromQuery()
  }
)

onMounted(() => {
  syncTabFromQuery()
  void runtimeStore.refreshRuntime()
})
</script>

<template>
  <div class="governance-center">
    <PageBanner
      title="安全与成本治理中心"
      description="自动化巡检安全组公网暴露、OBS 存储桶公网访问与 ECS 安全基线，并识别闲置云盘、未绑定 EIP 与长期关机资源浪费"
      :icon="Lock"
      :badge-text="`${runtimeStore.modeLabel} · ${runtimeStore.region}`"
      :badge-type="runtimeStore.isHuaweiCloud ? 'green' : 'amber'"
    />

    <el-tabs v-model="activeTab" type="border-card" @tab-change="handleTabChange">
      <el-tab-pane label="安全合规体检 (SecOps)" name="security">
        <SecOpsCompliancePanel :active="activeTab === 'security'" />
      </el-tab-pane>
      <el-tab-pane label="闲置资源降本 (FinOps)" name="finops">
        <FinOpsWastePanel />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.governance-center {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
</style>
