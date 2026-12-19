locals {
  subnet_specs = merge([
    for az, subnets in var.subnets : {
      for tier, cidr in subnets : "${tier}/${az}" => {
        tier = tier
        az   = az
        cidr = cidr
      }
    }
  ]...)
  nat_azs = var.nat_mode == "per_az" ? toset(keys(var.subnets)) : toset([var.primary_az])

  subnet_role_tags = {
    public = { "kubernetes.io/role/elb" = "1" }
    app    = { "kubernetes.io/role/internal-elb" = "1" }
    db     = {}
  }
}

resource "aws_vpc" "this" {
  cidr_block           = var.vpc_cidr
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = var.name }
}

resource "aws_subnet" "this" {
  for_each = local.subnet_specs

  vpc_id                  = aws_vpc.this.id
  availability_zone       = each.value.az
  cidr_block              = each.value.cidr
  map_public_ip_on_launch = false
  tags = merge(
    { Name = "${var.name}-${each.value.tier}-${each.value.az}" },
    local.subnet_role_tags[each.value.tier]
  )
}

resource "aws_internet_gateway" "this" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = var.name }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "${var.name}-public" }

  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.this.id
  }
}

resource "aws_route_table_association" "public" {
  for_each = var.subnets

  subnet_id      = aws_subnet.this["public/${each.key}"].id
  route_table_id = aws_route_table.public.id
}

resource "aws_eip" "nat" {
  for_each = local.nat_azs

  domain = "vpc"
  tags   = { Name = "${var.name}-nat-${each.key}" }
}

resource "aws_nat_gateway" "this" {
  for_each = local.nat_azs

  allocation_id = aws_eip.nat[each.key].id
  subnet_id     = try(aws_subnet.this["public/${each.key}"].id, null)
  tags          = { Name = "${var.name}-${each.key}" }

  lifecycle {
    precondition {
      condition     = contains(keys(var.subnets), each.key)
      error_message = "nat_primary_az must be an AZ defined in subnets."
    }
  }

  depends_on = [aws_route_table_association.public]
}

resource "aws_route_table" "app" {
  for_each = var.subnets

  vpc_id = aws_vpc.this.id
  tags   = { Name = "${var.name}-app-${each.key}" }

  route {
    cidr_block     = "0.0.0.0/0"
    nat_gateway_id = aws_nat_gateway.this[var.nat_mode == "per_az" ? each.key : var.primary_az].id
  }
}

resource "aws_route_table_association" "app" {
  for_each = var.subnets

  subnet_id      = aws_subnet.this["app/${each.key}"].id
  route_table_id = aws_route_table.app[each.key].id
}

resource "aws_route_table" "db" {
  vpc_id = aws_vpc.this.id
  route  = []
  tags   = { Name = "${var.name}-db" }
}

resource "aws_route_table_association" "db" {
  for_each = var.subnets

  subnet_id      = aws_subnet.this["db/${each.key}"].id
  route_table_id = aws_route_table.db.id
}
