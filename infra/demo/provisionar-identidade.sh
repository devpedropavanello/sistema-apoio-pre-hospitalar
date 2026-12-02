#!/bin/sh
# Provisionamento idempotente da identidade da demonstração (realm pre-hospitalar).
#
# Procedimento EXPLÍCITO, executado no host com Docker, jq e flock (sem Java, Maven ou Node.js). Usa
# a Admin REST nativa do Keycloak por um helper bash dentro do contêiner do Keycloak
# (127.0.0.1:8080, rede privada): o kcadm não aceita senha sem TTY, e este caminho mantém
# senhas e tokens FORA de linhas de comando (credenciais seguem por stdin).
#
#   DEMO_RUNTIME_DIR=<DEMO_STATE_DIR> infra/demo/provisionar-identidade.sh \
#       [--projeto NOME] [--remover-admin-temporario] [--rotacionar-segredo-bff] \
#       [--recuperar-autoridade] [--redefinir-senha-operador ID] [--autorizar-temporario ID]...
#
# Ponto de entrada administrativo ÚNICO: o provisionamento online e a recuperação offline
# (--recuperar-autoridade) são modos do mesmo processo, sob a MESMA exclusão mútua.
#
# Ordem: valida o .env (sem parâmetros ausentes ou duplicados) e o diretório de estado canônico;
# adquire a exclusão mútua (flock) do par daemon Docker + projeto ANTES de qualquer operação
# administrativa; no modo de recuperação, executa a fase offline (abaixo); confirma projeto,
# contêineres, identidade física do cluster de identidade (guard) e o datasource EFETIVO do Keycloak
# (variáveis, rede e conexões vivas no cluster verificado); seleciona a credencial administrativa
# pela AUTORIZAÇÃO (não apenas pela autenticação); verifica, sem alterar nada, todo o estado
# conhecido (tema, cliente pre-hospitalar-bff, papéis, contas e a IDENTIDADE das contas existentes)
# e só então aplica as mutações, conferindo cada uma: tema, cliente BFF (callback e web origin
# exatos, segredo autorizado), contas sintéticas CENTRAL e REGULADOR (senha e matrícula TOTP pelo
# fluxo nativo) e a conta operacional, com papéis de realm-management que dão administração AMPLA
# do realm pre-hospitalar (não do master). Valida a autorização efetiva da conta operacional. Com
# --remover-admin-temporario, remove os administradores temporários do master (somente depois
# dessa validação). O inventário do master é estruturado (ID, username, realm e o atributo nativo
# is_temporary_admin do Keycloak 26.8.1); só é temporário (identificação) quem tem o nome de um
# temporário deste procedimento E o atributo nativo "true"; qualquer outra conta (inclusive com nome
# coincidente) interrompe ANTES de qualquer exclusão. Ser temporário NÃO autoriza a exclusão: ela exige
# autorização vinculada ao ID exato, neste daemon Docker, projeto, cluster de identidade verificado e
# realm master, vinda de (a) registro de procedência gravado quando a conta foi criada pelo próprio
# procedimento (trabalho/admin-temporarios.autorizados, pelo bootstrap da preparação inicial; ou o
# registro gravado no marcador da pendência pela própria recuperação; ambos no formato v2, com
# daemon, projeto, cluster, realm, ID e nome) ou (b) confirmação explícita do operador
# (--autorizar-temporario ID, repetível, somente para esta execução). Registros sem procedência
# comprovada para o ambiente efetivo (formato anterior sem o daemon, UUID puro na pendência, outro
# daemon, projeto, cluster ou realm) são ignorados e NUNCA autorizam; não são migrados. A limpeza tem duas
# fases: (1) validação INTEGRAL, sem nenhuma exclusão: cluster, realm, autorizações por ID e consulta pela
# Admin REST de TODOS os alvos (ID, nome e atributo nativo); qualquer temporário sem autorização ou qualquer
# divergência/indeterminação em QUALQUER alvo preserva todas as contas, não exclui nada e interrompe com o
# diagnóstico; (2) exclusão somente dos IDs validados, a autoridade em uso por último, declarada apenas com a
# AUSÊNCIA confirmada por novo inventário somente leitura do cluster de identidade verificado. Não há
# atomicidade entre as chamadas REST da fase 2: uma falha durante ela pode deixar estado parcial, reconciliado
# pela reexecução. Com --rotacionar-segredo-bff, e somente com o cliente já
# provisionado, substitui o segredo vigente pelo conteúdo de secrets/bff-oidc.env (sem a opção, um
# segredo divergente interrompe).
#
# Credenciais: a conta operacional é usada somente se autenticar E tiver os papéis exigidos. O
# administrador temporário (temp-bootstrap, realm master) só é usado se a conta operacional for
# recusada ou não tiver autorização suficiente, se secrets/bootstrap-admin-senha existir e se o
# temporário tiver autorização sobre o realm. Erro de transporte nunca leva ao fallback. Recusa de
# autenticação nunca é tratada como prova de ausência de uma conta.
#
# Identidade antes de privilégios: nenhuma conta existente recebe papéis sem prova de identidade.
# Conta operacional: o provedor autentica a credencial autorizada (password grant, scope openid) e o
# id_token da MESMA resposta deve ter sub = ID localizado administrativamente, preferred_username,
# iss e aud esperados, com a sessão (sid) presente entre as sessões administrativas desse ID. Contas
# CENTRAL/REGULADOR sem papéis: somente com matrícula TOTP pendente e sem OTP, e com o provedor
# aceitando a senha autorizada ("Account is not fully set up"; nenhum token é emitido antes da
# matrícula). Uma conta criada nesta execução também é provada antes do mapeamento. Credencial
# divergente interrompe sem conceder papéis; não há redefinição automática.
# --redefinir-senha-operador ID: recuperação EXPLÍCITA da credencial perdida da conta operacional,
# somente com autoridade temporária, com o ID informado igual ao ID localizado, marcador conferido e
# a credencial autorizada comprovadamente recusada; preserva ID, TOTP e demais credenciais e limpa o
# bloqueio temporário de força bruta SOMENTE desse ID (o bloqueio recusa até a senha correta). Se a
# credencial autorizada já autentica o ID informado (prova por id_token e sid), a redefinição já foi
# aplicada (ou é desnecessária) e NÃO é repetida: a reexecução do mesmo comando prossegue.
#
# Recuperação (--recuperar-autoridade, implica a remoção dos temporários), sob o lock: confere o
# arquivo Compose do projeto, o guard e o inventário do master (somente leitura; conta fora dos
# temporários autorizados interrompe sem alterar nada); prepara a PENDÊNCIA (diretório privado
# secrets/recuperacao.pendente com conta e senha, publicado por rename) de uma autoridade DISTINTA por
# tentativa (temp-recuperacao-<carimbo UTC>) ou retoma a pendência válida sem gerar outra senha (uma
# pendência incompleta ou no formato anterior interrompe sem descartar nada); se a autoridade ainda
# não existe, para o Keycloak, confirma POSITIVAMENTE a inatividade (inclusive de execuções avulsas),
# executa o bootstrap-admin nativo (o rc não basta: na 26.8.1 ele termina com 0 quando a conta já
# existe) e confirma a criação no banco (marcador "criada"; com a conta comprovadamente ausente
# imediatamente antes do bootstrap offline, o marcador registra o ID criado e a procedência (v2), que
# passam a ser a autorização de exclusão dessa autoridade; sem a procedência do ID, o marcador fica vazio e a
# exclusão exige --autorizar-temporario). A presença da conta prova a criação, não
# o término do processo avulso: imediatamente antes de TODO início do Keycloak permanente (inclusive
# na retomada), o permanente é parado, a inatividade de todos os contêineres do serviço (avulsos
# inclusive) é confirmada, o guard e a conta são reconfirmados; um avulso ativo ou indeterminado
# mantém o Keycloak parado. Depois autentica a autoridade com a credencial pendente e segue o fluxo
# normal; remove os temporários autorizados, confirma a ausência no banco e só então descarta a
# pendência (rename). Autoridade já criada e já ausente com o master vazio: a pendência só é
# descartada depois de confirmada a autoridade operacional. secrets/bootstrap-admin-senha nunca é
# substituído.
#
# Autorização de exclusão (R4-02, R5-02): o realm master só fica sem usuários depois que TODOS os temporários
# presentes tiverem autorização vinculada ao ID. Um temporário legítimo criado por outra intervenção é
# preservado até o operador confirmar o ID. Um ID autorizado ausente do inventário é tratado como já
# removido (reexecução após resposta perdida); nenhum ID autoriza nada em outro daemon, projeto, cluster ou realm.
#
# Idempotência e retomada: o que já está no estado esperado é preservado (IDs, senhas, TOTP,
# papéis, segredo vigente); uma conta criada com o marcador do provisionamento e sem papéis
# (execução interrompida) é retomada com os papéis exigidos, após a prova de identidade. Qualquer
# outro estado diferente do esperado interrompe com diagnóstico ANTES da primeira mutação; não há
# modo de sobrescrita. Não há atomicidade entre as chamadas: após uma interrupção, reexecute o
# mesmo comando para reconciliar. O progresso (sem segredos) é registrado em
# trabalho/provisionamento.log. Não imprime segredos.
#
# Códigos de saída: 0 sucesso; 1 falha, divergência ou erro na abertura/aquisição do lock; 2 uso;
# 75 SOMENTE conflito: outro procedimento administrativo em andamento (mesmo daemon e projeto);
# 130/143 interrompido por SIGINT/SIGTERM (preservados mesmo se a limpeza ou o registro falharem).
set -eu

REALM=pre-hospitalar
CLIENTE_BFF=pre-hospitalar-bff
CLIENTE_API=pre-hospitalar-api
TEMA=apoio-profissional
CALLBACK_CAMINHO=/api/profissional/auth/callback
OPERADOR=operador-demo
CENTRAL=central-demo
REGULADOR=regulador-demo
ADMIN_TEMP_BOOTSTRAP=temp-bootstrap
ADMIN_TEMP_PADRAO=temp-admin
PAPEIS_OPERADOR="manage-clients,manage-realm,manage-users,query-clients,query-users,view-clients,view-realm,view-users"
PROJETO=pre-hospitalar-demo
REMOVER_TEMP=nao
ROTACIONAR_BFF=nao
MODO=provisionar
REDEFINIR_OPERADOR=""
REDEFINIR_EXECUTAR=nao
AUTORIZAR_IDS=""
ARQ_PROGRESSO=""

uso() {
  echo "uso: DEMO_RUNTIME_DIR=<dir> $0 [--projeto NOME] [--remover-admin-temporario] [--rotacionar-segredo-bff] [--recuperar-autoridade] [--redefinir-senha-operador ID] [--autorizar-temporario ID]..." >&2
  exit 2
}
falha() {
  echo "ERRO: $*" >&2
  exit 1
}
info() { echo "$*"; }
progresso() {
  [ -z "$ARQ_PROGRESSO" ] || printf '%s projeto=%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$PROJETO" "$*" >>"$ARQ_PROGRESSO"
}

while [ $# -gt 0 ]; do
  case "$1" in
    --projeto) [ $# -ge 2 ] || uso; PROJETO="$2"; shift 2 ;;
    --remover-admin-temporario) REMOVER_TEMP=sim; shift ;;
    --rotacionar-segredo-bff) ROTACIONAR_BFF=sim; shift ;;
    --recuperar-autoridade) MODO=recuperar; REMOVER_TEMP=sim; shift ;;
    --redefinir-senha-operador) [ $# -ge 2 ] || uso; REDEFINIR_OPERADOR="$2"; shift 2 ;;
    --autorizar-temporario)
      [ $# -ge 2 ] || uso
      printf '%s\n' "$2" | grep -Eqx '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}' || falha "ID de autorização de exclusão inválido (UUID esperado)."
      AUTORIZAR_IDS="$AUTORIZAR_IDS $2"; shift 2 ;;
    *) uso ;;
  esac
done

[ -n "${DEMO_RUNTIME_DIR:-}" ] || uso
[ -z "$AUTORIZAR_IDS" ] || [ "$REMOVER_TEMP" = sim ] || falha "--autorizar-temporario exige --remover-admin-temporario ou --recuperar-autoridade."
if [ -n "$REDEFINIR_OPERADOR" ]; then
  case "$REDEFINIR_OPERADOR" in
    *[!0-9a-f-]*) falha "ID da conta operacional inválido." ;;
  esac
  [ ${#REDEFINIR_OPERADOR} -eq 36 ] || falha "ID da conta operacional inválido."
fi
case "$PROJETO" in
  [a-z0-9]*) ;;
  *) falha "nome de projeto inválido." ;;
esac
case "$PROJETO" in
  *[!a-z0-9_-]*) falha "nome de projeto inválido." ;;
esac
for _cmd in jq docker flock; do
  command -v "$_cmd" >/dev/null 2>&1 || falha "$_cmd é necessário no host."
done
ARQ_ENV="$DEMO_RUNTIME_DIR/.env"
[ -f "$ARQ_ENV" ] || falha "arquivo .env não encontrado em DEMO_RUNTIME_DIR."
valor_env() { # chave; exige exatamente uma definição
  _n=$(grep -c "^$1=" "$ARQ_ENV" || true)
  [ "$_n" -eq 1 ] || falha "parâmetro $1 ausente ou ambíguo no .env ($_n definições)."
  sed -n "s/^$1=//p" "$ARQ_ENV"
}
PORTAL=$(valor_env DEMO_PORTAL_HOST) || exit 1
IDENT=$(valor_env DEMO_IDENTITY_HOST) || exit 1
PORTA=$(valor_env DEMO_HTTPS_PORT) || exit 1
ESTADO=$(valor_env DEMO_STATE_DIR) || exit 1
DB_IDENT=$(valor_env DEMO_IDENTITY_DB_NAME) || exit 1
DONO_IDENT=$(valor_env DEMO_IDENTITY_DB_OWNER) || exit 1
ADMIN_DB_IDENT=$(valor_env DEMO_IDENTITY_DB_ADMIN_USER) || exit 1
[ -n "$PORTAL" ] && [ -n "$IDENT" ] && [ -n "$PORTA" ] && [ -n "$ESTADO" ] || falha ".env incompleto."
for _id in "$DB_IDENT" "$DONO_IDENT" "$ADMIN_DB_IDENT"; do
  case "$_id" in
    "" | [!a-z_]* | *[!a-z0-9_]*) falha "nome de banco ou papel inválido no .env." ;;
  esac
done
ESTADO_LOGICO=$(cd "$DEMO_RUNTIME_DIR" && pwd) || falha "DEMO_RUNTIME_DIR inacessível."
[ "$ESTADO" = "$ESTADO_LOGICO" ] || falha "DEMO_STATE_DIR difere de DEMO_RUNTIME_DIR."
ESTADO_CANON=$(cd "$ESTADO" && pwd -P) || falha "diretório de estado inacessível."
ORIGEM="https://$PORTAL:$PORTA"
CALLBACK="$ORIGEM$CALLBACK_CAMINHO"
SEGREDOS="$ESTADO_CANON/secrets"
TRABALHO="$ESTADO_CANON/trabalho"
ARQ_AUTORIZ="$TRABALHO/admin-temporarios.autorizados"
for f in operador-senha usuario-central-senha usuario-regulador-senha bff-oidc.env; do
  [ -f "$SEGREDOS/$f" ] || falha "segredo ausente: $f."
done

um_container() {
  _ids=$(docker ps -q --filter "label=com.docker.compose.project=$PROJETO" \
    --filter "label=com.docker.compose.service=$1" --filter status=running) || falha "daemon Docker indisponível."
  [ "$(printf '%s\n' "$_ids" | grep -c .)" -eq 1 ] || falha "esperado exatamente um contêiner $1 em execução no projeto $PROJETO."
  printf '%s' "$_ids"
}

# 1. O diretório de estado informado é o que o projeto em execução usa (cópias e caminhos
#    alternativos são recusados; um link simbólico converge para o mesmo diretório canônico).
DAEMON=$(docker info --format '{{.ID}}' 2>/dev/null) || falha "daemon Docker indisponível."
case "$DAEMON" in
  "" | *[!A-Za-z0-9:-]*) falha "identificador do daemon Docker inválido." ;;
esac
IDP=$(um_container identity-postgres) || exit 1
FONTE_REF=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/run/demo/referencia"}}{{.Source}}{{end}}{{end}}' "$IDP") \
  || falha "não foi possível inspecionar o contêiner identity-postgres."
FONTE_REF_CANON=$(cd "$FONTE_REF" 2>/dev/null && pwd -P) || falha "referência do cluster de identidade montada de um caminho inacessível."
[ "$FONTE_REF_CANON" = "$ESTADO_CANON/referencias/identity-postgres" ] \
  || falha "o projeto $PROJETO usa outro diretório de estado; provisionamento interrompido."

# 2. Exclusão mútua: flock no arquivo estável do par daemon + projeto, mantido por toda a execução e
#    compartilhado pelos dois modos (provisionamento e recuperação), sem segunda aquisição interna.
#    O descritor é herdado pelos subprocessos: o bloqueio só é liberado quando o último termina.
mkdir -p "$TRABALHO"
chmod 700 "$TRABALHO"
TMP_SEGREDO=""
limpar() { # nunca falha: uma falha de limpeza não pode substituir o código de saída
  if [ -n "$TMP_SEGREDO" ]; then rm -f "$TMP_SEGREDO" 2>/dev/null || true; fi
  return 0
}
interrompido() { # codigo sinal; o código 130/143 prevalece sobre falhas de limpeza e de registro
  trap - INT TERM
  limpar
  { progresso "interrompido por $2"; } 2>/dev/null || true
  echo "INTERROMPIDO ($2): nenhuma nova operação administrativa será iniciada. Uma operação já enviada ao Keycloak pode ter sido concluída; reexecute o mesmo comando para reconciliar (uma credencial pendente de recuperação é preservada)." >&7 || true
  exit "$1"
}
exec 7>&2   # stderr original: o trap pode executar dentro de um comando com stderr redirecionado
trap limpar EXIT
trap 'interrompido 130 SIGINT' INT
trap 'interrompido 143 SIGTERM' TERM
ARQ_LOCK="$TRABALHO/provisionar-$(printf '%s' "$DAEMON" | tr ':' '-')-$PROJETO.flock"
[ ! -L "$ARQ_LOCK" ] || falha "o arquivo de exclusão mútua é um link simbólico; nada foi alterado."
( : >>"$ARQ_LOCK" ) 2>/dev/null || falha "não foi possível abrir o arquivo de exclusão mútua; nada foi alterado."
exec 9>>"$ARQ_LOCK"
chmod 600 "$ARQ_LOCK"
RC_LOCK=0
flock -n -E 99 9 || RC_LOCK=$?
case "$RC_LOCK" in
  0) ;;
  99)
    echo "ERRO: outro procedimento administrativo (provisionamento ou recuperação) do projeto $PROJETO está em andamento neste daemon Docker; nada foi alterado." >&2
    exit 75 ;;
  *) falha "erro ao adquirir a exclusão mútua (flock terminou com $RC_LOCK); não é um conflito; nada foi alterado." ;;
esac
ARQ_PROGRESSO="$TRABALHO/provisionamento.log"
info "exclusão mútua adquirida (flock; projeto $PROJETO; modo $MODO)"
progresso "inicio (modo $MODO)"

# 2a. Consultas de estado com confirmação POSITIVA: falha de consulta, resposta malformada ou estado
#     desconhecido nunca equivalem a ausência ou a inatividade.
sql_identidade() { # SQL somente leitura (default_transaction_read_only) no cluster de identidade em IDP
  docker exec -e PGOPTIONS='-c default_transaction_read_only=on' "$IDP" \
    psql -U "$ADMIN_DB_IDENT" -d "$DB_IDENT" -Atq -v ON_ERROR_STOP=1 -c "$1" 2>/dev/null
}
temporario_autorizado() { # username; somente os administradores temporários conhecidos deste procedimento
  case "$1" in
    "$ADMIN_TEMP_PADRAO" | "$ADMIN_TEMP_BOOTSTRAP") return 0 ;;
    temp-recuperacao-[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]t[0-9][0-9][0-9][0-9][0-9][0-9]z) return 0 ;;
  esac
  return 1
}
# Inventário estruturado do master: ID, username, realm e o atributo NATIVO is_temporary_admin (gravado pelo
# bootstrap-admin do Keycloak 26.8.1 em user_attribute; conferido na 26.8.1). Sempre um array JSON, nunca linha nula.
SQL_MASTER="select coalesce(json_agg(json_build_object('id', u.id, 'username', u.username, 'realm', r.name, 'temporario', (select coalesce(json_agg(coalesce(a.long_value, a.value) order by a.id), '[]') from user_attribute a where a.user_id = u.id and a.name = 'is_temporary_admin')) order by u.username), '[]') from user_entity u join realm r on r.id = u.realm_id where r.name = 'master'"
conferir_master() { # define MASTER (inventário JSON); interrompe diante de inventário indeterminado ou de conta não autorizada
  _r=$(sql_identidade "select count(*) from realm where name = 'master'") \
    || falha "consulta somente leitura ao cluster de identidade indisponível; estado dos administradores temporários não confirmado."
  [ "$_r" = 1 ] || falha "realm master não confirmado no cluster de identidade; estado dos administradores temporários não confirmado."
  MASTER=$(sql_identidade "$SQL_MASTER") \
    || falha "consulta somente leitura ao realm master indisponível; estado dos administradores temporários não confirmado."
  printf '%s' "$MASTER" | jq -e 'type == "array" and all(.[]; type == "object" and .realm == "master"
      and (.id | type == "string" and test("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"))
      and (.username | type == "string" and test("^[a-z0-9._@-]+$")) and (.temporario | type == "array"))' >/dev/null 2>&1 \
    || falha "inventário do realm master malformado ou indeterminado; estado dos administradores temporários não confirmado; nenhuma conta do realm master foi criada ou removida nesta verificação."
  _inesperada=$(printf '%s' "$MASTER" | jq -r '[.[] | select(.temporario != ["true"])] | first | if . == null then "" else .username + " (ID " + .id + ", sem o atributo nativo is_temporary_admin=true)" end')
  [ -z "$_inesperada" ] || falha "autoridade administrativa inesperada no realm master: $_inesperada; nenhuma conta do realm master foi criada ou removida nesta verificação."
  set -f
  for _u in $(printf '%s' "$MASTER" | jq -r '.[].username'); do
    temporario_autorizado "$_u" || { set +f; falha "administrador temporário não relacionado a este procedimento no realm master ($_u); nenhuma conta do realm master foi criada ou removida nesta verificação."; }
  done
  set +f
}
presente_no_master() { printf '%s' "$MASTER" | jq -e --arg u "$1" 'any(.[]; .username == $u)' >/dev/null; }
master_vazio() { [ "$(printf '%s' "$MASTER" | jq 'length')" = 0 ]; }
nomes_no_master() { printf '%s' "$MASTER" | jq -r '[.[] | .username + " (ID " + .id + ")"] | join(", ")'; }
# Autorização de exclusão (R4-02): separada da identificação. Nunca inferida por nome, prefixo, carimbo ou atributo nativo.
sid_identidade() { # identidade física do cluster de identidade (referência externa que o guard confirma); define SID_IDENT
  SID_IDENT=$(tr -d '[:space:]' <"$ESTADO_CANON/referencias/identity-postgres/system-identifier" 2>/dev/null) || SID_IDENT=""
  [ ${#SID_IDENT} -eq 19 ] && [ -z "$(printf '%s' "$SID_IDENT" | tr -d '0-9')" ] \
    || falha "referência externa da identidade física do cluster de identidade ausente ou inválida; autorizações de exclusão não avaliadas; nada foi alterado."
}
REGEX_UUID='[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'
REGEX_REG_V2="v2\\|[A-Za-z0-9:-]+\\|[a-z0-9][a-z0-9_-]*\\|[0-9]{19}\\|[A-Za-z0-9._-]+\\|$REGEX_UUID\\|[a-z0-9._@-]+"
REGEX_REG_V1="v1\\|[a-z0-9][a-z0-9_-]*\\|[0-9]{19}\\|master\\|$REGEX_UUID\\|[a-z0-9._@-]+"
registro_procedencia() { # id username; registro v2 do AMBIENTE EFETIVO (daemon, projeto, cluster, realm master, ID e nome)
  printf 'v2|%s|%s|%s|master|%s|%s\n' "$DAEMON" "$PROJETO" "$SID_IDENT" "$1" "$2"
}
registro_id() { # arquivo com um registro v2 ou com um UUID puro (formato anterior); imprime o ID do v2 (vazio no formato anterior)
  awk -F'|' '$1 == "v2" { print $6 }' "$1"
}
carregar_autorizacoes() { # define AUT_LISTA ("id|username" com procedência comprovada; "id|*" = confirmação explícita) e AUT_IGNORADOS
  AUT_LISTA=""; AUT_IGNORADOS=0
  sid_identidade
  if [ -e "$ARQ_AUTORIZ" ] || [ -L "$ARQ_AUTORIZ" ]; then
    [ -f "$ARQ_AUTORIZ" ] && [ ! -L "$ARQ_AUTORIZ" ] || falha "registro de autorizações de exclusão não é um arquivo regular (trabalho/admin-temporarios.autorizados); nada foi alterado."
    _reg=$(cat "$ARQ_AUTORIZ") || falha "registro de autorizações de exclusão ilegível; nada foi alterado."
    _mal=$(printf '%s\n' "$_reg" | grep -v '^$' | grep -Evx "$REGEX_REG_V2|$REGEX_REG_V1" || true)
    [ -z "$_mal" ] || falha "registro de autorizações de exclusão malformado (trabalho/admin-temporarios.autorizados); nada foi alterado."
    _total=$(printf '%s\n' "$_reg" | grep -c -v '^$' || true)
    AUT_LISTA=$(printf '%s\n' "$_reg" | awk -F'|' -v d="$DAEMON" -v p="$PROJETO" -v s="$SID_IDENT" '$1 == "v2" && $2 == d && $3 == p && $4 == s && $5 == "master" { print $6 "|" $7 }')
    AUT_IGNORADOS=$((_total - $(printf '%s' "$AUT_LISTA" | grep -c . || true)))
  fi
  if [ "$MODO" = recuperar ] && pendencia_valida && [ -s "$PEND/criada" ]; then
    _c=$(cat "$PEND/conta")
    _i=$(registro_id "$PEND/criada")
    if [ -n "$_i" ] && [ "$(cat "$PEND/criada")" = "$(registro_procedencia "$_i" "$_c")" ]; then
      AUT_LISTA=$(printf '%s\n%s|%s' "$AUT_LISTA" "$_i" "$_c")
    else
      AUT_IGNORADOS=$((AUT_IGNORADOS + 1))
    fi
  fi
  for _x in $AUTORIZAR_IDS; do AUT_LISTA=$(printf '%s\n%s|*' "$AUT_LISTA" "$_x"); done
}
classificar_exclusoes() { # autoridade; define ALVOS ("id|username", a autoridade por último) e PRESERVAR; usa MASTER
  carregar_autorizacoes
  _aut="$AUT_LISTA"
  _sel='($a | split("\n") | map(select(length > 0) | split("|") | {id: .[0], u: .[1]})) as $aut | def autorizada: . as $c | any($aut[]; .id == $c.id and (.u == "*" or .u == $c.username));'
  ALVOS=$(printf '%s' "$MASTER" | jq -r --arg a "$_aut" --arg x "$1" "$_sel"'[.[] | select(autorizada)] | (map(select(.username != $x)) + map(select(.username == $x)))[] | .id + "|" + .username') \
    || falha "classificação das autorizações de exclusão falhou; nada foi alterado."
  PRESERVAR=$(printf '%s' "$MASTER" | jq -r --arg a "$_aut" "$_sel"'[.[] | select(autorizada | not)] | map(.username + " (ID " + .id + ")") | join(", ")') \
    || falha "classificação das autorizações de exclusão falhou; nada foi alterado."
  for _x in $AUTORIZAR_IDS; do
    printf '%s' "$MASTER" | jq -e --arg i "$_x" 'any(.[]; .id == $i)' >/dev/null \
      || info "autorização explícita do ID $_x: não consta do inventário do realm master (ignorada; nada a excluir)."
  done
}
recusar_nao_autorizados() { # complemento da mensagem
  _nota=""
  [ "${AUT_IGNORADOS:-0}" -eq 0 ] || _nota="$AUT_IGNORADOS registro(s) de autorização sem procedência comprovada para este ambiente (daemon, projeto, cluster de identidade e realm; formato anterior, outro ambiente ou incompleto) foi(ram) IGNORADO(S) e não autoriza(m) nada. "
  falha "exclusão NÃO autorizada para: $PRESERVAR. Todas as contas foram PRESERVADAS e nenhuma exclusão foi executada; a limpeza dos temporários NÃO foi concluída. $1${_nota}Confirme o ID de cada conta no cluster de identidade verificado e autorize-o explicitamente (--autorizar-temporario <ID>) ou mantenha a conta (docs/implantacao-demo.md, seção 12)."
}
exigir_exclusoes_autorizadas() { # recuperação: ANTES de qualquer alteração, todo temporário atual precisa de autorização vinculada ao ID
  classificar_exclusoes "$AUT_CONTA"
  [ -z "$PRESERVAR" ] || recusar_nao_autorizados "Nenhuma alteração foi feita (nenhuma autoridade criada; Keycloak e pendência intactos). "
}
inativo_confirmado() { # serviço; autoriza SOMENTE ausência confirmada ou contêineres exited/created coerentes do projeto
  _ids=$(docker ps -aq --no-trunc --filter "label=com.docker.compose.project=$PROJETO" --filter "label=com.docker.compose.service=$1") \
    || { echo "ERRO: consulta ao Docker falhou ($1); estado não confirmado." >&2; return 1; }
  set -f
  for _id in $_ids; do
    case "$_id" in
      *[!0-9a-f]*) set +f; echo "ERRO: resposta do Docker malformada ($1); estado não confirmado." >&2; return 1 ;;
    esac
    [ ${#_id} -eq 64 ] || { set +f; echo "ERRO: resposta do Docker malformada ($1); estado não confirmado." >&2; return 1; }
    _st=$(docker inspect -f '{{.State.Status}}|{{.State.Running}}|{{.State.Paused}}|{{.State.Restarting}}|{{.State.Dead}}|{{index .Config.Labels "com.docker.compose.project"}}|{{index .Config.Labels "com.docker.compose.service"}}' "$_id") \
      || { set +f; echo "ERRO: inspeção do contêiner $(printf '%.12s' "$_id") ($1) falhou; estado não confirmado." >&2; return 1; }
    case "$_st" in
      "exited|false|false|false|false|$PROJETO|$1" | "created|false|false|false|false|$PROJETO|$1") ;;
      *) set +f; echo "ERRO: $1: contêiner $(printf '%.12s' "$_id") em estado '${_st%%|*}' (não comprovadamente inativo)." >&2; return 1 ;;
    esac
  done
  set +f
}

# 2b. Modo de recuperação: fase offline, sob o MESMO lock, antes de qualquer outra operação administrativa.
#     Pendência = UM diretório privado (conta, senha e o marcador "criada"), preparado por inteiro em um diretório
#     temporário do mesmo filesystem e publicado por rename; descartado por rename seguido de remoção. Restos de preparo
#     (nunca publicados, nunca usados) e de descarte (renomeados só após as pós-condições) são removidos sob o lock.
PEND="$SEGREDOS/recuperacao.pendente"
PEND_LEGADO_SENHA="$SEGREDOS/recuperacao-admin-senha.pendente"
PEND_LEGADO_CONTA="$TRABALHO/recuperacao-admin.pendente"
AUT_CONTA="$ADMIN_TEMP_BOOTSTRAP"
AUT_SENHA="$SEGREDOS/bootstrap-admin-senha"
RECUP_REMOVIDA=nao
pendencia_valida() { # exatamente conta (nome autorizado) e senha (48 hex), além do marcador opcional "criada"
  [ -d "$PEND" ] && [ ! -L "$PEND" ] || return 1
  for _f in conta senha; do [ -f "$PEND/$_f" ] && [ ! -L "$PEND/$_f" ] || return 1; done
  if [ -e "$PEND/criada" ] || [ -L "$PEND/criada" ]; then
    [ -f "$PEND/criada" ] && [ ! -L "$PEND/criada" ] || return 1
    [ ! -s "$PEND/criada" ] || { [ "$(wc -l <"$PEND/criada")" -eq 1 ] && grep -Eqx "$REGEX_UUID|$REGEX_REG_V2" "$PEND/criada"; } || return 1
  fi
  [ -z "$(find "$PEND" -mindepth 1 -maxdepth 1 ! -name conta ! -name senha ! -name criada -print 2>&1)" ] || return 1
  [ "$(wc -l <"$PEND/conta")" -eq 1 ] && [ "$(wc -c <"$PEND/senha")" -eq 48 ] && grep -qx '[0-9a-f]\{48\}' "$PEND/senha" || return 1
  _c=$(cat "$PEND/conta")
  case "$_c" in temp-recuperacao-*) temporario_autorizado "$_c" ;; *) return 1 ;; esac
}
marcar_criada() { # [ID]: com o ID, a procedência da conta foi comprovada nesta execução (registro v2 = autorização de exclusão); sem ele, só a presença
  [ -z "${1:-}" ] || sid_identidade
  [ -f "$PEND/criada" ] || (umask 027 && { if [ -n "${1:-}" ]; then registro_procedencia "$1" "$AUT_CONTA"; fi; } >"$PEND/criada") \
    || falha "não foi possível registrar a criação de $AUT_CONTA na pendência; pendência preservada; reexecute o mesmo comando."
}
liberar_inicio_keycloak() { # verificação ÚNICA imediatamente anterior a todo início do Keycloak permanente pela recuperação
  dc stop --timeout 60 keycloak >/dev/null 2>&1 \
    || falha "não foi possível parar o Keycloak permanente para confirmar o término das operações offline; Keycloak NÃO iniciado; credencial pendente preservada."
  inativo_confirmado keycloak \
    || falha "operação offline do Keycloak (contêiner avulso, como um bootstrap-admin) ativa ou com término não confirmado: o Keycloak permanente NÃO foi iniciado; credencial pendente preservada; nenhum novo bootstrap; reexecute o mesmo comando depois do término (docs/implantacao-demo.md, seção 12.2)."
  [ "$(um_container identity-postgres)" = "$IDP" ] || falha "o contêiner identity-postgres mudou durante a recuperação; Keycloak NÃO iniciado; credencial pendente preservada."
  docker exec "$IDP" /bin/bash /usr/local/bin/proteger-postgres.sh --verificar >/dev/null 2>&1 \
    || falha "a identidade física do cluster de identidade não confere com a referência; Keycloak NÃO iniciado; credencial pendente preservada."
  conferir_master
  presente_no_master "$AUT_CONTA" || falha "$AUT_CONTA não consta do banco de identidade na verificação anterior ao início; Keycloak NÃO iniciado; credencial pendente preservada."
  progresso "recuperação: término das operações offline confirmado (nenhum contêiner keycloak ativo); identidade do banco reconfirmada"
}
if [ "$MODO" = recuperar ]; then
  COMPOSE_ARQ="$(cd "$(dirname "$0")/.." && pwd -P)/compose.demo.yaml"
  dc() { docker compose --env-file "$ARQ_ENV" -p "$PROJETO" -f "$COMPOSE_ARQ" "$@"; }
  _cf=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.config_files"}}' "$IDP") \
    || falha "não foi possível inspecionar o contêiner identity-postgres."
  _cf_canon="$(cd "$(dirname "$_cf")" 2>/dev/null && pwd -P)/$(basename "$_cf")" || _cf_canon=""
  [ -f "$COMPOSE_ARQ" ] && [ "$_cf_canon" = "$COMPOSE_ARQ" ] \
    || falha "o projeto $PROJETO não foi criado pelo arquivo Compose deste checkout; recuperação interrompida sem alterações."
  docker exec "$IDP" /bin/bash /usr/local/bin/proteger-postgres.sh --verificar >/dev/null 2>&1 \
    || falha "a identidade física do cluster de identidade não confere com a referência; recuperação interrompida."
  conferir_master
  for _l in "$PEND_LEGADO_SENHA" "$PEND_LEGADO_CONTA"; do
    if [ -e "$_l" ] || [ -L "$_l" ]; then
      falha "pendência de recuperação no formato anterior ($(basename "$_l")); nada foi alterado nem descartado: reconcilie-a explicitamente (docs/implantacao-demo.md, seção 12.2)."
    fi
  done
  for _r in "$SEGREDOS"/.recuperacao-preparo.* "$SEGREDOS"/.recuperacao-descartada.*; do
    [ -e "$_r" ] || [ -L "$_r" ] || continue
    [ -d "$_r" ] && [ ! -L "$_r" ] || falha "resto inesperado de pendência ($(basename "$_r")); nada foi alterado."
    rm -rf "$_r" || falha "não foi possível remover o resto de pendência $(basename "$_r"); nada foi alterado."
    info "recuperação: resto de preparo ou de descarte (nunca utilizado) removido: $(basename "$_r")"
  done
  if [ -e "$PEND" ] || [ -L "$PEND" ]; then
    pendencia_valida \
      || falha "pendência de recuperação incompleta ou indeterminada (secrets/recuperacao.pendente); nada foi alterado nem descartado (docs/implantacao-demo.md, seção 12.2)."
    AUT_CONTA=$(cat "$PEND/conta")
    exigir_exclusoes_autorizadas
    info "recuperação: retomando a pendência de $AUT_CONTA (nenhuma nova credencial será gerada)"
  else
    AUT_CONTA="temp-recuperacao-$(date -u +%Y%m%dt%H%M%Sz)"
    ! presente_no_master "$AUT_CONTA" || falha "a conta $AUT_CONTA já existe; aguarde um segundo e reexecute."
    exigir_exclusoes_autorizadas
    _prep=$(mktemp -d "$SEGREDOS/.recuperacao-preparo.XXXXXX") || falha "não foi possível preparar a pendência; nada foi alterado."
    if ! (chmod 750 "$_prep" && umask 027 && od -An -tx1 -N24 /dev/urandom | tr -d ' \n' >"$_prep/senha" \
      && printf '%s\n' "$AUT_CONTA" >"$_prep/conta") 2>/dev/null || [ "$(wc -c <"$_prep/senha")" -ne 48 ]; then
      rm -rf "$_prep"
      falha "não foi possível preparar a credencial pendente; nada foi alterado."
    fi
    { [ ! -e "$PEND" ] && [ ! -L "$PEND" ] && mv -T "$_prep" "$PEND"; } 2>/dev/null \
      || { rm -rf "$_prep"; falha "não foi possível publicar a pendência (rename); nenhuma operação administrativa foi executada."; }
    pendencia_valida || falha "a pendência publicada não confere; nenhuma operação administrativa foi executada (docs/implantacao-demo.md, seção 12.2)."
    progresso "recuperação: pendência publicada (rename) para $AUT_CONTA"
    info "recuperação: credencial pendente preparada e publicada atomicamente para a autoridade distinta $AUT_CONTA"
  fi
  AUT_SENHA="$PEND/senha"
  if presente_no_master "$AUT_CONTA"; then
    marcar_criada
    info "recuperação: $AUT_CONTA já existe no banco de identidade (criação confirmada; o término das operações offline é confirmado antes de religar o Keycloak)"
  elif [ -f "$PEND/criada" ]; then
    master_vazio \
      || falha "a autoridade de recuperação $AUT_CONTA foi criada e já não existe, mas o master ainda contém $(nomes_no_master): estado indeterminado; pendência preservada; nada foi alterado (docs/implantacao-demo.md, seção 12.2)."
    RECUP_REMOVIDA=sim
    info "recuperação: $AUT_CONTA já foi removida e o master está sem usuários; a pendência só será descartada depois de confirmada a autoridade operacional"
  else
    dc stop --timeout 60 keycloak >/dev/null 2>&1 \
      || falha "não foi possível parar o Keycloak; nenhuma operação offline foi executada; credencial pendente preservada."
    inativo_confirmado keycloak \
      || falha "o Keycloak não está comprovadamente inativo; bootstrap NÃO executado; credencial pendente preservada."
    conferir_master
    ! presente_no_master "$AUT_CONTA" \
      || falha "a conta $AUT_CONTA passou a existir antes do bootstrap offline: a origem da conta não pode ser comprovada; Keycloak mantido parado; credencial pendente preservada; confirme o ID e reexecute com --autorizar-temporario <ID>."
    progresso "recuperação: keycloak parado (inatividade confirmada); $AUT_CONTA comprovadamente ausente; bootstrap de $AUT_CONTA"
    info "recuperação: Keycloak parado (inatividade confirmada); bootstrap-admin nativo de $AUT_CONTA"
    RC_BOOT=0
    dc run --rm --no-deps -T -v "$PEND/senha:/run/bootstrap/senha:ro" -e KC_TEMP_ADMIN_PASSWORD_FILE=/run/bootstrap/senha \
      keycloak bootstrap-admin user --username="$AUT_CONTA" --password:env=KC_TEMP_ADMIN_PASSWORD --no-prompt </dev/null >/dev/null 2>&1 || RC_BOOT=$?
    conferir_master
    presente_no_master "$AUT_CONTA" \
      || falha "o bootstrap-admin (rc $RC_BOOT) não criou $AUT_CONTA; credencial pendente preservada; Keycloak mantido parado; reexecute o mesmo comando."
    _novo=$(printf '%s' "$MASTER" | jq -r --arg u "$AUT_CONTA" '[.[] | select(.username == $u) | .id] | if length == 1 then .[0] else empty end')
    [ -n "$_novo" ] || falha "o ID de $AUT_CONTA não pôde ser estabelecido no inventário; credencial pendente preservada; Keycloak mantido parado; reexecute o mesmo comando (a exclusão exigirá --autorizar-temporario)."
    marcar_criada "$_novo"
    progresso "recuperação: $AUT_CONTA criada offline (ID $_novo registrado como procedência; bootstrap rc $RC_BOOT; término ainda não confirmado)"
    info "recuperação: $AUT_CONTA criada (presença confirmada no banco; a criação não comprova o término do processo avulso)"
  fi
  if [ "$RECUP_REMOVIDA" = nao ]; then
    liberar_inicio_keycloak
    dc up -d --wait --no-build --pull never keycloak >/dev/null 2>&1 \
      || falha "o Keycloak não voltou saudável; credencial pendente preservada; reexecute o mesmo comando."
    progresso "recuperação: keycloak religado"
    info "recuperação: término das operações offline confirmado; Keycloak religado"
  fi
fi

# 3. Projeto, contêineres, identidade física do cluster e datasource efetivo do Keycloak
KC=$(um_container keycloak) || exit 1
IDP=$(um_container identity-postgres) || exit 1
ENV_KC=$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$KC") || falha "não foi possível inspecionar o contêiner keycloak."
valor_kc() { printf '%s\n' "$ENV_KC" | sed -n "s/^$1=//p"; }
[ "$(valor_kc KC_HOSTNAME)" = "https://$IDENT:$PORTA" ] || falha "KC_HOSTNAME do contêiner diverge do .env."
docker exec "$IDP" /bin/bash /usr/local/bin/proteger-postgres.sh --verificar >/dev/null 2>&1 \
  || falha "a identidade física do cluster de identidade não confere com a referência; provisionamento interrompido."
info "identidade física do cluster de identidade: confere com a referência"
[ "$(valor_kc KC_DB)" = postgres ] && [ "$(valor_kc KC_DB_URL_HOST)" = identity-postgres ] \
  && [ "$(valor_kc KC_DB_URL_PORT)" = 5432 ] && [ "$(valor_kc KC_DB_URL_DATABASE)" = "$DB_IDENT" ] \
  && [ "$(valor_kc KC_DB_USERNAME)" = "$DONO_IDENT" ] \
  || falha "datasource do Keycloak diverge do .env (host, porta, banco ou usuário)."
if printf '%s\n' "$ENV_KC" | grep -Eq '^KC_DB_(URL|URL_PROPERTIES|SCHEMA)='; then
  falha "datasource do Keycloak com URL, propriedades ou schema alternativos; destino ambíguo."
fi
[ "$(docker inspect -f '{{json .Config.Cmd}}' "$KC")" = '["start"]' ] || falha "comando do Keycloak diferente do esperado (start)."
REDE_IDP="${PROJETO}_db_identidade"
ip_na_rede() { docker inspect -f "{{with index .NetworkSettings.Networks \"$REDE_IDP\"}}{{.IPAddress}}{{end}}" "$1"; }
IP_KC=$(ip_na_rede "$KC") || falha "rede de identidade não inspecionável."
IP_IDP=$(ip_na_rede "$IDP") || falha "rede de identidade não inspecionável."
[ -n "$IP_KC" ] && [ -n "$IP_IDP" ] || falha "keycloak e identity-postgres não compartilham a rede $REDE_IDP."
[ "$(docker network inspect -f '{{.Internal}}/{{len .Containers}}' "$REDE_IDP")" = "true/2" ] \
  || falha "a rede $REDE_IDP não é interna ou contém contêineres inesperados."
case " $(docker inspect -f "{{with index .NetworkSettings.Networks \"$REDE_IDP\"}}{{join .Aliases \" \"}}{{end}}" "$IDP") " in
  *" identity-postgres "*) ;;
  *) falha "identity-postgres não responde pelo nome esperado na rede $REDE_IDP." ;;
esac
docker exec "$KC" bash -c 'exec 3<>/dev/tcp/127.0.0.1/9000 && printf "GET /health/ready HTTP/1.0\r\n\r\n" >&3 && head -n 1 <&3' 2>/dev/null \
  | grep -q ' 200 ' || falha "Keycloak não está pronto (health/ready)."
CONEXOES=$(docker exec "$IDP" psql -U "$ADMIN_DB_IDENT" -d "$DB_IDENT" -Atq -v ON_ERROR_STOP=1 -c \
  "select count(*) from pg_stat_activity where usename = '$DONO_IDENT' and datname = '$DB_IDENT' and client_addr = '$IP_KC'::inet" 2>/dev/null) \
  || falha "não foi possível consultar as conexões do cluster de identidade."
[ "$CONEXOES" -gt 0 ] 2>/dev/null \
  || falha "o Keycloak não mantém conexões no cluster de identidade verificado; destino real não confirmado."
info "datasource efetivo do Keycloak: conectado ao cluster verificado ($CONEXOES conexões)"

# 4. Cliente REST dentro do contêiner do Keycloak (credenciais e tokens somente por stdin)
HELPER=$(
  cat <<'FIM'
export LC_ALL=C
metodo=$1; caminho=$2; tipo=${3:-application/json}
IFS= read -r auth || true
corpo=$(cat)
exec 3<>/dev/tcp/127.0.0.1/8080
{
  printf '%s %s HTTP/1.0\r\nHost: localhost:8080\r\nAccept: application/json\r\n' "$metodo" "$caminho"
  [ -z "$auth" ] || printf 'Authorization: %s\r\n' "$auth"
  if [ -n "$corpo" ] || [ "$metodo" = POST ] || [ "$metodo" = PUT ]; then
    printf 'Content-Type: %s\r\nContent-Length: %s\r\n' "$tipo" "${#corpo}"
  fi
  printf '\r\n%s' "$corpo"
} >&3
IFS= read -r linha <&3 || true
status=${linha#* }; status=${status%% *}
loc=
while IFS= read -r h <&3; do
  h=${h%$'\r'}
  [ -n "$h" ] || break
  case $h in [Ll]ocation:*) loc=${h#*: } ;; esac
done
echo "STATUS=$status"
echo "LOCATION=$loc"
cat <&3
FIM
)
TOKEN=""
STATUS=""
LOCAL=""
CORPO=""
ENVIO=""
chamar() { # metodo caminho [tipo]; corpo em ENVIO (limpa ao final); define STATUS, LOCAL e CORPO (STATUS vazio = transporte)
  _r=$(
    {
      if [ -n "$TOKEN" ]; then printf 'Bearer %s\n' "$TOKEN"; else printf '\n'; fi
      printf '%s' "$ENVIO"
    } | docker exec -i "$KC" bash -c "$HELPER" _ "$1" "$2" "${3:-application/json}"
  ) || _r=""
  ENVIO=""
  STATUS=$(printf '%s\n' "$_r" | sed -n '1s/^STATUS=//p')
  case "$STATUS" in
    [1-5][0-9][0-9]) ;;
    *) STATUS="" ;;
  esac
  LOCAL=$(printf '%s\n' "$_r" | sed -n '2s/^LOCATION=//p')
  CORPO=$(printf '%s\n' "$_r" | sed '1,2d')
}
obter() { ENVIO=""; chamar GET "$1"; }
esperar_status() { # esperado descricao
  [ "$STATUS" = "$1" ] && return 0
  [ -n "$STATUS" ] || falha "$2 (erro de transporte ou Keycloak indisponível; estado não confirmado, reexecute para reconciliar)."
  _msg=$(printf '%s' "$CORPO" | jq -r '(.errorMessage // .error_description // .error // empty) | tostring | .[0:160]' 2>/dev/null || true)
  falha "$2 (HTTP $STATUS${_msg:+: $_msg})."
}
obter_token() { # realm usuario arquivo-da-senha; define TOKEN e CLASSE (autenticada|recusada|transporte)
  TOKEN=""
  CLASSE=transporte
  _corpo=$(jq -rn --rawfile p "$3" --arg u "$2" \
    '"grant_type=password&client_id=admin-cli&username=\($u|@uri)&password=\($p|rtrimstr("\n")|@uri)"')
  ENVIO="$_corpo"
  _corpo=""
  chamar POST "/realms/$1/protocol/openid-connect/token" application/x-www-form-urlencoded
  case "$STATUS" in
    200)
      TOKEN=$(printf '%s' "$CORPO" | jq -r '.access_token // empty' 2>/dev/null || true)
      [ -z "$TOKEN" ] || CLASSE=autenticada ;;
    400 | 401)
      [ "$(printf '%s' "$CORPO" | jq -r '.error // empty' 2>/dev/null || true)" != invalid_grant ] || CLASSE=recusada ;;
  esac
  CORPO=""
}
sondar() { # caminho; classifica a resposta em AUTORIZACAO (vazio se 200)
  obter "$1"
  case "$STATUS" in
    200) AUTORIZACAO="" ;;
    401 | 403) AUTORIZACAO=insuficiente ;;
    *) AUTORIZACAO=transporte ;;
  esac
}
autorizacao_no_realm() { # leituras administrativas do realm; define AUTORIZACAO (leitura|insuficiente|transporte) e RM_UUID
  for _c in "/admin/realms/$REALM" "/admin/realms/$REALM/users?username=$OPERADOR&exact=true" \
    "/admin/realms/$REALM/clients?clientId=realm-management"; do
    sondar "$_c"
    [ -z "$AUTORIZACAO" ] || return 0
  done
  RM_UUID=$(printf '%s' "$CORPO" | jq -r 'if length == 1 then .[0].id else empty end' 2>/dev/null || true)
  [ -n "$RM_UUID" ] || { AUTORIZACAO=transporte; return 0; }
  AUTORIZACAO=leitura
}
autorizacao_operador() { # exige os papéis efetivos (compostos) da conta operacional; define AUTORIZACAO
  autorizacao_no_realm
  [ "$AUTORIZACAO" = leitura ] || return 0
  sondar "/admin/realms/$REALM/users?username=$OPERADOR&exact=true"
  [ -z "$AUTORIZACAO" ] || return 0
  _id=$(printf '%s' "$CORPO" | jq -r 'if length == 1 then .[0].id else empty end' 2>/dev/null || true)
  [ -n "$_id" ] || { AUTORIZACAO=insuficiente; return 0; }
  sondar "/admin/realms/$REALM/users/$_id/role-mappings/clients/$RM_UUID/composite"
  [ -z "$AUTORIZACAO" ] || return 0
  _faltam=$(printf '%s' "$CORPO" | jq -r --arg req "$PAPEIS_OPERADOR" '(($req | split(",")) - [.[].name]) | length' 2>/dev/null || echo erro)
  case "$_faltam" in
    0) AUTORIZACAO=suficiente ;;
    erro) AUTORIZACAO=transporte ;;
    *) AUTORIZACAO=insuficiente ;;
  esac
}
autorizacao_temporario() { # usuario; o temporário deve ser administrador do master e ler o realm; define AUTORIZACAO
  autorizacao_no_realm
  [ "$AUTORIZACAO" = leitura ] || return 0
  sondar "/admin/realms/master/users?username=$1&exact=true"
  [ -z "$AUTORIZACAO" ] || return 0
  _id=$(printf '%s' "$CORPO" | jq -r 'if length == 1 then .[0].id else empty end' 2>/dev/null || true)
  [ -n "$_id" ] || { AUTORIZACAO=insuficiente; return 0; }
  sondar "/admin/realms/master/users/$_id/role-mappings/realm/composite"
  [ -z "$AUTORIZACAO" ] || return 0
  if printf '%s' "$CORPO" | jq -e '[.[].name] | index("admin") != null' >/dev/null 2>&1; then
    AUTORIZACAO=suficiente
  else
    AUTORIZACAO=insuficiente
  fi
}

# 5. Seleção da credencial administrativa pela autorização efetiva
ADMIN=""
if [ "$MODO" = recuperar ] && [ "$RECUP_REMOVIDA" = nao ]; then
  obter_token master "$AUT_CONTA" "$AUT_SENHA"
  case "$CLASSE" in
    autenticada) ;;
    recusada) falha "a autoridade de recuperação $AUT_CONTA existe, mas recusou a credencial pendente: estado não esclarecido; nenhuma nova credencial foi gerada (docs/implantacao-demo.md, seção 12.2)." ;;
    *) falha "erro de transporte ao autenticar a autoridade de recuperação; credencial pendente preservada; reexecute." ;;
  esac
  autorizacao_temporario "$AUT_CONTA"
  case "$AUTORIZACAO" in
    suficiente) ADMIN=recuperacao ;;
    insuficiente) falha "a autoridade de recuperação $AUT_CONTA não tem autorização sobre o realm $REALM." ;;
    *) falha "erro de transporte ao verificar a autorização da autoridade de recuperação." ;;
  esac
  progresso "recuperação: credencial pendente confirmada ($AUT_CONTA autenticada e autorizada)"
else
  obter_token "$REALM" "$OPERADOR" "$SEGREDOS/operador-senha"
  case "$CLASSE" in
    autenticada)
      autorizacao_operador
      case "$AUTORIZACAO" in
        suficiente) ADMIN=operador ;;
        insuficiente) MOTIVO="autentica, mas sem autorização administrativa suficiente" ;;
        *) falha "erro de transporte ao verificar a autorização da conta operacional; nenhum fallback será tentado." ;;
      esac ;;
    recusada) MOTIVO="autenticação recusada (conta ausente, desabilitada ou senha divergente)" ;;
    *) falha "erro de transporte ao autenticar a conta operacional; nenhum fallback será tentado." ;;
  esac
fi
if [ -z "$ADMIN" ]; then
  info "conta operacional: $MOTIVO"
  [ "$RECUP_REMOVIDA" = nao ] \
    || falha "a autoridade de recuperação $AUT_CONTA já foi removida e a conta operacional não tem autoridade confirmada: estado indeterminado; pendência preservada (docs/implantacao-demo.md, seção 12.2)."
  [ -f "$SEGREDOS/bootstrap-admin-senha" ] \
    || falha "conta operacional sem autoridade e administrador temporário indisponível (secrets/bootstrap-admin-senha ausente); siga a recuperação administrativa (docs/implantacao-demo.md, seção 12.2)."
  obter_token master "$ADMIN_TEMP_BOOTSTRAP" "$SEGREDOS/bootstrap-admin-senha"
  case "$CLASSE" in
    autenticada) ;;
    recusada) falha "administrador temporário recusado (inexistente ou senha divergente); siga a recuperação administrativa (docs/implantacao-demo.md, seção 12.2)." ;;
    *) falha "erro de transporte ao autenticar o administrador temporário." ;;
  esac
  autorizacao_temporario "$ADMIN_TEMP_BOOTSTRAP"
  case "$AUTORIZACAO" in
    suficiente) ADMIN=temporario ;;
    insuficiente) falha "o administrador temporário não tem autorização sobre o realm $REALM." ;;
    *) falha "erro de transporte ao verificar a autorização do administrador temporário." ;;
  esac
fi
info "autenticação administrativa: $ADMIN (autorização suficiente confirmada)"
progresso "credencial administrativa: $ADMIN"

# 6. Verificação prévia, sem mutações: qualquer divergência conhecida interrompe antes da primeira escrita
obter "/admin/realms/$REALM"
esperar_status 200 "realm $REALM indisponível"
printf '%s' "$CORPO" | jq -e --arg r "$REALM" '.realm == $r and .enabled == true and .browserFlow == "browser-mfa"' >/dev/null \
  || falha "realm $REALM fora do estado esperado (habilitado, fluxo browser-mfa)."
TEMA_ATUAL=$(printf '%s' "$CORPO" | jq -r '.loginTheme // ""')
case "$TEMA_ATUAL" in
  "" | "$TEMA") ;;
  *) falha "tema de login do realm diverge ($TEMA_ATUAL); não será sobrescrito." ;;
esac

obter "/admin/realms/$REALM/clients?clientId=$CLIENTE_BFF"
esperar_status 200 "falha ao consultar o cliente $CLIENTE_BFF"
[ "$(printf '%s' "$CORPO" | jq 'length')" -eq 1 ] || falha "cliente $CLIENTE_BFF ausente ou ambíguo."
BFF_UUID=$(printf '%s' "$CORPO" | jq -r '.[0].id')
obter "/admin/realms/$REALM/clients/$BFF_UUID"
esperar_status 200 "falha ao ler o cliente $CLIENTE_BFF"
BFF_JSON="$CORPO"
printf '%s' "$BFF_JSON" | jq -e '
  .publicClient == false and .standardFlowEnabled == true and .implicitFlowEnabled == false
  and .directAccessGrantsEnabled == false and .serviceAccountsEnabled == false
  and .clientAuthenticatorType == "client-secret" and .fullScopeAllowed == false
  and .attributes["pkce.code.challenge.method"] == "S256"
  and .attributes["require.pushed.authorization.requests"] == "true"
  and .attributes["minimum.acr.value"] == "2"
  and ([.protocolMappers[]? | select(.name == "audience-pre-hospitalar-api"
       and .config["included.client.audience"] == "pre-hospitalar-api")] | length) == 1' >/dev/null \
  || falha "cliente $CLIENTE_BFF com parâmetros de segurança diferentes do realm versionado; não será habilitado."
ESTADO_CLIENTE=$(printf '%s' "$BFF_JSON" | jq -r --arg cb "$CALLBACK" --arg o "$ORIGEM" '
  if (.enabled == false and (.redirectUris | length) == 0 and (.webOrigins | length) == 0) then "importado"
  elif (.enabled == true and .redirectUris == [$cb] and .webOrigins == [$o]) then "provisionado"
  else "divergente" end')
[ "$ESTADO_CLIENTE" != divergente ] \
  || falha "cliente $CLIENTE_BFF em estado divergente (habilitação, callback ou origem); não será sobrescrito."

TMP_SEGREDO="$TRABALHO/segredo-bff.tmp"
(umask 077 && sed -n 's/^BFF_OIDC_CLIENT_SECRET=//p' "$SEGREDOS/bff-oidc.env" | head -n 1 >"$TMP_SEGREDO")
[ -s "$TMP_SEGREDO" ] || falha "segredo do cliente BFF ausente em bff-oidc.env."
ROTACAO=nao
if [ "$ESTADO_CLIENTE" = provisionado ]; then
  obter "/admin/realms/$REALM/clients/$BFF_UUID/client-secret"
  esperar_status 200 "falha ao ler o segredo do cliente"
  if [ "$(printf '%s' "$CORPO" | jq -r '.value')" != "$(cat "$TMP_SEGREDO")" ]; then
    [ "$ROTACIONAR_BFF" = sim ] \
      || falha "o segredo vigente do cliente $CLIENTE_BFF difere do segredo autorizado; não será redefinido (use --rotacionar-segredo-bff para uma rotação explícita)."
    ROTACAO=sim
  fi
  CORPO=""
fi

obter "/admin/realms/$REALM/clients?clientId=$CLIENTE_API"
esperar_status 200 "falha ao consultar o cliente $CLIENTE_API"
API_UUID=$(printf '%s' "$CORPO" | jq -r '.[0].id // empty')
[ -n "$API_UUID" ] || falha "cliente $CLIENTE_API ausente."
obter "/admin/realms/$REALM/clients?clientId=realm-management"
esperar_status 200 "falha ao consultar realm-management"
RM_UUID=$(printf '%s' "$CORPO" | jq -r '.[0].id // empty')
[ -n "$RM_UUID" ] || falha "cliente realm-management ausente."
conferir_papeis_existem() { # cliente-uuid papeis(csv)
  _ifs_ant="$IFS"; IFS=,
  for _p in $2; do
    IFS="$_ifs_ant"
    obter "/admin/realms/$REALM/clients/$1/roles/$_p"
    esperar_status 200 "papel $_p ausente"
    IFS=,
  done
  IFS="$_ifs_ant"
}
conferir_papeis_existem "$API_UUID" "CENTRAL,REGULADOR"
conferir_papeis_existem "$RM_UUID" "$PAPEIS_OPERADOR"

papeis_atuais() { # cliente-uuid; lista ordenada, separada por vírgula (usa USUARIO_ID)
  obter "/admin/realms/$REALM/users/$USUARIO_ID/role-mappings/clients/$1"
  esperar_status 200 "falha ao ler papéis"
  printf '%s' "$CORPO" | jq -r '[.[].name] | sort | join(",")'
}
classificar_conta() { # username sobrenome cliente-uuid papeis(csv) exige-totp; define CLASSE_CONTA e USUARIO_ID
  _u="$1"; _sob="$2"; _cli="$3"; _papeis="$4"; _totp="$5"
  USUARIO_ID=""
  obter "/admin/realms/$REALM/users?username=$_u&exact=true"
  esperar_status 200 "falha ao consultar a conta $_u"
  _n=$(printf '%s' "$CORPO" | jq 'length')
  if [ "$_n" -eq 0 ]; then
    CLASSE_CONTA=ausente
    return 0
  fi
  [ "$_n" -eq 1 ] || { CLASSE_CONTA=divergente; return 0; }
  USUARIO_ID=$(printf '%s' "$CORPO" | jq -r '.[0].id')
  if ! printf '%s' "$CORPO" | jq -e --arg e "$_u@exemplo.invalid" --arg s "$_sob" --arg t "$_totp" '
      .[0].email == $e and .[0].lastName == $s and .[0].firstName == "Sintético" and .[0].enabled == true
      and ($t == "sim" or ((.[0].requiredActions // []) | length) == 0)' >/dev/null; then
    CLASSE_CONTA=divergente
    return 0
  fi
  _atuais=$(papeis_atuais "$_cli") || exit 1
  if [ "$_atuais" = "$_papeis" ]; then
    CLASSE_CONTA=esperada
  elif [ -z "$_atuais" ]; then
    CLASSE_CONTA=parcial
  else
    CLASSE_CONTA=divergente
  fi
}
decodificar_jwt() { # carga útil de um JWT recebido DIRETAMENTE do provedor nesta execução (nunca de entrada externa)
  jq -R 'split(".") | if length == 3 then .[1] else error("jwt") end | gsub("-"; "+") | gsub("_"; "/")
    | . + ("=" * ((4 - (length % 4)) % 4)) | @base64d | fromjson'
}
provar_identidade_operador() { # id-esperado; define PROVA (confirmada|recusada) e BLOQUEIO; interrompe em transporte ou vínculo divergente
  PROVA=""; BLOQUEIO=""
  _adm="$TOKEN"; TOKEN=""
  ENVIO=$(jq -rn --rawfile p "$SEGREDOS/operador-senha" --arg u "$OPERADOR" \
    '"grant_type=password&client_id=admin-cli&scope=openid&username=\($u|@uri)&password=\($p|rtrimstr("\n")|@uri)"')
  chamar POST "/realms/$REALM/protocol/openid-connect/token" application/x-www-form-urlencoded
  TOKEN="$_adm"; _adm=""
  case "$STATUS" in
    200) ;;
    400 | 401)
      _err=$(printf '%s' "$CORPO" | jq -r '.error // empty' 2>/dev/null || true); CORPO=""
      [ "$_err" = invalid_grant ] || falha "resposta inesperada do provedor ao provar a identidade da conta $OPERADOR (HTTP $STATUS); nenhum papel concedido."
      PROVA=recusada
      BLOQUEIO=""
      obter "/admin/realms/$REALM/attack-detection/brute-force/users/$1"
      if [ "$STATUS" = 200 ] && printf '%s' "$CORPO" | jq -e '.disabled == true' >/dev/null 2>&1; then
        BLOQUEIO=" (a conta está TEMPORARIAMENTE BLOQUEADA pela proteção contra força bruta; o bloqueio também recusa a senha correta)"
      fi
      CORPO=""
      return 0 ;;
    "") falha "erro de transporte ao provar a identidade da conta $OPERADOR; estado não confirmado; nenhum papel concedido e nenhum fallback tentado." ;;
    *) CORPO=""; falha "resposta inesperada do provedor ao provar a identidade da conta $OPERADOR (HTTP $STATUS); nenhum papel concedido." ;;
  esac
  _claims=$(printf '%s' "$CORPO" | jq -r '.id_token // empty' 2>/dev/null | decodificar_jwt 2>/dev/null) || _claims=""
  CORPO=""
  printf '%s' "$_claims" | jq -e --arg sub "$1" --arg u "$OPERADOR" --arg iss "https://$IDENT:$PORTA/realms/$REALM" '
      .typ == "ID" and .sub == $sub and .preferred_username == $u and .iss == $iss
      and (.aud == "admin-cli" or ((.aud | type) == "array" and (.aud | index("admin-cli")) != null))
      and (.sid | type) == "string" and (.sid | length) > 0' >/dev/null 2>&1 \
    || falha "a identidade autenticada pelo provedor não corresponde à conta $OPERADOR de ID $1 (sub, usuário, emissor ou audiência divergentes); nenhum papel concedido."
  _sid=$(printf '%s' "$_claims" | jq -r '.sid'); _claims=""
  obter "/admin/realms/$REALM/users/$1/sessions"
  esperar_status 200 "falha ao consultar as sessões da conta $OPERADOR"
  [ "$(printf '%s' "$CORPO" | jq --arg s "$_sid" --arg id "$1" --arg u "$OPERADOR" '[.[] | select(.id == $s and .userId == $id and .username == $u)] | length' 2>/dev/null || true)" = 1 ] \
    || falha "a sessão autenticada não pertence à conta $OPERADOR de ID $1; nenhum papel concedido."
  CORPO=""
  PROVA=confirmada
}
provar_credencial_totp_pendente() { # username arquivo-senha; conta CENTRAL/REGULADOR sem papéis (USUARIO_ID)
  obter "/admin/realms/$REALM/users/$USUARIO_ID"
  esperar_status 200 "falha ao ler a conta $1"
  printf '%s' "$CORPO" | jq -e '[.requiredActions[]? | select(. == "CONFIGURE_TOTP")] | length == 1' >/dev/null \
    || falha "conta $1 sem papéis e sem matrícula TOTP pendente: a identidade não pode ser provada antes da concessão; nenhum papel concedido."
  obter "/admin/realms/$REALM/users/$USUARIO_ID/credentials"
  esperar_status 200 "falha ao ler as credenciais de $1"
  [ "$(printf '%s' "$CORPO" | jq '[.[] | select(.type == "otp")] | length')" -eq 0 ] \
    || falha "conta $1 sem papéis e com OTP matriculado: estado não originado pelo provisionamento; nenhum papel concedido."
  _adm="$TOKEN"; TOKEN=""
  ENVIO=$(jq -rn --rawfile p "$2" --arg u "$1" '"grant_type=password&client_id=admin-cli&username=\($u|@uri)&password=\($p|rtrimstr("\n")|@uri)"')
  chamar POST "/realms/$REALM/protocol/openid-connect/token" application/x-www-form-urlencoded
  TOKEN="$_adm"; _adm=""
  _desc=$(printf '%s' "$CORPO" | jq -r '(.error // "") + "|" + (.error_description // "")' 2>/dev/null || true); CORPO=""
  case "$STATUS|$_desc" in
    "400|invalid_grant|Account is not fully set up") ;;
    "|"*) falha "erro de transporte ao provar a credencial da conta $1; nenhum papel concedido." ;;
    *) falha "a conta $1 existe sem papéis, mas o provedor não confirmou a credencial autorizada (HTTP $STATUS): identidade não confirmada; nenhum papel concedido; senha não redefinida." ;;
  esac
}
provar_antes_de_conceder() { # username arquivo-senha exige-totp; prova imediatamente anterior a qualquer concessão (USUARIO_ID)
  if [ "$3" = nao ]; then
    provar_identidade_operador "$USUARIO_ID"
    [ "$PROVA" = confirmada ] \
      || falha "a conta $1 (ID $USUARIO_ID) não autentica com a credencial autorizada; nenhum papel concedido."
  else
    provar_credencial_totp_pendente "$1" "$2"
  fi
  progresso "conta $1: identidade confirmada antes da concessão (ID $USUARIO_ID)"
}
OPERADOR_CLASSE=""
for _conta in "$CENTRAL|Central DEPLOY-02|$API_UUID|CENTRAL|sim|$SEGREDOS/usuario-central-senha" \
  "$REGULADOR|Regulador DEPLOY-02|$API_UUID|REGULADOR|sim|$SEGREDOS/usuario-regulador-senha" \
  "$OPERADOR|Operador DEPLOY-02|$RM_UUID|$PAPEIS_OPERADOR|nao|$SEGREDOS/operador-senha"; do
  _ifs_ant="$IFS"; IFS='|'
  # shellcheck disable=SC2086
  set -- $_conta
  IFS="$_ifs_ant"
  classificar_conta "$1" "$2" "$3" "$4" "$5"
  case "$CLASSE_CONTA" in
    divergente) falha "conta $1 existe, mas não corresponde ao provisionamento autorizado (marcador, configuração ou papéis divergentes); nada foi alterado." ;;
    parcial) info "verificação prévia: conta $1 parcialmente provisionada (marcador confere, sem papéis); identidade será provada antes da retomada" ;;
  esac
  if [ "$5" = nao ]; then
    OPERADOR_CLASSE="$CLASSE_CONTA"
    if [ "$CLASSE_CONTA" != ausente ]; then
      provar_identidade_operador "$USUARIO_ID"
      if [ -n "$REDEFINIR_OPERADOR" ]; then
        [ "$USUARIO_ID" = "$REDEFINIR_OPERADOR" ] || falha "o ID informado não é o ID da conta $OPERADOR localizada; nada foi alterado."
        if [ "$PROVA" = confirmada ]; then
          info "verificação prévia: a credencial autorizada já autentica a conta $OPERADOR (sub e sessão = ID $USUARIO_ID): redefinição já aplicada ou desnecessária; NÃO será repetida"
          progresso "conta $OPERADOR: redefinição não repetida (credencial autorizada confirmada para o ID $USUARIO_ID)"
        else
          [ "$ADMIN" != operador ] || falha "--redefinir-senha-operador exige autoridade temporária; nada foi alterado."
          REDEFINIR_EXECUTAR=sim
          info "verificação prévia: conta $OPERADOR com credencial recusada; redefinição EXPLÍCITA autorizada sobre o ID confirmado $USUARIO_ID"
        fi
      else
        [ "$PROVA" = confirmada ] \
          || falha "a conta $OPERADOR (ID $USUARIO_ID) existe, mas a credencial autorizada (secrets/operador-senha) foi recusada pelo provedor: identidade não confirmada; nenhum papel foi concedido e a senha não é redefinida automaticamente${BLOQUEIO}. Recuperação explícita: docs/implantacao-demo.md, seção 12.3."
        info "verificação prévia: identidade da conta $OPERADOR confirmada (credencial autorizada; sub e sessão = ID $USUARIO_ID)"
      fi
    elif [ -n "$REDEFINIR_OPERADOR" ]; then
      falha "a conta $OPERADOR não existe; --redefinir-senha-operador não se aplica; nada foi alterado."
    fi
  elif [ "$CLASSE_CONTA" = parcial ]; then
    provar_credencial_totp_pendente "$1" "$6"
    info "verificação prévia: credencial autorizada de $1 confirmada pelo provedor (matrícula TOTP pendente)"
  fi
done
info "verificação prévia: nenhum estado divergente; iniciando as alterações"

# 7. Mutações, cada uma conferida em seguida
if [ -z "$TEMA_ATUAL" ]; then
  ENVIO=$(jq -n --arg t "$TEMA" '{loginTheme: $t}')
  chamar PUT "/admin/realms/$REALM"
  esperar_status 204 "falha ao selecionar o tema"
  obter "/admin/realms/$REALM"
  esperar_status 200 "falha ao reler o realm"
  [ "$(printf '%s' "$CORPO" | jq -r '.loginTheme // ""')" = "$TEMA" ] || falha "tema não ficou selecionado."
  info "tema de login: selecionado ($TEMA)"
  progresso "tema selecionado"
else
  info "tema de login: preservado ($TEMA)"
fi

case "$ESTADO_CLIENTE" in
  importado)
    ENVIO=$(printf '%s' "$BFF_JSON" | jq --arg cb "$CALLBACK" --arg o "$ORIGEM" --rawfile s "$TMP_SEGREDO" \
      '.enabled = true | .redirectUris = [$cb] | .webOrigins = [$o] | .secret = ($s | rtrimstr("\n"))')
    chamar PUT "/admin/realms/$REALM/clients/$BFF_UUID"
    esperar_status 204 "falha ao configurar o cliente $CLIENTE_BFF"
    info "cliente $CLIENTE_BFF: configurado e habilitado (callback e origem exatos)"
    progresso "cliente $CLIENTE_BFF configurado" ;;
  provisionado)
    if [ "$ROTACAO" = sim ]; then
      ENVIO=$(printf '%s' "$BFF_JSON" | jq --rawfile s "$TMP_SEGREDO" '.secret = ($s | rtrimstr("\n"))')
      chamar PUT "/admin/realms/$REALM/clients/$BFF_UUID"
      esperar_status 204 "falha ao rotacionar o segredo do cliente"
      info "cliente $CLIENTE_BFF: segredo ROTACIONADO para o segredo autorizado (opção explícita)"
      progresso "segredo do cliente $CLIENTE_BFF rotacionado"
    else
      info "cliente $CLIENTE_BFF: preservado (callback e origem exatos já definidos)"
    fi ;;
esac
obter "/admin/realms/$REALM/clients/$BFF_UUID/client-secret"
esperar_status 200 "falha ao ler o segredo do cliente"
[ "$(printf '%s' "$CORPO" | jq -r '.value')" = "$(cat "$TMP_SEGREDO")" ] \
  || falha "o segredo vigente do cliente $CLIENTE_BFF não confere com o segredo autorizado após a configuração."
CORPO=""
info "cliente $CLIENTE_BFF: segredo vigente confere com o segredo autorizado"
obter "/admin/realms/$REALM/clients/$BFF_UUID"
esperar_status 200 "falha ao reler o cliente"
printf '%s' "$CORPO" | jq -e --arg cb "$CALLBACK" --arg o "$ORIGEM" '.enabled == true and .redirectUris == [$cb] and .webOrigins == [$o] and .serviceAccountsEnabled == false' >/dev/null \
  || falha "cliente $CLIENTE_BFF não ficou no estado esperado."

mapear_papeis() { # cliente-uuid papel...; mapeia papéis de cliente ao usuário em USUARIO_ID
  _cli="$1"; shift
  _lista="[]"
  for _p in "$@"; do
    obter "/admin/realms/$REALM/clients/$_cli/roles/$_p"
    esperar_status 200 "papel $_p ausente"
    _lista=$(printf '%s' "$_lista" | jq --argjson r "$CORPO" '. + [{id: $r.id, name: $r.name}]')
  done
  ENVIO="$_lista"
  chamar POST "/admin/realms/$REALM/users/$USUARIO_ID/role-mappings/clients/$_cli"
  esperar_status 204 "falha ao mapear papéis"
}
mapear_e_conferir() { # username cliente-uuid papeis(csv)
  _ifs_ant="$IFS"; IFS=,
  # shellcheck disable=SC2086
  mapear_papeis "$2" $3
  IFS="$_ifs_ant"
  [ "$(papeis_atuais "$2")" = "$3" ] || falha "conta $1 não ficou com os papéis esperados após o mapeamento."
}

redefinir_senha_operador() { # recuperação EXPLÍCITA sobre o ID confirmado (USUARIO_ID); preserva ID, TOTP e demais credenciais
  [ "$USUARIO_ID" = "$REDEFINIR_OPERADOR" ] || falha "o ID da conta $OPERADOR mudou desde a verificação prévia; nada foi redefinido."
  ENVIO=$(jq -n --rawfile p "$SEGREDOS/operador-senha" '{type: "password", value: ($p | rtrimstr("\n")), temporary: false}')
  chamar PUT "/admin/realms/$REALM/users/$USUARIO_ID/reset-password"
  esperar_status 204 "falha ao redefinir a senha da conta $OPERADOR"
  progresso "conta $OPERADOR: senha redefinida EXPLICITAMENTE para a credencial autorizada (ID $USUARIO_ID)"
  ENVIO=""
  chamar DELETE "/admin/realms/$REALM/attack-detection/brute-force/users/$USUARIO_ID"
  esperar_status 204 "falha ao limpar o bloqueio temporário da conta $OPERADOR"
  info "conta $OPERADOR: senha redefinida explicitamente para a credencial autorizada e bloqueio temporário deste ID limpo (ID $USUARIO_ID preservado)"
}
garantir_conta() { # username sobrenome-marcador arquivo-senha cliente-uuid papeis(csv) exige-totp(sim|nao)
  _u="$1"; _sob="$2"; _senha="$3"; _cli="$4"; _papeis="$5"; _totp="$6"
  classificar_conta "$_u" "$_sob" "$_cli" "$_papeis" "$_totp"
  if [ "$_totp" = nao ] && [ "$REDEFINIR_EXECUTAR" = sim ]; then
    case "$CLASSE_CONTA" in
      esperada | parcial) redefinir_senha_operador
        provar_antes_de_conceder "$_u" "$_senha" "$_totp" ;;
      *) falha "conta $_u fora do estado verificado; nada foi redefinido." ;;
    esac
  fi
  case "$CLASSE_CONTA" in
    ausente)
      ENVIO=$(jq -n --arg u "$_u" --arg e "$_u@exemplo.invalid" --arg s "$_sob" --arg t "$_totp" --rawfile p "$_senha" '
        {username: $u, enabled: true, emailVerified: true, email: $e, firstName: "Sintético", lastName: $s,
         credentials: [{type: "password", value: ($p | rtrimstr("\n")), temporary: false}],
         requiredActions: (if $t == "sim" then ["CONFIGURE_TOTP"] else [] end)}')
      chamar POST "/admin/realms/$REALM/users"
      esperar_status 201 "falha ao criar a conta $_u"
      USUARIO_ID="${LOCAL##*/}"
      case "$USUARIO_ID" in
        "" | *[!0-9a-f-]*) falha "a criação da conta $_u não retornou um ID válido; nenhum papel concedido; reexecute para reconciliar." ;;
      esac
      obter "/admin/realms/$REALM/users?username=$_u&exact=true"
      esperar_status 200 "falha ao confirmar a conta $_u criada"
      [ "$(printf '%s' "$CORPO" | jq -r 'if length == 1 then .[0].id else empty end')" = "$USUARIO_ID" ] \
        || falha "a conta $_u localizada não corresponde ao ID criado; nenhum papel concedido."
      progresso "conta $_u criada (id $USUARIO_ID), papéis pendentes"
      provar_antes_de_conceder "$_u" "$_senha" "$_totp"
      mapear_e_conferir "$_u" "$_cli" "$_papeis"
      progresso "conta $_u: papéis mapeados"
      info "conta $_u: criada; identidade confirmada antes da concessão (papéis: $_papeis)"
      return 0 ;;
    esperada) info "conta $_u: preservada (ID, senha, credenciais e papéis intactos)" ;;
    parcial)
      provar_antes_de_conceder "$_u" "$_senha" "$_totp"
      mapear_e_conferir "$_u" "$_cli" "$_papeis"
      progresso "conta $_u: provisionamento parcial retomado (papéis mapeados)"
      info "conta $_u: provisionamento parcial retomado (ID e senha preservados; papéis mapeados: $_papeis)" ;;
    *) falha "conta $_u existe, mas não corresponde ao provisionamento autorizado; não será alterada." ;;
  esac
  if [ "$_totp" = sim ]; then
    obter "/admin/realms/$REALM/users/$USUARIO_ID/credentials"
    esperar_status 200 "falha ao ler credenciais de $_u"
    _tem_otp=$(printf '%s' "$CORPO" | jq '[.[] | select(.type == "otp")] | length')
    obter "/admin/realms/$REALM/users/$USUARIO_ID"
    esperar_status 200 "falha ao ler a conta $_u"
    _tem_acao=$(printf '%s' "$CORPO" | jq '[.requiredActions[]? | select(. == "CONFIGURE_TOTP")] | length')
    if [ "$_tem_otp" -eq 0 ] && [ "$_tem_acao" -eq 0 ]; then
      ENVIO=$(printf '%s' "$CORPO" | jq '.requiredActions += ["CONFIGURE_TOTP"]')
      chamar PUT "/admin/realms/$REALM/users/$USUARIO_ID"
      esperar_status 204 "falha ao restabelecer a matrícula TOTP pendente"
      progresso "conta $_u: matrícula TOTP pendente restabelecida"
      info "conta $_u: matrícula TOTP pendente restabelecida"
    fi
  fi
}

garantir_conta "$CENTRAL" "Central DEPLOY-02" "$SEGREDOS/usuario-central-senha" "$API_UUID" "CENTRAL" sim
garantir_conta "$REGULADOR" "Regulador DEPLOY-02" "$SEGREDOS/usuario-regulador-senha" "$API_UUID" "REGULADOR" sim
garantir_conta "$OPERADOR" "Operador DEPLOY-02" "$SEGREDOS/operador-senha" "$RM_UUID" "$PAPEIS_OPERADOR" nao

# 8. Validação da conta operacional: autentica, tem os papéis efetivos exigidos e não alcança o master
obter_token "$REALM" "$OPERADOR" "$SEGREDOS/operador-senha"
[ "$CLASSE" = autenticada ] || falha "a conta operacional não autentica (classificação: $CLASSE); a senha não é redefinida automaticamente."
autorizacao_operador
[ "$AUTORIZACAO" = suficiente ] || falha "a conta operacional não tem a autorização efetiva esperada ($AUTORIZACAO)."
obter "/admin/realms/master"
case "$STATUS" in 401|403) ;; *) falha "a conta operacional alcançou o realm master (HTTP ${STATUS:-transporte})." ;; esac
info "conta operacional: valida (papéis efetivos exigidos no realm $REALM; sem acesso ao realm master)"
progresso "conta operacional validada"

# 9. Remoção dos administradores temporários (somente após a validação acima). A remoção só é
#    declarada com a AUSÊNCIA confirmada por consulta somente leitura ao cluster de identidade cujo
#    datasource foi provado (a exclusão do último administrador do master impede reconsultar pela
#    Admin REST). Recusa de autenticação nunca é prova de exclusão.
conferir_cluster_para_exclusao() { # fase 1: o daemon, o contêiner e a identidade física do cluster de identidade continuam os verificados
  [ "$(docker info --format '{{.ID}}' 2>/dev/null)" = "$DAEMON" ] \
    || falha "a identidade do daemon Docker mudou ou não foi confirmada antes da exclusão; NENHUMA conta foi excluída."
  [ "$(um_container identity-postgres)" = "$IDP" ] \
    || falha "o contêiner identity-postgres mudou antes da exclusão; NENHUMA conta foi excluída."
  docker exec "$IDP" /bin/bash /usr/local/bin/proteger-postgres.sh --verificar >/dev/null 2>&1 \
    || falha "a identidade física do cluster de identidade não confere com a referência antes da exclusão; NENHUMA conta foi excluída."
}
validar_alvos_admin() { # fase 1: consulta pela Admin REST TODOS os alvos (ID, nome e atributo nativo) sem excluir nada; define EXCLUIR
  EXCLUIR=""
  set -f
  for _alvo in $ALVOS; do
    _id="${_alvo%%|*}"; _t="${_alvo#*|}"
    obter "/admin/realms/master/users/$_id"
    case "$STATUS" in
      200) ;;
      404) set +f; CORPO=""; falha "validação: a conta $_t (ID $_id) consta do inventário do banco, mas a Admin REST não a localizou (HTTP 404); estado divergente; NENHUMA conta foi excluída; reexecute o mesmo comando." ;;
      *) set +f; CORPO=""; falha "validação: consulta da conta $_t (ID $_id) sem resposta confirmada (HTTP ${STATUS:-transporte}); NENHUMA conta foi excluída; reexecute o mesmo comando." ;;
    esac
    printf '%s' "$CORPO" | jq -e --arg id "$_id" --arg u "$_t" \
      '.id == $id and .username == $u and .attributes.is_temporary_admin == ["true"]' >/dev/null 2>&1 \
      || { set +f; CORPO=""; falha "validação: a conta $_t lida pela Admin REST não corresponde ao inventário (ID $_id, nome ou atributo nativo); NENHUMA conta foi excluída; reexecute o mesmo comando."; }
    CORPO=""
    EXCLUIR="$EXCLUIR $_alvo"
  done
  set +f
}
remover_temporarios() { # conta-autoridade arquivo-da-senha; fase 1 (validação integral, sem exclusão) e fase 2 (exclusão dos IDs validados)
  conferir_master
  if master_vazio; then
    info "administradores temporários: ausência confirmada (inventário somente leitura do cluster de identidade verificado)"
    progresso "temporários: ausência confirmada"
    return 0
  fi
  _lista=$(nomes_no_master)
  conferir_cluster_para_exclusao
  classificar_exclusoes "$1"
  [ -z "$PRESERVAR" ] || recusar_nao_autorizados ""
  presente_no_master "$1" && [ -f "$2" ] \
    || falha "administradores temporários presentes ($_lista) sem credencial disponível para nenhum deles; nada foi removido. Use --recuperar-autoridade (docs/implantacao-demo.md, seção 12.2)."
  obter_token master "$1" "$2"
  case "$CLASSE" in
    autenticada) ;;
    recusada) falha "o administrador temporário $1 EXISTE, mas a credencial disponível foi recusada; NÃO removido (recusa de autenticação não prova exclusão). Use --recuperar-autoridade (docs/implantacao-demo.md, seção 12.2)." ;;
    *) falha "erro de transporte ao autenticar $1 para a remoção; nada foi removido; reexecute." ;;
  esac
  autorizacao_temporario "$1"
  [ "$AUTORIZACAO" = suficiente ] || falha "o administrador temporário $1 não tem autorização confirmada para a remoção ($AUTORIZACAO); nada foi removido."
  validar_alvos_admin
  progresso "temporários: validação integral concluída (alvos: $(printf '%s' "$EXCLUIR" | wc -w)); nenhuma exclusão iniciada"
  set -f
  for _alvo in $EXCLUIR; do
    _id="${_alvo%%|*}"; _t="${_alvo#*|}"
    ENVIO=""
    chamar DELETE "/admin/realms/master/users/$_id"
    if [ "$STATUS" = 204 ]; then
      progresso "administrador temporário $_t (ID $_id): exclusão aceita (HTTP 204)"
    else
      progresso "administrador temporário $_t (ID $_id): exclusão com resultado indeterminado (HTTP ${STATUS:-transporte})"
      info "remoção de $_t: resultado indeterminado (HTTP ${STATUS:-transporte}); reconciliando pelo banco"
      break
    fi
  done
  set +f
  TOKEN=""
  conferir_master
  master_vazio \
    || falha "remoção NÃO confirmada: o realm master ainda contém $(nomes_no_master) (verificado no banco de identidade); reexecute o mesmo comando."
  info "administradores temporários removidos: $_lista (ausência dos IDs confirmada no banco de identidade)"
  progresso "temporários removidos ($_lista); ausência confirmada no banco"
}
if [ "$REMOVER_TEMP" = sim ]; then
  remover_temporarios "$AUT_CONTA" "$AUT_SENHA"
elif [ "$ADMIN" = temporario ]; then
  info "AVISO: o administrador temporário foi usado e continua ativo; reexecute com --remover-admin-temporario."
fi
if [ "$MODO" = recuperar ]; then
  _descarte="$SEGREDOS/.recuperacao-descartada.$(date -u +%Y%m%dt%H%M%Sz).$$"
  mv -T "$PEND" "$_descarte" || falha "não foi possível descartar a pendência (rename); pendência preservada; reexecute o mesmo comando."
  progresso "recuperação: pendência descartada (rename) após a remoção verificada"
  rm -rf "$_descarte" || info "AVISO: resto do descarte da pendência não removido ($(basename "$_descarte")); será removido na próxima recuperação."
  info "recuperação administrativa concluída: autoridade operacional confirmada; realm master sem usuários (verificado no banco); pendência descartada"
fi
progresso "concluido"
info "provisionamento concluído."
