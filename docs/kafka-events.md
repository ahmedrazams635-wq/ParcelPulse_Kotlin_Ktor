# Kafka Events

Optional (`KAFKA_ENABLED=false` by default — see `.env.example`). When disabled, shipment events
still accumulate in `outbox_events`, just never published; nothing else breaks.

## Why an outbox, not a dual write

A service method that both writes a `Shipment` mutation to Mongo *and* produced directly to
Kafka in the same call would have a window where one write succeeds and the other fails (process
crash, broker unreachable) — losing an event or, worse, publishing one for a mutation that never
actually committed. Instead, the `OutboxEvent` row is written to Mongo in the *same* service-layer
call as the shipment mutation (same document, same request) — so "was the event recorded" and
"did the mutation happen" can't disagree. A separate worker (`OutboxPublisherWorker`) then reads
unpublished rows and republishes them on its own schedule — a crash between the Mongo write and
the next publish cycle just means the event sits in Mongo a little longer, never lost.

```
Service method
  → shipment write (replaceWithVersionCheck)
  → OutboxEvent insert                      (same call, same transaction scope in practice)
                                             │
                        ┌────────────────────┘
                        ▼
          OutboxPublisherWorker (polls on a fixed interval)
                        │  producer.send(key = shipmentId, value = payloadJson)
                        │  success → markPublished
                        │  failure → incrementAttempts, retried next poll
                        ▼
                     Kafka topic (parcelpulse.shipment-events)
                        │
                        ▼
              ShipmentEventConsumer (dedicated poll-loop thread)
                        │  tryMarkProcessed(eventId) — unique _id, no-op if already seen
                        │  → NotificationService.createFromEvent(payload)
                        │  commitSync() only after the whole poll batch is handled
```

## Idempotency

- **Producer side:** no Kafka transactional producer is used (not needed for this project's
  at-least-once requirement) — a retried send after a timeout could in principle double-publish,
  which is exactly why the consumer side dedupes rather than relying on exactly-once production.
- **Consumer side:** `ProcessedKafkaEvent._id` is the event's own id. `tryMarkProcessed` is a
  Mongo insert that either succeeds (new event, proceed) or fails on the duplicate key (already
  seen, skip) — there is no race window between "check if seen" and "mark seen" because it's a
  single atomic insert, not a read-then-write.

## Retries

- **Outbox → Kafka:** a send failure increments that event's `attempts` counter and logs a
  warning; it's retried on the next poll cycle along with everything else in the batch. One
  slow/failing event never blocks the rest of the batch.
- **Kafka → consumer:** `enable.auto.commit = false` + manual `commitSync()` only after every
  record in a poll batch has been durably handled (notification created, or a terminal failure
  logged — see "Poison messages" below). A crash mid-batch means the next consumer re-reads from
  the last committed offset, which is exactly the redelivery the idempotency check absorbs.

## Poison messages

`handle()` wraps JSON decoding in its own `try/catch`: a message that fails to parse is logged
and skipped, not retried forever and not allowed to crash the poll loop (which would otherwise
permanently wedge the consumer on one bad record). A message that parses fine but references a
nonexistent/garbage shipment id is not currently rejected at a schema level — this is called out
as a known limitation in `docs/security.md` §4, not silently handled as a "poison message" case,
since it isn't structurally invalid, just semantically unresolvable downstream.

## Payload validation

`ShipmentEventPayload` is a `kotlinx.serialization` data class, decoded with
`ignoreUnknownKeys = true` (so adding a new, non-breaking field to the payload later won't break
old consumers mid-rollout). There is no additional schema-validation layer beyond the type
system itself — see `docs/security.md` §4 for the gap this leaves.

## Graceful shutdown

`ShipmentEventConsumer.stop()` calls `KafkaConsumer.wakeup()`, caught as `WakeupException` inside
the poll loop, followed by `consumer.close(Duration.ofSeconds(5))` in a `finally` block — so a
shutdown doesn't abandon an in-flight poll ungracefully. `OutboxPublisherWorker.stop()` cancels
its coroutine `Job`. Both are wired into `Application.module()`'s shutdown hook.

## Setup

See `docs/setup-guide.md` and `docker-compose.yml` (single-node KRaft `bitnami/kafka:3.8`, no
separate Zookeeper service). Topic: `parcelpulse.shipment-events` (configurable via
`KAFKA_TOPIC`). Consumer group: `parcelpulse-notifications` (`KAFKA_CONSUMER_GROUP_ID`).
