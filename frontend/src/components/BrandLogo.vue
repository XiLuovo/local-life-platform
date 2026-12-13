<script setup lang="ts">
import { MapPin } from 'lucide-vue-next'

withDefaults(defineProps<{ compact?: boolean; light?: boolean }>(), {
  compact: false,
  light: false,
})
</script>

<template>
  <div class="brand-logo" :class="{ compact, light }">
    <span class="brand-logo__mark"><MapPin :size="compact ? 18 : 22" :stroke-width="2.6" /></span>
    <span v-if="!compact" class="brand-logo__words">
      <strong>邻里集市</strong>
      <small>LOCAL LIFE</small>
    </span>
  </div>
</template>

<style scoped>
.brand-logo { display: inline-flex; align-items: center; gap: 10px; color: var(--ink); }
.brand-logo__mark { width: 42px; height: 42px; display: grid; place-items: center; border-radius: 14px; color: #fff; background: linear-gradient(145deg, #ff7b3f, #ff4b32); box-shadow: 0 8px 18px rgba(255, 94, 49, .24); }
.brand-logo__words { display: grid; line-height: 1; }
.brand-logo__words strong { font-size: 18px; letter-spacing: .08em; }
.brand-logo__words small { margin-top: 6px; color: #9aa1ad; font-size: 8px; letter-spacing: .22em; }
.brand-logo.compact .brand-logo__mark { width: 36px; height: 36px; border-radius: 12px; }
.brand-logo.light { color: #fff; }
.brand-logo.light .brand-logo__words small { color: rgba(255,255,255,.62); }
</style>
