# 첫 앱 배포 전에 shop-db-init Job이 RDS에 서비스별 DB와 계정을 만들 수 있도록 준비한다.
# Job은 ConfigMap에서 RDS 접속 정보를 받고, IAM 역할로 AWS Secrets Manager에서 관리자 계정과 비밀번호를 읽는다.

# 초기화 Pod가 관리자 정보를 읽을 때 사용할 AWS 역할이다.
resource "aws_iam_role" "db_bootstrap" {
  count = var.rds_engine == "postgres" ? 1 : 0

  name = "${var.name}-db-bootstrap"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "pods.eks.amazonaws.com" }
      Action    = ["sts:AssumeRole", "sts:TagSession"]
      Condition = {
        StringEquals = {
          "aws:RequestTag/eks-cluster-name"           = module.eks.cluster_name
          "aws:RequestTag/kubernetes-namespace"       = "eks-devops"
          "aws:RequestTag/kubernetes-service-account" = "shop-db-init"
        }
      }
    }]
  })
}

# Job이 DB와 계정을 생성할 때 사용할 이 RDS의 관리자 Secret만 읽도록 권한을 준다.
resource "aws_iam_role_policy" "db_bootstrap" {
  count = var.rds_engine == "postgres" ? 1 : 0

  name = "read-rds-admin-secret"
  role = aws_iam_role.db_bootstrap[count.index].name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "secretsmanager:GetSecretValue"
      Resource = module.rds.secret_arn
    }]
  })
}

# EKS가 shop-db-init Pod에 이 AWS 역할의 임시 자격 증명을 제공하도록 연결한다.
resource "aws_eks_pod_identity_association" "db_bootstrap" {
  count = var.rds_engine == "postgres" ? 1 : 0

  cluster_name    = module.eks.cluster_name
  namespace       = "eks-devops"
  service_account = "shop-db-init"
  role_arn        = aws_iam_role.db_bootstrap[count.index].arn

  depends_on = [aws_iam_role_policy.db_bootstrap]
}

# RDS가 준비되면 관리용 EC2가 이 설정을 EKS의 shop-db-bootstrap ConfigMap에 적용한다.
locals {
  db_bootstrap_config = var.rds_engine == "postgres" ? yamlencode({
    apiVersion = "v1"
    kind       = "ConfigMap"
    metadata = {
      name      = "shop-db-bootstrap"
      namespace = "eks-devops"
    }
    data = {
      AWS_REGION          = var.aws_region
      RDS_HOST            = module.rds.host
      RDS_PORT            = tostring(local.rds_port)
      RDS_BOOTSTRAP_DB    = coalesce(var.rds_settings.db_name, "shop")
      RDS_ADMIN_SECRET_ID = module.rds.secret_arn
    }
  }) : null
}

# 관리용 EC2의 kubectl로 Private EKS에 네임스페이스와 ConfigMap을 자동 적용한다.
resource "aws_ssm_document" "apply_db_bootstrap_config" {
  count = var.rds_engine == "postgres" ? 1 : 0

  name            = "${var.name}-apply-db-bootstrap-config"
  document_type   = "Command"
  document_format = "JSON"

  content = jsonencode({
    schemaVersion = "2.2"
    description   = "Apply the RDS bootstrap ConfigMap to the private EKS cluster"
    mainSteps = [{
      action = "aws:runShellScript"
      name   = "applyConfigMap"
      inputs = {
        timeoutSeconds = "240"
        runCommand = [replace(<<-SCRIPT
          #!/bin/bash
          set -euo pipefail
          cloud-init status --wait
          export KUBECONFIG="$(mktemp)"
          trap 'rm -f -- "$KUBECONFIG"' EXIT
          aws eks update-kubeconfig --name '${module.eks.cluster_name}' --region '${var.aws_region}'
          kubectl=/usr/local/bin/kubectl
          "$kubectl" create namespace eks-devops --dry-run=client -o yaml | "$kubectl" apply -f -
          printf '%s' '${base64encode(local.db_bootstrap_config)}' | base64 --decode | "$kubectl" apply -f -
          "$kubectl" -n eks-devops create configmap shop-product-images \
            --from-literal=bucket='${aws_s3_bucket.product_images.id}' --from-literal=region='${var.aws_region}' \
            --dry-run=client -o yaml | "$kubectl" apply -f -
        SCRIPT
        , "\r\n", "\n")]
      }
    }]
  })
}

# EC2에 EKS 접근 권한이 연결된 뒤 적용하고, SSM 작업 성공까지 Terraform이 기다린다.
resource "aws_ssm_association" "apply_db_bootstrap_config" {
  count = var.rds_engine == "postgres" ? 1 : 0

  name                             = aws_ssm_document.apply_db_bootstrap_config[count.index].name
  document_version                 = aws_ssm_document.apply_db_bootstrap_config[count.index].latest_version
  wait_for_success_timeout_seconds = 300

  targets {
    key    = "InstanceIds"
    values = [module.management.instance_id]
  }

  depends_on = [
    aws_eks_access_policy_association.management,
    aws_eks_pod_identity_association.db_bootstrap,
    aws_eks_pod_identity_association.product_images,
  ]
}

# 적용되는 RDS 접속 설정을 점검할 때 사용하는 출력이다.
output "db_bootstrap_config" {
  value = local.db_bootstrap_config
}
