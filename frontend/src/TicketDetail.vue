<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { canClaimTicket, categories, priorities, request, slaWarnings, statuses, time } from './api'
import TicketHandoff from './TicketHandoff.vue'
import TicketReassignment from './TicketReassignment.vue'

const props = defineProps({ id: String, token: String, userId: Number, staff: Boolean, admin: Boolean })
const ticket = ref(null)
const events = ref([])
const origin = ref(null)
const draft = ref('')
const returnReason = ref('')
const selectedPriority = ref('')
const busy = ref(false)
const error = ref('')
const stale = ref(false)
const pendingUpdate = ref(false)
const updateMessage = ref('')
const reassigning = ref(false)
const owner = computed(() => ticket.value?.userId === props.userId)
const handler = computed(() => props.staff && ticket.value?.assignedTo === props.userId)
const claim = computed(() => props.staff && canClaimTicket(ticket.value))
const process = computed(() => ticket.value?.status === 'IN_PROGRESS' && (handler.value || owner.value))
const confirm = computed(() => ticket.value?.status === 'RESOLVED' && owner.value)
const resolution = computed(() => events.value.findLast(event => event.eventType === 'RESOLVED'))
const names = { CREATED: '创建工单', CLAIMED: '接单', REPLIED: '回复', RESOLVED: '提交处理结果', CLOSED: '确认关闭', REOPENED: '退回处理', UPDATED: '更新资料', STATUS_CHANGED: '更新状态', PRIORITY_CHANGED: '调整优先级', REASSIGNED: '改派客服' }
const path = '/api/support/tickets/' + props.id
const hasDraft = computed(() => Boolean(draft.value.trim() || returnReason.value.trim() || reassigning.value
  || (ticket.value && selectedPriority.value !== ticket.value.priority)))
let interval
let pollController

function showDetail(data) {
  const priorityIsEdited = ticket.value && selectedPriority.value !== ticket.value.priority
  ticket.value = data.ticket
  if (!priorityIsEdited) selectedPriority.value = data.ticket.priority
  events.value = data.events
  origin.value = data.origin
  pendingUpdate.value = false
  stale.value = false
}

async function read() {
  showDetail(await request(path, { token: props.token }))
}
async function refresh() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  updateMessage.value = ''
  try { await read() } catch (e) { error.value = e.message; stale.value = true }
  finally { busy.value = false }
}

async function checkForUpdate() {
  if (document.hidden || !ticket.value || busy.value || pollController) return
  const controller = new AbortController()
  pollController = controller
  try {
    const data = await request(path, { token: props.token, signal: controller.signal })
    if (controller.signal.aborted || busy.value || document.hidden) return
    if (data.ticket.version === ticket.value.version) {
      ticket.value.slaState = data.ticket.slaState
      return
    }
    if (data.ticket.version < ticket.value.version) return
    if (hasDraft.value) {
      pendingUpdate.value = true
      updateMessage.value = '工单有新进展，查看最新详情后可以继续提交。已保留你的输入。'
    } else {
      showDetail(data)
      updateMessage.value = '工单详情有更新。'
    }
  } catch (failure) {
    if (!controller.signal.aborted && failure.status === 404) {
      stale.value = true
      updateMessage.value = '暂时找不到这张工单，请刷新核对。'
    }
  } finally {
    if (pollController === controller) pollController = undefined
  }
}

function syncPolling() {
  clearInterval(interval)
  if (document.hidden) {
    pollController?.abort()
    return
  }
  checkForUpdate()
  interval = setInterval(checkForUpdate, 15000)
}
async function remove() {
  if (busy.value || stale.value || pendingUpdate.value) return
  if (!window.confirm('删除已关闭工单 #' + ticket.value.id + '？它将从工单列表移除。')) return
  busy.value = true
  error.value = ''
  try {
    await request('/api/support/admin/tickets/' + props.id, {
      method: 'DELETE', token: props.token, body: { version: ticket.value.version },
    })
    location.hash = '/admin/tickets'
  } catch (failure) { error.value = failure.message }
  finally { busy.value = false }
}
async function act(action) {
  if (busy.value || stale.value || pendingUpdate.value) return
  busy.value = true
  error.value = ''
  try {
    const body = action === 'priority'
      ? { version: ticket.value.version, priority: selectedPriority.value }
      : { version: ticket.value.version, content: (action === 'reopen' ? returnReason.value : draft.value).trim() }
    await request(path + '/' + action, {
      method: 'POST', token: props.token, body,
    })
    if (action === 'reopen') returnReason.value = ''
    if (action === 'reply' || action === 'resolve') draft.value = ''
    if (action === 'priority') selectedPriority.value = ticket.value.priority
    stale.value = true
    await read()
  } catch (e) {
    error.value = e.message
    if (e.status === 409) {
      stale.value = true
      if (hasDraft.value) {
        pendingUpdate.value = true
        error.value = '工单发生变更，请刷新详情后再提交。已保留你的输入。'
      } else {
        try {
          await read()
          error.value = '工单发生变更，已显示最新详情。请核对后再操作。'
        } catch { error.value = '工单发生变更，暂时无法读取最新详情，请刷新重试。' }
      }
    }
  } finally { busy.value = false }
}
onMounted(() => {
  refresh()
  document.addEventListener('visibilitychange', syncPolling)
  syncPolling()
})
onBeforeUnmount(() => {
  clearInterval(interval)
  pollController?.abort()
  document.removeEventListener('visibilitychange', syncPolling)
})
</script>

<template>
  <div class="heading">
    <h2 v-if="admin">工单详情</h2><h1 v-else>工单详情</h1>
    <div class="buttons">
      <a v-if="admin || owner || staff" :href="admin ? '#/admin/tickets' : owner ? '#/tickets' : handler ? '#/queue?scope=assigned' : '#/queue'">
        返回工单列表
      </a>
      <button :disabled="busy" @click="refresh">刷新详情</button>
      <button v-if="admin && ticket?.status === 'CLOSED'" class="danger" :disabled="busy || stale || pendingUpdate" @click="remove">删除工单</button>
    </div>
  </div>
  <p v-if="error" role="alert" class="notice">{{ error }}</p>
  <p v-if="updateMessage" role="status" class="notice">{{ updateMessage }}</p>
  <p v-if="!ticket && busy" role="status">正在读取工单…</p>
  <template v-if="ticket">
    <section class="panel detail">
      <div class="ticket-id">工单 #{{ ticket.id }} <span class="pill" :data-status="ticket.status">{{ statuses[ticket.status] }}</span></div>
      <h2>{{ ticket.title }}</h2><p class="preserve">{{ ticket.description }}</p>
      <dl><div><dt>设备型号</dt><dd>{{ ticket.productModel || '未填写' }}</dd></div><div><dt>分类</dt><dd>{{ categories[ticket.category] || '其他' }}</dd></div><div><dt>优先级</dt><dd>{{ priorities[ticket.priority] }}</dd></div><div><dt>客服</dt><dd>{{ ticket.assignedTo ? '#' + ticket.assignedTo : '等待接单' }}</dd></div><div><dt>处理期限</dt><dd>{{ time(ticket.slaDueAt) }} <small v-if="slaWarnings[ticket.slaState]" :data-sla="ticket.slaState">{{ slaWarnings[ticket.slaState] }}</small></dd></div></dl>
    </section>
    <TicketReassignment v-if="admin && ticket.assignedTo && ticket.status !== 'CLOSED'" :ticket="ticket"
      :token="token" :disabled="busy || stale || pendingUpdate" @editing="reassigning = $event" @changed="refresh" />
    <section v-if="resolution || confirm" class="panel detail ticket-result" aria-labelledby="ticket-result-title">
      <div class="heading">
        <h2 id="ticket-result-title">{{ ticket.status === 'IN_PROGRESS' ? '上次处理结果' : '处理结果' }}</h2>
        <small v-if="resolution">{{ time(resolution.createdAt) }}</small>
      </div>
      <p v-if="resolution" class="preserve">{{ resolution.content }}</p>
      <p v-else>这张工单的处理说明未录入，可在下方查看已有记录。</p>
      <template v-if="confirm">
        <div class="buttons result-actions">
          <button class="primary" :disabled="busy || stale || pendingUpdate" @click="act('close')">确认关闭</button>
        </div>
        <details class="result-return">
          <summary>问题仍未解决</summary>
          <form class="result-return-form" @submit.prevent="act('reopen')">
            <label>退回原因<textarea v-model="returnReason" maxlength="1000" rows="3" required></textarea></label>
            <button :disabled="busy || stale || pendingUpdate || !returnReason.trim()">退回继续处理</button>
          </form>
        </details>
      </template>
    </section>
    <section v-if="origin" class="panel detail">
      <div class="heading"><h2>问答来源</h2><a v-if="owner" :href="'#/ask/' + origin.runId">查看原问答</a></div>
      <TicketHandoff :snapshot="origin" />
    </section>
    <section v-if="claim || process || draft" class="panel form actions">
      <h2>处理工单</h2>
      <form v-if="process && handler" class="buttons" @submit.prevent="act('priority')">
        <label class="inline">调整优先级<select v-model="selectedPriority"><option v-for="(name, key) in priorities" :key="key" :value="key">{{ name }}</option></select></label>
        <button :disabled="busy || stale || pendingUpdate || selectedPriority === ticket.priority">保存优先级</button>
      </form>
      <label v-if="process || draft">回复或处理结果<textarea v-model="draft" maxlength="1000" rows="3"></textarea></label>
      <div class="buttons">
        <button v-if="claim" class="primary" :disabled="busy || stale || pendingUpdate" @click="act('claim')">接单</button>
        <button v-if="process" :disabled="busy || stale || pendingUpdate || !draft.trim()" @click="act('reply')">发送回复</button>
        <button v-if="process && handler" class="primary" :disabled="busy || stale || pendingUpdate || !draft.trim()" @click="act('resolve')">提交处理结果</button>
      </div>
    </section>
    <section class="panel detail"><h2>处理记录</h2><ol class="timeline"><li v-for="item in events" :key="item.id"><div><strong>{{ names[item.eventType] || item.eventType }}</strong> <small>#{{ item.actorUserId }} · {{ time(item.createdAt) }}</small></div><p class="preserve">{{ item.content }}</p></li></ol></section>
  </template>
</template>
