output "vpc_id" {
  value = aws_vpc.this.id
}

output "public_subnet_ids" {
  value = { for az in keys(var.subnets) : az => aws_subnet.this["public/${az}"].id }
}

output "app_subnet_ids" {
  value      = { for az in keys(var.subnets) : az => aws_subnet.this["app/${az}"].id }
  depends_on = [aws_route_table_association.app]
}

output "db_subnet_ids" {
  value      = { for az in keys(var.subnets) : az => aws_subnet.this["db/${az}"].id }
  depends_on = [aws_route_table_association.db]
}
