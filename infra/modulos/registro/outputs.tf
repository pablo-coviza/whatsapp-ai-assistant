output "ruta_imagenes" {
  description = "Prefijo de las imágenes: <ruta>/<servicio>:<commit>."
  value       = "${var.ubicacion}-docker.pkg.dev/${var.project_id}/${google_artifact_registry_repository.imagenes.repository_id}"
}

output "cuenta_build" {
  description = "Cuenta con la que corre cada build."
  value       = google_service_account.build.email
}

output "bucket_fuentes" {
  description = "Bucket del zip que sube gcloud y de los SBOM."
  value       = google_storage_bucket.fuentes.name
}

output "repositorio_imagenes" {
  description = "El repositorio de imágenes, para dar permisos sobre él desde otros módulos (infra/modulos/despliegue)."
  value = {
    ubicacion = google_artifact_registry_repository.imagenes.location
    nombre    = google_artifact_registry_repository.imagenes.name
  }
}
