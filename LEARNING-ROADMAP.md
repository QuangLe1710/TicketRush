# Lộ trình level up với TicketRush

Mục tiêu: từ **Fresher (Spring Boot CRUD + React)** lên mức **Full Stack ~2–3 năm kinh nghiệm**. Ở mức đó,
bạn thiết kế được hệ thống chịu tải, dùng message queue, cache, bảo mật, CI/CD, và giải thích được *tại sao*
mình chọn từng thứ.

---

## 1. Khoảng cách kỹ năng

| Nhóm | Bạn đang có | CV mục tiêu yêu cầu | Học ở đâu trong TicketRush |
|---|---|---|---|
| Java core | Java Core, OOP | Java 17+, Streams/Lambda, Collections, Reflection, **Multithreading & Concurrency** | Phase 1 (đã có code mẫu) + OCP |
| Backend | Spring Boot, Spring Data, REST | Spring MVC, JPA/Hibernate sâu, **MyBatis**, **Spring Security (JWT/OAuth2)**, **Spring Cloud** | Phase 1, 3, 4 |
| Distributed | — | **Kafka (Saga, partitioning)**, WebSocket | Phase 2, 4 |
| Kiến trúc | OOP | **Microservices**, Clean Code, Design Principles & Patterns | Xuyên suốt (hexagonal, ADR) |
| Data & hiệu năng | MSSQL/MySQL/PostgreSQL cơ bản | **Redis** (distributed cache), Ehcache/local cache, **transaction management**, **query optimization**, Oracle PL/SQL | Phase 1, 4 |
| Frontend | React, Ant Design, Bootstrap | TypeScript, **TanStack Query**, **Zustand**, MUI, Tailwind, **AG Grid** | Phase 5 |
| DevOps | Git | **Docker**, **Jenkins CI/CD**, **Nginx**, monitoring (Zabbix) | Phase 6 |
| Testing | — | **JUnit 5, Mockito**, integration test | Phase 1 (đã có mẫu) → mọi phase |
| Chứng chỉ | Udemy Java Core | **OCP Java SE**, **TOEIC 750+** | Học song song (mục 4) |

Khác biệt lớn nhất không phải số lượng công nghệ. Các project của bạn hiện là **CRUD**, còn CV mục tiêu
toàn mô tả **vấn đề đã giải quyết**: tách monolith, chống trùng ghế bằng transaction + lock, giảm tải DB bằng
cache, đồng bộ đơn hàng bằng Saga. TicketRush được chọn vì bài toán "săn vé" **bắt buộc** phải dùng những thứ
đó. Mỗi công nghệ đều có lý do để tồn tại, và đó cũng là thứ nhà tuyển dụng sẽ hỏi.

---

## 2. Cách học với repo này

1. **Phase 1 là code mẫu.** Đừng chỉ đọc. Hãy chạy test, đặt breakpoint, rồi *xoá* `InMemorySeatLockAdapter`
   hoặc `BookingService.confirm()` và tự viết lại cho đến khi test xanh.
2. **Từ Phase 2, bạn tự code.** Mỗi phase có checklist, *Definition of Done* và câu hỏi tự kiểm tra. Bạn code
   trước, sau đó nhờ review (có thể nhờ Claude review PR).
3. **Mỗi quyết định kỹ thuật = 1 ADR** (Architecture Decision Record) ngắn trong `docs/adr/`, ví dụ
   *"0002 – Dùng choreography saga thay vì orchestration"*. Viết bằng tiếng Anh để luyện TOEIC luôn.
4. **Làm theo kiểu Agile.** Dùng GitHub Projects (Kanban). Mỗi phase là một milestone, mỗi checklist item là
   một issue, mỗi issue là một branch + PR.
5. **Đo đạc.** Hãy ghi lại con số (latency, RPS, số request bị chặn...). CV mạnh là CV có số liệu thật.

---

## 3. Các phase

### Phase 1: Booking core ✅ (đã có code mẫu, 2 tuần để hiểu thật sâu)

**Kỹ năng:** concurrency, transaction, optimistic locking, Redis Lua, hexagonal architecture, JUnit 5 / Mockito
/ integration test, Java 21 (record, sealed, pattern matching, virtual threads).

Đọc theo thứ tự này:
`BookingService` → `SeatLockPort` → `InMemorySeatLockAdapter` → `RedisSeatLockAdapter` → `Seat` (`@Version`)
→ `DoubleSellSafetyNetTest` → `ApiExceptionHandler`.

**Bài tập:**
- [ ] 1.1 Viết thêm phương án **pessimistic lock** (`@Lock(PESSIMISTIC_WRITE)` → `SELECT ... FOR UPDATE`) cho
      `confirm()`. So sánh với optimistic: khi nào dùng cái nào? Ghi kết luận vào ADR.
- [ ] 1.2 Cài Docker (xem lưu ý ở mục 6), chạy profile `docker`, rồi viết **Testcontainers** test cho
      `RedisSeatLockAdapter` (copy các case từ `InMemorySeatLockAdapterTest`).
- [ ] 1.3 Chạy lại `DoubleSellSafetyNetTest` trên PostgreSQL (Testcontainers). Lỗi trả về có khác H2 không?
- [ ] 1.4 Thêm `GET /api/me/bookings?page=&size=` (Pageable, sort theo `createdAt`).
- [ ] 1.5 Thêm endpoint gia hạn hold một lần (+2 phút). Gợi ý: `tryLockAll` cùng owner sẽ refresh TTL.

**Tự kiểm tra (câu hỏi phỏng vấn):**
- Optimistic và pessimistic lock khác nhau thế nào? Lost update là gì?
- Tại sao lấy lock **ngoài** transaction DB? Nếu lấy trong transaction thì có rủi ro gì?
- `@Transactional` gọi từ cùng class (self-invocation) có chạy không? Tại sao? (Proxy.)
- Các isolation level, và isolation mặc định của PostgreSQL / MySQL / Oracle?
- Vì sao Lua script trên Redis là atomic? Vì sao cần hash tag `{event-1}` khi chạy Redis Cluster?
- Virtual thread bị "pinning" khi nào? Vì sao code dùng `ReentrantLock` thay cho `synchronized`?

---

### Phase 2: Kafka & Saga (3 tuần)

**Kỹ năng:** Kafka (topic, partition, key, consumer group), Saga pattern, Transactional Outbox, idempotency,
retry/DLT, Spring Mail.

**Luồng choreography saga:**
```
booking-service  --BookingCreated-->  payment-service  --PaymentSucceeded-->  booking-service (confirm)
                                                       --PaymentFailed----->  booking-service (cancel = compensation)
booking-service  --BookingConfirmed--> notification-service (gửi e-ticket qua email)
```

**Checklist:**
- [ ] 2.1 `docker compose --profile kafka up -d`, rồi mở Kafka UI ở http://localhost:8090
- [ ] 2.2 Tạo module `services/payment-service`. Dùng **Strategy pattern** cho payment provider:
      `MockPaymentProvider` thất bại ngẫu nhiên 20%, sau này có thể thêm VNPay/MoMo.
- [ ] 2.3 Thêm **Transactional Outbox** trong booking-service: bảng `outbox_events` được ghi *cùng transaction*
      với booking, rồi một relay (`@Scheduled`) publish lên Kafka. Thay `LoggingBookingEventPublisher`.
- [ ] 2.4 Topic `booking-events` có 6 partition, **key = eventId**. Giải thích vì sao trong ADR.
- [ ] 2.5 **Idempotent consumer**: bảng `processed_messages(message_id)`, để nhận cùng một message 2 lần
      không trừ tiền 2 lần.
- [ ] 2.6 `@RetryableTopic` + Dead Letter Topic cho message lỗi.
- [ ] 2.7 `notification-service`: Spring Mail + **Mailpit** (SMTP giả, có UI xem mail), template e-ticket.
- [ ] 2.8 Integration test với Testcontainers Kafka.

**Definition of Done:**
- Tắt payment-service giữa chừng rồi bật lại: booking vẫn được xử lý, không mất message.
- Gửi trùng `PaymentSucceeded`: booking chỉ confirm 1 lần, chỉ gửi 1 email.
- Payment thất bại: ghế được nhả và người khác đặt được ngay.

**Tự kiểm tra:** At-least-once và exactly-once khác nhau ra sao? Dual-write problem là gì? Choreography hay
orchestration, khi nào chọn cái nào? Consumer group rebalance ảnh hưởng gì? Vì sao cùng key thì vào cùng
partition?

---

### Phase 3: Security & Spring Cloud (2 tuần)

**Kỹ năng:** Spring Security, JWT, OAuth2, RBAC, multi-tenant, Spring Cloud Gateway, Eureka, Config Server,
rate limiting.

- [ ] 3.1 `auth-service`: đăng ký/đăng nhập, BCrypt, **JWT RS256** (access token 15 phút), **refresh token
      rotation** lưu Redis, logout = revoke.
- [ ] 3.2 Đăng nhập Google bằng **OAuth2** (`spring-boot-starter-oauth2-client`).
- [ ] 3.3 RBAC với 3 role `CUSTOMER` / `ORGANIZER` / `ADMIN`, dùng `@PreAuthorize`.
- [ ] 3.4 **Multi-tenant**: mỗi ORGANIZER là một tenant (`tenantId` nằm trong JWT), và chỉ quản lý được sự
      kiện của mình.
- [ ] 3.5 `api-gateway` (Spring Cloud Gateway): verify JWT, set header `X-User-Id` / `X-Roles` thay cho client,
      xoá header giả mạo từ client gửi lên.
- [ ] 3.6 **Rate limit chống bot săn vé**: `RequestRateLimiter` + Redis, ví dụ 5 lần hold mỗi phút mỗi user.
- [ ] 3.7 `discovery-server` (Eureka) và `config-server`, rồi chuyển các config chung về đó.

**DoD:** token hết hạn → 401. Organizer A sửa sự kiện của B → 403. Client tự gửi `X-User-Id` giả → bị
gateway ghi đè. Spam hold → 429.

**Tự kiểm tra:** JWT có thể thu hồi không? Vì sao cần refresh token? Chọn RS256 hay HS256? Vì sao trong
microservices không nên để mỗi service tự đi hỏi auth-service ở mỗi request?

---

### Phase 4: Data & Performance (2 tuần)

**Kỹ năng:** MyBatis, query optimization, index, N+1, 2-level cache, WebSocket.

- [ ] 4.1 `event-catalog-service`: quản lý events / venues / seat map. Viết phần ghi bằng JPA, phần
      **search/report bằng MyBatis** (dynamic SQL: lọc theo ngày, thành phố, giá).
- [ ] 4.2 Chuyển quyền sở hữu bảng `seats` từ booking-service sang catalog (database-per-service), để
      booking-service nhận dữ liệu qua event.
- [ ] 4.3 **Cache 2 tầng**: Caffeine (L1, local, cùng vai trò với Ehcache trong CV mục tiêu) và Redis (L2).
      Khi event thay đổi thì invalidate cache qua Kafka.
- [ ] 4.4 Seed khoảng **1 triệu booking**, chạy `EXPLAIN ANALYZE` cho các query chậm, thêm index, sửa
      **N+1** (`@EntityGraph` / fetch join), đổi offset pagination sang **keyset pagination**.
- [ ] 4.5 **WebSocket (STOMP)**: consume `booking-events` rồi broadcast `/topic/events/{id}/seats`, để seat
      map tự cập nhật.
- [ ] 4.6 (Tuỳ chọn, rất có ích ở LG CNS) Chạy Oracle Free bằng container `gvenzl/oracle-free`, viết một
      **PL/SQL procedure** báo cáo doanh thu theo sự kiện, gọi từ MyBatis.

**DoD:** ghi lại bảng *trước/sau* (p95 latency, số query mỗi request). `GET /events/{id}` có cache thì p95
dưới 20 ms.

---

### Phase 5: Frontend (2 tuần), thư mục `web/`

**Kỹ năng:** TypeScript strict, TanStack Query, Zustand, MUI, Tailwind, AG Grid, i18n.

- [ ] 5.1 Vite + React + TypeScript (`strict: true`), React Router.
- [ ] 5.2 **TanStack Query** cho server state (seat map, bookings), có optimistic update khi hold ghế và
      rollback khi gặp 409.
- [ ] 5.3 **Zustand** cho client state: ghế đang chọn, đồng hồ đếm ngược thời gian giữ ghế.
- [ ] 5.4 **MUI** cho giao diện khách hàng, **Tailwind** cho layout seat map (CSS grid).
- [ ] 5.5 **AG Grid** cho trang admin: danh sách booking với server-side pagination, filter, sort và export CSV.
- [ ] 5.6 React Hook Form + Zod cho form, i18next (vi/en), client WebSocket (STOMP) cho seat map realtime.
- [ ] 5.7 Map error `code` của problem+json sang thông báo thân thiện, ví dụ `SEAT_UNAVAILABLE` →
      "Ghế vừa có người giữ".

**DoD:** mở 2 cửa sổ trình duyệt, chọn ghế ở cửa sổ A thì cửa sổ B thấy ghế chuyển sang HELD trong dưới 1 giây.

---

### Phase 6: DevOps & Observability (2 tuần)

**Kỹ năng:** Docker, Nginx, Jenkins, monitoring, load testing.

- [ ] 6.1 Dockerfile multi-stage cho mỗi service (hoặc dùng `bootBuildImage`), rồi tạo `docker-compose.full.yml`
      chạy cả hệ thống.
- [ ] 6.2 **Nginx** làm reverse proxy: `/` phục vụ SPA, `/api` trỏ tới gateway, `/ws` cho WebSocket upgrade.
      Bật gzip và cache static.
- [ ] 6.3 **Jenkinsfile** gồm các bước checkout → test → build image → push registry → deploy (compose trên
      VM). Jenkins chạy được bằng Docker.
- [ ] 6.4 Actuator + Micrometer → **Prometheus + Grafana**, dashboard RPS / p95 / error rate / Kafka lag.
      Zabbix chỉ cần biết khái niệm (agent, trigger, alert).
- [ ] 6.5 **Load test bằng k6**: 2.000 user ảo cùng săn 100 ghế. Kết quả phải là 0 ghế bị bán trùng. Chụp
      Grafana để đưa vào README.
- [ ] 6.6 ShedLock cho `BookingExpiryJob` khi chạy 2 instance.

**DoD:** `docker compose up` chạy toàn bộ hệ thống. Pipeline Jenkins xanh. README có ảnh Grafana kèm kết quả k6.

---

## 4. Học song song

| Việc | Cách làm |
|---|---|
| **OCP Java SE 21 (1Z0-830)** hoặc SE 17 (1Z0-829) | Mỗi tuần 4–5 giờ. Học theo chủ đề của exam, đối chiếu với code trong repo: record, sealed, `switch` pattern matching (`ApiExceptionHandler`), virtual threads, `java.util.concurrent` (`InMemorySeatLockAdapterTest`), Streams. Làm mock test từ tuần 8 trở đi. |
| **TOEIC 750+** | Viết README, ADR, commit message và PR description bằng tiếng Anh. Đọc docs Spring gốc. Mỗi tuần làm 1 đề Listening + Reading. |
| **Agile/Scrum** | GitHub Projects: sprint 2 tuần, backlog, mỗi sprint viết retro ngắn. |

---

## 5. Lịch gợi ý (~14 tuần, 10–12 giờ/tuần)

| Tuần | Nội dung |
|---|---|
| 1–2 | Phase 1: đọc hiểu, viết lại một phần, bài tập 1.1–1.5 |
| 3–5 | Phase 2: Kafka, Saga, Outbox |
| 6–7 | Phase 3: Security, Gateway, Spring Cloud |
| 8–9 | Phase 4: MyBatis, cache, tối ưu query, WebSocket |
| 10–11 | Phase 5: Frontend |
| 12–13 | Phase 6: Docker, Nginx, Jenkins, monitoring, k6 |
| 14 | Hoàn thiện README, demo video, cập nhật CV, thi OCP |

---

## 6. Lưu ý môi trường

- **Docker trên máy công ty:** Docker Desktop cần license trả phí với doanh nghiệp lớn. Hãy hỏi IT trước, hoặc
  dùng **Rancher Desktop** / **Podman Desktop** (miễn phí, chạy được `docker compose`).
- Port 8081 trên máy hiện đang bị McAfee agent chiếm, nên booking-service chạy ở **8181**.
- Profile mặc định không cần Docker: dùng H2 và lock in-memory.

---

## 7. Đưa lên CV khi xong

Chỉ ghi những gì bạn **đã làm và đo được**. Ví dụ bullet (tiếng Anh) sau khi hoàn thành:

- *Designed a two-layer seat-reservation mechanism (atomic Redis Lua holds + JPA optimistic locking)
  guaranteeing zero double-selling under 2,000 concurrent users (verified with k6 and concurrency tests).*
- *Implemented a choreography Saga over Apache Kafka (booking → payment → notification) with a Transactional
  Outbox and idempotent consumers, keyed by event ID to preserve per-show ordering.*
- *Secured services with Spring Security (JWT RS256, refresh-token rotation, OAuth2 Google login) behind a
  Spring Cloud Gateway with Redis-based rate limiting against ticket bots.*
- *Reduced p95 latency of event queries from X ms to Y ms with Caffeine + Redis two-level caching and index
  tuning (EXPLAIN ANALYZE, keyset pagination).*
- *Built a real-time seat map (React, TypeScript, TanStack Query, Zustand, WebSocket) and an AG Grid admin
  dashboard; containerized with Docker, CI/CD via Jenkins, monitored with Prometheus/Grafana.*
