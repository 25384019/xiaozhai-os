import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { getAccessToken, setAccessToken } from '@/api/http'
import type { UserProfile } from '@/api/types'

const USER_STORAGE_KEY = 'xiaozhaios_user_profile'

function loadCachedUser(): UserProfile | null {
  const raw = localStorage.getItem(USER_STORAGE_KEY)
  if (!raw) return null
  try {
    return JSON.parse(raw) as UserProfile
  } catch {
    return null
  }
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(getAccessToken())
  const user = ref<UserProfile | null>(loadCachedUser())

  const isAuthenticated = computed(() => Boolean(token.value))

  function setSession(accessToken: string, profile: UserProfile) {
    token.value = accessToken
    user.value = profile
    setAccessToken(accessToken)
    localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(profile))
  }

  function updateProfile(profile: UserProfile) {
    user.value = profile
    localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(profile))
  }

  function clearSession() {
    token.value = null
    user.value = null
    setAccessToken(null)
    localStorage.removeItem(USER_STORAGE_KEY)
  }

  return {
    token,
    user,
    isAuthenticated,
    setSession,
    updateProfile,
    clearSession
  }
})
