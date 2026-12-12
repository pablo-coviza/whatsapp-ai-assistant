variable "project_id" {
  description = "Proyecto de operaciones (acme-ops)."
  type        = string
}

variable "region" {
  description = "Región del bucket de fuentes y de los builds."
  type        = string
  default     = "europe-west1"
}

variable "ubicacion" {
  description = "Ubicación del repositorio de imágenes."
  type        = string
  default     = "europe"
}

variable "repositorio" {
  description = "Nombre del repositorio de imágenes."
  type        = string
  default     = "asistente"
}

variable "lectores" {
  description = "Número de proyecto de cada entorno cuyo Cloud Run baja imágenes de aquí, por nombre de entorno."
  type        = map(string)

  validation {
    condition     = alltrue([for n in values(var.lectores) : can(regex("^[0-9]+$", n))])
    error_message = "Cada lector es un número de proyecto, no su id."
  }
}
