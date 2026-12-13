<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Heart, Image, MessageCircle, Sparkles } from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { userApi } from '@/api/user'
import { assetUrl } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import type { Blog } from '@/types/api'

const router=useRouter();const auth=useAuthStore();const blogs=ref<Blog[]>([]);const loading=ref(true)
function images(value?:string){return (value||'').split(',').map(v=>v.trim()).filter(Boolean).slice(0,3)}
function imageError(event:Event){(event.target as HTMLImageElement).style.display='none'}
async function load(){loading.value=true;try{blogs.value=await userApi.hotBlogs()}finally{loading.value=false}}
async function like(blog:Blog){if(!auth.isUserLoggedIn)return router.push({name:'user-login',query:{redirect:'/community'}});await userApi.likeBlog(blog.id);blog.isLike=!blog.isLike;blog.liked=Math.max(0,(blog.liked||0)+(blog.isLike?1:-1));ElMessage.success(blog.isLike?'已点赞':'已取消点赞')}
onMounted(load)
</script>

<template><div class="community-page"><section class="community-hero"><span><Sparkles :size="15"/>CITY STORIES</span><h1>发现生活里<br/>值得记住的小事</h1><p>热门探店、真实分享，以及邻里之间的温度。</p></section><section class="feed"><div class="section-title"><h2>今日热门</h2><span>按热度推荐</span></div><div v-if="loading" class="empty-state">内容加载中…</div><div v-else-if="!blogs.length" class="surface-card empty-state"><strong>还没有人发布内容</strong>第一篇城市故事等你来写</div><article v-for="blog in blogs" :key="blog.id" class="blog-card surface-card"><header><span class="author-avatar">{{(blog.name||'邻').slice(0,1)}}</span><div><strong>{{blog.name||'邻里用户'}}</strong><small>{{blog.createTime||'刚刚发布'}}</small></div><span class="hot">热门</span></header><h3>{{blog.title}}</h3><p>{{blog.content}}</p><div v-if="images(blog.images).length" class="blog-images" :class="`count-${images(blog.images).length}`"><div v-for="url in images(blog.images)" :key="url" class="image-fallback"><img :src="assetUrl(url)" @error="imageError"/></div></div><div v-else class="text-cover"><Image :size="24"/><span>城市生活灵感</span></div><footer><button :class="{liked:blog.isLike}" @click="like(blog)"><Heart :size="18" :fill="blog.isLike?'currentColor':'none'"/>{{blog.liked||0}}</button><span><MessageCircle :size="17"/>{{blog.comments||0}}</span></footer></article></section></div></template>

<style scoped>
.community-hero{margin:12px 14px 4px;padding:28px 23px;border-radius:27px;color:#fff;background:linear-gradient(145deg,#202939,#303d50);overflow:hidden}.community-hero>span{display:flex;align-items:center;gap:6px;color:#ffb69c;font-size:10px;font-weight:800;letter-spacing:.18em}.community-hero h1{margin:15px 0 10px;font-size:30px;line-height:1.15;letter-spacing:-.05em}.community-hero p{margin:0;color:#aeb7c5;font-size:12px;line-height:1.6}.feed{padding:22px 14px}.blog-card{margin-bottom:14px;padding:18px}.blog-card header{display:flex;align-items:center;gap:10px}.author-avatar{width:40px;height:40px;display:grid;place-items:center;border-radius:14px;color:#fff;background:linear-gradient(135deg,#ff7c43,#ff5267);font-weight:800}.blog-card header div{display:grid;gap:4px}.blog-card header small{color:#9ca2ac;font-size:9px}.hot{margin-left:auto;padding:5px 8px;border-radius:999px;color:var(--brand);background:var(--brand-soft);font-size:9px;font-weight:800}.blog-card h3{margin:17px 0 8px;font-size:18px}.blog-card>p{margin:0 0 14px;color:#6e7684;font-size:12px;line-height:1.7}.blog-images{display:grid;grid-template-columns:repeat(3,1fr);gap:5px;border-radius:16px;overflow:hidden}.blog-images.count-1{grid-template-columns:1fr}.blog-images>div{height:120px}.blog-images.count-1>div{height:220px}.blog-images img{width:100%;height:100%;object-fit:cover}.text-cover{height:120px;display:grid;place-items:center;align-content:center;gap:8px;border-radius:16px;color:#9a603f;background:linear-gradient(135deg,#ffeadf,#fff4e3);font-size:11px}.blog-card footer{display:flex;gap:20px;margin-top:14px;color:#8d949f}.blog-card footer button,.blog-card footer span{display:flex;align-items:center;gap:5px;border:0;background:transparent;color:inherit;font-size:11px}.blog-card footer button.liked{color:#ef4054}
</style>
