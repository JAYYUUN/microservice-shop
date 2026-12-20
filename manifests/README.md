# Kubernetes 매니페스트

`manifests/app/`에는 `auth`, `inventory`, `notification`, `order`, `product`의 배포 설정이 있다. `shop-ui`는 Spring Boot로 공개 화면과 고객 세션을 제공하고 API 경로에 따라 인증·상품·주문·알림 Service로 넘긴다. 첫 UI 이미지가 ECR에 올라가면 Actions가 digest와 복제본 수 1을 Git에 기록하고, Argo CD가 UI Pod를 띄운다. 각 서비스의 `deployment.yaml`은 실행할 이미지와 Pod 수를 정하고, `service.yaml`은 다른 Pod가 서비스 이름으로 접근할 수 있게 한다. 예를 들어 `order`는 `http://product:8080`으로 상품 서비스를 호출한다.

## Argo CD가 배포할 파일을 찾는 방법

1. [`application.yaml`](../cicd/argocd/application.yaml)은 Argo CD가 Git의 `main` 브랜치에서 `manifests/app/`을 보도록 설정한다.
2. [`kustomization.yaml`](app/kustomization.yaml)의 `resources`에는 배포할 파일의 경로가 들어 있다. `auth/deployment.yaml`처럼 서비스별 하위 폴더에 있는 파일도 여기에 등록한다.
3. Argo CD는 Kustomize로 등록된 파일을 모아 EKS의 `eks-devops` 네임스페이스에 적용한다.

저장소 루트에서 `kubectl kustomize manifests/app`을 실행하면 EKS에 적용하기 전에 생성될 매니페스트를 확인할 수 있다.

## PostgreSQL 초기화

Terraform은 RDS 주소와 포트, 초기 DB 이름, AWS Secrets Manager의 관리자 Secret ARN을 담은 ConfigMap을 EKS에 자동 적용한다. `shop-db-init` Job은 Pod Identity로 관리자 자격 증명을 읽고, 아래 DB와 계정을 만든다.

| 서비스 | DB 및 계정 | 앱이 읽는 Secret |
| --- | --- | --- |
| `auth` | `eks_shop_auth` | `auth-service-config` |
| `inventory` | `eks_shop_inventory` | `inventory-service-config` |
| `notification` | `eks_shop_notification` | `notification-service-config` |
| `order` | `eks_shop_order` | `order-service-config` |
| `product` | `eks_shop_product` | `product-service-config` |

### 첫 배포

1. `terraform apply`가 RDS와 EKS를 만들고, 관리용 EC2에서 SSM 명령으로 `eks-devops` 네임스페이스와 `shop-db-bootstrap` ConfigMap을 적용한다. 적용할 값은 `terraform output -raw db_bootstrap_config`로 확인할 수 있다.

2. Argo CD가 `-2` wave에서 빈 Secret과 Job 권한을 적용하고, `-1` wave에서 `shop-db-init` Job을 실행한다. Job이 각 Secret에 `DB_URL`, `DB_USER`, `DB_PASSWORD`를 채우고, 주문·재고·상품에는 같은 `ORDER_INTERNAL_TOKEN`도 넣는다.
3. 다섯 서비스 계정의 DB 접속을 확인한 뒤 Job이 완료된다. Argo CD가 `0` wave 이후에 앱을 적용하고, 각 앱은 자기 DB에서 `schema.sql`로 테이블을 만든다.

~~~bash
kubectl -n eks-devops wait --for=condition=complete job/shop-db-init --timeout=600s
kubectl -n eks-devops logs job/shop-db-init -c create-databases
~~~

완료된 Job을 유지하면 앱 배포 때 초기화가 반복되지 않는다. 동일한 RDS를 새 EKS에서 계속 사용할 때는 기존 서비스 Secret을 복원한 뒤 초기화한다.

## JWT와 Kafka 준비

JWT 초기화 Job은 최초 동기화 때 키 쌍을 생성하고 종료한다. 인증 서비스의 개인 키와 주문·알림 서비스의 공개 키는 별도 Secret에 저장한다. Job을 다시 실행하면 기존 키를 사용하고, 공개 키만 빠졌으면 기존 개인 키에서 복구한다.

Kafka는 EKS 내부에서 브로커 Pod 1개로 실행한다. 주문·알림 서비스는 내부 Service의 `kafka:9092`에 접속하고, 브로커 데이터는 EBS에 저장한다. Terraform으로 EBS CSI 드라이버를 준비하면, Argo CD는 Kafka 브로커가 시작된 뒤 `shop-kafka-topic-init` Job으로 `orders.confirmed` 토픽을 만든다.

Argo CD 동기화 후 다음 명령으로 상태를 확인한다.

~~~bash
kubectl -n eks-devops get jobs shop-jwt-init shop-kafka-topic-init
kubectl -n eks-devops rollout status statefulset/kafka --timeout=300s
kubectl -n eks-devops get pvc data-kafka-0
~~~

## 외부에서 쇼핑몰 접속

[Terraform](../terraform/load-balancer-controller.tf)을 적용하면 관리용 EC2에서 Helm으로 AWS Load Balancer Controller가 설치된다. Argo CD가 [공용 Ingress](app/ingress.yaml)를 적용하면 컨트롤러가 두 Public 서브넷에 공개 ALB를 만들고, 각 Service를 통해 Private 서브넷의 고객용·관리자용 Pod IP를 대상으로 등록한다. ALB는 `/admin` 요청을 [`shop-admin`](app/shop-admin/service.yaml)의 58080 포트로 보내고, 쇼핑몰 화면과 공개 `/api/` 요청은 `shop-ui`의 8080 포트로 보낸다. `shop-admin`은 관리자 로그인과 세션을 처리하고 요청을 `shop-admin-products`, `shop-admin-accounts`, `shop-admin-orders` 중 해당 서비스로 전달한다.

~~~bash
kubectl -n kube-system rollout status deployment/aws-load-balancer-controller
kubectl -n eks-devops get ingress shop-ui
~~~

`ADDRESS`에 표시된 ALB 주소로 HTTP 접속을 확인한다. 로그인이나 실제 데이터를 사용하는 공개 환경에서는 ACM 인증서를 연결하고 HTTPS를 설정한다.

인프라 정리 시에는 Git에서 Ingress 등록을 제거하고 Argo CD를 동기화해 ALB가 삭제된 것을 확인한 뒤 `terraform destroy`를 실행한다.
