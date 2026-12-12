output "base_datos" {
  description = "Nombre de la base que usa la aplicación."
  value       = google_firestore_database.operativa.name
}
