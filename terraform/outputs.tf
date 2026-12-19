output "cluster_name" {
  value = module.eks.cluster_name
}

output "management_instance_id" {
  value = module.management.instance_id
}

output "management_session_command" {
  value = "aws ssm start-session --region ${var.aws_region} --target ${module.management.instance_id}"
}

output "kubeconfig_command" {
  value = "aws eks update-kubeconfig --region ${var.aws_region} --name ${module.eks.cluster_name}"
}

output "rds_endpoint" {
  value = "${module.rds.host}:${local.rds_port}"
}

output "rds_secret_arn" {
  value = module.rds.secret_arn
}

output "ecr_repository_url" {
  value = aws_ecr_repository.app.repository_url
}

output "github_actions_role_arn" {
  value = one(aws_iam_role.github_actions[*].arn)
}

output "vpc_id" {
  value = module.network.vpc_id
}

output "public_subnet_ids" {
  value = module.network.public_subnet_ids
}

output "app_subnet_ids" {
  value = module.network.app_subnet_ids
}

output "db_subnet_ids" {
  value = module.network.db_subnet_ids
}
