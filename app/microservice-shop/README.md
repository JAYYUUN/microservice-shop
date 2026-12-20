![쇼핑몰 첫 페이지의 상품 목록과 선택한 상품 상세 화면](docs/images/shop-home.png)

## 공개 쇼핑몰 요청 처리

[`services/shop-ui/`](services/shop-ui/)의 Spring Boot 애플리케이션이 쇼핑몰 화면을 제공한다. 회원가입과 로그인 정보 검증은 인증 서비스가 맡고, `shop-ui`는 로그인 후 받은 JWT를 서버 세션에 둔다. 브라우저는 세션 쿠키를 사용하며, 주문·알림 요청에는 `shop-ui`가 서버에서 JWT를 붙인다. 로그아웃하면 `shop-ui`가 서버 세션을 종료한다.

![서비스 구성도. Nginx가 회원·인증, 상품, 주문, 알림 API로 요청을 전달하고, 주문 서비스는 상품·재고에 HTTP로 요청하며 Kafka로 확정 이벤트를 발행합니다.](docs/images/service-architecture.png)

![주문 처리 흐름도. 판매가 조회부터 재고 확보, 주문 확정과 Outbox 저장, Kafka 발행, 알림 조회까지의 과정과 재시도 및 중복 처리 분기를 보여줍니다.](docs/images/order-flow.png)
