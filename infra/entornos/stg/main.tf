# Entorno stg. El estado va en un bucket del proyecto de operaciones:
#   terraform init -backend-config="bucket=<bucket de estado>" -backend-config="prefix=wa-stg"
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

variable "correo_alertas" {
  description = "Correo de las alertas. Se pasa al aplicar: export TF_VAR_correo_alertas=..."
  type        = string
}

variable "imagen" {
  description = "Imagen de la app por digest. Vacía hasta el primer build; después, la desplegada (infra/scripts/desplegado-stg.sh)."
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

module "datos" {
  source     = "../../modulos/datos"
  project_id = var.project_id
}

module "servicio" {
  source             = "../../modulos/servicio"
  project_id         = var.project_id
  entorno            = "stg"
  base_datos         = module.datos.base_datos
  imagen             = var.imagen
  version_secretos   = var.version_secretos
  version_negocios   = var.version_negocios
  proteccion_borrado = true
  # El webhook de Meta llama sin credenciales de Google.
  publico = true
  # Las notas de voz (docs/voz/03-diseno.md, 3.14): encendidas para todos, como en producción desde el 13/11/2026. A un
  # negocio se le apaga con infra/scripts/voz-entrante.sh (off).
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
