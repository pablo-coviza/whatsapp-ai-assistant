# La aplicación en Cloud Run, escalón E0 (arquitectura 2.1, 5.2 y 12): un solo
# servicio público en run.app que recibe el webhook de Meta y atiende el
# mensaje. Se llama wa-entrada para que la URL que se da a Meta no cambie cuando
# en E1a el trabajo pase a wa-trabajador.
#
# Terraform crea los secretos vacíos: sus valores los añade Pablo en Cloud Shell
# (infra/README.md, paso 8) y aquí solo se fija su versión. El servicio no se
# crea hasta que hay imagen.

locals {
  # Un secreto por fichero, cada uno en su carpeta: Cloud Run no deja montar
  # dos secretos en la misma ruta. Rutas y nombres, los de application.yml.
  secretos = {
    secretos = { secreto = "assistant-secrets", carpeta = "/secrets", fichero = "assistant-secrets.yml", version = var.version_secretos }
    negocios = { secreto = "assistant-businesses", carpeta = "/negocios", fichero = "assistant-businesses.yml", version = var.version_negocios }
  }

  # Las variables que la app lee de application.yml (CloudRunEnvTest comprueba
  # que existen allí). SPRING_LIFECYCLE_TIMEOUTPERSHUTDOWNPHASE deja el cierre
  # ordenado dentro de los 10 s que da Cloud Run tras el SIGTERM.
  entorno = {
    SPRING_PROFILES_ACTIVE                   = "gcp"
    SPRING_LIFECYCLE_TIMEOUTPERSHUTDOWNPHASE = "9s"
    GCP_PROJECT                              = var.project_id
    ASSISTANT_ENV                            = var.entorno
    WHATSAPP_API_BASE_URL                    = var.whatsapp_api_base_url
    WEB_CHAT_ENABLED                         = tostring(var.chat_web)
    WEB_CHAT_AUDIO_ENABLED                   = tostring(var.chat_web_audio)
    CLAUDE_VERTEX_ENABLED                    = tostring(var.claude_vertex)
    GEMINI_VERTEX_ENABLED                    = tostring(var.gemini_vertex)
    CLAUDE_BEDROCK_ENABLED                   = tostring(var.claude_bedrock)
    CLAUDE_BEDROCK_ROLE_ARN                  = var.claude_bedrock_role_arn
    CLAUDE_BEDROCK_MODEL                     = var.claude_bedrock_model
    CLAUDE_BEDROCK_AUDIENCE                  = local.bedrock_audience
    ASSISTANT_EMAIL_ENABLED                  = tostring(var.correo)
    ASSISTANT_VOICE_ENABLED                  = tostring(var.voz)
    ASSISTANT_VOICE_DEFAULT_ON               = tostring(var.voz_para_todos)
    SIGNUP_ENABLED                           = tostring(var.alta)
    META_APP_ID                              = var.meta_app_id
    META_SIGNUP_CONFIG_ID                    = var.config_id_alta
    TICK_ENABLED                             = tostring(var.recordatorios)
    TICK_AUDIENCE                            = local.tick_audience
    TICK_CALLER                              = try(google_service_account.tick[0].email, "")
    PANEL_ENABLED                            = tostring(var.panel)
    PANEL_HOST                               = var.panel_host
  }

  # La audiencia del token OIDC del tick: la pone Cloud Scheduler al firmarlo y la comprueba la app.
  tick_audience = "${var.nombre}-tick"

  # La audiencia del token de Google que la app cambia por credenciales de AWS (plan B de la IA, Claude en Bedrock):
  # la misma que fija la confianza del rol de infra/aws/bedrock (variable audience, wa-entrada-bedrock). Va en un
  # local y no dentro de entorno porque CloudRunEnvTest lee ese bloque hasta la primera llave que cierra.
  bedrock_audience = "${var.nombre}-bedrock"
}

resource "google_project_service" "apis" {
  for_each = toset(["run.googleapis.com", "secretmanager.googleapis.com", "iam.googleapis.com", "aiplatform.googleapis.com", "cloudscheduler.googleapis.com", "speech.googleapis.com"])

  project            = var.project_id
  service            = each.value
  disable_on_destroy = false
}

# Nunca la cuenta por defecto de Compute (arquitectura 5.5).
resource "google_service_account" "app" {
  depends_on = [google_project_service.apis]

  project      = var.project_id
  account_id   = "sa-${var.nombre}"
  display_name = "Cloud Run ${var.nombre}: identidad de la aplicación"
}

# Solo el permiso de llamar a los modelos: es el que piden Claude y Gemini en
# Vertex (documentación de modelos de terceros, 18/10/2026). Nada de
# roles/aiplatform.user, que da mucho más.
resource "google_project_iam_custom_role" "vertex_predict" {
  depends_on = [google_project_service.apis]

  project     = var.project_id
  role_id     = "asistenteVertexPredict"
  title       = "Asistente: llamar a los modelos de Vertex"
  description = "Solo aiplatform.endpoints.predict, para rawPredict y generateContent."
  permissions = ["aiplatform.endpoints.predict"]
}

resource "google_project_iam_member" "app_vertex" {
  project = var.project_id
  role    = google_project_iam_custom_role.vertex_predict.id
  member  = "serviceAccount:${google_service_account.app.email}"
}

# Las notas de voz (docs/voz/03-diseno.md): solo el permiso de transcribir, que es el que comprueba el método
# recognize de Speech-to-Text V2 (referencia de la API y página de permisos de IAM, 12/11/2026). Nada de
# roles/speech.client, que además deja leer reconocedores, frases y operaciones.
resource "google_project_iam_custom_role" "speech_recognize" {
  depends_on = [google_project_service.apis]

  project     = var.project_id
  role_id     = "asistenteSpeechRecognize"
  title       = "Asistente: transcribir notas de voz"
  description = "Solo speech.recognizers.recognize, para transcribir con Chirp 3."
  permissions = ["speech.recognizers.recognize"]
}

resource "google_project_iam_member" "app_speech" {
  project = var.project_id
  role    = google_project_iam_custom_role.speech_recognize.id
  member  = "serviceAccount:${google_service_account.app.email}"
}

# Firestore, solo en la base de la aplicación (condición documentada por
# Firestore: resource.name de la base).
resource "google_project_iam_member" "app_firestore" {
  project = var.project_id
  role    = "roles/datastore.user"
  member  = "serviceAccount:${google_service_account.app.email}"

  condition {
    title      = "solo-${var.base_datos}"
    expression = "resource.name == \"projects/${var.project_id}/databases/${var.base_datos}\""
  }
}

# Replicados solo en la UE. Cloud Run no admite secretos regionales.
resource "google_secret_manager_secret" "app" {
  for_each   = local.secretos
  depends_on = [google_project_service.apis]

  project   = var.project_id
  secret_id = each.value.secreto

  replication {
    user_managed {
      replicas {
        location = "europe-west1"
      }
      replicas {
        location = "europe-west4"
      }
    }
  }
}

resource "google_secret_manager_secret_iam_member" "app_lee" {
  for_each = local.secretos

  project   = var.project_id
  secret_id = google_secret_manager_secret.app[each.key].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.app.email}"
}

# Las altas con Embedded Signup (infra/README.md, paso 15): cada alta es una versión nueva de este secreto, con el
# token y el PIN del negocio, que alta-negocio-prd.sh pasa a assistant-secrets. La app solo puede añadir versiones:
# ni leerlas ni borrarlas. No se monta en el servicio.
resource "google_secret_manager_secret" "altas" {
  depends_on = [google_project_service.apis]

  project   = var.project_id
  secret_id = "altas"

  replication {
    user_managed {
      replicas {
        location = "europe-west1"
      }
      replicas {
        location = "europe-west4"
      }
    }
  }
}

resource "google_secret_manager_secret_iam_member" "app_anade_altas" {
  project   = var.project_id
  secret_id = google_secret_manager_secret.altas.secret_id
  role      = "roles/secretmanager.secretVersionAdder"
  member    = "serviceAccount:${google_service_account.app.email}"
}

resource "google_cloud_run_v2_service" "app" {
  count = var.imagen == "" ? 0 : 1

  depends_on = [
    google_project_iam_member.app_vertex,
    google_project_iam_member.app_firestore,
    google_secret_manager_secret_iam_member.app_lee,
  ]

  project             = var.project_id
  name                = var.nombre
  location            = var.region
  ingress             = "INGRESS_TRAFFIC_ALL"
  deletion_protection = var.proteccion_borrado

  # Público sin pasar por IAM solo si el entorno lo pide (var.publico): el
  # webhook de Meta no se autentica con Google, y la política de dominio de la
  # organización no deja dar run.invoker a allUsers. La seguridad está en la
  # app: firma HMAC antes de leer el cuerpo y 401 si falta (arquitectura 4.1).
  invoker_iam_disabled = var.publico

  # A nivel de servicio, como recomienda Cloud Run: cambia sin revisión nueva.
  scaling {
    min_instance_count = var.min_instancias
    max_instance_count = var.max_instancias
  }

  template {
    service_account                  = google_service_account.app.email
    timeout                          = "10s"
    max_instance_request_concurrency = 40
    # Arranca más rápido desde cero, que es lo habitual con poco tráfico.
    execution_environment = "EXECUTION_ENVIRONMENT_GEN1"

    containers {
      image = var.imagen

      ports {
        container_port = 8080
      }

      # CPU siempre asignada: la app atiende el mensaje después de devolver el
      # 200 a Meta, y sin CPU ese trabajo se congelaría (arquitectura 3.1).
      resources {
        limits = {
          cpu    = "1"
          memory = var.memoria
        }
        cpu_idle          = false
        startup_cpu_boost = true
      }

      dynamic "env" {
        for_each = local.entorno
        content {
          name  = env.key
          value = env.value
        }
      }

      dynamic "volume_mounts" {
        for_each = local.secretos
        content {
          name       = volume_mounts.key
          mount_path = volume_mounts.value.carpeta
        }
      }

      # Hasta dos minutos para arrancar: en local tarda unos 6 s, y con 1 vCPU
      # y poco tráfico puede tardar bastante más.
      startup_probe {
        period_seconds    = 5
        timeout_seconds   = 3
        failure_threshold = 24
        http_get {
          path = "/actuator/health/readiness"
          port = 8080
        }
      }

      liveness_probe {
        period_seconds    = 30
        timeout_seconds   = 5
        failure_threshold = 3
        http_get {
          path = "/actuator/health/liveness"
          port = 8080
        }
      }
    }

    dynamic "volumes" {
      for_each = local.secretos
      content {
        name = volumes.key
        secret {
          secret = google_secret_manager_secret.app[volumes.key].secret_id
          items {
            path    = volumes.value.fichero
            version = volumes.value.version
          }
        }
      }
    }
  }
}

# La cuenta con la que Cloud Scheduler firma el token del tick de los recordatorios (docs/recordatorios.md). Sin
# ningún permiso en el proyecto: el servicio es público y la app comprueba el token (firma de Google, audiencia y
# esta cuenta), no IAM.
resource "google_service_account" "tick" {
  count      = var.recordatorios ? 1 : 0
  depends_on = [google_project_service.apis]

  project      = var.project_id
  account_id   = "sa-${var.nombre}-tick"
  display_name = "Cloud Scheduler: el tick de los recordatorios de ${var.nombre}"
}

# A las 18:00, 19:00 y 20:00 de Madrid: el recordatorio sale el día antes a las 18:00 y, si el tick de las 18:00 no
# llega, en el siguiente, hasta las 21:00 (ReminderSettings). Tres veces y no cada diez minutos (decidido por Pablo el
# 5/11/2026, Tramo 4, 28): cada tick despierta el servicio, y con uno cada diez minutos estaba encendido unas tres
# horas cada tarde. Una sola tarea y no una por hora elegida: Cloud Scheduler da tres gratis por cuenta de
# facturación. Con un token OIDC de la cuenta del tick y la audiencia que comprueba la app. Solo existe con imagen,
# como el servicio.
resource "google_cloud_scheduler_job" "tick" {
  count      = var.recordatorios && var.imagen != "" ? 1 : 0
  depends_on = [google_project_service.apis]

  project          = var.project_id
  region           = var.region
  name             = "${var.nombre}-tick"
  description      = "El tick de los recordatorios de cita del asistente"
  schedule         = "0 18-20 * * *"
  time_zone        = "Europe/Madrid"
  attempt_deadline = "60s"

  retry_config {
    retry_count = 1
  }

  http_target {
    http_method = "POST"
    uri         = "${google_cloud_run_v2_service.app[0].uri}/internal/tick"

    oidc_token {
      service_account_email = google_service_account.tick[0].email
      audience              = local.tick_audience
    }
  }
}
