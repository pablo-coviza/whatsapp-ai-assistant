# Imágenes de la aplicación, en acme-ops (arquitectura 9.1 y 9.3):
# - repositorio Docker en la multirregión europe;
# - cuenta sa-build: la única que escribe en él. Cloud Build la usa porque se
#   le pasa en cada build; sin ella usaría la cuenta por defecto de Compute,
#   que la arquitectura no permite (5.5);
# - bucket de fuentes en europe-west1: el zip que sube gcloud y el SBOM de cada
#   imagen. Sin él, gcloud crearía uno a su manera.
# - lectura del repositorio para el agente de servicio de Cloud Run de cada
#   entorno: sin ella, Cloud Run no puede bajar la imagen de otro proyecto.

resource "google_project_service" "apis" {
  for_each = toset(["artifactregistry.googleapis.com", "cloudbuild.googleapis.com", "iam.googleapis.com"])

  project            = var.project_id
  service            = each.value
  disable_on_destroy = false
}

# Se despliega siempre por digest, nunca por etiqueta, así que las etiquetas no
# hace falta bloquearlas. Con etiquetas inmutables, la limpieza no puede borrar
# las imágenes etiquetadas y se acumularía una por build (documentación de
# Artifact Registry, 18/10/2026).
resource "google_artifact_registry_repository" "imagenes" {
  depends_on = [google_project_service.apis]

  project       = var.project_id
  location      = var.ubicacion
  repository_id = var.repositorio
  format        = "DOCKER"
  description   = "Imágenes de la aplicación. Se despliegan por digest."

  docker_config {
    immutable_tags = false
  }

  cleanup_policy_dry_run = false

  # Una política de conservar gana a una de borrar: las 10 más recientes se
  # quedan siempre, aunque tengan más de 90 días.
  cleanup_policies {
    id     = "conservar-las-10-ultimas"
    action = "KEEP"
    most_recent_versions {
      keep_count = 10
    }
  }

  cleanup_policies {
    id     = "borrar-las-viejas"
    action = "DELETE"
    condition {
      tag_state  = "ANY"
      older_than = "7776000s"
    }
  }
}

resource "google_service_account" "build" {
  depends_on = [google_project_service.apis]

  project      = var.project_id
  account_id   = "sa-build"
  display_name = "Cloud Build: construye y sube las imágenes"
}

resource "google_artifact_registry_repository_iam_member" "build_escribe" {
  project    = var.project_id
  location   = google_artifact_registry_repository.imagenes.location
  repository = google_artifact_registry_repository.imagenes.name
  role       = "roles/artifactregistry.writer"
  member     = "serviceAccount:${google_service_account.build.email}"
}

# Con una cuenta propia, Cloud Build solo guarda los logs en Cloud Logging del
# proyecto (options.logging: CLOUD_LOGGING_ONLY en cloudbuild.yaml).
resource "google_project_iam_member" "build_logs" {
  project = var.project_id
  role    = "roles/logging.logWriter"
  member  = "serviceAccount:${google_service_account.build.email}"
}

resource "google_storage_bucket" "fuentes" {
  project                     = var.project_id
  name                        = "${var.project_id}-build-fuentes"
  location                    = var.region
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"

  # El zip y el SBOM se guardan 30 días; la imagen ya lleva el commit.
  lifecycle_rule {
    condition {
      age = 30
    }
    action {
      type = "Delete"
    }
  }
}

resource "google_storage_bucket_iam_member" "build_fuentes" {
  bucket = google_storage_bucket.fuentes.name
  role   = "roles/storage.objectUser"
  member = "serviceAccount:${google_service_account.build.email}"
}

resource "google_artifact_registry_repository_iam_member" "cloud_run_lee" {
  for_each = var.lectores

  project    = var.project_id
  location   = google_artifact_registry_repository.imagenes.location
  repository = google_artifact_registry_repository.imagenes.name
  role       = "roles/artifactregistry.reader"
  member     = "serviceAccount:service-${each.value}@serverless-robot-prod.iam.gserviceaccount.com"
}
