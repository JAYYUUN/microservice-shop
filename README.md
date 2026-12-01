# 마이크로서비스 쇼핑몰

회원·인증, 상품, 주문, 재고, 알림은 각각 독립 Spring Boot 4.2 / Java 17 프로젝트다. 각 프로젝트 안에 Maven 빌드, Dockerfile, 실행 진입점, 전용 PostgreSQL 스키마가 있다.

| 서비스 | 로컬 주소 | 담당 기능 | 소유 테이블 |
| --- | --- | --- | --- |
| 회원·인증 | `localhost:18081` | F-10 회원가입, F-11 로그인 | `customers` |
| 상품 | `localhost:18082` | F-01 상품 목록, F-02 상품 상세, F-05 주문용 판매가 | `products` |
| 주문 | `localhost:18083` | F-03 주문 생성, F-04 주문 조회, F-07 확정 이벤트 발행 | `orders`, `order_outbox` |
| 알림 | `localhost:18084` | F-08 확정 이벤트 소비, F-09 내 알림 조회 | `notifications` |
| 재고 | `localhost:18085` | F-06 주문별 재고 확보 | `inventory`, `stock_reservations` |

주문은 상품과 재고 서비스를 HTTP로 호출한다. 재고 결과를 확인하지 못하면 주문을 `PENDING`으로 유지하고 같은 주문번호로 다시 요청한다. 주문 확정과 Outbox 저장은 같은 DB 트랜잭션에서 처리한다. 알림 서비스는 Kafka의 `orders.confirmed`를 소비하고, 이벤트 ID별로 알림을 한 건 저장한 뒤 오프셋을 커밋한다.

## 로컬 실행과 검증

Docker Desktop을 실행한 상태에서 저장소 루트에서 실행한다. Python 3은 로컬 설정 생성과 검증에 사용한다.

```powershell
python scripts/setup_local.py
docker compose up -d --build
python scripts/verify.py
```

검증 스크립트가 테스트용 상품·재고·계정을 추가한다. 기본 검증은 각 서비스의 상태, 회원가입·로그인, 판매 상품 조회, 주문 시점 가격 보존, 동시 재고 요청, 권한 검사, Kafka 알림을 확인한다. 확장 검증은 상품·재고·Kafka·알림 컨테이너를 차례로 재시작하는 테스트이므로 로컬 테스트 스택에서 실행한다.

```powershell
python scripts/verify.py --failures
```

로그는 `docker compose logs order notification kafka`로 확인할 수 있다. 종료할 때는 `docker compose down`을 실행하면 로컬 데이터와 키 볼륨이 유지된다.

## 서비스별 이미지

각 서비스 디렉터리를 빌드 컨텍스트로 사용한다. 아래는 주문 서비스의 예다.

```powershell
mvn -f services/order/pom.xml clean package
docker build -t microservice-shop/order:local services/order
```

`order` 자리에 `auth`, `product`, `inventory`, `notification`을 넣으면 각 서비스를 개별 빌드할 수 있다. 컨테이너의 기본 HTTP 포트는 8080이고 상태 확인 경로는 `/actuator/health`다. DB 주소 및 자격증명, 내부 호출 토큰, JWT 키 파일 경로, Kafka 연결 정보는 서비스 시작 시 환경 변수로 주입한다. Compose의 별도 키 생성 컨테이너가 로컬 RSA 키를 만들고 회원·인증에만 서명용 개인키를 마운트한다.
