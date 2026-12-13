<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, KeyRound, Smartphone } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import BrandLogo from '@/components/BrandLogo.vue'
import { userApi } from '@/api/user'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const phone = ref('13800138000')
const code = ref('')
const loading = ref(false)
const countdown = ref(0)
let timer: number | undefined
const validPhone = computed(() => /^1[3-9]\d{9}$/.test(phone.value))

async function sendCode() {
  if (!validPhone.value || countdown.value) return
  await userApi.sendCode(phone.value)
  ElMessage.success('验证码已发送。本地开发请使用服务端配置的固定验证码')
  countdown.value = 60
  timer = window.setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0 && timer) window.clearInterval(timer)
  }, 1000)
}

async function login() {
  if (!validPhone.value || !/^\d{6}$/.test(code.value)) return
  loading.value = true
  try {
    const session = await userApi.login(phone.value, code.value)
    auth.setUser(session)
    ElMessage.success(`欢迎回来，${session.name}`)
    await router.replace(String(route.query.redirect || '/'))
  } finally {
    loading.value = false
  }
}

onBeforeUnmount(() => timer && window.clearInterval(timer))
</script>

<template>
  <main class="login-page">
    <button class="back-button" @click="router.back()"><ArrowLeft :size="20" /></button>
    <section class="login-card">
      <BrandLogo />
      <div class="login-copy">
        <span>WELCOME BACK</span>
        <h1>登录后，开启你的<br />本地生活半径</h1>
        <p>逛店、抢券、点餐和记录生活，一次登录全部打通。</p>
      </div>
      <form @submit.prevent="login">
        <label><Smartphone :size="19" /><input v-model.trim="phone" inputmode="tel" maxlength="11" placeholder="请输入手机号" /></label>
        <label><KeyRound :size="19" /><input v-model.trim="code" inputmode="numeric" maxlength="6" placeholder="6 位验证码" /><button type="button" :disabled="!validPhone || countdown > 0" @click="sendCode">{{ countdown ? `${countdown}s` : '获取验证码' }}</button></label>
        <button class="primary-button submit" :disabled="loading || !validPhone || code.length !== 6">{{ loading ? '正在登录…' : '登录 / 注册' }}</button>
      </form>
      <p class="dev-tip">本地联调需后端设置 <code>SKY_AUTH_FIXED_LOGIN_CODE</code></p>
    </section>
  </main>
</template>

<style scoped>
.login-page { min-height: 100vh; display: grid; place-items: center; padding: 24px; background: radial-gradient(circle at 15% 10%, #ffe1d3, transparent 30%), radial-gradient(circle at 88% 90%, #ffd6e0, transparent 33%), #f7f5f2; }
.back-button { position: fixed; top: 22px; left: 22px; width: 44px; height: 44px; display: grid; place-items: center; border: 0; border-radius: 15px; background: rgba(255,255,255,.75); }
.login-card { width: min(100%, 430px); padding: 34px; border: 1px solid rgba(255,255,255,.8); border-radius: 30px; background: rgba(255,255,255,.86); box-shadow: 0 24px 70px rgba(65,47,38,.13); backdrop-filter: blur(20px); }
.login-copy { margin: 38px 0 28px; }
.login-copy span { color: var(--brand); font-size: 11px; font-weight: 800; letter-spacing: .22em; }
.login-copy h1 { margin: 10px 0 12px; font-size: clamp(30px, 8vw, 39px); line-height: 1.18; letter-spacing: -.05em; }
.login-copy p { color: var(--muted); line-height: 1.65; }
form { display: grid; gap: 14px; }
label { min-height: 54px; display: flex; align-items: center; gap: 11px; padding: 0 16px; border: 1px solid #e5e7eb; border-radius: 15px; background: #fff; color: #9aa0aa; }
input { min-width: 0; flex: 1; border: 0; outline: 0; color: var(--ink); }
label button { border: 0; color: var(--brand); background: transparent; font-size: 13px; font-weight: 700; white-space: nowrap; }
label button:disabled { color: #b8bdc5; }
.submit { margin-top: 5px; width: 100%; }
.dev-tip { margin: 20px 0 0; color: #969da8; font-size: 11px; text-align: center; }
.dev-tip code { color: #737b88; }
</style>
