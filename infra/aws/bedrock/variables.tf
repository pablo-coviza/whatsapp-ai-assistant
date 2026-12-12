variable "google_sa_sub" {
  description = "El uniqueId de la cuenta de servicio de Google con la que corre el asistente (sa-wa-entrada@acme-wa-prd.iam.gserviceaccount.com): el campo sub de su token OIDC. Solo cifras. Se saca con gcloud (README.md, paso 5)."
  type        = string

  validation {
    condition     = can(regex("^[0-9]+$", var.google_sa_sub))
    error_message = "El uniqueId de la cuenta de servicio son solo cifras (gcloud iam service-accounts describe ... --format='value(uniqueId)')."
  }
}

variable "audience" {
  description = "La audiencia (aud) del token OIDC que el asistente presenta a STS. La elegimos nosotros; el asistente debe pedir el token con esta misma."
  type        = string
  default     = "wa-entrada-bedrock"

  validation {
    condition     = length(var.audience) > 0
    error_message = "La audiencia no puede estar vacía: sin ella, cualquier token de esa cuenta valdría para cualquier destino."
  }
}

variable "region" {
  description = "Región de AWS de Bedrock. Solo la UE (RGPD): Irlanda por defecto."
  type        = string
  default     = "eu-west-1"

  validation {
    condition     = can(regex("^eu-", var.region))
    error_message = "Los datos de los clientes se quedan en la UE: la región empieza por eu-."
  }
}

variable "model_id" {
  description = "Identificador del modelo en Bedrock, sin prefijo de perfil; el asistente manda su perfil de la UE, eu.<model_id> (CLAUDE_BEDROCK_MODEL), y el rol permite los dos. Va tal cual dentro de los ARN de la política, así que sin comodines. Haiku 4.5 desde el 1/11/2026: Haiku 5.5 no existía en bedrock-mantle (docs/pendientes.md)."
  type        = string
  default     = "anthropic.claude-haiku-4-5"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9.:-]*$", var.model_id))
    error_message = "El identificador del modelo no lleva comodines ni barras: letras minúsculas, cifras, puntos, guiones y dos puntos."
  }
}

variable "model_version_id" {
  description = "El mismo modelo con la versión, como lo nombra la API clásica de Bedrock (InvokeModel): anthropic.claude-haiku-4-5-20251001-v1:0 para Haiku 4.5. Ninguna página de Anthropic ni de AWS dice con cuál de las dos formas autoriza IAM una llamada a bedrock-mantle, así que la política lleva las dos (sin comodines). Vacío, solo model_id."
  type        = string
  default     = "anthropic.claude-haiku-4-5-20251001-v1:0"

  validation {
    condition     = var.model_version_id == "" || can(regex("^[a-z0-9][a-z0-9.:-]*$", var.model_version_id))
    error_message = "El identificador con versión no lleva comodines ni barras: letras minúsculas, cifras, puntos, guiones y dos puntos."
  }
}

variable "role_name" {
  description = "Nombre del rol de IAM que asume el asistente."
  type        = string
  default     = "wa-entrada-bedrock"

  validation {
    condition     = can(regex("^[A-Za-z0-9+=,.@_-]{1,64}$", var.role_name))
    error_message = "Nombre de rol de IAM válido: hasta 64 caracteres entre letras, cifras y + = , . @ _ -."
  }
}
