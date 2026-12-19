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

# 배포 전에 출력값을 ConfigMap으로 적용하면 Job이 접속할 RDS와 읽을 관리자 Secret을 찾을 수 있다.
# ARN으로 관리자 정보를 조회하고, 호스트·포트·초기 DB 이름으로 PostgreSQL에 접속한다.
output "db_bootstrap_config" {
  value = var.rds_engine == "postgres" ? yamlencode({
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
