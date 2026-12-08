# TicketRush 🎫

A concert-ticketing platform built to survive a **ticket rush**: thousands of fans click the same seats in the
same second, and the system must never sell one seat twice.

It is a learning project, built in phases, from one solid service up to an event-driven microservice
system. The learning plan (Vietnamese) is in [LEARNING-ROADMAP.md](LEARNING-ROADMAP.md).

| Phase | Scope | Status |
|---|---|---|
| 1 | `booking-service`: seat holds, concurrency control, transactions, tests | ✅ done |
| 2 | Kafka + Saga: `payment-service`, `notification-service`, Transactional Outbox | ⏳ |
| 3 | Security & Spring Cloud: `auth-service` (JWT/OAuth2), API Gateway, Eureka, Config | ⏳ |
| 4 | Data & performance: `event-catalog-service`, MyBatis, 2-level cache, WebSocket | ⏳ |
| 5 | Frontend: React + TypeScript, TanStack Query, Zustand, MUI, AG Grid | ⏳ |
| 6 | DevOps: Docker, Nginx, Jenkins CI/CD, Prometheus/Grafana, k6 load test | ⏳ |

## Target architecture

```mermaid
flowchart LR
    web[React SPA] --> nginx[Nginx]
    nginx --> gw[API Gateway<br/>JWT · rate limit]
    gw --> auth[auth-service]
    gw --> catalog[event-catalog-service]
    gw --> booking[booking-service]
    booking -- seat holds --> redis[(Redis)]
    booking --> pg[(PostgreSQL)]
    booking -- BookingCreated --> kafka{{Kafka}}
    kafka --> payment[payment-service]
    payment -- PaymentSucceeded / Failed --> kafka
    kafka --> booking
    kafka --> notif[notification-service]
    booking -. seat updates .-> ws[WebSocket] -.-> web
```

## Phase 1: how double-selling is prevented

```mermaid
sequenceDiagram
    participant U as Fan
    participant B as booking-service
    participant L as Seat lock (Redis / in-memory)
    participant D as Database
    U->>B: POST /events/1/holds {seatIds}
    B->>L: tryLockAll(seats, owner=bookingId, ttl=5m)  ⟵ atomic, all-or-nothing
    alt any seat locked by someone else
        B-->>U: 409 SEAT_UNAVAILABLE (no DB access at all)
    else acquired
        B->>D: check not SOLD, INSERT booking (PENDING_PAYMENT)
        B-->>U: 201 Created
    end
    U->>B: POST /bookings/{id}/confirm
    B->>L: still held by me?
    B->>D: TX: seat.status = SOLD  WHERE version = ?   ⟵ optimistic lock
    B->>L: unlock
    B-->>U: 200 CONFIRMED
```

There are two layers of protection:

1. **Seat lock (fast path).** Holds live in Redis with a TTL. A Lua script makes "check every seat, then lock
   every seat" atomic, and a lock can only be released by the token that owns it. Losers are rejected
   without touching the database.
2. **Optimistic locking (safety net).** `@Version` on `Seat` means that even if a lock is lost (TTL expiry
   during a GC pause, Redis failover, a bug), the second `UPDATE` fails and the seat is not sold twice.
   `DoubleSellSafetyNetTest` breaks the lock on purpose to prove this.

Other design notes: locks are taken outside the DB transaction, so no connection sits idle waiting on Redis.
Confirm is idempotent. Another user's booking returns 404, so booking IDs can't be probed. Errors are
returned as RFC 9457 `problem+json` with stable `code`s. The code uses Java 21 records, sealed hierarchies with
exhaustive `switch`, and virtual threads.

## Tech stack (Phase 1)

Java 21 · Spring Boot 4.1 · Spring Data JPA (Hibernate) · Flyway · H2 / PostgreSQL · Redis (Lettuce, Lua) ·
JUnit 5 · Mockito · AssertJ · MockMvc · Gradle (Kotlin DSL)

## Run it

You need JDK 21. Docker is not needed for the default profile, which uses embedded H2 and an in-memory lock.

```powershell
.\gradlew.bat :services:booking-service:bootRun
```

```powershell
.\gradlew.bat test
```

Using PostgreSQL + Redis instead (requires Docker, Rancher Desktop or Podman):

```powershell
docker compose up -d
```

```powershell
$env:SPRING_PROFILES_ACTIVE = "docker"; .\gradlew.bat :services:booking-service:bootRun
```

## API (port 8181)

| Method | Path | Notes |
|---|---|---|
| GET | `/api/events/{eventId}/seats` | Seat map: `AVAILABLE` / `HELD` / `SOLD` |
| POST | `/api/events/{eventId}/holds` | Body `{"seatIds":[1,2]}`, header `X-User-Id`. 201, or 409 `SEAT_UNAVAILABLE` |
| GET | `/api/bookings/{id}` | Owner only (404 for others) |
| POST | `/api/bookings/{id}/confirm` | Simulates payment success (replaced by the payment saga in Phase 2) |
| POST | `/api/bookings/{id}/cancel` | Releases the hold |
| GET | `/actuator/health` | Health check |

```powershell
$hold = Invoke-RestMethod -Method Post http://localhost:8181/api/events/1/holds -Headers @{ 'X-User-Id' = 'alice' } -ContentType 'application/json' -Body '{"seatIds":[1,2]}'
```

```powershell
Invoke-RestMethod -Method Post "http://localhost:8181/api/bookings/$($hold.id)/confirm" -Headers @{ 'X-User-Id' = 'alice' }
```

> `X-User-Id` is trusted only in Phase 1. From Phase 3 on, the API Gateway validates the JWT and sets this header.

## Project layout

```
services/booking-service/src/main/java/com/ticketrush/booking
├── domain/          Seat, Booking (state machine), BookingException (sealed), BookingEvent (sealed)
├── application/     BookingService (use cases) + ports: SeatLockPort, BookingEventPublisher
├── infrastructure/  JPA repositories, lock adapters (in-memory, Redis+Lua), expiry job, demo seeder
├── web/             REST controller + problem+json exception handler
└── config/          typed properties, beans
```
