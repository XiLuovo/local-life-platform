<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Bell, LayoutDashboard, Menu, PackageOpen, ReceiptText, TicketPercent, LogOut, PanelLeftClose, PanelLeftOpen } from 'lucide-vue-next'
import BrandLogo from '@/components/BrandLogo.vue'
import { useAuthStore } from '@/stores/auth'
import { ElNotification } from 'element-plus'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const collapsed = ref(false)
const nav = [
  { to: '/admin/dashboard', label: '经营工作台', icon: LayoutDashboard },
  { to: '/admin/catalog', label: '商品中心', icon: PackageOpen },
  { to: '/admin/vouchers', label: '营销优惠券', icon: TicketPercent },
  { to: '/admin/orders', label: '订单管理', icon: ReceiptText },
  { to: '/admin/notifications', label: '消息中心', icon: Bell },
]
const pageTitle = computed(() => nav.find((item) => route.path.startsWith(item.to))?.label || '管理后台')
function logout() { auth.logoutAdmin(); router.replace('/admin/login') }
let socket: WebSocket | undefined
let reconnectTimer: number | undefined
let stopped = false
const receivedEvents = new Set<string>()

function connectWebSocket() {
  if (stopped || !auth.admin?.id) return
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  socket = new WebSocket(`${protocol}//${window.location.host}/ws/${auth.admin.id}`)
  socket.onopen = () => window.dispatchEvent(new Event('merchant-notifications-changed'))
  socket.onclose = () => {
    if (!stopped) reconnectTimer = window.setTimeout(connectWebSocket, 3000)
  }
  socket.onmessage = (event) => {
    try {
      const message = JSON.parse(event.data) as { type?: number; content?: string; orderId?: string; eventId?: string }
      if (message.type !== 1 && message.type !== 2) return
      window.dispatchEvent(new Event('merchant-notifications-changed'))
      if (message.eventId) {
        if (receivedEvents.has(message.eventId)) return
        receivedEvents.add(message.eventId)
        if (receivedEvents.size > 500) receivedEvents.delete(receivedEvents.values().next().value!)
      }
      ElNotification({
        title: message.type === 2 ? '用户催单提醒' : '新订单提醒',
        message: message.content || `订单 ${message.orderId || ''} 状态有更新`,
        type: message.type === 2 ? 'warning' : 'success',
        duration: 6000,
      })
    } catch {
      // Ignore heartbeats and non-business messages.
    }
  }
}

onMounted(connectWebSocket)
onBeforeUnmount(() => {
  stopped = true
  if (reconnectTimer) window.clearTimeout(reconnectTimer)
  socket?.close()
})
</script>

<template>
  <div class="admin-shell" :class="{ collapsed }">
    <aside class="admin-sidebar">
      <div class="sidebar-brand"><BrandLogo :compact="collapsed" light /></div>
      <nav>
        <RouterLink v-for="item in nav" :key="item.to" :to="item.to" :title="item.label">
          <component :is="item.icon" :size="20" />
          <span>{{ item.label }}</span>
        </RouterLink>
      </nav>
      <button class="collapse-button" @click="collapsed = !collapsed">
        <component :is="collapsed ? PanelLeftOpen : PanelLeftClose" :size="18" />
        <span>收起菜单</span>
      </button>
    </aside>
    <section class="admin-main">
      <header class="admin-topbar">
        <div><Menu :size="20" /><strong>{{ pageTitle }}</strong></div>
        <div class="admin-account">
          <span class="avatar">{{ auth.admin?.name?.slice(0, 1) || '管' }}</span>
          <span><strong>{{ auth.admin?.name || '管理员' }}</strong><small>{{ auth.admin?.userName }}</small></span>
          <button title="退出登录" @click="logout"><LogOut :size="18" /></button>
        </div>
      </header>
      <main class="admin-content"><RouterView /></main>
    </section>
  </div>
</template>

<style scoped>
.admin-shell { min-height: 100vh; display: grid; grid-template-columns: 236px 1fr; background: #f4f6f9; transition: .2s; }
.admin-shell.collapsed { grid-template-columns: 78px 1fr; }
.admin-sidebar { position: sticky; top: 0; height: 100vh; display: flex; flex-direction: column; padding: 22px 14px 16px; color: #dce2ec; background: #182130; overflow: hidden; }
.sidebar-brand { height: 54px; padding: 0 7px; }
.admin-sidebar nav { display: grid; gap: 7px; margin-top: 28px; }
.admin-sidebar nav a, .collapse-button { height: 48px; display: flex; align-items: center; gap: 13px; padding: 0 15px; border: 0; border-radius: 13px; color: #aeb7c5; background: transparent; white-space: nowrap; font-size: 14px; }
.admin-sidebar nav a.router-link-active { color: #fff; background: linear-gradient(135deg, rgba(255,116,61,.95), rgba(255,75,49,.95)); box-shadow: 0 9px 22px rgba(255,77,42,.2); }
.collapse-button { margin-top: auto; width: 100%; }
.collapsed .admin-sidebar nav a, .collapsed .collapse-button { padding: 0; justify-content: center; }
.collapsed .admin-sidebar span { display: none; }
.admin-main { min-width: 0; }
.admin-topbar { height: 76px; display: flex; align-items: center; justify-content: space-between; padding: 0 28px; background: rgba(255,255,255,.94); border-bottom: 1px solid #e8ebf0; backdrop-filter: blur(14px); }
.admin-topbar > div:first-child { display: flex; align-items: center; gap: 12px; }
.admin-account { display: flex; align-items: center; gap: 10px; }
.avatar { width: 38px; height: 38px; display: grid; place-items: center; color: #fff; background: #263348; border-radius: 12px; font-weight: 750; }
.admin-account > span:nth-child(2) { display: grid; line-height: 1.2; }
.admin-account small { color: var(--muted); margin-top: 4px; }
.admin-account button { width: 38px; height: 38px; border: 0; border-radius: 11px; color: #697384; background: #f3f5f7; }
.admin-content { padding: 26px; }
@media (max-width: 900px) { .admin-shell { grid-template-columns: 78px 1fr; } .admin-sidebar nav a, .collapse-button { padding: 0; justify-content: center; } .admin-sidebar span { display: none; } .admin-topbar { padding: 0 16px; } .admin-content { padding: 16px; } }
</style>
