# EKS control plane과 Managed Node Group의 워커 EC2에 각각 IAM 역할을 부여한다.
# control plane 역할은 EKS가 클러스터 운영에 필요한 AWS 리소스를 관리할 때 사용한다.
# 워커 역할은 노드 운영, ECR 이미지 다운로드, Pod 네트워크 설정에 필요한 권한을 제공한다.

# AWS 관리형 정책 ARN에 넣을 파티션을 조회한다. 예를 들어 서울 리전은 aws다.
data "aws_partition" "current" {}

# EKS 서비스(eks.amazonaws.com)가 맡는 클러스터 역할.
resource "aws_iam_role" "cluster" {
  name = "${var.name}-eks-cluster"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "eks.amazonaws.com" }
    }]
  })
}

# AmazonEKSClusterPolicy를 연결해 EKS가 클러스터의 AWS 리소스를 관리할 수 있게 한다.
resource "aws_iam_role_policy_attachment" "cluster" {
  role       = aws_iam_role.cluster.name
  policy_arn = "arn:${data.aws_partition.current.partition}:iam::aws:policy/AmazonEKSClusterPolicy"
}

# EC2 서비스(ec2.amazonaws.com)가 워커 노드에 제공하는 역할.
resource "aws_iam_role" "node" {
  name = "${var.name}-eks-node"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "ec2.amazonaws.com" }
    }]
  })
}

# 워커 역할에 아래 AWS 관리형 정책을 각각 연결한다.
resource "aws_iam_role_policy_attachment" "node" {
  for_each = toset([
    # kubelet이 클러스터에 연결하고 EC2 정보를 조회하는 데 필요한 권한.
    "AmazonEKSWorkerNodePolicy",
    # 워커가 Amazon ECR에서 컨테이너 이미지를 내려받는 데 필요한 권한.
    "AmazonEC2ContainerRegistryPullOnly",
    # VPC CNI가 Pod용 IPv4 주소와 네트워크 인터페이스를 관리하는 데 필요한 권한.
    "AmazonEKS_CNI_Policy",
  ])

  role       = aws_iam_role.node.name
  policy_arn = "arn:${data.aws_partition.current.partition}:iam::aws:policy/${each.key}"
}
