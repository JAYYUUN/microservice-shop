# Terraform 모듈 구조와 값 전달

`terraform/`에서 Terraform 명령을 실행하면, Terraform은 `terraform.tfvars`의 값을 읽어 루트의 `variables.tf`에 선언된 변수에 이름을 기준으로 할당한다. 예를 들어 `terraform.tfvars`에 `node_instance_type = "t3.medium"`을 지정하면, 루트의 `main.tf`는 이 값을 `var.node_instance_type`으로 읽고 EKS 모듈의 `instance_type`에 넘긴다.

하위 모듈은 전달받은 값으로 리소스를 만든다. 서브넷 ID나 보안 그룹 ID처럼 생성 후에 알 수 있는 값은 모듈의 `outputs.tf`를 통해 루트로 반환한다. 루트의 `main.tf`는 반환된 값을 다른 모듈이나 리소스의 입력으로 사용한다.

## 루트와 하위 모듈

```text
terraform/
├── main.tf                   # 모듈 연결, EKS Access Entry, ECR
├── moved.tf                  # 보안 그룹과 규칙의 기존 상태 주소 이전
├── variables.tf              # 루트에서 받을 입력값과 기본값
├── terraform.tfvars.example  # 실습 환경의 입력값 예시
├── outputs.tf                # terraform output에 표시할 값
├── providers.tf              # AWS 리전, 프로필, 공통 태그
├── versions.tf               # Terraform과 Provider 버전 범위
└── modules/
    ├── network/              # VPC, AZ별 서브넷과 라우팅, NAT
    ├── eks/                  # EKS, 워커 노드 그룹, IAM
    ├── security/             # 보안 그룹과 접근 규칙
    ├── management/           # SSM 관리용 EC2, IAM, kubectl 설치
    └── rds/                  # RDS 엔진, DB 서브넷 그룹, 암호화와 백업
```

### 루트 main.tf에 resource와 data가 있는 이유

루트도 Terraform 모듈이라 하위 모듈을 호출하면서 리소스를 직접 만들 수 있다. 여기서는 관리용 EC2의 역할 ARN과 EKS 클러스터 이름을 받아 **EKS Access Entry**를 등록하고, 앱용 ECR 저장소를 만든다. `data "aws_partition"`은 EKS 액세스 정책 ARN에 필요한 파티션 값인 `aws` 등을 조회한다.

### 보안 그룹과 접근 규칙

[Security 모듈](../modules/security/)에서 관리용 EC2와 RDS의 보안 그룹을 만들고 접근 규칙을 설정한다. 루트는 Network 모듈의 VPC ID와 EKS가 자동 생성한 클러스터 보안 그룹 ID를 Security 모듈에 넘긴다. Security 모듈이 반환한 그룹 ID는 관리용 EC2와 RDS 모듈에 각각 전달한다.

| 보안 그룹 | 생성 주체 | Security 모듈이 설정하는 규칙 |
| --- | --- | --- |
| EKS 클러스터 | AWS EKS | 관리용 EC2에서 EKS Private API로 오는 TCP 443을 허용한다. |
| 관리용 EC2 | Security 모듈 | SSM 등으로 나가는 HTTPS 통신을 허용한다. |
| RDS | Security 모듈 | EKS 워커에서 RDS의 DB 포트로 오는 연결을 허용한다. |

[moved.tf](../moved.tf)는 기존 Terraform 상태에 있는 보안 그룹과 규칙의 주소를 `module.security`로 이전한다. [Terraform 리소스 주소 이전](https://developer.hashicorp.com/terraform/language/modules/develop/refactoring)

## 입력값이 다른 모듈로 전달되는 과정

루트의 [main.tf](../main.tf)는 **사용자가 정한 설정값**과 **다른 모듈이 만든 리소스 정보**를 모아 하위 모듈에 넘긴다. EKS 모듈의 워커 사양과 App 서브넷이 각각 어디서 오는지 보면 두 흐름을 확인할 수 있다.

| EKS 모듈이 받는 값 | 값이 오는 경로 |
| --- | --- |
| 워커 노드 사양 `instance_type` | `terraform.tfvars`의 `node_instance_type` → 루트 `variables.tf`에 선언된 변수 → 루트 `main.tf`의 `var.node_instance_type` |
| 워커가 들어갈 서브넷 `app_subnet_ids` | Network 모듈이 생성한 App 서브넷 → Network 모듈의 `outputs.tf` → 루트 `main.tf`의 `module.network.app_subnet_ids` |

두 값은 루트 `main.tf`의 `module "eks"` 블록에서 만난다. 앞의 `app_subnet_ids`와 `instance_type`은 [EKS 모듈의 variables.tf](../modules/eks/variables.tf)에 선언된 입력 이름이고, 등호 뒤는 루트에서 전달하는 값이다.

```hcl
module "eks" {
  source = "./modules/eks"

  name               = var.name
  kubernetes_version = var.kubernetes_version
  app_subnet_ids     = module.network.app_subnet_ids
  settings           = var.eks_settings
  instance_type      = var.node_instance_type
  node_group         = var.node_group
}
```

[EKS 모듈의 main.tf](../modules/eks/main.tf)는 `var.app_subnet_ids`를 AZ 이름과 서브넷 ID의 쌍으로 읽어 AZ별 App 서브넷에 노드 그룹을 하나씩 만든다. 워커 사양은 `node_group.instance_types`에 지정한 목록을 사용하고, 목록을 생략하면 `instance_type`으로 전달받은 유형을 사용한다.

### 모듈이 만든 값은 어디에 다시 쓰나

루트는 각 모듈의 출력값을 관리용 EC2, RDS, 접근 권한 설정에도 사용한다. 예를 들어 [RDS 모듈](../modules/rds/)에는 Network 모듈에서 받은 DB 서브넷 ID 두 개와 Security 모듈의 RDS 보안 그룹 ID를 함께 넘긴다. RDS 모듈은 두 서브넷을 DB 서브넷 그룹에 묶고, 해당 보안 그룹을 PostgreSQL 인스턴스에 연결한다.

관리용 EC2의 부팅 이미지는 루트 `main.tf`가 정한다. `terraform.tfvars`의 `management_settings.ami_id`를 지정했으면 그 값을 쓰고, 생략했으면 EC2 이미지 목록에서 현재 리전의 AWS 공식 Amazon Linux 2023 Standard x86_64 AMI를 고른다. 루트는 선택된 ID를 `management` 모듈에 넘긴다.

| 값을 만드는 곳 | 루트가 가져오는 값 | 어디에 쓰는가 |
| --- | --- | --- |
| `network` | `vpc_id`, AZ별 `app_subnet_ids` | Security 모듈이 같은 VPC에 보안 그룹을 만들고, 관리용 EC2는 `management_az`로 선택한 App 서브넷에 배치한다. |
| `network` | AZ별 `db_subnet_ids` | `values()`로 서브넷 ID만 꺼내 RDS 모듈에 목록으로 넘긴다. |
| `eks` | `cluster_arn` | 관리용 EC2의 `eks:DescribeCluster` 권한을 이 클러스터로 제한한다. |
| `eks`, `management` | 클러스터 이름, 관리용 EC2 역할 ARN | EKS Access Entry에 역할을 등록하고 클러스터 관리 권한을 부여한다. |
| `eks` | EKS 클러스터 보안 그룹 ID | Security 모듈이 EKS Private API 접근 규칙과 RDS에 연결할 EKS 워커의 출발지 보안 그룹을 지정한다. |
| `security` | 관리용 EC2와 RDS의 보안 그룹 ID | 루트가 각 보안 그룹 ID를 관리용 EC2와 RDS 모듈에 전달한다. |

## 출력값을 꺼내 쓰는 방법

하위 모듈의 `outputs.tf`는 루트가 다른 모듈을 연결할 때 사용할 값을 반환한다. 루트의 [outputs.tf](../outputs.tf)는 사용자에게 필요한 값을 골라 `terraform output`에 노출한다.

```powershell
terraform output -raw management_session_command
terraform output -raw kubeconfig_command
terraform output -raw rds_endpoint
terraform output -raw ecr_repository_url
```
