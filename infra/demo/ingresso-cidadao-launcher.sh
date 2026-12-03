#!/bin/sh
# Launcher do ingresso remoto cidadão, compartilhado pelo proxy (Caddy) e pelo web (Next.js).
#
# Calcula UMA habilitação efetiva do ingresso remoto a partir de:
#   BFF_CIDADAO_REMOTE_ENABLED  somente o literal "true" habilita;
#   BFF_CIDADAO_REMOTE_ORIGIN   "https://" + FQDN ASCII em minúsculas (rótulos de letras minúsculas,
#                               dígitos e hífen; sem rótulo xn--, último rótulo só de letras), sem
#                               porta, caminho, credenciais, query, fragmento nem curinga;
#   prova interna               32 bytes aleatórios em 64 caracteres hexadecimais minúsculos, lidos
#                               de um arquivo montado somente leitura (BFF_CIDADAO_PROXY_PROOF_FILE,
#                               padrão /run/ingresso-cidadao/proxy-proof), com no máximo uma quebra
#                               de linha final e nenhum outro byte.
# As três condições valem cumulativamente. Se qualquer uma falhar, o launcher exporta a habilitação
# efetiva "false", descarta origem, host derivado e prova e inicia o serviço normalmente: o listener
# cidadão fica fechado e o ingresso local continua funcionando. Proxy e web executam este mesmo
# script, então recebem a mesma decisão para o mesmo ambiente e os mesmos arquivos. Quando
# habilitado, também exporta BFF_CIDADAO_REMOTE_HOST (o FQDN da origem validada), que o Caddy usa
# para recusar Host divergente e para fixar o Host encaminhado.
#
# A prova é lida do arquivo, nunca de argumentos, de variável já presente no ambiente ou de arquivo
# versionado, e jamais é impressa. As mensagens citam apenas o motivo da desabilitação.
#
# Uso: ingresso-cidadao-launcher.sh <comando> [argumentos...]   (o comando final recebe exec)
set -eu

aviso() {
  printf 'ingresso-cidadao: %s\n' "$1" >&2
}

falhar_configuracao() {
  aviso "$1"
  exit 78
}

desabilitar() {
  motivo="$1"
  shift
  aviso "modo remoto desabilitado ($motivo)."
  BFF_CIDADAO_REMOTE_ENABLED=false
  export BFF_CIDADAO_REMOTE_ENABLED
  unset BFF_CIDADAO_REMOTE_ORIGIN BFF_CIDADAO_REMOTE_HOST BFF_CIDADAO_PROXY_PROOF
  exec "$@"
}

fqdn_valido() {
  nome="$1"
  case "$nome" in
    '' | *[!a-z0-9.-]* | .* | *. | *..*) return 1 ;;
  esac
  [ "${#nome}" -le 253 ] || return 1
  case "$nome" in
    *.*) ;;
    *) return 1 ;;
  esac
  resto="$nome"
  while :; do
    rotulo="${resto%%.*}"
    case "$rotulo" in
      '' | -* | *-) return 1 ;;
      xn--*) return 1 ;;
    esac
    [ "${#rotulo}" -le 63 ] || return 1
    case "$resto" in
      *.*) resto="${resto#*.}" ;;
      *) break ;;
    esac
  done
  case "$rotulo" in
    *[!a-z]*) return 1 ;;
  esac
  [ "${#rotulo}" -ge 2 ]
}

[ "$#" -gt 0 ] || falhar_configuracao 'comando final ausente.'

if [ -n "${DEMO_CIDADAO_HTTP_PORT:-}" ]; then
  case "$DEMO_CIDADAO_HTTP_PORT" in
    *[!0-9]* | 0*) falhar_configuracao 'DEMO_CIDADAO_HTTP_PORT inválida.' ;;
  esac
  [ "${#DEMO_CIDADAO_HTTP_PORT}" -le 5 ] && [ "$DEMO_CIDADAO_HTTP_PORT" -ge 1024 ] \
    && [ "$DEMO_CIDADAO_HTTP_PORT" -le 65535 ] \
    || falhar_configuracao 'DEMO_CIDADAO_HTTP_PORT fora de 1024-65535.'
  [ "$DEMO_CIDADAO_HTTP_PORT" != "${DEMO_HTTPS_PORT:-}" ] \
    || falhar_configuracao 'DEMO_CIDADAO_HTTP_PORT não pode coincidir com DEMO_HTTPS_PORT.'
fi

arquivo_da_prova="${BFF_CIDADAO_PROXY_PROOF_FILE:-/run/ingresso-cidadao/proxy-proof}"
habilitado="${BFF_CIDADAO_REMOTE_ENABLED:-}"
origem="${BFF_CIDADAO_REMOTE_ORIGIN:-}"
unset BFF_CIDADAO_PROXY_PROOF BFF_CIDADAO_PROXY_PROOF_FILE BFF_CIDADAO_REMOTE_HOST

[ "$habilitado" = "true" ] || desabilitar 'BFF_CIDADAO_REMOTE_ENABLED diferente de true' "$@"

case "$origem" in
  https://*) fqdn="${origem#https://}" ;;
  *) desabilitar 'origem remota ausente ou sem https://' "$@" ;;
esac
fqdn_valido "$fqdn" || desabilitar 'origem remota fora do formato https://<fqdn-minúsculo>' "$@"

[ -f "$arquivo_da_prova" ] && [ -r "$arquivo_da_prova" ] || desabilitar 'arquivo da prova ausente ou ilegível' "$@"
# Leitura única e limitada (66 bytes) do arquivo inteiro, convertida por od em hexadecimal dos bytes
# originais: nenhum byte é reinterpretado ou descartado pelo shell, e "@" ou "#" literais não colidem
# com a quebra de linha (0a). O código de saída de od é verificado diretamente (sem pipeline, que
# esconderia a falha do leitor, e sem pipefail, ausente em ash/dash): qualquer erro de leitura, mesmo
# após saída parcial, descarta o que foi lido e desabilita o modo remoto. Só é aceita a prova sozinha
# (64 bytes) ou seguida de um único LF (65). A própria sequência lida é decodificada para a prova:
# não há segunda leitura do arquivo.
if ! bytes="$(LC_ALL=C od -An -v -tx1 -N 66 2>/dev/null < "$arquivo_da_prova")"; then
  bytes=''
  desabilitar 'falha na leitura do arquivo da prova' "$@"
fi
# Remove os separadores de od (espaços e quebras de linha) por divisão em palavras, sem processo externo.
hex=''
for par in $bytes; do
  hex="$hex$par"
done
bytes="$hex"
formato_invalido='arquivo da prova fora do formato (64 hexadecimais e no máximo uma quebra de linha final)'
case "${#bytes}" in
  128) ;;
  130) [ "${bytes#"${bytes%??}"}" = 0a ] || desabilitar "$formato_invalido" "$@"
       bytes="${bytes%??}" ;;
  *) desabilitar "$formato_invalido" "$@" ;;
esac
prova=''
while [ -n "$bytes" ]; do
  par="${bytes%"${bytes#??}"}"
  bytes="${bytes#??}"
  case "$par" in
    3[0-9]) prova="$prova${par#3}" ;;
    61) prova="${prova}a" ;;
    62) prova="${prova}b" ;;
    63) prova="${prova}c" ;;
    64) prova="${prova}d" ;;
    65) prova="${prova}e" ;;
    66) prova="${prova}f" ;;
    *) desabilitar "$formato_invalido" "$@" ;;
  esac
done

BFF_CIDADAO_REMOTE_ENABLED=true
BFF_CIDADAO_REMOTE_ORIGIN="$origem"
BFF_CIDADAO_REMOTE_HOST="$fqdn"
BFF_CIDADAO_PROXY_PROOF="$prova"
export BFF_CIDADAO_REMOTE_ENABLED BFF_CIDADAO_REMOTE_ORIGIN BFF_CIDADAO_REMOTE_HOST BFF_CIDADAO_PROXY_PROOF
unset prova bytes hex par formato_invalido habilitado origem fqdn arquivo_da_prova
exec "$@"
