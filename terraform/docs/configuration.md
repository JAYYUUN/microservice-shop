# AWS EKS DevOps Terraform 설정 가이드

환경별 설정은 `terraform/terraform.tfvars`에 적는다. 저장소에서는 [terraform.tfvars.example](../terraform.tfvars.example)을 제공한다. [variables.tf](../variables.tf)에서 입력값의 기본값과 허용 형식을 확인할 수 있다.

## 자주 바꾸는 설정

| 변수 | 기본값 | 변경할 때 확인할 내용 |
| --- | --- | --- |
| `name` | `eks-devops` | EKS 클러스터 이름과 AWS 리소스 이름에 사용한다. |
| `aws_region` | `ap-northeast-2` | 리전을 바꿀 때 `subnets`의 AZ 이름도 바꾼다. |
| `aws_profile` | `null` | 프로필을 지정하면 AWS Provider가 해당 프로필을 사용한다. 기본값은 AWS의 기본 자격 증명 체인을 사용한다. |
| `vpc_cidr`, `subnets` | `10.40.0.0/16`, 서울 A·C | AZ 두 개에 Public·App·DB 서브넷을 지정한다. CIDR은 VPC 안에서 서로 겹치지 않게 잡는다. |
| `tags` | `{}` | 리소스 공통 태그를 추가한다. `Project`와 `ManagedBy`는 Terraform에서 지정한다. |
| `nat_mode` | `single` | `per_az`로 바꾸면 같은 AZ의 NAT를 사용한다. |
| `nat_primary_az`, `management_az` | `null` | 단일 NAT와 관리용 EC2의 AZ를 각각 지정한다. `null`이면 이름순 첫 번째 AZ를 사용한다. |
| `kubernetes_version` | `1.35` | EKS control plane과 워커의 마이너 버전, 관리용 EC2에 설치할 `kubectl`의 마이너 버전에 사용한다. |
| `eks_settings` | API·감사·인증 로그, 14일, `STANDARD` | control plane 로그 종류와 보관 기간, EKS 버전 지원 정책을 설정한다. |
| `node_instance_type` | `t3.medium` | `node_group.instance_types`를 비워 둘 때 사용할 워커 유형이다. |
| `node_group` | AL2023 x86_64, On-Demand, 20GiB, 최소·희망·최대 1/1/2 | AZ별 워커 대수와 업데이트 중 중단 허용 대수를 지정한다. 여러 인스턴스 유형을 사용할 때는 선택한 AMI 아키텍처와 맞춘다. |
| `management_instance_type` | `t3.micro` | 인스턴스 유형에 맞는 AMI 아키텍처를 선택한다. `t3.micro`는 x86_64다. |
| `management_settings` | 현재 리전의 최신 AWS 공식 AL2023 Standard x86_64, AMI 기본 루트 볼륨 크기와 gp3 | `ami_id`를 지정하면 해당 이미지를 사용한다. 기본 AMI가 새 버전으로 바뀌면 다음 플랜에서 관리용 EC2 교체가 잡힐 수 있다. |
| `rds_instance_class` | `db.t4g.micro` | 대상 리전에서 원하는 배포 방식과 함께 사용할 수 있는 사양을 선택한다. |
| `rds_engine` | `postgres` | 엔진을 변경하면 DB 인스턴스가 교체된다. |
| `rds_multi_az` | `true` | 다른 AZ에 장애 전환용 Standby를 둔다. |
| `rds_deletion_protection` | `false` | `true`로 설정하면 RDS 인스턴스 삭제를 차단한다. |
| `rds_final_snapshot_identifier` | `null` | 최종 스냅샷을 사용하도록 설정하면 PostgreSQL은 `<name>-postgresql-final`을 기본 이름으로 쓴다. |
| `rds_settings` | PostgreSQL 17, 20GiB, TCP 5432, 백업 7일, 최종 스냅샷 생략 | 엔진 버전, 스토리지 자동 확장 상한, DB·관리자 이름, 포트, 백업·점검 시간, 업데이트 및 최종 스냅샷 정책을 지정한다. |
| `ecr_settings` | `<name>/sample-app`, `IMMUTABLE`, 푸시 시 스캔 | 저장소 이름, 태그 정책과 스캔을 설정한다. `force_delete = true`는 저장소 삭제 시 이미지를 함께 지운다. |

선택 항목은 생략하면 기본값이 적용된다. 예를 들어 `node_group = { min_size = 2, desired_size = 2, max_size = 4 }`로 두 AZ의 기본 워커를 각각 두 대로 늘릴 수 있다. RDS 포트를 바꾸면 보안 그룹 규칙과 `rds_endpoint` 출력에도 같은 포트가 반영된다.

RDS의 백업·점검 시간은 UTC로 입력한다. `apply_immediately`를 켜면 변경에 따라 서비스가 일시 중단될 수 있다. [Terraform AWS Provider의 RDS 설정](https://registry.terraform.io/providers/hashicorp/aws/latest/docs/resources/db_instance)

## AZ마다 NAT Gateway를 두는 구성

`terraform.tfvars`에서 아래 값을 변경한 뒤 `terraform plan`으로 NAT 변경을 확인한다. PostgreSQL Multi-AZ와 각 AZ의 기본 워커 한 대는 그대로 사용한다.

```hcl
nat_mode = "per_az"
```

## 수정 위치 찾기

| 바꾸고 싶은 항목 | 수정할 파일 |
| --- | --- |
| AZ, VPC 대역, 인스턴스 유형, NAT 수, RDS Multi-AZ | `terraform/terraform.tfvars` |
| AZ별 워커 수와 증설 범위 | `terraform.tfvars`의 `node_group` |
| RDS 엔진 버전, 초기 스토리지, 백업 보관 기간 | `terraform.tfvars`의 `rds_settings` |
| 관리용 EC2의 kubectl 설치 방식 | [bootstrap.sh.tftpl](../modules/management/bootstrap.sh.tftpl) |
| 관리용 EC2에서 EKS API로 가는 네트워크 접근, PostgreSQL에 접속할 보안 그룹 | [Security 모듈 main.tf](../modules/security/main.tf) |

실행 순서와 적용 후 확인 명령은 [프로젝트 README](../../README.md#계획-및-적용)에 있다.
