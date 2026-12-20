# 관리자가 등록한 상품 사진은 비공개 버킷에 저장하고 상품 서비스가 제공한다.
resource "aws_s3_bucket" "product_images" {
  bucket_prefix = "${var.name}-catalog-"
}

resource "aws_s3_bucket_public_access_block" "product_images" {
  bucket                  = aws_s3_bucket.product_images.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_iam_role" "product_images" {
  name = "${var.name}-product-images"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "pods.eks.amazonaws.com" }
      Action    = ["sts:AssumeRole", "sts:TagSession"]
      Condition = {
        StringEquals = {
          "aws:RequestTag/eks-cluster-name"           = module.eks.cluster_name
          "aws:RequestTag/kubernetes-namespace"       = "eks-devops"
          "aws:RequestTag/kubernetes-service-account" = "shop-product"
        }
      }
    }]
  })
}

resource "aws_iam_role_policy" "product_images" {
  name = "read-write-product-images"
  role = aws_iam_role.product_images.name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["s3:GetObject", "s3:PutObject"]
      Resource = "${aws_s3_bucket.product_images.arn}/catalog/*"
    }]
  })
}

resource "aws_eks_pod_identity_association" "product_images" {
  cluster_name    = module.eks.cluster_name
  namespace       = "eks-devops"
  service_account = "shop-product"
  role_arn        = aws_iam_role.product_images.arn

  depends_on = [
    aws_iam_role_policy.product_images,
    aws_s3_bucket_public_access_block.product_images,
  ]
}
