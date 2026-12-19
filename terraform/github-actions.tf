# GitHub Actions가 AWS 임시 자격 증명을 받아 이 프로젝트의 ECR에 이미지를 올릴 수 있도록 OIDC와 IAM 권한을 설정한다.
resource "aws_iam_openid_connect_provider" "github_actions" {
  count = var.github_actions == null ? 0 : (var.github_actions.oidc_provider_arn == null ? 1 : 0)

  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]
}

# GitHub Actions가 main 브랜치에서 실행될 때 ECR 업로드용 역할을 사용할 수 있게 한다.
resource "aws_iam_role" "github_actions" {
  count = var.github_actions == null ? 0 : 1

  name = "${var.name}-github-actions"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Action = "sts:AssumeRoleWithWebIdentity"
      Principal = {
        Federated = coalesce(var.github_actions.oidc_provider_arn, one(aws_iam_openid_connect_provider.github_actions[*].arn))
      }
      Condition = {
        StringEquals = {
          "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
          "token.actions.githubusercontent.com:sub" = var.github_actions.oidc_subject
        }
      }
    }]
  })
}

# CI 역할은 이 프로젝트의 ECR 저장소에 이미지를 올리고 digest를 조회한다.
resource "aws_iam_role_policy" "github_actions_ecr" {
  count = var.github_actions == null ? 0 : 1

  name = "publish-app-image"
  role = aws_iam_role.github_actions[count.index].name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = "ecr:GetAuthorizationToken"
        Resource = "*"
      },
      {
        Effect = "Allow"
        Action = [
          "ecr:BatchCheckLayerAvailability",
          "ecr:BatchGetImage",
          "ecr:CompleteLayerUpload",
          "ecr:InitiateLayerUpload",
          "ecr:PutImage",
          "ecr:UploadLayerPart",
        ]
        Resource = aws_ecr_repository.app.arn
      },
    ]
  })
}
