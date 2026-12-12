# Claude en Amazon Bedrock para el asistente: el rol de IAM que la cuenta de servicio de Cloud Run asume con su token
# OIDC de Google, y el permiso mínimo para llamar a un solo modelo. Sin claves de acceso de larga duración: el asistente
# presenta a STS (AssumeRoleWithWebIdentity) un id token de Google de sa-wa-entrada y recibe credenciales que caducan a la hora.
#
# Crear esto no enciende nada ni cuesta nada: el asistente lo usa cuando Terraform le pasa el rol (infra/entornos/prd).
# Sin tráfico no hay llamadas, y sin llamadas no hay factura.
#
# Los hechos de aquí (29/10/2026, el modelo el 1/11/2026) salen de tres páginas:
#   - Anthropic, «Claude in Amazon Bedrock»: el endpoint https://bedrock-mantle.eu-west-1.api.aws/anthropic/v1/messages
#     (SigV4, servicio bedrock-mantle), el modelo anthropic.claude-haiku-4-5 en eu-west-1 (Irlanda) o su perfil
#     eu.anthropic.claude-haiku-4-5, y la acción bedrock-mantle:CreateInference, que es la que autoriza la inferencia.
#     Haiku 4.5 y no 5.5: el 1/11/2026 bedrock-mantle no tenía Haiku 5.5 en ninguna región (visto desde la cuenta de
#     Pablo con GET /v1/models). Anthropic dice que Haiku 4.5 está abierto a todos los clientes de Bedrock; en una cuenta
#     nueva, AWS deja sus cuotas a cero hasta que lo decide él (README.md, paso 9). El asistente llama al perfil de la UE
#     (eu.anthropic.claude-haiku-4-5): el regional no admitía llamadas sueltas en Irlanda ese día.
#   - AWS, STS e IAM: la confianza con Google como proveedor de identidad web. accounts.google.com es nativo: no hace
#     falta crear un proveedor OIDC en IAM. Las condiciones usan sub (la cuenta de servicio) y oaud (la audiencia,
#     que casa con el aud del token).
#   - AWS, Bedrock, «Data retention»: la retención cero (que AWS no guarde nada de las peticiones) se fija por cuenta y
#     región con una llamada a la API de Bedrock, no con un recurso de Terraform: README.md, paso 4. Aquí no se da
#     ningún permiso para cambiarla.

provider "aws" {
  region = var.region

  default_tags {
    tags = {
      proyecto = "asistente-whatsapp"
    }
  }
}

data "aws_caller_identity" "actual" {}

# Quién puede asumir el rol: solo el token de Google de esa cuenta de servicio y con esa audiencia. Las dos condiciones a
# la vez: un token de otra cuenta de Google, o de esta pero pedido para otro destino, no pasa.
data "aws_iam_policy_document" "confianza" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = ["accounts.google.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "accounts.google.com:sub"
      values   = [var.google_sa_sub]
    }

    condition {
      test     = "StringEquals"
      variable = "accounts.google.com:oaud"
      values   = [var.audience]
    }
  }
}

resource "aws_iam_role" "bedrock" {
  name        = var.role_name
  description = "Cloud Run wa-entrada (Google) llama a Claude en Bedrock con un token OIDC, sin claves fijas."

  assume_role_policy   = data.aws_iam_policy_document.confianza.json
  max_session_duration = 3600
}

# Una sola sentencia, una sola acción y ARN concretos de un solo modelo: su perfil de inferencia de la UE (en la región
# desde la que se llama) y el modelo en cualquier región de la UE, cada uno con el nombre corto de bedrock-mantle y con
# el nombre con versión de la API clásica (ninguna página dice con cuál autoriza IAM; la prueba de humo del README, paso
# 19 de infra/README.md, lo confirma). El modelo va con la región «eu-*» y no solo con var.region: el perfil eu. enruta
# cada llamada a una región de la UE, y AWS exige permiso sobre el modelo en la región de destino además del perfil (AWS,
# «Prerequisites for inference profiles»); con el modelo solo en Irlanda, las llamadas enrutadas a Fráncfort o París
# fallarían con 403. El único comodín es ese, en la región, y sigue dentro de la UE. Nada de Resource = "*", ni de
# bedrock:* ni de bedrock-mantle:*: tampoco puede leer ni cambiar la retención de datos.
locals {
  modelos = compact([var.model_id, var.model_version_id])
}

data "aws_iam_policy_document" "permisos" {
  statement {
    effect  = "Allow"
    actions = ["bedrock-mantle:CreateInference"]

    resources = concat(
      [for m in local.modelos : "arn:aws:bedrock:eu-*::foundation-model/${m}"],
      [for m in local.modelos : "arn:aws:bedrock:${var.region}:${data.aws_caller_identity.actual.account_id}:inference-profile/eu.${m}"],
    )
  }
}

resource "aws_iam_policy" "bedrock" {
  name        = "${var.role_name}-inferencia"
  description = "Solo bedrock-mantle:CreateInference sobre ${var.model_id} en ${var.region}."
  policy      = data.aws_iam_policy_document.permisos.json
}

resource "aws_iam_role_policy_attachment" "bedrock" {
  role       = aws_iam_role.bedrock.name
  policy_arn = aws_iam_policy.bedrock.arn
}
