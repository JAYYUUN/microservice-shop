# Microservice Shop

상품 조회부터 주문과 알림까지 이어지는 쇼핑몰 프로젝트다. 프런트엔드와 Spring Boot 서비스는 EKS에 배포하고, 서비스별 데이터는 RDS PostgreSQL에 저장한다. 주문 확정 이벤트는 Kafka로 전달한다.

## 디렉터리 구성

| 디렉터리 | 역할 |
| --- | --- |
| [`app/`](app/microservice-shop/README.md) | 인증(`auth`), 재고(`inventory`), 알림(`notification`), 주문(`order`), 상품(`product`) 서비스의 소스와 화면과 고객 세션을 제공하는 Spring Boot 게이트웨이(`shop-ui`)가 있다. 서비스 이미지는 GitHub Actions로 빌드해 EKS에 배포한다. |
| [`terraform/`](terraform/README.md) | VPC, EKS와 워커 노드, RDS PostgreSQL, ECR, SSM 관리용 EC2를 만든다. Kafka의 EBS 볼륨을 생성할 CSI 드라이버와 CI·DB 초기화에 필요한 IAM 권한도 여기서 구성한다. |
| [`manifests/`](manifests/README.md) | EKS에 적용할 서비스별 Deployment와 Service를 보관한다. Kafka, JWT 키 생성, PostgreSQL DB 초기화 설정도 여기 있으며, `manifests/app/kustomization.yaml`이 배포할 파일을 모은다. |
| [`.github/workflows/`](.github/workflows/README.md) | GitHub Actions가 변경된 서비스나 프런트엔드의 이미지를 빌드해 `main`에서 ECR에 올린다. 새 이미지의 digest를 해당 Deployment에 기록하고 커밋한다. |
| [`cicd/`](cicd/README.md) | Argo CD의 Application 설정과 CI/CD 환경 준비 절차를 담는다. Application은 GitHub `main`의 `manifests/app/`을 읽어 EKS의 `eks-devops` 네임스페이스에 반영한다. |

## 배포 흐름

1. `terraform/`에서 AWS 인프라를 만들고 첫 배포에 필요한 설정을 준비한다.
2. `app/`의 변경을 `main`에 반영하면 GitHub Actions가 새 이미지를 ECR에 올리고 `manifests/`에 이미지 digest를 기록한다.
3. Argo CD가 Git 변경을 감지해 EKS에 동기화한다. 첫 배포에서는 [DB 초기화](manifests/app/db/README.md)와 JWT 키 생성 등의 작업을 정해진 순서대로 실행한다.
