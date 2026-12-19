# Kubernetes 매니페스트

`manifests/app/`에는 `auth`, `inventory`, `notification`, `order`, `product`의 배포 설정이 있다. `shop-ui`는 Nginx로 화면을 제공하고 API 요청을 백엔드 Service로 넘긴다. 첫 UI 이미지가 ECR에 올라가면 Actions가 digest와 복제본 수 1을 Git에 기록하고, Argo CD가 UI Pod를 띄운다. 각 서비스의 `deployment.yaml`은 실행할 이미지와 Pod 수를 정하고, `service.yaml`은 다른 Pod가 서비스 이름으로 접근할 수 있게 한다. 예를 들어 `order`는 `http://product:8080`으로 상품 서비스를 호출한다.

## Argo CD가 배포할 파일을 찾는 방법

1. [`application.yaml`](../cicd/argocd/application.yaml)은 Argo CD가 Git의 `main` 브랜치에서 `manifests/app/`을 보도록 설정한다.
2. [`kustomization.yaml`](app/kustomization.yaml)의 `resources`에는 배포할 파일의 경로가 들어 있다. `auth/deployment.yaml`처럼 서비스별 하위 폴더에 있는 파일도 여기에 등록한다.
3. Argo CD는 Kustomize로 등록된 파일을 모아 EKS의 `eks-devops` 네임스페이스에 적용한다.

저장소 루트에서 `kubectl kustomize manifests/app`을 실행하면 EKS에 적용하기 전에 생성될 매니페스트를 확인할 수 있다.

## PostgreSQL 초기화

Terraform은 RDS 주소와 포트, 초기 DB 이름, AWS Secrets Manager의 관리자 Secret ARN을 ConfigMap 형식으로 출력한다. `shop-db-init` Job은 Pod Identity로 관리자 자격 증명을 읽고, 아래 DB와 계정을 만든다.

| 서비스 | DB 및 계정 | 앱이 읽는 Secret |
| --- | --- | --- |
| `auth` | `eks_shop_auth` | `auth-service-config` |
| `inventory` | `eks_shop_inventory` | `inventory-service-config` |
| `notification` | `eks_shop_notification` | `notification-service-config` |
| `order` | `eks_shop_order` | `order-service-config` |
| `product` | `eks_shop_product` | `product-service-config` |

### 첫 배포

1. Terraform 적용 후 EKS에 접근 가능한 터미널에서 `eks-devops` 네임스페이스를 만들고 `db_bootstrap_config` 출력을 적용한다. Terraform 상태와 EKS에 둘 다 접근할 수 있는 환경에서는 아래처럼 연결한다. 상태가 관리자 PC에 있으면 `terraform output -raw db_bootstrap_config`로 YAML을 받아 관리용 EC2에서 같은 ConfigMap을 적용한다.

   ~~~bash
   kubectl create namespace eks-devops --dry-run=client -o yaml | kubectl apply -f -
   terraform output -raw db_bootstrap_config | kubectl apply -f -
   ~~~

2. Argo CD가 `-2` wave에서 빈 Secret과 Job 권한을 적용하고, `-1` wave에서 `shop-db-init` Job을 실행한다. Job이 각 Secret에 `DB_URL`, `DB_USER`, `DB_PASSWORD`를 채우고, 주문·재고·상품에는 같은 `ORDER_INTERNAL_TOKEN`도 넣는다.
3. 다섯 서비스 계정의 DB 접속을 확인한 뒤 Job이 완료된다. Argo CD가 `0` wave 이후에 앱을 적용하고, 각 앱은 자기 DB에서 `schema.sql`로 테이블을 만든다.

~~~bash
kubectl -n eks-devops wait --for=condition=complete job/shop-db-init --timeout=600s
kubectl -n eks-devops logs job/shop-db-init -c create-databases
~~~

완료된 Job을 유지하면 앱 배포 때 초기화가 반복되지 않는다. 동일한 RDS를 새 EKS에서 계속 사용할 때는 기존 서비스 Secret을 복원한 뒤 초기화한다.

## JWT와 Kafka 준비

JWT 초기화 Job은 최초 동기화 때 키 쌍을 생성하고 종료한다. 인증 서비스의 개인 키와 주문·알림 서비스의 공개 키는 별도 Secret에 저장한다. Job을 다시 실행하면 기존 키를 사용하고, 공개 키만 빠졌으면 기존 개인 키에서 복구한다.

Kafka는 EKS 내부에서 브로커 Pod 1개로 실행한다. 주문·알림 서비스는 내부 Service의 **kafka:9092**로 연결하고, 브로커 데이터는 EBS에 저장한다. Kafka 초기화 Job은 브로커가 준비되면 **orders.confirmed** 토픽과 주문·알림 계정의 접근 권한을 설정한다. 이 실습 구성은 내부 SASL/PLAIN을 사용한다.

첫 Argo CD 동기화 전에 Terraform으로 EBS CSI 드라이버를 적용하고, 관리용 EC2에서 Kafka 비밀번호를 저장한다. 기존 EKS를 사용한다면 해당 클러스터를 관리하는 Terraform 상태와 입력값을 그대로 사용해 적용한다. 아래 명령은 **shop-kafka-credentials** Secret이 없을 때 한 번 실행한다. 각 비밀번호는 별도로 생성하며 Git에 저장하지 않는다.

~~~bash
kubectl create namespace eks-devops --dry-run=client -o yaml | kubectl apply -f -
(
  set -eu
  umask 077
  credentials=$(mktemp)
  trap 'rm -f "$credentials"' EXIT
  for key in KAFKA_ADMIN_PASSWORD KAFKA_ORDER_PASSWORD KAFKA_NOTIFICATION_PASSWORD; do
    password=$(openssl rand -hex 24)
    printf '%s=%s\n' "$key" "$password"
  done > "$credentials"
  kubectl -n eks-devops create secret generic shop-kafka-credentials --from-env-file="$credentials"
)
~~~

Argo CD 동기화 후 다음 명령으로 상태를 확인한다.

~~~bash
kubectl -n eks-devops get jobs shop-jwt-init shop-kafka-init
kubectl -n eks-devops rollout status statefulset/kafka --timeout=300s
kubectl -n eks-devops get pvc data-kafka-0
~~~
