import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { AdminSession, UserSession } from '@/types/api'

const readJson = <T>(key: string): T | null => {
  try {
    const value = localStorage.getItem(key)
    return value ? (JSON.parse(value) as T) : null
  } catch {
    return null
  }
}

export const useAuthStore = defineStore('auth', () => {
  const user = ref<UserSession | null>(readJson<UserSession>('local-life:user'))
  const admin = ref<AdminSession | null>(readJson<AdminSession>('local-life:admin'))

  const isUserLoggedIn = computed(() => Boolean(user.value?.token))
  const isAdminLoggedIn = computed(() => Boolean(admin.value?.token))

  function setUser(value: UserSession) {
    user.value = value
    localStorage.setItem('local-life:user', JSON.stringify(value))
  }

  function setAdmin(value: AdminSession) {
    admin.value = value
    localStorage.setItem('local-life:admin', JSON.stringify(value))
  }

  function logoutUser() {
    user.value = null
    localStorage.removeItem('local-life:user')
  }

  function logoutAdmin() {
    admin.value = null
    localStorage.removeItem('local-life:admin')
  }

  return {
    user,
    admin,
    isUserLoggedIn,
    isAdminLoggedIn,
    setUser,
    setAdmin,
    logoutUser,
    logoutAdmin,
  }
})
