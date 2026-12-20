# AWS EKS DevOps 아키텍처

![두 가용 영역에 배치한 AWS EKS DevOps 인프라](./architecture.png)

## 두 가용 영역에 배치하는 리소스

| 계층 | AZ A · ap-northeast-2a | AZ C · ap-northeast-2c |
| --- | --- | --- |
| Public | NAT Gateway | AZ별 NAT 옵션을 켜면 두 번째 NAT Gateway |
| Private App | EKS 워커 1대, SSM 관리용 EC2 1대 | EKS 워커 1대 |
| 격리 DB | RDS PostgreSQL Primary의 예시 위치 | Multi-AZ Standby의 예시 위치 |

EKS control plane은 AWS가 관리한다. Terraform에는 두 App 서브넷을 클러스터의 VPC 설정으로 전달하고, Kubernetes API는 Private 엔드포인트로 제공한다. 각 App 서브넷에는 관리형 노드 그룹 하나를 연결한다. [EKS API 엔드포인트](https://docs.aws.amazon.com/eks/latest/userguide/cluster-endpoint.html)

## 관리자 접근

```text
관리자 PC → SSM Session Manager → 관리용 EC2 → EKS Private API
                                                  TCP 443
```

1. **관리자 PC에서 세션 시작.** 로컬 AWS 자격 증명으로 대상 EC2의 SSM 세션을 연다. EC2의 SSM 에이전트는 NAT를 통해 AWS와 HTTPS로 통신한다. 관리용 EC2는 공인 IP와 인바운드 규칙 없이 동작한다.
2. **EC2 부팅 시 kubeconfig 준비.** 부팅 스크립트가 EKS와 같은 마이너 버전의 `kubectl`을 설치하고, `eks:DescribeCluster` 권한을 사용해 `ssm-user`에 필요한 kubeconfig를 준비한다. [EKS kubeconfig 설정](https://docs.aws.amazon.com/eks/latest/userguide/create-kubeconfig.html)
3. **EC2에서 Kubernetes 관리.** EKS 클러스터 보안 그룹은 관리용 EC2 보안 그룹에서 오는 TCP 443을 허용한다. EKS Access Entry와 액세스 정책은 관리용 EC2 역할에 클러스터 관리 권한을 부여한다.

## 서비스 사용자 접근

```text
서비스 사용자 → 공개 ALB → shop-ui(Nginx) → 백엔드 API Pod → RDS PostgreSQL
```

Terraform은 Public 서브넷에 로드밸런서 탐색 태그를 붙이고, 관리용 EC2에서 AWS Load Balancer Controller를 Helm으로 설치한다. 앱 배포 단계에서 Argo CD가 `shop-ui` Ingress를 적용하면 컨트롤러가 두 Public 서브넷에 공개 ALB를 만든다. ALB는 Private 서브넷의 `shop-ui` Pod로 요청을 전달한다. [AWS ALB Ingress](https://docs.aws.amazon.com/eks/latest/userguide/alb-ingress.html)

각 AZ의 Pod는 같은 RDS 엔드포인트를 사용한다. RDS 보안 그룹은 EKS 워커에 연결된 클러스터 보안 그룹에서 들어오는 PostgreSQL 연결을 허용한다. RDS의 수신 포트와 보안 그룹의 허용 포트는 `rds_settings.port`로 설정한다. 생략하면 엔진의 기본 포트를 사용한다. DB 서브넷에는 인터넷 기본 경로가 없고, RDS는 관리자 비밀번호를 Secrets Manager에서 관리한다.

## NAT와 DB 장애 전환

- 기본 구성에서는 AZ A의 NAT Gateway 한 대를 두 AZ가 공유한다. AZ별 NAT를 켜면 App 서브넷이 같은 AZ의 NAT를 사용한다.
- RDS Multi-AZ를 켜면 Standby가 다른 AZ에 배치된다. 장애 전환이 일어나면 애플리케이션은 같은 RDS 엔드포인트로 다시 연결한다. [RDS Multi-AZ 장애 전환](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZ.Failover.html)

변경할 변수와 기본값은 [Terraform 설정 가이드](./configuration.md)에 정리했다.
