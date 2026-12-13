# terraform test, sin credenciales: el proveedor es un mock y no llama a Google.

mock_provider "google" {}

variables {
  project_id     = "acme-wa-test"
  correo_alertas = "alertas@example.com"
}

run "buckets_en_la_region" {
  command = apply

  assert {
    condition     = google_logging_project_bucket_config.eventos.location == "europe-west1" && google_logging_project_bucket_config.app.location == "europe-west1"
    error_message = "Los buckets deben estar en europe-west1."
  }

  assert {
    condition     = google_logging_project_bucket_config.eventos.retention_days == 400 && google_logging_project_bucket_config.eventos.enable_analytics
    error_message = "El bucket eventos guarda 400 días y lleva Log Analytics."
  }

  assert {
    condition     = google_logging_project_bucket_config.eventos.deletion_policy == "PREVENT"
    error_message = "Terraform no puede borrar el bucket eventos."
  }

  assert {
    condition     = google_logging_project_bucket_config.app.retention_days == 30
    error_message = "El bucket app guarda 30 días."
  }
}

run "cada_evento_se_guarda_una_vez" {
  command = apply

  assert {
    condition     = google_logging_project_sink.default.name == "_Default"
    error_message = "Debe adoptar el sink _Default."
  }

  assert {
    condition     = google_logging_project_sink.default.exclusions[0].filter == google_logging_project_sink.eventos.filter
    error_message = "_Default debe excluir exactamente lo que va al bucket eventos."
  }

  assert {
    condition = alltrue([
      for texto in ["LOG_ID(\"run.googleapis.com/requests\")", "/web/chat", "/actuator/health", "/alta", "/panel"] :
      strcontains(google_logging_project_sink.default.exclusions[1].filter, texto)
    ])
    error_message = "Las peticiones del navegador al chat, a la página de alta y al panel llevan su IP: no se guardan (lo dice la privacidad de la web)."
  }

  # «:» es «contiene» en Cloud Logging: cada ruta de los chats, también la de cada cliente (/web/chat/<id>), las de
  # la página de alta y las del panel tienen que contener alguno de los textos del filtro. BrowserRequestsExclusionTest
  # comprueba lo mismo con las rutas del código.
  assert {
    condition = alltrue([
      for ruta in ["/web/chat", "/web/chat/pablo-coviza", "/web/chat/peluqueria-lola", "/web/chat-audio", "/web/chat-audio/pablo-coviza", "/actuator/health/readiness", "/alta", "/alta/comprobar", "/alta/canje", "/panel", "/panel/enlace", "/panel/sesion", "/panel/api/citas"] :
      anytrue([
        for texto in regexall("httpRequest\\.requestUrl:\"([^\"]+)\"", google_logging_project_sink.default.exclusions[1].filter) :
        strcontains(ruta, texto[0])
      ])
    ])
    error_message = "Cada ruta de los chats de la web, también /web/chat/<id> de los clientes, debe quedar fuera del bucket."
  }

  assert {
    condition     = !strcontains(google_logging_project_sink.default.exclusions[1].filter, "requestUrl=")
    error_message = "La exclusión compara por subcadena («:»), no por igualdad: con «=» se escaparía /web/chat/<id>."
  }

  assert {
    condition     = strcontains(google_logging_project_sink.default.filter, "NOT LOG_ID(\"cloudaudit.googleapis.com/activity\")")
    error_message = "_Default no debe copiar la auditoría que ya guarda _Required."
  }
}

run "metricas_del_catalogo" {
  command = apply

  assert {
    condition     = length(google_logging_metric.catalogo) == length(jsondecode(file("metricas.json")).metricas)
    error_message = "Debe haber una métrica por entrada de metricas.json."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/atencion_latencia"].filter == "jsonPayload.evento=\"atencion\" AND jsonPayload.latencia_ms>=0"
    error_message = "Filtro de la latencia de atención inesperado."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/atencion_latencia"].bucket_options[0].explicit_buckets[0].bounds == tolist([3000, 10000, 15000, 60000])
    error_message = "La latencia de atención necesita los buckets exactos del SLO."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/circuito_aperturas"].filter == "jsonPayload.evento=\"circuito\" AND jsonPayload.a=\"abierto\""
    error_message = "Las aperturas solo cuentan las transiciones a abierto."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/whatsapp_131047"].filter == "jsonPayload.evento=\"whatsapp_estado\" AND jsonPayload.codigo_error_meta=\"131047\""
    error_message = "El contador de 131047 filtra por el código de error."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/transcripcion"].filter == "jsonPayload.evento=\"transcripcion\" AND NOT jsonPayload.canal=\"web\"" && keys(google_logging_metric.catalogo["asistente/transcripcion"].label_extractors) == tolist(["resultado"])
    error_message = "Las notas de voz de WhatsApp se cuentan por su resultado, sin los audios de la web. Sus líneas no llevan canal: con != no contaría ninguna."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/transcripcion_web"].filter == "jsonPayload.evento=\"transcripcion\" AND jsonPayload.canal=\"web\"" && keys(google_logging_metric.catalogo["asistente/transcripcion_web"].label_extractors) == tolist(["resultado"])
    error_message = "Los audios del micrófono de la web se cuentan aparte, por su resultado."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/voz_coste_sin_sumar"].filter == "jsonPayload.evento=\"transcripcion\" AND jsonPayload.coste_sin_sumar=\"true\""
    error_message = "El coste sin sumar solo cuenta las notas de voz que llevan esa marca."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/atencion_resultado"].metric_descriptor[0].value_type == "INT64" && google_logging_metric.catalogo["asistente/atencion_resultado"].value_extractor == null
    error_message = "Un contador no lleva extractor de valor."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/ia_latencia"].filter == "jsonPayload.evento=\"ia_intento\" AND jsonPayload.resultado!=\"circuito_abierto\" AND jsonPayload.latencia_ms>=0"
    error_message = "Las distribuciones de IA no cuentan los intentos que el circuito no deja hacer (0 ms, 0 tokens, 0 coste)."
  }

  assert {
    condition     = google_logging_metric.catalogo["asistente/ia_tokens_entrada"].value_extractor == "EXTRACT(jsonPayload.tokens.entrada)"
    error_message = "Los tokens se leen del objeto tokens."
  }

  assert {
    condition = alltrue([
      for m in google_logging_metric.catalogo : alltrue([
        for k in keys(m.label_extractors) : !contains(["negocio", "contacto", "ref_mensaje", "ref_salida"], k)
      ])
    ])
    error_message = "Ninguna etiqueta de negocio, contacto ni referencia en Cloud Monitoring."
  }

  assert {
    condition     = alltrue([for m in google_logging_metric.catalogo : m.bucket_name == google_logging_project_bucket_config.eventos.id])
    error_message = "Todas las métricas se calculan sobre el bucket eventos."
  }
}

run "paneles_y_alertas" {
  command = apply

  assert {
    condition     = length(google_monitoring_dashboard.panel) == 3
    error_message = "Tres paneles: Ahora, Consumo y coste y Llamadas a la IA."
  }

  assert {
    condition     = google_monitoring_notification_channel.correo.type == "email" && google_monitoring_notification_channel.correo.labels.email_address == "alertas@example.com"
    error_message = "Las alertas llegan por correo a la dirección que se pasa al aplicar."
  }

  assert {
    condition = alltrue([
      for p in [
        google_monitoring_alert_policy.ia_caida, google_monitoring_alert_policy.whatsapp_fallidos,
        google_monitoring_alert_policy.whatsapp_131047, google_monitoring_alert_policy.atencion_lenta,
        google_monitoring_alert_policy.respaldo, google_monitoring_alert_policy.presupuesto,
        google_monitoring_alert_policy.firmas_invalidas, google_monitoring_alert_policy.circuito,
        google_monitoring_alert_policy.monitoring_bytes, google_monitoring_alert_policy.mensajes_sin_atender,
        google_monitoring_alert_policy.avisos_sin_entregar, google_monitoring_alert_policy.voz_fallida,
        google_monitoring_alert_policy.voz_web_fallida, google_monitoring_alert_policy.voz_coste_sin_sumar,
      ] : p.notification_channels == tolist([google_monitoring_notification_channel.correo.id]) && length(p.documentation) == 1 && p.alert_strategy[0].auto_close == "1800s"
    ])
    error_message = "Cada alerta avisa por el canal de correo, lleva su procedimiento y se cierra sola."
  }

  assert {
    condition = alltrue([
      for p in [google_monitoring_alert_policy.whatsapp_fallidos, google_monitoring_alert_policy.respaldo, google_monitoring_alert_policy.atencion_lenta] :
      p.combiner == "AND" && length(p.conditions) == 2
    ]) && google_monitoring_alert_policy.whatsapp_fallidos.conditions[1].condition_threshold[0].threshold_value == 2 && google_monitoring_alert_policy.respaldo.conditions[1].condition_threshold[0].threshold_value == 29 && google_monitoring_alert_policy.atencion_lenta.conditions[1].condition_threshold[0].threshold_value == 29
    error_message = "Cocientes y percentiles solo saltan con volumen suficiente: 3 fallos, o 30 mensajes."
  }

  assert {
    condition     = strcontains(google_monitoring_alert_policy.whatsapp_fallidos.conditions[0].condition_threshold[0].denominator_filter, "asistente/whatsapp_envios") && strcontains(google_monitoring_alert_policy.whatsapp_fallidos.conditions[1].condition_threshold[0].filter, "failed")
    error_message = "Los fallos se dividen por mensajes aceptados, no por avisos, y el mínimo va sobre los fallos."
  }

  assert {
    condition     = google_monitoring_alert_policy.atencion_lenta.conditions[0].condition_threshold[0].aggregations[0].per_series_aligner == "ALIGN_SUM" && google_monitoring_alert_policy.atencion_lenta.conditions[0].condition_threshold[0].aggregations[0].cross_series_reducer == "REDUCE_PERCENTILE_95"
    error_message = "El p95 junta los histogramas antes de calcular el percentil."
  }

  assert {
    condition = alltrue([
      for p in [
        google_monitoring_alert_policy.ia_caida, google_monitoring_alert_policy.whatsapp_fallidos,
        google_monitoring_alert_policy.whatsapp_131047, google_monitoring_alert_policy.atencion_lenta,
        google_monitoring_alert_policy.respaldo, google_monitoring_alert_policy.presupuesto,
        google_monitoring_alert_policy.firmas_invalidas, google_monitoring_alert_policy.circuito,
        google_monitoring_alert_policy.mensajes_sin_atender, google_monitoring_alert_policy.avisos_sin_entregar,
        google_monitoring_alert_policy.voz_fallida, google_monitoring_alert_policy.voz_web_fallida,
        google_monitoring_alert_policy.voz_coste_sin_sumar,
      ] : alltrue([for c in p.conditions : !strcontains(c.condition_threshold[0].filter, "negocio") && !strcontains(c.condition_threshold[0].filter, "contacto")])
    ])
    error_message = "Ninguna alerta filtra por negocio ni por contacto."
  }

  assert {
    condition     = google_monitoring_alert_policy.mensajes_sin_atender.combiner == "OR" && length(google_monitoring_alert_policy.mensajes_sin_atender.conditions) == 2 && strcontains(google_monitoring_alert_policy.mensajes_sin_atender.conditions[0].condition_threshold[0].filter, "motivo=\"error\"") && strcontains(google_monitoring_alert_policy.mensajes_sin_atender.conditions[1].condition_threshold[0].filter, "resultado!=\"aceptado\"") && alltrue([for c in google_monitoring_alert_policy.mensajes_sin_atender.conditions : c.condition_threshold[0].threshold_value == 0])
    error_message = "Mensajes sin atender: un error al atender o un envío no aceptado, con uno basta."
  }

  assert {
    condition     = length(google_monitoring_alert_policy.avisos_sin_entregar.conditions) == 1 && strcontains(google_monitoring_alert_policy.avisos_sin_entregar.conditions[0].condition_threshold[0].filter, "asistente/avisos_correo") && strcontains(google_monitoring_alert_policy.avisos_sin_entregar.conditions[0].condition_threshold[0].filter, "resultado=\"error\"") && google_monitoring_alert_policy.avisos_sin_entregar.conditions[0].condition_threshold[0].threshold_value == 0
    error_message = "Avisos al negocio sin entregar: un correo con resultado error, con uno basta."
  }

  assert {
    condition     = !strcontains(google_monitoring_dashboard.panel["consumo"].dashboard_json, "__PROYECTO__")
    error_message = "El marcador del proyecto se sustituye en los paneles."
  }
}

run "la_alerta_de_las_notas_de_voz" {
  command = apply

  assert {
    condition     = google_monitoring_alert_policy.voz_fallida.combiner == "AND" && length(google_monitoring_alert_policy.voz_fallida.conditions) == 2 && google_monitoring_alert_policy.voz_fallida.conditions[0].condition_threshold[0].threshold_value == 0.5 && google_monitoring_alert_policy.voz_fallida.conditions[1].condition_threshold[0].threshold_value == 4
    error_message = "Salta con más de la mitad de las notas de voz fallidas y al menos 5 notas en 15 minutos."
  }

  assert {
    condition     = strcontains(google_monitoring_alert_policy.voz_fallida.conditions[0].condition_threshold[0].filter, "descarga_fallida|transcripcion_fallida|transcripcion_sin_respuesta|sin_plazo|sin_reserva") && !strcontains(google_monitoring_alert_policy.voz_fallida.conditions[0].condition_threshold[0].denominator_filter, "resultado") && strcontains(google_monitoring_alert_policy.voz_fallida.conditions[0].condition_threshold[0].denominator_filter, "asistente/transcripcion")
    error_message = "Cuenta los fallos de descarga y de transcripción sobre todas las notas de voz: un tope o un audio demasiado largo no son fallos."
  }

  assert {
    condition     = google_monitoring_alert_policy.voz_web_fallida.combiner == "AND" && length(google_monitoring_alert_policy.voz_web_fallida.conditions) == 2 && google_monitoring_alert_policy.voz_web_fallida.conditions[0].condition_threshold[0].threshold_value == 0.5 && google_monitoring_alert_policy.voz_web_fallida.conditions[1].condition_threshold[0].threshold_value == 4
    error_message = "Salta con más de la mitad de los audios de la web fallidos y al menos 5 audios en 15 minutos."
  }

  assert {
    condition     = strcontains(google_monitoring_alert_policy.voz_web_fallida.conditions[0].condition_threshold[0].filter, "asistente/transcripcion_web") && strcontains(google_monitoring_alert_policy.voz_web_fallida.conditions[0].condition_threshold[0].filter, "transcripcion_fallida|transcripcion_sin_respuesta|sin_plazo|sin_reserva") && !strcontains(google_monitoring_alert_policy.voz_web_fallida.conditions[0].condition_threshold[0].filter, "descarga_fallida") && strcontains(google_monitoring_alert_policy.voz_web_fallida.conditions[0].condition_threshold[0].denominator_filter, "asistente/transcripcion_web") && strcontains(google_monitoring_alert_policy.voz_web_fallida.conditions[1].condition_threshold[0].filter, "asistente/transcripcion_web")
    error_message = "El micrófono de la web se mide con su propia métrica: fallos de transcripción sobre todos sus audios. No hay descarga: el audio llega en la petición."
  }

  assert {
    condition     = length(google_monitoring_alert_policy.voz_coste_sin_sumar.conditions) == 1 && google_monitoring_alert_policy.voz_coste_sin_sumar.conditions[0].condition_threshold[0].threshold_value == 0 && strcontains(google_monitoring_alert_policy.voz_coste_sin_sumar.conditions[0].condition_threshold[0].filter, "asistente/voz_coste_sin_sumar")
    error_message = "Una sola nota de voz con el coste sin sumar ya avisa."
  }
}
