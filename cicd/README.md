# EKS CI/CD 환경 준비

## 배포 흐름

**앱 소스 코드 변경을 `main` 브랜치에 반영 → GitHub Actions가 이미지를 빌드해 ECR에 업로드 → Actions가 Git의 Deployment 매니페스트(`deployment.yaml`)에 새 이미지의 digest를 기록하고 커밋 → Argo CD가 Git의 매니페스트 변경을 감지해 EKS에 적용 → EKS가 새 이미지로 Pod를 실행**

| 단계 | 하는 일 | 필요한 도구와 권한 |
| ---------- | --- | --- |
| PR 검증 | Spring Boot 앱의 컨테이너 이미지가 빌드되는지 확인한다. | GitHub의 Ubuntu 러너가 PR 코드를 가져온 뒤 앱의 Dockerfile을 빌드한다. 빌드에 사용하는 Java 버전, 빌드 도구와 테스트는 앱의 Dockerfile에 따른다. |
| 이미지 발행 | `main`의 앱을 빌드해 커밋 SHA 태그로 ECR에 올린다. | GitHub Actions는 이 저장소의 `main`에서 실행 중임을 증명하는 OIDC 토큰을 AWS STS에 보낸다. STS는 IAM 역할의 신뢰 정책을 확인한 뒤 임시 AWS 자격 증명을 발급한다. Actions는 이 자격 증명으로 AWS CLI의 `aws ecr get-login-password`를 실행해 ECR 로그인 토큰을 받는다. Docker는 이 토큰으로 ECR에 로그인한 뒤 빌드한 이미지를 `docker push`로 올린다. |
| 배포 버전 기록 | GitHub Actions가 `deployment.yaml`에 다음 배포에서 쓸 이미지 주소를 기록한다. | ECR에서 digest를 조회할 때는 CI 역할의 임시 AWS 자격 증명을 쓰고, 변경을 GitHub에 올릴 때는 `GITHUB_TOKEN`을 쓴다. |
| EKS 배포 | Argo CD가 Git의 `deployment.yaml`에 기록된 새 이미지 주소를 EKS의 Deployment에 반영하면, Kubernetes가 새 Pod를 만들고 EKS 워커가 해당 이미지를 ECR에서 내려받아 컨테이너를 실행한다. | Argo CD는 공개 GitHub 저장소의 `main`에서 매니페스트를 읽는다. EKS에 변경을 적용할 때는 Argo CD 컨트롤러의 Kubernetes 서비스 계정으로 API에 인증하고, 그 계정에 부여된 RBAC 권한으로 Deployment를 갱신한다. 새 Pod가 워커에 배정되면, 워커는 Terraform에서 `AmazonEC2ContainerRegistryPullOnly` 정책을 연결한 IAM 역할로 Private ECR에서 이미지를 내려받는다. |

### ECR에 올린 이미지가 어떻게 배포되나

[deployment.yaml](../manifests/app/product/deployment.yaml)의 `image:`는 **Pod를 실행할 때 가져올 이미지 주소**다. 주소에 들어가는 digest는 이미지 내용으로 계산한 식별값이라, 어떤 이미지를 실행할지 정확히 지정할 수 있다.

1. **GitHub Actions가 새 이미지를 ECR에 올린다.** 업로드가 끝나면 이번에 올린 이미지의 digest를 ECR에서 읽어온다.
2. **Actions가 `deployment.yaml`의 `image:` 한 줄을 바꾼다.** ECR 저장소 주소에 새 digest를 붙인다.

   ```yaml
   # 변경 전
   image: <ECR 저장소 주소>@sha256:<이전 이미지 digest>

   # 변경 후
   image: <ECR 저장소 주소>@sha256:<새 이미지 digest>
   ```

3. **Actions가 수정한 파일을 커밋해 GitHub의 `main`에 푸시한다.** 이제 Git의 배포 설정에 다음에 실행할 이미지가 기록돼 있다.
4. **Argo CD가 `main`의 파일 변경을 감지해 EKS에 적용한다.** Deployment에 새 이미지 주소가 반영되면, EKS 워커가 그 주소로 ECR에서 이미지를 내려받아 새 Pod를 띄운다.

## 1. GitHub Actions가 사용할 AWS 역할과 ECR 주소 준비

**먼저 `terraform.tfvars`에 GitHub Actions 설정을 넣고 Terraform을 적용한다.** 적용이 끝나면 **AWS 역할 ARN**과 **ECR 저장소 주소**를 출력한다. GitHub Actions는 이 두 값으로 어느 AWS 역할을 사용하고 어디에 이미지를 올릴지 알 수 있다.

### 1-1. 기존 AWS 프로필 확인

이전 Terraform 실습에 사용한 AWS CLI 프로필 `eks-devops`를 그대로 쓴다. 아래 명령이 성공하고 출력의 `Account`가 실습용 AWS 계정 번호와 일치하면 다음 단계로 넘어간다.

```powershell
# 저장소 루트에서 실행
Set-Location terraform
aws sts get-caller-identity --profile eks-devops
```

로그인 세션이 만료된 경우에만 `aws login --profile eks-devops`를 실행하고 계정 확인 명령을 다시 실행한다. [AWS CLI 로그인](https://docs.aws.amazon.com/cli/latest/userguide/cli-configure-sign-in.html)

### 1-2. `terraform.tfvars`에 아래 값 추가

방금 이동한 `terraform/` 폴더에서 `terraform.tfvars`를 연다. 기존에 `aws_profile = "eks-devops"`가 설정돼 있으면 그대로 두고 `github_actions` 블록만 추가한다. 파일을 처음 만드는 경우에는 [terraform.tfvars.example](../terraform/terraform.tfvars.example)을 `terraform.tfvars`로 복사하고 아래 설정을 반영한다.

```hcl
aws_profile = "eks-devops"

github_actions = {
  oidc_subject      = "repo:JAYYUUN@213729917/microservice-shop@1477152753:ref:refs/heads/main"
  oidc_provider_arn = null
}
```

위 `oidc_subject`는 `JAYYUUN/microservice-shop`의 `main` 브랜치가 이 역할을 사용할 수 있게 한다. AWS 콘솔의 **IAM → Identity providers**에 `token.actions.githubusercontent.com`이 이미 있으면, 위 `null` 자리에 기존 provider의 ARN을 넣는다. 해당 항목이 없으면 `null`로 두면 Terraform이 등록한다. [GitHub의 AWS OIDC 설정](https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-aws)

### 1-3. Terraform을 적용하고 출력값 두 개 확인

같은 PowerShell에서 아래 명령을 실행한다. `terraform plan`에서 생성할 리소스를 확인한 뒤 `terraform apply tfplan`을 실행한다. [github-actions.tf](../terraform/github-actions.tf)가 만드는 IAM 역할에는 이 프로젝트의 ECR에 이미지를 올리고 조회할 권한이 들어 있다.

```powershell
terraform init
terraform plan -out=tfplan
terraform apply tfplan
terraform output -raw github_actions_role_arn
terraform output -raw ecr_repository_url
```

마지막 두 명령의 출력값을 아래 GitHub 변수 표에 맞춰 넣는다.

## 2. GitHub Actions 연결과 이미지 발행 확인

GitHub 저장소의 **Settings → Secrets and variables → Actions → Variables**에 Terraform 출력값을 등록한다.

| GitHub 변수 | Terraform 출력값 |
| --- | --- |
| `EKS_CI_ROLE_ARN` | `github_actions_role_arn` |
| `EKS_ECR_REPOSITORY_URL` | `ecr_repository_url` |

두 변수가 등록되면 `main`의 `publish` job이 실행된다. 기존 AWS 인프라를 연결할 때는 기존 Terraform 상태를 사용하는 환경에서 IAM 역할의 신뢰 정책에 이 저장소의 OIDC subject를 반영한다.

현재 워크플로는 [microservice-shop의 상품 서비스 Dockerfile](../app/microservice-shop/services/product/Dockerfile)을 빌드한다. [Deployment](../manifests/app/product/deployment.yaml)는 **8080 포트와 Actuator의 liveness·readiness 경로**를 사용한다. 배포 전에 `eks-devops` 네임스페이스에 `product-service-config` Secret을 준비한다. Secret에는 PostgreSQL 연결에 필요한 `DB_URL`, `DB_USER`, `DB_PASSWORD`와 상품 서비스에 필요한 `ORDER_INTERNAL_TOKEN`을 넣는다.

[워크플로](../.github/workflows/eks-app-ci.yml)의 `publish` job은 `id-token: write`로 OIDC 토큰을 요청하고, `contents: write`로 배포 커밋을 푸시한다. 저장소와 브랜치 정책에서도 Actions가 `main`에 푸시할 수 있어야 한다. [GitHub의 GITHUB_TOKEN](https://docs.github.com/en/actions/concepts/security/github_token)

CI/CD 코드가 `main`에 올라가면 **Actions → EKS sample app CI**에서 실행 결과를 확인한다. 처음부터 다시 실행하려면 **Run workflow**에서 `main`을 선택한다.

1. `publish`의 AWS 자격 증명 설정 단계가 성공하면 OIDC 역할 연결이 된 것이다.
2. **Publish image to ECR**이 성공하면 AWS 콘솔의 ECR에서 커밋 SHA 태그를 확인한다.
3. **Commit image digest for Argo CD**가 성공하면 `main`의 [deployment.yaml](../manifests/app/product/deployment.yaml)에 `<ECR 주소>@sha256:<digest>`가 기록됐는지 확인한다.

## 3. Argo CD 설치와 배포 확인

### 3-1. 내 PC에서 SSM으로 관리용 EC2에 접속

**EKS API는 Private으로 열려 있으므로, 같은 VPC의 관리용 EC2에 접속해 `kubectl`을 실행한다.** 접속은 내 PC의 PowerShell에서 AWS Systems Manager Session Manager(SSM)로 시작한다. PowerShell에서 이 방법을 쓰려면 내 PC에 Session Manager 플러그인이 필요하다. [Session Manager 플러그인 설치](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-working-with-install-plugin.html)

내 PC의 `terraform/`에서 아래 두 줄을 실행한다. 첫 줄은 Terraform이 만든 관리용 EC2의 인스턴스 ID를 가져오고, 둘째 줄은 기존 AWS 프로필 `eks-devops`로 서울 리전(`ap-northeast-2`)의 해당 EC2에 접속한다.

```powershell
$instanceId = terraform output -raw management_instance_id
aws ssm start-session --target $instanceId --region ap-northeast-2 --profile eks-devops
```

### 3-2. 접속한 EC2에서 Argo CD 설치

**SSM으로 접속한 뒤 같은 터미널에 입력하는 명령은 관리용 EC2에서 실행된다.** EC2는 첫 부팅 때 [bootstrap.sh.tftpl](../terraform/modules/management/bootstrap.sh.tftpl)로 `kubectl`과 EKS 접속 설정(kubeconfig)을 준비한다. Terraform이 EC2의 IAM 역할을 EKS에 등록하므로, 이 세션에서 `kubectl`로 Private EKS를 관리할 수 있다. 아래 명령으로 워커가 `Ready`인지 확인하고 Argo CD를 설치한다. [Argo CD 설치 가이드](https://argo-cd.readthedocs.io/en/stable/getting_started/)

```bash
sudo cloud-init status --wait
kubectl get nodes
kubectl create namespace argocd --dry-run=client -o yaml | kubectl apply -f -
kubectl apply -n argocd --server-side --force-conflicts \
  -f https://raw.githubusercontent.com/argoproj/argo-cd/v3.6.4/manifests/install.yaml
kubectl wait --for=condition=Available -n argocd deployment --all --timeout=300s
kubectl rollout status -n argocd statefulset/argocd-application-controller --timeout=300s
```

### 서비스별 매니페스트와 실행 설정

[루트 Kustomization](../manifests/app/kustomization.yaml)은 `auth`, `inventory`, `notification`, `order`, `product`의 Deployment와 ClusterIP Service를 함께 배포한다. 각 Service는 서비스 이름의 DNS로 TCP 8080을 제공한다. 주문 서비스는 `http://product:8080`과 `http://inventory:8080`을 호출한다.

| 서비스 | `eks-devops` 네임스페이스에서 참조하는 Secret |
| --- | --- |
| `auth` | `auth-service-config`에 DB 설정, `shop-jwt-private`에 `private.der` |
| `inventory` | `inventory-service-config`에 DB 설정과 `ORDER_INTERNAL_TOKEN` |
| `notification` | `notification-service-config`에 DB 설정, `shop-jwt-public`에 `public.der` |
| `order` | `order-service-config`에 DB 설정과 `ORDER_INTERNAL_TOKEN`, `shop-jwt-public`에 `public.der` |
| `product` | 기존 `product-service-config`에 DB 설정과 `ORDER_INTERNAL_TOKEN` |

DB 설정은 `DB_URL`, `DB_USER`, `DB_PASSWORD`다. Kafka 접속 주소와 사용자 이름은 Deployment에 설정하고, 비밀번호는 같은 네임스페이스의 `shop-kafka-credentials` Secret에서 읽는다. [JWT와 Kafka 준비](../manifests/README.md#jwt와-kafka-준비)를 참고한다. 주문·재고·상품 서비스에는 같은 `ORDER_INTERNAL_TOKEN` 값을 넣는다. JWT 비밀 키는 인증 서비스에만 마운트하고, 주문·알림 서비스는 같은 키 쌍의 공개 키를 사용한다.

상품 서비스는 기존 ECR 이미지와 Secret을 사용한다. 나머지 네 서비스는 이미지와 연결 설정을 준비하는 동안 `replicas: 0`으로 둔다. 각 서비스의 ECR 이미지 digest로 `image`를 바꾸고 해당 Secret을 만든 뒤 복제본 수를 늘린다. 주문과 알림은 Kafka도 연결돼 있어야 한다.

### 3-3. Application 적용과 설정 확인

첫 이미지가 발행된 뒤 [Application 매니페스트](./argocd/application.yaml)를 적용한다. Argo CD가 `main`의 `manifests/app/`을 감시하고 `eks-devops` 네임스페이스에 자동으로 동기화한다. [Argo CD 자동 동기화](https://argo-cd.readthedocs.io/en/stable/user-guide/auto_sync/)

```bash
kubectl apply -f https://raw.githubusercontent.com/JAYYUUN/microservice-shop/main/cicd/argocd/application.yaml
kubectl get application sample-app -n argocd -o yaml
```

두 번째 명령은 **EKS에 실제로 등록된 Application 설정**을 보여준다. 출력에서 아래 값을 확인한다.

| 확인할 항목 | 예상 값 |
| --- | --- |
| `spec.source` | `repoURL`은 `https://github.com/JAYYUUN/microservice-shop.git`, `targetRevision`은 `main`, `path`는 `manifests/app` |
| `spec.destination` | `server`는 현재 클러스터의 API 주소인 `https://kubernetes.default.svc`, `namespace`는 `eks-devops` |
| `spec.syncPolicy.automated` | `prune: true`와 `selfHeal: true`. `enabled: false`가 있으면 자동 동기화가 꺼진 상태다. |
| `status.sync.revision` | Argo CD가 읽어서 EKS 상태와 비교한 Git 커밋 SHA |

### 3-4. 동기화와 앱 실행 확인

```bash
kubectl get application sample-app -n argocd --watch
```

`Synced`는 Git의 매니페스트가 EKS에 반영됐다는 뜻이고, `Healthy`는 배포된 리소스가 정상 상태라는 뜻이다. 둘 다 확인한 후 `Ctrl+C`로 조회를 끝내고 Pod 상태를 확인한다.

```bash
kubectl get pods -n eks-devops
kubectl rollout status -n eks-devops deployment/product
kubectl port-forward -n eks-devops service/product 8080:8080
```

같은 EC2의 다른 SSM 세션에서 `curl -fsS http://localhost:8080/actuator/health/readiness`가 `{"status":"UP"}`를 반환하면 앱이 요청을 받을 준비가 된 것이다. [Spring Boot Actuator 헬스 체크](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html)

같은 세션에서 `curl -fsS http://localhost:8080/api/v1/products`를 실행해 상품 API가 PostgreSQL에서 상품을 읽어오는지도 확인한다.
