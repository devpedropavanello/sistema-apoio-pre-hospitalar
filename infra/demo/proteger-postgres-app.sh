#!/usr/bin/env bash
# Guard dos clusters PostgreSQL da stack de demonstração (compose.demo.yaml).
#
# Atua como ENTRYPOINT dos serviços app-postgres e identity-postgres, antes do entrypoint
# oficial da imagem. Impede que um volume ausente, vazio, substituído ou pertencente a outro
# ambiente seja aberto (ou inicializado) por engano: o identificador físico do cluster
# (system_identifier, lido por pg_controldata) deve coincidir com a referência mantida FORA
# do volume, no diretório de estado do operador, montada somente leitura.
#
# Modos (primeiro argumento):
#   postgres ...      Operação cotidiana: valida e delega ao entrypoint oficial. Qualquer
#                     divergência encerra o processo ANTES da escuta TCP. Nunca inicializa.
#   --inicializar     Preparação explícita de volume NOVO: exige PGDATA vazio e referência
#                     ausente; inicializa o cluster (docker-enforce-initdb.sh) e encerra.
#   --identificar     Imprime o system_identifier do cluster existente (somente leitura).
#   --verificar       Valida referência x cluster sem iniciar o servidor (código de saída).
#
# O guard nunca cria nem sobrescreve a referência; quem registra o identificador de um
# cluster recém-criado é o procedimento de preparação (docs/implantacao-demo.md).
# Variáveis: DEMO_PG_REFERENCIA (arquivo da referência) e PGDATA (diretório de dados).
set -Eeuo pipefail

PGDATA_ESPERADO="/var/lib/postgresql/data"
REFERENCIA="${DEMO_PG_REFERENCIA:-/run/demo/referencia/system-identifier}"
NOME="${DEMO_PG_NOME:-postgres}"

recusar() {
  echo "guard[$NOME]: RECUSADO: $1" >&2
  exit 78
}

informar() {
  echo "guard[$NOME]: $1" >&2
}

validar_pgdata() {
  [[ "${PGDATA:-}" == "$PGDATA_ESPERADO" ]] || recusar "PGDATA divergente do esperado."
  [[ -d "$PGDATA" ]] || recusar "diretório de dados ausente (volume não montado)."
}

cluster_existe() {
  [[ -s "$PGDATA/PG_VERSION" ]]
}

ler_referencia() {
  [[ -f "$REFERENCIA" && ! -L "$REFERENCIA" ]] || recusar "referência de identidade ausente ou inválida."
  local valor
  valor="$(tr -d '[:space:]' <"$REFERENCIA")"
  [[ "$valor" =~ ^[0-9]{10,24}$ ]] || recusar "referência de identidade com formato inválido."
  printf '%s' "$valor"
}

identificador_do_cluster() {
  local saida identificador
  if [[ "$(id -u)" == "0" ]]; then
    saida="$(gosu postgres pg_controldata "$PGDATA" 2>/dev/null)" || recusar "pg_controldata não leu o cluster."
  else
    saida="$(pg_controldata "$PGDATA" 2>/dev/null)" || recusar "pg_controldata não leu o cluster."
  fi
  identificador="$(sed -n 's/^Database system identifier: *//p' <<<"$saida" | tr -d '[:space:]')"
  [[ "$identificador" =~ ^[0-9]{10,24}$ ]] || recusar "identificador do cluster ilegível."
  printf '%s' "$identificador"
}

verificar_referencia() {
  validar_pgdata
  cluster_existe || recusar "cluster inexistente em PGDATA; a inicialização é um procedimento explícito (--inicializar)."
  local esperado atual
  esperado="$(ler_referencia)"
  atual="$(identificador_do_cluster)"
  [[ "$atual" == "$esperado" ]] || recusar "identidade física do cluster diverge da referência registrada."
  informar "identidade do cluster confere com a referência."
}

case "${1:-}" in
  --identificar)
    validar_pgdata
    cluster_existe || recusar "cluster inexistente em PGDATA."
    identificador_do_cluster
    echo
    ;;
  --verificar)
    verificar_referencia
    ;;
  --inicializar)
    validar_pgdata
    cluster_existe && recusar "já existe cluster em PGDATA; inicialização negada."
    if [[ -n "$(ls -A "$PGDATA" 2>/dev/null | grep -v '^lost+found$' || true)" ]]; then
      recusar "PGDATA não está vazio; inicialização negada."
    fi
    [[ ! -e "$REFERENCIA" ]] || recusar "já existe referência de identidade para este serviço; inicialização negada."
    informar "inicializando cluster novo."
    exec docker-enforce-initdb.sh postgres
    ;;
  postgres)
    verificar_referencia
    exec docker-entrypoint.sh "$@"
    ;;
  *)
    recusar "argumento não reconhecido; use postgres, --inicializar, --identificar ou --verificar."
    ;;
esac
