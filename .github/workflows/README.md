# GitHub Actions CI

[eks-app-ci.yml](./eks-app-ci.yml)은 소스가 바뀐 서비스의 Docker 이미지를 빌드한다. `main`에서는 이미지를 ECR에 올리고, Argo CD가 배포할 이미지 주소를 Git에 기록한다.

## 1. 변경된 서비스 선택

Git에서 이전 커밋과 이번 커밋을 비교해 바뀐 파일이 어느 서비스 폴더에 있는지 확인한다. 예를 들어 `services/order/`만 바뀌면 주문 서비스의 빌드 작업 하나만 실행한다. 워크플로 파일 자체가 바뀌거나 `Run workflow`로 수동 실행하면 백엔드 다섯 서비스와 공개 화면, 관리자 게이트웨이 및 관리 기능 세 가지를 모두 선택한다. `services/shop-ui/`가 바뀌면 공개 쇼핑몰 이미지를 빌드한다. `admin-services/products/`, `accounts/`, `orders/`가 바뀌면 해당 관리자 이미지가 각각 빌드되고, `shared/`가 바뀌면 세 관리자 기능 이미지가 다시 빌드된다.

## 2. Docker 이미지 빌드와 ECR 업로드

선택된 서비스마다 해당 폴더의 `Dockerfile`로 이미지를 빌드한다. PR에서는 빌드 결과를 확인하고, `main`에서는 GitHub OIDC로 AWS 임시 자격 증명을 받아 ECR에 올린다. 백엔드와 UI가 ECR 저장소 하나를 공유하므로 `order-<커밋 SHA>`처럼 태그에 서비스명과 커밋을 함께 넣어 구분한다.

## 3. 배포할 이미지 주소를 Git에 기록

선택된 이미지가 모두 ECR에 올라가면, Actions는 각 이미지의 digest를 해당 서비스의 `deployment.yaml`에 적고 `main`에 커밋한다. 주문 서비스만 빌드했다면 `manifests/app/order/deployment.yaml`의 `image`만 바뀐다. digest를 기록하면 EKS가 이번에 올린 이미지를 정확히 내려받을 수 있다. 공개 화면과 관리자 서비스는 각자의 첫 이미지 digest를 기록할 때 복제본 수를 1로 바꿔 실행한다.

## 4. Argo CD가 EKS에 반영

Argo CD가 `main`의 매니페스트 변경을 감지해 EKS에 적용한다. Deployment가 새 이미지 주소를 받으면 Kubernetes가 해당 이미지로 Pod를 갱신한다.

AWS 역할과 Actions 변수 설정 방법은 [CI/CD 환경 준비 문서](../../cicd/README.md)를 참고한다.
