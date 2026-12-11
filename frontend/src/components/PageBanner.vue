<script setup lang="ts">
import type { Component } from 'vue'

const props = withDefaults(
  defineProps<{
    title: string
    description: string
    icon?: Component
    badgeText?: string
    badgeType?: 'slate' | 'green' | 'amber'
  }>(),
  {
    badgeType: 'slate'
  }
)
</script>

<template>
  <section class="kd-page-banner">
    <div class="banner-main">
      <div class="banner-left">
        <div v-if="icon" class="banner-icon-tile">
          <el-icon :size="24"><component :is="icon" /></el-icon>
        </div>
        <div class="banner-copy">
          <div class="banner-title-row">
            <h1 class="banner-title">{{ props.title }}</h1>
            <span
              v-if="props.badgeText"
              class="kd-pill-tag banner-badge"
              :class="`badge-${props.badgeType}`"
            >
              {{ props.badgeText }}
            </span>
          </div>
          <p class="banner-desc">{{ props.description }}</p>
        </div>
      </div>

      <div v-if="$slots.extra" class="banner-extra">
        <slot name="extra" />
      </div>
    </div>

    <div v-if="$slots.tips" class="banner-tips">
      <slot name="tips" />
    </div>
  </section>
</template>

<style scoped>
.kd-page-banner {
  background: var(--kd-bg-surface, #ffffff);
  border: 1px solid var(--kd-border, #e3e9ef);
  border-radius: 4px;
  box-shadow: var(--kd-shadow-card, 0 4px 8px 0 rgba(36, 46, 66, 0.06));
  padding: 20px 24px;
  margin-bottom: 16px;
}

.banner-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.banner-left {
  display: flex;
  align-items: center;
  gap: 16px;
  min-width: 0;
}

.banner-icon-tile {
  width: 48px;
  height: 48px;
  border-radius: 6px;
  background-color: var(--kd-bg-canvas, #eff4f9);
  border: 1px solid var(--kd-border, #e3e9ef);
  color: var(--kd-slate-900, #242e42);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.banner-copy {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.banner-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.banner-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: var(--kd-slate-900, #242e42);
  line-height: 1.3;
}

.banner-badge.badge-slate {
  background: var(--kd-bg-canvas, #eff4f9);
  color: var(--kd-slate-700, #4a5974);
  border: 1px solid var(--kd-border, #e3e9ef);
}

.banner-badge.badge-green {
  background: var(--kd-green-soft, #eaf7f0);
  color: var(--kd-green-dark, #43a375);
  border: 1px solid #bce8d2;
}

.banner-badge.badge-amber {
  background: #fef6e7;
  color: #b7791f;
  border: 1px solid #f7dc9d;
}

.banner-desc {
  margin: 0;
  font-size: 13px;
  color: var(--kd-text-secondary, #5f708a);
  line-height: 1.5;
}

.banner-extra {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.banner-tips {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--kd-border, #e3e9ef);
  font-size: 12px;
  color: var(--kd-text-muted, #79879c);
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
</style>
