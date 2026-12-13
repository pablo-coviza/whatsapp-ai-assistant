# terraform test del entorno, sin credenciales: el proveedor es un mock y no
# llama a Google.

mock_provider "google" {}

variables {
  project_id              = "acme-wa-prd"
  correo_alertas          = "alertas@example.com"
  imagen                  = "europe-docker.pkg.dev/acme-ops/asistente/wa-entrada:0123abc@sha256:0000000000000000000000000000000000000000000000000000000000000000"
  meta_app_id             = "1000000000000001"
  config_id_alta          = "1000000000000006"
  claude_bedrock_role_arn = "arn:aws:iam::123456789012:role/wa-entrada-bedrock"
}

run "wa_entrada_es_publico_y_no_se_borra" {
  command = apply

  assert {
    condition     = module.servicio.publico == true
    error_message = "En prd, hasta el borde (E1b), wa-entrada es público: Meta llama sin credenciales de Google."
  }

  assert {
    condition     = module.servicio.proteccion_borrado == true
    error_message = "Un plan de prd sin TF_VAR_imagen no puede borrar wa-entrada."
  }

  assert {
    condition     = module.servicio.chat_web == true
    error_message = "El chat de la web de Pablo va encendido en prd."
  }

  assert {
    condition     = module.servicio.chat_web_audio == true
    error_message = "El micrófono del chat de la web de Pablo va encendido en prd."
  }

  assert {
    condition     = module.servicio.claude_vertex == true
    error_message = "Claude en Vertex va encendido en prd, como primer eslabón, desde que Google concedió su cuota (22/11/2026)."
  }

  assert {
    condition     = module.servicio.claude_bedrock == false && module.servicio.gemini_vertex == true
    error_message = "Mientras la cuenta de AWS tenga la cuota de Haiku 4.5 a cero, prd va con Gemini: Bedrock apagado y Gemini encendido (el 1/11/2026 se encendió Bedrock y los negocios recibieron la respuesta fija). El día que Bedrock conteste, los dos defaults cambian en un commit."
  }

  assert {
    condition     = module.servicio.voz == true && module.servicio.voz_para_todos == true
    error_message = "Las notas de voz van encendidas en prd para todos, negocios y demos, desde el sí escrito de Pablo del 13/11/2026 (docs/voz/03-diseno.md, 3.14 y decisión 12)."
  }

  assert {
    condition     = module.servicio.correo == true
    error_message = "Los avisos por correo van encendidos en prd: sin ellos, el traspaso a persona no llega a nadie."
  }

  assert {
    condition     = module.servicio.alta == true
    error_message = "La página de alta va encendida en prd en cuanto se le pasa el config_id de Embedded Signup."
  }

  assert {
    condition     = module.servicio.panel == true && module.servicio.recordatorios == true
    error_message = "El panel del negocio y los recordatorios van encendidos en prd."
  }
}

run "sin_configuracion_de_embedded_signup_no_hay_alta" {
  command = apply

  variables {
    config_id_alta = ""
  }

  assert {
    condition     = module.servicio.alta == false
    error_message = "Sin el id de la configuración de Embedded Signup, la página de alta no existe."
  }
}

run "sin_imagen_no_hay_servicio" {
  command = plan

  variables {
    imagen = ""
  }

  assert {
    condition     = module.servicio.url == null
    error_message = "Sin imagen no se crea el servicio de prd."
  }
}

run "encender_bedrock_y_apagar_gemini_el_dia_que_conteste" {
  command = apply

  variables {
    claude_bedrock = true
    gemini_vertex  = false
  }

  assert {
    condition     = module.servicio.claude_bedrock == true && module.servicio.gemini_vertex == false && module.servicio.claude_bedrock_model == "anthropic.claude-haiku-4-5"
    error_message = "Lo que será el default cuando AWS dé cuota (y lo que vale para la prueba de humo con dos export): Bedrock encendido con Haiku 4.5 en Irlanda y Gemini apagado."
  }
}

run "sin_bedrock_ni_gemini_no_hay_plan" {
  command = plan

  variables {
    gemini_vertex = false
  }

  expect_failures = [var.gemini_vertex]
}
