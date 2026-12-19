locals {
  mysql_version = var.engine == "mysql" ? regex("^[0-9]+[.][0-9]+", var.settings.engine_version) : null
}

resource "aws_db_subnet_group" "this" {
  name_prefix = "${var.name}-"
  subnet_ids  = var.subnet_ids
}

resource "aws_db_instance" "this" {
  identifier_prefix = "${var.name}-"
  engine            = var.engine
  engine_version    = var.settings.engine_version
  instance_class    = var.settings.instance_class

  enabled_cloudwatch_logs_exports = []
  parameter_group_name            = var.engine == "mysql" ? "default.mysql${local.mysql_version}" : null
  option_group_name               = var.engine == "mysql" ? "default:mysql-${replace(local.mysql_version, ".", "-")}" : null

  db_name                     = var.settings.db_name
  username                    = var.settings.username
  port                        = var.settings.port
  manage_master_user_password = true

  allocated_storage     = var.settings.allocated_storage_gib
  max_allocated_storage = var.settings.max_allocated_storage_gib
  storage_type          = "gp3"
  storage_encrypted     = true

  db_subnet_group_name   = aws_db_subnet_group.this.name
  vpc_security_group_ids = [var.security_group_id]
  publicly_accessible    = false

  multi_az                    = var.settings.multi_az
  backup_retention_period     = var.settings.backup_retention_days
  backup_window               = var.settings.backup_window
  maintenance_window          = var.settings.maintenance_window
  apply_immediately           = var.settings.apply_immediately
  auto_minor_version_upgrade  = var.settings.auto_minor_version_upgrade
  allow_major_version_upgrade = var.settings.allow_major_version_upgrade
  deletion_protection         = var.settings.deletion_protection
  skip_final_snapshot         = var.settings.skip_final_snapshot
  final_snapshot_identifier   = var.settings.skip_final_snapshot ? null : var.settings.final_snapshot_identifier
}
