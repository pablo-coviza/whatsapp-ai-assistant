output "url" {
  description = "URL pública del servicio, la que se da a Meta para el webhook. Vacía mientras no hay imagen."
  value       = one(google_cloud_run_v2_service.app[*].uri)
}

output "cuenta" {
  description = "Cuenta de servicio de la aplicación."
  value       = google_service_account.app.email
}

output "publico" {
  description = "Si el servicio se invoca sin IAM. Nulo mientras no hay imagen."
  value       = one(google_cloud_run_v2_service.app[*].invoker_iam_disabled)
}

output "proteccion_borrado" {
  description = "Si Terraform tiene prohibido borrar el servicio. Nulo mientras no hay imagen."
  value       = one(google_cloud_run_v2_service.app[*].deletion_protection)
}

output "chat_web" {
  description = "Si el servicio lleva encendido el chat de la web."
  value       = var.chat_web
}

output "chat_web_audio" {
  description = "Si el chat de la web lleva encendido el micrófono."
  value       = var.chat_web_audio
}

output "voz" {
  description = "Si el interruptor general de las notas de voz está encendido."
  value       = var.voz
}

output "voz_para_todos" {
  description = "Si la voz va encendida para quien no tiene interruptor propio."
  value       = var.voz_para_todos
}

output "correo" {
  description = "Si el servicio manda los avisos por correo."
  value       = var.correo
}

output "claude_vertex" {
  description = "Si el servicio tiene encendido Claude en Vertex."
  value       = var.claude_vertex
}

output "gemini_vertex" {
  description = "Si el servicio tiene encendido Gemini en Vertex (el respaldo)."
  value       = var.gemini_vertex
}

output "claude_bedrock" {
  description = "Si el servicio tiene encendido Claude en Bedrock (el plan B de la IA)."
  value       = var.claude_bedrock
}

output "alta" {
  description = "Si el servicio sirve la página de alta con Embedded Signup."
  value       = var.alta
}

output "recordatorios" {
  description = "Si el servicio lleva encendido el tick de los recordatorios."
  value       = var.recordatorios
}

output "panel" {
  description = "Si el servicio sirve el panel del negocio."
  value       = var.panel
}

output "claude_bedrock_model" {
  description = "El modelo de Claude en Bedrock que lleva el servicio (CLAUDE_BEDROCK_MODEL), para que los tests de cada entorno lo comprueben."
  value       = var.claude_bedrock_model
}
