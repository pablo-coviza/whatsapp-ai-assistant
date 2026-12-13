# terraform test, sin credenciales: el proveedor es un mock y no llama a Google.

mock_provider "google" {}

variables {
  project_id = "acme-wa-test"
  entorno    = "stg"
  base_datos = "(default)"
}

run "sin_imagen_no_hay_servicio" {
  command = apply

  assert {
    condition     = length(google_cloud_run_v2_service.app) == 0
    error_message = "Sin imagen no se crea el servicio: los secretos aún no tienen versión."
  }

  assert {
    condition     = length(google_secret_manager_secret.app) == 2
    error_message = "Los dos secretos existen antes que el servicio, para añadirles la versión."
  }
}

run "servicio_publico_y_siempre_con_cpu" {
  command = apply

  variables {
    imagen  = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    publico = true
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].name == "wa-entrada" && google_cloud_run_v2_service.app[0].location == "europe-west1"
    error_message = "El servicio es wa-entrada, en europe-west1."
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].invoker_iam_disabled && google_cloud_run_v2_service.app[0].ingress == "INGRESS_TRAFFIC_ALL"
    error_message = "wa-entrada es público: Meta llama sin credenciales de Google."
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].template[0].containers[0].resources[0].cpu_idle == false
    error_message = "CPU siempre asignada: el mensaje se atiende después de devolver el 200."
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].scaling[0].min_instance_count == 0 && google_cloud_run_v2_service.app[0].scaling[0].max_instance_count == 5
    error_message = "Sin tráfico real, mínimo 0; máximo 5."
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].template[0].service_account == google_service_account.app.email
    error_message = "La revisión corre con sa-wa-entrada, nunca con la cuenta por defecto."
  }

  assert {
    condition     = google_service_account.app.account_id == "sa-wa-entrada"
    error_message = "La cuenta se llama sa-<servicio>."
  }

  assert {
    condition = {
      for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : e.name => e.value
      } == {
      SPRING_PROFILES_ACTIVE                   = "gcp"
      SPRING_LIFECYCLE_TIMEOUTPERSHUTDOWNPHASE = "9s"
      GCP_PROJECT                              = "acme-wa-test"
      ASSISTANT_ENV                            = "stg"
      WHATSAPP_API_BASE_URL                    = "https://graph.facebook.com/v26.0"
      WEB_CHAT_ENABLED                         = "false"
      WEB_CHAT_AUDIO_ENABLED                   = "false"
      CLAUDE_VERTEX_ENABLED                    = "true"
      GEMINI_VERTEX_ENABLED                    = "true"
      CLAUDE_BEDROCK_ENABLED                   = "false"
      CLAUDE_BEDROCK_ROLE_ARN                  = ""
      CLAUDE_BEDROCK_MODEL                     = "anthropic.claude-haiku-4-5"
      CLAUDE_BEDROCK_AUDIENCE                  = "wa-entrada-bedrock"
      ASSISTANT_EMAIL_ENABLED                  = "false"
      ASSISTANT_VOICE_ENABLED                  = "false"
      ASSISTANT_VOICE_DEFAULT_ON               = "false"
      SIGNUP_ENABLED                           = "false"
      META_APP_ID                              = ""
      META_SIGNUP_CONFIG_ID                    = ""
      TICK_ENABLED                             = "false"
      TICK_AUDIENCE                            = "wa-entrada-tick"
      TICK_CALLER                              = ""
      PANEL_ENABLED                            = "false"
      PANEL_HOST                               = ""
    }
    error_message = "Variables de entorno distintas de las previstas."
  }

  assert {
    condition = toset([
      for v in google_cloud_run_v2_service.app[0].template[0].volumes : "${v.secret[0].secret}:${v.secret[0].items[0].path}:${v.secret[0].items[0].version}"
    ]) == toset(["assistant-secrets:assistant-secrets.yml:1", "assistant-businesses:assistant-businesses.yml:1"])
    error_message = "Cada secreto en su fichero y con la versión fijada."
  }

  assert {
    condition = toset([
      for m in google_cloud_run_v2_service.app[0].template[0].containers[0].volume_mounts : m.mount_path
    ]) == toset(["/secrets", "/negocios"])
    error_message = "Las carpetas de los secretos son las de application.yml."
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].template[0].containers[0].startup_probe[0].http_get[0].path == "/actuator/health/readiness"
    error_message = "El arranque se comprueba con la readiness de Spring."
  }
}

run "sin_publico_pasa_por_iam_y_no_se_borra" {
  command = apply

  variables {
    imagen = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].invoker_iam_disabled == false
    error_message = "Sin publico = true, el servicio exige IAM para invocarlo."
  }

  assert {
    condition     = google_cloud_run_v2_service.app[0].deletion_protection == true
    error_message = "Por defecto, Terraform no puede borrar el servicio."
  }
}

run "secretos_solo_en_la_ue" {
  command = apply

  assert {
    condition = alltrue([
      for s in google_secret_manager_secret.app :
      toset([for r in s.replication[0].user_managed[0].replicas : r.location]) == toset(["europe-west1", "europe-west4"])
    ])
    error_message = "Los secretos se replican solo en europe-west1 y europe-west4."
  }

  assert {
    condition     = alltrue([for m in google_secret_manager_secret_iam_member.app_lee : m.role == "roles/secretmanager.secretAccessor"])
    error_message = "La app lee cada secreto, uno a uno."
  }
}

run "permisos_minimos" {
  command = apply

  assert {
    condition     = google_project_iam_custom_role.vertex_predict.permissions == toset(["aiplatform.endpoints.predict"])
    error_message = "Para Vertex, solo el permiso de llamar a los modelos."
  }

  assert {
    condition     = google_project_iam_custom_role.speech_recognize.permissions == toset(["speech.recognizers.recognize"]) && google_project_iam_member.app_speech.member == "serviceAccount:${google_service_account.app.email}"
    error_message = "Para las notas de voz, solo el permiso de transcribir, y solo para la cuenta de la aplicación."
  }

  assert {
    condition     = contains(keys(google_project_service.apis), "speech.googleapis.com")
    error_message = "La API de Speech-to-Text se activa con el servicio."
  }

  assert {
    condition     = google_project_iam_member.app_firestore.condition[0].expression == "resource.name == \"projects/acme-wa-test/databases/(default)\""
    error_message = "Firestore, solo en la base de la aplicación."
  }
}

run "la_imagen_va_por_digest" {
  command = plan

  variables {
    imagen = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:latest"
  }

  expect_failures = [var.imagen]
}

run "la_version_del_secreto_se_fija" {
  command = plan

  variables {
    version_secretos = "latest"
  }

  expect_failures = [var.version_secretos]
}

run "la_version_de_negocios_se_fija" {
  command = plan

  variables {
    version_negocios = "latest"
  }

  expect_failures = [var.version_negocios]
}

# El alta con Embedded Signup (infra/README.md, paso 15).
run "alta_encendida_con_sus_ids" {
  command = apply

  variables {
    imagen         = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    alta           = true
    meta_app_id    = "1000000000000001"
    config_id_alta = "123456789012345"
  }

  assert {
    condition = {
      for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : e.name => e.value
      if contains(["SIGNUP_ENABLED", "META_APP_ID", "META_SIGNUP_CONFIG_ID"], e.name)
      } == {
      SIGNUP_ENABLED        = "true"
      META_APP_ID           = "1000000000000001"
      META_SIGNUP_CONFIG_ID = "123456789012345"
    }
    error_message = "Con el alta encendida, la app recibe el interruptor, el id de la app y el de la configuración."
  }

  assert {
    condition     = google_secret_manager_secret.altas.secret_id == "altas" && toset([for r in google_secret_manager_secret.altas.replication[0].user_managed[0].replicas : r.location]) == toset(["europe-west1", "europe-west4"])
    error_message = "El secreto altas existe, replicado solo en la UE."
  }

  assert {
    condition     = google_secret_manager_secret_iam_member.app_anade_altas.role == "roles/secretmanager.secretVersionAdder" && google_secret_manager_secret_iam_member.app_anade_altas.member == "serviceAccount:${google_service_account.app.email}"
    error_message = "La app solo puede añadir versiones al secreto altas: ni leerlas ni borrarlas."
  }

  assert {
    condition     = !contains([for v in google_cloud_run_v2_service.app[0].template[0].volumes : v.secret[0].secret], "altas")
    error_message = "El secreto altas no se monta en el servicio: lo lee alta-negocio-prd.sh."
  }
}

run "el_alta_necesita_sus_ids" {
  command = plan

  variables {
    alta = true
  }

  expect_failures = [var.alta]
}

run "el_id_de_la_app_son_cifras" {
  command = plan

  variables {
    meta_app_id = "app-pablo"
  }

  expect_failures = [var.meta_app_id]
}

run "recordatorios_con_su_cuenta_y_su_tick" {
  command = apply

  variables {
    imagen        = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    publico       = true
    recordatorios = true
  }

  assert {
    condition     = google_service_account.tick[0].account_id == "sa-wa-entrada-tick"
    error_message = "La cuenta del tick se llama sa-<servicio>-tick."
  }

  assert {
    condition     = google_cloud_scheduler_job.tick[0].schedule == "0 18-20 * * *" && google_cloud_scheduler_job.tick[0].time_zone == "Europe/Madrid"
    error_message = "El tick corre a las 18:00, 19:00 y 20:00 de Madrid (tres veces, no cada diez minutos)."
  }

  assert {
    condition     = google_cloud_scheduler_job.tick[0].http_target[0].oidc_token[0].audience == "wa-entrada-tick" && google_cloud_scheduler_job.tick[0].http_target[0].oidc_token[0].service_account_email == google_service_account.tick[0].email
    error_message = "El tick va con OIDC de la cuenta del tick y la audiencia que comprueba la app."
  }

  assert {
    condition     = endswith(google_cloud_scheduler_job.tick[0].http_target[0].uri, "/internal/tick") && google_cloud_scheduler_job.tick[0].http_target[0].http_method == "POST"
    error_message = "El tick es POST /internal/tick del servicio."
  }

  assert {
    condition     = contains([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : "${e.name}=${e.value}"], "TICK_ENABLED=true")
    error_message = "La app sabe que el tick está encendido."
  }

  assert {
    condition     = contains([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : "${e.name}=${e.value}"], "TICK_CALLER=${google_service_account.tick[0].email}")
    error_message = "La app sabe qué cuenta llama al tick."
  }
}

# El panel del negocio (docs/panel-negocio.md; infra/README.md, paso 17).
run "panel_encendido_con_su_host" {
  command = apply

  variables {
    imagen     = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    correo     = true
    panel      = true
    panel_host = "panel.example.com"
  }

  assert {
    condition = {
      for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : e.name => e.value
      if contains(["PANEL_ENABLED", "PANEL_HOST"], e.name)
      } == {
      PANEL_ENABLED = "true"
      PANEL_HOST    = "panel.example.com"
    }
    error_message = "Con el panel encendido, la app recibe el interruptor y el host."
  }
}

run "el_panel_sin_correo_no_se_puede_encender" {
  command = plan

  variables {
    imagen = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    panel  = true
  }

  expect_failures = [var.panel]
}

run "sin_recordatorios_no_hay_tick" {
  command = apply

  variables {
    imagen = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
  }

  assert {
    condition     = length(google_service_account.tick) == 0 && length(google_cloud_scheduler_job.tick) == 0
    error_message = "Sin recordatorios, ni cuenta ni trabajo de Cloud Scheduler."
  }
}

# El plan B de la IA, Claude en Amazon Bedrock (infra/README.md, paso 19; rol de AWS en infra/aws/bedrock): apagado por
# defecto, y la audiencia del token de Google es la que fija la confianza del rol.
run "bedrock_apagado_por_defecto_y_gemini_encendido" {
  command = plan

  assert {
    condition     = output.claude_bedrock == false && output.gemini_vertex == true
    error_message = "Sin pedirlo, Claude en Bedrock va apagado y Gemini, encendido."
  }
}

run "bedrock_encendido_con_su_rol" {
  command = apply

  variables {
    imagen                  = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    claude_bedrock          = true
    claude_bedrock_role_arn = "arn:aws:iam::123456789012:role/wa-entrada-bedrock"
  }

  assert {
    condition = {
      for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : e.name => e.value
      if startswith(e.name, "CLAUDE_BEDROCK_")
      } == {
      CLAUDE_BEDROCK_ENABLED  = "true"
      CLAUDE_BEDROCK_ROLE_ARN = "arn:aws:iam::123456789012:role/wa-entrada-bedrock"
      CLAUDE_BEDROCK_MODEL    = "anthropic.claude-haiku-4-5"
      CLAUDE_BEDROCK_AUDIENCE = "wa-entrada-bedrock"
    }
    error_message = "Con Bedrock encendido, la app recibe el interruptor, el rol, el modelo y la audiencia del rol."
  }

  assert {
    condition     = output.claude_bedrock == true
    error_message = "La salida dice que Bedrock está encendido."
  }

  assert {
    condition     = contains([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : "${e.name}=${e.value}"], "GEMINI_VERTEX_ENABLED=true")
    error_message = "Encender Bedrock no apaga Gemini: es un respaldo más, no un cambio."
  }
}

run "bedrock_sin_gemini_para_probarlo_a_solas" {
  command = apply

  variables {
    imagen                  = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    claude_bedrock          = true
    claude_bedrock_role_arn = "arn:aws:iam::123456789012:role/wa-entrada-bedrock"
    gemini_vertex           = false
  }

  assert {
    condition     = contains([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : "${e.name}=${e.value}"], "GEMINI_VERTEX_ENABLED=false")
    error_message = "Para la prueba de humo, Gemini se apaga con gemini_vertex = false."
  }
}

# La audiencia sigue al nombre del servicio, como el rol de infra/aws/bedrock (CloudRunEnvTest compara los dos).
run "la_audiencia_de_bedrock_sigue_al_nombre_del_servicio" {
  command = apply

  variables {
    imagen = "europe-docker.pkg.dev/acme-ops/asistente/otro:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    nombre = "otro"
  }

  assert {
    condition     = contains([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : "${e.name}=${e.value}"], "CLAUDE_BEDROCK_AUDIENCE=otro-bedrock")
    error_message = "La audiencia es <nombre>-bedrock."
  }
}

run "bedrock_sin_rol_no_se_puede_encender" {
  command = plan

  variables {
    claude_bedrock = true
  }

  expect_failures = [var.claude_bedrock_role_arn]
}

run "el_rol_de_aws_es_un_arn_de_iam" {
  command = plan

  variables {
    claude_bedrock_role_arn = "<la cuenta de AWS>"
  }

  expect_failures = [var.claude_bedrock_role_arn]
}

run "el_modelo_de_bedrock_no_sale_de_la_ue" {
  command = plan

  variables {
    claude_bedrock_model = "us.anthropic.claude-haiku-4-5"
  }

  expect_failures = [var.claude_bedrock_model]
}

run "el_perfil_de_la_ue_es_un_modelo_valido" {
  command = plan

  variables {
    claude_bedrock_model = "eu.anthropic.claude-haiku-4-5"
  }

  assert {
    condition     = output.claude_bedrock == false
    error_message = "El perfil de la UE (eu.anthropic...) pasa la validación: el rol lo permite, es la alternativa al regional."
  }
}

run "las_notas_de_voz_se_encienden_con_su_variable" {
  command = apply

  variables {
    imagen = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    voz    = true
  }

  assert {
    condition     = one([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : e.value if e.name == "ASSISTANT_VOICE_ENABLED"]) == "true"
    error_message = "Con voz = true, el servicio arranca con ASSISTANT_VOICE_ENABLED a true."
  }

  assert {
    condition     = one([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : e.value if e.name == "ASSISTANT_VOICE_DEFAULT_ON"]) == "false"
    error_message = "Encender la voz no la enciende para todos: eso es voz_para_todos."
  }
}

run "la_voz_para_todos_va_con_su_variable" {
  command = apply

  variables {
    imagen         = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
    voz            = true
    voz_para_todos = true
  }

  assert {
    condition     = one([for e in google_cloud_run_v2_service.app[0].template[0].containers[0].env : e.value if e.name == "ASSISTANT_VOICE_DEFAULT_ON"]) == "true"
    error_message = "Con voz_para_todos = true, el servicio arranca con ASSISTANT_VOICE_DEFAULT_ON a true."
  }
}
