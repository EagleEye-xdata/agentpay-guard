import React, { useEffect, useState } from 'react'
import { api } from './api'

export default function AgentIdentityPanel() {
  const [open, setOpen] = useState(false)
  const [agents, setAgents] = useState([])
  const [name, setName] = useState('')
  const [secret, setSecret] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function load() {
    try { setAgents(await api('/agents')); setError('') } catch (e) { setError(e.message) }
  }

  useEffect(() => { load() }, [])

  async function register(event) {
    event.preventDefault(); setBusy(true); setError('')
    try { const created = await api('/agents', { method: 'POST', body: JSON.stringify({ name, scopes: ['payments'] }) }); setSecret(created); setName(''); await load() }
    catch (e) { setError(e.message) } finally { setBusy(false) }
  }

  async function rotate(id) {
    setBusy(true); setError('')
    try { setSecret(await api(`/agents/${id}/rotate`, { method: 'POST' })) }
    catch (e) { setError(e.message) } finally { setBusy(false) }
  }

  async function copy(value) {
    try { await navigator.clipboard.writeText(value); setError('Copied to clipboard.') }
    catch { setError('Clipboard access was unavailable. Copy the value manually.') }
  }

  return <aside className={`agent-drawer ${open ? 'is-open' : ''}`} aria-label="Agent registry">
    <button className="agent-drawer-toggle" onClick={() => setOpen(!open)} aria-expanded={open} aria-controls="agent-registry-panel"><span className="agent-drawer-pulse" />Agents <span>{open ? '↓' : '→'}</span></button>
    {open && <div className="agent-drawer-card" id="agent-registry-panel">
      <div className="agent-drawer-heading"><div><p className="eyebrow">IDENTITY CONTROL</p><h2>Agent registry</h2></div><button className="icon-button" onClick={() => setOpen(false)} aria-label="Close agent registry">×</button></div>
      <p className="panel-note">Every runtime gets its own scoped key. Plaintext keys appear only once.</p>
      <form className="agent-form" onSubmit={register}><label>Agent name<input value={name} onChange={e => setName(e.target.value)} pattern="[a-z0-9-]{1,40}" placeholder="checkout-bot" required /></label><button disabled={busy}>{busy ? 'Registering…' : 'Register agent'} <span>→</span></button></form>
      {agents.map(agent => <div className="agent-row" key={agent.id}><div><strong>{agent.name}</strong><small>{agent.scopes} · {agent.active ? 'active' : 'inactive'}</small></div><button className="table-action" disabled={busy} onClick={() => rotate(agent.id)}>Rotate</button></div>)}
      {secret && <div className="agent-secret"><p><strong>Save this credential now</strong><span>It will not be shown again.</span></p><code>{secret.apiKey}</code><div><button className="secondary" onClick={() => copy(secret.apiKey)}>Copy key</button><button className="secondary" onClick={() => copy(secret.id)}>Copy agent ID</button></div></div>}
      {error && <p className={error.startsWith('Copied') ? 'copy-note' : 'error'} role={error.startsWith('Copied') ? 'status' : 'alert'} aria-live="polite">{error}</p>}
    </div>}
  </aside>
}
