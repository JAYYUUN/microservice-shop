# SSM으로 접속해 kubectl을 실행할 관리용 EC2를 만든다.
resource "aws_instance" "this" {
  # 루트 terraform.tfvars에서 지정한 AMI로 부팅한다.
  ami                         = var.ami_id
  instance_type               = var.instance_type
  subnet_id                   = var.subnet_id
  associate_public_ip_address = false
  vpc_security_group_ids      = [var.security_group_id]
  # EC2에 SSM 접속에 필요한 IAM 역할을 연결한다.
  iam_instance_profile = aws_iam_instance_profile.this.name
  # 첫 부팅 때 kubectl을 설치하고 EKS 접속 정보를 설정한다.
  user_data = replace(templatefile("${path.module}/bootstrap.sh.tftpl", {
    minor        = var.kubernetes_version
    cluster_name = var.cluster_name
    aws_region   = var.aws_region
  }), "\r\n", "\n")
  user_data_replace_on_change = true

  metadata_options {
    http_tokens = "required"
  }

  root_block_device {
    encrypted   = true
    volume_type = var.settings.root_volume_type
    volume_size = var.settings.root_volume_size_gib
  }

  tags = { Name = "${var.name}-management" }

  lifecycle {
    precondition {
      condition     = var.subnet_id != null
      error_message = "management_az must be an AZ defined in subnets."
    }
  }

  depends_on = [aws_iam_role_policy_attachment.ssm, aws_iam_role_policy.eks_describe]
}
