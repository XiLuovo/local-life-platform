<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { Compass, House, ShoppingBag, UserRound, Utensils } from 'lucide-vue-next'
import BrandLogo from '@/components/BrandLogo.vue'

const route = useRoute()
const tabs = [
  { to: '/', label: '逛店', icon: House, name: 'discover' },
  { to: '/menu', label: '点餐', icon: Utensils, name: 'menu' },
  { to: '/community', label: '发现', icon: Compass, name: 'community' },
  { to: '/orders', label: '订单', icon: ShoppingBag, name: 'user-orders' },
  { to: '/profile', label: '我的', icon: UserRound, name: 'profile' },
]
const activeName = computed(() => String(route.name || ''))
</script>

<template>
  <div class="mobile-shell">
    <header class="mobile-shell__header">
      <BrandLogo />
      <RouterLink class="admin-entry" to="/admin/login">商家端</RouterLink>
    </header>
    <main class="mobile-shell__content"><RouterView /></main>
    <nav class="bottom-tabs">
      <RouterLink v-for="tab in tabs" :key="tab.name" :to="tab.to" :class="{ active: activeName === tab.name }">
        <component :is="tab.icon" :size="21" :stroke-width="activeName === tab.name ? 2.6 : 2" />
        <span>{{ tab.label }}</span>
      </RouterLink>
    </nav>
  </div>
</template>

<style scoped>
.mobile-shell { width: min(100%, 560px); min-height: 100vh; margin: 0 auto; background: #f7f7f8; box-shadow: 0 0 50px rgba(21, 28, 39, .08); }
.mobile-shell__header { height: 72px; padding: 14px 18px; display: flex; align-items: center; justify-content: space-between; position: sticky; top: 0; z-index: 20; background: rgba(255,255,255,.92); backdrop-filter: blur(18px); border-bottom: 1px solid rgba(234,235,238,.8); }
.admin-entry { padding: 9px 13px; border-radius: 999px; color: #5c6471; background: #f2f3f5; font-size: 12px; font-weight: 650; }
.mobile-shell__content { min-height: calc(100vh - 144px); padding-bottom: 86px; }
.bottom-tabs { position: fixed; left: 50%; bottom: 0; z-index: 30; width: min(100%, 560px); height: calc(68px + env(safe-area-inset-bottom)); transform: translateX(-50%); display: grid; grid-template-columns: repeat(5, 1fr); padding: 8px 10px env(safe-area-inset-bottom); background: rgba(255,255,255,.95); backdrop-filter: blur(20px); border-top: 1px solid rgba(229,231,235,.9); }
.bottom-tabs a { min-height: 48px; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px; color: #9a9faa; font-size: 10px; font-weight: 650; border-radius: 14px; transition: .2s ease; }
.bottom-tabs a.active { color: var(--brand); background: #fff5f0; }
@media (min-width: 700px) { .bottom-tabs { bottom: 14px; border: 1px solid var(--line); border-radius: 22px; box-shadow: var(--shadow); } }
</style>
