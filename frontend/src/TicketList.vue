<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import { canClaimTicket, request, statuses, priorities, time } from './api'

const props = defineProps({ token: String, queue: Boolean, admin: Boolean, staff: Boolean })
const status = ref('')
const page = ref(1)
const size = 20
const result = ref({ items: [], total: 0 })
const loading = ref(false)
const error = ref('')
const claimError = ref('')
const claimingId = ref(null)
const reload = ref(0)
let mounted = true

function ticketRoute(id) {
  return (props.admin ? '#/admin/tickets/' : '#/tickets/') + id
}

async function claim(item) {
  if (claimingId.value != null || !canClaimTicket(item)) return
  claimError.value = ''
  claimingId.value = item.id
  try {
    const ticket = await request('/api/support/tickets/' + item.id + '/claim', {
      method: 'POST', token: props.token, body: { version: item.version },
    })
    if (mounted) location.hash = ticketRoute(ticket.id)
  } catch (failure) {
    if (!mounted) return
    claimError.value = failure.message
    if (failure.status === 409 || failure.status === 404) reload.value++
  } finally { claimingId.value = null }
}

onBeforeUnmount(() => { mounted = false })
watch([page, status, reload], async (_, __, onCleanup) => {
  let current = true
  onCleanup(() => { current = false })
  loading.value = true
  error.value = ''
  const query = new URLSearchParams({ page: page.value, size, queue: props.queue })
  if (status.value) query.set('status', status.value)
  try {
    const data = await request('/api/support/tickets?' + query, { token: props.token })
    if (current) result.value = data
  } catch (e) { if (current) error.value = e.message }
  finally { if (current) loading.value = false }
}, { immediate: true })
</script>

<template>
  <div class="heading">
    <h2 v-if="admin">工单管理</h2>
    <h1 v-else>{{ queue ? '客服队列' : '我的工单' }}</h1>
    <div class="buttons">
      <a v-if="staff && !queue" class="primary" href="#/queue">去接单</a>
      <a :class="staff && !queue ? 'secondary-link' : 'primary'" :href="admin ? '#/admin/tickets/new' : '#/new'">{{ admin ? '代用户建单' : '＋ 新建工单' }}</a>
    </div>
  </div>
  <p v-if="claimError" class="notice" role="alert">{{ claimError }}</p>
  <div class="panel">
    <div class="toolbar"><label class="inline">工单状态<select v-model="status" @change="page = 1"><option value="">全部状态</option><option v-for="(name, key) in statuses" :key="key" :value="key">{{ name }}</option></select></label><button class="text-btn" @click="reload++">刷新</button></div>
    <p v-if="loading" role="status" class="empty">正在读取工单…</p>
    <p v-else-if="error" role="alert" class="notice">{{ error }}</p>
    <p v-else-if="!result.items.length" class="empty">当前条件下没有工单</p>
    <div v-else class="table-wrap">
      <table :class="{ 'ticket-list--owner': !queue }">
        <thead><tr><th>工单</th><th>状态</th><th class="ticket-list-meta">优先级</th><th class="ticket-list-meta">最近更新</th><th>操作</th></tr></thead>
        <tbody>
      <tr v-for="item in result.items" :key="item.id">
        <td><a :href="ticketRoute(item.id)">{{ item.title }}</a><small>#{{ item.id }}<template v-if="admin"> · 提单账号 #{{ item.userId }}</template></small></td>
        <td><span class="pill" :data-status="item.status">{{ statuses[item.status] }}</span></td>
        <td class="ticket-list-meta">{{ priorities[item.priority] }}</td><td class="ticket-list-meta">{{ time(item.updatedAt) }}</td>
        <td>
          <button v-if="queue && canClaimTicket(item)" class="primary" :disabled="claimingId != null" @click="claim(item)">
            {{ claimingId === item.id ? '接单中…' : '接单' }}
          </button>
          <a v-else-if="!queue && item.status === 'RESOLVED'" class="primary" :href="ticketRoute(item.id)">查看处理结果</a>
          <a v-else :href="ticketRoute(item.id)">查看详情</a>
        </td>
      </tr>
        </tbody>
      </table>
    </div>
    <footer v-if="!error && !loading" class="pager"><span>共 {{ result.total }} 张 · 第 {{ page }} 页</span><div><button :disabled="page === 1" @click="page--">上一页</button><button :disabled="page * size >= result.total" @click="page++">下一页</button></div></footer>
  </div>
</template>
