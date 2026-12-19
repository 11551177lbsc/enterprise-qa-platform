<script setup>
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { categories, priorities, request } from './api'
import KnowledgeReferences from './KnowledgeReferences.vue'
const props = defineProps({ token: String, admin: Boolean, initialOwner: String, sourceRunId: String })
const defaults = { title: '', description: '', productModel: '', category: 'DEVICE', priority: 'MEDIUM' }
const form = reactive({ ...defaults })
const owner = ref(props.initialOwner || '')
const busy = ref(false)
const error = ref('')
const preview = ref(null)
const loadingSource = ref(Boolean(props.sourceRunId))
const sourceError = ref('')
const attemptedSteps = ref('')
const unresolvedPoints = ref('')
const attachAiAdvice = ref(false)
const attachReferences = ref(true)
const questionPath = '/api/support/tickets/by-question/'
let sourceRequest
let creationRequest

async function loadDraft() {
  loadingSource.value = true
  sourceError.value = ''
  const controller = new AbortController()
  sourceRequest = controller
  try {
    const data = await request(questionPath + props.sourceRunId, { token: props.token, signal: controller.signal })
    if (controller.signal.aborted) return
    if (data.link) {
      if (data.link.deletedAt) {
        sourceError.value = '这次问答关联的工单已删除。'
      } else {
        location.replace('#/tickets/' + data.link.ticketId)
      }
      return
    }
    preview.value = data
    Object.assign(form, data.draft)
  } catch (failure) {
    if (!controller.signal.aborted) sourceError.value = failure.message
  } finally { loadingSource.value = false }
}

onMounted(() => { if (props.sourceRunId) loadDraft() })
onBeforeUnmount(() => sourceRequest?.abort())

async function submit() {
  if (busy.value) return
  error.value = ''
  busy.value = true
  try {
    let path = '/api/support/tickets'
    let body = form
    if (props.sourceRunId) {
      path = questionPath + props.sourceRunId
      body = {
        ticket: form, attemptedSteps: attemptedSteps.value.trim(), unresolvedPoints: unresolvedPoints.value.trim(),
        attachReferences: attachReferences.value, attachAiAdvice: attachAiAdvice.value,
      }
    } else if (props.admin) {
      path = '/api/support/admin/tickets'
      body = { userId: owner.value, ticket: form }
    }
    if (!props.sourceRunId) {
      const fingerprint = JSON.stringify(body)
      if (creationRequest?.fingerprint !== fingerprint) creationRequest = { fingerprint, key: crypto.randomUUID() }
    }
    const ticket = await request(path, { method: 'POST', body, token: props.token,
      idempotencyKey: props.sourceRunId ? undefined : creationRequest.key })
    creationRequest = undefined
    Object.assign(form, defaults)
    const destination = (props.admin ? '/admin/tickets/' : '/tickets/') + (props.sourceRunId ? ticket.ticketId : ticket.id)
    if (props.sourceRunId) location.replace('#' + destination)
    else location.hash = destination
  } catch (e) { error.value = e.message }
  finally { busy.value = false }
}
</script>

<template>
  <div v-if="admin" class="heading"><h2>代用户建单</h2><a href="#/admin/accounts">查找账号</a></div>
  <div v-else-if="sourceRunId" class="heading"><h1>转人工提单</h1><a :href="'#/ask/' + sourceRunId">返回原问答</a></div>
  <h1 v-else>新建工单</h1>
  <p v-if="loadingSource" class="notice" role="status">正在读取问答和工单草稿…</p>
  <div v-else-if="sourceError" class="notice" role="alert">
    <p>{{ sourceError }}</p>
    <div class="buttons"><button class="text-btn" @click="loadDraft">重试</button><a href="#/new">手动新建工单</a></div>
  </div>
  <form v-else-if="!sourceRunId || preview" class="panel form" @submit.prevent="submit">
    <label v-if="admin">提单账号编号<input v-model.trim="owner" inputmode="numeric" pattern="[1-9][0-9]*" maxlength="19" required></label>
    <label>标题<input v-model.trim="form.title" maxlength="120" required placeholder="例如：设备无法返回充电座"></label>
    <label>问题描述<textarea v-model.trim="form.description" rows="5" maxlength="4000" required placeholder="描述故障现象和已经尝试过的排查步骤"></textarea></label>
    <label v-if="sourceRunId">已尝试的步骤（选填）
      <textarea v-model="attemptedSteps" rows="3" maxlength="2000" placeholder="填写实际做过的操作和结果，例如清洁触点后仍无法回充"></textarea>
    </label>
    <label v-if="sourceRunId">仍未解决的问题（选填）
      <textarea v-model="unresolvedPoints" rows="2" maxlength="1000"></textarea>
    </label>
    <label>设备型号（选填）<input v-model.trim="form.productModel" maxlength="120"></label>
    <div class="fields"><label>分类<select v-model="form.category"><option v-for="(name, key) in categories" :value="key" :key="key">{{ name }}</option></select></label>
    <label>优先级<select v-model="form.priority"><option v-for="(name, key) in priorities" :value="key" :key="key">{{ name }}</option></select></label></div>
    <div v-if="preview" class="question-preview">
      <strong>原问题会随工单一起发送</strong>
      <p class="preserve">{{ preview.question }}</p>
      <template v-if="preview.aiAdvice">
        <label class="inline"><input v-model="attachAiAdvice" type="checkbox">将 AI 建议一并发给客服</label>
        <details><summary>查看要附上的 AI 建议</summary><p class="preserve">{{ preview.aiAdvice }}</p></details>
      </template>
      <label v-if="preview.references.length" class="inline"><input v-model="attachReferences" type="checkbox">附上本次问答的参考资料</label>
      <KnowledgeReferences :references="preview.references" />
    </div>
    <p v-if="error" class="notice" role="alert">{{ error }}</p>
    <button class="primary" :disabled="busy">{{ busy ? '正在提交…' : '提交工单' }}</button>
  </form>
</template>
