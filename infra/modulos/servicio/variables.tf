variable "project_id" {
  description = "Proyecto del entorno (acme-wa-stg o acme-wa-prd)."
  type        = string
}

variable "region" {
  description = "Región de Cloud Run."
  type        = string
  default     = "europe-west1"
}

variable "nombre" {
  description = "Nombre del servicio de Cloud Run; la cuenta se llama sa-<nombre>."
  type        = string
  default     = "wa-entrada"
}

variable "entorno" {
  description = "Valor de ASSISTANT_ENV: dev, stg o prd."
  type        = string

  validation {
    condition     = contains(["dev", "stg", "prd"], var.entorno)
    error_message = "ASSISTANT_ENV solo admite dev, stg o prd."
  }
}

variable "imagen" {
  description = "Imagen por digest (europe-docker.pkg.dev/...@sha256:...). Vacía: no se crea el servicio."
  type        = string
  default     = ""

  validation {
    condition     = var.imagen == "" || can(regex("^europe-docker\\.pkg\\.dev/[a-z0-9-]+/[a-z0-9-]+/[a-z0-9-]+(:[0-9a-f]{7,40})?@sha256:[0-9a-f]{64}$", var.imagen))
    error_message = "La imagen va por digest, desde el repositorio europe de Artifact Registry: nunca solo por etiqueta."
  }
}

variable "version_secretos" {
  description = "Versión fijada del secreto assistant-secrets."
  type        = string
  default     = "1"

  validation {
    condition     = can(regex("^[1-9][0-9]*$", var.version_secretos))
    error_message = "Versión numérica fijada, nunca latest."
  }
}

variable "version_negocios" {
  description = "Versión fijada del secreto assistant-businesses."
  type        = string
  default     = "1"

  validation {
    condition     = can(regex("^[1-9][0-9]*$", var.version_negocios))
    error_message = "Versión numérica fijada, nunca latest."
  }
}

variable "base_datos" {
  description = "Base de Firestore a la que puede acceder la aplicación."
  type        = string
}

variable "whatsapp_api_base_url" {
  description = "URL de la Graph API de Meta con su versión (v26.0, la vigente el 18/10/2026)."
  type        = string
  default     = "https://graph.facebook.com/v26.0"

  validation {
    condition     = can(regex("^https://graph\\.facebook\\.com/v[0-9]+\\.0$", var.whatsapp_api_base_url))
    error_message = "Debe ser https://graph.facebook.com/vNN.0."
  }
}

variable "min_instancias" {
  description = "Instancias mínimas: 0 sin tráfico real; 1 solo en el piloto de prod."
  type        = number
  default     = 0
}

variable "max_instancias" {
  description = "Instancias máximas (arquitectura 8)."
  type        = number
  default     = 5
}

variable "memoria" {
  description = "Memoria del contenedor. En local, la app usa unos 350 MB sin límite de heap."
  type        = string
  default     = "1Gi"
}

variable "proteccion_borrado" {
  description = "Impide que Terraform borre el servicio."
  type        = bool
  default     = true
}

variable "publico" {
  description = "Sin IAM de invocación, para que Meta llame al webhook. Lo pide cada entorno; por defecto, cerrado."
  type        = bool
  default     = false
}

variable "chat_web" {
  description = "Enciende el chat de la web de Pablo (POST /web/chat, solo desde pablocoviza.com). Solo en prd. Los de los clientes no van aquí: van en assistant-businesses (infra/README.md, paso 13)."
  type        = bool
  default     = false
}

variable "chat_web_audio" {
  description = "Enciende el micrófono del chat de la web de Pablo (POST /web/chat-audio, docs/chat-web-api.md, «Audio»): WEB_CHAT_AUDIO_ENABLED. Solo tiene efecto con chat_web. Transcribe con Chirp 3, con la cuenta del servicio y el proyecto del entorno, como las notas de voz."
  type        = bool
  default     = false
}

variable "correo" {
  description = "Avisos por correo al negocio y a Pablo (Scaleway): ASSISTANT_EMAIL_ENABLED. Necesita secret-key, project-id y operator-address en assistant-secrets (infra/README.md, paso 14)."
  type        = bool
  default     = false
}

variable "voz" {
  description = "Notas de voz entrantes (docs/voz/03-diseno.md): el interruptor general, ASSISTANT_VOICE_ENABLED. Con él encendido, cada negocio sigue apagado hasta que tiene su documento en voice_switches (infra/scripts/voz-entrante.sh), salvo que voz_para_todos vaya a true."
  type        = bool
  default     = false
}

variable "voz_para_todos" {
  description = "La voz para todos (docs/voz/03-diseno.md, 3.14): ASSISTANT_VOICE_DEFAULT_ON. Con voz encendida, quien no tiene documento en voice_switches va con la voz encendida, también una demo recién subida; a un negocio se le apaga con infra/scripts/voz-entrante.sh (off). Sin voz no hace nada."
  type        = bool
  default     = false
}

variable "claude_vertex" {
  description = "Claude en Vertex como primer eslabón. Falso donde no tiene cuota: si no, cada llamada falla y abre el circuito."
  type        = bool
  default     = true
}

variable "gemini_vertex" {
  description = "Gemini en Vertex, el respaldo de Claude: GEMINI_VERTEX_ENABLED. Falso solo un rato, para probar Bedrock a solas (infra/README.md, paso 19): con Gemini encendido, una prueba de Bedrock que fallara pasaría por buena porque contestaría Gemini."
  type        = bool
  default     = true
}

variable "claude_bedrock" {
  description = "El plan B de la IA, Claude en Amazon Bedrock (Irlanda): CLAUDE_BEDROCK_ENABLED. Apagado hasta que Pablo decida el subencargado (infra/README.md, paso 19). Necesita el rol de AWS de infra/aws/bedrock (claude_bedrock_role_arn)."
  type        = bool
  default     = false
}

variable "claude_bedrock_role_arn" {
  description = "El ARN del rol de AWS que asume el asistente con el token de Google (la salida role_arn de infra/aws/bedrock): CLAUDE_BEDROCK_ROLE_ARN. Solo hace falta con claude_bedrock encendido."
  type        = string
  default     = ""

  validation {
    condition     = !var.claude_bedrock || var.claude_bedrock_role_arn != ""
    error_message = "Con Claude en Bedrock encendido hace falta claude_bedrock_role_arn (la salida role_arn de infra/aws/bedrock)."
  }

  validation {
    condition     = var.claude_bedrock_role_arn == "" || can(regex("^arn:aws:iam::[0-9]{12}:role/[A-Za-z0-9+=,.@_/-]+$", var.claude_bedrock_role_arn))
    error_message = "El rol de AWS es un ARN de IAM: arn:aws:iam::<cuenta de 12 cifras>:role/<nombre>."
  }
}

variable "claude_bedrock_model" {
  description = "El modelo de Claude en Bedrock: CLAUDE_BEDROCK_MODEL. Sin prefijo, la llamada se queda en la región (en bedrock-mantle el nombre sin prefijo es «una sola región»); con eu., su perfil de inferencia de la UE, que enruta a seis regiones de la UE y necesita la retención cero fijada en cada una (infra/aws/bedrock/README.md, paso 9). El rol de infra/aws/bedrock solo deja llamar a estos dos."
  type        = string
  default     = "anthropic.claude-haiku-4-5"

  validation {
    condition     = can(regex("^(eu\\.)?anthropic\\.[a-z0-9][a-z0-9.:-]*$", var.claude_bedrock_model))
    error_message = "El modelo lleva el prefijo anthropic. (regional) o eu.anthropic. (perfil de la UE): un perfil us. o global. sacaría los datos de la UE."
  }
}

variable "alta" {
  description = "La página de alta con Embedded Signup (GET /alta): SIGNUP_ENABLED. Necesita meta_app_id, config_id_alta y la clave de invitaciones en assistant-secrets (infra/README.md, paso 15)."
  type        = bool
  default     = false

  validation {
    condition     = !var.alta || (var.meta_app_id != "" && var.config_id_alta != "")
    error_message = "Con el alta encendida hacen falta meta_app_id y config_id_alta."
  }
}

variable "meta_app_id" {
  description = "El id de la app de Meta (no es secreto): META_APP_ID. Solo hace falta con el alta encendida."
  type        = string
  default     = ""

  validation {
    condition     = var.meta_app_id == "" || can(regex("^[0-9]{6,20}$", var.meta_app_id))
    error_message = "El id de la app de Meta son solo cifras."
  }
}

variable "config_id_alta" {
  description = "El id de la configuración de Embedded Signup de la app (no es secreto): META_SIGNUP_CONFIG_ID. Solo hace falta con el alta encendida."
  type        = string
  default     = ""

  validation {
    condition     = var.config_id_alta == "" || can(regex("^[0-9]{6,20}$", var.config_id_alta))
    error_message = "El id de la configuración de Embedded Signup son solo cifras."
  }
}

variable "panel" {
  description = "El panel del negocio (GET /panel, docs/panel-negocio.md): PANEL_ENABLED. Necesita la clave de los enlaces en assistant-secrets (panel-prd.sh clave) y el correo encendido, porque el enlace llega por correo (infra/README.md, paso 17)."
  type        = bool
  default     = false

  validation {
    condition     = !var.panel || var.correo
    error_message = "Con el panel encendido hace falta el correo: el enlace del panel llega por correo."
  }
}

variable "panel_host" {
  description = "El host en el que contesta el panel (PANEL_HOST); vacío, en el de run.app. Solo hace falta con dominio propio."
  type        = string
  default     = ""

  validation {
    condition     = var.panel_host == "" || can(regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$", var.panel_host))
    error_message = "El host del panel es un dominio en minúsculas, sin esquema ni ruta."
  }
}

variable "recordatorios" {
  description = "El tick de los recordatorios de cita (docs/recordatorios.md): TICK_ENABLED, una cuenta de servicio para Cloud Scheduler y el trabajo que llama a POST /internal/tick entre las 18:00 y las 21:00 de Madrid. Solo mandan algo los negocios con reminders en su ficha (infra/README.md, paso 16)."
  type        = bool
  default     = false
}
