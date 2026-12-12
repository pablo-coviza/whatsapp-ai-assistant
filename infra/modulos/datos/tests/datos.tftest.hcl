# terraform test, sin credenciales: el proveedor es un mock y no llama a Google.

mock_provider "google" {}

variables {
  project_id = "acme-wa-test"
}

run "base_en_la_ue_y_protegida" {
  command = apply

  assert {
    condition     = google_firestore_database.operativa.name == "(default)" && google_firestore_database.operativa.location_id == "eur3"
    error_message = "La base es (default), en eur3."
  }

  assert {
    condition     = google_firestore_database.operativa.point_in_time_recovery_enablement == "POINT_IN_TIME_RECOVERY_ENABLED"
    error_message = "Recuperación a un instante activada."
  }

  assert {
    condition     = google_firestore_database.operativa.delete_protection_state == "DELETE_PROTECTION_ENABLED" && google_firestore_database.operativa.deletion_policy == "ABANDON"
    error_message = "Terraform no puede borrar la base."
  }
}

run "caducidad_en_expireat" {
  command = apply

  assert {
    condition = toset([for f in google_firestore_field.caducidad : f.collection]) == toset([
      "usage_contact_daily", "usage_business_monthly", "usage_marks", "processed_messages", "contact_pauses", "conversations",
      "agenda_appointments", "agenda_days", "agenda_proposals", "agenda_latest_proposal", "reminder_consents", "contact_activity",
      "agenda_blocks", "business_pauses", "excluded_contacts", "pending_questions", "account_disconnections",
      "demo_links",
    ])
    error_message = "Caducan las dieciocho colecciones con expireAt, y ni contact_salts ni learned_answers ni demo_profiles."
  }

  assert {
    condition     = alltrue([for f in google_firestore_field.caducidad : f.field == "expireAt" && length(f.ttl_config) == 1])
    error_message = "La caducidad va en expireAt."
  }
}

run "copias" {
  command = apply

  assert {
    condition     = google_firestore_backup_schedule.diaria.retention == "604800s" && google_firestore_backup_schedule.semanal.retention == "8467200s"
    error_message = "Copia diaria de 7 días y semanal de 14 semanas."
  }
}
