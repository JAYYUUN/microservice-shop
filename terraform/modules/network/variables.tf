variable "name" {
  type = string
}

variable "vpc_cidr" {
  type = string
}

variable "subnets" {
  type = map(object({
    public = string
    app    = string
    db     = string
  }))
}

variable "nat_mode" {
  type = string
}

variable "primary_az" {
  type = string
}
