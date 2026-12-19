<script setup>
import { computed, nextTick, onActivated, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import MarkdownIt from 'markdown-it'
import { request, statuses } from './api'
import KnowledgeReferences from './KnowledgeReferences.vue'
import TicketHandoff from './TicketHandoff.vue'

const props = defineProps({ userId: Number, token: String, reviewId: String })
const storageKey = 'support.chat.' + props.userId
const markdown = new MarkdownIt({ html: false, breaks: true }).disable('image')
const endpoint = '/api/agent/runs'
const linkedEndpoint = '/api/support/tickets/by-question'
const messages = ref([])
const question = ref('')
const busy = ref(false)
const error = ref('')
const transcript = ref(null)
const linked = ref({})
const linksError = ref('')
const review = ref(null)
const savedReview = ref(null)
const reviewError = ref('')
const reviewLoading = ref(false)
const turns = computed(() => props.reviewId ? (review.value ? [review.value] : []) : messages.value)
const earlierLinks = computed(() => Object.values(linked.value)
  .filter(link => !messages.value.some(message => message.runId === link.runId)))
const last = computed(() => messages.value.at(-1))
const processing = status => status === 'queued' || status === 'running'
const waiting = computed(() => last.value?.status === 'waiting_approval')
let mounted = true

try {
  const saved = JSON.parse(sessionStorage.getItem(storageKey) || '{}')
  if (Array.isArray(saved.messages)) messages.value = saved.messages
  if (typeof saved.question === 'string') question.value = saved.question
} catch { /* An unreadable draft can be replaced by a new conversation. */ }

function remember() {
  if (!mounted) return
  try { sessionStorage.setItem(storageKey, JSON.stringify({ messages: messages.value, question: question.value })) }
  catch { /* The in-memory conversation still works when browser storage is full. */ }
}
watch(question, remember)
function scrollToEnd() {
  nextTick(() => { if (transcript.value) transcript.value.scrollTop = transcript.value.scrollHeight })
}
async function loadLinks() {
  linksError.value = ''
  try {
    const links = await request(linkedEndpoint, { token: props.token })
    if (mounted) linked.value = Object.fromEntries(links.map(link => [link.runId, link]))
  } catch (failure) {
    if (mounted) linksError.value = '暂时无法加载关联工单。'
  }
}
watch(() => props.reviewId, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  review.value = null
  savedReview.value = null
  reviewError.value = ''
  reviewLoading.value = Boolean(id)
  if (!id) return
  try {
    const result = await request(endpoint + '/' + id, { token: props.token, signal: controller.signal })
    if (!controller.signal.aborted) review.value = result
  } catch (failure) {
    if (controller.signal.aborted) return
    reviewError.value = failure.message
    if (failure.status === 404) {
      try {
        const origin = await request(linkedEndpoint + '/' + id, { token: props.token, signal: controller.signal })
        if (!controller.signal.aborted && origin.snapshot) savedReview.value = origin
      } catch { /* An expired run without an active ticket has no saved handoff. */ }
    }
  } finally {
    if (!controller.signal.aborted) reviewLoading.value = false
  }
}, { immediate: true })

function canTransfer(item) {
  return item.status === 'completed' && item.resolution?.outcome !== 'action_completed'
}
async function readUntilReady() {
  const id = last.value.runId
  for (let attempt = 0; attempt < 90 && mounted; attempt++) {
    const run = await request(endpoint + '/' + id, { token: props.token })
    if (!mounted) return
    const item = last.value
    Object.assign(item, { status: run.status, answer: run.answer, citations: run.citations, resolution: run.resolution,
      pendingApproval: run.pendingApproval, error: run.error })
    remember()
    if (!processing(run.status)) { scrollToEnd(); return }
    await new Promise(resolve => setTimeout(resolve, 1500))
  }
  if (mounted) error.value = '回答仍在处理中，可稍后查看进度。'
}
async function run(action, approved) {
  if (busy.value) return
  const message = question.value.trim()
  if (action === 'ask' && (!message || waiting.value || processing(last.value?.status))) return
  busy.value = true
  error.value = ''
  try {
    if (action === 'ask') {
      const accepted = await request(endpoint, { method: 'POST', token: props.token, body: { message } })
      if (!mounted) return
      messages.value = [...messages.value.slice(-19), { runId: accepted.runId, input: message, status: accepted.status }]
      question.value = ''
      remember()
      scrollToEnd()
    } else if (action === 'decide') {
      const item = last.value
      await request(endpoint + '/' + item.runId + '/approvals/' + item.pendingApproval.approvalId,
        { method: 'POST', token: props.token, body: { approved } })
      if (!mounted) return
      item.status = 'running'
      item.pendingApproval = null
      remember()
    }
    await readUntilReady()
  } catch (e) {
    if (!mounted) return
    if (e.status === 404 && last.value && action !== 'ask') {
      Object.assign(last.value, { status: 'failed', pendingApproval: null, error: '这次运行已过期，请重新提问。' })
      remember()
    } else {
      error.value = e.message
      if (action === 'decide' && e.status === 409) {
        try { await readUntilReady() } catch (readError) { error.value = readError.message }
      }
    }
  } finally { busy.value = false }
}
onMounted(() => {
  scrollToEnd()
  if (processing(last.value?.status) || waiting.value) run('read')
})
onActivated(loadLinks)
onBeforeUnmount(() => { mounted = false })
</script>

<template>
  <div v-if="reviewId" class="heading"><h1>原问答</h1><a href="#/ask">返回智能问答</a></div>
  <h1 v-else>智能问答</h1>
  <section class="panel chat-panel">
    <div ref="transcript" class="transcript" role="log" aria-label="问答记录" aria-live="polite">
      <p v-if="reviewLoading" role="status">正在读取原问答…</p>
      <div v-else-if="savedReview">
        <p class="notice" role="status">原问答已过期，下面是提单时保存的交接资料。</p>
        <TicketHandoff :snapshot="savedReview.snapshot" />
        <a :href="'#/tickets/' + savedReview.link.ticketId">查看工单 #{{ savedReview.link.ticketId }}</a>
      </div>
      <div v-else-if="reviewError" class="notice" role="alert">
        {{ reviewError }}
        <a v-if="linked[reviewId]" :href="'#/tickets/' + linked[reviewId].ticketId">查看工单 #{{ linked[reviewId].ticketId }}</a>
      </div>
      <p v-else-if="!reviewId && !messages.length" class="empty">描述设备型号、故障现象和尝试过的步骤，获取排障建议。</p>
      <article v-for="item in turns" :key="item.runId" class="turn">
        <p class="question preserve">{{ item.input }}</p>
        <div v-if="item.answer" class="answer" v-html="markdown.render(item.answer)"></div>
        <p v-else-if="processing(item.status)">正在查询，请稍候…</p>
        <p v-else-if="item.status === 'failed'" class="notice">{{ item.error || '处理失败，请稍后重试。' }}</p>
        <p v-else-if="item.status === 'cancelled'">本次请求已取消。</p>
        <KnowledgeReferences :references="item.citations || []" />
        <div v-if="linked[item.runId]" class="buttons question-link">
          <a :href="'#/tickets/' + linked[item.runId].ticketId">查看工单 #{{ linked[item.runId].ticketId }}</a>
          <span class="pill" :data-status="linked[item.runId].status">{{ statuses[linked[item.runId].status] }}</span>
        </div>
        <div v-else-if="canTransfer(item)" class="question-link">
          <a :href="'#/new/from/' + item.runId">转人工提单</a>
        </div>
        <section v-if="!reviewId && item.status === 'waiting_approval' && item.pendingApproval" class="approval">
          <strong>请确认这次工单操作</strong>
          <p>{{ item.pendingApproval.summary }}</p>
          <template v-if="item.pendingApproval.ticketPreview">
            <p>工单 #{{ item.pendingApproval.arguments.ticketId }} · {{ item.pendingApproval.ticketPreview.title }}</p>
            <p v-if="item.pendingApproval.arguments.status === 'CLOSED'">确认关闭此工单</p>
            <p v-if="item.pendingApproval.ticketPreview.resolution" class="preserve">{{ item.pendingApproval.ticketPreview.resolution }}</p>
          </template>
          <pre>{{ JSON.stringify(item.pendingApproval.arguments, null, 2) }}</pre>
          <div class="buttons"><button class="primary" :disabled="busy" @click="run('decide', true)">确认执行</button>
          <button :disabled="busy" @click="run('decide', false)">取消操作</button></div>
        </section>
      </article>
    </div>
    <form v-if="!reviewId" class="composer" @submit.prevent="run('ask')">
      <p v-if="error" role="alert" class="notice">{{ error }}</p>
      <label>你的问题<textarea v-model="question" rows="3" maxlength="4000" placeholder="例如：扫地机器人无法回充，该怎么排查？" @keydown.ctrl.enter.prevent="run('ask')"></textarea></label>
      <div class="buttons">
        <button class="primary" :disabled="busy || waiting || processing(last?.status) || !question.trim()">发送问题</button>
        <button v-if="!busy && (waiting || processing(last?.status))" type="button" @click="run('read')">查看进度</button>
        <a href="#/new">直接新建工单</a>
      </div>
    </form>
  </section>
  <p v-if="linksError" class="notice" role="status">{{ linksError }} <button class="text-btn" @click="loadLinks">重新读取</button></p>
  <section v-if="!reviewId && earlierLinks.length" class="panel detail">
    <h2>最近从问答转出的工单</h2>
    <ul class="linked-tickets">
      <li v-for="link in earlierLinks" :key="link.runId">
        <a :href="'#/tickets/' + link.ticketId">#{{ link.ticketId }} {{ link.title }}</a>
        <span class="pill" :data-status="link.status">{{ statuses[link.status] }}</span>
      </li>
    </ul>
  </section>
</template>
