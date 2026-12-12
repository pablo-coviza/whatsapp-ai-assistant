# terraform test, sin credenciales: el proveedor es un mock y no llama a AWS.
#
# Con el mock, el json de un aws_iam_policy_document no es el real (lo calcula el proveedor de verdad, y el mock devuelve
# texto al azar, que IAM rechazaría): se fija uno distinto para cada documento, solo para comprobar que el rol y la
# política usan el suyo, y lo demás se comprueba en los datos de cada sentencia, que es lo que Terraform le entrega.

# El mock inventa los atributos que calcula AWS; el proveedor real exige que un ARN lo parezca.
mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = {
      arn = "arn:aws:iam::123456789012:role/wa-entrada-bedrock"
    }
  }

  mock_resource "aws_iam_policy" {
    defaults = {
      arn = "arn:aws:iam::123456789012:policy/wa-entrada-bedrock-inferencia"
    }
  }
}

override_data {
  target = data.aws_caller_identity.actual
  values = {
    account_id = "123456789012"
  }
}

override_data {
  target = data.aws_iam_policy_document.confianza
  values = {
    json = "{\"Version\":\"2012-10-17\",\"Statement\":[{\"Sid\":\"confianza\"}]}"
  }
}

override_data {
  target = data.aws_iam_policy_document.permisos
  values = {
    json = "{\"Version\":\"2012-10-17\",\"Statement\":[{\"Sid\":\"permisos\"}]}"
  }
}

variables {
  google_sa_sub = "112233445566778899001"
}

run "solo_el_token_de_google_de_esa_cuenta_y_esa_audiencia_asume_el_rol" {
  command = apply

  assert {
    condition     = length(data.aws_iam_policy_document.confianza.statement) == 1
    error_message = "La confianza tiene una sola sentencia."
  }

  assert {
    condition     = data.aws_iam_policy_document.confianza.statement[0].effect == "Allow" && data.aws_iam_policy_document.confianza.statement[0].actions == toset(["sts:AssumeRoleWithWebIdentity"])
    error_message = "Solo se permite sts:AssumeRoleWithWebIdentity."
  }

  assert {
    condition     = [for p in data.aws_iam_policy_document.confianza.statement[0].principals : "${p.type}:${join(",", sort(p.identifiers))}"] == ["Federated:accounts.google.com"]
    error_message = "El único principal es accounts.google.com, como Federated: Google es el proveedor de identidad."
  }

  assert {
    condition = {
      for c in data.aws_iam_policy_document.confianza.statement[0].condition : c.variable => "${c.test}:${join(",", c.values)}"
      } == {
      "accounts.google.com:sub"  = "StringEquals:112233445566778899001"
      "accounts.google.com:oaud" = "StringEquals:wa-entrada-bedrock"
    }
    error_message = "Dos condiciones StringEquals: sub, la cuenta de servicio, y oaud, la audiencia. Con las dos a la vez."
  }

  assert {
    condition     = aws_iam_role.bedrock.name == "wa-entrada-bedrock" && aws_iam_role.bedrock.max_session_duration == 3600
    error_message = "El rol se llama wa-entrada-bedrock y sus credenciales duran una hora."
  }

  assert {
    condition     = aws_iam_role.bedrock.assume_role_policy == data.aws_iam_policy_document.confianza.json
    error_message = "El rol usa la confianza de arriba, sin otra."
  }
}

run "la_confianza_sigue_las_variables" {
  command = apply

  variables {
    google_sa_sub = "998877665544332211000"
    audience      = "otra-audiencia"
    role_name     = "otro-rol"
  }

  assert {
    condition = {
      for c in data.aws_iam_policy_document.confianza.statement[0].condition : c.variable => "${c.test}:${join(",", c.values)}"
      } == {
      "accounts.google.com:sub"  = "StringEquals:998877665544332211000"
      "accounts.google.com:oaud" = "StringEquals:otra-audiencia"
    }
    error_message = "La cuenta y la audiencia de la confianza son las de las variables."
  }

  assert {
    condition     = aws_iam_role.bedrock.name == "otro-rol" && aws_iam_policy.bedrock.name == "otro-rol-inferencia"
    error_message = "El nombre del rol y el de su política salen de role_name."
  }
}

run "permisos_minimos_un_modelo_y_una_accion" {
  command = apply

  assert {
    condition     = length(data.aws_iam_policy_document.permisos.statement) == 1
    error_message = "La política tiene una sola sentencia."
  }

  assert {
    condition     = data.aws_iam_policy_document.permisos.statement[0].effect == "Allow"
    error_message = "La sentencia es Allow."
  }

  assert {
    condition     = data.aws_iam_policy_document.permisos.statement[0].actions == toset(["bedrock-mantle:CreateInference"])
    error_message = "La única acción es bedrock-mantle:CreateInference: ni leer ni cambiar la retención, ni listar modelos."
  }

  assert {
    condition = data.aws_iam_policy_document.permisos.statement[0].resources == toset([
      "arn:aws:bedrock:eu-*::foundation-model/anthropic.claude-haiku-4-5",
      "arn:aws:bedrock:eu-*::foundation-model/anthropic.claude-haiku-4-5-20251001-v1:0",
      "arn:aws:bedrock:eu-west-1:123456789012:inference-profile/eu.anthropic.claude-haiku-4-5",
      "arn:aws:bedrock:eu-west-1:123456789012:inference-profile/eu.anthropic.claude-haiku-4-5-20251001-v1:0",
    ])
    error_message = "Solo Haiku 4.5 en las regiones de la UE y su perfil de la UE desde Irlanda, con el nombre corto y el de la API clásica, con la cuenta de quien aplica."
  }

  assert {
    condition = !anytrue(concat(
      [for r in data.aws_iam_policy_document.permisos.statement[0].resources : strcontains(replace(r, "arn:aws:bedrock:eu-*::foundation-model/", ""), "*")],
      [for a in data.aws_iam_policy_document.permisos.statement[0].actions : strcontains(a, "*")],
    ))
    error_message = "El único comodín es la región eu-* del modelo (el perfil de la UE enruta dentro de la UE): ninguno en Action, ni en el modelo, ni en el perfil."
  }

  assert {
    condition     = try(length(data.aws_iam_policy_document.permisos.statement[0].not_actions), 0) == 0 && try(length(data.aws_iam_policy_document.permisos.statement[0].not_resources), 0) == 0
    error_message = "Sin NotAction ni NotResource: serían un permiso casi total."
  }

  assert {
    condition     = aws_iam_policy.bedrock.policy == data.aws_iam_policy_document.permisos.json
    error_message = "La política es la de arriba, sin otra."
  }

  assert {
    condition     = aws_iam_role_policy_attachment.bedrock.role == aws_iam_role.bedrock.name && aws_iam_role_policy_attachment.bedrock.policy_arn == aws_iam_policy.bedrock.arn
    error_message = "La política mínima está unida al rol, y es la única."
  }
}

run "los_arn_siguen_la_region_y_el_modelo" {
  command = apply

  variables {
    region           = "eu-central-1"
    model_id         = "anthropic.otro-modelo"
    model_version_id = ""
  }

  assert {
    condition = data.aws_iam_policy_document.permisos.statement[0].resources == toset([
      "arn:aws:bedrock:eu-*::foundation-model/anthropic.otro-modelo",
      "arn:aws:bedrock:eu-central-1:123456789012:inference-profile/eu.anthropic.otro-modelo",
    ])
    error_message = "El perfil sale de region y model_id, el modelo va en toda la UE; sin model_version_id, solo el nombre corto."
  }
}

run "el_nombre_con_version_no_lleva_comodines" {
  command = plan

  variables {
    model_version_id = "anthropic.claude-haiku-4-5-*"
  }

  expect_failures = [var.model_version_id]
}

run "el_uniqueid_son_cifras" {
  command = plan

  variables {
    google_sa_sub = "sa-wa-entrada@acme-wa-prd.iam.gserviceaccount.com"
  }

  expect_failures = [var.google_sa_sub]
}

run "el_uniqueid_no_puede_estar_vacio" {
  command = plan

  variables {
    google_sa_sub = ""
  }

  expect_failures = [var.google_sa_sub]
}

run "la_region_es_de_la_ue" {
  command = plan

  variables {
    region = "us-east-1"
  }

  expect_failures = [var.region]
}

run "el_modelo_no_admite_comodines" {
  command = plan

  variables {
    model_id = "anthropic.*"
  }

  expect_failures = [var.model_id]
}

run "la_audiencia_no_puede_estar_vacia" {
  command = plan

  variables {
    audience = ""
  }

  expect_failures = [var.audience]
}

run "el_nombre_del_rol_es_valido" {
  command = plan

  variables {
    role_name = "rol con espacios"
  }

  expect_failures = [var.role_name]
}
