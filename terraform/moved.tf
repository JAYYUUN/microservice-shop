moved {
  from = module.management.aws_security_group.this
  to   = module.security.aws_security_group.management
}

moved {
  from = module.management.aws_vpc_security_group_egress_rule.https
  to   = module.security.aws_vpc_security_group_egress_rule.management_https
}

moved {
  from = aws_vpc_security_group_ingress_rule.management_to_eks
  to   = module.security.aws_vpc_security_group_ingress_rule.management_to_eks
}

moved {
  from = aws_security_group.rds
  to   = module.security.aws_security_group.rds
}

moved {
  from = aws_vpc_security_group_ingress_rule.eks_to_rds
  to   = module.security.aws_vpc_security_group_ingress_rule.eks_to_rds
}
