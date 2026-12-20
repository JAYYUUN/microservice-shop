# -------------------- 공통 설정 --------------------

variable "name" {
  description = "Name prefix for the EKS platform."
  type        = string
  default     = "eks-devops"

  validation {
    condition     = can(regex("^[a-z][a-z0-9]*(-[a-z0-9]+)*$", var.name)) && length(var.name) <= 24
    error_message = "Use up to 24 lowercase letters, digits and single hyphens, starting with a letter."
  }
}

variable "aws_region" {
  type    = string
  default = "ap-northeast-2"
}

variable "aws_profile" {
  description = "Optional AWS CLI profile. Null uses the default AWS credential chain."
  type        = string
  default     = null
}

variable "tags" {
  type    = map(string)
  default = {}
}

# -------------------- 네트워크 --------------------

variable "vpc_cidr" {
  type    = string
  default = "10.40.0.0/16"
}

variable "subnets" {
  description = "Two AZs and their non-overlapping IPv4 subnet CIDRs."
  type = map(object({
    public = string
    app    = string
    db     = string
  }))
  default = {
    ap-northeast-2a = { public = "10.40.0.0/24", app = "10.40.16.0/20", db = "10.40.48.0/24" }
    ap-northeast-2c = { public = "10.40.1.0/24", app = "10.40.32.0/20", db = "10.40.49.0/24" }
  }

  validation {
    condition     = length(var.subnets) == 2
    error_message = "Configure exactly two AZs."
  }
}

variable "nat_mode" {
  type    = string
  default = "single"

  validation {
    condition     = contains(["single", "per_az"], var.nat_mode)
    error_message = "nat_mode must be single or per_az."
  }
}

variable "nat_primary_az" {
  description = "AZ for a shared NAT gateway. Null uses the first AZ by name."
  type        = string
  default     = null
}

# -------------------- EKS control plane --------------------

variable "kubernetes_version" {
  type    = string
  default = "1.35"

  validation {
    condition     = can(regex("^1[.][0-9]+$", var.kubernetes_version))
    error_message = "Use an EKS Kubernetes minor version such as 1.35."
  }
}

variable "eks_settings" {
  type = object({
    log_types          = optional(set(string), ["api", "audit", "authenticator"])
    log_retention_days = optional(number, 14)
    support_type       = optional(string, "STANDARD")
  })
  default  = {}
  nullable = false

  validation {
    condition     = contains(["STANDARD", "EXTENDED"], var.eks_settings.support_type)
    error_message = "EKS support_type must be STANDARD or EXTENDED."
  }
}

# -------------------- EKS 워커 노드 --------------------

variable "node_instance_type" {
  description = "x86_64 EC2 type for the EKS AL2023 nodes."
  type        = string
  default     = "t3.medium"
}

variable "node_group" {
  type = object({
    instance_types  = optional(list(string))
    ami_type        = optional(string, "AL2023_x86_64_STANDARD")
    capacity_type   = optional(string, "ON_DEMAND")
    disk_size_gib   = optional(number, 20)
    min_size        = optional(number, 1)
    desired_size    = optional(number, 1)
    max_size        = optional(number, 2)
    max_unavailable = optional(number, 1)
  })
  default  = {}
  nullable = false

  validation {
    condition     = contains(["ON_DEMAND", "SPOT"], var.node_group.capacity_type)
    error_message = "Node group capacity_type must be ON_DEMAND or SPOT."
  }

  validation {
    condition = (
      alltrue([for n in [var.node_group.min_size, var.node_group.desired_size, var.node_group.max_size] : n >= 0 && floor(n) == n]) &&
      var.node_group.max_size >= 1 &&
      var.node_group.min_size <= var.node_group.desired_size &&
      var.node_group.desired_size <= var.node_group.max_size
    )
    error_message = "Node counts must be whole numbers with 0 <= min_size <= desired_size <= max_size and max_size >= 1."
  }

  validation {
    condition     = var.node_group.instance_types == null ? true : length(var.node_group.instance_types) > 0
    error_message = "Set at least one node instance type or use node_instance_type."
  }
}

# -------------------- 관리용 EC2 --------------------

variable "management_az" {
  description = "AZ for the SSM management instance. Null uses the first AZ by name."
  type        = string
  default     = null
}

variable "management_instance_type" {
  description = "x86_64 EC2 type for the SSM management host."
  type        = string
  default     = "t3.micro"
}

variable "management_settings" {
  description = "AMI and root volume settings for the SSM management instance."
  type = object({
    ami_id               = optional(string)
    root_volume_size_gib = optional(number)
    root_volume_type     = optional(string, "gp3")
  })
  default  = {}
  nullable = false

  validation {
    condition     = var.management_settings.ami_id == null || can(regex("^ami-([0-9a-f]{8}|[0-9a-f]{17})$", var.management_settings.ami_id))
    error_message = "Use a valid AMI ID or null for the default Amazon Linux 2023 image."
  }
}

# -------------------- RDS --------------------

variable "rds_engine" {
  description = "RDS engine for the application database."
  type        = string
  default     = "postgres"

  validation {
    condition     = contains(["postgres", "mysql"], var.rds_engine)
    error_message = "Use postgres or mysql as the RDS engine."
  }
}

variable "rds_instance_class" {
  type    = string
  default = "db.t4g.micro"
}

variable "rds_multi_az" {
  type    = bool
  default = true
}

variable "rds_deletion_protection" {
  type    = bool
  default = false
}

variable "rds_final_snapshot_identifier" {
  description = "Name for the final snapshot. Null uses <name>-<database engine>-final."
  type        = string
  default     = null
}

variable "rds_settings" {
  type = object({
    engine_version              = optional(string)
    allocated_storage_gib       = optional(number, 20)
    max_allocated_storage_gib   = optional(number)
    db_name                     = optional(string)
    username                    = optional(string, "dbadmin")
    port                        = optional(number)
    backup_retention_days       = optional(number, 7)
    backup_window               = optional(string)
    maintenance_window          = optional(string)
    apply_immediately           = optional(bool, false)
    auto_minor_version_upgrade  = optional(bool, true)
    allow_major_version_upgrade = optional(bool, false)
    skip_final_snapshot         = optional(bool, true)
  })
  default  = {}
  nullable = false

  validation {
    condition     = var.rds_settings.engine_version == null || can(regex("^[0-9]+([.][0-9]+){0,2}$", var.rds_settings.engine_version))
    error_message = "Use a database engine version such as 17.12 or 8.4.13."
  }

  validation {
    condition     = var.rds_settings.port == null ? true : (var.rds_settings.port >= 1150 && var.rds_settings.port <= 65535 && floor(var.rds_settings.port) == var.rds_settings.port)
    error_message = "The RDS port must be a whole number between 1150 and 65535."
  }

  validation {
    condition     = var.rds_settings.backup_retention_days >= 0 && var.rds_settings.backup_retention_days <= 35 && floor(var.rds_settings.backup_retention_days) == var.rds_settings.backup_retention_days
    error_message = "RDS backup retention must be a whole number between 0 and 35 days."
  }

  validation {
    condition = var.rds_settings.max_allocated_storage_gib == null ? true : (
      var.rds_settings.max_allocated_storage_gib == 0 ||
      var.rds_settings.max_allocated_storage_gib >= ceil(var.rds_settings.allocated_storage_gib * 1.1)
    )
    error_message = "RDS storage autoscaling requires a maximum at least 10 percent above the allocated storage. Set null or 0 to disable it."
  }
}

# -------------------- ECR --------------------

variable "ecr_settings" {
  type = object({
    repository_name      = optional(string)
    image_tag_mutability = optional(string, "IMMUTABLE")
    scan_on_push         = optional(bool, true)
    force_delete         = optional(bool, true)
  })
  default  = {}
  nullable = false

  validation {
    condition     = contains(["IMMUTABLE", "MUTABLE"], var.ecr_settings.image_tag_mutability)
    error_message = "ECR image_tag_mutability must be IMMUTABLE or MUTABLE."
  }
}

# -------------------- GitHub Actions --------------------

variable "github_actions" {
  type = object({
    oidc_subject      = string
    oidc_provider_arn = optional(string)
  })
  default = null

  validation {
    condition = var.github_actions == null ? true : can(regex(
      "^repo:[A-Za-z0-9_.-]+(@[0-9]+)?/[A-Za-z0-9_.-]+(@[0-9]+)?:ref:refs/heads/main$",
      var.github_actions.oidc_subject
    ))
    error_message = "Set github_actions.oidc_subject to the GitHub OIDC subject for a specific repository's main branch."
  }
}
