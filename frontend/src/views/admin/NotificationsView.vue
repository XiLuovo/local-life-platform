<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import dayjs from 'dayjs'
import { Bell, Check, CircleDollarSign, RefreshCw, ReceiptText } from 'lucide-vue-next'
import { adminApi } from '@/api/admin'
import type { MerchantNotification, PaymentDailyStatistics } from '@/types/api'

const notifications = ref<MerchantNotification[]>([])
const date = ref(dayjs().format('YYYY-MM-DD'))
const statistics = ref<PaymentDailyStatistics[]>([])
const loading = ref(false)
const moreLoading = ref(false)
const hasMore = ref(false)
const error = ref('')
const marking = ref(new Set<string>())
const daily = computed(() => statistics.value[0])
let timer: number | undefined
let disposed = false

async function refresh() {
  if (loading.value || disposed) return
  if (!date.value) date.value = dayjs().format('YYYY-MM-DD')
  const requestedDate = date.value
  loading.value = true
  try {
    const [notices, stats] = await Promise.all([adminApi.notifications(), adminApi.paymentStatistics(requestedDate)])
    if (disposed) return
    const freshIds = new Set(notices.map((notice) => notice.id))
    const overlaps = notifications.value.some((notice) => freshIds.has(notice.id))
    if (!notifications.value.length || (!overlaps && notices.length === 20)) {
      notifications.value = notices
      hasMore.value = notices.length === 20
    } else {
      notifications.value = [...notices, ...notifications.value.filter((notice) => !freshIds.has(notice.id))]
      if (notices.length < 20) hasMore.value = false
    }
    if (requestedDate === date.value) statistics.value = stats
    error.value = ''
  } catch {
    error.value = '暂时无法更新，请稍后重试。'
  } finally {
    loading.value = false
    if (!disposed && requestedDate !== date.value) void refresh()
  }
}

async function loadMore() {
  const last = notifications.value[notifications.value.length - 1]
  if (!last || moreLoading.value) return
  moreLoading.value = true
  try {
    const older = await adminApi.notifications(last.id)
    const seen = new Set(notifications.value.map((notice) => notice.id))
    notifications.value.push(...older.filter((notice) => !seen.has(notice.id)))
    hasMore.value = older.length === 20
  } finally {
    moreLoading.value = false
  }
}

async function markRead(notice: MerchantNotification) {
  if (notice.readAt || marking.value.has(notice.id)) return
  marking.value.add(notice.id)
  try {
    await adminApi.readNotification(notice.id)
    const current = notifications.value.find((item) => item.id === notice.id)
    if (current) current.readAt = dayjs().format('YYYY-MM-DD HH:mm')
  } finally {
    marking.value.delete(notice.id)
  }
}

onMounted(() => {
  void refresh()
  timer = window.setInterval(() => { if (!document.hidden) void refresh() }, 15000)
  window.addEventListener('merchant-notifications-changed', refresh)
})
onBeforeUnmount(() => {
  disposed = true
  if (timer) window.clearInterval(timer)
  window.removeEventListener('merchant-notifications-changed', refresh)
})
</script>

<template>
  <div class="notifications-page">
    <header class="page-heading">
      <div><span>MESSAGES</span><h1>消息中心</h1><p>查看支付通知与每日支付汇总，离线期间的消息也会保留。</p></div>
      <button class="refresh-button" :disabled="loading" @click="refresh"><RefreshCw :size="16" />刷新</button>
    </header>

    <section class="surface-card payment-summary">
      <div class="summary-heading"><h2>支付汇总</h2><label>统计日期 <input v-model="date" type="date" @change="refresh" /></label></div>
      <div class="summary-values">
        <div><span class="metric-icon"><ReceiptText :size="22" /></span><span><small>累计支付单量</small><strong>{{ daily?.paidOrderCount ?? 0 }}<em>单</em></strong></span></div>
        <div><span class="metric-icon money"><CircleDollarSign :size="22" /></span><span><small>累计支付金额</small><strong>¥{{ Number(daily?.paidAmount ?? 0).toFixed(2) }}</strong></span></div>
      </div>
      <p class="summary-note">按北京时间统计支付发生日；退款不抵扣此处累计金额。汇总可能稍有延迟。</p>
    </section>

    <section class="surface-card inbox">
      <div class="inbox-heading"><h2><Bell :size="19" />订单通知</h2><span>每 15 秒自动更新</span></div>
      <p v-if="error" class="error-message" role="alert">{{ error }}</p>
      <p v-if="loading && !notifications.length" class="empty-state">正在加载通知…</p>
      <div v-else-if="!notifications.length && !error" class="empty-state"><Bell :size="32" /><strong>暂无订单通知</strong><span>顾客支付后，新订单提醒会显示在这里。</span></div>
      <article v-for="notice in notifications" :key="notice.id" class="notice-row" :class="{ unread: !notice.readAt }">
        <span class="notice-dot" aria-hidden="true"></span>
        <div class="notice-copy"><div><strong>订单支付成功</strong><time>{{ notice.createdAt }}</time></div><p>{{ notice.content }}</p><RouterLink :to="{ path: '/admin/orders', query: { number: notice.orderNumber } }">查看订单</RouterLink></div>
        <button :disabled="!!notice.readAt || marking.has(notice.id)" class="read-button" @click="markRead(notice)"><Check :size="15" />{{ notice.readAt ? '已读' : '标为已读' }}</button>
      </article>
      <button v-if="hasMore" class="load-more" :disabled="moreLoading" @click="loadMore">{{ moreLoading ? '加载中…' : '查看更早通知' }}</button>
    </section>
  </div>
</template>

<style scoped>
.notifications-page{max-width:1100px;margin:auto}.page-heading{display:flex;align-items:center;justify-content:space-between;gap:20px;margin-bottom:24px}.page-heading>div>span{color:var(--brand);font-size:9px;font-weight:800;letter-spacing:.2em}.page-heading h1{margin:7px 0 8px;font-size:30px;letter-spacing:-.04em}.page-heading p{margin:0;color:var(--muted);font-size:13px}.refresh-button,.read-button,.load-more{display:flex;align-items:center;justify-content:center;gap:6px;border:1px solid #e5e7eb;border-radius:10px;background:white;color:var(--ink);cursor:pointer}.refresh-button{padding:10px 15px}.refresh-button:disabled,.read-button:disabled,.load-more:disabled{cursor:default;opacity:.55}.payment-summary{padding:24px;margin-bottom:20px}.summary-heading{display:flex;align-items:center;justify-content:space-between;gap:12px}.summary-heading h2,.inbox-heading h2{margin:0;font-size:18px}.summary-heading label{display:flex;align-items:center;gap:10px;font-size:12px;color:var(--muted)}.summary-heading input{padding:8px 10px;border:1px solid #e1e5ea;border-radius:9px;background:white;color:var(--ink)}.summary-values{display:grid;grid-template-columns:1fr 1fr;gap:24px;margin-top:24px}.summary-values>div{display:flex;align-items:center;gap:15px}.metric-icon{width:48px;height:48px;display:grid;place-items:center;border-radius:15px;background:#eaf2ff;color:#3977df}.metric-icon.money{background:#fff0e9;color:#ee5d2b}.summary-values small{display:block;color:var(--muted);font-size:12px}.summary-values strong{display:block;margin-top:5px;font-size:28px}.summary-values em{margin-left:7px;font-size:12px;font-weight:500;font-style:normal;color:var(--muted)}.summary-note{margin:22px 0 0;color:var(--muted);font-size:11px;line-height:1.6}.inbox{overflow:hidden}.inbox-heading{display:flex;align-items:center;justify-content:space-between;padding:23px 24px;border-bottom:1px solid #eef0f3}.inbox-heading h2{display:flex;align-items:center;gap:9px}.inbox-heading>span{color:var(--muted);font-size:11px}.notice-row{display:flex;align-items:flex-start;gap:12px;padding:22px 24px;border-bottom:1px solid #eef0f3}.notice-row.unread{background:#fffaf7}.notice-dot{flex-shrink:0;width:7px;height:7px;margin-top:6px;border-radius:50%;background:#dce1e7}.unread .notice-dot{background:var(--brand)}.notice-copy{flex:1;min-width:0}.notice-copy>div{display:flex;align-items:center;justify-content:space-between;gap:15px}.notice-copy strong{font-size:13px}.notice-copy time{color:var(--muted);font-size:11px}.notice-copy p{margin:8px 0 10px;overflow-wrap:anywhere;font-size:13px;color:#727b89}.notice-copy a{color:var(--brand);font-size:12px;text-decoration:none}.read-button{padding:7px 10px;margin-left:12px;font-size:11px;white-space:nowrap}.empty-state{display:flex;flex-direction:column;align-items:center;gap:13px;padding:55px 20px;color:var(--muted);font-size:13px}.empty-state strong{color:var(--ink);font-size:15px}.error-message{margin:18px 24px;color:#c13e30;font-size:13px}.load-more{padding:10px 18px;margin:18px auto;font-size:12px}@media(max-width:700px){.page-heading{align-items:flex-start}.page-heading h1{font-size:25px}.summary-heading{align-items:flex-start;flex-direction:column}.summary-values{grid-template-columns:1fr;gap:20px}.notice-row{padding:18px 15px;gap:8px}.notice-copy>div{align-items:flex-start;flex-direction:column;gap:6px}.read-button{margin-left:0}.inbox-heading{padding:20px 15px}.inbox-heading>span{font-size:9px}}
.refresh-button{white-space:nowrap;flex-shrink:0}.page-heading>div{min-width:0}
</style>
