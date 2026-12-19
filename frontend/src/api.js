export const statuses = { OPEN: '待接单', IN_PROGRESS: '处理中', RESOLVED: '待用户确认', CLOSED: '已关闭' }
export const priorities = { LOW: '低', MEDIUM: '普通', HIGH: '高', URGENT: '紧急' }
export const slaWarnings = { DUE_SOON: '即将超时', OVERDUE: '已超时' }
export const categories = { DEVICE: '设备故障', ACCOUNT: '账号', ORDER: '订单', BILLING: '账单', SAFETY: '安全', OTHER: '其他' }
export const isStaff = role => ['SUPPORT_AGENT', 'ADMIN'].includes(role)
export const canClaimTicket = ticket => ticket != null && ticket.assignedTo == null
  && ['OPEN', 'IN_PROGRESS'].includes(ticket.status)
export const time = value => value ? value.replace('T', ' ').slice(0, 16) : '—'

export async function request(path, { method = 'GET', body, token, signal, idempotencyKey } = {}) {
  const headers = {}
  if (body) headers['Content-Type'] = 'application/json'
  if (token) headers.Authorization = 'Bearer ' + token
  if (idempotencyKey) headers['Idempotency-Key'] = idempotencyKey
  const response = await fetch(path, { method, headers, signal, body: body && JSON.stringify(body) })
  const json = response.headers.get('content-type')?.includes('json')
  const payload = json ? await response.json() : await response.text()
  if (!response.ok) {
    if (response.status === 401 && token && token === sessionStorage.getItem('support.token')) {
      window.dispatchEvent(new Event('support-session-expired'))
    }
    const message = json ? payload.message || payload.error || (typeof payload.detail === 'string' && payload.detail) : payload
    throw Object.assign(new Error(message || '请求未完成，请重试'), { status: response.status })
  }
  return json && payload.success === true ? payload.data : payload
}
