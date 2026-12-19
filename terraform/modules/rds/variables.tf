variable "name" {
  type = string
}

variable "engine" {
  type = string
}

variable "subnet_ids" {
  type = list(string)
}

variable "security_group_id" {
  type = string
}

variable "settings" {
  type = object({
    engine_version              = string
    instance_class              = string
    allocated_storage_gib       = number
    db_name                     = string
    username                    = string
    port                        = number
    multi_az                    = bool
    backup_retention_days       = number
    deletion_protection         = bool
    final_snapshot_identifier   = string
    max_allocated_storage_gib   = optional(number)
    backup_window               = optional(string)
    maintenance_window          = optional(string)
    apply_immediately           = bool
    auto_minor_version_upgrade  = bool
    allow_major_version_upgrade = bool
    skip_final_snapshot         = bool
  })
}
