output "management_security_group_id" {
  value      = aws_security_group.management.id
  depends_on = [aws_vpc_security_group_egress_rule.management_https]
}

output "rds_security_group_id" {
  value = aws_security_group.rds.id
}
