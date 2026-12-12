# Paneles de la fase 1 (plan 4.5): Ahora, Consumo y coste y Llamadas a la IA.
# El JSON vive en paneles/ y lo valida DashboardsTest contra el esquema oficial
# de la API. Se lee con file(), no con templatefile(): las leyendas llevan
# ${metric.labels...}, que son de Cloud Monitoring, no de Terraform. El único
# marcador propio es __PROYECTO__, en las consultas SQL.

locals {
  paneles = toset(["ahora", "consumo", "llamadas_ia"])
}

resource "google_monitoring_dashboard" "panel" {
  for_each = local.paneles

  project        = var.project_id
  dashboard_json = replace(file("${path.module}/paneles/${each.key}.json"), "__PROYECTO__", var.project_id)

  depends_on = [google_logging_metric.catalogo, google_project_service.apis]
}
