# AWS EKS DevOps

서울 리전의 두 가용 영역에 EKS와 RDS PostgreSQL Multi-AZ를 구축하는 Terraform 프로젝트다. 관리자는 Systems Manager Session Manager로 Private App 서브넷의 EC2에 접속해 `kubectl`을 실행한다.

![서울 리전의 두 AZ와 관리자 SSM 접속 및 서비스 ALB 경로를 표시한 AWS EKS DevOps 구성도](terraform/docs/architecture.png)

구성도의 AZ 배치는 예시다. RDS는 PostgreSQL Primary와 Standby를 서로 다른 AZ에 배치한다.

- **관리 경로** · 관리자 PC → SSM → 관리용 EC2 → EKS Private API TCP 443. 관리용 EC2는 공인 IP와 인바운드 규칙 없이 NAT를 통해 SSM에 연결한다.
- **DB 경로** · EKS 워커의 EKS 클러스터 보안 그룹 → PostgreSQL TCP 5432. DB 서브넷에는 인터넷 기본 경로가 없다. RDS가 관리자 비밀번호를 Secrets Manager에서 관리한다.
- **서비스 진입점** · Public 서브넷에는 인터넷 공개 ALB를 검색하는 태그를 지정한다. 다음 단계에서 AWS Load Balancer Controller와 Ingress를 적용하면 ALB가 생성된다.

## Terraform 구성

| 위치 | 담당 |
| --- | --- |
| `terraform/main.tf` | 모듈 연결, EKS Access Entry, ECR |
| `terraform/modules/network/` | AZ별 Public/App/DB 서브넷과 라우팅, NAT |
| `terraform/modules/eks/` | EKS Private API, AZ별 Managed Node Group, EKS IAM 역할, control plane 로그 |
| `terraform/modules/security/` | 관리용 EC2·RDS 보안 그룹과 EKS Private API·DB 접근 규칙 |
| `terraform/modules/management/` | SSM 관리용 EC2, 인스턴스 역할, `kubectl` 설치 |
| `terraform/modules/rds/` | PostgreSQL 17 Multi-AZ, DB 서브넷 그룹, 암호화, 백업, 관리자 비밀번호 관리 |

실습 설정은 `nat_mode = "single"`과 `rds_multi_az = true`다. AZ별 NAT를 쓰려면 `nat_mode = "per_az"`로 바꾼다. 각 AZ에 워커를 1대씩 배치한다.

## GitHub Actions와 Argo CD

이 저장소에서 새로 Terraform을 실행하면 로컬 상태를 사용한다. 이미 만들어 둔 AWS 인프라를 이어서 관리할 때는 기존 Terraform 상태와 환경 설정을 사용한다.

GitHub Actions가 `app/`에 연결한 Spring Boot 프로젝트의 컨테이너 빌드를 검증하고, `main`에 반영된 이미지를 ECR에 올린다. 이미지의 digest가 Git의 Deployment에 기록되면 EKS 안의 Argo CD가 변경을 감지해 배포한다.

- [EKS CI/CD 환경 준비](./cicd/cicd-setup.md) — 배포 흐름, OIDC 권한 설정, GitHub Actions 실행과 Argo CD 설치

## 상세 문서

- [Terraform 모듈 구조와 값 전달](./terraform/docs/terraform-modules.md) — 루트와 하위 모듈에서 입력값과 출력값이 연결되는 방식
- [AWS EKS DevOps 아키텍처](./terraform/docs/architecture.md) — AZ별 리소스, 관리자 SSM 접속, 서비스 사용자 요청 경로
- [Terraform 설정 가이드](./terraform/docs/configuration.md) — 입력값, 기본값, 고가용성 전환, 설정별 수정 위치
- [Terraform 상태 파일 이해하기](./terraform/docs/terraform-state.md) — 상태 파일의 역할, 리소스 조회, 보관과 정리
- [EKS 컴퓨팅 옵션 비교](./terraform/docs/eks-compute-options.md) — 워커 운영 방식 4가지와 Auto Mode·Managed Node Group 선택 기준

## 계획 및 적용

Terraform 1.8 이상, AWS CLI, 사용할 AWS 프로필이 필요하다. 관리용 EC2에 로컬 CLI로 접속하려면 [Session Manager 플러그인](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-working-with-install-plugin.html)을 설치한다. Terraform 루트와 하위 모듈은 모두 이 프로젝트의 `terraform/`에 있다.

저장소 루트에서 PowerShell로 예제 파일을 복사한다.

```powershell
Set-Location terraform
Copy-Item terraform.tfvars.example terraform.tfvars
```

`management_settings.ami_id`를 생략하거나 `null`로 두면, Terraform이 현재 리전의 EC2 이미지 목록에서 AWS가 배포한 최신 Amazon Linux 2023 Standard x86_64 AMI를 선택한다. 같은 이미지로 유지하려면 `terraform.tfvars`에 해당 리전의 AMI ID를 지정한다.

```powershell
aws sts get-caller-identity
terraform init
terraform validate
terraform plan -out=tfplan
```

별도 AWS CLI 프로필을 사용한다면 세션에서 `$env:AWS_PROFILE`을 지정한다. 계획에서 AWS 계정과 리전, NAT 수, RDS Multi-AZ 설정을 확인한 뒤 `terraform apply tfplan`을 실행한다. EKS, EC2, NAT Gateway, RDS는 실습 중 과금된다. 이 구성은 로컬 Terraform state를 사용한다.

## 접속 및 검증

Windows에서 `terraform output -raw management_session_command`가 출력한 명령으로 접속한다. Session Manager 접속 권한은 로컬 AWS 자격 증명에서 확인하고, EKS 클러스터 관리 권한은 관리용 EC2의 인스턴스 역할과 EKS Access Entry로 부여한다. 관리용 EC2에 접속할 수 있는 사용자는 이 인스턴스 역할로 EKS를 관리할 수 있다.

관리용 EC2의 첫 부팅에서 `kubectl`과 Session Manager 기본 사용자(`ssm-user`)의 kubeconfig를 준비한다. SSM으로 접속한 뒤 초기 설정을 기다리고 노드를 확인한다.

```bash
sudo cloud-init status --wait
kubectl get nodes -L topology.kubernetes.io/zone
kubectl get pods -n kube-system
```

기존 관리용 EC2에서 kubeconfig를 수동으로 갱신할 때는 `terraform output -raw kubeconfig_command`로 나온 명령을 EC2에서 실행한다.

두 AZ에 있는 워커 노드의 상태가 `Ready`인지 확인한다. 관리자 PC에서 `terraform output -raw rds_endpoint`를 실행하고, 출력된 `호스트:포트`를 관리용 EC2의 `RDS_ENDPOINT`에 넣는다. 다음 명령으로 Pod에서 PostgreSQL 서버가 연결을 받는지 확인할 수 있다.

```bash
RDS_ENDPOINT='<RDS_ENDPOINT>'
kubectl run postgres-check --image=postgres:17 --restart=Never --rm -i --command -- pg_isready --timeout=5 --host="${RDS_ENDPOINT%:*}" --port="${RDS_ENDPOINT##*:}"
```

## 실습 리소스 정리

RDS 삭제 보호가 기본으로 켜져 있다. 정리하기로 결정했다면 `rds_deletion_protection = false`로 바꿔 적용한 뒤 `terraform plan -destroy`로 대상 리소스를 확인한다. 기본 설정에서는 RDS 삭제 시 최종 스냅샷이 남는다. 같은 이름의 스냅샷이 이미 있으면 `rds_final_snapshot_identifier`에 고유한 이름을 지정한다. 앱 배포 단계에서 ALB를 만들었으면 Ingress를 먼저 삭제하고, ECR에 이미지를 올렸으면 리포지토리 정리 전에 보관 여부를 확인한다.
