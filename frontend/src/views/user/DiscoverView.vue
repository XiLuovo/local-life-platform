<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ArrowRight, Clock3, MapPin, Search, Star, TicketPercent } from 'lucide-vue-next'
import { userApi } from '@/api/user'
import { assetUrl } from '@/api/http'
import type { Shop, ShopType } from '@/types/api'

const shopTypes = ref<ShopType[]>([])
const shops = ref<Shop[]>([])
const activeType = ref<number>()
const query = ref('')
const loading = ref(true)
const shopOpen = ref<number | null>(null)

function firstImage(value?: string) { return value?.split(',')[0]?.trim() || '' }
function imageError(event: Event) { (event.target as HTMLImageElement).style.display = 'none' }

async function loadShops(typeId?: number) {
  loading.value = true
  try {
    shops.value = typeId ? await userApi.shopsByType(typeId) : await userApi.searchShops(query.value)
  } catch {
    shops.value = []
  } finally { loading.value = false }
}

async function selectType(id: number) { activeType.value = id; await loadShops(id) }
async function search() { activeType.value = undefined; await loadShops() }

onMounted(async () => {
  loading.value = true
  try {
    const [types, status] = await Promise.all([userApi.shopTypes(), userApi.shopStatus()])
    shopTypes.value = types
    shopOpen.value = status
    if (types[0]) await selectType(types[0].id)
    else await loadShops()
  } catch {
    shopTypes.value = []
    shops.value = []
  } finally { loading.value = false }
})
</script>

<template>
  <div class="discover-page">
    <section class="hero brand-gradient">
      <div class="hero__eyebrow"><MapPin :size="15" /> 城市好店，离你更近</div>
      <h1>今天，去附近<br />发现点新鲜的。</h1>
      <p>精选门店、限时好券，还有值得分享的生活灵感。</p>
      <form class="search-box" @submit.prevent="search">
        <Search :size="20" /><input v-model.trim="query" placeholder="搜索店铺名称" /><button>搜索</button>
      </form>
      <div class="hero__orb orb-one"></div><div class="hero__orb orb-two"></div>
    </section>

    <section class="quick-cards">
      <RouterLink to="/menu" class="quick-card quick-card--dark">
        <span><strong>外卖点餐</strong><small>{{ shopOpen === 1 ? '门店营业中 · 即刻下单' : '查看今日菜单' }}</small></span><ArrowRight :size="20" />
      </RouterLink>
      <div class="quick-card quick-card--light"><TicketPercent :size="22" /><span><strong>限时秒杀</strong><small>进店抢超值券</small></span></div>
    </section>

    <section class="content-section">
      <div class="section-title"><h2>探索分类</h2><span>找到你喜欢的味道</span></div>
      <div class="type-scroller">
        <button v-for="type in shopTypes" :key="type.id" :class="{ active: activeType === type.id }" @click="selectType(type.id)">
          <span class="type-icon"><img v-if="type.icon" :src="assetUrl(type.icon)" @error="imageError" /><span v-else>{{ type.name.slice(0,1) }}</span></span>
          {{ type.name }}
        </button>
      </div>
    </section>

    <section class="content-section shops-section">
      <div class="section-title"><h2>附近好店</h2><span>{{ shops.length }} 家推荐</span></div>
      <div v-if="loading" class="shop-skeleton" v-for="n in 3" :key="n"></div>
      <div v-else-if="!shops.length" class="surface-card empty-state"><strong>暂时没有找到门店</strong>换个关键词或分类试试看</div>
      <div v-else class="shop-list">
        <RouterLink v-for="shop in shops" :key="shop.id" :to="`/shop/${shop.id}`" class="shop-card surface-card">
          <div class="shop-card__image image-fallback">
            <img v-if="firstImage(shop.images)" :src="assetUrl(firstImage(shop.images))" :alt="shop.name" @error="imageError" />
            <span class="distance">{{ shop.distance ? `${shop.distance.toFixed(1)} km` : shop.area || '附近' }}</span>
          </div>
          <div class="shop-card__body">
            <div><h3>{{ shop.name }}</h3><span class="score"><Star :size="14" fill="currentColor" /> {{ ((shop.score || 0) / 10).toFixed(1) }}</span></div>
            <p>{{ shop.address || '城市精选门店' }}</p>
            <div class="meta"><span>人均 ¥{{ ((shop.avgPrice || 0) / 100).toFixed(0) }}</span><span>已售 {{ shop.sold || 0 }}</span><span><Clock3 :size="13" /> {{ shop.openHours || '营业时间见店内' }}</span></div>
          </div>
        </RouterLink>
      </div>
    </section>
  </div>
</template>

<style scoped>
.discover-page { overflow: hidden; }
.hero { position: relative; margin: 12px 14px 0; padding: 30px 24px 26px; border-radius: 28px; color: #fff; overflow: hidden; box-shadow: 0 18px 38px rgba(255, 79, 48, .23); }
.hero__eyebrow { display: flex; align-items: center; gap: 6px; position: relative; z-index: 2; font-size: 12px; font-weight: 700; opacity: .88; }
.hero h1 { position: relative; z-index: 2; margin: 17px 0 10px; font-size: 36px; line-height: 1.1; letter-spacing: -.05em; }
.hero > p { position: relative; z-index: 2; margin: 0; max-width: 320px; color: rgba(255,255,255,.76); font-size: 13px; line-height: 1.6; }
.search-box { position: relative; z-index: 2; height: 51px; display: flex; align-items: center; gap: 10px; margin-top: 25px; padding-left: 15px; border-radius: 16px; background: #fff; color: #9aa0aa; box-shadow: 0 12px 24px rgba(124,28,12,.15); }
.search-box input { min-width: 0; flex: 1; border: 0; outline: 0; color: var(--ink); }
.search-box button { align-self: stretch; border: 0; border-radius: 13px; margin: 4px; padding: 0 17px; color: #fff; background: #202939; font-weight: 700; }
.hero__orb { position: absolute; border-radius: 50%; background: rgba(255,255,255,.11); }
.orb-one { width: 170px; height: 170px; right: -65px; top: -58px; }
.orb-two { width: 95px; height: 95px; right: 34px; bottom: -51px; }
.quick-cards { display: grid; grid-template-columns: 1.2fr .8fr; gap: 11px; padding: 14px; }
.quick-card { min-height: 82px; display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 17px; border-radius: 20px; }
.quick-card span { display: grid; gap: 5px; }.quick-card strong { font-size: 15px; }.quick-card small { font-size: 11px; opacity: .66; }
.quick-card--dark { color: #fff; background: #202938; }.quick-card--light { justify-content: flex-start; color: #7c3d16; background: #fff0df; }
.content-section { padding: 14px; }
.type-scroller { display: flex; gap: 9px; overflow-x: auto; padding: 2px 0 6px; scrollbar-width: none; }
.type-scroller button { min-width: 78px; min-height: 88px; display: grid; place-items: center; align-content: center; gap: 7px; border: 1px solid var(--line); border-radius: 18px; color: #717987; background: #fff; font-size: 12px; }
.type-scroller button.active { border-color: #ffb397; color: var(--brand); background: #fff5f0; box-shadow: 0 8px 17px rgba(255,93,48,.09); }
.type-icon { width: 39px; height: 39px; display: grid; place-items: center; border-radius: 13px; background: #f7f7f8; overflow: hidden; font-weight: 800; }.type-icon img { width: 100%; height: 100%; object-fit: cover; }
.shops-section { padding-bottom: 30px; }.shop-list { display: grid; gap: 13px; }
.shop-card { display: grid; grid-template-columns: 126px 1fr; padding: 10px; color: inherit; }
.shop-card__image { position: relative; min-height: 116px; border-radius: 15px; overflow: hidden; }.shop-card__image img { width: 100%; height: 100%; object-fit: cover; }
.distance { position: absolute; left: 8px; bottom: 8px; padding: 5px 8px; border-radius: 999px; color: #fff; background: rgba(22,30,43,.72); font-size: 10px; backdrop-filter: blur(6px); }
.shop-card__body { min-width: 0; padding: 4px 4px 4px 13px; }.shop-card__body > div:first-child { display: flex; justify-content: space-between; gap: 8px; }
.shop-card h3 { margin: 0; font-size: 16px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }.score { display: flex; align-items: center; gap: 3px; color: #f29b22; font-size: 12px; font-weight: 750; }
.shop-card p { margin: 9px 0 12px; color: var(--muted); font-size: 11px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.meta { display: flex; flex-wrap: wrap; gap: 7px 12px; color: #8a919d; font-size: 10px; }.meta span:last-child { display: flex; align-items: center; gap: 4px; }
.shop-skeleton { height: 136px; margin-bottom: 12px; border-radius: 20px; background: linear-gradient(90deg,#eee 25%,#f6f6f6 37%,#eee 63%); background-size: 400% 100%; animation: shine 1.4s infinite; }
@keyframes shine { from { background-position: 100% 0; } to { background-position: 0 0; } }
</style>
