# Changelog

## Unreleased — Security and presentation hardening

### Security

- Bound registered agent payment requests to the owning user’s permission, preventing a different tenant’s agent from spending with a leaked permission token.
- Added individually registered agent identities with hashed API keys, explicit scopes, one-time key display, and rotation support.
- Hardened agent ID parsing and exact scope matching.
- Included audit ownership metadata in the hash for all newly written audit rows, while preserving verification of legacy rows through a versioned hash format.
- Kept payment approval, cancellation, refund, reservation, and ledger checks atomic under database locking.

### Dashboard

- Added separate approval thresholds, currency-aware formatting, payment decisions, refund/cancellation actions, and degraded protection states.
- Added an Agent Registry drawer for registering, reviewing, rotating, and copying individually scoped agent credentials.
- Refreshed the embedded production bundle after the dashboard redesign.

### Documentation and verification

- Documented registered-agent headers, rotation, scopes, and API contracts in the README and OpenAPI specification.
- Added cross-owner authorization and audit-owner tampering regression tests.
- Verified the full backend test suite and ran a Playwright smoke test at desktop and mobile widths.

### Known production prerequisites

HTTPS termination, managed secret storage and rotation, external audit-head anchoring, encrypted backup/restore rehearsal, operational alerting, and canonical cart signing remain deployment-owner requirements documented in `docs/production-readiness.md`.
