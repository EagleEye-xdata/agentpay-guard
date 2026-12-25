import React, { useEffect, useMemo, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { api, login } from './api'
import './styles.css'

const money = (paise) => `₹${(Number(paise || 0) / 100).toLocaleString('en-IN', { maximumFractionDigits: 2 })}`
const date = (value) => value ? new Date(value).toLocaleString() : '—'

function AuthPanel({ onAuthenticated }) {
  const [mode, setMode] = useState('login')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  async function submit(event) {
    event.preventDefault(); setBusy(true); setMessage('')
    try {
      if (mode === 'register') await api('/auth/register', { method: 'POST', body: JSON.stringify({ username, password }) })
      await login(username, password); onAuthenticated()
    }
    catch (error) { setMessage(error.message) }
    finally { setBusy(false) }
  }
  return <section className="auth-card">
    <div className="brand-mark">AG</div>
    <p className="eyebrow">SECURE PAYMENT CONTROL</p>
    <h1>AgentPay Guard</h1>
    <p className="muted">Sign in to manage permissions and review agent payment requests.</p>
    <form onSubmit={submit} className="stack">
      <label>Username<input value={username} onChange={e => setUsername(e.target.value)} required pattern="[a-z0-9-]{3,40}" /></label>
      <label>Password<input value={password} onChange={e => setPassword(e.target.value)} required type="password" minLength="12" /></label>
      <button disabled={busy}>{busy ? 'Working…' : mode === 'login' ? 'Sign in' : 'Create account'}</button>
    </form>
    {message && <p className="error" role="alert">{message}</p>}
    <button className="text-button" onClick={() => { setMode(mode === 'login' ? 'register' : 'login'); setMessage('') }}>
      {mode === 'login' ? 'Need a demo account? Register' : 'Already registered? Sign in'}
    </button>
    <p className="hint">Demo mode also supports the presentation API key automatically.</p>
  </section>
}

function Dashboard({ onLogout }) {
  const [accounts, setAccounts] = useState([])
  const [payments, setPayments] = useState([])
  const [checks, setChecks] = useState(null)
  const [accountId, setAccountId] = useState('')
  const [query, setQuery] = useState('')
  const [status, setStatus] = useState('ALL')
  const [item, setItem] = useState('general')
  const [category, setCategory] = useState('general')
  const [each, setEach] = useState(2000)
  const [total, setTotal] = useState(5000)
  const [message, setMessage] = useState('')
  const [loading, setLoading] = useState(true)
  const [newAccount, setNewAccount] = useState('')
  const [openingBalance, setOpeningBalance] = useState(20000)

  async function refresh() {
    let nextAccounts = await api('/accounts')
    if (!nextAccounts.some(a => a.kind === 'USER') && !sessionStorage.getItem('agentpay.session')) {
      await api('/accounts', { method: 'POST', body: JSON.stringify({ id: 'demo-user', openingBalancePaise: 2000000 }) })
      nextAccounts = await api('/accounts')
    }
    const [nextPayments, nextChecks] = await Promise.all([
      api('/payments'), api('/checks')
    ])
    setAccounts(nextAccounts); setPayments(nextPayments); setChecks(nextChecks)
    if (!accountId && nextAccounts.find(a => a.kind === 'USER')) setAccountId(nextAccounts.find(a => a.kind === 'USER').id)
  }
  useEffect(() => { refresh().catch(e => setMessage(e.message)).finally(() => setLoading(false)) }, [])
  useEffect(() => { const timer = setInterval(() => refresh().catch(() => {}), 5000); return () => clearInterval(timer) }, [accountId])

  const selected = accounts.find(a => a.id === accountId)
  const filtered = useMemo(() => payments.filter(payment => {
    const haystack = `${payment.merchant} ${payment.item} ${payment.category} ${payment.reason} ${payment.accountId}`.toLowerCase()
    return (status === 'ALL' || payment.status === status) && haystack.includes(query.toLowerCase())
  }), [payments, query, status])

  async function createPermission(event) {
    event.preventDefault(); setMessage('')
    try {
      await api('/permissions', { method: 'POST', body: JSON.stringify({
        accountId, maxPerPaymentPaise: Number(each) * 100, maxTotalPaise: Number(total) * 100,
        askAbovePaise: Number(each) * 100, validSeconds: 3600,
        merchants: ['freshkart', 'dailybasket'], item, scopes: ['payments'], category
      }) })
      setMessage('Permission created with signed scope and category.')
    } catch (error) { setMessage(error.message) }
  }
  async function logout() {
    try { await api('/auth/logout', { method: 'POST' }) } finally { sessionStorage.removeItem('agentpay.session'); onLogout() }
  }
  async function transition(payment, action) {
    setMessage('')
    try { await api(`/payments/${payment.id}/${action}`, { method: 'POST' }); await refresh() }
    catch (error) { setMessage(error.message) }
  }
  async function createAccount(event) {
    event.preventDefault(); setMessage('')
    try {
      await api('/accounts', { method: 'POST', body: JSON.stringify({ id: newAccount, openingBalancePaise: Number(openingBalance) * 100, currency: 'INR' }) })
      setNewAccount(''); await refresh(); setMessage('Account created and selected.')
    } catch (error) { setMessage(error.message) }
  }

  const statusCounts = useMemo(() => ['APPROVED', 'PENDING', 'BLOCKED', 'CANCELLED', 'REFUNDED']
    .map(name => ({ name, count: payments.filter(payment => payment.status === name).length })), [payments])
  const maxBalance = Math.max(1, ...accounts.map(account => Number(account.balancePaise || 0)))

  if (loading) return <main className="shell"><div className="loading">Loading secure dashboard…</div></main>
  return <main className="shell">
    <header className="header"><div><p className="eyebrow">PAYMENT AUTHORIZATION CONTROL PLANE</p><h1>AgentPay Guard</h1><p className="muted">Fixed rules stand between an AI agent and the ledger.</p></div><button className="secondary" onClick={logout}>Sign out</button></header>
    <div className="metrics"><Metric label="Selected balance" value={selected ? money(selected.balancePaise) : '—'} /><Metric label="Ledger" value={checks?.ledgerBalanced ? 'Balanced' : 'Review'} good={checks?.ledgerBalanced} /><Metric label="Audit chain" value={checks?.firstDamagedAuditRow ? `Damaged at ${checks.firstDamagedAuditRow}` : 'Intact'} good={!checks?.firstDamagedAuditRow} /></div>
    <div className="grid">
      <section className="card"><div className="section-heading"><div><p className="eyebrow">ACCOUNT CONTEXT</p><h2>Choose an account</h2></div></div><label>Account<select value={accountId} onChange={e => setAccountId(e.target.value)}><option value="">Select an account…</option>{accounts.filter(a => a.kind === 'USER').map(a => <option key={a.id} value={a.id}>{a.id} · {money(a.balancePaise)} {a.currency || 'INR'}</option>)}</select></label><form onSubmit={createAccount} className="account-create"><label>New account ID<input value={newAccount} onChange={e => setNewAccount(e.target.value)} pattern="[a-z0-9-]{1,40}" placeholder="travel-budget" required /></label><label>Opening balance ₹<input type="number" min="1" value={openingBalance} onChange={e => setOpeningBalance(e.target.value)} required /></label><button className="secondary">Open account</button></form><p className="hint">Permissions are scoped to the selected account owner.</p></section>
      <section className="card"><div className="section-heading"><div><p className="eyebrow">SIGNED POLICY</p><h2>Create a permission</h2></div></div><form onSubmit={createPermission} className="stack"><div className="two"><label>Max/payment ₹<input type="number" min="1" value={each} onChange={e => setEach(e.target.value)} /></label><label>Total budget ₹<input type="number" min="1" value={total} onChange={e => setTotal(e.target.value)} /></label></div><div className="two"><label>Item<input value={item} onChange={e => setItem(e.target.value)} pattern="[a-z0-9-]{1,80}" /></label><label>Category<input value={category} onChange={e => setCategory(e.target.value)} pattern="[a-z0-9-]{1,80}" /></label></div><button disabled={!accountId}>Sign permission</button></form>{message && <p className="notice" role="status">{message}</p>}</section>
    </div>
    <div className="charts"><section className="card"><div className="section-heading"><div><p className="eyebrow">LEDGER BALANCES</p><h2>Account balance view</h2></div></div><div className="bars">{accounts.filter(a => a.kind === 'USER').map(account => <div className="bar-row" key={account.id}><span>{account.id}</span><div className="bar-track"><div className="bar-fill" style={{ width: `${Math.max(3, Number(account.balancePaise || 0) / maxBalance * 100)}%` }} /></div><strong>{money(account.balancePaise)}</strong></div>)}</div></section><section className="card"><div className="section-heading"><div><p className="eyebrow">PAYMENT OUTCOMES</p><h2>Request status mix</h2></div></div><div className="bars">{statusCounts.map(item => <div className="bar-row" key={item.name}><span className={`badge ${item.name}`}>{item.name}</span><div className="bar-track"><div className={`bar-fill ${item.name}`} style={{ width: `${Math.max(item.count ? 5 : 0, item.count / Math.max(1, payments.length) * 100)}%` }} /></div><strong>{item.count}</strong></div>)}</div></section></div>
    <section className="card"><div className="section-heading"><div><p className="eyebrow">LIVE LEDGER ACTIVITY</p><h2>Payment requests</h2></div><span className="live-dot">● Live</span></div><div className="filters"><input aria-label="Search payments" placeholder="Search merchant, item, reason…" value={query} onChange={e => setQuery(e.target.value)} /><select aria-label="Filter by status" value={status} onChange={e => setStatus(e.target.value)}><option>ALL</option><option>APPROVED</option><option>PENDING</option><option>BLOCKED</option><option>CANCELLED</option><option>REFUNDED</option></select></div>{filtered.length ? <div className="table-wrap"><table><thead><tr><th>Time</th><th>Merchant / item</th><th>Account</th><th>Amount</th><th>Status</th><th>Reason</th><th>Action</th></tr></thead><tbody>{filtered.map(p => <tr key={p.id}><td>{date(p.createdAt)}</td><td><strong>{p.merchant}</strong><span className="subline">{p.item} · {p.category}</span></td><td>{p.accountId || 'Unknown'}</td><td>{money(p.amountPaise)}</td><td><span className={`badge ${p.status}`}>{p.status}</span></td><td>{p.reason}</td><td>{p.status === 'PENDING' && <button className="table-action" onClick={() => transition(p, 'cancel')}>Cancel</button>}{p.status === 'APPROVED' && <button className="table-action" onClick={() => transition(p, 'refund')}>Refund</button>}</td></tr>)}</tbody></table></div> : <div className="empty">No payment requests match the current filter.</div>}</section>
  </main>
}

function Metric({ label, value, good }) { return <div className="metric"><span>{label}</span><strong className={good === undefined ? '' : good ? 'good' : 'bad'}>{value}</strong></div> }
function App() { const [authenticated, setAuthenticated] = useState(Boolean(sessionStorage.getItem('agentpay.session'))); return authenticated ? <Dashboard onLogout={() => setAuthenticated(false)} /> : <main className="auth-shell"><AuthPanel onAuthenticated={() => setAuthenticated(true)} /><button className="demo-link" onClick={() => setAuthenticated(true)}>Continue in demo presentation mode</button></main> }

createRoot(document.getElementById('root')).render(<App />)
