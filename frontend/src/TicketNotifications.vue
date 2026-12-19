<script setup>
import { ref, watch } from 'vue'
import { request, time } from './api'

const props = defineProps({ token: String })
const emit = defineEmits(['unread'])
const labels = {
  CREATED: '管理员代你创建了工单', CLAIMED: '工单已接单', REPLIED: '工单有新回复',
  RESOLVED: '处理结果已提交，等待确认', CLOSED: '工单已确认关闭', REOPENED: '工单已退回处理',
  PRIORITY_CHANGED: '工单优先级已调整', REASSIGNED: '工单负责人已变更',
}
const size = 20
const page = ref(1)
const unreadOnly = ref(false)
const reload = ref(0)
const result = ref({ items: [], total: 0 })
const loading = ref(false)
const marking = ref(null)
const error = ref('')

watch([page, unreadOnly, reload], async (_, __, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  const query = new URLSearchParams({ page: page.value, size, unreadOnly: unreadOnly.value })
  loading.value = true
  error.value = ''
  try {
    const data = await request('/api/support/notifications?' + query, { token: props.token, signal: controller.signal })
    if (controller.signal.aborted) return
    if (data.total <= (page.value - 1) * size && page.value > 1) {
      page.value = Math.max(1, Math.ceil(data.total / size))
      return
    }
    result.value = data
    emit('unread', data.unreadCount)
  } catch (failure) {
    if (!controller.signal.aborted) error.value = failure.message
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

async function markRead(item, openTicket = false) {
  if (marking.value != null) return
  marking.value = item.id
  error.value = ''
  try {
    if (!item.readAt) {
      await request('/api/support/notifications/' + item.id + '/read', { method: 'PATCH', token: props.token })
    }
    if (openTicket) location.hash = '/tickets/' + item.ticketId
    else reload.value++
  } catch (failure) { error.value = failure.message }
  finally { marking.value = null }
}
</script>

<template>
  <div class="heading"><h1>站内通知</h1></div>
  <section class="panel">
    <div class="toolbar">
      <label class="inline"><input type="checkbox" :checked="unreadOnly"
        @change="unreadOnly = $event.target.checked; page = 1">仅显示未读</label>
      <button class="text-btn" @click="reload++">刷新</button>
    </div>
    <p v-if="error" role="alert" class="notice">{{ error }}</p>
    <p v-if="loading" role="status" class="empty">正在读取通知…</p>
    <p v-else-if="!error && !result.items.length" class="empty">当前没有通知</p>
    <ul v-else-if="result.items.length" class="notice-list">
      <li v-for="item in result.items" :key="item.id">
        <div>
          <a :href="'#/tickets/' + item.ticketId" @click.exact.prevent="markRead(item, true)">{{ item.title }}</a>
          <p>{{ labels[item.eventType] || '工单有更新' }}</p>
          <small>{{ time(item.createdAt) }}</small>
        </div>
        <button v-if="!item.readAt" :disabled="marking != null" @click="markRead(item)">标为已读</button>
      </li>
    </ul>
    <footer v-if="!loading && !error && result.total > size" class="pager">
      <span>第 {{ page }} 页</span>
      <div>
        <button :disabled="page === 1" @click="page--">上一页</button>
        <button :disabled="page * size >= result.total" @click="page++">下一页</button>
      </div>
    </footer>
  </section>
</template>
