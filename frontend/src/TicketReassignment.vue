<script setup>
import { computed, ref } from 'vue'
import { request } from './api'

const props = defineProps({ ticket: Object, token: String, disabled: Boolean })
const emit = defineEmits(['editing', 'changed'])
const query = ref('')
const agents = ref([])
const target = ref(null)
const reason = ref('')
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const options = computed(() => agents.value.filter(agent => agent.id !== props.ticket.assignedTo))

async function findAgents() {
  if (loading.value || busy.value) return
  loading.value = true
  error.value = ''
  target.value = null
  try {
    const search = new URLSearchParams({ q: query.value.trim() })
    agents.value = await request('/api/support/admin/assignees?' + search, { token: props.token })
  } catch (failure) {
    agents.value = []
    error.value = failure.message
  } finally { loading.value = false }
}

function onToggle(event) {
  const open = event.target.open
  emit('editing', open)
  if (open && !agents.value.length) findAgents()
}

async function reassign() {
  if (!target.value || !reason.value.trim() || props.disabled || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await request('/api/support/admin/tickets/' + props.ticket.id + '/assignee', {
      token: props.token, method: 'PATCH',
      body: { version: props.ticket.version, assigneeId: target.value, reason: reason.value.trim() },
    })
    target.value = null
    reason.value = ''
    emit('changed')
  } catch (failure) { error.value = failure.message }
  finally { busy.value = false }
}
</script>

<template>
  <section class="panel detail">
    <details @toggle="onToggle">
      <summary>改派客服</summary>
      <form class="buttons reassign-search" @submit.prevent="findAgents">
        <label class="inline">按用户名搜索客服<input v-model="query" maxlength="64"></label>
        <button :disabled="loading || busy">搜索</button>
      </form>
      <form class="reassign-fields" @submit.prevent="reassign">
        <label>接手客服
          <select v-model="target" required :disabled="loading || busy">
            <option :value="null">{{ loading ? '正在查找…' : options.length ? '选择客服' : '没有符合条件的其他客服' }}</option>
            <option v-for="agent in options" :key="agent.id" :value="agent.id">{{ agent.username }}</option>
          </select>
        </label>
        <label>改派原因<textarea v-model="reason" rows="3" maxlength="500" required></textarea></label>
        <p v-if="error" class="notice" role="alert">{{ error }}</p>
        <div><button class="primary" :disabled="disabled || busy || !target || !reason.trim()">确认改派</button></div>
      </form>
    </details>
  </section>
</template>
