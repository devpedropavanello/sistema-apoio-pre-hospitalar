#!/usr/bin/env bash
# Launcher mínimo do Keycloak na stack de demonstração.
#
# O Keycloak 26.8.1 não lê KC_DB_PASSWORD_FILE de forma nativa. Este script converte, para
# cada variável <NOME>_FILE definida, o conteúdo do arquivo (secret montado somente leitura)
# na variável <NOME> e faz exec do kc.sh com os argumentos recebidos. Assim a senha não fica
# em arquivo versionado, em linha de comando, na imagem nem no modelo do Compose.
#
# Variáveis tratadas: KC_DB_PASSWORD (operação normal) e KC_TEMP_ADMIN_PASSWORD (somente no
# comando bootstrap-admin, com o arquivo montado temporariamente e lida por
# --password:env=KC_TEMP_ADMIN_PASSWORD). O nome é propositalmente diferente de
# KC_BOOTSTRAP_ADMIN_PASSWORD: com esta, o Keycloak criaria por conta própria um segundo
# administrador temporário (temp-admin) ao inicializar o realm master.
set -Eeuo pipefail

carregar() {
  local nome="$1" indireta="${1}_FILE" arquivo valor
  arquivo="${!indireta:-}"
  [[ -n "$arquivo" ]] || return 0
  [[ -f "$arquivo" ]] || { echo "launcher: arquivo de segredo de $nome ausente." >&2; exit 78; }
  IFS= read -r valor <"$arquivo" || [[ -n "$valor" ]]
  [[ -n "$valor" ]] || { echo "launcher: segredo de $nome vazio." >&2; exit 78; }
  export "$nome=$valor"
  unset "$indireta"
}

carregar KC_DB_PASSWORD
carregar KC_TEMP_ADMIN_PASSWORD

exec /opt/keycloak/bin/kc.sh "$@"
