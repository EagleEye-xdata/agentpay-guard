import React, { useEffect, useMemo, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { api, login } from './api'
import './styles.css'

const money = (paise) => `₹${(Number(paise || 0) / 100).toLocaleString('en-IN', { maximumFractionDigits: 2 })}`
const date = (value) => value ? new Date(value).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) : '—'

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
    } catch (error) { setMessage(error.message) } finally { setBusy(false) }
  }
  return <main className="auth-shell">
    <section className="auth-card">
      <div className="brand-lockup"><span className="brand-mark">SC</span><span>Second Check</span></div>
      <div className="auth-intro"><p className="eyebrow">PAYMENT CONTROL FOR AGENTS</p><h1>Keep the final say.</h1><p className="lede">A signed permission is not a blank cheque. Review what your agent wants to do before money moves.</p></div>
      <form onSubmit={submit} className="stack" noValidate>
        <label>Username<input value={username} onChange={e => setUsername(e.target.value)} required pattern="[a-z0-9-]{3,40}" autoComplete="username" /></label>
        <label>Password<input value={password} onChange={e => setPassword(e.target.value)} required type="password" minLength="12" autoComplete={mode === 'login' ? 'current-password' : 'new-password'} /></label>
        <button disabled={busy}>{busy ? 'Checking…' : mode === 'login' ? 'Sign in' : 'Create account'}<span aria-hidden="true">→</span></button>
      </form>
      {message && <p className="error" role="alert">{message}</p>}
      <button className="text-button" onClick={() => { setMode(mode === 'login' ? 'register' : 'login'); setMessage('') }}>{mode === 'login' ? 'Create a new account' : 'Already registered? Sign in'}</button>
      <div className="auth-note"><span className="status-dot" /> <span>Rules run before the risk model. Blocked payments never get silently approved.</span></div>
    </section>
    <p className="auth-foot">Second Check · local payment authorization workspace</p>
  </main>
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
  const [view, setView] = useState('overview')

  async function refresh() {
    let nextAccounts = await api('/accounts')
    if (!nextAccounts.some(a => a.kind === 'USER') && !sessionStorage.getItem('secondcheck.session')) {
      await api('/accounts', { method: 'POST', body: JSON.stringify({ id: 'demo-user', openingBalancePaise: 2000000 }) })
      nextAccounts = await api('/accounts')
    }
    const [nextPayments, nextChecks] = await Promise.all([api('/payments'), api('/checks')])
    setAccounts(nextAccounts); setPayments(nextPayments); setChecks(nextChecks)
    if (!accountId && nextAccounts.find(a => a.kind === 'USER')) setAccountId(nextAccounts.find(a => a.kind === 'USER').id)
  }
  useEffect(() => { refresh().catch(e => setMessage(e.message)).finally(() => setLoading(false)) }, [])
  useEffect(() => { const timer = setInterval(() => refresh().catch(() => {}), 5000); return () => clearInterval(timer) }, [accountId])

  const selected = accounts.find(a => a.id === accountId)
  const pending = payments.filter(p => p.status === 'PENDING')
  const blocked = payments.filter(p => p.status === 'BLOCKED')
  const filtered = useMemo(() => payments.filter(payment => {
    const haystack = `${payment.merchant} ${payment.item} ${payment.category} ${payment.reason} ${payment.accountId}`.toLowerCase()
    return (status === 'ALL' || payment.status === status) && haystack.includes(query.toLowerCase())
  }), [payments, query, status])
  const statusCounts = useMemo(() => ['APPROVED', 'PENDING', 'BLOCKED', 'CANCELLED', 'REFUNDED'].map(name => ({ name, count: payments.filter(payment => payment.status === name).length })), [payments])
  const maxBalance = Math.max(1, ...accounts.map(account => Number(account.balancePaise || 0)))

  async function createPermission(event) {
    event.preventDefault(); setMessage('')
    try {
      await api('/permissions', { method: 'POST', body: JSON.stringify({ accountId, maxPerPaymentPaise: Number(each) * 100, maxTotalPaise: Number(total) * 100, askAbovePaise: Number(each) * 100, validSeconds: 3600, merchants: ['freshkart', 'dailybasket'], item, scopes: ['payments'], category }) })
      setMessage('Permission signed. The agent can now request within these limits.')
    } catch (error) { setMessage(error.message) }
  }
  async function logout() { try { await api('/auth/logout', { method: 'POST' }) } finally { sessionStorage.removeItem('secondcheck.session'); onLogout() } }
  async function transition(payment, action) { setMessage(''); try { await api(`/payments/${payment.id}/${action}`, { method: 'POST' }); await refresh() } catch (error) { setMessage(error.message) } }
  async function createAccount(event) {
    event.preventDefault(); setMessage('')
    try { await api('/accounts', { method: 'POST', body: JSON.stringify({ id: newAccount, openingBalancePaise: Number(openingBalance) * 100, currency: 'INR' }) }); setNewAccount(''); await refresh(); setMessage('Account opened and selected.') } catch (error) { setMessage(error.message) }
  }

  if (loading) return <main className="shell"><div className="loading"><span className="spinner" />Loading your control room…</div></main>
  return <main className="shell">
    <header className="topbar">
      <div className="brand-lockup"><span className="brand-mark">SC</span><span>Second Check</span></div>
      <nav className="nav-tabs" aria-label="Main navigation"><button className={view === 'overview' ? 'active' : ''} onClick={() => setView('overview')}>Overview</button><button className={view === 'payments' ? 'active' : ''} onClick={() => setView('payments')}>Payments <span className="nav-count">{pending.length || ''}</span></button><button className={view === 'permissions' ? 'active' : ''} onClick={() => setView('permissions')}>Permissions</button></nav>
      <div className="topbar-actions"><span className="online"><span className="status-dot" />Protected</span><button className="icon-button" onClick={logout} aria-label="Sign out">↗</button></div>
    </header>

    <section className="hero-row"><div><p className="eyebrow">CONTROL ROOM / {new Date().toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' }).toUpperCase()}</p><h1>Money moves when <span>you say so.</span></h1><p className="lede">Review agent requests, inspect the reason, and keep every decision traceable.</p></div><div className="account-switcher"><label>Active account<select value={accountId} onChange={e => setAccountId(e.target.value)}><option value="">Choose account…</option>{accounts.filter(a => a.kind === 'USER').map(a => <option key={a.id} value={a.id}>{a.id} · {money(a.balancePaise)}</option>)}</select></label><span className="account-balance">{selected ? money(selected.balancePaise) : '—'} <small>available</small></span></div></section>
    {message && <div className="global-notice" role="status"><span>✓</span>{message}<button onClick={() => setMessage('')} aria-label="Dismiss message">×</button></div>}

    <section className="attention-grid"><article className={`attention-card ${pending.length ? 'needs-action' : 'clear'}`}><div className="attention-icon">{pending.length ? '!' : '✓'}</div><div><p className="eyebrow">{pending.length ? 'NEEDS YOUR DECISION' : 'NOTHING WAITING'}</p><h2>{pending.length ? `${pending.length} payment${pending.length > 1 ? 's' : ''} need review` : 'The queue is clear'}</h2><p>{pending.length ? 'A request is waiting because it crossed a rule or risk threshold.' : 'New requests will appear here as the agent works.'}</p></div><button className="text-link" onClick={() => { setView('payments'); setStatus('PENDING') }}>Review queue →</button></article><article className="posture-card"><div className="posture-head"><p className="eyebrow">PROTECTION POSTURE</p><span className="badge APPROVED">Operational</span></div><div className="posture-items"><Posture label="Ledger" value={checks?.ledgerBalanced ? 'Balanced' : 'Review'} good={checks?.ledgerBalanced} /><Posture label="Audit chain" value={checks?.firstDamagedAuditRow ? 'Damaged' : 'Intact'} good={!checks?.firstDamagedAuditRow} /><Posture label="Rule engine" value="First decision" good /></div></article></section>
    <section className="metric-strip"><Metric label="Available balance" value={selected ? money(selected.balancePaise) : '—'} detail={selected?.currency || 'INR'} /><Metric label="Awaiting review" value={pending.length} detail={pending.length ? 'action needed' : 'all clear'} alert={pending.length > 0} /><Metric label="Blocked safely" value={blocked.length} detail="rule or risk decision" /><Metric label="Ledger status" value={checks?.ledgerBalanced ? 'Balanced' : 'Review'} detail={checks?.firstDamagedAuditRow ? 'audit issue found' : 'audit intact'} good={checks?.ledgerBalanced && !checks?.firstDamagedAuditRow} /></section>

    {(view === 'overview' || view === 'permissions') && <section className="workbench-grid"><section className="panel policy-panel"><PanelHeading eyebrow="SIGNED POLICY" title="Set the boundary" note="The agent can ask. The policy decides what is possible." /><form onSubmit={createPermission} className="stack"><div className="form-row"><label>Maximum per payment<input type="number" min="1" value={each} onChange={e => setEach(e.target.value)} /><span className="field-suffix">₹</span></label><label>Total allowance<input type="number" min="1" value={total} onChange={e => setTotal(e.target.value)} /><span className="field-suffix">₹</span></label></div><div className="form-row"><label>What can be bought<input value={item} onChange={e => setItem(e.target.value)} pattern="[a-z0-9-]{1,80}" /><span className="field-help">Match the signed item scope.</span></label><label>Spending category<input value={category} onChange={e => setCategory(e.target.value)} pattern="[a-z0-9-]{1,80}" /><span className="field-help">Used in the audit trail.</span></label></div><div className="policy-summary"><span className="summary-mark">↳</span><p>Requests above <strong>{money(Number(each) * 100)}</strong> will ask you first. The policy expires after one hour.</p></div><button disabled={!accountId}>Sign this permission <span>→</span></button></form></section><section className="panel account-panel"><PanelHeading eyebrow="ACCOUNT CONTEXT" title="Open a budget" note="Separate accounts make agent spend easy to reason about." /><form onSubmit={createAccount} className="stack"><label>New account ID<input value={newAccount} onChange={e => setNewAccount(e.target.value)} pattern="[a-z0-9-]{1,40}" placeholder="travel-budget" required /><span className="field-help">Lowercase letters, numbers, and hyphens.</span></label><label>Opening balance<input type="number" min="1" value={openingBalance} onChange={e => setOpeningBalance(e.target.value)} required /><span className="field-suffix">₹</span></label><button className="secondary">Open account <span>→</span></button></form><div className="account-list">{accounts.filter(a => a.kind === 'USER').slice(0, 3).map(a => <div className="account-line" key={a.id}><span>{a.id}</span><strong>{money(a.balancePaise)}</strong></div>)}</div></section></section>}

    {(view === 'overview' || view === 'payments') && <><section className="chart-grid"><section className="panel chart-panel"><PanelHeading eyebrow="BALANCES" title="Budget position" note="Current user-owned accounts." /><div className="bars">{accounts.filter(a => a.kind === 'USER').map(account => <div className="bar-row" key={account.id}><div className="bar-label"><span>{account.id}</span><strong>{money(account.balancePaise)}</strong></div><div className="bar-track"><div className="bar-fill" style={{ width: `${Math.max(3, Number(account.balancePaise || 0) / maxBalance * 100)}%` }} /></div></div>)}</div></section><section className="panel chart-panel"><PanelHeading eyebrow="OUTCOMES" title="Request mix" note="The system records every decision." /><div className="bars">{statusCounts.map(entry => <div className="bar-row" key={entry.name}><div className="bar-label"><span className={`badge ${entry.name}`}>{entry.name}</span><strong>{entry.count}</strong></div><div className="bar-track"><div className={`bar-fill ${entry.name}`} style={{ width: `${Math.max(entry.count ? 5 : 0, entry.count / Math.max(1, payments.length) * 100)}%` }} /></div></div>)}</div></section></section><section className="panel activity-panel"><div className="section-heading"><div><p className="eyebrow">LIVE LEDGER ACTIVITY</p><h2>Payment requests</h2><p className="panel-note">Updates automatically while the agent is running.</p></div><span className="live-dot"><span className="status-dot" />Live</span></div><div className="filters"><label className="search-field">Search<input aria-label="Search payments" placeholder="Merchant, item, reason…" value={query} onChange={e => setQuery(e.target.value)} /></label><label>Status<select aria-label="Filter by status" value={status} onChange={e => setStatus(e.target.value)}><option>ALL</option><option>APPROVED</option><option>PENDING</option><option>BLOCKED</option><option>CANCELLED</option><option>REFUNDED</option></select></label></div>{filtered.length ? <div className="table-wrap"><table><thead><tr><th>Payment</th><th>Account</th><th>Amount</th><th>Decision</th><th>Reason</th><th /></tr></thead><tbody>{filtered.map(p => <tr key={p.id}><td><strong>{p.merchant}</strong><span className="subline">{p.item} · {date(p.createdAt)}</span></td><td>{p.accountId || 'Unknown'}</td><td>{money(p.amountPaise)}</td><td><span className={`badge ${p.status}`}>{p.status}</span></td><td className="reason-cell">{p.reason}</td><td>{p.status === 'PENDING' && <button className="table-action" onClick={() => transition(p, 'cancel')}>Cancel</button>}{p.status === 'APPROVED' && <button className="table-action" onClick={() => transition(p, 'refund')}>Refund</button>}</td></tr>)}</tbody></table></div> : <div className="empty"><span className="empty-icon">⌁</span><strong>No requests in this view</strong><span>{query || status !== 'ALL' ? 'Try clearing the search or status filter.' : 'When your agent requests money, the full reason will appear here.'}</span></div>}</section></>}
    <footer className="footer"><span>Second Check</span><span>Rules first · decisions traceable · money stays yours</span><span>{new Date().getFullYear()}</span></footer>
  </main>
}

function PanelHeading({ eyebrow, title, note }) { return <div className="section-heading"><div><p className="eyebrow">{eyebrow}</p><h2>{title}</h2><p className="panel-note">{note}</p></div></div> }
function Metric({ label, value, detail, alert, good }) { return <div className="metric"><span>{label}</span><strong className={alert ? 'alert-text' : good ? 'good' : ''}>{value}</strong><small>{detail}</small></div> }
function Posture({ label, value, good }) { return <div className="posture-item"><span className={`posture-check ${good ? 'good' : 'bad'}`}>{good ? '✓' : '!'}</span><div><span>{label}</span><strong>{value}</strong></div></div> }
function App() { const [authenticated, setAuthenticated] = useState(Boolean(sessionStorage.getItem('secondcheck.session'))); return authenticated ? <Dashboard onLogout={() => setAuthenticated(false)} /> : <AuthPanel onAuthenticated={() => setAuthenticated(true)} /> }

createRoot(document.getElementById('root')).render(<App />)
