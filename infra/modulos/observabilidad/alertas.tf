# Alertas de la fase 1 que ya se pueden medir (plan 4.6 y arquitectura 6.9), sobre
# las métricas basadas en logs del bucket eventos. Ninguna lleva etiqueta de
# negocio: lo que va por negocio se mira en SQL. Llegan por correo a Pablo; las
# que dependen de piezas que aún no existen (sonda, cola, invariantes, avisos al
# negocio) se añaden con su pieza.

locals {
  # Prefijo común de las métricas propias: tipo de métrica y recurso del bucket.
  metrica = { for m in keys(local.metricas) : m => "metric.type=\"logging.googleapis.com/user/${m}\" AND resource.type=\"logging_bucket\"" }
}

resource "google_monitoring_notification_channel" "correo" {
  project      = var.project_id
  display_name = "Correo de Pablo"
  type         = "email"
  labels = {
    email_address = var.correo_alertas
  }
}

resource "google_monitoring_alert_policy" "ia_caida" {
  project               = var.project_id
  display_name          = "IA caída: respuestas fijas porque ningún modelo contesta"
  combiner              = "OR"
  severity              = "CRITICAL"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Mensajes con respuesta fija por IA caída en 10 minutos"
    condition_threshold {
      filter          = "${local.metrica["asistente/atencion_motivo"]} AND metric.labels.motivo=\"ia_caida\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Todos los eslabones de IA han fallado y los clientes reciben la respuesta fija.
      1. Panel «Asistente: Llamadas a la IA»: qué proveedor falla y con qué resultado (timeout, límite, 5xx).
      2. Estado de Google Cloud y de Anthropic.
      3. Si es cuota o límite, revisar las cuotas de Vertex en la consola.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

# Un mensaje que no se ha podido atender (atencion con motivo error: un fallo nuestro, de Firestore o de Meta al enviar) o
# un envío que la Cloud API no ha aceptado: Meta no reintenta, así que el cliente se queda sin respuesta. El negocio
# recibe su aviso por hora (BusinessNotice.MessageUnattended); esto avisa a Pablo (revisión del 29/10/2026).
resource "google_monitoring_alert_policy" "mensajes_sin_atender" {
  project               = var.project_id
  display_name          = "Mensajes sin atender: un error al atender o un envío no aceptado en 10 minutos"
  combiner              = "OR"
  severity              = "ERROR"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Mensajes con resultado error en 10 minutos"
    condition_threshold {
      filter          = "${local.metrica["asistente/atencion_motivo"]} AND metric.labels.motivo=\"error\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  conditions {
    display_name = "Envíos no aceptados por la Cloud API en 10 minutos"
    condition_threshold {
      filter          = "${local.metrica["asistente/whatsapp_envios"]} AND metric.labels.resultado!=\"aceptado\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Un cliente ha escrito y no ha recibido nada: la atención falló (atencion con motivo error) o la Cloud API no
      aceptó el envío. El negocio ya tiene su aviso por correo para contestarlo él.
      1. Panel «Asistente: Ahora»: cuántos y de qué negocio (por el log, no por la alerta).
      2. Log de wa-entrada: la línea «Error atendiendo el mensaje» dice la clase del fallo (Firestore, Meta, nuestro).
      3. Si es Meta al enviar, el código de error (codigo_error_meta) en los eventos whatsapp_envio.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

# Un aviso al negocio por correo que no ha salido (Scaleway caído, la clave revocada, el remitente bloqueado): el
# negocio no se entera de que un cliente pide una persona o se ha quedado sin respuesta. Con uno basta.
resource "google_monitoring_alert_policy" "avisos_sin_entregar" {
  project               = var.project_id
  display_name          = "Avisos al negocio sin entregar: un correo que no ha salido en 10 minutos"
  combiner              = "OR"
  severity              = "ERROR"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Avisos por correo con resultado error en 10 minutos"
    condition_threshold {
      filter          = "${local.metrica["asistente/avisos_correo"]} AND metric.labels.resultado=\"error\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Un aviso al negocio por correo no ha salido: el negocio no sabe que un cliente pide una persona, se queja, tiene
      una consulta pendiente o se ha quedado sin respuesta.
      1. Log de wa-entrada: la línea «No se pudo enviar el aviso por correo» dice el negocio, el tipo y la clase del error.
      2. Si es Scaleway (un 401 o 403 es la clave; un 5xx, su servicio), mirar su consola y el secreto del correo.
      3. Mientras tanto, avisar al negocio por WhatsApp de lo que no le ha llegado (el panel enseña las consultas pendientes).
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "whatsapp_fallidos" {
  project               = var.project_id
  display_name          = "WhatsApp: más del 5 % de mensajes fallidos en 15 minutos"
  combiner              = "AND"
  severity              = "CRITICAL"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Avisos failed / envíos aceptados por la Cloud API > 5 %"
    condition_threshold {
      filter = "${local.metrica["asistente/whatsapp_estados"]} AND metric.labels.estado=\"failed\""
      # Por mensaje, no por aviso: uno entregado manda sent, delivered y read; uno fallido, solo failed.
      denominator_filter = "${local.metrica["asistente/whatsapp_envios"]} AND metric.labels.resultado=\"aceptado\""
      comparison         = "COMPARISON_GT"
      threshold_value    = 0.05
      duration           = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
      denominator_aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  conditions {
    display_name = "Al menos 3 avisos failed en 15 minutos"
    condition_threshold {
      # El mínimo va sobre los fallos: si falla todo, solo llega un aviso por mensaje.
      filter          = "${local.metrica["asistente/whatsapp_estados"]} AND metric.labels.estado=\"failed\""
      comparison      = "COMPARISON_GT"
      threshold_value = 2
      duration        = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Meta devuelve failed en más del 5 % de los mensajes aceptados (con al menos 3 fallos).
      1. En Log Analytics, los eventos whatsapp_estado con estado failed: su codigo_error_meta.
      2. 131049 o 131050: marketing limitado o baja del cliente. 130429: ritmo. 131056: demasiado seguido.
      3. Calidad del número y límite de mensajería en WhatsApp Manager.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

# Las notas de voz (docs/voz/03-diseno.md, 3.13): sin esta alerta, un permiso que falta o una caída de Chirp 3 no se
# verían, porque el cliente recibe su respuesta fija y la atención acaba bien.
resource "google_monitoring_alert_policy" "voz_fallida" {
  project               = var.project_id
  display_name          = "Notas de voz: más de la mitad fallan al descargar o al transcribir en 15 minutos"
  combiner              = "AND"
  severity              = "ERROR"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Descargas y transcripciones fallidas / notas de voz > 50 %"
    condition_threshold {
      filter             = "${local.metrica["asistente/transcripcion"]} AND metric.labels.resultado=monitoring.regex.full_match(\"descarga_fallida|transcripcion_fallida|transcripcion_sin_respuesta|sin_plazo|sin_reserva\")"
      denominator_filter = local.metrica["asistente/transcripcion"]
      comparison         = "COMPARISON_GT"
      threshold_value    = 0.5
      duration           = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
      denominator_aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  conditions {
    display_name = "Al menos 5 notas de voz en 15 minutos"
    condition_threshold {
      filter          = local.metrica["asistente/transcripcion"]
      comparison      = "COMPARISON_GT"
      threshold_value = 4
      duration        = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Más de la mitad de las notas de voz de WhatsApp no se han podido descargar o transcribir (con al menos 5
      notas). Los clientes reciben «no he podido escuchar tu audio» y pueden seguir por escrito. Los audios del
      micrófono de la web tienen su propia alerta.
      1. En Log Analytics, los eventos transcripcion de los últimos 15 minutos: su resultado.
      2. descarga_fallida: el token del número en Meta, o Meta caído. En los logs, «La descarga de un medio ha fallado».
      3. transcripcion_fallida: el permiso de la cuenta sa-wa-entrada (speech.recognizers.recognize), la API
         speech.googleapis.com activada, la lista de idiomas (Chirp 3 no admite más de dos: el 12/12/2026, con tres,
         fallaron todas) o Chirp 3 caído. En los logs, «La transcripción ha fallado: motivo=estado_...».
      4. transcripcion_sin_respuesta o sin_plazo: Chirp 3 lento, o demasiados audios a la vez.
      5. sin_reserva: Firestore no deja apuntar los segundos del contacto.
      6. Si no tiene arreglo rápido, se apaga la voz de cada negocio con infra/scripts/voz-entrante.sh (off): vuelven a
         recibir «solo sé leer mensajes escritos».
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

# El micrófono de los chats de la web (docs/chat-web-api.md, «Audio»), aparte de las notas de voz de WhatsApp desde el
# 13/12/2026: hasta entonces iban juntos en la alerta de arriba, y unos pocos audios de la web que fallaran podían
# avisar como si fallara WhatsApp, o taparlo.
resource "google_monitoring_alert_policy" "voz_web_fallida" {
  project               = var.project_id
  display_name          = "Micrófono del chat de la web: más de la mitad de los audios fallan al transcribir en 15 minutos"
  combiner              = "AND"
  severity              = "ERROR"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Transcripciones fallidas / audios de la web > 50 %"
    condition_threshold {
      filter             = "${local.metrica["asistente/transcripcion_web"]} AND metric.labels.resultado=monitoring.regex.full_match(\"transcripcion_fallida|transcripcion_sin_respuesta|sin_plazo|sin_reserva\")"
      denominator_filter = local.metrica["asistente/transcripcion_web"]
      comparison         = "COMPARISON_GT"
      threshold_value    = 0.5
      duration           = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
      denominator_aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  conditions {
    display_name = "Al menos 5 audios de la web en 15 minutos"
    condition_threshold {
      filter          = local.metrica["asistente/transcripcion_web"]
      comparison      = "COMPARISON_GT"
      threshold_value = 4
      duration        = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Más de la mitad de los audios del micrófono del chat de la web no se han podido transcribir (con al menos 5
      audios). El visitante ve que no se le ha entendido y puede escribir la pregunta.
      1. En Log Analytics, los eventos transcripcion con canal web de los últimos 15 minutos: su resultado.
      2. transcripcion_fallida: el permiso de la cuenta sa-wa-entrada (speech.recognizers.recognize), la API
         speech.googleapis.com activada, la lista de idiomas (Chirp 3 no admite más de dos) o Chirp 3 caído. En los
         logs, «La transcripción ha fallado: motivo=estado_...».
      3. transcripcion_sin_respuesta o sin_plazo: Chirp 3 lento, o demasiados audios a la vez.
      4. sin_reserva: Firestore no deja apuntar el audio en sus contadores.
      5. Si no tiene arreglo rápido, se apaga el micrófono con chat_web_audio = false en infra/entornos/prd: el chat
         escrito sigue igual.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "voz_coste_sin_sumar" {
  project               = var.project_id
  display_name          = "Notas de voz: coste sin sumar al gasto del mes"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Alguna nota de voz con el coste sin sumar en 15 minutos"
    condition_threshold {
      filter          = local.metrica["asistente/voz_coste_sin_sumar"]
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Una nota de voz se transcribió, pero su coste no se pudo sumar al gasto de voz del mes: Firestore falló al
      apuntarlo. El asistente lo guarda en memoria y lo vuelve a intentar con la siguiente nota, pero si la instancia
      se reinicia antes, ese coste se pierde y el tope mensual de voz cuenta de menos.
      1. En Log Analytics, los eventos transcripcion con coste_sin_sumar a true: su negocio y su coste_usd_micros.
      2. En los logs de la aplicación, los fallos de Firestore de ese rato.
      3. Si se repite, se apaga la voz de ese negocio con infra/scripts/voz-entrante.sh (off) hasta que Firestore vuelva.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "whatsapp_131047" {
  project               = var.project_id
  display_name          = "WhatsApp: error 131047 (envío fuera de la ventana de 24 h)"
  combiner              = "OR"
  severity              = "CRITICAL"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Cualquier 131047"
    condition_threshold {
      filter          = local.metrica["asistente/whatsapp_131047"]
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Se ha enviado un mensaje libre fuera de la ventana de 24 h. Es un fallo nuestro: debe ser 0.
      Buscar en Log Analytics el whatsapp_envio con el mismo ref_salida y revisar por qué
      dentro_ventana no lo frenó.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "atencion_lenta" {
  project               = var.project_id
  display_name          = "Atención lenta: p95 por encima de 10 s en una hora"
  combiner              = "AND"
  severity              = "WARNING"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "p95 de la latencia de atención > 10 s"
    condition_threshold {
      filter          = local.metrica["asistente/atencion_latencia"]
      comparison      = "COMPARISON_GT"
      threshold_value = 10000
      duration        = "0s"
      aggregations {
        alignment_period     = "3600s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_PERCENTILE_95"
      }
    }
  }

  conditions {
    display_name = "Al menos 30 mensajes contestados en la hora"
    condition_threshold {
      # Con menos de 20 mensajes, uno solo de más de 10 s ya pone el p95 por encima.
      filter          = "${local.metrica["asistente/atencion_resultado"]} AND metric.labels.resultado=one_of(\"respondido\", \"fija\")"
      comparison      = "COMPARISON_GT"
      threshold_value = 29
      duration        = "0s"
      aggregations {
        alignment_period     = "3600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      El 95 % de los mensajes tarda más de 10 s en contestarse (SLO del 95 % en menos de 10 s).
      1. Panel «Asistente: Ahora», gráfico del retraso del webhook: si sube, la culpa es de Meta.
      2. Panel «Asistente: Llamadas a la IA»: latencia por proveedor y eslabón de respaldo.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "respaldo" {
  project               = var.project_id
  display_name          = "Respaldo: más del 2 % de mensajes contestados por un eslabón que no es el primero"
  combiner              = "AND"
  severity              = "WARNING"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Eslabones 2 y 3 / mensajes contestados por la IA > 2 % en 6 h"
    # Expresión regular y no one_of: con valores que parecen números, one_of da 400 (visto el
    # 18/10/2026). [123] deja fuera la etiqueta vacía, la de los mensajes que no contestó la IA.
    condition_threshold {
      filter             = "${local.metrica["asistente/ia_eslabon"]} AND metric.labels.eslabon=monitoring.regex.full_match(\"[23]\")"
      denominator_filter = "${local.metrica["asistente/ia_eslabon"]} AND metric.labels.eslabon=monitoring.regex.full_match(\"[123]\")"
      comparison         = "COMPARISON_GT"
      threshold_value    = 0.02
      duration           = "0s"
      aggregations {
        alignment_period     = "21600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
      denominator_aggregations {
        alignment_period     = "21600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  conditions {
    display_name = "Al menos 30 mensajes contestados por la IA en 6 h"
    condition_threshold {
      filter          = "${local.metrica["asistente/ia_eslabon"]} AND metric.labels.eslabon=monitoring.regex.full_match(\"[123]\")"
      comparison      = "COMPARISON_GT"
      threshold_value = 29
      duration        = "0s"
      aggregations {
        alignment_period     = "21600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      El respaldo solo da información y pierde citas. Revisar el proveedor del primer eslabón
      en el panel «Asistente: Llamadas a la IA».
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "presupuesto" {
  project               = var.project_id
  display_name          = "Presupuesto de un negocio al 80 %, al 100 % o cortado"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Umbral de presupuesto cruzado"
    condition_threshold {
      filter          = "${local.metrica["asistente/cuotas"]} AND metric.labels.tipo=one_of(\"presupuesto_80\", \"presupuesto_100\", \"presupuesto_corte\")"
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
        group_by_fields      = ["metric.label.tipo"]
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Un negocio ha cruzado un umbral de su presupuesto de IA del mes. Qué negocio: en Log Analytics,
      el último evento cuota de ese tipo. Con el corte, el negocio ya responde con la respuesta fija.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "firmas_invalidas" {
  project               = var.project_id
  display_name          = "Webhook: pico de peticiones sin firma o con firma inválida"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Más de 20 peticiones sin firma válida en 10 minutos"
    condition_threshold {
      filter          = "${local.metrica["asistente/webhook"]} AND metric.labels.resultado=one_of(\"sin_firma\", \"firma_invalida\")"
      comparison      = "COMPARISON_GT"
      threshold_value = 20
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Alguien llama al webhook sin la firma de Meta, o el App Secret ha cambiado.
      1. Si el App Secret se rotó, actualizarlo en assistant-secrets.
      2. Si no, es ruido o un ataque: el webhook ya responde 401 sin leer el cuerpo.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "circuito" {
  project               = var.project_id
  display_name          = "Circuito abierto en una dependencia"
  combiner              = "OR"
  severity              = "ERROR"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Aperturas del circuito en 10 minutos"
    condition_threshold {
      filter          = local.metrica["asistente/circuito_aperturas"]
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "600s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
        group_by_fields      = ["metric.label.dependencia"]
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Una dependencia falla lo bastante como para abrir su circuito: sus llamadas se saltan
      durante unos minutos. Panel «Asistente: Llamadas a la IA», gráfico de aperturas.
    EOT
  }

  depends_on = [google_logging_metric.catalogo]
}

resource "google_monitoring_alert_policy" "monitoring_bytes" {
  project               = var.project_id
  display_name          = "Cloud Monitoring: más de 2 MiB de métricas en 24 h"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = [google_monitoring_notification_channel.correo.id]

  alert_strategy {
    auto_close = "1800s"
  }

  conditions {
    display_name = "Bytes de métricas facturables en las últimas 24 h"
    condition_threshold {
      filter          = "metric.type=\"monitoring.googleapis.com/billing/bytes_ingested\" AND resource.type=\"global\""
      comparison      = "COMPARISON_GT"
      threshold_value = 2097152
      duration        = "0s"
      aggregations {
        alignment_period     = "86400s"
        per_series_aligner   = "ALIGN_DELTA"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }

  documentation {
    mime_type = "text/markdown"
    content   = <<-EOT
      Los 150 MiB gratis de métricas al mes son por cuenta de facturación, compartidos entre
      staging y prod: 2 MiB al día por proyecto son unos 120 MiB al mes entre los dos, el umbral
      de la arquitectura (6.4). Mirar qué métrica crece en Metrics Explorer, con
      monitoring.googleapis.com/billing/bytes_ingested agrupada por metric_type.
    EOT
  }
}
