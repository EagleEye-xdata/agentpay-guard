# Production-readiness record

AgentPay Guard is a high-risk portfolio demo because it handles authentication,
authorization, ledger transfers, and payment decisions. This record separates the
evidence that exists in the repository from deployment evidence that must be supplied
by the operator.

## Decision

**Defer production launch.** The application is suitable for a controlled interview
demo and local integration testing. A production launch remains blocked until the
deployment owner supplies HTTPS termination, managed secret storage and rotation,
backup/restore evidence, operational alerting, and an external audit-anchor service.

## Evidence checklist

| Category | Evidence in this repository | Gap / owner |
|---|---|---|
| Ownership | `README.md` describes the service boundary and demo operator workflow. | Production owner and escalation path must be named by the deploying team. |
| User outcome | Prevent unauthorized, duplicate, or over-budget agent payments. | Define production success metrics and target error budget. |
| Dependencies | PostgreSQL, Spring Boot, and the optional React/Vite build are documented. Compose waits for PostgreSQL health. | Record versions, patch cadence, and managed-service owner. |
| SLOs | `/health`, Actuator metrics, request IDs, and structured request logs exist. | Set availability, latency, and payment-decision SLOs plus alerts. |
| Observability | `/actuator/metrics`, Prometheus endpoint, request logs, and readiness probe. | Connect metrics/logs to a monitored environment and alert routing. |
| Support | README quick start and threat model. | Add a 24/7 or business-hours runbook and escalation matrix. |
| Security | Authentication, ownership checks, hashed API keys, signed permissions, CSRF, validation, rate limiting, and CI tests. | Complete independent security review and production identity-provider integration. |
| Data | PostgreSQL schema, ledger balance checks, and hash-chained audit rows. | Rehearse encrypted backups, restore, retention, and deletion policy. |
| Rollback | Git history provides reversible application changes; Compose uses immutable build artifacts once published. | Rehearse database-compatible rollback and record recovery time. |
| Capacity | Atomic PostgreSQL rate-limit bucket and concurrency tests. | Run load tests and size the database, pool, and rate-limit store. |
| Cost | Local Compose profile is reproducible. | Add managed database, monitoring, egress, and backup cost estimates. |

## Deployment contracts

### HTTPS

Terminate TLS at the ingress, load balancer, or reverse proxy. Forward the original
scheme and host headers to the application; the production profile already enables
Spring forwarded-header handling. Do not expose the application container directly to
the public internet. The health check is intentionally plain HTTP on the private
container network.

### External audit anchoring

The database audit log is hash-chained and detects edits, but an administrator with
full database access could rewrite the entire chain. A production deployment must
periodically publish the latest audit head (`seq`, `hash`, and timestamp) to an
independent append-only system such as a WORM object store or an organization-owned
transparency service. The anchor operation should be asynchronous, idempotent, and
alert when the published head lags behind the database. No external anchor endpoint
is assumed or contacted by this demo.

### Secrets and backups

Inject `DB_PASSWORD`, `USER_KEY_HASH`, `AGENT_KEY_HASH`, and `SIGNING_SECRET` from a
secret manager. Rotate them through a planned deployment and never commit raw values.
Backups must be encrypted, access-controlled, and restore-tested before launch.
