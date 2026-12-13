<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Minus, Plus, ShoppingBag, Trash2, UtensilsCrossed } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { userApi } from '@/api/user'
import { assetUrl } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import type { CartItem, Category, Dish, Setmeal } from '@/types/api'

const router = useRouter(); const auth = useAuthStore()
const mode = ref<1 | 2>(1); const categories = ref<Category[]>([]); const activeCategory = ref<number>()
const dishes = ref<Dish[]>([]); const setmeals = ref<Setmeal[]>([]); const cart = ref<CartItem[]>([])
const loading = ref(false); const cartVisible = ref(false)
const cartCount = computed(() => cart.value.reduce((sum, item) => sum + item.number, 0))
const cartTotal = computed(() => cart.value.reduce((sum, item) => sum + Number(item.amount) * item.number, 0))
const countOf = (id: number, type: 'dish' | 'setmeal') => cart.value.filter((item) => type === 'dish' ? item.dishId === id : item.setmealId === id).reduce((sum,item)=>sum+item.number,0)
function imageError(event: Event) { (event.target as HTMLImageElement).style.display = 'none' }

async function loadCategories() {
  if (!auth.isUserLoggedIn) return
  categories.value = await userApi.categories(mode.value)
  activeCategory.value = categories.value[0]?.id
}
async function loadProducts() {
  if (!activeCategory.value) return
  loading.value = true
  try {
    if (mode.value === 1) dishes.value = await userApi.dishes(activeCategory.value)
    else setmeals.value = await userApi.setmeals(activeCategory.value)
  } finally { loading.value = false }
}
async function loadCart() { if (auth.isUserLoggedIn) cart.value = await userApi.cart() }
async function add(id: number, type: 'dish' | 'setmeal') { await userApi.addCart(type === 'dish' ? { dishId: id } : { setmealId: id }); await loadCart() }
async function sub(item: CartItem) { await userApi.subCart({ dishId: item.dishId, setmealId: item.setmealId, dishFlavor: item.dishFlavor }); await loadCart() }
async function clearCart() { await userApi.clearCart(); await loadCart(); cartVisible.value = false; ElMessage.success('购物车已清空') }
async function switchMode(value: 1 | 2) { mode.value = value; await loadCategories(); await loadProducts() }

watch(activeCategory, loadProducts)
onMounted(async () => { if (auth.isUserLoggedIn) { await Promise.all([loadCategories(), loadCart()]) } })
</script>

<template>
  <div class="menu-page">
    <section class="menu-hero">
      <span>DAILY KITCHEN</span><h1>今天想吃点什么？</h1><p>现点现做，热气腾腾送到你手里。</p>
      <div class="mode-switch"><button :class="{active:mode===1}" @click="switchMode(1)">单点菜品</button><button :class="{active:mode===2}" @click="switchMode(2)">省心套餐</button></div>
    </section>

    <section v-if="!auth.isUserLoggedIn" class="login-gate surface-card">
      <span><UtensilsCrossed :size="30" /></span><h2>登录后查看今日菜单</h2><p>点餐、购物车与订单都需要用户身份。</p><button class="primary-button" @click="router.push({name:'user-login',query:{redirect:'/menu'}})">手机号登录</button>
    </section>

    <section v-else class="menu-workspace">
      <aside class="category-list"><button v-for="category in categories" :key="category.id" :class="{active:activeCategory===category.id}" @click="activeCategory=category.id">{{ category.name }}</button></aside>
      <div class="product-list">
        <div v-if="loading" class="empty-state">菜单加载中…</div>
        <template v-else-if="mode===1">
          <article v-for="dish in dishes" :key="dish.id" class="product-card">
            <div class="product-image image-fallback"><img v-if="dish.image" :src="assetUrl(dish.image)" :alt="dish.name" @error="imageError" /></div>
            <div class="product-copy"><h3>{{ dish.name }}</h3><p>{{ dish.description || '用心烹饪的今日好味道' }}</p><div><strong>¥{{ Number(dish.price).toFixed(2) }}</strong><span v-if="countOf(dish.id,'dish')">×{{ countOf(dish.id,'dish') }}</span><button @click="add(dish.id,'dish')"><Plus :size="17" /></button></div></div>
          </article>
          <div v-if="!dishes.length" class="empty-state"><strong>这个分类还没有菜品</strong>去看看其他分类吧</div>
        </template>
        <template v-else>
          <article v-for="item in setmeals" :key="item.id" class="product-card">
            <div class="product-image image-fallback"><img v-if="item.image" :src="assetUrl(item.image)" :alt="item.name" @error="imageError" /></div>
            <div class="product-copy"><h3>{{ item.name }}</h3><p>{{ item.description || '营养搭配，选择更轻松' }}</p><div><strong>¥{{ Number(item.price).toFixed(2) }}</strong><span v-if="countOf(item.id,'setmeal')">×{{ countOf(item.id,'setmeal') }}</span><button @click="add(item.id,'setmeal')"><Plus :size="17" /></button></div></div>
          </article>
          <div v-if="!setmeals.length" class="empty-state"><strong>这个分类还没有套餐</strong>去看看单点菜品吧</div>
        </template>
      </div>
    </section>

    <div v-if="auth.isUserLoggedIn && cartCount" class="cart-bar">
      <button class="cart-icon" @click="cartVisible=true"><ShoppingBag :size="22" /><span>{{ cartCount }}</span></button>
      <div @click="cartVisible=true"><strong>¥{{ cartTotal.toFixed(2) }}</strong><small>另需打包配送费用</small></div>
      <button class="checkout-button" @click="router.push('/checkout')">去结算</button>
    </div>

    <el-drawer v-model="cartVisible" title="购物车" direction="btt" size="64%" class="cart-drawer">
      <div class="drawer-actions"><span>共 {{ cartCount }} 件商品</span><button @click="clearCart"><Trash2 :size="15" /> 清空</button></div>
      <div class="cart-items"><div v-for="item in cart" :key="item.id" class="cart-item"><div class="cart-thumb image-fallback"><img v-if="item.image" :src="assetUrl(item.image)" @error="imageError" /></div><div><strong>{{ item.name }}</strong><small>{{ item.dishFlavor || '标准规格' }}</small></div><span>¥{{ Number(item.amount).toFixed(2) }}</span><div class="stepper"><button @click="sub(item)"><Minus :size="14" /></button><b>{{ item.number }}</b><button @click="add((item.dishId||item.setmealId)!,item.dishId?'dish':'setmeal')"><Plus :size="14" /></button></div></div></div>
      <button class="primary-button drawer-checkout" @click="router.push('/checkout');cartVisible=false">合计 ¥{{ cartTotal.toFixed(2) }} · 去结算</button>
    </el-drawer>
  </div>
</template>

<style scoped>
.menu-page { min-height:100%;background:#f7f7f8; }.menu-hero{padding:27px 20px 20px;background:#fff}.menu-hero>span{color:var(--brand);font-size:10px;font-weight:800;letter-spacing:.2em}.menu-hero h1{margin:7px 0 7px;font-size:27px;letter-spacing:-.04em}.menu-hero p{margin:0;color:var(--muted);font-size:12px}.mode-switch{display:grid;grid-template-columns:1fr 1fr;margin-top:20px;padding:4px;border-radius:14px;background:#f2f3f5}.mode-switch button{height:39px;border:0;border-radius:11px;color:#7a8290;background:transparent;font-weight:700}.mode-switch button.active{color:var(--ink);background:#fff;box-shadow:0 4px 12px rgba(25,32,45,.08)}
.login-gate{margin:22px 14px;padding:42px 24px;text-align:center}.login-gate>span{width:64px;height:64px;margin:auto;display:grid;place-items:center;border-radius:22px;color:var(--brand);background:var(--brand-soft)}.login-gate h2{margin:18px 0 8px}.login-gate p{margin:0 0 22px;color:var(--muted);font-size:13px}
.menu-workspace{display:grid;grid-template-columns:92px 1fr;min-height:540px}.category-list{padding:10px 0;background:#f0f1f3}.category-list button{width:100%;min-height:56px;padding:8px;border:0;color:#767e8b;background:transparent;font-size:12px}.category-list button.active{position:relative;color:var(--ink);background:#fff;font-weight:750}.category-list button.active::before{content:"";position:absolute;left:0;top:17px;width:4px;height:22px;border-radius:0 4px 4px 0;background:var(--brand)}
.product-list{padding:10px;background:#fff}.product-card{display:grid;grid-template-columns:92px 1fr;gap:12px;padding:12px 0;border-bottom:1px solid #f0f1f3}.product-image{height:92px;border-radius:16px;overflow:hidden}.product-image img{width:100%;height:100%;object-fit:cover}.product-copy{min-width:0}.product-copy h3{margin:3px 0 7px;font-size:15px}.product-copy p{height:34px;margin:0;color:#9399a3;font-size:10px;line-height:1.6;overflow:hidden}.product-copy>div{display:flex;align-items:center;margin-top:8px}.product-copy strong{color:#e94d1d;font-size:16px}.product-copy span{margin-left:auto;color:#9ca2ac;font-size:11px}.product-copy button{width:30px;height:30px;margin-left:7px;display:grid;place-items:center;border:0;border-radius:10px;color:#fff;background:var(--brand)}
.cart-bar{position:fixed;z-index:25;left:50%;bottom:76px;width:min(calc(100% - 28px),532px);min-height:62px;transform:translateX(-50%);display:flex;align-items:center;padding:8px 8px 8px 13px;border-radius:19px;color:#fff;background:#202938;box-shadow:0 14px 32px rgba(23,31,44,.26)}.cart-icon{position:relative;width:43px;height:43px;display:grid;place-items:center;border:0;border-radius:14px;color:#fff;background:var(--brand)}.cart-icon span{position:absolute;right:-5px;top:-6px;min-width:18px;height:18px;padding:0 4px;display:grid;place-items:center;border-radius:999px;color:var(--brand);background:#fff;font-size:9px;font-weight:800}.cart-bar>div{display:grid;gap:2px;margin-left:11px}.cart-bar>div strong{font-size:17px}.cart-bar>div small{color:#9ca6b5;font-size:9px}.checkout-button{align-self:stretch;margin-left:auto;padding:0 18px;border:0;border-radius:14px;color:#fff;background:var(--brand);font-weight:800}
.drawer-actions{display:flex;justify-content:space-between;color:#828995;font-size:12px}.drawer-actions button{display:flex;align-items:center;gap:5px;border:0;color:#858c98;background:transparent}.cart-items{margin:12px 0 80px}.cart-item{display:grid;grid-template-columns:48px 1fr auto auto;align-items:center;gap:10px;padding:10px 0;border-bottom:1px solid #eef0f2}.cart-thumb{width:48px;height:48px;border-radius:13px;overflow:hidden}.cart-thumb img{width:100%;height:100%;object-fit:cover}.cart-item>div:nth-child(2){display:grid;gap:5px}.cart-item small{color:#9ba1aa;font-size:10px}.cart-item>span{color:#e74f25;font-weight:750;font-size:13px}.stepper{display:flex;align-items:center;gap:7px}.stepper button{width:27px;height:27px;display:grid;place-items:center;border:1px solid #e5e7eb;border-radius:9px;background:#fff}.drawer-checkout{position:absolute;left:20px;right:20px;bottom:20px;width:calc(100% - 40px)}
</style>
