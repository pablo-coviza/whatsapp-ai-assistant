# Sin backend remoto, a propósito: es la cuenta de AWS de Pablo y se aplica una sola vez, desde Cloud Shell
# (README.md de esta carpeta). El estado queda en terraform.tfstate, en la carpeta donde se aplica (el disco de
# Cloud Shell se conserva entre sesiones); no lleva secretos, porque el rol no tiene claves, y no se sube al
# repo (.gitignore). Si se perdiera, se borran a mano el rol y la política en la consola de IAM y se vuelve a aplicar.
terraform {
  required_version = ">= 1.16.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}
