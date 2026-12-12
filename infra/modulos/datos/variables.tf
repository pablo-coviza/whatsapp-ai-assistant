variable "project_id" {
  description = "Proyecto del entorno (acme-wa-stg o acme-wa-prd)."
  type        = string
}

variable "ubicacion" {
  description = "Ubicación de la base: eur3 escribe en europe-west1 y europe-west4."
  type        = string
  default     = "eur3"
}
