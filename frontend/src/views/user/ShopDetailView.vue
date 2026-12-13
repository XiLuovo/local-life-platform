<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, CheckCircle2, Clock3, MapPin, ShieldCheck, Star, Zap } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { userApi } from '@/api/user'
import { assetUrl } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import type { Shop, Voucher, VoucherOrderStatus } from '@/types/api'

const route = useRoute(); const router = useRouter(); const auth = useAuthStore()
const shop = ref<Shop>(); const vouchers = ref<Voucher[]>([]); const loading = ref(true)
const activeOrder = ref<VoucherOrderStatus>(); const seckillLoading = ref<number>(); let pollTimer: number | undefined
const cover = computed(() => shop.value?.images?.split(',')[0]?.trim() || '')
function imageError(event: Event) { (event.target as HTMLImageElement).style.display = 'none' }
function money(value: number) { return (value / 100).toFixed(value % 100 ? 2 : 0) }

async function pollStatus(orderId: string) {
  activeOrder.value = await userApi.seckillStatus(orderId)
  if (activeOrder.value.status === 'PENDING') pollTimer = window.setTimeout(() => pollStatus(orderId), 1500)
  else if (activeOrder.value.status === 'SUCCESS') ElMessage.success('秒杀订单创建成功')
  else ElMessage.error(activeOrder.value.message || '秒杀未成功')
}

async function seckill(voucher: Voucher) {
  if (!auth.isUserLoggedIn) return router.push({ name: 'user-login', query: { redirect: route.fullPath } })
  seckillLoading.value = voucher.id
  try { const orderId = await userApi.seckill(voucher.id); activeOrder.value = { orderId, status: 'PENDING' }; await pollStatus(orderId) }
  finally { seckillLoading.value = undefined }
}

onMounted(async () => { try { [shop.value, vouchers.value] = await Promise.all([userApi.shop(String(route.params.id)), userApi.vouchers(String(route.params.id))]) } finally { loading.value = false } })
onBeforeUnmount(() => pollTimer && window.clearTimeout(pollTimer))
</script>

<template>
  <main class="shop-page">
    <div class="shop-cover image-fallback">
      <img v-if="cover" :src="assetUrl(cover)" :alt="shop?.name" @error="imageError" />
      <button @click="router.back()"><ArrowLeft :size="20" /></button>
      <div class="cover-shade"></div>
    </div>
    <section v-if="shop" class="shop-info">
      <div class="shop-heading"><div><span class="eyebrow">LOCAL FAVORITE</span><h1>{{ shop.name }}</h1></div><span class="rating"><Star :size="16" fill="currentColor" /> {{ ((shop.score || 0) / 10).toFixed(1) }}</span></div>
      <p><MapPin :size="16" />{{ shop.address || shop.area }}</p>
      <div class="shop-meta"><span><Clock3 :size="15" /> {{ shop.openHours || '营业时间以门店为准' }}</span><span>人均 ¥{{ ((shop.avgPrice || 0) / 100).toFixed(0) }}</span><span>已售 {{ shop.sold || 0 }}</span></div>
    </section>
    <section class="voucher-section">
      <div class="section-title"><h2>门店好券</h2><span>领券后到店使用</span></div>
      <div v-if="loading" class="empty-state">优惠加载中…</div>
      <div v-else-if="!vouchers.length" class="surface-card empty-state"><strong>这家店还没有上券</strong>稍后再来看看</div>
      <div v-else class="voucher-list">
        <article v-for="voucher in vouchers" :key="voucher.id" class="voucher-card" :class="{ seckill: voucher.type === 1 }">
          <div class="voucher-price"><small>¥</small><strong>{{ money(voucher.actualValue) }}</strong><span>价值 ¥{{ money(voucher.payValue) }}</span></div>
          <div class="voucher-copy"><span>{{ voucher.type === 1 ? '限时秒杀' : '门店优惠' }}</span><h3>{{ voucher.title }}</h3><p>{{ voucher.subTitle || voucher.rules || '到店出示即可使用' }}</p><small v-if="voucher.type === 1">库存 {{ voucher.stock ?? '--' }} · {{ voucher.endTime || '限时有效' }}</small></div>
          <button v-if="voucher.type === 1" :disabled="seckillLoading === voucher.id" @click="seckill(voucher)"><Zap :size="15" fill="currentColor" />{{ seckillLoading === voucher.id ? '处理中' : '立即抢' }}</button>
          <span v-else class="normal-badge"><ShieldCheck :size="17" />优惠券</span>
        </article>
      </div>
    </section>
    <section v-if="activeOrder" class="status-panel" :class="activeOrder.status.toLowerCase()">
      <component :is="activeOrder.status === 'SUCCESS' ? CheckCircle2 : Zap" :size="24" />
      <div><strong>{{ activeOrder.status === 'PENDING' ? '正在异步创建订单' : activeOrder.status === 'SUCCESS' ? '抢券成功' : '抢券失败' }}</strong><span>{{ activeOrder.message || `订单号 ${activeOrder.orderId}` }}</span></div>
    </section>
  </main>
</template>

<style scoped>
.shop-page { width: min(100%,560px); min-height: 100vh; margin: auto; padding-bottom: 30px; background: #f7f7f8; }
.shop-cover { position: relative; height: 270px; overflow: hidden; }.shop-cover img { width:100%;height:100%;object-fit:cover; }.cover-shade { position:absolute;inset:0;background:linear-gradient(to bottom,rgba(15,20,28,.15),transparent 45%,rgba(15,20,28,.52)); }
.shop-cover button { position:absolute;z-index:3;left:16px;top:18px;width:44px;height:44px;display:grid;place-items:center;border:0;border-radius:15px;background:rgba(255,255,255,.88); }
.shop-info { position:relative;z-index:4;margin:-34px 14px 0;padding:23px;border-radius:24px;background:#fff;box-shadow:var(--shadow); }
.shop-heading { display:flex;justify-content:space-between;gap:10px; }.eyebrow { color:var(--brand);font-size:9px;font-weight:800;letter-spacing:.18em; }.shop-heading h1 { margin:5px 0 0;font-size:25px;letter-spacing:-.04em; }.rating { display:flex;align-items:center;gap:4px;color:#f2a01d;font-weight:800; }
.shop-info > p { display:flex;align-items:flex-start;gap:7px;margin:17px 0;color:#5f6877;font-size:13px; }.shop-meta { display:flex;flex-wrap:wrap;gap:9px 15px;color:#89919d;font-size:11px; }.shop-meta span:first-child{display:flex;gap:5px;align-items:center;}
.voucher-section { padding:28px 14px 10px; }.voucher-list { display:grid;gap:12px; }.voucher-card { position:relative;display:grid;grid-template-columns:90px 1fr auto;align-items:center;gap:14px;padding:17px;border-radius:20px;background:#fff;border:1px solid #eceef1;overflow:hidden; }.voucher-card::before,.voucher-card::after{content:"";position:absolute;left:90px;width:16px;height:16px;border-radius:50%;background:#f7f7f8;}.voucher-card::before{top:-8px}.voucher-card::after{bottom:-8px}
.voucher-card.seckill { background:linear-gradient(135deg,#fff8f2,#fff);border-color:#ffd6c5; }.voucher-price { text-align:center;border-right:1px dashed #e1e3e7; }.voucher-price small{color:var(--brand);font-weight:800}.voucher-price strong{color:var(--brand);font-size:26px}.voucher-price span{display:block;color:#a0a5ad;font-size:9px;margin-top:4px}.voucher-copy>span{color:var(--brand);font-size:9px;font-weight:800;letter-spacing:.12em}.voucher-copy h3{margin:5px 0;font-size:14px}.voucher-copy p,.voucher-copy small{display:block;margin:0;color:#8a919c;font-size:10px;line-height:1.45}.voucher-card button{min-width:70px;height:36px;display:flex;align-items:center;justify-content:center;gap:4px;border:0;border-radius:12px;color:#fff;background:var(--brand);font-size:11px;font-weight:800}.normal-badge{display:grid;place-items:center;gap:3px;color:#8a929f;font-size:9px}
.status-panel { margin:10px 14px;padding:16px;display:flex;align-items:center;gap:12px;border-radius:17px;color:#7c5200;background:#fff4d8; }.status-panel.success{color:#08794c;background:#e5f8ef}.status-panel.failed{color:#a52c27;background:#ffebe9}.status-panel div{display:grid;gap:3px}.status-panel span{font-size:11px;opacity:.75;word-break:break-all}
</style>
