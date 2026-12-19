variable "name" {
  type = string
}

variable "ami_id" {
  type = string
}

variable "security_group_id" {
  type = string
}

variable "subnet_id" {
  type = string
}

variable "cluster_arn" {
  type = string
}

variable "cluster_name" {
  type = string
}

variable "aws_region" {
  type = string
}

variable "kubernetes_version" {
  type = string
}

variable "instance_type" {
  type = string
}

variable "settings" {
  type = object({
    root_volume_size_gib = optional(number)
    root_volume_type     = string
  })
}
