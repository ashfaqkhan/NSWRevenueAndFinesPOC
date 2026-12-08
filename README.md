# NSW Revenue and Fines API

This repository is an interview exercise, not an implementation of Revenue NSW
business rules. Actual eligibility and review outcomes may differ.

## Current status

This is a security-focused prototype, not a production service. It supports
retrieving one's own fine, submitting a review, requesting a pending payment,
assigning a review and recording a review decision. It does not integrate with
a payment provider, send notifications, or apply review decisions to fine
balances. Payment requests never charge a card or change a balance. It is not
suitable for deployment or real data.

## Security configuration

Configure these required properties before starting the application:

```shell
export FINES_SECURITY_ISSUER=https://identity.example
export FINES_SECURITY_JWK_SET_URI=https://identity.example/.well-known/jwks.json
export FINES_SECURITY_AUDIENCE=fines-api
```

Both URLs must use HTTPS. Tokens must have a valid signature, the configured
issuer and audience, an expiration and a non-empty subject. The trusted issuer
must issue a top-level `roles` array containing only the application roles it
intends to grant: `CITIZEN`, `REVIEW_OFFICER`, and `ADMIN`. `sub` must be a
stable issuer-scoped identifier, at most 100 characters, and is matched exactly
against the fine's `person_id` and the assigned officer's identifier. Protect
role issuance and ensure that identifier mappings are provisioned correctly. Use
a distinct API audience for access tokens, not the audience of OIDC ID tokens.
All routes not explicitly enabled are denied, including actuator and API docs.

Citizens can access only their own fines, submit reviews and create pending
payment requests. An administrator assigns a submitted review to an officer.
Only that officer can decide it; an officer cannot decide their own review or a
review of their own fine. Assignment and decisions are audited without storing
request bodies or bearer tokens in audit details. Applications must not enable
request-body or authorization-header logging.

| Method | Path | Role | Body |
|---|---|---|---|
| GET | `/api/fines/{id}` | CITIZEN | |
| POST | `/api/fines/{id}/reviews` | CITIZEN | `{"reason":"..."}` |
| POST | `/api/fines/{id}/payments` | CITIZEN | `{"amount":10.00,"currency":"AUD","idempotencyKey":"unique-key"}` |
| POST | `/api/admin/reviews/{id}/assignment` | ADMIN | `{"officerId":"subject"}` |
| POST | `/api/reviews/{id}/decision` | REVIEW_OFFICER | `{"decision":"APPROVED","reason":"..."}` |

Review decisions may be `APPROVED` or `REJECTED`. Payment idempotency keys
are globally unique; reusing one returns 409 and does not create another
request. Payment processing requires a separate, properly secured integration.

Run the integration tests with Java 17 and Maven:

```shell
mvn test
```

The H2 database is in memory and is recreated when the application stops. Flyway
creates `fines`, `fine_reviews`, `payments`, `notifications` and `audit_events`.
Reviews, payments and notifications reference their fine; notifications can
also reference a review or payment.
