variable "project_id" {
  description = "Proyecto del entorno (acme-wa-stg o acme-wa-prd)."
  type        = string
}

variable "region" {
  description = "Región de los buckets de logs y del conjunto enlazado."
  type        = string
  default     = "europe-west1"
}

variable "retencion_eventos_dias" {
  description = "Días que se guardan los eventos (resumen anual y SLO mensuales)."
  type        = number
  default     = 400
}

variable "retencion_app_dias" {
  description = "Días que se guardan los logs de la aplicación."
  type        = number
  default     = 30
}

variable "correo_alertas" {
  description = "Correo al que llegan las alertas. Sin valor por defecto: se pasa al aplicar (TF_VAR_correo_alertas)."
  type        = string
}
