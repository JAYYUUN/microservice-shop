# Kubernetes 매니페스트

`manifests/app/`에는 `auth`, `inventory`, `notification`, `order`, `product`의 배포 설정이 있다. 각 서비스의 `deployment.yaml`은 실행할 이미지와 Pod 수를 정하고, `service.yaml`은 다른 Pod가 서비스 이름으로 접근할 수 있게 한다. 예를 들어 `order`는 `http://product:8080`으로 상품 서비스를 호출한다.

## Argo CD가 배포할 파일을 찾는 방법

1. [`application.yaml`](../cicd/argocd/application.yaml)은 Argo CD가 Git의 `main` 브랜치에서 `manifests/app/`을 보도록 설정한다.
2. [`kustomization.yaml`](app/kustomization.yaml)의 `resources`에는 배포할 파일의 경로가 들어 있다. `auth/deployment.yaml`처럼 서비스별 하위 폴더에 있는 파일도 여기에 등록한다.
3. Argo CD는 Kustomize로 등록된 파일을 모아 EKS의 `eks-devops` 네임스페이스에 적용한다.

저장소 루트에서 `kubectl kustomize manifests/app`을 실행하면 EKS에 적용하기 전에 생성될 매니페스트를 확인할 수 있다.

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
