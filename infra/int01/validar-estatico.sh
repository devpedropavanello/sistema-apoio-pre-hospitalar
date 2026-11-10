#!/usr/bin/env bash
# Validação estática da INT-01.1. Somente leitura: não inicia containers, não cria
# redes nem volumes e não imprime valores de variáveis. Uso:
#   infra/int01/validar-estatico.sh <arquivo-env-sintetico-fora-do-repositorio>
#
# Formato estrito do arquivo de ambiente: linhas em branco, comentários iniciados
# por "#" na primeira coluna e linhas CHAVE=valor, somente com as chaves INT01_*
# obrigatórias, sem repetição, sem prefixo "export", sem aspas e sem espaços, "$"
# ou "\" no valor. Chaves COMPOSE_* são rejeitadas.
set -uo pipefail

RAIZ="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
COMPOSE="$RAIZ/infra/compose.int01.yaml"
ENV_FILE="${1:-}"
FALHAS=0

OBRIGATORIAS=(INT01_PROJETO INT01_APP_DB_NAME INT01_APP_DB_USER INT01_APP_DB_PASSWORD INT01_IDENTITY_DB_NAME
  INT01_IDENTITY_DB_USER INT01_IDENTITY_DB_PASSWORD INT01_KEYCLOAK_ADMIN_USERNAME INT01_KEYCLOAK_ADMIN_PASSWORD
  INT01_KEYCLOAK_HOSTNAME INT01_KEYCLOAK_HTTPS_PORT INT01_KEYCLOAK_TLS_DIR)
PORTAS_PROIBIDAS=(5432 5433 8080 55000)

ok() { printf 'OK    %s\n' "$1"; }
falha() { printf 'FALHA %s\n' "$1"; FALHAS=$((FALHAS + 1)); }
checar() {
  local descricao="$1"
  shift
  if "$@" >/dev/null 2>&1; then ok "$descricao"; else falha "$descricao"; fi
}

if [[ -z "$ENV_FILE" || ! -f "$ENV_FILE" ]]; then
  echo "Informe o arquivo de variáveis sintéticas." >&2
  exit 2
fi
ENV_FILE="$(cd "$(dirname "$ENV_FILE")" && pwd)/$(basename "$ENV_FILE")"
if [[ "$ENV_FILE" == "$RAIZ/infra/.env" || "$ENV_FILE" == "$RAIZ/infra/keycloak/.env" ]]; then
  echo "Use um arquivo exclusivo da INT-01, nunca os .env operacionais existentes." >&2
  exit 2
fi
if [[ -n "$(env | grep -E '^(INT01_|COMPOSE_)' | cut -d= -f1)" ]]; then
  echo "Variáveis INT01_* ou COMPOSE_* presentes no ambiente do shell; remova-as antes de validar." >&2
  exit 2
fi

# Valida o formato estrito sem imprimir o conteúdo das linhas (podem conter segredos)
# e extrai somente os valores não sensíveis usados nas comparações abaixo.
FORMATO_LINHA='^([A-Z][A-Z0-9_]*)=([^[:space:]"'"'"'$\\`]*)$'
PROJETO_ENV="" HOSTNAME_ENV="" PORTA_ENV=""
validar_formato_env() {
  local linha chave valor numero=0 invalido=0
  local -A vistas=()
  while IFS= read -r linha || [[ -n "$linha" ]]; do
    numero=$((numero + 1))
    [[ -z "$linha" || "$linha" == \#* ]] && continue
    if [[ ! "$linha" =~ $FORMATO_LINHA ]]; then
      echo "Linha $numero: formato inválido (use somente CHAVE=valor, sem export, aspas, espaços, \$ ou \\)." >&2
      invalido=1
      continue
    fi
    chave="${BASH_REMATCH[1]}"
    valor="${BASH_REMATCH[2]}"
    if [[ "$chave" == COMPOSE_* ]]; then
      echo "Linha $numero: a chave $chave não é permitida (ela pode alterar o projeto Compose)." >&2
      invalido=1
    elif [[ ! " ${OBRIGATORIAS[*]} " == *" $chave "* ]]; then
      echo "Linha $numero: a chave $chave não faz parte do ambiente INT-01." >&2
      invalido=1
    elif [[ -n "${vistas[$chave]:-}" ]]; then
      echo "Linha $numero: a chave $chave está repetida." >&2
      invalido=1
    fi
    vistas[$chave]=1
    case "$chave" in
      INT01_PROJETO) PROJETO_ENV="$valor" ;;
      INT01_KEYCLOAK_HOSTNAME) HOSTNAME_ENV="$valor" ;;
      INT01_KEYCLOAK_HTTPS_PORT) PORTA_ENV="$valor" ;;
    esac
  done <"$ENV_FILE"
  return "$invalido"
}

porta_valida() {
  local p="$1" proibida
  [[ "$p" =~ ^[1-9][0-9]*$ ]] || return 1
  (( ${#p} <= 5 && p >= 1024 && p <= 65535 )) || return 1
  for proibida in "${PORTAS_PROIBIDAS[@]}"; do
    [[ "$p" != "$proibida" ]] || return 1
  done
}

validar_formato_env || exit 2
if ! porta_valida "$PORTA_ENV"; then
  echo "INT01_KEYCLOAK_HTTPS_PORT deve ser um inteiro decimal entre 1024 e 65535, fora de ${PORTAS_PROIBIDAS[*]}." >&2
  exit 2
fi
if [[ ! "$PROJETO_ENV" =~ ^[a-z0-9][a-z0-9_-]*$ ]]; then
  echo "INT01_PROJETO deve usar somente letras minúsculas, dígitos, hífen e sublinhado, iniciando por letra ou dígito." >&2
  exit 2
fi

compor() { docker compose --env-file "$ENV_FILE" -f "$COMPOSE" "$@"; }

checar "docker compose config --quiet" compor config --quiet
MODELO="$(compor config --format json 2>/dev/null)" || { echo "Modelo indisponível." >&2; exit 1; }
PROJETO="$(jq -r '.name' <<<"$MODELO")"
q() { local filtro="$1"; shift; jq -e "$@" "$filtro" <<<"$MODELO"; }

# O JSON resolvido contém credenciais: ele só trafega por entrada padrão (here-string),
# nunca por argumentos de subprocessos.
sem_referencias_anteriores() {
  local textos
  textos="$(jq -r '[.. | strings] | .[]' <<<"$MODELO")" || return 1
  ! grep -E -i -q 'pre-hospitalar_postgres_data|pre-hospitalar-identidade|pre-hospitalar-postgres|prehosp-a42|sfimoveis|^pre-hospitalar$|^pre-hospitalar_default$' <<<"$textos"
}
projeto_inedito() {
  [[ ! "$PROJETO" =~ ^(pre-hospitalar|pre-hospitalar-identidade|sfimoveis|infra|prehosp-a42-.*)$ ]]
}
hostname_coerente_com_porta() {
  local anunciado publicada
  anunciado="$(jq -r '.services.keycloak.environment.KC_HOSTNAME' <<<"$MODELO")" || return 1
  publicada="$(jq -r '.services.keycloak.ports[0].published' <<<"$MODELO")" || return 1
  [[ "$anunciado" == "https://$HOSTNAME_ENV:$PORTA_ENV" && "$publicada" == "$PORTA_ENV" ]]
}

echo "--- projeto: $PROJETO"
echo "--- projeção sanitizada (sem variáveis de ambiente)"
jq -c '.services | to_entries[] | {servico: .key, imagem: .value.image, comando: (.value.command // null),
  portas: [.value.ports[]? | {ip: .host_ip, host: (.published // "dinamica"), alvo: .target}],
  montagens: [.value.volumes[]? | {tipo: .type, alvo: .target, somente_leitura: (.read_only // false), cria_origem: .bind.create_host_path}],
  redes: (.value.networks | keys), depende_de: (.value.depends_on // {} | keys)}' <<<"$MODELO"
jq -c '{redes: (.networks | to_entries | map({chave: .key, nome: .value.name, externa: (.value.external // false)})), volumes_topo: (.volumes // {} | keys)}' <<<"$MODELO"

echo "--- verificações"
checar "0  formato estrito do arquivo de ambiente, sem chaves COMPOSE_*" validar_formato_env
checar "0b porta HTTPS válida (1024-65535, fora das proibidas)" porta_valida "$PORTA_ENV"
checar "0c projeto resolvido pelo Compose é exatamente INT01_PROJETO" test "$PROJETO" = "$PROJETO_ENV"
checar "1  ambos os PostgreSQL usam tmpfs em /var/lib/postgresql/data" q '
  [.services["app-postgres"], .services["identity-postgres"]]
  | all(.volumes | length == 1 and .[0].type == "tmpfs" and .[0].target == "/var/lib/postgresql/data")'
checar "2  nenhum volume nomeado, anônimo ou volume de topo" q '
  ([.services[].volumes[]? | select(.type == "volume")] | length == 0) and ((.volumes // {}) | length == 0)'
checar "3  nenhuma rede externa, nome global ou network_mode" q '
  ([.networks[] | select(.external == true)] | length == 0)
  and ([.networks[] | select(.name | startswith($p + "_") | not)] | length == 0)
  and ([.services[] | select(has("network_mode"))] | length == 0)' --arg p "$PROJETO"
checar "3b nenhum container_name em qualquer serviço" q '
  [.services[] | select(has("container_name"))] | length == 0'
checar "4  nenhuma referência a containers, volumes ou projetos anteriores" sem_referencias_anteriores
checar "4b projeto não reutiliza nome existente" projeto_inedito
checar "5  PostgreSQL da aplicação: somente 127.0.0.1, porta do host dinâmica" q '
  .services["app-postgres"].ports
  | length == 1 and .[0].host_ip == "127.0.0.1" and .[0].target == 5432 and ((.[0].published // "") == "")'
checar "6  PostgreSQL da identidade sem portas publicadas" q '.services["identity-postgres"] | has("ports") | not'
checar "7  Keycloak publica somente HTTPS (8443) em 127.0.0.1" q '
  .services.keycloak.ports | length == 1 and .[0].host_ip == "127.0.0.1" and .[0].target == 8443 and ((.[0].published // "") != "")'
checar "8  porta 9000 não publicada" q '[.services[].ports[]? | select(.target == 9000)] | length == 0'
checar "9  nenhuma publicação HTTP (8080) e HTTP desabilitado no Keycloak" q '
  ([.services[].ports[]? | select(.target == 8080)] | length == 0)
  and (.services.keycloak.environment.KC_HTTP_ENABLED == "false")
  and (.services.keycloak.command | index("--http-enabled=false") != null)'
checar "10 binds restritos ao realm versionado e ao diretório TLS" q '
  [.services[].volumes[]? | select(.type == "bind")]
  | length == 2 and all(.target == "/opt/keycloak/data/import/pre-hospitalar-realm.json" or .target == "/opt/keycloak/conf/tls")'
checar "10b diretório TLS fora do repositório" q '
  [.services.keycloak.volumes[] | select(.target == "/opt/keycloak/conf/tls") | .source]
  | .[0] as $s | ($s | startswith("/")) and ($s != $r) and ($s | startswith($r + "/") | not)' --arg r "$RAIZ"
checar "11 binds somente leitura e sem criação silenciosa de caminhos" q '
  [.services[].volumes[]? | select(.type == "bind")] | all(.read_only == true and .bind.create_host_path == false)'
checar "11b realm montado a partir do arquivo versionado" q '
  .services.keycloak.volumes[] | select(.target | endswith("pre-hospitalar-realm.json")) | .source == ($r + "/infra/keycloak/pre-hospitalar-realm.json")' --arg r "$RAIZ"
checar "12 sem privilégios indevidos" q '
  ([.services[] | select(.privileged == true or .pid == "host" or .ipc == "host" or .userns_mode == "host" or has("devices"))] | length == 0)
  and ([.services[] | select(((.cap_drop // []) == ["ALL"] and ((.security_opt // []) | index("no-new-privileges:true") != null)) | not)] | length == 0)
  and (.services.keycloak | has("cap_add") | not)
  and ([.services[].volumes[]? | select(.source != null and (.source | test("docker.sock")))] | length == 0)'
checar "12b capacidades do PostgreSQL limitadas ao conjunto já adotado" q '
  [.services["app-postgres"], .services["identity-postgres"]]
  | all((.cap_add | sort) == ["CHOWN","DAC_OVERRIDE","FOWNER","SETGID","SETUID"])'
checar "imagens com tags fixas (sem latest)" q '
  .services["app-postgres"].image == "postgres:17.11" and .services["identity-postgres"].image == "postgres:17.11"
  and .services.keycloak.image == "quay.io/keycloak/keycloak:26.8.1"'
checar "redes: aplicação isolada da identidade; Keycloak somente na rede de identidade" q '
  (.services["app-postgres"].networks | keys) == ["app"]
  and (.services["identity-postgres"].networks | keys) == ["identity"]
  and (.services.keycloak.networks | keys) == ["identity"]'
checar "KC_HOSTNAME e porta publicada correspondem a INT01_KEYCLOAK_HOSTNAME e INT01_KEYCLOAK_HTTPS_PORT" hostname_coerente_com_porta

TEMPORARIO="$(mktemp)"
trap 'rm -f "$TEMPORARIO"' EXIT
chmod 600 "$TEMPORARIO"
for variavel in "${OBRIGATORIAS[@]}"; do
  grep -v -E "^${variavel}=" "$ENV_FILE" >"$TEMPORARIO"
  if docker compose --env-file "$TEMPORARIO" -f "$COMPOSE" config --quiet >/dev/null 2>&1; then
    falha "13 ausência de $variavel é rejeitada"
  else
    ok "13 ausência de $variavel é rejeitada"
  fi
done

cd "$RAIZ" || exit 1
checar "14 compose.yaml, compose.oidc.yaml e realm intactos" git diff --quiet HEAD -- infra/compose.yaml infra/compose.oidc.yaml infra/keycloak infra/.env.example

echo "--- falhas: $FALHAS"
[[ "$FALHAS" -eq 0 ]]
