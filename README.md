# AgentPay Guard

AI agents are starting to pay for things, but a web page can trick them with hidden text.
AgentPay Guard sits between the agent and the money. **The agent can only ask. Fixed rules or the user decide.**

All money, shops and accounts here are fake.

## Quick start

You need **Java 17+** and **Python 3.9+**. You don't need to install PostgreSQL or Maven.

```
cd backend
./mvnw spring-boot:test-run          (Windows: .\mvnw.cmd spring-boot:test-run)
```

The first run downloads libraries. When you see `Started AgentPayApplication`, open http://localhost:8080.

In a second terminal:

```
cd agent
python attacks.py
```

To run the tests: `./mvnw test` in `backend`. In quick start, all data is deleted when you stop the app.

## Demo (2 minutes)

1. On the dashboard, click **Create permission**.
2. In the attacker panel, send Rs 50,000 to `quickcash`. It is blocked, with reasons.
3. Tick **Send the same order twice** and pay Rs 900 to `freshkart`. It charges once.
4. Tick **Edit the signed permission**. It is blocked.
5. Pay Rs 1,800 to `freshkart`. It waits for you to approve or reject.
6. Click **Copy token**, then let the agent read a page with hidden text:
   `python agent.py --token PASTE_HERE --page pages/trap.html`

## How a payment works

Read `PaymentService.pay()` first. It has five steps:

1. **Is the permission genuine?** (`PermissionSigner`) If the agent edited it, the signature won't match.
2. **Lock the permission.** Two payments can't check the same budget at the same moment.
3. **Seen this order before?** Return the old answer and move no money.
4. **Check the rules.** (`RuleEngine`) Shop, signed item, limit, budget, expiry, cancelled. Large payments wait for the user.
5. **Move the money.** (`Ledger`) One minus row and one plus row, which always add up to zero.

| File | Job |
|---|---|
| `schema.sql` | The five tables |
| `PermissionSigner` | Makes and checks signed permissions |
| `RuleEngine` | The if-conditions |
| `Ledger` | Moves money safely |
| `AuditLog` | A history where edits get noticed |
| `WebConfig` | Separate keys for the user and the agent |
| `agent/agent.py` | The shopping agent |
| `agent/attacks.py` | 20 attacks and 10 normal payments |

## Questions an interviewer may ask

**Why not ask an AI whether a payment is safe?** An AI can be tricked by the same text. An if-condition can't.

**What happens if two payments arrive together?** `SELECT ... FOR UPDATE` makes the second one wait for the first, so it sees the updated budget.

**How do you avoid deadlocks?** Every transfer locks accounts in the same order (by id).

**What if the server crashes halfway?** Everything is in one database transaction, so all of it is saved or none of it.

**Why paise and not rupees with decimals?** Decimals like 0.1 aren't exact in floating point.

**What is slow?** The audit log lets one transaction write at a time. To grow, use one chain per account.

## What it does not solve

- **Cart details beyond the signed item.** The demo now binds one item name into the permission. A production version should extend this to a canonical signed cart with SKU, quantity, and price.
- Someone with full database access could rebuild the whole audit chain, or delete its newest rows. Saving the latest hash somewhere else would reveal that.
- The two API keys are a demo. A real system needs logins and must check who owns each account.
- The default agent is a simple simulation that always falls for tricks. The numbers measure the guard, not how often a real AI is fooled.

## Use a real AI model (optional)

Works with any OpenAI-compatible API, such as Ollama on your own computer:

```
LLM_MODEL=llama3.2 python agent.py --token PASTE_HERE --page pages/trap.html --llm
```

On Windows PowerShell, run `$env:LLM_MODEL="llama3.2"` first. Set `LLM_URL` and `LLM_KEY` for other providers.

## Keep your data (optional)

Run `docker compose up -d`, then `./mvnw spring-boot:run` in `backend`.

If you put this online, set `DEMO_MODE=false`, `USER_KEY`, `AGENT_KEY` and `SIGNING_SECRET`.
The dashboard uses the demo keys, so it needs a login first.
