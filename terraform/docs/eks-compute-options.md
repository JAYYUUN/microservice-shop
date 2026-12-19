# EKS 컴퓨팅 옵션 비교

AWS 리전의 Amazon EKS에서는 AWS가 Kubernetes **control plane**을 운영한다. 아래 옵션은 **data plane에서 Pod를 어디에 실행하고, 워커 운영을 누가 맡는지**를 결정한다. 하나의 EKS 클러스터에서 여러 컴퓨팅 옵션을 함께 사용할 수 있다. [AWS EKS 배포 옵션](https://docs.aws.amazon.com/eks/latest/userguide/eks-deployment-options.html) · [AWS EKS 컴퓨팅 옵션](https://docs.aws.amazon.com/eks/latest/userguide/eks-compute.html)

## 1. Pod를 실행하는 네 가지 방식

### Pod는 어디에서 실행되나?

| 옵션 | Pod가 배치되는 방식 | 커스텀할 수 있는 항목 | 제약과 설정 범위 |
| --- | --- | --- | --- |
| **AWS Fargate** | Pod의 **네임스페이스와 라벨**이 Fargate Profile에 맞으면 AWS가 그 Pod 전용 실행 환경을 준비한다. | Profile의 대상 네임스페이스·라벨, **Private Subnet**, Pod 실행 역할, 매니페스트의 **CPU·메모리 요청량**. | **EC2 유형과 AMI 선택, 호스트 설정**은 AWS가 맡는다. DaemonSet, GPU, EBS 볼륨 마운트는 지원 범위에서 제외된다. [Fargate Profile](https://docs.aws.amazon.com/eks/latest/userguide/fargate-profile.html) · [Fargate 지원 범위](https://docs.aws.amazon.com/eks/latest/userguide/fargate.html) |
| **EKS Auto Mode** | 자원이 충분하고 Pod의 배치 조건에 맞는 EC2 워커에 배치한다. 적합한 워커가 부족하면 Auto Mode가 조건에 맞는 EC2를 추가한다. | `NodePool`의 **인스턴스 계열·아키텍처·On-Demand/Spot** 조건과 `NodeClass`의 **서브넷·보안 그룹**. | 워커 이미지는 **AWS 제공 Bottlerocket AMI**로 제한된다. 커스텀 AMI와 워커에 대한 직접 SSH·SSM 접속은 지원 범위에서 제외된다. [Auto Mode 설정](https://docs.aws.amazon.com/eks/latest/userguide/settings-auto.html) · [AMI 선택 범위](https://docs.aws.amazon.com/eks/latest/best-practices/automode.html) · [워커 접속 범위](https://docs.aws.amazon.com/eks/latest/userguide/auto-security.html) |
| **Managed Node Group** | EKS가 노드 그룹 설정에 따라 EC2를 생성·등록한다. Kubernetes 스케줄러가 등록된 워커 중 자원과 배치 조건이 맞는 곳을 고른다. | **인스턴스 유형, 최소·희망·최대 대수, 서브넷, 노드 IAM 역할**. Launch Template으로 **커스텀 AMI·디스크·부팅 설정**도 지정할 수 있다. | **서브넷·노드 IAM 역할은 노드 그룹 설정에서 지정**한다. Launch Template에 서브넷이나 IAM 인스턴스 프로파일을 넣는 방식은 지원 범위에서 제외된다. [Managed Node Groups](https://docs.aws.amazon.com/eks/latest/userguide/managed-node-groups.html) · [Launch Template 설정 범위](https://docs.aws.amazon.com/eks/latest/userguide/launch-templates.html) |
| **Self-managed nodes** | 팀이 직접 생성한 EC2를 클러스터에 등록한다. 워커가 `Ready`가 되면 Kubernetes 스케줄러가 조건에 맞는 Pod를 배치한다. | 워커의 **AMI·OS 패치·부팅 스크립트·보안 그룹**, Auto Scaling Group 구성과 **노드 교체·증설 방식**을 직접 정한다. | 직접 커스텀하는 범위는 **워커 EC2와 그 운영 방식**이다. EKS의 Kubernetes control plane은 AWS가 관리한다. [Self-managed nodes](https://docs.aws.amazon.com/eks/latest/userguide/worker.html) · [EKS 배포 옵션](https://docs.aws.amazon.com/eks/latest/userguide/eks-deployment-options.html) |

예를 들어 API Pod를 3개에서 10개로 늘리면, **Fargate**는 추가 Pod가 프로필에 맞을 때 각각의 실행 환경을 제공한다. **Auto Mode**에서는 기존 EC2에 자리가 있으면 그곳에 배치하고, 수용할 공간이 부족하면 조건에 맞는 워커를 추가한다. [AWS Fargate](https://docs.aws.amazon.com/eks/latest/userguide/fargate.html) · [AWS Auto Mode 운영 가이드](https://docs.aws.amazon.com/eks/latest/best-practices/automode.html)

### 워커 운영은 누가 맡나?

운영팀이 워커를 직접 관리하는 부담이 적은 순서다. **Pod 수를 조절하는 일**과 **Pod가 실행될 컴퓨팅 용량을 준비하는 일**을 구분하면 책임 범위가 더 잘 보인다.

#### 증설과 축소

| 옵션 | AWS가 하는 일 | 운영팀이 하는 일 |
| --- | --- | --- |
| **1. Fargate** | Fargate Profile에 맞는 Pod가 생성되면 실행 환경을 준비하고, Pod가 종료되면 해당 용량을 회수한다. | Deployment의 복제본 수나 HPA 조건을 정한다. Pod마다 CPU·메모리 요청을 정하고, 대상 네임스페이스와 라벨을 Profile에 연결한다. [AWS Fargate](https://docs.aws.amazon.com/eks/latest/userguide/fargate.html) · [Fargate Profile](https://docs.aws.amazon.com/eks/latest/userguide/fargate-profile.html) |
| **2. EKS Auto Mode** | 기존 워커에 배치할 수 없는 Pod가 있으면 조건에 맞는 EC2를 추가한다. 사용률이 낮거나 비어 있는 노드는 정책에 따라 정리한다. | `NodePool`의 허용 인스턴스 유형, 용량 상한과 노드 축소 정책을 정한다. Pod의 CPU·메모리 요청과 배치 조건도 관리한다. [AWS Auto Mode 운영 가이드](https://docs.aws.amazon.com/eks/latest/best-practices/automode.html) |
| **3. Managed Node Group** | EKS가 관리하는 Auto Scaling Group이 정해진 희망 대수에 맞춰 EC2를 만들고, 새 워커를 클러스터에 등록한다. | 최소·희망·최대 대수를 지정한다. Pod 수요에 맞춰 자동으로 증설·축소하려면 Cluster Autoscaler 등을 설치하고 관리한다. [AWS Managed Node Groups](https://docs.aws.amazon.com/eks/latest/userguide/managed-node-groups.html) |
| **4. Self-managed nodes** | EKS control plane과 EC2 기반 인프라를 제공한다. 팀이 구성한 Auto Scaling Group을 사용하는 경우 EC2 Auto Scaling이 설정된 정책을 실행한다. | EC2 배치, 부팅 설정과 클러스터 등록을 구성한다. 노드를 언제 추가하거나 줄일지, 축소할 때 Pod를 어떻게 옮길지도 자동화하거나 직접 처리한다. [AWS Self-managed nodes](https://docs.aws.amazon.com/eks/latest/userguide/worker.html) |

#### 패치와 장애 대응

| 옵션 | AWS가 하는 일 | 운영팀이 하는 일 |
| --- | --- | --- |
| **1. Fargate** | 실행 환경의 OS를 주기적으로 패치한다. 패치 과정에서 실행 중인 Pod를 종료하는 경우도 있다. | 복제본 수와 PodDisruptionBudget(PDB)을 설정해 계획된 Pod 교체가 서비스에 미치는 영향을 줄인다. 패치 이벤트와 Pod 상태를 확인한다. [AWS Fargate OS 패치](https://docs.aws.amazon.com/eks/latest/userguide/fargate-pod-patching.html) |
| **2. EKS Auto Mode** | 관리형 EC2에 OS·보안 패치를 적용하고 노드를 자동으로 교체한다. | 복제본과 PDB를 설정해 노드 교체 중에도 앱이 요청을 처리할 수 있게 한다. 직접 만든 `NodePool`의 disruption budget으로 AMI 변경이나 용량 정리에 따른 동시 교체 범위를 제한할 수 있다. [AWS Auto Mode 보안](https://docs.aws.amazon.com/eks/latest/userguide/auto-security.html) · [AWS Auto Mode 교체 정책](https://docs.aws.amazon.com/eks/latest/userguide/auto-upgrade.html) |
| **3. Managed Node Group** | EKS 최적화 AMI의 패치 버전을 제공한다. 운영팀이 업데이트를 시작하면 노드를 순차적으로 교체하면서 Pod를 옮긴다. 자동 노드 복구를 켜면 지원되는 노드 상태 이상에 대해 복구를 시도한다. | 업데이트 시점과 배포할 AMI 버전을 정한다. 커스텀 AMI를 쓰면 패치 이미지의 빌드와 배포도 맡는다. [AWS Managed Node Groups](https://docs.aws.amazon.com/eks/latest/userguide/managed-node-groups.html) · [AWS 노드 그룹 업데이트](https://docs.aws.amazon.com/eks/latest/userguide/update-managed-node-group.html) |
| **4. Self-managed nodes** | EKS control plane을 운영하고, 사용할 수 있는 EKS 최적화 AMI를 제공한다. | 워커 장애 감지와 교체 절차를 구성한다. 새 AMI로 워커를 띄워 등록하고, 기존 워커에서 Pod를 옮긴 뒤 종료하는 절차도 관리한다. [AWS Self-managed nodes](https://docs.aws.amazon.com/eks/latest/userguide/worker.html) · [EKS 안정성 가이드](https://docs.aws.amazon.com/eks/latest/best-practices/reliability.html) |

### 어떤 환경에 어떤 옵션이 맞나?

- **Fargate** — 워커 서버를 운영할 필요 없이 Pod를 실행하고 싶을 때.
- **EKS Auto Mode** — EC2 워커를 쓰면서 증설·패치·교체까지 AWS에 맡기고 싶을 때.
- **Managed Node Group** — 워커 사양·대수·업데이트 시점을 직접 정하고, 생성과 교체 작업은 EKS에 맡기고 싶을 때.
- **Self-managed nodes** — 워커의 생성·등록·교체 절차까지 팀이 직접 통제해야 할 때.

## 2. EKS Auto Mode와 Managed Node Group 비교

| 비교 항목 | EKS Auto Mode | Managed Node Group |
| --- | --- | --- |
| **노드 패치와 업데이트** | AWS가 노드를 패치하고 교체한다. | 팀이 AMI와 업데이트 시점을 결정한다. 요청하면 EKS가 노드를 순차적으로 교체한다. [AWS 노드 그룹 업데이트](https://docs.aws.amazon.com/eks/latest/userguide/update-managed-node-group.html) |
| **증설과 축소** | 실행할 곳이 부족한 Pod에 맞춰 AWS가 노드 용량을 조정한다. | 팀이 최소·희망·최대 대수를 정한다. Pod 수요에 따라 움직이게 하려면 자동 확장 도구를 운영한다. [AWS Auto Mode 운영 가이드](https://docs.aws.amazon.com/eks/latest/best-practices/automode.html) · [AWS Managed Node Groups](https://docs.aws.amazon.com/eks/latest/userguide/managed-node-groups.html) |
| **커스터마이징** | `NodePool`, `NodeClass`로 인스턴스 조건과 서브넷, 보안 그룹을 설정한다. | 인스턴스 유형과 AMI를 정하고, Launch Template에서 루트 디스크나 부팅 설정을 조정할 수 있다. [AWS Auto Mode 설정](https://docs.aws.amazon.com/eks/latest/userguide/settings-auto.html) · [AWS Managed Node Group Launch Templates](https://docs.aws.amazon.com/eks/latest/userguide/launch-templates.html) |
| **과금** | EC2 사용료에 Auto Mode 관리 요금이 더해진다. 실제로 실행된 노드의 유형과 가동 시간에 따라 달라진다. | EKS 클러스터, EC2, EBS 등 사용한 리소스에 과금된다. On-Demand 워커의 유형과 대수를 일정하게 두면 EC2 기본 비용을 계산하기 쉽다. [AWS EKS 요금](https://aws.amazon.com/eks/pricing/) · [AWS Managed Node Groups](https://docs.aws.amazon.com/eks/latest/userguide/managed-node-groups.html) |
| **선택 기준** | 팀 규모가 작거나 노드 패치·증설·교체에 드는 운영 시간을 줄이는 것이 중요할 때 적합하다. | 워커 사양과 업데이트 일정을 직접 정하고, 상시 워커의 비용을 예측하는 것이 중요할 때 적합하다. |

노드 운영 자동화의 가치와 전체 비용은 따로 비교한다. Auto Mode에는 추가 관리 요금이 붙고, 트래픽이 적을 때 노드가 줄어들면 EC2 가동 시간도 줄어들 수 있다. Managed Node Group에서 워커 대수를 고정하면 **EC2 기본 비용**은 예측하기 쉬워진다. 전체 청구액은 EBS, NAT, 데이터 전송 등 사용량에 따라서도 달라진다. [AWS EKS 요금](https://aws.amazon.com/eks/pricing/)

## 3. 현재 Terraform 프로젝트에 적용되는 설정

이 프로젝트는 [EKS 모듈의 `aws_eks_node_group`](../modules/eks/main.tf)으로 **Managed Node Group**을 구성한다. [설정 예제](../terraform.tfvars.example)에서 워커 유형, On-Demand·Spot, AZ별 최소·희망·최대 대수와 디스크를 바꿀 수 있다. 기본값은 두 AZ에서 각각 `t3.medium` On-Demand 워커 한 대를 실행하는 설정이다.

예를 들어 각 AZ에서 상시 워커를 한 대로 유지하려면 `terraform.tfvars`의 기존 `node_group` 안에서 `min_size`, `desired_size`, `max_size`를 모두 `1`로 설정한다. 이 세 값은 노드 그룹 **하나당** 적용된다. Auto Mode로 바꾸려면 EKS 모듈의 컴퓨팅 구성도 변경해야 한다.
