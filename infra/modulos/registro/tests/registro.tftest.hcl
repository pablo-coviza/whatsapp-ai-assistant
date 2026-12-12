# terraform test, sin credenciales: el proveedor es un mock y no llama a Google.

mock_provider "google" {}

variables {
  project_id = "acme-ops-test"
  lectores = {
    stg = "123456789"
  }
}

run "repositorio_en_europa" {
  command = apply

  assert {
    condition     = google_artifact_registry_repository.imagenes.location == "europe" && google_artifact_registry_repository.imagenes.format == "DOCKER"
    error_message = "Repositorio Docker en la multirregión europe."
  }

  assert {
    condition     = output.ruta_imagenes == "europe-docker.pkg.dev/acme-ops-test/asistente"
    error_message = "Ruta de las imágenes distinta de la que usa cloudbuild.yaml."
  }

  assert {
    condition     = google_artifact_registry_repository.imagenes.cleanup_policy_dry_run == false && length(google_artifact_registry_repository.imagenes.cleanup_policies) == 2
    error_message = "La limpieza se aplica de verdad: conservar las 10 últimas y borrar las de más de 90 días."
  }
}

run "solo_sa_build_escribe" {
  command = apply

  assert {
    condition     = google_artifact_registry_repository_iam_member.build_escribe.role == "roles/artifactregistry.writer" && google_artifact_registry_repository_iam_member.build_escribe.member == "serviceAccount:${google_service_account.build.email}"
    error_message = "Solo sa-build escribe imágenes."
  }

  assert {
    condition     = google_storage_bucket.fuentes.location == "europe-west1" && google_storage_bucket.fuentes.public_access_prevention == "enforced"
    error_message = "Bucket de fuentes en europe-west1 y sin acceso público."
  }
}

run "cloud_run_de_cada_entorno_lee" {
  command = apply

  assert {
    condition     = google_artifact_registry_repository_iam_member.cloud_run_lee["stg"].member == "serviceAccount:service-123456789@serverless-robot-prod.iam.gserviceaccount.com"
    error_message = "El agente de Cloud Run de stg lee el repositorio."
  }

  assert {
    condition     = google_artifact_registry_repository_iam_member.cloud_run_lee["stg"].role == "roles/artifactregistry.reader"
    error_message = "Solo lectura."
  }
}

run "el_lector_es_un_numero" {
  command = plan

  variables {
    lectores = {
      stg = "acme-wa-stg"
    }
  }

  expect_failures = [var.lectores]
}
