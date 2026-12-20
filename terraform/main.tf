locals {
  first_az      = sort(keys(var.subnets))[0]
  management_az = coalesce(var.management_az, local.first_az)
  rds_name      = "${var.name}-${var.rds_engine == "postgres" ? "postgresql" : "mysql"}"
  rds_port      = coalesce(var.rds_settings.port, var.rds_engine == "postgres" ? 5432 : 3306)
}

# 네트워크를 만든다.
module "network" {
  source = "./modules/network"

  name       = var.name
  vpc_cidr   = var.vpc_cidr
  subnets    = var.subnets
  nat_mode   = var.nat_mode
  primary_az = coalesce(var.nat_primary_az, local.first_az)
}

# EKS를 만든다.
module "eks" {
  source = "./modules/eks"

  name               = var.name
  kubernetes_version = var.kubernetes_version
  app_subnet_ids     = module.network.app_subnet_ids
  settings           = var.eks_settings
  instance_type      = var.node_instance_type
  node_group         = var.node_group
}

# 보안 그룹과 접근 규칙을 만든다.
module "security" {
  source = "./modules/security"

  name                      = var.name
  vpc_id                    = module.network.vpc_id
  cluster_security_group_id = module.eks.cluster_security_group_id
  db_port                   = local.rds_port
}

# AMI ID를 생략하면 현재 리전에서 AWS 공식 Amazon Linux 2023 이미지를 찾는다.
data "aws_ami" "management_default" {
  count       = var.management_settings.ami_id == null ? 1 : 0
  most_recent = true
  owners      = ["amazon"]

  filter {
    name   = "name"
    values = ["al2023-ami-2023.*-kernel-*-x86_64"]
  }

  filter {
    name   = "state"
    values = ["available"]
  }
}

# 관리용 EC2를 만든다.
module "management" {
  source = "./modules/management"

  name               = var.name
  ami_id             = coalesce(var.management_settings.ami_id, one(data.aws_ami.management_default[*].id))
  security_group_id  = module.security.management_security_group_id
  subnet_id          = lookup(module.network.app_subnet_ids, local.management_az, null)
  cluster_arn        = module.eks.cluster_arn
  cluster_name       = module.eks.cluster_name
  aws_region         = var.aws_region
  kubernetes_version = var.kubernetes_version
  instance_type      = var.management_instance_type
  settings           = var.management_settings
}

# 선택한 엔진의 RDS를 DB 서브넷에 만든다.
module "rds" {
  source = "./modules/rds"

  name              = local.rds_name
  engine            = var.rds_engine
  subnet_ids        = values(module.network.db_subnet_ids)
  security_group_id = module.security.rds_security_group_id

  settings = merge(var.rds_settings, {
    engine_version            = coalesce(var.rds_settings.engine_version, var.rds_engine == "postgres" ? "17" : "8.4")
    db_name                   = coalesce(var.rds_settings.db_name, var.rds_engine == "postgres" ? "shop" : "sampleapp")
    port                      = local.rds_port
    instance_class            = var.rds_instance_class
    multi_az                  = var.rds_multi_az
    deletion_protection       = var.rds_deletion_protection
    final_snapshot_identifier = coalesce(var.rds_final_snapshot_identifier, "${local.rds_name}-final")
  })
}

# 관리용 EC2 역할을 EKS에 등록하고 클러스터 관리 권한을 부여한다.
resource "aws_eks_access_entry" "management" {
  cluster_name  = module.eks.cluster_name
  principal_arn = module.management.role_arn
  type          = "STANDARD"
}

resource "aws_eks_access_policy_association" "management" {
  cluster_name  = aws_eks_access_entry.management.cluster_name
  principal_arn = aws_eks_access_entry.management.principal_arn
  policy_arn    = "arn:${data.aws_partition.current.partition}:eks::aws:cluster-access-policy/AmazonEKSClusterAdminPolicy"

  access_scope {
    type = "cluster"
  }
}

# EKS 액세스 정책 ARN에 들어갈 AWS 파티션을 조회한다.
data "aws_partition" "current" {}

# 앱 이미지를 저장할 ECR 리포지토리를 만든다.
resource "aws_ecr_repository" "app" {
  name                 = coalesce(var.ecr_settings.repository_name, "${var.name}/sample-app")
  image_tag_mutability = var.ecr_settings.image_tag_mutability
  force_delete         = var.ecr_settings.force_delete

  image_scanning_configuration {
    scan_on_push = var.ecr_settings.scan_on_push
  }
}
