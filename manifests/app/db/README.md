# PostgreSQL 초기화

첫 앱 배포 전에 `shop-db-init` Job이 RDS PostgreSQL 한 대에 서비스별 데이터베이스와 계정을 준비한다. 각 서비스는 자기 Secret으로 접속하고, 앱이 시작되면 `schema.sql`로 테이블을 만든다.

## 1. Terraform 출력으로 RDS 접속 정보 전달

[Terraform](../../../terraform/db-bootstrap.tf)은 RDS 호스트, 포트, 초기 DB 이름과 관리자 Secret ARN을 `db_bootstrap_config`로 출력한다. 첫 Argo CD 동기화 전에 이 YAML을 `eks-devops` 네임스페이스에 적용하면 Job이 `shop-db-bootstrap` ConfigMap에서 접속 정보를 읽을 수 있다. 관리자 비밀번호는 AWS Secrets Manager에 저장돼 있다. [ConfigMap 적용 절차](../../README.md#postgresql-초기화)

## 2. Argo CD가 빈 Secret과 Job 권한 준비

Argo CD는 `sync-wave: -2`에 [서비스별 Secret](secrets.yaml)과 Job의 서비스 계정·권한을 먼저 적용한다. 예를 들어 `order-service-config`에는 이름만 선언되어 있고, 실제 값은 다음 단계에서 채워진다.

## 3. Job이 접속 정보를 채우고 DB 준비

`sync-wave: -1`에 [Job](job.yaml)이 실행된다. Job 안에서는 아래 순서대로 진행한다.

1. `read-rds-admin`이 Pod Identity로 AWS Secrets Manager에서 RDS 관리자 계정과 비밀번호를 가져온다.
2. [prepare.py](prepare.py)가 각 서비스 Secret에 `DB_URL`, `DB_USER`, `DB_PASSWORD`를 채운다. 예를 들어 주문 서비스의 URL은 RDS 호스트와 포트 뒤에 `/eks_shop_order`를 붙인다. 주문·재고·상품에는 같은 `ORDER_INTERNAL_TOKEN`도 넣는다.
3. [init.sh](init.sh)가 관리자 계정으로 RDS에 접속해 서비스별 DB와 계정을 만들고, 각 서비스 계정으로 자기 DB에 `SELECT 1`을 실행해 접속을 확인한다.

## 4. Job이 완료되면 앱 배포

다섯 계정의 DB 접속이 모두 확인되면 Job이 `Complete`가 되고, Argo CD는 `sync-wave: 0` 이후의 앱을 적용한다. Job이 실패하면 앱 배포로 넘어가지 않는다. 완료된 Job은 그대로 남아 이후 앱 이미지가 바뀌어도 초기화가 반복되지 않는다.

~~~bash
kubectl -n eks-devops get job shop-db-init
kubectl -n eks-devops logs job/shop-db-init -c create-databases
~~~
