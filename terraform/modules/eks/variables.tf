variable "name" {
  type = string
}

variable "kubernetes_version" {
  type = string
}

variable "app_subnet_ids" {
  type = map(string)
}

variable "instance_type" {
  type = string
}


variable "settings" {
  type = object({
    log_types          = set(string)
    log_retention_days = number
    support_type       = string
  })
}

variable "node_group" {
  type = object({
    instance_types  = optional(list(string))
    ami_type        = string
    capacity_type   = string
    disk_size_gib   = number
    min_size        = number
    desired_size    = number
    max_size        = number
    max_unavailable = number
  })
}
