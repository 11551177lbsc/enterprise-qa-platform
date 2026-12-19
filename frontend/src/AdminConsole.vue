<script setup>
import { computed, onMounted, ref } from 'vue'
import AdminAccounts from './AdminAccounts.vue'
import TicketDetail from './TicketDetail.vue'
import TicketForm from './TicketForm.vue'
import TicketList from './TicketList.vue'
import { request } from './api'

const props = defineProps({ route: String, token: String, userId: Number, filterQuery: String })
const ticketId = computed(() => props.route.match(/^\/admin\/tickets\/(\d+)$/)?.[1])
const newTicket = computed(() => props.route.match(/^\/admin\/tickets\/new(?:\/(\d+))?$/))
const overview = ref(null)
const overviewError = ref('')
const cards = [
  ['activeAccounts', '启用账号', '#/admin/accounts?active=true'],
  ['disabledAccounts', '停用账号', '#/admin/accounts?active=false'],
  ['openTickets', '待接单', '#/admin/tickets?status=OPEN'],
  ['inProgressTickets', '处理中', '#/admin/tickets?status=IN_PROGRESS'],
  ['resolvedTickets', '待用户确认', '#/admin/tickets?status=RESOLVED'],
  ['closedTickets', '已关闭', '#/admin/tickets?status=CLOSED'],
]
onMounted(async () => {
  if (props.route !== '/admin') return
  try { overview.value = await request('/api/support/admin/overview', { token: props.token }) }
  catch (error) { overviewError.value = error.message }
})
</script>

<template>
  <h1>管理后台</h1>
  <nav class="admin-tabs" aria-label="后台导航">
    <a href="#/admin" :class="{ active: route === '/admin' }">数据概览</a>
    <a href="#/admin/accounts" :class="{ active: route === '/admin/accounts' }">账号管理</a>
    <a href="#/admin/tickets" :class="{ active: route.startsWith('/admin/tickets') }">工单管理</a>
  </nav>
  <template v-if="route === '/admin'">
    <p v-if="overviewError" class="notice" role="alert">{{ overviewError }}</p>
    <p v-else-if="!overview" role="status">正在读取统计…</p>
    <div v-else class="admin-summary">
      <a v-for="[key, label, link] in cards" :key="key" class="panel stat" :href="link">
        <span>{{ label }}</span><strong>{{ overview[key] }}</strong>
      </a>
    </div>
  </template>
  <AdminAccounts v-else-if="route === '/admin/accounts'" :token="token" :filter-query="filterQuery" />
  <TicketForm v-else-if="newTicket" :token="token" admin :initial-owner="newTicket[1]" />
  <TicketDetail v-else-if="ticketId" :id="ticketId" :token="token" :user-id="userId" staff admin />
  <TicketList v-else :token="token" :filter-query="filterQuery" queue admin />
</template>
