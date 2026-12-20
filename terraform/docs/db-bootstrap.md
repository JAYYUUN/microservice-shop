# Terraform에서 앱의 DB 연결까지

이 프로젝트는 RDS PostgreSQL 인스턴스 하나에 서비스별 데이터베이스를 둔다. Terraform이 RDS와 초기화에 필요한 접속 정보를 준비하고, Argo CD가 실행하는 Job이 다섯 서비스의 DB와 계정을 만든다. 각 앱은 자기 Kubernetes Secret을 읽어 연결한다.

## 1. Terraform이 RDS 접속 정보를 EKS에 전달

Terraform은 RDS를 만들 때 초기 DB `shop`을 생성한다. RDS 관리자 계정과 비밀번호는 AWS Secrets Manager에 저장된다. [db-bootstrap.tf](../db-bootstrap.tf)는 RDS 호스트·포트, 초기 DB 이름, 관리자 Secret ARN을 `shop-db-bootstrap` ConfigMap으로 구성한다.

`terraform apply`가 끝나기 전에 관리용 EC2가 SSM 명령을 받아 이 ConfigMap을 `eks-devops`에 적용한다. 나중에 Job은 여기서 **어디에 접속할지**와 **어느 관리자 Secret을 읽을지** 확인할 수 있다.

## 2. Argo CD가 서비스별 Secret과 Job을 순서대로 적용

Argo CD는 `sync-wave: -2`에 [`auth-service-config` 등 서비스별 Secret](../../manifests/app/db/secrets.yaml)과 Job의 실행 권한을 준비한다. 이어서 `sync-wave: -1`에 [`shop-db-init` Job](../../manifests/app/db/job.yaml)을 실행한다. Job은 ConfigMap에서 읽은 ARN으로 Secrets Manager를 조회하고, 가져온 관리자 계정으로 RDS에 접속할 준비를 한다.

## 3. Job이 DB와 접속 계정을 준비하고 실제 접속을 확인

1. [prepare.py](../../manifests/app/db/prepare.py)가 서비스별 DB 이름과 계정을 정하고, DB 주소와 비밀번호를 각 Secret에 저장한다. 먼저 저장해 두면 초기화 도중 실패해도 재실행할 때 같은 비밀번호를 사용한다.
2. [init.sh](../../manifests/app/db/init.sh)가 관리자 권한으로 DB와 계정을 만들고, 각 서비스 계정으로 해당 DB에 접속해 `SELECT 1`을 실행한다. 다섯 서비스 모두 접속할 수 있어야 Job이 완료된다.

예를 들어 주문 서비스의 `order-service-config`에는 아래 값이 들어간다.

| 키 | 값 |
| --- | --- |
| `DB_URL` | `jdbc:postgresql://<RDS 호스트>:5432/eks_shop_order?sslmode=require` |
| `DB_USER` | `eks_shop_order` |
| `DB_PASSWORD` | 주문 서비스 계정에 설정한 비밀번호 |

## 4. 앱이 자기 Secret을 읽어 DB에 접속

Job이 완료되면 Argo CD가 다음 wave의 리소스를 적용한다. [주문 Deployment](../../manifests/app/order/deployment.yaml)는 `order-service-config`를 참조해 Pod의 환경 변수에 DB 접속 정보를 넣는다. Spring Boot가 이 값으로 주문 DB에 연결하고, `schema.sql`을 실행해 주문 테이블을 준비한다.

완료된 Job은 클러스터에 남는다. 이후 앱 이미지를 바꿔 배포해도 기존 DB와 Secret을 계속 사용한다.
