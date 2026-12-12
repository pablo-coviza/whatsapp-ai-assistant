# Firestore operativa de un entorno (arquitectura 2.2 y 9.2): base (default) en
# eur3, con recuperación a un instante (7 días), copias diaria y semanal,
# protección contra borrado y caducidad en expireAt. La base de conversaciones
# llega en E1a.
#
# Si faltan la base o la caducidad, los mensajes se pierden sin aviso: la app
# escribe después de devolver el 200 y Meta no reintenta.

locals {
  # Las colecciones que escriben expireAt. contact_salts no caduca a propósito:
  # si caducara, cambiaría el seudónimo del contacto. FirestoreTtlInfraTest
  # comprueba esta lista contra las constantes del código.
  # Las cuatro agenda_* son de la agenda de pruebas (docs/agenda-citas.md): citas 7 días después de acabar,
  # propuestas un día después de caducar.
  # conversations es la memoria de 24 h del asistente con cada contacto (texto cifrado): caduca 24 h después del
  # último turno. reminder_consents y contact_activity son de los recordatorios (docs/recordatorios.md): el permiso
  # de cada contacto caduca al año, y la hora de su último mensaje, a los dos días. Las del panel
  # (docs/panel-negocio.md): agenda_blocks caduca como las citas, business_pauses cuando acaba la pausa,
  # excluded_contacts al año y pending_questions a los 7 días; learned_answers no caduca (es ficha del negocio).
  # account_disconnections (docs/coexistencia-pausa.md) es el número de un negocio desconectado de la plataforma: caduca a
  # los 90 días de anotarse, porque pasado ese plazo el negocio está dado de baja o reconectado, y un documento olvidado
  # no debe callar al asistente para siempre. demo_links (docs/demo-por-contacto.md) es el vínculo de un contacto con la demo
  # de un negocio interesado: caduca cuando acaba (7 días); demo_profiles, las fichas de esas demos, no caduca (son datos
  # públicos del negocio, como learned_answers) y se borra a mano en la consola de Firestore (una orden del script, cuando haga falta).
  colecciones_con_caducidad = [
    "usage_contact_daily", "usage_business_monthly", "usage_marks", "processed_messages", "contact_pauses", "conversations",
    "agenda_appointments", "agenda_days", "agenda_proposals", "agenda_latest_proposal", "reminder_consents", "contact_activity",
    "agenda_blocks", "business_pauses", "excluded_contacts", "pending_questions", "account_disconnections",
    "demo_links",
  ]
}

resource "google_project_service" "firestore" {
  project            = var.project_id
  service            = "firestore.googleapis.com"
  disable_on_destroy = false
}

# deletion_policy ABANDON y la protección de la API: un destroy de Terraform
# solo la quita del estado; para borrarla hay que quitar antes la protección.
resource "google_firestore_database" "operativa" {
  depends_on = [google_project_service.firestore]

  project                           = var.project_id
  name                              = "(default)"
  location_id                       = var.ubicacion
  type                              = "FIRESTORE_NATIVE"
  point_in_time_recovery_enablement = "POINT_IN_TIME_RECOVERY_ENABLED"
  delete_protection_state           = "DELETE_PROTECTION_ENABLED"
  deletion_policy                   = "ABANDON"
}

# El campo de caducidad sin índice: indexar una marca de tiempo creciente crea
# puntos calientes (documentación de TTL de Firestore).
resource "google_firestore_field" "caducidad" {
  for_each = toset(local.colecciones_con_caducidad)

  project    = var.project_id
  database   = google_firestore_database.operativa.name
  collection = each.value
  field      = "expireAt"

  ttl_config {}
  index_config {}
}

resource "google_firestore_backup_schedule" "diaria" {
  project   = var.project_id
  database  = google_firestore_database.operativa.name
  retention = "604800s"

  daily_recurrence {}
}

resource "google_firestore_backup_schedule" "semanal" {
  project   = var.project_id
  database  = google_firestore_database.operativa.name
  retention = "8467200s"

  weekly_recurrence {
    day = "SUNDAY"
  }
}
