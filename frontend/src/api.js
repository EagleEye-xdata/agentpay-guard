const storedToken = () => sessionStorage.getItem('agentpay.session')

export async function api(path, options = {}) {
  const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) }
  const token = storedToken()
  if (token) headers.Authorization = `Bearer ${token}`
  else headers['X-Api-Key'] = 'demo-user-key'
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
  sessionStorage.setItem('agentpay.session', data.token)
  return data.token
}
