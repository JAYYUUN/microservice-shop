# EKS 프로젝트의 Terraform 상태

`terraform.tfstate`는 **Terraform 코드의 리소스 주소와 실제 AWS 리소스 ID를 연결해 기록하는 상태 파일**이다. 예를 들어 `module.eks.aws_eks_cluster.this`가 AWS의 어느 EKS 클러스터를 가리키는지 기록한다. 이 프로젝트는 로컬 백엔드를 사용하므로 상태 파일을 `terraform/terraform.tfstate`에 저장한다. [Terraform 상태](https://developer.hashicorp.com/terraform/language/state)

## 파일과 역할

| 파일 | 역할 |
| --- | --- |
| `terraform.tfvars` | 현재 환경에 적용할 리전, NAT 방식, 노드 사양 등의 입력값 |
| `terraform.tfstate` | Terraform이 관리하는 리소스의 주소, 실제 ID, 속성, 출력값 |
| `terraform.tfstate.backup` | 로컬 상태 갱신 전의 상태 사본 |
| `tfplan` | `terraform plan -out=tfplan`으로 저장한 실행 계획 |
| `.terraform.lock.hcl` | Terraform Provider 버전과 체크섬을 고정하는 파일 |

## 배포 전후 확인

배포에 사용한 `terraform/` 디렉터리에서 실행한다.

```powershell
terraform plan -out=tfplan
terraform show tfplan
```

`plan`은 상태와 AWS 리소스의 최신 정보를 바탕으로 코드에 맞추기 위한 변경을 계산한다. `apply`를 실행하면 적용 결과가 상태에 기록된다. [Terraform 상태의 역할](https://developer.hashicorp.com/terraform/language/state/purpose)

적용 후 아래 명령으로 관리 대상과 리소스별 상태를 조회할 수 있다. [Terraform 상태 조회](https://developer.hashicorp.com/terraform/cli/state/inspect)

```powershell
terraform state list
terraform state show module.eks.aws_eks_cluster.this
terraform state show module.management.aws_instance.this
terraform state show module.rds.aws_db_instance.this
```

Terraform이 직접 관리하는 대상에는 EKS, 관리용 EC2, RDS, ECR이 포함된다. 이후 Ingress를 통해 컨트롤러가 생성하는 ALB와 Kubernetes Pod는 각 컨트롤러와 Kubernetes에서 조회한다.

## 보관과 정리

- 저장소의 `.gitignore`는 실제 `.tfvars`, 상태와 백업, 저장된 플랜을 Git에서 제외한다. 상태와 플랜은 인프라 속성과 민감한 값을 포함할 수 있으므로 접근을 제한해 보관한다. `.terraform.lock.hcl`은 Git으로 관리한다. [Terraform의 민감 데이터](https://developer.hashicorp.com/terraform/language/manage-sensitive-data)
- AWS 리소스가 살아 있는 상태에서 상태 파일을 잃었다면, 다시 적용하기 전에 사용한 상태의 백업을 복구하거나 실제 리소스를 올바른 주소로 가져온다. [Terraform 상태의 역할](https://developer.hashicorp.com/terraform/language/state/purpose)
- 실습을 정리할 때는 [README의 삭제 절차](../../README.md#실습-리소스-정리)에 따라 RDS 삭제 보호, 최종 스냅샷, ECR 이미지 및 ALB를 확인한다.
