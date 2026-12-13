<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { BellRing, RotateCcw, ShoppingBag } from 'lucide-vue-next'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { userApi } from '@/api/user'
import type { Order } from '@/types/api'

const router=useRouter();const orders=ref<Order[]>([]);const loading=ref(true);const activeStatus=ref<number|undefined>()
const tabs=[{label:'全部',value:undefined},{label:'待付款',value:1},{label:'待接单',value:2},{label:'配送中',value:4},{label:'已完成',value:5}]
const statusMap:Record<number,{label:string,className:string}>={1:{label:'待付款',className:'warning'},2:{label:'待接单',className:'warning'},3:{label:'制作中',className:'info'},4:{label:'配送中',className:'info'},5:{label:'已完成',className:'success'},6:{label:'已取消',className:'muted'}}
async function load(){loading.value=true;try{orders.value=(await userApi.orders(1,20,activeStatus.value)).records}finally{loading.value=false}}
async function cancel(order:Order){await ElMessageBox.confirm('确认取消这个订单吗？','取消订单',{type:'warning'});await userApi.cancelOrder(order.id);ElMessage.success('订单已取消');await load()}
async function repeat(order:Order){await userApi.repeatOrder(order.id);ElMessage.success('商品已重新加入购物车');router.push('/menu')}
async function remind(order:Order){await userApi.remindOrder(order.id);ElMessage.success('已经帮你催促商家')}
watch(activeStatus,load);onMounted(load)
</script>

<template><div class="orders-page"><section class="orders-header"><span>MY ORDERS</span><h1>我的订单</h1><p>每一份期待，都在路上。</p></section><div class="order-tabs"><button v-for="tab in tabs" :key="String(tab.value)" :class="{active:activeStatus===tab.value}" @click="activeStatus=tab.value">{{tab.label}}</button></div><section class="order-list"><div v-if="loading" class="empty-state">订单加载中…</div><div v-else-if="!orders.length" class="surface-card empty-state"><ShoppingBag :size="34"/><strong>这里还没有订单</strong>去点餐页挑选喜欢的菜品</div><article v-for="order in orders" :key="order.id" class="order-card surface-card"><header><span>订单 {{order.number}}</span><strong :class="statusMap[order.status]?.className">{{statusMap[order.status]?.label||'未知状态'}}</strong></header><div class="order-main"><div><h3>{{order.orderDishes||'本地生活外卖订单'}}</h3><p>{{order.orderTime}} · {{order.consignee}}</p></div><strong>¥{{Number(order.amount).toFixed(2)}}</strong></div><footer><button v-if="[1,2].includes(order.status)" @click="cancel(order)">取消订单</button><button v-if="[2,3].includes(order.status)" @click="remind(order)"><BellRing :size="15"/>催一下</button><button v-if="[5,6].includes(order.status)" class="primary" @click="repeat(order)"><RotateCcw :size="15"/>再来一单</button></footer></article></section></div></template>

<style scoped>
.orders-header{padding:28px 20px 18px;background:#fff}.orders-header>span{color:var(--brand);font-size:10px;font-weight:800;letter-spacing:.2em}.orders-header h1{margin:6px 0 4px;font-size:28px}.orders-header p{margin:0;color:var(--muted);font-size:12px}.order-tabs{display:flex;gap:8px;padding:13px 14px;overflow:auto;background:#fff}.order-tabs button{height:36px;padding:0 15px;border:0;border-radius:999px;color:#7f8793;background:#f3f4f6;white-space:nowrap;font-size:11px}.order-tabs button.active{color:#fff;background:#202938;font-weight:700}.order-list{padding:14px}.order-card{margin-bottom:13px;padding:18px}.order-card header{display:flex;justify-content:space-between;padding-bottom:13px;border-bottom:1px solid #eff0f2;color:#8e95a0;font-size:10px}.order-card header strong{font-size:11px}.warning{color:#e58a00}.info{color:#3478d4}.success{color:#149663}.muted{color:#9ca2ac}.order-main{display:flex;justify-content:space-between;gap:10px;padding:17px 0}.order-main h3{max-width:330px;margin:0;font-size:14px;line-height:1.5}.order-main p{margin:7px 0 0;color:#999fa8;font-size:10px}.order-main>strong{color:var(--ink);font-size:17px}.order-card footer{display:flex;justify-content:flex-end;gap:8px}.order-card footer button{height:35px;display:flex;align-items:center;gap:4px;padding:0 13px;border:1px solid #e5e7eb;border-radius:11px;color:#68717f;background:#fff;font-size:10px}.order-card footer button.primary{border-color:#ffd1c1;color:var(--brand);background:#fff4ef}
</style>
