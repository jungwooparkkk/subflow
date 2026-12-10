# SUBFLOW ERD (데이터베이스 설계)

> 상태: **설계 확정 v0.2 (2026-12-10)** — 아직 테이블을 만들지 않았다.
> 실제 스키마는 Flyway 마이그레이션(`backend/src/main/resources/db/migration`)으로 도메인 단위로 만들고, 만들 때마다 이 문서를 실제 구현에 맞게 고친다.
> 인덱스 효과는 데이터를 넣은 뒤 `EXPLAIN ANALYZE`로 확인하고 `performance.md`에 기록한다. 이 문서의 인덱스는 **예상 조회 쿼리 기준의 설계**일 뿐 측정 결과가 아니다.

표기: 🆕 = 기획서 원안에 없던 것을 이 문서에서 추가한 항목 (v0.2에서 채택)

---

## 1. 공통 규칙

| 항목 | 규칙 | 이유 |
|---|---|---|
| PK | `BIGINT`, 테이블별 시퀀스 (`increment 50`) | JPA `IDENTITY` 전략은 INSERT 배치를 못 쓴다. 시퀀스 + `allocationSize=50`이면 배치 INSERT가 가능하다 |
| 금액 | `NUMERIC(19,2)` ↔ Java `BigDecimal` | `double`/`float`는 소수 오차가 생긴다. 금액은 정확한 십진수로 다룬다 |
| 통화 | `CHAR(3)` ISO 4217 (`KRW`, `USD`) | 금액과 통화를 분리해 관리한다 (기획서 4-2 원칙 3) |
| 시간 | `TIMESTAMPTZ` (UTC로 저장) | 서버/DB 시간대가 달라도 같은 순간을 가리킨다. 화면에서만 KST로 바꾼다 |
| 상태값 | `VARCHAR(30)` + `CHECK` 제약 ↔ `@Enumerated(EnumType.STRING)` | 숫자(ORDINAL)는 enum 순서가 바뀌면 데이터가 깨진다. DB에서도 허용값을 강제한다 |
| JSON | `JSONB` | 웹훅 원문, 이벤트 페이로드처럼 구조가 바뀔 수 있는 데이터 |
| 동시 수정 | 자주 바뀌는 행에 `version BIGINT` (`@Version`) | 낙관적 락: 같은 행을 동시에 고치면 늦은 쪽이 실패한다 |
| 삭제 | 결제·환불·이벤트는 **삭제/덮어쓰기 금지**, FK는 `ON DELETE RESTRICT` | 결제 이력 보존 (기획서 4-2 원칙 5, 9). 회원은 `status`로 탈퇴 처리 |
| 생성/수정일 | `created_at`, `updated_at` `TIMESTAMPTZ NOT NULL` | JPA Auditing으로 채운다. 이력성 테이블은 `created_at`만 둔다 |

---

## 2. 관계도

```mermaid
erDiagram
    USERS ||--o{ PAYMENT_METHODS : "등록"
    USERS ||--o{ SUBSCRIPTIONS : "신청"
    USERS ||--o{ IDEMPOTENCY_KEYS : "요청"
    USERS ||--o{ NOTIFICATIONS : "수신"
    USERS ||--o{ REFRESH_TOKENS : "발급"
    PLANS ||--o{ SUBSCRIPTIONS : "구독 대상"
    PAYMENT_METHODS ||--o{ SUBSCRIPTIONS : "결제 수단"
    SUBSCRIPTIONS ||--o{ PAYMENTS : "청구"
    PAYMENTS ||--o{ PAYMENT_EVENTS : "이력"
    PAYMENTS ||--o{ REFUNDS : "환불"
    OUTBOX_EVENTS ||--o{ PROCESSED_EVENTS : "소비 기록"

    USERS {
        bigint id PK
        varchar email UK
        varchar password
        varchar name
        varchar role
        varchar status
    }
    PLANS {
        bigint id PK
        varchar name
        numeric price
        char currency
        varchar billing_cycle
        varchar status
    }
    PAYMENT_METHODS {
        bigint id PK
        bigint user_id FK
        varchar pg_customer_key
        text encrypted_billing_key
        varchar status
    }
    SUBSCRIPTIONS {
        bigint id PK
        bigint user_id FK
        bigint plan_id FK
        bigint payment_method_id FK
        varchar status
        numeric price
        char currency
        timestamptz next_billing_at
        bigint version
    }
    PAYMENTS {
        bigint id PK
        bigint subscription_id FK
        varchar order_id UK
        varchar pg_payment_key UK
        numeric amount
        char currency
        varchar status
        bigint version
    }
    PAYMENT_EVENTS {
        bigint id PK
        bigint payment_id FK
        varchar event_type
        varchar external_event_id UK
        jsonb event_data
    }
    REFUNDS {
        bigint id PK
        bigint payment_id FK
        numeric amount
        varchar status
    }
    IDEMPOTENCY_KEYS {
        bigint id PK
        bigint user_id FK
        varchar idempotency_key
        varchar request_hash
        varchar status
        jsonb response_data
    }
    OUTBOX_EVENTS {
        bigint id PK
        varchar aggregate_type
        bigint aggregate_id
        varchar event_type
        jsonb payload
        varchar status
        int retry_count
    }
    PROCESSED_EVENTS {
        bigint id PK
        varchar consumer
        bigint event_id FK
    }
    NOTIFICATIONS {
        bigint id PK
        bigint user_id FK
        varchar type
        varchar status
    }
    REFRESH_TOKENS {
        bigint id PK
        bigint user_id FK
        char token_hash UK
        timestamptz expires_at
    }
```

---

## 3. 테이블 상세

### 3-1. USERS — 회원

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| email | VARCHAR(255) | NOT NULL, UNIQUE | 저장 전 소문자로 정규화 → `A@x.com`과 `a@x.com` 중복 가입 방지 |
| password | VARCHAR(100) | NOT NULL | BCrypt 해시만 저장 (평문 저장 금지) |
| name | VARCHAR(50) | NOT NULL | |
| role | VARCHAR(30) | NOT NULL, CHECK | `USER`, `ADMIN` |
| status | VARCHAR(30) | NOT NULL, CHECK | `ACTIVE`, `SUSPENDED`, `WITHDRAWN` (탈퇴도 행 삭제가 아닌 상태 변경) |
| created_at / updated_at | TIMESTAMPTZ | NOT NULL | |

### 3-2. PLANS — 구독 상품

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| name | VARCHAR(100) | NOT NULL | |
| description | TEXT | | |
| price | NUMERIC(19,2) | NOT NULL, CHECK (price >= 0) | |
| currency | CHAR(3) | NOT NULL | |
| billing_cycle | VARCHAR(30) | NOT NULL, CHECK | `MONTHLY`, `YEARLY` |
| status | VARCHAR(30) | NOT NULL, CHECK | `ON_SALE`, `STOPPED` (판매 중지해도 기존 구독은 유지) |
| version | BIGINT | NOT NULL | 관리자 동시 수정 방지 |
| created_at / updated_at | TIMESTAMPTZ | NOT NULL | |

### 3-3. PAYMENT_METHODS — 결제 수단

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → USERS, NOT NULL | |
| pg_customer_key | VARCHAR(100) | NOT NULL | PG사에 넘기는 고객 식별자 |
| encrypted_billing_key | TEXT | NOT NULL | PG 빌링키를 **애플리케이션에서 암호화**해 저장. 암호화 키는 DB가 아닌 환경변수에 둔다 |
| card_company / card_last4 🆕 | VARCHAR(30) / CHAR(4) | | 화면 표시용 (카드사, 끝 4자리). PG가 주는 값만 저장 |
| status | VARCHAR(30) | NOT NULL, CHECK | `ACTIVE`, `REMOVED` |
| created_at | TIMESTAMPTZ | NOT NULL | |

카드번호·CVC·유효기간은 **저장하지 않는다** (기획서 원칙).

### 3-4. SUBSCRIPTIONS — 구독

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → USERS, NOT NULL | |
| plan_id | BIGINT | FK → PLANS, NOT NULL | |
| payment_method_id | BIGINT | FK → PAYMENT_METHODS, NOT NULL | |
| status | VARCHAR(30) | NOT NULL, CHECK | 아래 상태 표 참고 |
| price / currency | NUMERIC(19,2) / CHAR(3) | NOT NULL | **신청 시점 가격 스냅샷** — 상품 가격이 바뀌어도 기존 구독은 그대로 |
| current_period_start / end | TIMESTAMPTZ | | 결제 확정 전(`PENDING`)에는 비어 있음 |
| next_billing_at | TIMESTAMPTZ | | 다음 정기 결제 예정 시각 |
| cancel_at_period_end 🆕 | BOOLEAN | NOT NULL DEFAULT false | 해지 신청 시 즉시 끊지 않고 이번 기간 끝까지 이용 |
| canceled_at | TIMESTAMPTZ | | |
| version 🆕 | BIGINT | NOT NULL | 같은 구독 동시 변경 방지 (`@Version`) |
| created_at / updated_at | TIMESTAMPTZ | NOT NULL | |

| 구독 상태 | 의미 |
|---|---|
| `PENDING` | 신청됨, 첫 결제 결과 대기 (기획서 5-1: 결제 확정 전 활성화 금지) |
| `ACTIVE` | 이용 중 |
| `PAST_DUE` | 정기 결제 실패, 재시도 기간 |
| `CANCELED` | 해지 확정 |
| `EXPIRED` | 재시도 모두 실패 또는 기간 만료로 종료 |

**사용자당 진행 중 구독 1개 (결정):** `UNIQUE (user_id) WHERE status IN ('PENDING','ACTIVE','PAST_DUE')` 부분 UNIQUE 인덱스.
구독 신청 버튼을 연타하거나 두 탭에서 동시에 신청해도 INSERT는 하나만 성공한다. 애플리케이션의 "이미 구독 중인지" 확인은 친절한 오류 메시지용이고, 최종 방어는 DB가 한다.
상품 변경(업그레이드/다운그레이드)은 새 구독을 만들지 않고 기존 구독 행을 변경하는 방식으로 처리한다.

### 3-5. PAYMENTS — 결제

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| subscription_id | BIGINT | FK → SUBSCRIPTIONS, NOT NULL | |
| order_id 🆕 | VARCHAR(64) | NOT NULL, UNIQUE | **우리가 만들어 PG에 보내는 주문번호**. PG 응답이 유실돼도 이 번호로 PG에 결제 결과를 조회할 수 있다 |
| payment_type 🆕 | VARCHAR(30) | NOT NULL, CHECK | `INITIAL`(최초), `RECURRING`(정기) |
| billing_period_start 🆕 | TIMESTAMPTZ | NOT NULL | 이 결제가 대상으로 하는 구독 기간 |
| amount / currency | NUMERIC(19,2) / CHAR(3) | NOT NULL, CHECK (amount > 0) | |
| status | VARCHAR(30) | NOT NULL, CHECK | 아래 상태 표 참고 |
| pg_payment_key | VARCHAR(200) | UNIQUE (NULL 허용) | PG 승인 후 받는 키. 승인 전에는 NULL (PostgreSQL UNIQUE는 NULL 여러 개 허용) |
| idempotency_key | VARCHAR(100) | | 이 결제를 만든 요청의 멱등키 (추적용) |
| attempt_count 🆕 | INT | NOT NULL DEFAULT 0 | 정기 결제 재시도 횟수 |
| next_retry_at 🆕 | TIMESTAMPTZ | | 다음 재시도 예정 시각 |
| failure_code / failure_message 🆕 | VARCHAR(100) / VARCHAR(500) | | PG 실패 사유 |
| paid_at | TIMESTAMPTZ | | |
| version 🆕 | BIGINT | NOT NULL | 웹훅과 결제 조회 결과가 동시에 상태를 바꾸는 경쟁 방지 |
| created_at / updated_at | TIMESTAMPTZ | NOT NULL | |

| 결제 상태 | 의미 |
|---|---|
| `READY` | 결제 행 생성, PG 요청 전 |
| `IN_PROGRESS` | PG에 요청 보냄, 응답 대기 |
| `UNKNOWN` 🆕 | **타임아웃 등으로 결과를 모름** — 실패로 확정하지 않고 PG 조회로 확인 (기획서 5-6) |
| `PAID` | 승인 완료 |
| `FAILED` | 실패 확정 |
| `CANCELED` | 승인 후 전액 취소 |
| `PARTIALLY_REFUNDED` / `REFUNDED` | 부분 / 전액 환불 |

**중복 결제 방어선 🆕:** `UNIQUE (subscription_id, billing_period_start)` — 같은 구독의 같은 기간에 결제 행이 두 개 생길 수 없다. 스케줄러가 두 번 돌거나 Worker가 겹쳐도 DB가 최종적으로 막는다 (기획서 5-3: DB UNIQUE를 최종 방어 수단으로).
재시도는 새 행을 만들지 않고 같은 행의 `attempt_count`를 올리고, 시도마다의 기록은 `PAYMENT_EVENTS`에 남긴다.

### 3-6. PAYMENT_EVENTS — 결제 상태 변경 이력 (추가만 가능)

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| payment_id | BIGINT | FK → PAYMENTS, NOT NULL | |
| event_type | VARCHAR(50) | NOT NULL | 예: `REQUESTED`, `APPROVED`, `FAILED`, `TIMEOUT`, `WEBHOOK_RECEIVED`, `RECONCILED` |
| from_status / to_status 🆕 | VARCHAR(30) | | 상태 변화 추적 |
| external_event_id 🆕 | VARCHAR(200) | UNIQUE (NULL 허용) | **PG 웹훅 이벤트 ID** — 같은 웹훅이 여러 번 와도 한 번만 기록·처리 |
| event_data | JSONB | | PG 응답/웹훅 원문 (카드 정보 등 민감값은 제거 후 저장) |
| created_at | TIMESTAMPTZ | NOT NULL | |

### 3-7. REFUNDS — 환불

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| payment_id | BIGINT | FK → PAYMENTS, NOT NULL | |
| amount | NUMERIC(19,2) | NOT NULL, CHECK (amount > 0) | |
| status | VARCHAR(30) | NOT NULL, CHECK | `REQUESTED`, `COMPLETED`, `FAILED` |
| reason | VARCHAR(500) | | |
| pg_cancel_key 🆕 | VARCHAR(200) | UNIQUE (NULL 허용) | PG 취소 거래 키 |
| refunded_at | TIMESTAMPTZ | | |
| created_at | TIMESTAMPTZ | NOT NULL | |

"환불 합계 ≤ 결제 금액" 규칙은 CHECK로 표현할 수 없다(여러 행의 합). 환불 처리 시 해당 `PAYMENTS` 행을 `SELECT ... FOR UPDATE`로 잠그고 합계를 확인한다.

### 3-8. IDEMPOTENCY_KEYS — 중복 요청 방지

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → USERS, NOT NULL | |
| idempotency_key | VARCHAR(100) | NOT NULL | 클라이언트가 보낸 `Idempotency-Key` 헤더 |
| request_hash | CHAR(64) | NOT NULL | 요청 본문의 SHA-256. 같은 키 + 다른 본문 → 오류 (기획서 5-3) |
| status | VARCHAR(30) | NOT NULL, CHECK | `IN_PROGRESS`, `COMPLETED`, `FAILED` |
| response_status 🆕 | INT | | 저장된 응답의 HTTP 상태 코드 |
| response_data | JSONB | | 같은 키 재요청 시 그대로 돌려줄 응답 |
| expires_at 🆕 | TIMESTAMPTZ | NOT NULL | 보관 기한 (예: 24시간) 이후 정리 대상 |
| created_at | TIMESTAMPTZ | NOT NULL | |

`UNIQUE (user_id, idempotency_key)` — 두 요청이 동시에 와도 INSERT는 하나만 성공한다.

### 3-9. OUTBOX_EVENTS — 트랜잭셔널 아웃박스

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | 소비자 쪽 중복 확인에 쓰는 이벤트 ID |
| aggregate_type | VARCHAR(50) | NOT NULL | 예: `PAYMENT`, `SUBSCRIPTION` |
| aggregate_id | BIGINT | NOT NULL | |
| event_type | VARCHAR(100) | NOT NULL | 예: `PAYMENT_SUCCEEDED` |
| payload | JSONB | NOT NULL | |
| status | VARCHAR(30) | NOT NULL, CHECK | `PENDING`, `PROCESSED`, `FAILED` |
| retry_count | INT | NOT NULL DEFAULT 0 | |
| next_attempt_at 🆕 | TIMESTAMPTZ | NOT NULL | 실패 시 다음 시도 시각 (점점 간격을 늘림) |
| last_error 🆕 | VARCHAR(1000) | | |
| created_at / processed_at | TIMESTAMPTZ | | |

Worker는 `SELECT ... FOR UPDATE SKIP LOCKED`로 이벤트를 나눠 가져가 여러 Worker가 같은 이벤트를 동시에 잡지 않게 한다.

### 3-10. PROCESSED_EVENTS 🆕 — 소비자 멱등성

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| consumer | VARCHAR(50) | NOT NULL | 예: `NOTIFICATION`, `STATISTICS` |
| event_id | BIGINT | FK → OUTBOX_EVENTS, NOT NULL | |
| processed_at | TIMESTAMPTZ | NOT NULL | |

`UNIQUE (consumer, event_id)` — 아웃박스는 "최소 한 번" 전달이라 같은 이벤트가 두 번 올 수 있다. 소비자는 처리 결과와 이 행을 **한 트랜잭션**으로 저장해, 두 번째는 UNIQUE 위반으로 건너뛴다 (기획서 5-5).

### 3-11. NOTIFICATIONS — 알림

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → USERS, NOT NULL | |
| type | VARCHAR(50) | NOT NULL, CHECK | `PAYMENT_SUCCEEDED`, `PAYMENT_FAILED`, `SUBSCRIPTION_EXPIRING` |
| content | VARCHAR(1000) | NOT NULL | |
| status | VARCHAR(30) | NOT NULL, CHECK | `PENDING`, `SENT`, `FAILED` |
| created_at | TIMESTAMPTZ | NOT NULL | |

### 3-12. REFRESH_TOKENS 🆕 — 로그인 유지/로그아웃

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | FK → USERS, NOT NULL | |
| token_hash | CHAR(64) | NOT NULL, UNIQUE | 토큰 원문이 아닌 SHA-256 해시만 저장 (DB 유출 시 재사용 방지) |
| expires_at | TIMESTAMPTZ | NOT NULL | |
| revoked_at | TIMESTAMPTZ | | 로그아웃/재발급 시 무효화 |
| created_at | TIMESTAMPTZ | NOT NULL | |

기획서의 `logout`, `refresh` API에 필요하다. 나중에 Redis로 옮길 수 있도록 저장소 인터페이스로 분리한다.

---

## 4. 인덱스와 제약조건

| 대상 | 종류 | 쓰이는 곳 | 출처 |
|---|---|---|---|
| USERS(email) | UNIQUE | 로그인, 중복 가입 방지 | 원안 |
| SUBSCRIPTIONS(user_id, status) | INDEX | 내 구독 조회 | 원안 |
| SUBSCRIPTIONS(status, next_billing_at) | INDEX | 정기 결제 대상 조회 | 원안 |
| PAYMENTS(subscription_id, created_at) | INDEX | 구독별 결제 이력 | 원안 |
| PAYMENTS(pg_payment_key) | UNIQUE | 웹훅 → 결제 찾기 | 원안 |
| IDEMPOTENCY_KEYS(user_id, idempotency_key) | UNIQUE | 중복 요청 차단 | 원안 |
| OUTBOX_EVENTS(status, created_at) | INDEX | Worker 대기 이벤트 조회 | 원안 (아래 대안 참고) |
| SUBSCRIPTIONS(user_id) WHERE status IN ('PENDING','ACTIVE','PAST_DUE') | 부분 UNIQUE | 사용자당 진행 중 구독 1개, 동시 신청 차단 | 결정 사항 |
| PAYMENTS(order_id) | UNIQUE | PG 결과 조회·대사 | 🆕 |
| PAYMENTS(subscription_id, billing_period_start) | UNIQUE | 같은 기간 중복 청구 차단 | 🆕 |
| PAYMENTS(status, next_retry_at) | INDEX | 재시도 대상 조회 | 🆕 |
| PAYMENT_EVENTS(external_event_id) | UNIQUE | 웹훅 중복 차단 | 🆕 |
| PROCESSED_EVENTS(consumer, event_id) | UNIQUE | 소비자 중복 처리 차단 | 🆕 |
| REFRESH_TOKENS(token_hash) | UNIQUE | 토큰 검증 | 🆕 |
| 모든 FK 컬럼 | INDEX | 조인, 부모 행 잠금 시 성능 | 🆕 (PostgreSQL은 FK에 인덱스를 자동으로 만들지 않는다) |

**검증 예정 대안 (부분 인덱스):** `OUTBOX_EVENTS(next_attempt_at) WHERE status = 'PENDING'`, `SUBSCRIPTIONS(next_billing_at) WHERE status IN ('ACTIVE','PAST_DUE')` — 처리 끝난 행이 쌓여도 인덱스가 작게 유지된다. 7주 차에 원안 인덱스와 `EXPLAIN ANALYZE`로 비교한 뒤 결정한다.

---

## 5. 결정 기록

| 날짜 | 결정 | 이유 |
|---|---|---|
| 2026-12-10 | Spring Boot 4.2.0 사용 (기획서는 3.x) | 공식 Spring Initializr에서 3.x 선택지가 사라짐. QueryDSL–Hibernate 7 호환은 도입 시점에 빌드로 확인 |
| 2026-12-10 | 사용자당 진행 중 구독 1개 | 부분 UNIQUE 인덱스로 동시 신청을 DB에서 차단, 일반적인 SaaS 구독 모델 |
| 2026-12-10 | 🆕 항목 채택 | 기획서 5-3(멱등성), 5-5(소비자 멱등성), 5-6(타임아웃 복구)을 DB 제약으로 보장하기 위함 |
