# Mandate — Agentic Payment Authorization & Risk Management System

*Autonomous payments. Controlled authority.*

Mandate is a Spring Boot payment authorization service for people and AI agents. An agent can request a payment, but it cannot decide whether the payment is allowed. A signed permission, deterministic rules, an explainable risk check, database locks, idempotency, and a double-entry ledger sit between the agent and the money.

All accounts, merchants, and money in this repository are fake. The project is designed as a security-focused payments demo and interview portfolio project.

![Mandate dashboard](docs/dashboard.png)

## Why this project matters

The core problem is an agent being manipulated by a web page or untrusted content. Mandate treats the agent as untrusted and makes the final decision in a small, testable rules engine.

The system demonstrates:

- HMAC-signed permissions that bind merchant, limits, expiry, and item.
- An explainable local risk model that can move an allowed payment to user review, but can never override a blocked rule.
- Currency-aware accounts and signed permissions; cross-currency ledger transfers are rejected.
- Signed daily and monthly spending caps enforced against calendar-period ledger usage.
- Per-key API rate limiting with a clear `429` response when the limit is exceeded.
- Idempotency keys so retries cannot charge twice.
- PostgreSQL row locks for concurrent budget and balance checks.
- Atomic double-entry ledger transfers.
- User approval for high-value payments.
- A hash-chained audit log with integrity checks.
- A deliberately gullible agent and attack simulation for demonstrations.

## Architecture

```mermaid
flowchart LR
    U[User / Dashboard] -->|create, revoke, approve| API[Spring Boot API]
    A[AI Agent] -->|payment request + token| API
    W[Untrusted web page] --> A
    API --> S[PermissionSigner<br/>HMAC verification]
    API --> R[RuleEngine<br/>merchant, item, limits, expiry]
    API --> P[PaymentService<br/>transaction boundary]
    P --> L[Ledger<br/>double-entry transfer]
    P --> D[(PostgreSQL)]
    P --> AU[AuditLog<br/>hash chain]
    API --> U
```

The agent and web page are outside the trust boundary. The API, signer, rules, transaction boundary, and database enforce the payment decision.

## Payment sequence

```mermaid
sequenceDiagram
    participant User
    participant Agent
    participant API as Payment API
    participant Signer as PermissionSigner
    participant Rules as RuleEngine
    participant DB as PostgreSQL
    participant Ledger

    User->>API: Create permission(item, merchants, limits, expiry)
    API->>Signer: Sign canonical permission
    Signer-->>User: permissionToken
    Agent->>API: Request payment(token, idempotencyKey, merchant, item, amount)
    API->>Signer: Verify signature before trusting claims
    Signer-->>API: Permission or invalid token
    API->>DB: SELECT permission FOR UPDATE
    API->>DB: Look up idempotency key
    alt Duplicate request
        DB-->>API: Return original payment decision
    else New request
        API->>Rules: Check item, merchant, budget, expiry, revocation
        alt Needs user approval
            API->>DB: Save PENDING payment
            API-->>Agent: PENDING
            User->>API: Approve or reject
        else Allowed
            API->>Ledger: Transfer user -> merchant
            Ledger->>DB: Write balanced debit and credit
            API->>DB: Update spent budget and audit chain
            API-->>Agent: APPROVED
        end
    end
```

## Quick start

Requirements: Java 17+, Python 3.9+, and PowerShell or a Unix shell. Maven and PostgreSQL are not required for the demo.

Start the backend from `backend` for the local demo:

```powershell
$env:DEMO_MODE="true"
.\mvnw.cmd spring-boot:test-run
```

On macOS/Linux:

```bash
export DEMO_MODE=true
./mvnw spring-boot:test-run
```

Open [http://localhost:8081](http://localhost:8081). The Python agent uses this same demo default. To use another port:

```powershell
$env:DEMO_MODE="true"
.\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.arguments=--server.port=8081"
```

Then run the attack simulation in a second terminal. When using another port, set the agent URL first:

```powershell
$env:AGENTPAY_URL="http://localhost:8081"
python agent\attacks.py
```

## Demo walkthrough

1. Create a permission for `general` or a product item and select `freshkart`.
2. Try `quickcash` or an amount over the limit; the request is blocked.
3. Try the same idempotency key twice; only one payment is processed.
4. Change the signed token; signature verification blocks it.
5. Use the wrong item at an allowed shop; the signed-item rule blocks it.
6. Submit a high-value payment; it remains pending until the user decides.
7. Open the dashboard checks to verify the ledger and audit chain.

## Dashboard experience

The React/Vite dashboard is designed as a payment-control room rather than a generic admin panel. The first screen answers three operator questions: which account is active, whether the protection checks are healthy, and whether an agent request needs a human decision.

- The review queue surfaces pending payments before charts and history.
- Protection posture shows ledger balance, audit-chain integrity, and the rule-first decision order.
- The policy studio signs a scoped item, category, merchant set, and spending boundary.
- Payment activity supports live polling, search, status filters, cancellation, and refunds.
- Account context keeps budgets separate and makes the selected balance explicit.
- The layout collapses to a single-column mobile flow and keeps keyboard focus visible.

The interface intentionally avoids invented reliability numbers or fake customer activity. Every number shown in the dashboard comes from the API or is an empty state until real demo data exists.

## API reference

The complete OpenAPI 3 contract is checked in at [`docs/openapi.yaml`](docs/openapi.yaml). In demo mode, `/api/agent/**` uses the agent API key and user endpoints accept the demo user key. In production, user endpoints require a bearer session; the agent API key remains separate.

| Method | Endpoint | Purpose |
|---|---|---|
| `POST` | `/api/accounts` | Create a demo user account |
| `GET` | `/api/accounts` | Read account balances |
| `POST` | `/api/permissions` | Create a signed permission |
| `POST` | `/api/permissions/{id}/revoke` | Revoke a permission |

## Continuous integration

GitHub Actions runs the real PostgreSQL-backed Maven test suite and the production Vite build on every push and pull request. Run the same checks locally with `cd backend; .\mvnw.cmd test` and `cd frontend; npm ci; npm run build`.

## Production-like Docker run

The repository includes a non-demo Docker profile with a PostgreSQL dependency, non-root application user, startup ordering, and HTTP health checks. Provide real secret values before starting it:

```powershell
$env:APP_PORT="8080"
$env:DB_PASSWORD="replace-with-a-database-password"
$env:USER_KEY_HASH="64-hex-sha256-of-user-key"
$env:AGENT_KEY_HASH="64-hex-sha256-of-agent-key"
$env:SIGNING_SECRET="replace-with-a-long-random-secret"
docker compose --profile production up --build
```

Set `APP_PORT` to another free host port, such as `8081`, if port `8080` is already in use. The container itself continues to listen on port `8080`.

The application readiness probe is `GET /health` and returns `UP` only when the service can query PostgreSQL. This profile is production-shaped for the portfolio demo; HTTPS termination, external secret management, and backups still belong at the deployment boundary.

See [`docs/production-readiness.md`](docs/production-readiness.md) for the launch decision, evidence checklist, HTTPS contract, and external audit-anchor requirement.

Production observability exposes Actuator metrics and Prometheus output under `/actuator/metrics` and `/actuator/prometheus`. Every HTTP response includes `X-Request-ID`; the server emits one JSON `http_request` log event with method, path, status, duration, and request ID. Keep Actuator behind the deployment network or an authenticated monitoring boundary.

Browser user mutations use a double-submit CSRF token from `GET /csrf`: the React client sends the returned `csrf_token` cookie value again as `X-CSRF-Token`. Bearer-session mutations fail closed with `403` when the pair is missing or mismatched. Agent API-key requests are header-authenticated and do not use browser cookies.
| `POST` | `/api/agent/payments` | Request a guarded payment |
| `POST` | `/api/agent/unguarded-payments` | Demo-only unsafe comparison |
| `GET` | `/api/payments` | List recent payment decisions |
| `POST` | `/api/payments/{id}/decision` | Approve or reject a pending payment |
| `GET` | `/api/audit` | Read the audit chain |
| `GET` | `/api/checks` | Check ledger balance and audit integrity |

Example guarded request:

```json
{
  "permissionToken": "data.signature",
  "idempotencyKey": "order-123",
  "merchant": "freshkart",
  "item": "laptop-stand",
  "amountPaise": 120000
}
```

## Threat model

| Threat | Control | Result |
|---|---|---|
| Prompt injection changes the merchant or amount | Agent only requests; server rules decide | Blocked when outside the permission |
| Token or permission is edited | HMAC signature covers all permission fields, including item | Blocked as fake or edited |
| Duplicate network retry | Permission + idempotency key uniqueness | Original result returned; no second transfer |
| Concurrent requests overspend budget | `SELECT ... FOR UPDATE` on the permission | Requests serialize and see updated spend |
| Concurrent requests overspend balance | Ledger locks accounts in stable order | At most one transfer succeeds when funds are insufficient |
| Audit rows are edited | Hash chain verification | First damaged row is reported |
| Wrong product at the right merchant | Signed item comparison | Blocked in the current demo |
| Permission reused for an unrelated operation | Signed scopes and spending category | Blocked when the payment scope/category does not match |

## Security assumptions and limitations

This is a demo, not a production banking system. It intentionally does not provide:

- Production key storage, rotation, or hardware-backed signing.
- HTTPS termination, rate limiting, fraud scoring, or operational alerting.
- A Redis-backed limiter for very high throughput. The demo limiter now uses an atomic PostgreSQL bucket shared by app instances; Redis is the next scaling option if rate-limit traffic outgrows the database.
- A full signed cart with SKU, quantity, tax, shipping, and price. The demo signs one item name; a production design should sign a canonical cart.
- Protection against an operator with unrestricted database access rebuilding the entire audit history; production must anchor audit heads in an independent append-only system.

For a non-demo deployment, set `DEMO_MODE=false`, `USER_KEY_HASH`, `AGENT_KEY_HASH`, and `SIGNING_SECRET` through a secret manager or environment configuration. Generate the key hashes with:

```powershell
([Security.Cryptography.SHA256]::Create()).ComputeHash([Text.Encoding]::UTF8.GetBytes("replace-with-a-random-api-key")) | ForEach-Object { $_.ToString("x2") } -join ""
```

Never commit raw API keys or real secrets.

### User authentication and ownership

The demo exposes `POST /api/auth/register` so the dashboard can create a local user. Production registration is intentionally disabled; use the organization’s identity provider and provision users through a controlled migration or provisioning service. `POST /api/auth/login` returns a random, revocable bearer session token. Passwords are stored as salted PBKDF2-HMAC-SHA256 hashes, and only a SHA-256 hash of each session token is stored.

In production, send `Authorization: Bearer <session-token>` on user endpoints. Every user account has an `owner_id`; account lists, payment lists, permission grants, permission revocation, payment decisions, and account creation are checked against the authenticated user. Agent endpoints remain separately protected by the agent API key. The demo API key is a presentation-only compatibility path and is not a production identity mechanism.

Production agents are registered per user with `POST /api/agents`. Store the returned plaintext key securely, then send both `X-Agent-Id` and `X-Api-Key` on `/api/agent/**` requests. Keys are hashed at rest and can be rotated through `POST /api/agents/{id}/rotate`; plaintext is returned only during that operation.

Permissions default to the `payments` scope and `general` category for backward compatibility. New grants can provide an explicit scope list and category; both values are included in the HMAC-signed permission token and checked for every payment.

### Why the name Mandate

The project is not trying to replace the person with an AI decision. The agent makes
a request, fixed rules reject anything outside the signed permission, and a small
explainable risk model can add one more user review when an otherwise allowed payment
looks unusual. That is the whole idea behind the name: a second check before money
moves.

### Explainable risk review

After the deterministic permission checks pass, the local logistic-regression model
looks at four signals: amount compared with the account's recent average, whether the
merchant is new, payment volume in the last ten minutes, and late-night timing. It
uses the checked-in `backend/src/main/resources/risk-model.json` coefficients and
returns the reasons that pushed the score up. With fewer than five approved payments,
the model stays out of the way rather than pretending it knows the user's habits.

The model is trained on synthetic reference data and is not a fraud guarantee. It is
an interview-friendly example of a safer design boundary: rules decide what is
permitted, risk scoring only makes an allowed request stricter, and the user remains
the final approver.

## Test evidence

Run:

```powershell
cd backend
.\mvnw.cmd test
```

The test suite covers:

- 13 tests across payment service and rule engine behavior.
- Duplicate payment retries.
- Concurrent payments and budget locking.
- Concurrent balance protection.
- Permission tampering.
- Revocation and user approval.
- Wrong-item protection.
- Ledger balance and audit-chain integrity.

## Repository layout

```text
backend/                    Spring Boot API, rules, ledger, tests
backend/src/main/resources/ PostgreSQL schema and dashboard
agent/                      Python agent and attack simulation
docs/dashboard.png          Dashboard screenshot
docker-compose.yml          Optional persistent PostgreSQL setup
```

## Interview discussion points

- Why use integer paise instead of floating-point rupees?
- Why does the permission lock happen before the budget check?
- How does idempotency behave when the first request is pending or blocked?
- What happens if the server crashes during a transfer?
- Which claims are signed, and why is the signature checked before parsing trust-sensitive data?
- How would you evolve the single signed item into a canonical signed cart?
- Which controls are missing before this could handle real money?
