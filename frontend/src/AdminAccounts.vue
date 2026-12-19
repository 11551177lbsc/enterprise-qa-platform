<script setup>
import { reactive, ref, watch } from 'vue'
import { request, time } from './api'

const props = defineProps({ token: String, filterQuery: String })
const path = '/api/support/admin/accounts'
const roles = { USER: '普通用户', SUPPORT_AGENT: '客服', KNOWLEDGE_ADMIN: '知识管理员' }
const defaults = { username: '', password: '', email: '', role: 'USER' }
const form = reactive({ ...defaults })
const search = ref('')
const keyword = ref('')
const accountState = new URLSearchParams(props.filterQuery).get('active')
const active = ref(['true', 'false'].includes(accountState) ? accountState : '')
const page = ref(1)
const size = 20
const reload = ref(0)
const rows = ref({ items: [], total: 0 })
const loading = ref(false)
const saving = ref(false)
const creating = ref(false)
const error = ref('')
const message = ref('')

watch([page, keyword, active, reload], async (_, __, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loading.value = true
  const params = new URLSearchParams({ page: page.value, size })
  if (keyword.value) params.set('q', keyword.value)
  if (active.value) params.set('active', active.value)
  try {
    const result = await request(path + '?' + params, { token: props.token, signal: controller.signal })
    if (controller.signal.aborted) return
    rows.value = { ...result, items: result.items.map(account => ({ ...account, nextRole: account.role })) }
  } catch (failure) {
    if (!controller.signal.aborted) error.value = failure.message
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

function filter() {
  error.value = ''
  message.value = ''
  keyword.value = search.value.trim()
  page.value = 1
  reload.value++
}

async function save(url, method, body, success, onSuccess) {
  if (saving.value) return
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    await request(url, { token: props.token, method, body })
    onSuccess?.()
    message.value = success
    reload.value++
  } catch (failure) { error.value = failure.message }
  finally { saving.value = false }
}

function create() {
  save(path, 'POST', form, '账号已创建', () => {
    Object.assign(form, defaults)
    search.value = ''
    keyword.value = ''
    active.value = ''
    page.value = 1
    creating.value = false
  })
}

function setActive(account) {
  const enable = Boolean(account.disabledAt)
  if (!enable && !window.confirm('停用账号「' + account.username + '」并使当前登录失效？')) return
  save(path + '/' + account.id + '/state', 'PATCH', { active: enable }, enable ? '账号已恢复' : '账号已停用')
}
</script>

<template>
  <div class="heading">
    <h2>账号管理</h2>
    <button class="primary" :disabled="saving" @click="creating = !creating">{{ creating ? '收起表单' : '新增账号' }}</button>
  </div>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-if="message" class="success-message" role="status">{{ message }}</p>
  <form v-if="creating" class="panel form" @submit.prevent="create">
    <div class="fields account-fields">
      <label>用户名<input v-model.trim="form.username" maxlength="64" autocomplete="off" required></label>
      <label>初始密码<input v-model="form.password" type="password" minlength="6" maxlength="72" autocomplete="new-password" required></label>
    </div>
    <div class="fields account-fields">
      <label>邮箱（选填）<input v-model.trim="form.email" type="email" maxlength="255"></label>
      <label>角色<select v-model="form.role"><option v-for="(label, value) in roles" :key="value" :value="value">{{ label }}</option></select></label>
    </div>
    <button class="primary" :disabled="saving">创建账号</button>
  </form>
  <section class="panel">
    <form class="toolbar" @submit.prevent="filter">
      <div class="buttons">
        <label class="inline">搜索账号<input v-model="search" maxlength="120" placeholder="用户名或邮箱"></label>
        <label class="inline">账号状态<select v-model="active" @change="filter">
          <option value="">全部</option><option value="true">启用</option><option value="false">停用</option>
        </select></label>
      </div>
      <button>查询</button>
    </form>
    <p v-if="loading" class="empty" role="status">正在读取账号…</p>
    <p v-else-if="!rows.items.length" class="empty">当前条件下没有账号</p>
    <div v-else class="table-wrap">
      <table>
        <thead><tr><th>账号</th><th>角色</th><th>状态</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="account in rows.items" :key="account.id">
            <td><strong>{{ account.username }}</strong><small>#{{ account.id }} · {{ account.email || '未填写邮箱' }}</small></td>
            <td>
              <span v-if="account.role === 'ADMIN'">管理员</span>
              <div v-else class="role-controls">
                <select v-model="account.nextRole" :aria-label="account.username + ' 的角色'" :disabled="saving">
                  <option v-for="(label, value) in roles" :key="value" :value="value">{{ label }}</option>
                </select>
                <button v-if="account.nextRole !== account.role" :disabled="saving"
                        @click="save(path + '/' + account.id + '/role', 'PATCH', { role: account.nextRole }, '角色已更新')">保存角色</button>
              </div>
            </td>
            <td>{{ account.disabledAt ? '已停用' : '已启用' }}<small v-if="account.disabledAt">{{ time(account.disabledAt) }}</small></td>
            <td>
              <div class="buttons">
                <a v-if="!account.disabledAt" :href="'#/admin/tickets/new/' + account.id">代建工单</a>
                <button v-if="account.role !== 'ADMIN'" :class="{ danger: !account.disabledAt }" :disabled="saving"
                        @click="setActive(account)">{{ account.disabledAt ? '恢复账号' : '停用账号' }}</button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <footer v-if="!loading" class="pager">
      <span>共 {{ rows.total }} 个账号 · 第 {{ page }} 页</span>
      <div><button :disabled="page === 1" @click="error = ''; page--">上一页</button><button :disabled="page * size >= rows.total" @click="error = ''; page++">下一页</button></div>
    </footer>
  </section>
</template>
