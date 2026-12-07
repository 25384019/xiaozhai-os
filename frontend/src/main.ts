import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import { registerUnauthorizedHandler } from './api/http'
import { useAuthStore } from './stores/auth'
import './style.css'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(router)

registerUnauthorizedHandler(() => {
  const authStore = useAuthStore(pinia)
  authStore.clearSession()
  if (router.currentRoute.value.path !== '/login') {
    void router.push('/login')
  }
})

app.mount('#app')
