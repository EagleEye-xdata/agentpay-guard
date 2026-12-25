const storedToken = () => sessionStorage.getItem('secondcheck.session')
let csrfReady = false

async function ensureCsrf() {
  if (csrfReady) return
  const response = await fetch('/csrf', { headers: { 'Cache-Control': 'no-store' } })
  if (!response.ok) throw new Error('Could not establish browser security token')
  await response.json()
  csrfReady = true
}

function csrfCookie() {
  return document.cookie.split('; ').find(value => value.startsWith('csrf_token='))?.split('=').slice(1).join('=')
}

export async function api(path, options = {}) {
  if (options.method && options.method !== 'GET') await ensureCsrf()
  const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) }
  const token = storedToken()
  if (token) headers.Authorization = `Bearer ${token}`
  else headers['X-Api-Key'] = 'demo-user-key'
  if (options.method && options.method !== 'GET') headers['X-CSRF-Token'] = csrfCookie()
  const response = await fetch(`/api${path}`, { ...options, headers })
  const text = await response.text()
  const data = text ? JSON.parse(text) : null
  if (!response.ok) throw new Error(data?.error || `Request failed (${response.status})`)
  return data
}

export async function login(username, password) {
  const data = await api('/auth/login', {
    method: 'POST', body: JSON.stringify({ username, password }), headers: {}
  })
  sessionStorage.setItem('secondcheck.session', data.token)
  return data.token
}
