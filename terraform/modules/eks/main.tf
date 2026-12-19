# EKS 클러스터와 AZ별 Managed Node Group을 구성한다.

# EKS control plane 로그를 저장할 CloudWatch 로그 그룹을 만든다.
resource "aws_cloudwatch_log_group" "control_plane" {
  name              = "/aws/eks/${var.name}/cluster"
  retention_in_days = var.settings.log_retention_days
}

# Kubernetes API를 VPC 내부에서 사용할 수 있는 EKS 클러스터를 만든다.
resource "aws_eks_cluster" "this" {
  name     = var.name
  role_arn = aws_iam_role.cluster.arn
  version  = var.kubernetes_version

  bootstrap_self_managed_addons = true
  enabled_cluster_log_types     = var.settings.log_types

  access_config {
    authentication_mode                         = "API"
    bootstrap_cluster_creator_admin_permissions = false
  }

  upgrade_policy {
    support_type = var.settings.support_type
  }

  vpc_config {
    subnet_ids              = values(var.app_subnet_ids)
    endpoint_private_access = true
    endpoint_public_access  = false
  }

  lifecycle {
    # EKS API가 조회 시 반환하지 않는 생성 전용 값이므로 import 후 교체를 방지한다.
    ignore_changes = [access_config[0].bootstrap_cluster_creator_admin_permissions]
  }

  depends_on = [aws_iam_role_policy_attachment.cluster, aws_cloudwatch_log_group.control_plane]
}

# AZ별 App 서브넷에 Managed Node Group을 하나씩 만든다.
resource "aws_eks_node_group" "this" {
  for_each = var.app_subnet_ids

  cluster_name    = aws_eks_cluster.this.name
  node_group_name = "app-${each.key}"
  node_role_arn   = aws_iam_role.node.arn
  subnet_ids      = [each.value]
  version         = aws_eks_cluster.this.version

  ami_type       = var.node_group.ami_type
  capacity_type  = var.node_group.capacity_type
  instance_types = coalesce(var.node_group.instance_types, [var.instance_type])
  disk_size      = var.node_group.disk_size_gib

  scaling_config {
    min_size     = var.node_group.min_size
    desired_size = var.node_group.desired_size
    max_size     = var.node_group.max_size
  }

  update_config {
    max_unavailable = var.node_group.max_unavailable
  }

  depends_on = [aws_iam_role_policy_attachment.node]
}
