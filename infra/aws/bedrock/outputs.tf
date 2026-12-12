output "role_arn" {
  description = "ARN del rol que asume el asistente con el token de Google. Es lo que se da al asistente para llamar a Bedrock (infra/README.md, paso 19)."
  value       = aws_iam_role.bedrock.arn
}
