# terraform test del entorno, sin credenciales: el proveedor es un mock y no
# llama a Google.

mock_provider "google" {}

variables {
  project_id     = "acme-wa-stg"
  correo_alertas = "alertas@example.com"
  imagen         = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
}

run "wa_entrada_es_publico_y_no_se_borra" {
  command = apply

  assert {
    condition     = module.servicio.publico == true
    error_message = "En stg, wa-entrada es público: Meta llama sin credenciales de Google."
  }

  assert {
    condition     = module.servicio.proteccion_borrado == true
    error_message = "Un plan de stg sin TF_VAR_imagen no puede borrar wa-entrada."
  }
}

run "las_notas_de_voz_van_encendidas_en_stg" {
  command = apply

  assert {
    condition     = module.servicio.voz == true && module.servicio.voz_para_todos == true
    error_message = "En stg la voz va encendida para todos, igual que en prd: es donde se prueba antes."
  }
}

run "claude_en_bedrock_va_apagado_en_stg" {
  command = apply

  assert {
    condition     = module.servicio.claude_bedrock == false && module.servicio.gemini_vertex == true
    error_message = "El plan B de la IA (Bedrock) solo se prueba en prd y con Pablo: en stg va apagado."
  }
}
