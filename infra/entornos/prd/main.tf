# Entorno prd. El estado va en un bucket del proyecto de operaciones:
#   terraform init -backend-config="bucket=<bucket de estado>" -backend-config="prefix=wa-prd"
terraform {
  required_version = ">= 1.16.0"

  backend "gcs" {}

  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "8.9.0"
    }
  }
}

provider "google" {
  project = var.project_id
  region  = "europe-west1"
}

variable "project_id" {
  description = "Proyecto de Google Cloud del entorno. Se pasa al aplicar: export TF_VAR_project_id=..."
  type        = string
}

variable "meta_app_id" {
  description = "El id de la app de Meta (no es secreto). Se pasa al aplicar: export TF_VAR_meta_app_id=..."
  type        = string
}

variable "correo_alertas" {
  description = "Correo de las alertas. Se pasa al aplicar: export TF_VAR_correo_alertas=..."
  type        = string
}

variable "imagen" {
  description = "Imagen de la app por digest. Vacía hasta el primer despliegue: sin ella no se crea el servicio."
  type        = string
  default     = ""
}

variable "version_secretos" {
  description = "Versión de assistant-secrets que usa el servicio."
  type        = string
  default     = "1"
}

variable "version_negocios" {
  description = "Versión de assistant-businesses que usa el servicio."
  type        = string
  default     = "1"
}

variable "config_id_alta" {
  description = "El id de la configuración de Embedded Signup de la app de Meta. Con él, la página de alta (/alta) se enciende; vacío, no existe. Se pasa al aplicar: export TF_VAR_config_id_alta=..."
  type        = string
}

variable "claude_bedrock" {
  description = "Claude en Amazon Bedrock (Haiku 4.5, Irlanda, retención cero; infra/README.md, paso 19): la IA de los negocios desde que Pablo lo decidió el 31/10/2026. Apagado por defecto mientras la cuenta de AWS tenga la cuota del modelo a cero (1/11/2026: se encendió y los negocios recibieron la respuesta fija): el día que la prueba del paso 9 de infra/aws/bedrock/README.md conteste, este default pasa a true y gemini_vertex a false en un commit, y 19.2 es un despliegue normal. Un despliegue rutinario no puede dejar a los negocios sin IA."
  type        = bool
  default     = false
}

variable "claude_bedrock_role_arn" {
  description = "El ARN del rol de AWS que asume el asistente: la salida role_arn de infra/aws/bedrock. Se pasa al aplicar: export TF_VAR_claude_bedrock_role_arn=..."
  type        = string
}

variable "claude_bedrock_model" {
  description = "El modelo de Claude en Bedrock: el regional de Irlanda (en bedrock-mantle, el nombre sin prefijo es «una sola región», donde está la retención cero). Su perfil de la UE, eu.anthropic.claude-haiku-4-5, solo tras fijar la retención cero en las otras regiones (infra/aws/bedrock/README.md, paso 9)."
  type        = string
  default     = "anthropic.claude-haiku-4-5"
}

variable "gemini_vertex" {
  description = "Gemini en Vertex. Encendido mientras Bedrock no pueda contestar (ver claude_bedrock); el día que Bedrock funcione, apagado (decidido por Pablo el 31/10/2026: la retención por abuso de Gemini es lo que se quería evitar), y se enciende solo para volver atrás si Bedrock fallara (paso 19.4)."
  type        = bool
  default     = true

  # Claude en Vertex va apagado en prd (abajo): sin Bedrock ni Gemini el asistente no tendría IA y no arrancaría. Mejor
  # que lo pare el plan que una revisión de Cloud Run que no arranca.
  validation {
    condition     = var.gemini_vertex || var.claude_bedrock
    error_message = "Sin Claude en Bedrock ni Gemini el asistente se queda sin IA (Claude en Vertex va apagado en prd): para apagar Bedrock, enciende Gemini (export TF_VAR_gemini_vertex=true)."
  }
}

# Preparado el 24/10/2026 para la demo pública de pablocoviza.com (docs/pendientes.md, «Demo pública»), igual
# que staging. Sin aplicar: antes, las decisiones de Pablo de esa lista.
module "datos" {
  source     = "../../modulos/datos"
  project_id = var.project_id
}

module "servicio" {
  source             = "../../modulos/servicio"
  project_id         = var.project_id
  entorno            = "prd"
  base_datos         = module.datos.base_datos
  imagen             = var.imagen
  version_secretos   = var.version_secretos
  version_negocios   = var.version_negocios
  proteccion_borrado = true
  # El webhook de Meta llama sin credenciales de Google. Hasta el borde (E1b), run.app.
  publico = true
  # El chat de la web de Pablo (docs/pendientes.md, «Chat en pablocoviza.com»): vive en prd, con la demo.
  chat_web = true
  # Su micrófono (docs/pendientes.md, «Español e inglés, por texto y por audio», tanda B; decidido por Pablo el 12/12/2026).
  chat_web_audio = true
  # Claude Haiku 5.5 en Vertex (europe-west1) como primer eslabón y Gemini de respaldo (decidido por Pablo el 12/11/2026).
  # Encendido el 22/11/2026: Google concedió en prd 60 peticiones, 600.000 tokens de entrada y 30.000 de salida por
  # minuto (leído en Cloud Quotas), y la prueba del paso 5 de infra/vertex.md contestó 200 en prd.
  claude_vertex = true
  # La IA de los negocios: Claude Haiku 4.5 en Bedrock (Irlanda, retención cero), y Gemini apagado (decidido por Pablo el
  # 31/10/2026). El rol de AWS y el paso a paso, en infra/aws/bedrock y en el paso 19 de infra/README.md.
  claude_bedrock          = var.claude_bedrock
  claude_bedrock_role_arn = var.claude_bedrock_role_arn
  claude_bedrock_model    = var.claude_bedrock_model
  gemini_vertex           = var.gemini_vertex
  # Los avisos al negocio y a Pablo salen por correo (Scaleway): el traspaso a persona, el retraso, la IA caída y el
  # corte del presupuesto no sirven de nada en el log. Necesita los datos del correo en assistant-secrets (paso 14).
  correo = true
  # El alta de un negocio con Embedded Signup (T2 del plan, docs/plan-recepcionista.md): la página /alta, encendida
  # en cuanto hay configuración de Embedded Signup (paso 15).
  alta           = var.config_id_alta != ""
  meta_app_id    = var.meta_app_id
  config_id_alta = var.config_id_alta
  # Los recordatorios de cita (T6, docs/recordatorios.md): Cloud Scheduler llama al tick entre las 18:00 y las 21:00.
  # Solo mandan algo los negocios con reminders en su ficha (la plantilla aprobada en su cuenta de WhatsApp).
  recordatorios = true
  # El panel del negocio (T5, docs/panel-negocio.md): GET /panel en run.app mientras no haya dominio; el enlace llega al
  # correo de avisos de cada negocio. Necesita la clave de los enlaces en assistant-secrets (paso 17).
  panel = true
  # Las notas de voz (docs/voz/03-diseno.md, 3.14): encendidas en producción para todos, negocios y demos, desde el
  # 13/11/2026. Ese día Pablo pidió por escrito encenderlas ya («el audio para todo: demos, pro, everything»), sin
  # esperar a que Google confirme por escrito que la multirregión eu de Speech-to-Text son solo países de la UE (la
  # pregunta sigue mandada; decisión 12 del diseño). A un negocio se le apaga con infra/scripts/voz-entrante.sh (off).
  voz            = true
  voz_para_todos = true
}

module "observabilidad" {
  source         = "../../modulos/observabilidad"
  project_id     = var.project_id
  correo_alertas = var.correo_alertas
}

output "canal_correo_verificacion" {
  description = "Estado de verificación del canal de correo de las alertas: UNVERIFIED significa que no avisa."
  value       = module.observabilidad.canal_correo_verificacion
}

output "url" {
  description = "URL pública de wa-entrada. Vacía mientras no hay imagen."
  value       = module.servicio.url
}
