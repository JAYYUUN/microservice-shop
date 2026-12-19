# Amazon EKS 클러스터 생성 가이드 ① 클러스터 구성

2026년 12월 18일 기준 · AWS 콘솔 1단계 · 서울 리전(`ap-northeast-2`) 실습 예시

Spring Boot 애플리케이션을 EKS에 배포하고 RDS에 연결하는 구성을 가정한다. 이 단계에서는 **Kubernetes를 누가 관리하고, Pod를 어디서 실행하고, 누가 배포할 수 있는지** 결정한다. VPC와 서브넷, API 서버 접속 경로는 2단계에서 지정한다.

## 실습 설정 한눈에 보기

아래는 개인 실습에서 EC2 워커 노드의 사양과 수량을 직접 정하고, 이후 Terraform으로 같은 구성을 재현하기 위한 권장값이다.

| 콘솔 항목 | 실습 선택값 | 선택 이유 |
|---|---|---|
| 구성 옵션 | 사용자 지정 구성 | 인증과 컴퓨팅 설정을 직접 선택한다. |
| EKS 자율 모드 사용 | 끄기 | 클러스터 생성 후 EC2 관리형 노드 그룹을 추가한다. |
| 이름 | `eks-lab-dev` | 프로젝트와 환경을 구별한다. |
| 클러스터 IAM 역할 | `eks-lab-cluster-role` 예시 | EKS가 AWS 리소스를 관리할 때 사용할 역할이다. |
| Kubernetes 버전 / 업그레이드 정책 | `1.37` / 표준 지원 | 추가 지원 요금 없이 실습한다. |
| 스케일링 티어 사용 | 끄기 | 표준 컨트롤 플레인이 부하에 맞춰 자동 확장된다. |
| 컨트롤 플레인 구성 활성화 | 끄기 | Kubernetes 구성 요소의 기본 동작을 유지한다. |
| 부트스트랩 클러스터 관리자 액세스 | 허용 | 본인이 직접 생성하고 같은 IAM 자격으로 관리하는 경우다. |
| 클러스터 인증 모드 | EKS API | IAM 사용자와 역할을 EKS 액세스 항목으로 관리한다. |
| 자체 AWS KMS 키 사용 | 끄기 | AWS 소유 키로 기본 암호화가 적용된다. |
| ARC 영역 전환 | 비활성화 | 여러 가용 영역에 배포한 뒤 장애 전환을 시험할 때 켠다. |
| 삭제 방지 | 끄기 | 반복 생성·삭제하는 실습을 가정한다. 운영에서는 켜기를 권장한다. |
| 태그 | `Project=eks-lab`, `Environment=dev` | 프로젝트와 환경별로 리소스를 찾기 쉽다. |

## 1. 구성 옵션과 EKS 자율 모드

**구성 옵션**은 생성 화면에서 직접 선택할 설정의 범위를 정한다. **EKS 자율 모드(Auto Mode)**는 생성 후 AWS가 관리할 인프라의 범위를 정한다. 이 때문에 사용자 지정 구성을 선택하면 자율 모드를 켜거나 끌 수 있다.

| 선택 조합 | 클러스터를 만드는 과정 | Pod를 실행할 노드 관리 |
|---|---|---|
| 빠른 구성 + 자율 모드 켜기 | 이름, 버전, IAM 역할, VPC 등을 선택하고 나머지는 권장 기본값 활용 | EKS가 Pod 수요에 맞춰 노드를 생성·정리 |
| 사용자 지정 구성 + 자율 모드 켜기 | 인증, 네트워크, 노드 풀 등을 세부 설정 | EKS가 설정한 조건 안에서 노드를 생성·정리 |
| 사용자 지정 구성 + 자율 모드 끄기 | 세부 설정과 컴퓨팅 방식을 직접 결정 | 생성 후 관리형 노드 그룹, Fargate 등으로 실행 환경 구성 |

빠른 구성에서도 기존 VPC를 선택하고 자동으로 선택된 서브넷 목록을 조정할 수 있다. **자율 모드를 끄려면 사용자 지정 구성을 선택해야 한다.**

자율 모드를 켜면 EKS가 노드의 생성·교체와 함께 Pod 네트워킹, 로드 밸런서, EBS 볼륨 연동 기능을 제공한다. 애플리케이션이 사용할 Service, Ingress, PVC 같은 Kubernetes 리소스는 사용자가 워크로드에 맞게 선언한다. 자율 모드가 시작하고 관리하는 EC2에는 인스턴스 요금에 관리 요금이 더해진다.

[빠른 구성](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/automode-get-started-console.html) · [사용자 지정 구성](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/create-cluster.html) · [EKS 자율 모드](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/automode.html) · [EKS 요금](https://aws.amazon.com/ko/eks/pricing/)

## 2. 클러스터 이름과 IAM 역할

클러스터 이름은 같은 AWS 계정과 리전에서 고유해야 하며 생성 후 변경할 수 없다. AWS API 기준으로 영문자나 숫자로 시작하고 영문자, 숫자, 하이픈(`-`), 밑줄(`_`)을 사용해 100자 이내로 작성한다.

IAM 역할을 선택할 때는 **누가 어떤 작업을 하는지**부터 구분한다.

| 주체 | 사용하는 권한 | 작업 예시 |
|---|---|---|
| 운영자 또는 Terraform 실행 역할 | `eks:CreateCluster` 등의 IAM 권한 | AWS에 EKS 클러스터 생성 요청 |
| EKS 컨트롤 플레인 | 이 화면의 **클러스터 IAM 역할** | VPC에 필요한 네트워크 인터페이스 관리 |
| EC2 워커 노드 | 노드 그룹 생성 시 지정하는 노드 IAM 역할 | 노드의 클러스터 연결, ECR 이미지 가져오기 |
| `kubectl`을 실행하는 운영자 | EKS 액세스 항목과 액세스 정책 또는 Kubernetes RBAC | Pod 조회, Deployment 배포 |

자율 모드를 끈 실습에서는 **새 역할 생성**을 눌러 EKS 서비스(`eks.amazonaws.com`)가 사용할 수 있는 역할을 만들고, AWS 관리형 정책 `AmazonEKSClusterPolicy`를 연결하는 방법이 일반적이다. 자율 모드를 켤 경우 컴퓨팅, 네트워킹, 스토리지, 로드 밸런싱 권한이 추가로 필요하므로 자율 모드용 권장 역할을 사용한다.

> `AmazonEKSClusterPolicy`는 EKS 서비스가 AWS 리소스를 다룰 때 쓰는 IAM 정책이다. 운영자에게 Kubernetes 관리자 권한을 주는 설정은 6절에서 다룬다.

[클러스터 이름 규칙](https://docs.aws.amazon.com/eks/latest/APIReference/API_CreateCluster.html) · [클러스터 IAM 역할](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/cluster-iam-role.html) · [자율 모드 IAM 역할](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/auto-cluster-iam-role.html) · [노드 IAM 역할](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/create-node-role.html)

## 3. Kubernetes 버전과 업그레이드 정책

버전은 클러스터에서 사용할 Kubernetes 버전을 정한다. 업그레이드 정책은 **그 버전의 표준 지원이 끝났을 때** EKS가 어떻게 처리할지 정한다.

| 정책 | 지원 기간과 만료 시 동작 | 클러스터 시간당 요금 |
|---|---|---|
| 표준 지원 | EKS 출시 후 14개월. 만료 시까지 직접 업그레이드하지 않으면 EKS가 다음 버전으로 자동 업그레이드한다. | 0.10 USD |
| 추가 지원 | 표준 14개월에 최대 12개월을 더해 총 26개월. 추가 지원 종료 시까지 유지하면 EKS가 자동 업그레이드한다. | 표준 기간 0.10 USD, 추가 기간 0.60 USD |

**지원 기간은 EKS에서 해당 버전을 출시한 날부터 계산한다.** 예를 들어 2026년 12월에 1.37 클러스터를 만들어도 표준 지원 종료일은 아래와 같다.

| Kubernetes 버전 | EKS 출시 | 표준 지원 종료 | 추가 지원 종료 |
|---|---|---|---|
| `1.37` | 2026-10-01 | 2027-12-01 | 2028-12-01 |

AWS 공식 일정은 UTC 기준이다. 표준 지원 기간에는 업그레이드 정책을 바꿀 수 있다. 추가 지원을 선택해도 표준 기간 중에는 추가 요금이 붙지 않는다.

**비용 예시** — 표준 컨트롤 플레인으로 클러스터 1개를 30일(720시간) 동안 유지하면 표준 지원 기간에는 **72 USD**, 추가 지원 기간에는 **432 USD**가 든다. 워커 노드가 0대여도 클러스터 요금은 발생한다. EC2, EBS, 로드 밸런서, NAT Gateway, RDS 등은 별도다.

컨트롤 플레인을 업그레이드해도 EC2 관리형 노드 그룹과 설치해 둔 EKS 추가 기능의 버전은 자동으로 따라 올라가지 않는다. 업그레이드 전후로 호환성을 확인하고 필요한 업데이트를 각각 진행한다.

[버전별 지원 일정](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/kubernetes-versions.html) · [표준 지원 선택](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/disable-extended-support.html) · [클러스터 요금](https://aws.amazon.com/ko/eks/pricing/) · [추가 기능 업데이트](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/updating-an-add-on.html)

## 4. 컨트롤 플레인 스케일링 티어와 세부 구성

`kubectl apply`로 Spring Boot Deployment의 복제본을 3개로 지정하면 API 서버가 요청을 받고, 컨트롤러가 원하는 개수만큼 Pod가 생성되도록 조정한다. 스케줄러는 각 Pod를 실행할 노드를 고른다. 이 일련의 작업을 담당하는 **컨트롤 플레인은 자율 모드를 꺼도 AWS가 운영한다.**

| 설정 | 바뀌는 부분 | 사용 예시 |
|---|---|---|
| 스케일링 티어 사용 | 컨트롤 플레인의 처리 용량 | 대량 배포로 API 요청이 갑자기 늘어날 때를 대비해 용량을 미리 확보 |
| 컨트롤 플레인 구성 활성화 | API 서버, 스케줄러, 컨트롤러 매니저의 동작 | 이벤트 보존 시간, 새 Pod의 노드 배치 기준, HPA 평가 주기 조정 |

스케일링 티어를 끄면 표준 모드에서 AWS가 부하에 맞춰 용량을 조절한다. 유료 티어는 XL 기준으로 클러스터 요금에 **시간당 1.65 USD**가 더해진다. 일부 고급 설정은 유료 티어가 필요하다.

Pod가 CPU 부족으로 `Pending`이라면 먼저 **워커 노드에 남은 CPU와 Pod의 CPU 요청량**을 확인한다. 컨트롤 플레인 용량을 높여도 애플리케이션이 사용할 워커 노드 CPU는 늘어나지 않는다.

[EKS 아키텍처](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/eks-architecture.html) · [컨트롤 플레인 티어](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/eks-provisioned-control-plane.html) · [고급 설정과 기본값](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/control-plane-configuration.html)

## 5. 자율 모드 컴퓨팅과 워커 노드

앞에서 설정한 컨트롤 플레인이 배포 요청을 처리하면, 이제 Pod를 실행할 컴퓨팅 자원이 필요하다. 자율 모드를 끈 상태에서 콘솔로 클러스터만 생성하면 **클러스터 상태는 `ACTIVE`인데 워커 노드는 0대**일 수 있다.

| 컴퓨팅 방식 | Pod 실행 환경 |
|---|---|
| EKS 자율 모드 | EKS가 노드 풀 조건과 Pod의 리소스 요청을 바탕으로 EC2를 생성하고 정리한다. |
| EC2 관리형 노드 그룹 | 사용자가 인스턴스 유형, 서브넷, 노드 수를 정하면 EKS가 Auto Scaling 그룹을 통해 EC2를 관리한다. |
| AWS Fargate | Fargate 프로필과 일치하는 Pod를 실행한다. 사용자가 EC2 노드 그룹을 운영할 필요가 없다. |
| 하이브리드 노드 | 온프레미스나 엣지 환경의 서버를 EKS 워커 노드로 연결한다. |
| 자체 관리형 노드 | 사용자가 EC2 생성부터 클러스터 연결, 패치와 교체까지 직접 관리한다. |

**자율 모드를 켰다면** 기본 제공 노드 풀을 선택할 수 있다. `system`은 CoreDNS 같은 핵심 구성 요소를 분리하는 용도이고, `general-purpose`는 일반 애플리케이션용이다. 기본 노드 풀을 사용하려면 노드 IAM 역할을 지정한다.

**이번 실습처럼 자율 모드를 껐다면** 클러스터 생성 후 **EKS → 클러스터 선택 → 컴퓨팅 → 노드 그룹 추가**로 이동한다. 예를 들어 최소 1대, 원하는 크기 2대, 최대 4대를 지정하면 처음에는 2대를 유지한다. 최대 4대는 확장 가능한 상한이다. Pod가 대기할 때 노드 그룹이 자동으로 늘어나게 하려면 Cluster Autoscaler 등을 별도로 구성한다.

[Kubernetes 컴퓨팅 옵션](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/eks-compute.html) · [자율 모드 내장 노드 풀](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/set-builtin-node-pools.html) · [관리형 노드 그룹 생성](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/create-managed-node-group.html)

## 6. 클러스터 액세스와 `kubectl` 권한

### 6.1 부트스트랩 클러스터 관리자 액세스

클러스터를 생성한 IAM 사용자 또는 역할에 **처음부터 Kubernetes 관리자 권한을 부여할지** 정한다.

- **허용** — 본인이 콘솔에서 만들고 같은 IAM 자격으로 관리하는 개인 실습에 적합하다.
- **허용 안 함** — 생성자에게 자동으로 관리자 권한을 주지 않는다. 운영자 역할을 액세스 항목에 등록하고 필요한 권한을 별도로 부여할 수단을 마련한다.

예를 들어 Terraform이 `TerraformDeployRole`을 맡아 클러스터를 만들었다면 생성자는 그 역할이다. 부트스트랩을 허용해도 내 노트북의 AWS CLI가 `DevOpsRole`을 사용하면 해당 역할에 관리자 권한이 자동으로 생기지 않는다.

### 6.2 클러스터 인증 모드

EKS가 IAM 사용자나 역할을 Kubernetes 사용자·그룹과 연결할 때 어떤 등록 정보를 참고할지 정한다.

| 콘솔 옵션 | 등록 정보 | 적합한 경우 |
|---|---|---|
| EKS API | EKS 액세스 항목(Access Entries) | 신규 클러스터 |
| EKS API 및 ConfigMap | EKS 액세스 항목과 `kube-system/aws-auth` ConfigMap | 기존 도구나 배포 스크립트가 `aws-auth`를 수정하는 환경 |

AWS는 신규 구성에 액세스 항목을 권장한다. **EKS API만 선택해 생성하면 나중에 `aws-auth` 인증을 추가할 수 없다.** 두 방식을 함께 쓰면 등록 정보는 별도로 저장되며, 같은 IAM 역할이 양쪽에 있으면 액세스 항목이 우선한다. 애플리케이션 설정을 저장하는 일반 ConfigMap은 어느 모드에서도 사용할 수 있다.

### 6.3 `kubectl get pods -n dev`가 실행되는 과정

1. **접속 경로** — `kubectl`은 kubeconfig에서 대상 클러스터를 찾는다. PC나 배스천에서 2단계에 설정한 Kubernetes API 서버 엔드포인트에 도달할 수 있어야 한다.
2. **인증** — AWS CLI가 IAM 자격 증명으로 토큰을 발급받는다. EKS는 이 요청을 보낸 IAM 사용자나 역할을 확인하고 등록된 정보와 연결한다.
3. **인가** — EKS 액세스 정책 또는 Kubernetes RBAC에서 `dev` 네임스페이스의 Pod 목록 조회(`list`)를 허용하는지 확인한다.

콘솔에서는 **EKS → 클러스터 선택 → 액세스 → 액세스 항목 생성**에서 IAM 역할을 등록한 다음, 액세스 정책과 적용 범위를 지정한다. 예를 들어 개발자 역할에 `AmazonEKSViewPolicy`를 `dev` 네임스페이스 범위로만 연결하고 다른 권한을 부여하지 않았다면 다음과 같이 동작한다.

| 작업 | 결과 | 이유 |
|---|---|---|
| `kubectl get pods -n dev` | 허용 | 해당 네임스페이스에서 Pod 목록을 볼 수 있다. |
| `kubectl get pods -n prod` | 거부 | `prod`는 허용 범위 밖이다. |
| `kubectl delete pod api-1 -n dev` | 거부 | 조회 권한에는 삭제 권한이 없다. |
| `kubectl get nodes` | 거부 | 노드는 클러스터 전체 범위의 리소스다. |

클러스터 생성 후에는 다음 명령으로 AWS CLI의 기본 자격과 접근 결과를 확인할 수 있다. 이름과 리전은 위의 실습 예시를 사용했다.

```bash
aws sts get-caller-identity
aws eks update-kubeconfig --region ap-northeast-2 --name eks-lab-dev
kubectl config current-context
kubectl get nodes
```

`update-kubeconfig`는 클러스터 연결 정보를 저장하며 실행에 `eks:DescribeCluster` 권한이 필요하다. 이때 `--role-arn`을 지정했다면 `kubectl` 인증에는 해당 역할이 사용된다.

노드 목록을 볼 권한이 있는 상태에서 `No resources found`가 나오면 등록된 노드가 0대라는 뜻이다. `Forbidden`이 나오면 현재 인증에 사용된 역할과 노드 목록 조회 권한을 먼저 확인한다.

[생성자 권한](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/create-cluster.html) · [인증 모드](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/grant-k8s-access.html) · [기존 인증 정보 이전](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/migrating-access-entries.html) · [액세스 항목](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/access-entries.html) · [정책별 권한](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/access-policy-permissions.html) · [kubeconfig 설정](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/create-kubeconfig.html) · [API 서버 엔드포인트](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/cluster-endpoint.html)

## 7. 봉투 암호화와 AWS KMS 키

EKS는 Kubernetes 1.28 이상에서 Secret, ConfigMap, Deployment 등 Kubernetes API 데이터를 클러스터 상태 저장소인 `etcd`에 기록하기 전에 암호화한다. 데이터는 리소스별로 생성한 키로 암호화하고, 이 키들을 생성하는 데 쓰는 값(시드)은 AWS KMS 키로 보호한다. 이를 **봉투 암호화**라고 한다.

- **자체 AWS KMS 키 사용 끄기** — AWS 소유 키로 자동 암호화한다. 기본 암호화에 추가 요금이 없다.
- **자체 AWS KMS 키 사용 켜기** — 고객 관리형 키를 선택하고 키 사용 권한과 감사 정책을 직접 관리한다. KMS 요금이 적용되며, 키를 비활성화하면 클러스터의 데이터 읽기·쓰기에 장애가 생길 수 있다.

생성 화면 안내에 따르면 AWS 소유 키에서 고객 관리형 키로 전환할 수 있지만, 전환 후 AWS 소유 키로 복귀할 수 없다.

예를 들어 Spring Boot의 DB 접속 정보를 Kubernetes Secret에 저장하면 그 Secret은 암호화 대상이다. EBS 볼륨의 파일과 RDS에 저장한 데이터는 각 서비스에서 암호화를 따로 설정해야 한다.

[Kubernetes API 데이터의 기본 봉투 암호화](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/envelope-encryption.html)

## 8. ARC 영역 전환

가용 영역(AZ) 하나에 장애가 발생했을 때, 해당 영역으로 향하는 트래픽을 일시적으로 줄이고 정상 영역의 Pod로 요청을 보내는 기능이다.

서울 리전의 두 AZ에 Spring Boot Pod를 분산해 둔 상황을 가정한다. 한쪽 AZ에서 장애가 발생해 영역 전환을 시작하면 EKS는 해당 영역의 노드에 새 Pod가 배치되지 않도록 하고, 영향을 받은 Pod를 Service의 트래픽 대상에서 제외한다. EKS는 기존 Pod를 다른 AZ로 옮기지 않으므로 정상 영역에 요청을 처리할 Pod와 여유 용량이 필요하다.

**이 화면에서 활성화하면 클러스터가 ARC에 등록된다.** 실제 전환은 운영자가 시작하거나, AWS가 판단해 전환하도록 별도 기능인 영역 자동 전환(Zonal Autoshift)을 설정해야 한다.

[Amazon EKS의 ARC 영역 전환](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/zone-shift.html)

## 9. 삭제 방지와 태그

**삭제 방지**를 켜면 활성 상태의 EKS 클러스터를 삭제하려고 할 때 요청이 차단된다. 삭제하려면 먼저 보호를 해제해야 한다. 이 설정의 보호 대상은 EKS 클러스터다. `kubectl delete`로 Pod나 Deployment를 삭제하는 작업은 Kubernetes 권한으로 통제한다.

**태그**는 AWS 리소스에 붙이는 키와 값이다. `Project=eks-lab`, `Environment=dev`처럼 용도와 환경을 기록한다. 사용자가 지정할 수 있는 태그는 리소스당 최대 50개이며 클러스터에 붙인 사용자 태그가 관련 EC2나 EBS에 자동으로 전파되지는 않는다.

[클러스터 삭제 방지](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/deletion-protection.html) · [EKS 리소스 태그](https://docs.aws.amazon.com/ko_kr/eks/latest/userguide/eks-using-tags.html)

## 다음 단계로 넘어가기 전

- [ ] 클러스터 이름과 리전이 실습 계획과 일치한다.
- [ ] 자율 모드를 끈 경우 클러스터 생성 후 추가할 노드 그룹을 정했다.
- [ ] 클러스터 IAM 역할과 내가 `kubectl`에 사용할 IAM 역할을 구분했다.
- [ ] 표준 지원과 기본 컨트롤 플레인을 선택하고, 유료 스케일링 티어는 꺼 두었다.
- [ ] 2단계에서 API 서버 접속 경로를 정할 수 있도록 `kubectl`을 실행할 위치(PC 또는 배스천)를 확인했다.
