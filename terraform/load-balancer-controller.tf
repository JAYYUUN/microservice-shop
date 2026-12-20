# shop-ui Ingress를 읽고 공개 ALB를 생성하는 컨트롤러를 설치한다.
# 관리용 EC2가 SSM 명령을 받아 Private EKS API에 Helm으로 차트를 적용한다.
locals {
  load_balancer_controller_version = "3.6.3"
  load_balancer_controller_account = "aws-load-balancer-controller"
}

# AWS Load Balancer Controller가 Ingress에 필요한 ALB를 만들고 관리할 때 사용하는 IAM 역할이다.
resource "aws_iam_role" "load_balancer_controller" {
  name = "${var.name}-load-balancer-controller"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "pods.eks.amazonaws.com" }
      Action    = ["sts:AssumeRole", "sts:TagSession"]
      Condition = {
        StringEquals = {
          "aws:RequestTag/eks-cluster-name"           = module.eks.cluster_name
          "aws:RequestTag/kubernetes-namespace"       = "kube-system"
          "aws:RequestTag/kubernetes-service-account" = local.load_balancer_controller_account
        }
      }
    }]
  })
}

# 설치할 컨트롤러 버전의 공식 IAM 정책을 적용한다.
resource "aws_iam_role_policy" "load_balancer_controller" {
  name   = "manage-load-balancers"
  role   = aws_iam_role.load_balancer_controller.name
  policy = file("${path.module}/policies/aws-load-balancer-controller-v3.6.3.json")
}

# 차트가 만드는 Kubernetes 서비스 계정과 AWS 역할을 연결한다.
resource "aws_eks_pod_identity_association" "load_balancer_controller" {
  cluster_name    = module.eks.cluster_name
  namespace       = "kube-system"
  service_account = local.load_balancer_controller_account
  role_arn        = aws_iam_role.load_balancer_controller.arn

  depends_on = [aws_iam_role_policy.load_balancer_controller]
}

# SSM 문서에 실제 Helm 설치 명령과 클러스터 정보를 담는다.
resource "aws_ssm_document" "install_load_balancer_controller" {
  name            = "${var.name}-install-load-balancer-controller"
  document_type   = "Command"
  document_format = "JSON"

  content = jsonencode({
    schemaVersion = "2.2"
    description   = "Install the AWS Load Balancer Controller on the private EKS cluster"
    mainSteps = [{
      action = "aws:runShellScript"
      name   = "installController"
      inputs = {
        timeoutSeconds = "720"
        runCommand = [templatefile("${path.module}/scripts/install-load-balancer-controller.sh.tftpl", {
          cluster_name    = module.eks.cluster_name
          aws_region      = var.aws_region
          vpc_id          = module.network.vpc_id
          chart_version   = local.load_balancer_controller_version
          service_account = local.load_balancer_controller_account
        })]
      }
    }]
  })
}

# 컨트롤러 권한과 EC2의 EKS 접근이 준비된 뒤 SSM으로 설치하고 성공까지 기다린다.
resource "aws_ssm_association" "install_load_balancer_controller" {
  name                             = aws_ssm_document.install_load_balancer_controller.name
  document_version                 = aws_ssm_document.install_load_balancer_controller.latest_version
  wait_for_success_timeout_seconds = 900

  targets {
    key    = "InstanceIds"
    values = [module.management.instance_id]
  }

  depends_on = [
    module.eks,
    aws_eks_access_policy_association.management,
    aws_eks_pod_identity_association.load_balancer_controller,
  ]
}
