# Observabilidad de un entorno (arquitectura 6.3 y 6.4, opción A):
# - bucket eventos: las líneas del logger asistente.eventos, 400 días, con Log
#   Analytics y conjunto enlazado en BigQuery;
# - bucket app: el resto de logs de la aplicación, 30 días, en la región;
# - _Default redirigido al bucket app y sin las líneas de eventos, para que
#   cada línea se guarde una sola vez;
# - métricas basadas en logs sobre el bucket eventos, desde metricas.json. El
#   test LogMetricsCatalogTest comprueba ese catálogo contra los JSON Schema
#   de los eventos: etiquetas solo de listas cerradas y presupuesto de series.

locals {
  # Las mismas líneas van al bucket eventos y salen de _Default.
  filtro_eventos = "jsonPayload.logger=\"asistente.eventos\" AND jsonPayload.evento:*"

  # Lo que _Default no lleva de serie: los registros de auditoría que ya
  # guarda _Required (filtro de la documentación de Cloud Logging, 17/10/2026).
  filtro_default = join(" AND ", [
    "NOT LOG_ID(\"cloudaudit.googleapis.com/activity\")",
    "NOT LOG_ID(\"externalaudit.googleapis.com/activity\")",
    "NOT LOG_ID(\"cloudaudit.googleapis.com/system_event\")",
    "NOT LOG_ID(\"externalaudit.googleapis.com/system_event\")",
    "NOT LOG_ID(\"cloudaudit.googleapis.com/access_transparency\")",
    "NOT LOG_ID(\"externalaudit.googleapis.com/access_transparency\")",
  ])

  # Las peticiones del navegador al chat de la web, al despertador que lo precede y a la página de alta: Cloud Run
  # guarda en su registro de peticiones la IP de quien llama (httpRequest.remoteIp), y la privacidad de
  # pablocoviza.com dice que de esas visitas no se guarda la IP. Se quedan fuera del bucket (arquitectura 7, riesgo
  # «IP del cliente»). Lo que hace falta medir de esas peticiones ya va en los eventos chat_web y alta, sin IP.
  # La ruta del micrófono del chat es /web/chat-audio para que «/web/chat» también la cubra, sin tocar este filtro.
  filtro_peticiones_navegador = join(" AND ", [
    "LOG_ID(\"run.googleapis.com/requests\")",
    "(httpRequest.requestUrl:\"/web/chat\" OR httpRequest.requestUrl:\"/actuator/health\" OR httpRequest.requestUrl:\"/alta\" OR httpRequest.requestUrl:\"/panel\")",
  ])

  catalogo = jsondecode(file("${path.module}/metricas.json"))
  metricas = { for m in local.catalogo.metricas : m.nombre => m }
}

# Las APIs que usa el módulo (BigQuery, por el conjunto enlazado; Monitoring,
# para leer las métricas), declaradas por si el proyecto no las trae activadas.
# Quitar el módulo no las desactiva.
resource "google_project_service" "apis" {
  for_each = toset(["logging.googleapis.com", "bigquery.googleapis.com", "monitoring.googleapis.com"])

  project            = var.project_id
  service            = each.value
  disable_on_destroy = false
}

resource "google_logging_project_bucket_config" "eventos" {
  depends_on = [google_project_service.apis]

  project          = var.project_id
  location         = var.region
  bucket_id        = "eventos"
  description      = "Eventos v1 del asistente (docs/eventos-v1.md), sin texto ni teléfonos."
  retention_days   = var.retencion_eventos_dias
  enable_analytics = true
  deletion_policy  = "PREVENT"
}

resource "google_logging_linked_dataset" "eventos" {
  link_id     = "eventos"
  bucket      = google_logging_project_bucket_config.eventos.id
  description = "Lectura en BigQuery del bucket eventos."
}

resource "google_logging_project_sink" "eventos" {
  project     = var.project_id
  name        = "eventos"
  description = "Líneas de asistente.eventos al bucket eventos."
  destination = "logging.googleapis.com/${google_logging_project_bucket_config.eventos.id}"
  filter      = local.filtro_eventos
}

resource "google_logging_project_bucket_config" "app" {
  depends_on = [google_project_service.apis]

  project        = var.project_id
  location       = var.region
  bucket_id      = "app"
  description    = "Logs de la aplicación que no son eventos."
  retention_days = var.retencion_app_dias
}

# _Default existe siempre: Terraform lo adopta y lo actualiza, y al quitarlo
# de aquí solo sale del estado.
resource "google_logging_project_sink" "default" {
  project     = var.project_id
  name        = "_Default"
  destination = "logging.googleapis.com/${google_logging_project_bucket_config.app.id}"
  filter      = local.filtro_default

  exclusions {
    name        = "eventos"
    description = "Van al bucket eventos por su propio sink."
    filter      = local.filtro_eventos
  }

  exclusions {
    name        = "peticiones-navegador"
    description = "Llevan la IP del visitante del chat de la web: no se guardan."
    filter      = local.filtro_peticiones_navegador
  }
}

resource "google_logging_metric" "catalogo" {
  for_each = local.metricas

  project     = var.project_id
  name        = each.key
  description = each.value.descripcion
  bucket_name = google_logging_project_bucket_config.eventos.id
  filter = join(" AND ", concat(
    ["jsonPayload.evento=\"${each.value.evento}\""],
    [for campo, valor in try(each.value.solo, {}) : "jsonPayload.${campo}=\"${valor}\""],
    [for campo, valor in try(each.value.excluir, {}) : "jsonPayload.${campo}!=\"${valor}\""],
    # «sin» también cuenta las líneas que no llevan el campo: con un campo que falta, «!=» da falso y «NOT … =» da
    # cierto (documentación de Cloud Logging, «Missing fields», leída el 13/12/2026). El canal solo va en los audios de
    # la web (transcripcion v2): con «excluir» la métrica de WhatsApp no contaría ninguna nota.
    [for campo, valor in try(each.value.sin, {}) : "NOT jsonPayload.${campo}=\"${valor}\""],
    # En las distribuciones, los null no cuentan.
    can(each.value.valor) ? ["jsonPayload.${each.value.valor}>=0"] : [],
  ))

  value_extractor = can(each.value.valor) ? "EXTRACT(jsonPayload.${each.value.valor})" : null

  label_extractors = {
    for campo in each.value.etiquetas : campo => "EXTRACT(jsonPayload.${campo})"
  }

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = can(each.value.valor) ? "DISTRIBUTION" : "INT64"
    unit        = try(each.value.unidad, "1")

    dynamic "labels" {
      for_each = each.value.etiquetas
      content {
        key        = labels.value
        value_type = "STRING"
      }
    }
  }

  dynamic "bucket_options" {
    for_each = can(each.value.valor) ? [each.value.limites] : []
    content {
      explicit_buckets {
        bounds = bucket_options.value
      }
    }
  }
}
