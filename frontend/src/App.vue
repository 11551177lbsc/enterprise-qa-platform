<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { isStaff, request } from './api'
import TicketList from './TicketList.vue'
import TicketForm from './TicketForm.vue'
import TicketDetail from './TicketDetail.vue'
import AssistantChat from './AssistantChat.vue'
import AdminConsole from './AdminConsole.vue'
import TicketNotifications from './TicketNotifications.vue'

const token = ref(sessionStorage.getItem('support.token') || '')
const userId = ref(null)
const accountName = ref('')
const role = ref('')
const fragment = ref(location.hash.slice(1) || '/tickets')
const route = computed(() => fragment.value.split('?', 1)[0])
const filterQuery = computed(() => fragment.value.split('?', 2)[1] || '')
const register = ref(false)
const username = ref('')
const password = ref('')
const message = ref('')
const busy = ref(false)
const unread = ref(0)
const detailId = computed(() => route.value.match(/^\/tickets\/(\d+)$/)?.[1])
const reviewId = computed(() => route.value.match(/^\/ask\/([a-f0-9-]{36})$/i)?.[1])
const sourceRunId = computed(() => route.value.match(/^\/new\/from\/([a-f0-9-]{36})$/i)?.[1])
const askRoute = computed(() => route.value === '/ask' || Boolean(reviewId.value))
const staff = computed(() => isStaff(role.value))
const adminRoute = computed(() => route.value === '/admin' || route.value.startsWith('/admin/'))
const syncRoute = () => { fragment.value = location.hash.slice(1) || '/tickets' }
let noticePoll

async function refreshUnread() {
  if (document.hidden || !role.value || !token.value) return
  const activeToken = token.value
  try {
    const count = await request('/api/support/notifications/unread-count', { token: activeToken })
    if (token.value === activeToken) unread.value = count
  } catch { /* Keep the last count when the connection temporarily fails. */ }
}
watch([route, role], refreshUnread)

function logout() {
  if (userId.value != null) sessionStorage.removeItem('support.chat.' + userId.value)
  token.value = ''
  role.value = ''
  accountName.value = ''
  unread.value = 0
  userId.value = null
  password.value = ''
  message.value = ''
  sessionStorage.removeItem('support.token')
  sessionStorage.removeItem('support.userId')
}
function expired() {
  logout()
  message.value = '登录已过期，请重新登录'
}
function signOut() {
  logout()
  location.hash = '/tickets'
}
async function loadProfile() {
  const me = await request('/api/support/me', { token: token.value })
  accountName.value = me.username
  userId.value = me.userId
  role.value = me.role
}
async function signIn() {
  if (busy.value) return
  busy.value = true
  message.value = ''
  try {
    const body = { username: username.value.trim(), password: password.value }
    if (register.value) {
      await request('/auth/register', { method: 'POST', body })
      register.value = false
      message.value = '注册成功，请登录'
      return
    }
    const login = await request('/auth/login', { method: 'POST', body })
    token.value = login.token
    sessionStorage.setItem('support.token', login.token)
    password.value = ''
    await loadProfile()
  } catch (e) { message.value = e.message }
  finally { busy.value = false }
}
onMounted(async () => {
  window.addEventListener('hashchange', syncRoute)
  window.addEventListener('support-session-expired', expired)
  document.addEventListener('visibilitychange', refreshUnread)
  noticePoll = setInterval(refreshUnread, 30000)
  if (token.value) {
    busy.value = true
    try { await loadProfile() } catch (e) { message.value = e.message }
    finally { busy.value = false }
  }
})
onUnmounted(() => {
  window.removeEventListener('hashchange', syncRoute)
  window.removeEventListener('support-session-expired', expired)
  document.removeEventListener('visibilitychange', refreshUnread)
  clearInterval(noticePoll)
})
</script>

<template>
  <header class="mast">
    <div class="mast-inner">
      <a class="brand" href="#/tickets"><span class="brand-mark" aria-hidden="true">≋</span>售后工单工作台</a>
      <div v-if="role" class="account"><span :title="accountName">{{ accountName }}</span><button class="text-btn" @click="signOut">退出</button></div>
    </div>
  </header>
  <main v-if="!role" class="auth">
    <form class="panel auth-form" @submit.prevent="signIn">
      <h1>{{ register ? '注册账号' : '登录工作台' }}</h1>
      <label>用户名<input v-model="username" required maxlength="64" autocomplete="username"></label>
      <label>密码<input v-model="password" type="password" required :autocomplete="register ? 'new-password' : 'current-password'"></label>
      <p v-if="message" role="status" class="notice">{{ message }}</p>
      <button class="primary" :disabled="busy">{{ register ? '注册' : '登录' }}</button>
      <button type="button" class="text-btn" @click="register = !register; message = ''">{{ register ? '已有账号，去登录' : '注册普通用户账号' }}</button>
    </form>
  </main>
  <div v-else class="shell">
    <nav aria-label="工作台导航">
      <a href="#/ask" :class="{ active: askRoute }">智能问答</a>
      <a href="#/tickets" :class="{ active: route === '/tickets' }">我的工单</a>
      <a href="#/notifications" :class="{ active: route === '/notifications' }">
        站内通知<span v-if="unread" class="notice-count" :aria-label="unread + ' 条未读通知'">{{ unread > 99 ? '99+' : unread }}</span>
      </a>
      <a v-if="staff" href="#/queue" :class="{ active: route === '/queue' }">客服队列</a>
      <a href="#/new" :class="{ active: route === '/new' || sourceRunId }">新建工单</a>
      <a v-if="role === 'ADMIN'" href="#/admin" :class="{ active: adminRoute }">管理后台</a>
    </nav>
    <main>
      <KeepAlive :max="2">
        <AssistantChat v-if="askRoute" :key="userId" :user-id="userId" :token="token" :review-id="reviewId" />
        <TicketForm v-else-if="route === '/new'" :token="token" />
      </KeepAlive>
      <template v-if="adminRoute">
        <AdminConsole v-if="role === 'ADMIN'" :key="route" :route="route" :token="token" :user-id="userId" :filter-query="filterQuery" />
        <p v-else class="notice" role="alert">此页面需要管理员账号。 <a href="#/tickets">返回我的工单</a></p>
      </template>
      <TicketNotifications v-else-if="route === '/notifications'" :token="token" @unread="unread = $event" />
      <TicketDetail v-else-if="detailId" :key="detailId" :id="detailId" :token="token" :user-id="userId" :staff="staff" />
      <TicketForm v-else-if="sourceRunId" :key="sourceRunId" :token="token" :source-run-id="sourceRunId" />
      <TicketList v-else-if="!askRoute && route !== '/new'" :key="route" :token="token" :staff="staff"
                  :queue="route === '/queue' && staff" :filter-query="filterQuery" />
    </main>
  </div>
</template>
