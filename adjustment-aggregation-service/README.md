# adjustment-aggregation-service

Spring Boot 4.1.2 service using Maven and Java 21.

Run from this directory:

```shell
mvn spring-boot:run
```

Build:

```shell
mvn clean verify
```

Port 8083. The consumer persists approved adjustments for nightly processing.

## Kafka consumer

The consumer configuration targets `inventory.adjustment.approved` with a string key
and JSON text value. The listener checks the store:product key, validates the
event and commits its detail row before returning. Leave it disabled until the
schema and credentials are ready.

| Environment variable | Default |
| --- | --- |
| KAFKA_BOOTSTRAP_SERVERS | 127.0.0.1:9092 (SASL_SSL, OAUTHBEARER) |
| AGGREGATION_KAFKA_GROUP_ID | adjustment-aggregation-service |
| AGGREGATION_KAFKA_CONCURRENCY | 3 per instance |
| AGGREGATION_KAFKA_ENABLED | false |
| AGGREGATION_DB_URL | Local MySQL on 127.0.0.1:3310, database aggregation, UTC |
| AGGREGATION_DB_USER | aggregation |
| AGGREGATION_DB_PASSWORD | Defaults to MYSQL_PASSWORD from the project .env |

See [local Kafka setup](../KAFKA_SETUP.md) for certificates and Auth startup.
The ACL grants access to the exact group ID above. Provision a new group ACL
before changing it. With three partitions, up to three consumers
in the group can process this topic at once. Without a valid committed offset,
the consumer starts at the earliest retained record.

To change concurrency manually, set `AGGREGATION_KAFKA_CONCURRENCY` to a
positive integer and restart Aggregation. For the current three partitions,
use one instance with concurrency 3 or three instances with concurrency 1.
Keep the same group ID. Additional consumers in this group will be idle.

Database and offset commits are separate. An exact replay succeeds without
updating the stored row or batch. Invalid JSON, invalid approval fields, a key
mismatch or a conflicting duplicate go directly to `inventory.adjustment.approved.dlt`.
Other listener failures, including database failures, get three blocking retries
after 1, 2 and 4 seconds before dead-letter publication. A prolonged database outage
can therefore move valid events to the DLT. Monitor the DLT and reconcile before replay.

The DLT producer uses a separate OAuth identity and waits for the broker ACK.
A failed DLT write leaves the source record pending. A crash after the write
and before offset commit can duplicate a dead letter. Use original topic,
partition and offset headers to identify the source. Manual replay is not implemented.

## Aggregation schema

From the project root run `docker compose up -d --wait aggregation-mysql`.
MySQL 8.4 runs on 127.0.0.1:3310 and initializes the aggregation database
from `sql/init-aggregation.sql` only when the named volume is empty.
Compose and Spring read the root .env. Changing the password there does
not rotate an existing MySQL account.

* `approved_adjustments` stores each approved request once. Use UTC for the
  connection. The table implies event type ADJUSTMENT_APPROVED and status
  APPROVED. The v1 contract uses decided_at for occurredAt.
* `aggregation_batches` identifies one nightly run per business date. Store
  the exclusive cutoff in UTC and reuse the batch ID and cutoff on retry.
* `kafka_outbox_events` holds one immutable event per batch, store and product.
  Sum positive quantities across all reasons and count the source adjustments.
  Keep the same event ID and payload on retries. SENT means Kafka acknowledged it.

### Nightly batch lifecycle

Set `AGGREGATION_BATCH_ENABLED=true` and restart to enable scheduling.
The default is off. Startup does not launch a job. The Spring Batch step
prepares business batches in MySQL. Use aggregation_batches for business
status. A successful preparation step can leave a nonempty batch PROCESSING.
Until outbox integration, a nonempty batch blocks later dates. The aggregation
preview temporarily assigns eligible rows, groups them by store and product,
then rolls back the assignment to a savepoint. Only the source row count is
saved in record_count. Totals are recomputed on retry. No events are sent.

The first run starts with the requested business date. Subsequent triggers
retry the oldest unfinished date first and catch up through the requested date.
Creation commits before processing. The worker locks the batch row, reuses
its stored ID and cutoff, and skips COMPLETED rows. After a processing rollback,
a separate transaction records FAILED and the exception type if MySQL is
available. A crash may leave PROCESSING. Both states are retried on the next
trigger. There is no separate immediate retry timer.

Use Spring Batch for the nightly job. Schedule it at 01:00 in
`America/Chicago` for the previous local calendar date (`business_date`).
The exclusive cutoff is local midnight immediately following that business
date, converted to UTC. Derive it from the calendar date so daylight saving
changes do not shift the boundary. A repeated 01:00 must not create a second
batch for the same business date.

For example, the December 16 run at 01:00 processes business date December 15.
Use the Aggregation ingestion time (`processed_at`), not the approval time.
An unassigned row received at 23:59 on December 15 qualifies. Rows received
at 00:00 or 00:30 on December 16 remain eligible for the next batch, even
if the approval happened on December 15.

Create a batch even when no rows qualify. Mark it COMPLETED without creating
outbox events or publishing Kafka messages.

The aggregation step claims rows
where `batch_id IS NULL AND processed_at < cutoff_at`. There is no lower bound,
so late arrivals roll into the next batch. Group only the claimed batch by
store and product. Once outbox integration is ready, commit assignment,
outbox inserts and batch completion in
one transaction. After rollback, record failure separately without overwriting
a completed batch. Recover unfinished runs before starting later business dates.
COMPLETED means the summaries are persisted, independently of Kafka delivery.

Keep detail rows for as long as replay protection is needed.

Run `mvn -Dtest=NightlyBatchIT test` against a fresh disposable schema using
the connection settings below. Use a separate empty schema for each IT suite.

The optional `AdjustmentApprovedListenerIT` invokes the listener directly with
Kafka records. Use a disposable empty MySQL schema named aggregation on local
port 23380 with user aggregation_it and IT_DB_PASSWORD. The test creates tables
and clears its test rows. Run `mvn -Dtest=AdjustmentApprovedListenerIT test`.

