# adjustment-approval-service

开发交接见 [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md)，迁移和开关见 [实施记录](OUTBOX_IMPLEMENTATION.md)，原设计见 [OUTBOX_DESIGN.md](OUTBOX_DESIGN.md)。

Manager pending approvals API using Spring Boot 4.1.2 and Java 21.

Run Auth (dev profile, 8085) and Submission (8081) first. Auth and Approval
must share the same APPROVAL_CLIENT_SECRET environment value or local
git-ignored .env.approval file in the inventory root.

GET /api/approvals/pending accepts an approval-service access token with
MANAGER and approval.access. Optional parameters are storeId, page (default 0)
and size (default 20, maximum 100). Omitting storeId queries all authorized stores.
Approval exchanges the token for submission.pending.read and calls Submission
at SUBMISSION_SERVICE_BASE_URL (default http://localhost:8081).
The response contains principalName, items, page, size, totalElements and totalPages.

Managers use the same approval.access token for both decisions.

| POST endpoint | Request body | Delegated scope | Result |
| --- | --- | --- | --- |
| `/api/approvals/{requestId}/approve` | None | `submission.approve` | APPROVED |
| `/api/approvals/{requestId}/deny` | `{"description":"Missing documentation"}` | `submission.reject` | REJECTED |

Approval maps deny to Submission's reject endpoint. The reason must be nonblank
and at most 500 characters. Submission checks store access under a write lock
and saves the decision and employee notification in one transaction.
Invalid input returns 400, unauthorized store access 403, a missing request 404
and a decision on a non-pending request 409.

Run from this directory:

```shell
mvn spring-boot:run
```

Build:

```shell
mvn clean verify
```

Port: 8082.

## Manual recovery endpoint

`POST /api/approvals/operations/resume` requires a Manager bearer token with
`approval.access` and no request body. The default response is HTTP 501. Set APPROVAL_RESUME_ENABLED=true to enable manual recovery.

## Approval database

From the inventory root, run `docker compose up -d --wait approval-mysql`.
MySQL 8.4 listens on 127.0.0.1:3309. The database and user are both
`approval`. On first initialization the password comes from
`APPROVAL_MYSQL_PASSWORD`, falling back to `MYSQL_PASSWORD` in the root .env.

The named volume `approval_mysql_data` persists the database. MySQL runs
`sql/init-approval.sql` on an empty volume. Existing volumes need the v2 migration. Approval saves both the intent and task before sending the decision. See [migration and recovery](OUTBOX_IMPLEMENTATION.md).

