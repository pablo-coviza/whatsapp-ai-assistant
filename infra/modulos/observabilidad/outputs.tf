output "bucket_eventos" {
  description = "Nombre completo del bucket eventos."
  value       = google_logging_project_bucket_config.eventos.id
}

output "metricas" {
  description = "Nombres de las métricas basadas en logs (logging.googleapis.com/user/<nombre>)."
  value       = sort(keys(google_logging_metric.catalogo))
}

output "canal_correo_verificacion" {
  description = "Estado de verificación del canal de correo: UNVERIFIED significa que no avisa."
  value       = google_monitoring_notification_channel.correo.verification_status
}
