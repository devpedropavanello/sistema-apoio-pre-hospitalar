# Implantação da stack de demonstração (DEPLOY-02)

Este documento descreve a composição **integrada e persistente** do Sistema de Apoio Pré-Hospitalar para
demonstração **local**: seis serviços permanentes em Docker Compose, com HTTPS local, Keycloak em modo de
produção, bancos independentes com volumes nomeados, segredos fora do repositório e das imagens, backup e
restauração lógica.

> **Aviso.** A stack é um artefato acadêmico, com dados **sintéticos** e identidades descartáveis. **Não foi
> homologada para uso clínico ou operacional**, não possui integração real com SAMU, SUS ou qualquer instituição e
> **não deve ser exposta** fora de `127.0.0.1`. Os resultados citados foram observados em uma execução local e não
> dimensionam produção.

## Pré-requisitos

- Linux com Docker Engine/Desktop e Docker Compose v2 (validado com Docker 29.10.1, Engine 29.6.2, Compose 5.3.1,
  Buildx 0.35.0-desktop.2, `linux/amd64`). Não são necessários Java, Maven nem Node.js no host.
- `bash`, `openssl`, `jq` e `flock` (util-linux; validado com 2.41.6) no host: certificados descartáveis, barreiras
  operacionais e provisionamento com exclusão mútua. Para o navegador de demonstração: um navegador Chromium/Firefox e
  `certutil` (NSS).
- As imagens já preparadas localmente (a stack **não baixa nem constrói**): `pre-hospitalar/api:deploy01-r1`,
  `pre-hospitalar/web:deploy01` e as três imagens oficiais fixadas por digest (seção 2).
- Portas `8443` (ingresso HTTPS local) e `8081` (ingresso HTTP do portal cidadão, `DEMO_CIDADAO_HTTP_PORT`) livres em
  `127.0.0.1`, uma sub-rede privada livre (por padrão `10.213.77.0/24`) e capacidade da VM Docker
  de cerca de 1,1 GiB para os seis serviços (observado: ver "Métricas observadas").

Todos os comandos abaixo são executados **a partir da raiz do repositório**.

## Funções operacionais e barreiras

Os procedimentos sensíveis (primeira inicialização, bootstrap da identidade, backup, restauração e recuperação
administrativa) são **funções** que conferem as próprias pré-condições e **só então** executam a operação. Uma pré-condição
reprovada encerra a função com código diferente de zero (`return`), sem executar a operação e **sem fechar o shell**
interativo. Nenhum bloco depende de `set -e`, `pipefail`, cadeias de `&&` ou da leitura das mensagens pelo operador.
Toda pré-condição exige **confirmação positiva**: uma falha de consulta (`docker ps`, `docker inspect`, SQL), uma resposta
malformada ou um estado desconhecido **recusa** a operação, nunca equivale a "ausente" ou "parado". Os consumidores
(`consumidores_inativos`) só são considerados inativos quando o Docker confirma que não há contêiner do serviço no projeto
(inclusive execuções avulsas de `compose run`) ou que cada contêiner está `exited`/`created`, com estado coerente e labels
do projeto; `running`, `paused`, `restarting`, `removing`, `dead` e qualquer outro estado recusam. A garantia vale para o
ambiente operado somente por estes procedimentos; não protege contra comandos Docker concorrentes executados fora deles
nem contra alterações deliberadas de um operador privilegiado. A troca de ambiente (`trocar_para_restaurado`, seção 20.4) executa sob a **mesma** exclusão
mútua (`flock`) do provisionador (seção 12), adquirida **antes** de qualquer leitura decisória e mantida até o fim da
operação Compose e do registro do resultado; uma execução concorrente é recusada (código `75`) sem modificar `troca.estado`
e sem executar `stop`, `start` ou `up` (a preparação do arquivo de lock pode alterar os metadados dele). Não há retorno
automatizado à origem: falhas e interrupções da troca exigem recuperação manual controlada (seção 20.4). As
etapas da preparação são encadeadas por marcadores em `<DEMO_STATE_DIR>/trabalho/etapas/`: cada etapa exige o marcador da
anterior e grava o próprio somente em caso de sucesso, de modo que, após uma falha, as etapas seguintes também recusam.

**Em cada nova sessão de shell**, a partir da raiz do repositório, cole primeiro os blocos `bash funcoes` abaixo (eles
apenas definem funções e variáveis, sem efeito sobre o ambiente).

```bash funcoes
# Funções gerais: sessão, parâmetros, etapas e consultas administrativas aos bancos.
falhar() { echo "RECUSADO: $*" >&2; return 1; }
demo() { docker compose --env-file "$DEMO_RUNTIME_DIR/.env" -p "$PROJETO" -f infra/compose.demo.yaml "$@"; }
param() { # valor de um parâmetro do .env; exige exatamente uma definição
  local n; n="$(grep -c "^$1=" "$DEMO_RUNTIME_DIR/.env" 2>/dev/null)"
  [ "$n" = 1 ] || { falhar "parâmetro $1 ausente ou ambíguo no .env"; return 1; }
  sed -n "s/^$1=//p" "$DEMO_RUNTIME_DIR/.env"
}
exigir_sessao() {
  [ -n "${DEMO_RUNTIME_DIR:-}" ] && [ -n "${PROJETO:-}" ] || { falhar "defina DEMO_RUNTIME_DIR e PROJETO"; return 1; }
  [[ "$PROJETO" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || { falhar "nome de projeto inválido"; return 1; }
  [ -f infra/compose.demo.yaml ] || { falhar "execute a partir da raiz do repositório"; return 1; }
  [ -f "$DEMO_RUNTIME_DIR/.env" ] || { falhar ".env ausente em DEMO_RUNTIME_DIR"; return 1; }
  local e; e="$(param DEMO_STATE_DIR)" || return 1
  [ "$e" = "$DEMO_RUNTIME_DIR" ] || { falhar "DEMO_STATE_DIR do .env difere de DEMO_RUNTIME_DIR"; return 1; }
}
concluir_etapa() { : > "$DEMO_RUNTIME_DIR/trabalho/etapas/$1" && echo "ETAPA CONCLUÍDA: $1"; }
conferir_ingresso_cidadao() { # somente leitura: portas HTTPS e cidadã válidas e distintas; diretório da prova existente, antes de recriar proxy ou web
  local cfg src   # O Compose recria o proxy e o web a cada "up" que altere o modelo; sem o diretório, o "up" falha e derruba o HTTPS local.
  exigir_sessao || return 1
  cfg="$(demo config --format json)" || { falhar "modelo Compose indisponível; ingresso cidadão não conferido; nenhum serviço foi alterado"; return 1; }
  src="$(printf '%s' "$cfg" | jq -re '.services as $s | $s.proxy.environment as $p | [$s.proxy, $s.web | .volumes[]? | select(.target == "/run/ingresso-cidadao")] as $m
      | if ([$p.DEMO_HTTPS_PORT, $p.DEMO_CIDADAO_HTTP_PORT] | all(type == "string" and test("^[1-9][0-9]{3,4}$") and (tonumber >= 1024 and tonumber <= 65535)))
          and $p.DEMO_HTTPS_PORT != $p.DEMO_CIDADAO_HTTP_PORT
          and ($s.proxy.ports | length) == 2 and ($s.proxy.ports | all(.host_ip == "127.0.0.1" and .protocol == "tcp" and (.published | tostring) == (.target | tostring)))
          and ([$s.proxy.ports[] | .published | tostring] | sort) == ([$p.DEMO_HTTPS_PORT, $p.DEMO_CIDADAO_HTTP_PORT] | sort)
          and ($m | length) == 2 and ($m | all(.type == "bind" and .read_only == true and .bind.create_host_path == false and (.source | type == "string" and startswith("/"))))
          and ($m | map(.source) | unique | length) == 1
        then $m[0].source else error("incoerente") end' 2>/dev/null)" \
    || { falhar "ingresso cidadão incoerente no modelo efetivo (portas HTTPS e cidadã inválidas ou iguais, ou montagem da prova divergente no proxy e no web); nenhum serviço foi alterado"; return 1; }
  { [ -d "$src" ] && [ -r "$src" ] && [ -x "$src" ]; } \
    || { falhar "diretório da prova ausente, não é diretório ou inacessível: $src; crie-o vazio ANTES do up (install -d -m 0750 \"$src\", seção 25.4); nenhum serviço foi alterado"; return 1; }
}
subir_stack() { # argumentos do "up" (ex.: -d --wait --no-build --pull never [serviços]); só executa o "up" se a checagem do ingresso cidadão passar
  conferir_ingresso_cidadao || return 1
  demo up "$@"
}
exigir_etapa() { [ -f "$DEMO_RUNTIME_DIR/trabalho/etapas/$1" ] || { falhar "etapa '$1' não concluída; corrija a falha anterior"; return 1; }; }
recusar_repeticao() { [ ! -f "$DEMO_RUNTIME_DIR/trabalho/etapas/$1" ] || { falhar "etapa '$1' já concluída neste estado; não será repetida"; return 1; }; }
consumidores_inativos() { # projeto serviço...; confirmação POSITIVA: só autoriza ausência confirmada ou contêineres exited/created
  local p="$1" s ids id st; shift   # coerentes; falha de consulta, resposta malformada e estados ativos/transitórios recusam
  for s in "$@"; do
    ids="$(docker ps -aq --no-trunc --filter "label=com.docker.compose.project=$p" --filter "label=com.docker.compose.service=$s")" \
      || { falhar "$p/$s: consulta ao Docker falhou; estado dos consumidores não confirmado"; return 1; }
    while IFS= read -r id; do
      [ -n "$id" ] || continue
      [[ "$id" =~ ^[0-9a-f]{64}$ ]] || { falhar "$p/$s: resposta do Docker malformada; estado não confirmado"; return 1; }
      st="$(docker inspect -f '{{.State.Status}}|{{.State.Running}}|{{.State.Paused}}|{{.State.Restarting}}|{{.State.Dead}}|{{index .Config.Labels "com.docker.compose.project"}}|{{index .Config.Labels "com.docker.compose.service"}}' "$id")" \
        || { falhar "$p/$s: inspeção do contêiner ${id:0:12} falhou; estado não confirmado"; return 1; }
      case "$st" in
        "exited|false|false|false|false|$p|$s" | "created|false|false|false|false|$p|$s") ;;
        *) falhar "$p/$s: contêiner ${id:0:12} em estado '${st%%|*}' (não comprovadamente inativo)"; return 1 ;;
      esac
    done <<<"$ids"
  done
}
sql_admin() { docker exec -i "$1" psql -U "$2" -d "$3" -Atq -v ON_ERROR_STOP=1 -c "$4"; }   # contêiner papel banco sql
com_exclusao_ambiente() { # função args...; executa a função sob o flock NÃO bloqueante do par daemon Docker + projeto DESTINO (o mesmo arquivo do provisionador)
  local dm canon arq                # O descritor é herdado pelos subprocessos: o bloqueio só é liberado quando o último termina.
  exigir_sessao || return 1
  dm="$(docker info --format '{{.ID}}')" && [[ "$dm" =~ ^[A-Za-z0-9:-]+$ ]] \
    || { falhar "identidade do daemon Docker não confirmada; exclusão mútua não adquirida; nada foi alterado"; return 1; }
  canon="$(cd "$DEMO_RUNTIME_DIR" 2>/dev/null && pwd -P)" && [ -d "$canon/trabalho" ] \
    || { falhar "diretório de estado ou trabalho/ inacessível; exclusão mútua não adquirida; nada foi alterado"; return 1; }
  arq="$canon/trabalho/provisionar-${dm//:/-}-$PROJETO.flock"
  { [ ! -L "$arq" ] && ( umask 077; : >> "$arq" ) 2>/dev/null && [ -f "$arq" ] && chmod 600 "$arq"; } \
    || { falhar "não foi possível abrir o arquivo de exclusão mútua; nada foi alterado"; return 1; }
  (
    flock -n -E 99 9; local rc=$?
    case "$rc" in
      0) ;;
      99) falhar "outro procedimento administrativo ou troca do projeto $PROJETO em andamento neste daemon Docker; troca.estado e os contêineres não foram alterados"; exit 75 ;;
      *) falhar "erro ao adquirir a exclusão mútua (flock terminou com $rc); não é um conflito; nada foi alterado"; exit 1 ;;
    esac
    "$@"
  ) 9>>"$arq"
}
SQL_TABELAS="select count(*) from information_schema.tables where table_schema not in ('pg_catalog', 'information_schema')"
SQL_FLYWAY="select coalesce(json_agg(json_build_object('versao', version, 'checksum', checksum, 'sucesso', success) order by installed_rank), '[]') from flyway_schema_history"
SQL_CONTAGENS="select coalesce(json_object_agg(table_name, (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from public.%I', table_name), false, true, '')))[1]::text::bigint), '{}') from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE'"
SQL_IDENTIDADE="select json_build_object('realms', (select coalesce(json_agg(name order by name), '[]') from realm), 'clientes', (select coalesce(json_agg(c.client_id order by c.client_id), '[]') from client c join realm r on r.id = c.realm_id where r.name = 'pre-hospitalar' and c.client_id in ('pre-hospitalar-bff', 'pre-hospitalar-api')), 'contas', (select coalesce(json_object_agg(u.username, u.id), '{}') from user_entity u join realm r on r.id = u.realm_id where r.name = 'pre-hospitalar' and u.username in ('central-demo', 'regulador-demo', 'operador-demo')), 'credenciais', (select coalesce(json_object_agg(x.k, x.n), '{}') from (select u.username || ':' || c.type as k, count(*) as n from credential c join user_entity u on u.id = c.user_id join realm r on r.id = u.realm_id where r.name = 'pre-hospitalar' group by 1) x))"
SQL_OIDC="select coalesce((select json_build_object('habilitado', c.enabled, 'redirect_uris', (select coalesce(json_agg(x.value order by x.value), '[]') from redirect_uris x where x.client_id = c.id), 'web_origins', (select coalesce(json_agg(w.value order by w.value), '[]') from web_origins w where w.client_id = c.id), 'frontend_url', (select a.value from realm_attribute a where a.realm_id = r.id and a.name = 'frontendUrl')) from client c join realm r on r.id = c.realm_id where r.name = 'pre-hospitalar' and c.client_id = 'pre-hospitalar-bff')::text, 'null')"
```

```bash funcoes
# Destino efetivo de um cluster: projeto, contêiner, arquivo Compose, volume, montagens, PGDATA, porta, rede, guard,
# identidade física (pg_controldata = referência externa = pg_control_system()) e diretório de dados.
# Define CID_PG, IP_PG e SID_PG.
conferir_destino_pg() { # app-postgres | identity-postgres
  local s="$1" vol rede adm cid ref sid sid_sql montagens esperado
  case "$s" in
    app-postgres) vol=app_data; rede=db_app; adm="$(param DEMO_APP_DB_ADMIN_USER)" || return 1 ;;
    identity-postgres) vol=identity_data; rede=db_identidade; adm="$(param DEMO_IDENTITY_DB_ADMIN_USER)" || return 1 ;;
    *) falhar "serviço desconhecido: $s"; return 1 ;;
  esac
  CID_PG=""; IP_PG=""; SID_PG=""
  cid="$(docker ps -q --no-trunc --filter "label=com.docker.compose.project=$PROJETO" --filter "label=com.docker.compose.service=$s" --filter status=running)" || return 1
  [ "$(printf '%s\n' "$cid" | grep -c .)" = 1 ] || { falhar "$s: esperado exatamente um contêiner em execução no projeto $PROJETO"; return 1; }
  [ "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.config_files"}}' "$cid")" = "$PWD/infra/compose.demo.yaml" ] \
    || { falhar "$s: contêiner criado por outro arquivo Compose"; return 1; }
  [ "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.oneoff"}}|{{index .Config.Labels "com.docker.compose.container-number"}}' "$cid")" = "False|1" ] \
    || { falhar "$s: contêiner avulso (compose run) ou réplica no lugar do serviço permanente"; return 1; }
  montagens="$(docker inspect -f '{{range .Mounts}}{{if eq .Type "volume"}}volume|{{.Destination}}|{{.Name}}|{{.RW}}{{else}}{{.Type}}|{{.Destination}}|{{.Source}}|{{.RW}}{{end}}{{"\n"}}{{end}}' "$cid" | grep -v '|/run/secrets/' | sed '/^$/d' | sort)"
  esperado="$(printf '%s\n' "bind|/run/demo/referencia|$DEMO_RUNTIME_DIR/referencias/$s|false" "bind|/usr/local/bin/proteger-postgres.sh|$PWD/infra/demo/proteger-postgres-app.sh|false" "volume|/var/lib/postgresql/data|${PROJETO}_${vol}|true" | sort)"
  [ "$montagens" = "$esperado" ] || { falhar "$s: montagens divergentes (volume, referência ou guard)"; return 1; }
  [ "$(docker volume inspect -f '{{index .Labels "com.docker.compose.project"}}/{{index .Labels "com.docker.compose.volume"}}' "${PROJETO}_${vol}")" = "$PROJETO/$vol" ] \
    || { falhar "$s: o volume não pertence ao projeto"; return 1; }
  [ "$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$cid" | sed -n 's/^PGDATA=//p')" = /var/lib/postgresql/data ] || { falhar "$s: PGDATA divergente"; return 1; }
  [ -z "$(docker port "$cid")" ] || { falhar "$s: porta publicada no host"; return 1; }
  [ "$(docker network inspect -f '{{.Internal}}/{{index .Labels "com.docker.compose.project"}}' "${PROJETO}_${rede}")" = "true/$PROJETO" ] \
    || { falhar "$s: rede ${PROJETO}_${rede} não é interna ou não pertence ao projeto"; return 1; }
  docker exec "$cid" /bin/bash /usr/local/bin/proteger-postgres.sh --verificar || { falhar "$s: identidade física do cluster (guard)"; return 1; }
  ref="$(tr -d '[:space:]' < "$DEMO_RUNTIME_DIR/referencias/$s/system-identifier")"
  [[ "$ref" =~ ^[0-9]{19}$ ]] || { falhar "$s: referência externa ausente ou inválida"; return 1; }
  sid="$(docker exec "$cid" gosu postgres pg_controldata /var/lib/postgresql/data | sed -n 's/^Database system identifier: *//p' | tr -d '[:space:]')"
  sid_sql="$(sql_admin "$cid" "$adm" postgres 'select system_identifier from pg_control_system()')"
  [ "$sid" = "$ref" ] && [ "$sid_sql" = "$ref" ] || { falhar "$s: pg_controldata, pg_control_system() e referência não coincidem"; return 1; }
  [ "$(sql_admin "$cid" "$adm" postgres 'show data_directory')" = /var/lib/postgresql/data ] || { falhar "$s: diretório de dados divergente"; return 1; }
  CID_PG="$cid"; SID_PG="$sid"
  IP_PG="$(docker inspect -f "{{with index .NetworkSettings.Networks \"${PROJETO}_${rede}\"}}{{.IPAddress}}{{end}}" "$cid")"
  [ -n "$IP_PG" ] || { falhar "$s: sem endereço na rede ${PROJETO}_${rede}"; return 1; }
}
```

```bash funcoes
# Barreira JDBC (banco da aplicação). Modo "novo": banco vazio e sem Flyway. Modo "restaurado": verificação POSITIVA
# contra o origem.json do backup (histórico Flyway e contagens exatas), com a identidade física do DESTINO.
barreira_jdbc() { # novo | restaurado <diretório-do-backup>
  local modo="${1:-}" bk="${2:-}" db own adm img cfg tmp saida s_db s_user s_sid s_priv s_tab s_fly s_addr s_ro s_own
  exigir_sessao || return 1
  case "$modo" in
    novo) ;;
    restaurado) [ -f "$bk/origem.json" ] || { falhar "modo restaurado exige o diretório do backup"; return 1; } ;;
    *) falhar "uso: barreira_jdbc novo | restaurado <diretório-do-backup>"; return 1 ;;
  esac
  db="$(param DEMO_APP_DB_NAME)" || return 1; own="$(param DEMO_APP_DB_OWNER)" || return 1
  adm="$(param DEMO_APP_DB_ADMIN_USER)" || return 1; img="$(param DEMO_POSTGRES_IMAGE)" || return 1
  cfg="$(demo config --format json)" || { falhar "modelo Compose inválido"; return 1; }
  printf '%s' "$cfg" | jq -e --arg u "jdbc:postgresql://app-postgres:5432/$db" --arg o "$own" '.services.api.environment
    | .DB_URL == $u and .DB_USERNAME == $o and .SPRING_CONFIG_IMPORT == "configtree:/run/secrets/"
      and ([keys[] | select(test("^(SPRING_DATASOURCE_|SPRING_FLYWAY_|SPRING_JPA_|DB_PASSWORD$)"))] | length) == 0' >/dev/null \
    || { falhar "destino JDBC ou overrides da API divergentes"; return 1; }
  printf '%s' "$cfg" | jq -e '.services.api.secrets | length == 1 and .[0].target == "spring.datasource.password"' >/dev/null \
    || { falhar "segredo da API divergente"; return 1; }
  conferir_destino_pg app-postgres || return 1
  tmp="$(mktemp -d "$DEMO_RUNTIME_DIR/trabalho/pgpass.XXXXXX")" || return 1
  ( umask 077; printf 'app-postgres:5432:%s:%s:%s\n' "$db" "$own" "$(cat "$DEMO_RUNTIME_DIR/secrets/app-db-password")" > "$tmp/pgpass" )
  saida="$(docker run --rm --pull never --network "${PROJETO}_db_app" -e PGPASSFILE=/run/s/pgpass -e PGCONNECT_TIMEOUT=5 \
    -e PGOPTIONS='-c default_transaction_read_only=on' -v "$tmp":/run/s:ro "$img" psql -h app-postgres -p 5432 -U "$own" -d "$db" -Atq -F '|' -c \
    "select current_database(), current_user, (select system_identifier from pg_control_system()), (select rolsuper::text || rolcreaterole::text || rolcreatedb::text from pg_roles where rolname = current_user), ($SQL_TABELAS), (to_regclass('public.flyway_schema_history') is not null)::text, host(inet_server_addr()), current_setting('transaction_read_only'), (select pg_get_userbyid(datdba) from pg_database where datname = current_database())")"
  rm -rf "$tmp"
  IFS='|' read -r s_db s_user s_sid s_priv s_tab s_fly s_addr s_ro s_own <<<"$saida"
  [ "$s_db|$s_user|$s_ro" = "$db|$own|on" ] || { falhar "sonda TCP: banco, usuário ou sessão somente leitura divergentes"; return 1; }
  [ "$s_sid" = "$SID_PG" ] || { falhar "sonda TCP: o banco alcançado pela rede não é o cluster verificado"; return 1; }
  [ "$s_addr" = "$IP_PG" ] || { falhar "sonda TCP: o nome app-postgres resolve para outro endereço"; return 1; }
  [ "$s_priv|$s_own" = "falsefalsefalse|$own" ] || { falhar "sonda TCP: privilégios ou propriedade do banco divergentes"; return 1; }
  if [ "$modo" = novo ]; then
    [ "$s_tab|$s_fly" = "0|false" ] || { falhar "o banco não está vazio (tabelas ou flyway_schema_history presentes)"; return 1; }
  else
    [ "$SID_PG" != "$(jq -r '.app.system_identifier' "$bk/origem.json")" ] || { falhar "o destino tem a identidade física da origem"; return 1; }
    [ "$s_fly" = true ] && [ "$s_tab" -gt 0 ] || { falhar "schema restaurado ausente"; return 1; }
    [ "$(sql_admin "$CID_PG" "$adm" "$db" "$SQL_FLYWAY" | jq -cS .)" = "$(jq -cS '.app.flyway' "$bk/origem.json")" ] \
      || { falhar "histórico Flyway diverge do backup"; return 1; }
    [ "$(sql_admin "$CID_PG" "$adm" "$db" "$SQL_CONTAGENS" | jq -cS .)" = "$(jq -cS '.app.contagens' "$bk/origem.json")" ] \
      || { falhar "dados restaurados divergem do backup (contagens por tabela)"; return 1; }
  fi
  echo "BARREIRA JDBC APROVADA ($modo)"
}
# Barreira do banco de identidade. Modo "novo": banco vazio. Modo "restaurado": realm, clientes, IDs das contas e
# credenciais idênticos ao origem.json, com a identidade física do DESTINO.
barreira_identidade() { # novo | restaurado <diretório-do-backup>
  local modo="${1:-}" bk="${2:-}" db own adm
  exigir_sessao || return 1
  case "$modo" in
    novo) ;;
    restaurado) [ -f "$bk/origem.json" ] || { falhar "modo restaurado exige o diretório do backup"; return 1; } ;;
    *) falhar "uso: barreira_identidade novo | restaurado <diretório-do-backup>"; return 1 ;;
  esac
  db="$(param DEMO_IDENTITY_DB_NAME)" || return 1; own="$(param DEMO_IDENTITY_DB_OWNER)" || return 1
  adm="$(param DEMO_IDENTITY_DB_ADMIN_USER)" || return 1
  demo config --format json | jq -e --arg d "$db" --arg o "$own" '.services.keycloak.environment
    | .KC_DB == "postgres" and .KC_DB_URL_HOST == "identity-postgres" and .KC_DB_URL_PORT == "5432"
      and .KC_DB_URL_DATABASE == $d and .KC_DB_USERNAME == $o
      and ([keys[] | select(test("^KC_DB_(URL|URL_PROPERTIES|SCHEMA)$"))] | length) == 0' >/dev/null \
    || { falhar "datasource do Keycloak divergente ou ambíguo"; return 1; }
  conferir_destino_pg identity-postgres || return 1
  if [ "$modo" = novo ]; then
    [ "$(sql_admin "$CID_PG" "$adm" "$db" "$SQL_TABELAS")" = 0 ] || { falhar "o banco de identidade não está vazio"; return 1; }
  else
    [ "$SID_PG" != "$(jq -r '.identidade.system_identifier' "$bk/origem.json")" ] || { falhar "o destino tem a identidade física da origem"; return 1; }
    [ "$(sql_admin "$CID_PG" "$adm" "$db" "$SQL_IDENTIDADE" | jq -cS .)" = "$(jq -cS '.identidade.dados' "$bk/origem.json")" ] \
      || { falhar "realm, clientes, contas ou credenciais divergem do backup"; return 1; }
  fi
  echo "BARREIRA DE IDENTIDADE APROVADA ($modo)"
}
```

```bash funcoes
# Etapas da preparação inicial (seções 0 a 12), na ordem do documento.
preparar_estado() {
  [ -f infra/compose.demo.yaml ] || { falhar "execute a partir da raiz do repositório"; return 1; }
  [[ "${PROJETO:-}" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || { falhar "nome de projeto inválido"; return 1; }
  [ ! -e "$DEMO_RUNTIME_DIR" ] || { falhar "o diretório de estado já existe; não será reutilizado"; return 1; }
  local vols; vols="$(docker volume ls -q --filter "label=com.docker.compose.project=$PROJETO")" || { falhar "consulta de volumes ao Docker falhou"; return 1; }
  [ -z "$vols" ] || { falhar "já existem volumes do projeto $PROJETO; escolha outro nome"; return 1; }
  mkdir -p "$DEMO_RUNTIME_DIR"/{ca,ca-privada,tls,secrets,referencias/app-postgres,referencias/identity-postgres,backups,trabalho/etapas} || return 1
  chmod 750 "$DEMO_RUNTIME_DIR" "$DEMO_RUNTIME_DIR"/{ca,tls,secrets,referencias,referencias/app-postgres,referencias/identity-postgres,backups}
  chmod 700 "$DEMO_RUNTIME_DIR/ca-privada" "$DEMO_RUNTIME_DIR/trabalho"
  cp infra/demo/.env.example "$DEMO_RUNTIME_DIR/.env" || return 1
  sed -i "s|^DEMO_STATE_DIR=.*|DEMO_STATE_DIR=$DEMO_RUNTIME_DIR|; s|^DEMO_SECRET_GID=.*|DEMO_SECRET_GID=$(id -g)|; s|^DEMO_HTTPS_PORT=.*|DEMO_HTTPS_PORT=$PORTA_HTTPS|; s|^DEMO_IDENTITY_PROXY_SUBNET=.*|DEMO_IDENTITY_PROXY_SUBNET=$SUBREDE|; s|^DEMO_IDENTITY_PROXY_IP=.*|DEMO_IDENTITY_PROXY_IP=$IP_PROXY|" "$DEMO_RUNTIME_DIR/.env" || return 1
  chmod 640 "$DEMO_RUNTIME_DIR/.env"
  demo config --quiet || { falhar "modelo Compose inválido"; return 1; }
  concluir_etapa estado
}
verificar_imagens() {
  exigir_sessao || return 1; exigir_etapa estado || return 1
  local api web ref
  api="$(param DEMO_API_IMAGE)" || return 1; web="$(param DEMO_WEB_IMAGE)" || return 1
  [ "$(docker image inspect --format '{{.Id}}' "$api")" = "sha256:b93fb359239eb99cc29d11146f74eed2ff83d006d39874a78efed126e06892a0" ] || { falhar "imagem da API divergente"; return 1; }
  [ "$(docker image inspect --format '{{.Id}}' "$web")" = "sha256:4a27763325956f537610ceaa9bc604ce9e03597ca43917f6c0b964818e52ac98" ] || { falhar "imagem do web divergente"; return 1; }
  for ref in DEMO_POSTGRES_IMAGE DEMO_KEYCLOAK_IMAGE DEMO_PROXY_IMAGE; do
    ref="$(param "$ref")" || return 1
    docker image inspect "$ref" >/dev/null || { falhar "imagem ausente: $ref"; return 1; }
  done
  concluir_etapa imagens
}
gerar_segredos() {
  exigir_sessao || return 1; exigir_etapa imagens || return 1; recusar_repeticao segredos || return 1
  [ -z "$(ls -A "$DEMO_RUNTIME_DIR/secrets")" ] || { falhar "secrets/ não está vazio; segredos existentes não serão sobrescritos"; return 1; }
  ( cd "$DEMO_RUNTIME_DIR/secrets" || exit 1
    for n in app-db-admin-password app-db-password identity-db-admin-password identity-db-password \
             bootstrap-admin-senha operador-senha usuario-central-senha usuario-regulador-senha; do openssl rand -hex 24 > "$n" || exit 1; done
    printf 'BFF_OIDC_CLIENT_SECRET=%s\n' "$(openssl rand -hex 24)" > bff-oidc.env || exit 1
    chmod 640 ./* || exit 1
    install -d -m 0750 ingresso-cidadao ) || { falhar "falha ao gerar os segredos"; return 1; }
  concluir_etapa segredos
}
gerar_certificados() {
  exigir_sessao || return 1; exigir_etapa segredos || return 1; recusar_repeticao certificados || return 1
  local portal ident img
  portal="$(param DEMO_PORTAL_HOST)" || return 1; ident="$(param DEMO_IDENTITY_HOST)" || return 1; img="$(param DEMO_API_IMAGE)" || return 1
  [ ! -e "$DEMO_RUNTIME_DIR/ca/ca.pem" ] || { falhar "já existe uma CA neste estado; não será sobrescrita"; return 1; }
  ( cd "$DEMO_RUNTIME_DIR/ca-privada" || exit 1
    openssl ecparam -name prime256v1 -genkey -noout -out ca-key.pem || exit 1
    openssl req -x509 -new -key ca-key.pem -sha256 -days 30 -subj "/CN=CA da demonstracao $PROJETO" \
      -addext "basicConstraints=critical,CA:TRUE,pathlen:0" -addext "keyUsage=critical,keyCertSign,cRLSign" -out "$DEMO_RUNTIME_DIR/ca/ca.pem" || exit 1
    openssl ecparam -name prime256v1 -genkey -noout -out "$DEMO_RUNTIME_DIR/tls/server-key.pem" || exit 1
    openssl req -new -key "$DEMO_RUNTIME_DIR/tls/server-key.pem" -subj "/CN=$portal" -out server.csr || exit 1
    printf 'subjectAltName=DNS:%s,DNS:%s\nextendedKeyUsage=serverAuth\nbasicConstraints=CA:FALSE\nkeyUsage=digitalSignature\n' "$portal" "$ident" > server.ext
    openssl x509 -req -in server.csr -CA "$DEMO_RUNTIME_DIR/ca/ca.pem" -CAkey ca-key.pem -CAserial ca.srl -CAcreateserial -days 30 -sha256 -extfile server.ext -out "$DEMO_RUNTIME_DIR/tls/server.pem" 2>/dev/null || exit 1
    rm -f server.csr server.ext ) || { falhar "falha ao gerar a CA ou o certificado"; return 1; }
  openssl verify -CAfile "$DEMO_RUNTIME_DIR/ca/ca.pem" "$DEMO_RUNTIME_DIR/tls/server.pem" || { falhar "certificado não verificado"; return 1; }
  chmod 640 "$DEMO_RUNTIME_DIR/tls/server-key.pem" "$DEMO_RUNTIME_DIR/tls/server.pem"; chmod 644 "$DEMO_RUNTIME_DIR/ca/ca.pem"
  docker run --rm --pull never --user 10001:10001 --entrypoint keytool -v "$DEMO_RUNTIME_DIR/ca:/ca" "$img" \
    -importcert -noprompt -alias ca-demo -file /ca/ca.pem -keystore /ca/truststore.p12 -storetype PKCS12 -storepass changeit >/dev/null \
    || { falhar "falha ao criar o truststore"; return 1; }
  chmod 644 "$DEMO_RUNTIME_DIR/ca/truststore.p12"
  concluir_etapa certificados
}
criar_papel() { # serviço admin proprietário banco arquivo-da-senha; a senha segue por stdin, não por argumento
  { printf "CREATE ROLE %s LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '%s';\n" "$3" "$(cat "$5")"
    printf 'ALTER DATABASE %s OWNER TO %s;\nREVOKE ALL ON DATABASE %s FROM PUBLIC;\n' "$4" "$3" "$4"; } \
  | demo exec -T "$1" psql -U "$2" -d postgres -v ON_ERROR_STOP=1 -q
}
preparar_clusters() {
  exigir_sessao || return 1; exigir_etapa certificados || return 1; recusar_repeticao clusters || return 1
  local s v sid
  for s in app-postgres identity-postgres; do
    [ "$s" = app-postgres ] && v=app_data || v=identity_data
    [ ! -e "$DEMO_RUNTIME_DIR/referencias/$s/system-identifier" ] || { falhar "$s: referência já registrada"; return 1; }
    if docker volume inspect "${PROJETO}_${v}" >/dev/null 2>&1; then falhar "$s: o volume ${PROJETO}_${v} já existe (não é novo)"; return 1; fi
    demo run --rm --no-deps -T "$s" --inicializar </dev/null >/dev/null || { falhar "$s: inicialização recusada ou com erro"; return 1; }
    sid="$(demo run --rm --no-deps -T "$s" --identificar </dev/null | tail -1 | tr -d '\r')"
    [[ "$sid" =~ ^[0-9]{19}$ ]] || { falhar "$s: identificador inválido"; return 1; }
    printf '%s\n' "$sid" > "$DEMO_RUNTIME_DIR/referencias/$s/system-identifier" || return 1
    chmod 640 "$DEMO_RUNTIME_DIR/referencias/$s/system-identifier"
  done
  demo up -d --wait --no-build --pull never app-postgres identity-postgres || { falhar "os bancos não ficaram saudáveis"; return 1; }
  criar_papel app-postgres "$(param DEMO_APP_DB_ADMIN_USER)" "$(param DEMO_APP_DB_OWNER)" "$(param DEMO_APP_DB_NAME)" "$DEMO_RUNTIME_DIR/secrets/app-db-password" \
    || { falhar "falha ao criar o papel proprietário da aplicação"; return 1; }
  criar_papel identity-postgres "$(param DEMO_IDENTITY_DB_ADMIN_USER)" "$(param DEMO_IDENTITY_DB_OWNER)" "$(param DEMO_IDENTITY_DB_NAME)" "$DEMO_RUNTIME_DIR/secrets/identity-db-password" \
    || { falhar "falha ao criar o papel proprietário da identidade"; return 1; }
  concluir_etapa clusters
}
registrar_temporario_inicial() { # ID do temp-bootstrap recém-criado: o banco estava VAZIO (barreira "novo") e agora tem exatamente esse usuário
  local adm db linhas id dm arq="$DEMO_RUNTIME_DIR/trabalho/admin-temporarios.autorizados" re reg
  adm="$(param DEMO_IDENTITY_DB_ADMIN_USER)" || return 1; db="$(param DEMO_IDENTITY_DB_NAME)" || return 1
  dm="$(docker info --format '{{.ID}}')" && [[ "$dm" =~ ^[A-Za-z0-9:-]+$ ]] || { falhar "identidade do daemon Docker não confirmada; ID não registrado"; return 1; }
  conferir_destino_pg identity-postgres || return 1
  linhas="$(sql_admin "$CID_PG" "$adm" "$db" "select u.id || '|' || u.username || '|' || (select count(*) from user_attribute a where a.user_id = u.id and a.name = 'is_temporary_admin' and coalesce(a.long_value, a.value) = 'true') || '|' || r.name from user_entity u join realm r on r.id = u.realm_id")" \
    || { falhar "consulta do ID do administrador temporário falhou"; return 1; }
  re='^([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\|temp-bootstrap\|1\|master$'
  [[ "$linhas" =~ $re ]] || { falhar "o banco de identidade não contém exatamente o temp-bootstrap com o atributo nativo; ID não registrado"; return 1; }
  id="${BASH_REMATCH[1]}"
  reg="v2|$dm|$PROJETO|$SID_PG|master|$id|temp-bootstrap"
  ( umask 077; printf '%s\n' "$reg" >> "$arq" ) && chmod 600 "$arq" \
    && [ "$(tail -n 1 "$arq")" = "$reg" ] || { falhar "registro do ID do temp-bootstrap em trabalho/admin-temporarios.autorizados não confirmado"; return 1; }
  echo "ID do temp-bootstrap registrado como autorização de exclusão (procedência: daemon, projeto, cluster e realm; banco vazio antes, um único usuário depois)"
}
bootstrap_identidade() {
  exigir_sessao || return 1; exigir_etapa clusters || return 1; recusar_repeticao identidade || return 1
  consumidores_inativos "$PROJETO" keycloak || { falhar "Keycloak não comprovadamente inativo; operações offline exigem o servidor parado"; return 1; }
  if [ ! -f "$DEMO_RUNTIME_DIR/trabalho/etapas/bootstrap" ]; then
    barreira_identidade novo || return 1
    demo run --rm --no-deps -T -v "$DEMO_RUNTIME_DIR/secrets/bootstrap-admin-senha:/run/bootstrap/senha:ro" -e KC_TEMP_ADMIN_PASSWORD_FILE=/run/bootstrap/senha \
      keycloak bootstrap-admin user --username=temp-bootstrap --password:env=KC_TEMP_ADMIN_PASSWORD --no-prompt </dev/null >/dev/null \
      || { falhar "bootstrap-admin falhou"; return 1; }
    registrar_temporario_inicial || echo "AVISO: o ID do temp-bootstrap NÃO foi registrado; a exclusão dele exigirá a confirmação explícita do ID (--autorizar-temporario, seção 12)" >&2
    concluir_etapa bootstrap
  fi
  conferir_destino_pg identity-postgres || return 1
  demo run --rm --no-deps -T keycloak import --file /opt/demo/realm/pre-hospitalar-realm.json --override false </dev/null >/dev/null \
    || { falhar "importação do realm falhou"; return 1; }
  concluir_etapa identidade
}
iniciar_api_primeira_vez() {
  exigir_sessao || return 1; exigir_etapa identidade || return 1; recusar_repeticao subida || return 1
  local ids; ids="$(docker ps -aq --filter "label=com.docker.compose.project=$PROJETO" --filter "label=com.docker.compose.service=api")" \
    || { falhar "consulta ao Docker falhou; ausência da API não confirmada"; return 1; }
  [ -z "$ids" ] || { falhar "já existe contêiner da API neste projeto; a primeira inicialização não se aplica"; return 1; }
  barreira_jdbc novo || { falhar "API NÃO iniciada (barreira JDBC reprovada)"; return 1; }
  subir_stack -d --wait --no-build --pull never || { falhar "a subida integrada falhou"; return 1; }
  concluir_etapa subida
}
provisionar_inicial() {
  exigir_sessao || return 1; exigir_etapa subida || return 1
  sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" --remover-admin-temporario || { falhar "provisionamento interrompido"; return 1; }
  sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" || { falhar "reexecução do provisionamento falhou"; return 1; }
  concluir_etapa provisionamento
}
```

```bash funcoes
# Backup, validação do backup, destino de restauração, restauração e recuperação administrativa (seções 12.2, 19 e 20).
oidc_efetivo() { # imprime a configuração OIDC PÚBLICA efetiva do projeto da sessão, obtida do modelo Compose (sem segredos)
  local cfg
  cfg="$(demo config --format json)" || { falhar "modelo Compose indisponível; configuração OIDC efetiva não determinada"; return 1; }
  printf '%s' "$cfg" | jq -ce '.services as $s | $s.proxy.environment as $p
    | ("https://" + $p.DEMO_IDENTITY_HOST + ":" + $p.DEMO_HTTPS_PORT) as $kc | ("https://" + $p.DEMO_PORTAL_HOST + ":" + $p.DEMO_HTTPS_PORT) as $o
    | ($kc + "/realms/pre-hospitalar") as $iss
    | if ($p.DEMO_HTTPS_PORT | test("^[1-9][0-9]{3,4}$")) and ($p.DEMO_PORTAL_HOST | test("^[a-z0-9.-]+$")) and ($p.DEMO_IDENTITY_HOST | test("^[a-z0-9.-]+$"))
        and $s.keycloak.environment.KC_HOSTNAME == $kc and $s.keycloak.environment.KC_HOSTNAME_STRICT == "true"
        and ([$s.keycloak.environment | keys[] | select(startswith("KC_HOSTNAME"))] | sort) == ["KC_HOSTNAME", "KC_HOSTNAME_BACKCHANNEL_DYNAMIC", "KC_HOSTNAME_STRICT"]
        and $s.web.environment.BFF_OIDC_ISSUER == $iss and $s.web.environment.BFF_PUBLIC_ORIGIN == $o and $s.web.environment.BFF_OIDC_CLIENT_ID == "pre-hospitalar-bff"
        and $s.api.environment.OIDC_ISSUER_URI == $iss and $s.api.environment.OIDC_JWK_SET_URI == ($iss + "/protocol/openid-connect/certs")
        and $s.api.environment.OIDC_AUTHORIZED_PARTY == "pre-hospitalar-bff"
        and ($s.proxy.ports | length) == 2 and ($s.proxy.ports | all(.host_ip == "127.0.0.1" and .protocol == "tcp" and (.published | tostring) == (.target | tostring)))
        and ($p.DEMO_CIDADAO_HTTP_PORT | test("^[1-9][0-9]{3,4}$")) and $p.DEMO_CIDADAO_HTTP_PORT != $p.DEMO_HTTPS_PORT
        and ([$s.proxy.ports[] | .published | tostring] | sort) == ([$p.DEMO_HTTPS_PORT, $p.DEMO_CIDADAO_HTTP_PORT] | sort)
      then {realm: "pre-hospitalar", cliente: "pre-hospitalar-bff", porta: $p.DEMO_HTTPS_PORT, emissor: $iss, origem_publica: $o, callback: ($o + "/api/profissional/auth/callback")}
      else error("incoerente") end' 2>/dev/null \
    || { falhar "configuração OIDC efetiva do projeto $PROJETO incoerente (emissor, origem pública, cliente, JWKS ou porta publicada)"; return 1; }
}
conferir_oidc_restaurado() { # diretório-do-backup; compatibilidade OIDC do destino, sem iniciar nada: modelo Compose do destino,
  local b="$1" bk ef cli db adm   # cliente BFF restaurado (SQL somente leitura no cluster verificado) e origem preservada no backup
  bk="$(jq -ce '.oidc | select(type == "object" and .realm == "pre-hospitalar" and .cliente == "pre-hospitalar-bff"
      and (.porta | type == "string" and test("^[1-9][0-9]{3,4}$")) and (.emissor | type == "string" and startswith("https://"))
      and (.origem_publica | type == "string" and startswith("https://")) and .callback == (.origem_publica + "/api/profissional/auth/callback")
      and (.cliente_bff | type == "object") and .cliente_bff.habilitado == true and .cliente_bff.redirect_uris == [.callback]
      and .cliente_bff.web_origins == [.origem_publica] and .cliente_bff.frontend_url == null)' "$b/origem.json" 2>/dev/null)" \
    || { falhar "metadados OIDC do backup ausentes, incompletos ou incoerentes (backup anterior a esta versão ou origem não provisionada): compatibilidade não comprovada; a troca automatizada não se aplica (seção 20.4)"; return 1; }
  ef="$(oidc_efetivo)" || return 1
  [ "$(printf '%s' "$ef" | jq -cS .)" = "$(printf '%s' "$bk" | jq -cS 'del(.cliente_bff)')" ] \
    || { falhar "OIDC do destino ($(printf '%s' "$ef" | jq -r '.origem_publica + ", emissor " + .emissor')) difere da origem preservada no backup ($(printf '%s' "$bk" | jq -r '.origem_publica + ", emissor " + .emissor')): porta, host ou emissor incompatíveis"; return 1; }
  db="$(param DEMO_IDENTITY_DB_NAME)" || return 1; adm="$(param DEMO_IDENTITY_DB_ADMIN_USER)" || return 1
  conferir_destino_pg identity-postgres || return 1
  cli="$(sql_admin "$CID_PG" "$adm" "$db" "$SQL_OIDC")" || { falhar "consulta do cliente OIDC restaurado falhou; compatibilidade não confirmada"; return 1; }
  [ "$(printf '%s' "$cli" | jq -cS . 2>/dev/null)" = "$(printf '%s' "$bk" | jq -cS '.cliente_bff')" ] \
    || { falhar "cliente pre-hospitalar-bff restaurado (habilitação, callback, web origin ou frontendUrl) ausente ou diferente da origem preservada no backup"; return 1; }
  echo "COMPATIBILIDADE OIDC CONFIRMADA: $(printf '%s' "$ef" | jq -r '.origem_publica + " (emissor " + .emissor + ")"')"
}
fazer_backup() { # define B com o diretório do backup concluído
  exigir_sessao || return 1
  local b dba dbi adma admi owna owni cida cidi sida sidi fly cont dados versao oidc cli ok=1
  dba="$(param DEMO_APP_DB_NAME)" || return 1; dbi="$(param DEMO_IDENTITY_DB_NAME)" || return 1
  adma="$(param DEMO_APP_DB_ADMIN_USER)" || return 1; admi="$(param DEMO_IDENTITY_DB_ADMIN_USER)" || return 1
  owna="$(param DEMO_APP_DB_OWNER)" || return 1; owni="$(param DEMO_IDENTITY_DB_OWNER)" || return 1
  oidc="$(oidc_efetivo)" || { falhar "backup não realizado (configuração OIDC da origem não determinada)"; return 1; }
  conferir_destino_pg app-postgres || return 1; cida="$CID_PG"; sida="$SID_PG"
  conferir_destino_pg identity-postgres || return 1; cidi="$CID_PG"; sidi="$SID_PG"
  b="$DEMO_RUNTIME_DIR/backups/$(date -u +%Y%m%dT%H%M%SZ)"
  ( umask 077; mkdir "$b" ) || { falhar "não foi possível criar o diretório do backup"; return 1; }
  demo stop --timeout 30 api keycloak || { falhar "não foi possível suspender os escritores; backup não realizado"; return 1; }
  ( umask 077; docker exec "$cida" pg_dump -U "$adma" -d "$dba" -Fc > "$b/app.dump" ) || ok=0
  if [ "$ok" = 1 ]; then ( umask 077; docker exec "$cidi" pg_dump -U "$admi" -d "$dbi" -Fc > "$b/identidade.dump" ) || ok=0; fi
  if [ "$ok" = 1 ]; then
    fly="$(sql_admin "$cida" "$adma" "$dba" "$SQL_FLYWAY")" || ok=0
    cont="$(sql_admin "$cida" "$adma" "$dba" "$SQL_CONTAGENS")" || ok=0
    dados="$(sql_admin "$cidi" "$admi" "$dbi" "$SQL_IDENTIDADE")" || ok=0
    cli="$(sql_admin "$cidi" "$admi" "$dbi" "$SQL_OIDC")" || ok=0
    versao="$(docker exec "$cida" pg_dump --version)" || ok=0
  fi
  if [ "$ok" = 1 ]; then
    ( umask 077; jq -n --arg projeto "$PROJETO" --arg data "$(date -u +%Y-%m-%dT%H:%M:%SZ)" --arg versao "$versao" \
        --arg dba "$dba" --arg owna "$owna" --arg sida "$sida" --argjson fly "$fly" --argjson cont "$cont" \
        --arg dbi "$dbi" --arg owni "$owni" --arg sidi "$sidi" --argjson dados "$dados" --argjson oidc "$oidc" --argjson cli "$cli" \
        '{formato: "pg_dump -Fc", projeto: $projeto, data_utc: $data, versao_pg_dump: $versao,
          app: {servico: "app-postgres", arquivo: "app.dump", banco: $dba, dono: $owna, volume: ($projeto + "_app_data"), system_identifier: $sida, flyway: $fly, contagens: $cont},
          identidade: {servico: "identity-postgres", arquivo: "identidade.dump", banco: $dbi, dono: $owni, volume: ($projeto + "_identity_data"), system_identifier: $sidi, dados: $dados},
          oidc: ($oidc + {cliente_bff: $cli})}' \
        > "$b/origem.json" ) || ok=0
  fi
  if [ "$ok" = 1 ]; then ( cd "$b" && umask 077 && sha256sum app.dump identidade.dump origem.json > SHA256SUMS ) || ok=0; fi
  demo up -d --wait --no-build --pull never api keycloak || echo "AVISO: os escritores não voltaram saudáveis; verifique 'demo ps'" >&2
  if [ "$ok" != 1 ]; then
    mv "$b" "$b.incompleto"; falhar "backup INCOMPLETO em $b.incompleto (sem SHA256SUMS; não utilizável)"; return 1
  fi
  B="$b"; echo "BACKUP CONCLUÍDO: $B"
}
validar_backup() { # diretório; manifesto estrito com exatamente os três arquivos esperados
  local b="${1:-}"
  [ -n "$b" ] && [ -d "$b" ] || { falhar "diretório do backup ausente"; return 1; }
  [ -f "$b/SHA256SUMS" ] || { falhar "manifesto SHA256SUMS ausente"; return 1; }
  [ "$(wc -l < "$b/SHA256SUMS")" = 3 ] && [ "$(grep -cE '^[0-9a-f]{64}  (app\.dump|identidade\.dump|origem\.json)$' "$b/SHA256SUMS")" = 3 ] \
    || { falhar "manifesto malformado ou com entradas inesperadas"; return 1; }
  [ "$(awk '{print $2}' "$b/SHA256SUMS" | sort | paste -sd,)" = "app.dump,identidade.dump,origem.json" ] \
    || { falhar "o manifesto não cobre exatamente app.dump, identidade.dump e origem.json"; return 1; }
  ( cd "$b" && sha256sum --strict --quiet -c SHA256SUMS ) || { falhar "checksum divergente; nenhuma restauração será iniciada"; return 1; }
  jq -e '.formato == "pg_dump -Fc" and (.projeto | type == "string" and test("^[a-z0-9][a-z0-9_-]*$"))
    and .app.servico == "app-postgres" and .app.arquivo == "app.dump" and (.app.system_identifier | test("^[0-9]{19}$"))
    and (.app.flyway | type == "array" and length > 0) and (.app.contagens | type == "object")
    and .identidade.servico == "identity-postgres" and .identidade.arquivo == "identidade.dump" and (.identidade.system_identifier | test("^[0-9]{19}$"))
    and (.identidade.dados.contas | has("central-demo") and has("regulador-demo"))' "$b/origem.json" >/dev/null \
    || { falhar "origem.json malformado ou incompleto"; return 1; }
  echo "BACKUP VALIDADO: $b"
}
copiar_identidade_da_origem() { # estado de origem; copia somente o segredo do cliente BFF e as senhas das contas
  local o="${1:-}" f
  exigir_sessao || return 1; exigir_etapa segredos || return 1; recusar_repeticao identidade-copiada || return 1
  [ -d "$o/secrets" ] || { falhar "estado de origem inacessível"; return 1; }
  [ "$(cd "$o" && pwd -P)" != "$(cd "$DEMO_RUNTIME_DIR" && pwd -P)" ] || { falhar "a origem e o destino são o mesmo estado"; return 1; }
  for f in bff-oidc.env operador-senha usuario-central-senha usuario-regulador-senha; do
    [ -s "$o/secrets/$f" ] || { falhar "segredo de origem ausente: $f"; return 1; }
  done
  for f in bff-oidc.env operador-senha usuario-central-senha usuario-regulador-senha; do
    cp "$o/secrets/$f" "$DEMO_RUNTIME_DIR/secrets/$f" || return 1; chmod 640 "$DEMO_RUNTIME_DIR/secrets/$f"
  done
  concluir_etapa identidade-copiada
}
validar_destino_restauracao() { # diretório-do-backup; define CID_APP e CID_IDP
  local b="$1" db s cid adm own
  exigir_sessao || return 1
  [ "$PROJETO" != "$(jq -r '.projeto' "$b/origem.json")" ] || { falhar "o destino é o próprio projeto de origem"; return 1; }
  [ ! -e "$DEMO_RUNTIME_DIR/trabalho/restauracao.estado" ] || { falhar "já houve uma restauração neste destino; prepare outro destino"; return 1; }
  consumidores_inativos "$PROJETO" api keycloak || { falhar "consumidores do destino não comprovadamente inativos"; return 1; }
  exigir_etapa clusters || return 1; exigir_etapa identidade-copiada || return 1
  for s in app identidade; do
    if [ "$s" = app ]; then db="$(param DEMO_APP_DB_NAME)" && adm="$(param DEMO_APP_DB_ADMIN_USER)" && own="$(param DEMO_APP_DB_OWNER)" || return 1
      conferir_destino_pg app-postgres || return 1; CID_APP="$CID_PG"
    else db="$(param DEMO_IDENTITY_DB_NAME)" && adm="$(param DEMO_IDENTITY_DB_ADMIN_USER)" && own="$(param DEMO_IDENTITY_DB_OWNER)" || return 1
      conferir_destino_pg identity-postgres || return 1; CID_IDP="$CID_PG"
    fi
    cid="$CID_PG"
    [ "$SID_PG" != "$(jq -r ".$s.system_identifier" "$b/origem.json")" ] || { falhar "$s: o destino é o cluster de origem"; return 1; }
    [ "$db|$own" = "$(jq -r ".$s.banco + \"|\" + .$s.dono" "$b/origem.json")" ] || { falhar "$s: banco ou papel proprietário do destino diferem do backup"; return 1; }
    [ "$(docker exec -i "$cid" pg_restore -l < "$b/$(jq -r ".$s.arquivo" "$b/origem.json")" | sed -n 's/^;[[:space:]]*dbname: //p')" = "$db" ] \
      || { falhar "$s: o arquivo de dump não pertence ao banco $db"; return 1; }
    [ "$(sql_admin "$cid" "$adm" "$db" "$SQL_TABELAS")" = 0 ] || { falhar "$s: o banco de destino não está vazio"; return 1; }
    [ "$(sql_admin "$cid" "$adm" "$db" "select count(*) from pg_roles where rolname = '$own' and not rolsuper and not rolcreaterole and not rolcreatedb")|$(sql_admin "$cid" "$adm" "$db" "select pg_get_userbyid(datdba) from pg_database where datname = current_database()")" = "1|$own" ] \
      || { falhar "$s: papel proprietário ausente, privilegiado ou não proprietário do banco"; return 1; }
  done
  echo "DESTINO DE RESTAURAÇÃO VALIDADO: projeto $PROJETO"
}
restaurar_par() { # diretório-do-backup; os dois backups e os dois destinos são validados ANTES de qualquer pg_restore
  local b="${1:-}" est="$DEMO_RUNTIME_DIR/trabalho/restauracao.estado"
  validar_backup "$b" || return 1
  validar_destino_restauracao "$b" || return 1
  printf 'inicio %s backup=%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$b" > "$est" || return 1
  if ! docker exec -i "$CID_APP" pg_restore -U "$(param DEMO_APP_DB_ADMIN_USER)" -d "$(param DEMO_APP_DB_NAME)" --exit-on-error --single-transaction < "$b/app.dump"; then
    echo "app-postgres: FALHOU (transação revertida)" >> "$est"
    falhar "restauração da aplicação falhou; nenhum banco restaurado; consumidores parados; não reutilize este destino"; return 1
  fi
  echo "app-postgres: concluido" >> "$est"
  if ! docker exec -i "$CID_IDP" pg_restore -U "$(param DEMO_IDENTITY_DB_ADMIN_USER)" -d "$(param DEMO_IDENTITY_DB_NAME)" --exit-on-error --single-transaction < "$b/identidade.dump"; then
    printf 'identity-postgres: FALHOU (transação revertida)\nPARCIAL\n' >> "$est"
    echo "RESTAURAÇÃO PARCIAL: app-postgres restaurado; identity-postgres NÃO restaurado. Consumidores mantidos parados. Não reutilize nem inicie este destino; prepare outro destino (seção 20.3)." >&2
    return 3
  fi
  echo "completo" >> "$est"; concluir_etapa restaurado
  echo "RESTAURAÇÃO CONCLUÍDA (dois bancos); consumidores ainda parados"
}
validar_restaurado() { # diretório-do-backup; não para nem inicia serviços e não altera dados persistidos da origem ou do destino
  local b="${1:-}" est="$DEMO_RUNTIME_DIR/trabalho/restauracao.estado"   # (cria somente sondas e arquivos transitórios próprios)
  exigir_sessao || return 1; exigir_etapa restaurado || return 1
  [ "$(tail -n 1 "$est" 2>/dev/null)" = completo ] && grep -qx 'app-postgres: concluido' "$est" \
    || { falhar "restauração não está completa (trabalho/restauracao.estado)"; return 1; }
  validar_backup "$b" || return 1
  [ "$PROJETO" != "$(jq -r '.projeto' "$b/origem.json")" ] || { falhar "o destino é o próprio projeto de origem"; return 1; }
  consumidores_inativos "$PROJETO" api keycloak web proxy || { falhar "consumidores do destino não comprovadamente inativos"; return 1; }
  conferir_ingresso_cidadao || { falhar "destino rejeitado (portas ou diretório da prova do ingresso cidadão)"; return 1; }
  barreira_jdbc restaurado "$b" || { falhar "destino rejeitado (barreira JDBC)"; return 1; }
  barreira_identidade restaurado "$b" || { falhar "destino rejeitado (barreira de identidade)"; return 1; }
  conferir_oidc_restaurado "$b" || { falhar "destino rejeitado (compatibilidade OIDC não comprovada)"; return 1; }
  echo "DESTINO RESTAURADO APROVADO (validação sem efeito sobre a origem)"
}
inspecionar_conteiner_origem() { # id projeto estado serviço; imprime o estado; confere labels, arquivo Compose e, nos bancos,
  local id="$1" op="$2" oe="$3" s="$4" r esperado   # a referência montada e o volume de dados
  [[ "$id" =~ ^[0-9a-f]{64}$ ]] || { falhar "$s do projeto $op: identificador de contêiner malformado"; return 1; }
  r="$(docker inspect -f '{{.State.Status}}|{{index .Config.Labels "com.docker.compose.project"}}|{{index .Config.Labels "com.docker.compose.service"}}|{{index .Config.Labels "com.docker.compose.project.config_files"}}|{{range .Mounts}}{{if eq .Destination "/run/demo/referencia"}}{{.Source}}{{end}}{{end}}|{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql/data"}}{{.Name}}{{end}}{{end}}|{{index .Config.Labels "com.docker.compose.oneoff"}}|{{index .Config.Labels "com.docker.compose.container-number"}}' "$id")" \
    || { falhar "$s do projeto $op: inspeção falhou; origem não identificada"; return 1; }
  case "$s" in
    app-postgres) esperado="$op|$s|$PWD/infra/compose.demo.yaml|$oe/referencias/$s|${op}_app_data|False|1" ;;
    identity-postgres) esperado="$op|$s|$PWD/infra/compose.demo.yaml|$oe/referencias/$s|${op}_identity_data|False|1" ;;
    *) esperado="$op|$s|$PWD/infra/compose.demo.yaml|||False|1" ;;
  esac
  [ "${r#*|}" = "$esperado" ] || { falhar "$s do projeto $op: labels, arquivo Compose, referência ou volume divergentes do estado de origem (um contêiner avulso de compose run não substitui o serviço permanente)"; return 1; }
  printf '%s' "${r%%|*}"
}
publicacoes_aceitas_origem() { # estado-de-origem projeto-de-origem; imprime os DOIS conjuntos aceitos (legado; atualizado), um por linha
  local oe="$1" op="$2" cfg   # Valores esperados vêm da configuração efetiva da origem (.env + modelo), nunca da quantidade de portas encontrada.
  cfg="$(docker compose --env-file "$oe/.env" -p "$op" -f infra/compose.demo.yaml config --format json)" \
    || { falhar "modelo Compose da origem indisponível; publicação esperada não determinada; origem não identificada"; return 1; }
  printf '%s' "$cfg" | jq -r '.services.proxy as $x | $x.environment.DEMO_HTTPS_PORT as $h | $x.environment.DEMO_CIDADAO_HTTP_PORT as $c
      | if ([$h, $c] | all(type == "string" and test("^[1-9][0-9]{3,4}$") and (tonumber >= 1024 and tonumber <= 65535))) and $h != $c
          and ($x.ports | length) == 2 and ($x.ports | all(.host_ip == "127.0.0.1" and .protocol == "tcp" and (.published | tostring) == (.target | tostring)))
          and ([$x.ports[] | .published | tostring] | sort) == ([$h, $c] | sort)
        then ("127.0.0.1:" + $h + "->" + $h + "/tcp") as $a | ("127.0.0.1:" + $c + "->" + $c + "/tcp") as $b | ([$a] | join(",")), ([$a, $b] | sort | join(","))
        else error("incoerente") end' 2>/dev/null \
    || { falhar "configuração efetiva da origem incoerente (portas HTTPS e cidadã inválidas, iguais ou divergentes das publicações do modelo); origem não identificada"; return 1; }
}
geracao_proxy_origem() { # id-do-contêiner-proxy; imprime "legado" ou "atualizado" pela configuração EFETIVA do contêiner, nunca pelas portas
  local r   # legado: sem entrypoint e sem a montagem da prova; atualizado: launcher como entrypoint E montagem somente leitura da prova; qualquer outra combinação recusa
  r="$(docker inspect -f '{{range .Config.Entrypoint}}[{{.}}]{{end}}|{{range .Mounts}}{{if eq .Destination "/run/ingresso-cidadao"}}{{.Type}}:{{.RW}};{{end}}{{end}}' "$1")" \
    || { falhar "inspeção do proxy da origem falhou; geração do proxy não determinada; origem não identificada"; return 1; }
  case "$r" in
    '|') echo legado ;;
    '[/bin/sh][/opt/demo/ingresso-cidadao-launcher.sh]|bind:false;') echo atualizado ;;
    *) falhar "proxy da origem com indicadores inconsistentes ou geração indeterminada (entrypoint e montagem da prova do ingresso cidadão); origem não identificada"; return 1 ;;
  esac
}
identificar_origem() { # diretório-do-backup estado-de-origem projeto-de-origem; identificação inequívoca, sem alterar nada.
  local b="$1" oe="$2" op="$3" s sv ref ids v aceitas real geracao esperado   # Define ORIGEM_IDS (serviço=ID dos seis contêineres) e ORIGEM_PUBLICACAO
  ORIGEM_IDS=""; ORIGEM_PUBLICACAO=""
  [ -n "$op" ] || { falhar "informe o projeto de origem a interromper (confirmação explícita da troca)"; return 1; }
  [ "$op" = "$(jq -r '.projeto' "$b/origem.json")" ] || { falhar "o projeto de origem confirmado ($op) difere do registrado no backup"; return 1; }
  [ "$op" != "$PROJETO" ] || { falhar "o projeto de origem é o atual"; return 1; }
  [ -n "$oe" ] && [ -f "$oe/.env" ] || { falhar "estado de origem inacessível"; return 1; }
  [ "$(cd "$oe" && pwd -P)" != "$(cd "$DEMO_RUNTIME_DIR" && pwd -P)" ] || { falhar "a origem e o destino são o mesmo estado"; return 1; }
  [ "$(grep -c '^DEMO_STATE_DIR=' "$oe/.env")" = 1 ] && [ "$(sed -n 's/^DEMO_STATE_DIR=//p' "$oe/.env")" = "$oe" ] \
    || { falhar "o .env de origem não pertence ao estado informado"; return 1; }
  for s in app-postgres:app identity-postgres:identidade; do
    sv="${s%%:*}"
    ref="$(tr -d '[:space:]' < "$oe/referencias/$sv/system-identifier" 2>/dev/null)"
    [ -n "$ref" ] && [ "$ref" = "$(jq -r ".${s#*:}.system_identifier" "$b/origem.json")" ] \
      || { falhar "$sv: a identidade física registrada no estado de origem difere da do backup"; return 1; }
  done
  for v in app_data identity_data; do
    [ "$(docker volume inspect -f '{{index .Labels "com.docker.compose.project"}}/{{index .Labels "com.docker.compose.volume"}}' "${op}_$v")" = "$op/$v" ] \
      || { falhar "volume ${op}_$v ausente ou sem as labels do projeto de origem; origem não identificada"; return 1; }
  done
  for sv in proxy web api keycloak app-postgres identity-postgres; do
    ids="$(docker ps -aq --no-trunc --filter "label=com.docker.compose.project=$op" --filter "label=com.docker.compose.service=$sv")" \
      || { falhar "consulta ao Docker falhou; origem não identificada"; return 1; }
    [ "$(printf '%s\n' "$ids" | grep -c .)" = 1 ] || { falhar "$sv do projeto $op: esperado exatamente um contêiner (listagem vazia ou ambígua); origem não identificada"; return 1; }
    inspecionar_conteiner_origem "$ids" "$op" "$oe" "$sv" >/dev/null || return 1
    ORIGEM_IDS="$ORIGEM_IDS $sv=$ids"
    if [ "$sv" = proxy ]; then
      geracao="$(geracao_proxy_origem "$ids")" || return 1
      aceitas="$(publicacoes_aceitas_origem "$oe" "$op")" || return 1
      case "$geracao" in legado) esperado="$(printf '%s\n' "$aceitas" | sed -n 1p)" ;; *) esperado="$(printf '%s\n' "$aceitas" | sed -n 2p)" ;; esac
      real="$(docker inspect -f '{{range $p, $l := .HostConfig.PortBindings}}{{range $l}}{{.HostIp}}:{{.HostPort}}->{{$p}}{{println}}{{end}}{{end}}' "$ids")" \
        || { falhar "inspeção da publicação da origem falhou; origem não identificada"; return 1; }
      real="$(printf '%s\n' "$real" | sed '/^$/d' | LC_ALL=C sort | paste -sd,)"
      { [ -n "$real" ] && [ -n "$esperado" ] && [ "$real" = "$esperado" ]; } \
        || { falhar "publicação da origem ($real) diferente da prevista para o proxy $geracao (legado: somente HTTPS local; atualizado: HTTPS local e ingresso cidadão; somente 127.0.0.1/tcp, com porta de destino igual à publicada); origem não identificada"; return 1; }
      ORIGEM_PUBLICACAO="$real"
    fi
  done
  echo "ORIGEM IDENTIFICADA: projeto $op (estado, identidades físicas, volumes e seis contêineres conferem com o backup)"
}
trocar_para_restaurado() { # diretório-do-backup estado-de-origem projeto-de-origem; exclusão mútua COMPARTILHADA com o provisionador
  com_exclusao_ambiente trocar_para_restaurado_exclusivo "$@"
}
trocar_para_restaurado_exclusivo() { # corpo, SOMENTE sob com_exclusao_ambiente; origem só é parada após a aprovação do destino
  local b="${1:-}" oe="${2:-}" op="${3:-}" est="$DEMO_RUNTIME_DIR/trabalho/troca.estado" dm par ts da di
  exigir_sessao || return 1; recusar_repeticao restaurado-iniciado || return 1
  validar_restaurado "$b" || { falhar "troca NÃO iniciada: destino não aprovado; a origem não foi alterada"; return 1; }
  identificar_origem "$b" "$oe" "$op" || { falhar "troca NÃO iniciada: origem não identificada; a origem não foi alterada"; return 1; }
  dm="$(docker info --format '{{.ID}}')" && [ -n "$dm" ] || { falhar "troca NÃO iniciada: identidade do daemon Docker não confirmada"; return 1; }
  conferir_destino_pg app-postgres || { falhar "troca NÃO iniciada: cluster da aplicação do destino não confirmado; a origem não foi alterada"; return 1; }
  da="$CID_PG|$SID_PG"
  conferir_destino_pg identity-postgres || { falhar "troca NÃO iniciada: cluster de identidade do destino não confirmado; a origem não foi alterada"; return 1; }
  di="$CID_PG|$SID_PG"
  par="$(jq -cn --arg dm "$dm" --arg op "$op" --arg oe "$oe" --arg dp "$PROJETO" --arg de "$DEMO_RUNTIME_DIR" --arg ids "$ORIGEM_IDS" \
      --arg pub "$ORIGEM_PUBLICACAO" --arg sa "$(jq -r .app.system_identifier "$b/origem.json")" --arg si "$(jq -r .identidade.system_identifier "$b/origem.json")" \
      --arg bk "$(cd "$b" && pwd -P)" --arg bh "$(sha256sum < "$b/SHA256SUMS" | cut -c1-64)" \
      --arg dca "${da%%|*}" --arg dsa "${da#*|}" --arg dci "${di%%|*}" --arg dsi "${di#*|}" \
      '{daemon: $dm, origem: {projeto: $op, estado: $oe, conteineres: ([$ids | splits(" ") | select(length > 0) | split("=") | {(.[0]): .[1]}] | add),
        volumes: [($op + "_app_data"), ($op + "_identity_data")], system_identifier: {app: $sa, identidade: $si}, publicacao: $pub},
        destino: {projeto: $dp, estado: $de, volumes: [($dp + "_app_data"), ($dp + "_identity_data")],
          conteineres: {"app-postgres": $dca, "identity-postgres": $dci}, system_identifier: {app: $dsa, identidade: $dsi}},
        backup: {diretorio: $bk, manifesto_sha256: $bh}}')" \
    || { falhar "troca NÃO iniciada: registro do par não preparado"; return 1; }
  { ( umask 077; : >> "$est" ) && chmod 600 "$est"; } || { falhar "troca NÃO iniciada: trabalho/troca.estado não pôde ser preparado; a origem não foi alterada"; return 1; }
  printf 'inicio %s origem=%s formato=r4\npar %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$op" "$par" >> "$est" || return 1
  [ "$(tail -n 1 "$est")" = "par $par" ] || { falhar "troca NÃO iniciada: registro do par não confirmado em trabalho/troca.estado"; return 1; }
  if ! docker compose --env-file "$oe/.env" -p "$op" -f infra/compose.demo.yaml stop; then
    echo "parada da origem: FALHOU" >> "$est"
    falhar "a parada da origem $op falhou; destino NÃO iniciado; a origem pode estar parcialmente parada e uma parada pode ainda estar pendente no daemon: estado INDETERMINADO, recuperação manual controlada (seção 20.4)"; return 1
  fi
  if ! consumidores_inativos "$op" proxy web api keycloak app-postgres identity-postgres; then
    echo "parada da origem: NAO CONFIRMADA" >> "$est"
    falhar "parada da origem $op não confirmada; destino NÃO iniciado (seção 20.4)"; return 1
  fi
  echo "parada da origem: confirmada" >> "$est"
  validar_restaurado "$b" || { echo "revalidacao do destino: FALHOU" >> "$est"; falhar "destino rejeitado na revalidação; NÃO iniciado; origem parada e preservada (seção 20.4)"; return 1; }
  ts="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  printf 'subida do destino: AUTORIZADA %s\n' "$ts" >> "$est" && [ "$(tail -n 1 "$est")" = "subida do destino: AUTORIZADA $ts" ] \
    || { falhar "a autorização de subida do destino NÃO foi registrada em trabalho/troca.estado; destino NÃO iniciado; origem parada e preservada (seção 20.4)"; return 1; }
  if ! demo up -d --wait --no-build --pull never; then
    echo "subida do destino: FALHOU" >> "$est"
    falhar "a subida do destino falhou ou não foi confirmada: o destino PODE ter aceitado escritas; preserve os dois ambientes e siga a recuperação manual controlada (seção 20.4)"; return 1
  fi
  echo "troca concluida" >> "$est"; concluir_etapa restaurado-iniciado
}
provisionar_restaurado() {
  exigir_sessao || return 1; exigir_etapa restaurado-iniciado || return 1
  sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" || { falhar "provisionador recusou o estado restaurado"; return 1; }
}
recuperar_autoridade_admin() { # modo de recuperação do ponto de entrada administrativo ÚNICO (mesmo flock do provisionamento)
  exigir_sessao || return 1
  sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" --recuperar-autoridade \
    || { falhar "recuperação administrativa NÃO concluída; leia o diagnóstico acima e reexecute o mesmo bloco (seção 12.2)"; return 1; }
  echo "RECUPERAÇÃO ADMINISTRATIVA CONCLUÍDA"
}
```

## Preparação inicial: estado e parâmetros

Os blocos marcados `bash preparar`, deste ponto até a seção 12, formam **em ordem** o procedimento inicial completo e
foram executados literalmente, **sem invólucro** (sem `set -e`), em um projeto descartável. Faça a preparação **uma vez
por projeto**; a inicialização cotidiana (seção 14) não gera credenciais nem inicializa bancos. Execute-os na mesma
sessão de shell, depois dos blocos `bash funcoes`. Se uma etapa for recusada, as seguintes também recusam: leia o
diagnóstico `RECUSADO: …`; quando a falha deixar o estado em situação incerta, descarte esse estado e o projeto e repita
a preparação com novos nomes (veja a seção 5).

```bash preparar
# 0. Projeto, diretório de estado (FORA do checkout) e parâmetros. Ajuste se houver colisão.
export DEMO_RUNTIME_DIR="${DEMO_RUNTIME_DIR:-$HOME/.local/state/pre-hospitalar/demo}"
PROJETO="${PROJETO:-pre-hospitalar-demo}"
PORTA_HTTPS="${PORTA_HTTPS:-8443}"
SUBREDE="${SUBREDE:-10.213.77.0/24}"
IP_PROXY="${IP_PROXY:-10.213.77.10}"
umask 077
preparar_estado
```

## 1. Arquitetura

```text
 navegador ──HTTPS──► 127.0.0.1:8443 ──► proxy (Caddy, TLS)
                                          ├─ portal.prehospitalar.test      ──► web (Next.js + BFF) ──► api (Spring Boot) ──► app-postgres
                                          └─ identidade.prehospitalar.test  ──► keycloak ──► identity-postgres
                                             (lista positiva do fluxo OIDC)
 túnel (futuro) ──HTTP──► 127.0.0.1:8081 ──► proxy (listener cidadão: FECHADO por padrão; lista positiva) ──► web
                                             (somente portal cidadão; nunca painel, identidade, API Java nem bancos)
 web e api validam o emissor https://identidade.prehospitalar.test:8443/... pelo alias de rede do próprio proxy.
```

| Serviço | Responsabilidade | Imagem |
|---|---|---|
| `proxy` | Ingresso HTTPS local, lista positiva de rotas da identidade, cabeçalhos de confiança e listener HTTP dedicado ao portal cidadão (seção 25) | Caddy |
| `web` | Next.js (PWA, painel e BFF), processo Node único, sessões em memória | `pre-hospitalar/web` |
| `api` | API Spring Boot (Flyway, Hibernate `validate`, validação JWT/JWKS) | `pre-hospitalar/api` |
| `app-postgres` | Banco de ocorrências (volume `app_data`) | PostgreSQL |
| `keycloak` | Identidade (modo `start`, `KC_CACHE=local`) | Keycloak |
| `identity-postgres` | Banco de identidade (volume `identity_data`) | PostgreSQL |

O registro público de ocorrências **não depende** do Keycloak: com a identidade indisponível, `POST /api/v1/ocorrencias`
continua respondendo `201`. O Keycloak depende somente do banco de identidade; a API, somente do banco da aplicação.

Princípios preservados: Authorization Code com **PAR obrigatório**, **PKCE S256**, `state`/`nonce`, senha **e** TOTP,
ACR mínimo 2, validação de `auth_time`, cookies autenticadores `Secure`/`HttpOnly`, logout local, uma única instância
Node, sessões em memória (perdidas quando o BFF reinicia; RP-Initiated Logout permanece adiado).

## 2. Imagens

| Serviço | Referência | Identificação |
|---|---|---|
| `api` | `pre-hospitalar/api:deploy01-r1` | ID local `sha256:b93fb359239eb99cc29d11146f74eed2ff83d006d39874a78efed126e06892a0` |
| `web` | `pre-hospitalar/web:deploy01` | ID local `sha256:4a27763325956f537610ceaa9bc604ce9e03597ca43917f6c0b964818e52ac98` |
| `app-postgres`, `identity-postgres` | `postgres:17.11@sha256:31ba9c94a03ada9988f2bb493a22a75eef3a185884533e5cdbcd498ea835b08f` | índice multiplataforma (PostgreSQL 17.11) |
| `keycloak` | `quay.io/keycloak/keycloak:26.8.1@sha256:3f3c5f8e03c614774b4bd9173b88391fefa4153bfc010d8012d59ad825377332` | índice multiplataforma |
| `proxy` | `caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0` | índice multiplataforma (Caddy v2.11.9) |

Os IDs locais das imagens das aplicações **não** são digests de manifesto de registry. As imagens de terceiros são
fixadas por tag **e** digest do índice multiplataforma (que contém `linux/amd64`). A tag `postgres:17.11` foi
republicada depois da DEPLOY-01 (o índice atual da tag difere); o digest fixado é o da imagem já auditada e usada em
todas as campanhas anteriores, ainda resolvível no registry. Obtenha uma imagem ausente com
`docker pull <referência-com-digest>`.

Se o daemon não resolver o DNS do registry (falha intermitente do Docker Desktop observada), um caminho que não altera
configuração global é copiar o índice completo com `skopeo copy --all docker://<ref>@sha256:<digest> oci-archive:img.tar:<tag>`
e carregá-lo com `docker load -i img.tar`, aplicando a tag com `docker tag`.

### 2.1. Cadeia de suprimentos e condições para novos builds

A instalação completa do frontend havia registrado oito avisos de dependências (um crítico e sete moderados), que não
foram preservados. A investigação da DEPLOY-02 consultou a base OSV e o endpoint de advisories do registro npm enviando
**somente** ecossistema, nome público e versão (491 pares únicos extraídos de uma cópia isolada do `package-lock.json`,
que tem 502 entradas: 445 `dev`, 2 `devOptional`, 37 opcionais e 18 de produção).

| Advisory | Pacote | Severidade | Dependência | Build | Runtime | Parecer |
|---|---|---|---|---|---|---|
| GHSA-ghv9-86vm-4v8m | `cross-spawn@7.0.6` | crítica | `eslint` → `cross-spawn` (dev) | não aplicável | não aplicável | afeta somente Windows; ausente do runtime e de `.next` |
| GHSA-g3hv-75wg-m249 | `minimatch@10.2.6` | moderada | `@typescript-eslint/typescript-estree` (dev) | não aplicável | não aplicável | padrão vem de configuração do desenvolvedor; ausente do runtime e de `.next` |

Não é possível atribuir os oito avisos históricos aos dois advisories atuais (a base mudou). A inaplicabilidade ao build e
ao runtime das imagens foi observada **somente** na plataforma Linux (`linux/amd64`), nos caminhos inspecionados (`.next` e
`node_modules` de runtime da imagem) e no instantâneo arquivado de 2026-12-01; ela **não** afirma ausência geral de
vulnerabilidades. **Nenhum `npm audit fix`, atualização ou alteração de `package.json`/lockfile foi feita.**

| Ação | Decisão |
|---|---|
| Reutilização das imagens aprovadas (`deploy01-r1`, `deploy01`) | Liberada localmente |
| Novos builds manuais | Condicionados a nova consulta de advisories autorizada imediatamente antes do build, plataforma controlada e registro de proveniência |
| Automatização de builds | Bloqueada |
| Publicação de imagens | Bloqueada |

A atualização e a validação da cadeia ESLint (`cross-spawn` ≥ 7.1.0, `minimatch` ≥ 11.0.1) pertencem a uma tarefa própria,
anterior a qualquer automação.

### 2.2. Verificação das imagens

```bash preparar
# 1. As imagens preparadas devem existir localmente com a identidade esperada (a stack nunca baixa nem constrói).
verificar_imagens
```

## 3. Redes

| Rede | Serviços | Tipo |
|---|---|---|
| `entrada` | `proxy` | bridge (única com saída para fora; sem ACME nem chamadas externas) |
| `http_app` | `proxy`, `web`, `api` | `internal: true` |
| `http_identidade` | `proxy`, `keycloak` | `internal: true`, IPAM privado (`DEMO_IDENTITY_PROXY_SUBNET`), IP fixo do proxy |
| `db_app` | `api`, `app-postgres` | `internal: true` |
| `db_identidade` | `keycloak`, `identity-postgres` | `internal: true` |

O proxy ganha, em `http_app`, os aliases `portal.prehospitalar.test` e `identidade.prehospitalar.test`: `web` e `api`
alcançam a **mesma origem HTTPS** usada pelo navegador, sem emissor alternativo nem validação de TLS desabilitada. O
Keycloak confia nos cabeçalhos `X-Forwarded-*` **somente** do IP do proxy em `http_identidade`
(`KC_PROXY_TRUSTED_ADDRESSES`). Os nomes das redes e dos volumes recebem o prefixo do projeto Compose.

Verifique a colisão de sub-redes antes de usar outra faixa:
`docker network inspect $(docker network ls -q) --format '{{.Name}} {{range .IPAM.Config}}{{.Subnet}} {{end}}'`.

## 4. Portas

Duas publicações, ambas do `proxy`, somente em `127.0.0.1` (TCP): `127.0.0.1:8443 → proxy:8443` (HTTPS local) e
`127.0.0.1:8081 → proxy:8081` (HTTP do portal cidadão, `DEMO_CIDADAO_HTTP_PORT`, que deve diferir de `DEMO_HTTPS_PORT`;
o launcher recusa a inicialização do proxy se coincidirem). O listener `8081` responde `503` até a habilitação efetiva do
ingresso remoto (seção 25). Nenhuma porta de `api`, `web`, bancos ou Keycloak (inclusive a de
gerenciamento `9000`) é publicada. Não publique em `0.0.0.0`, IP de rede local, domínio, túnel ou VPS nesta etapa.

## 5. Volumes

`app_data` e `identity_data`, nomeados e isolados pelo projeto Compose (`<projeto>_app_data`, `<projeto>_identity_data`).
Não há volumes externos. **Alterar o nome do projeto seleciona outros volumes, vazios**, e exige nova preparação (o
guard recusa clusters inexistentes). Não use `docker compose down -v` como operação cotidiana: ele remove os dados.

## 6. Configuração pública

`infra/demo/.env.example` lista os parâmetros **públicos** (hosts, porta, sub-rede, imagens, nomes de bancos e papéis).
O arquivo real fica em `<DEMO_STATE_DIR>/.env`, fora do checkout. O estado (`.env`, certificados, segredos e referências
de identidade dos clusters) é exclusivo de cada projeto.

## 7. Segredos

Os segredos ficam em `<DEMO_STATE_DIR>/secrets` (arquivos `0640`, diretório `0750`), montados **somente leitura** e
separados por serviço; nenhum é incorporado a imagem, ao Compose ou ao Git.

| Serviço | Mecanismo |
|---|---|
| PostgreSQL | `POSTGRES_PASSWORD_FILE` (papel administrativo); papel proprietário separado, sem `SUPERUSER`, `CREATEROLE` nem `CREATEDB` |
| API | `SPRING_CONFIG_IMPORT=configtree:/run/secrets/` com o secret montado como arquivo `spring.datasource.password`: o Spring lê o arquivo e o expõe como **propriedade** de configuração; a senha **não** é variável de ambiente do processo JVM (sem `DB_PASSWORD`) |
| Next.js | `node --env-file=/run/secrets/bff_oidc_env` (somente `BFF_OIDC_CLIENT_SECRET`); `next start` permanece um único processo Node |
| Proxy e web (ingresso cidadão) | `ingresso-cidadao-launcher.sh` lê a prova interna de `/run/ingresso-cidadao/proxy-proof` (montagem dedicada, somente leitura) e a exporta no ambiente do processo final; veja a seção 25 |
| Keycloak | `keycloak-launcher.sh` converte `KC_DB_PASSWORD_FILE` em `KC_DB_PASSWORD` e faz `exec` do `kc.sh` |

> **Compose secrets não é um cofre criptografado.** Usuários privilegiados do host e do daemon Docker acessam os
> arquivos e o ambiente dos processos. No Docker Desktop (virtiofs) a propriedade dos arquivos aparece como a do
> usuário do contêiner, então o `DEMO_SECRET_GID` (`group_add`) só é necessário em um daemon nativo, **não validado
> aqui**. Provedores externos permanecem desabilitados (`GROQ_TRANSCRICAO_ENABLED`, `TRANSCRICAO_HTTP_ENABLED`,
> `GEMINI_ESTRUTURACAO_ENABLED`, `BFF_TRANSCRICAO_ENABLED` = `false`; `NEXT_TELEMETRY_DISABLED=1`), sem chaves de IA.

### 7.1. Geração dos segredos

```bash preparar
# 2. Segredos aleatórios (um arquivo por segredo; nada é impresso; recusa sobrescrever segredos existentes).
gerar_segredos
```

## 8. Certificados

CA e certificado **descartáveis** (validade curta), com SAN dos dois hosts. A chave privada da CA fica em
`ca-privada`, **fora de qualquer contêiner**. O Caddy recebe o certificado e a chave do servidor; Next.js e JVM
recebem somente a CA pública (`NODE_EXTRA_CA_CERTS` e um truststore PKCS12 criado por `keytool` em contêiner, sem Java
no host). **Não modifique a confiança global do sistema.**

```bash preparar
# 3. CA, certificado do servidor (SAN: portal e identidade) e truststore da JVM (recusa sobrescrever uma CA existente).
gerar_certificados
```

A senha `changeit` do truststore apenas protege a integridade de um arquivo que contém **somente a CA pública**; não é
uma credencial. Para renovar, gere novamente a CA/certificado e recrie `proxy`, `web` e `api`.

## 9. Preparação dos bancos

Cada cluster é **inicializado de forma explícita**, uma única vez, e sua identidade física (`system_identifier`) é
registrada **fora do volume**, em `referencias/<serviço>/system-identifier`. O serviço usa o guard
`infra/demo/proteger-postgres-app.sh` como `ENTRYPOINT`: a cada início (inclusive reinício automático da política
`unless-stopped`) ele confere o `PGDATA` esperado, a existência e o formato da referência e o `system_identifier`
lido por `pg_controldata`; qualquer divergência encerra com código 78 **antes** da escuta TCP e de qualquer
inicialização. O guard nunca cria nem sobrescreve a referência e nunca inicializa um volume vazio na operação
cotidiana. O mesmo guard protege os dois clusters (aplicação e identidade).

`preparar_clusters` exige volumes **novos** (inexistentes antes da inicialização) e referências ainda não registradas,
inicializa cada cluster pelo guard (`--inicializar`), registra a identidade física, sobe os dois bancos e cria os papéis
proprietários (sem `SUPERUSER`/`CREATEROLE`/`CREATEDB`; a senha segue por stdin, não por argumento).

```bash preparar
# 4. Inicialização explícita dos clusters (volumes NOVOS), registro da identidade física fora do volume e papéis.
preparar_clusters
```

## 10. Barreira JDBC

**Antes da primeira inicialização da API**, `barreira_jdbc novo` confirma, e qualquer divergência reprova:

1. o projeto Compose e o arquivo `infra/compose.demo.yaml` que criaram o contêiner;
2. contêiner único do serviço, volume `<projeto>_app_data` com as labels do projeto, montagens da referência e do guard
   (somente leitura) e `PGDATA`;
3. o destino JDBC efetivo da API (`demo config`): serviço `app-postgres`, porta `5432`, banco e usuário proprietário,
   sem overrides `SPRING_DATASOURCE_*`, `SPRING_FLYWAY_*`, `SPRING_JPA_*` nem `DB_PASSWORD`, e o secret único do configtree;
4. a porta não publicada e a rede `db_app` interna e do projeto;
5. a identidade física: guard, `pg_controldata` = referência externa = `pg_control_system()`, e o diretório de dados;
6. por TCP, **na mesma rede e com a mesma resolução de nomes da API**, em sessão somente leitura com o usuário da
   aplicação: banco, usuário, `system_identifier` do cluster verificado, endereço do servidor igual ao IP do contêiner
   próprio, ausência de privilégios administrativos e propriedade do banco;
7. **banco novo**: nenhuma tabela de usuário e nenhuma `flyway_schema_history`.

O modo `barreira_jdbc restaurado <backup>` (seção 20) **não** afrouxa o modo novo: exige o schema e o histórico Flyway
**idênticos** aos registrados no backup, as contagens exatas por tabela e a identidade física **do destino** (diferente da
origem). O bloco abaixo é informativo; `iniciar_api_primeira_vez` (seção 11) repete a barreira imediatamente antes de
subir a API e não a inicia se ela reprovar.

```bash preparar
# 5. Barreira JDBC (informativa; repetida automaticamente imediatamente antes da primeira inicialização da API).
barreira_jdbc novo
```

## 11. Bootstrap do Keycloak

Com o banco de identidade verificado e **vazio** (`barreira_identidade novo`) e o servidor permanente **comprovadamente
inativo** (`consumidores_inativos`),
`bootstrap_identidade` cria o administrador **temporário** pelo comando nativo (a senha segue por arquivo montado
temporariamente, lida pelo launcher na variável `KC_TEMP_ADMIN_PASSWORD`) e importa o realm versionado com
`--override false`. Não inicie o servidor permanente simultaneamente com operações offline. O nome
`KC_TEMP_ADMIN_PASSWORD` é deliberado: com `KC_BOOTSTRAP_ADMIN_PASSWORD` o Keycloak criaria por conta própria um segundo
administrador (`temp-admin`) ao inicializar o realm master.

Logo depois do `bootstrap-admin`, `registrar_temporario_inicial` grava o **ID** do `temp-bootstrap` em
`trabalho/admin-temporarios.autorizados` (uma linha `v2|<ID do daemon Docker>|<projeto>|<identidade física do cluster de identidade>|master|<ID>|temp-bootstrap`,
modo `600`, gravada no momento do bootstrap). A procedência é comprovada: o banco estava **vazio** (`barreira_identidade novo`) e passa a ter **exatamente um**
usuário, `temp-bootstrap`, com o atributo nativo `is_temporary_admin=true`. Esse registro é a autorização de exclusão desse ID
(seção 12.4). Se o registro falhar, o aviso `AVISO: o ID do temp-bootstrap NÃO foi registrado` é exibido e a exclusão dele
exigirá a confirmação explícita do ID.

```bash preparar
# 6. Administrador temporário (nativo) e importação do realm (sem sobrescrever o existente).
bootstrap_identidade
```

```bash preparar
# 7. Segunda barreira imediatamente antes da primeira inicialização da API e subida integrada (só se a barreira aprovar).
iniciar_api_primeira_vez
```

## 12. Provisionamento

`infra/demo/provisionar-identidade.sh` é o procedimento explícito e **idempotente** (requer `docker`, `jq` e `flock` no
host). Usa a Admin REST do Keycloak por um helper dentro do contêiner (as credenciais seguem por stdin, nunca por linha
de comando). Na ordem, ele:

1. valida o `.env` (parâmetros obrigatórios presentes e **não duplicados**) e confirma que o diretório de estado informado
   é o que o projeto em execução monta (uma cópia do estado é recusada);
2. adquire a **exclusão mútua** (veja abaixo) e a mantém durante toda a execução;
3. confirma projeto e contêineres, a identidade física do cluster de identidade (guard) e o **datasource efetivo** do
   Keycloak: `KC_DB_*` iguais ao `.env`, sem URL/propriedades/schema alternativos, comando `start`, rede `db_identidade`
   interna com somente os dois contêineres e, como prova positiva, conexões vivas do Keycloak no cluster verificado;
4. seleciona a credencial administrativa pela **autorização** (abaixo);
5. verifica, **sem alterar nada**, todo o estado conhecido: realm e tema, parâmetros de segurança e estado do cliente
   `pre-hospitalar-bff` (Authorization Code, PAR obrigatório, PKCE S256, ACR 2, sem implicit/password grant/service
   account), decisão sobre o segredo, papéis existentes e cada conta (ausente, esperada, parcial ou divergente). Qualquer
   divergência interrompe **antes da primeira escrita**;
6. aplica as mutações, conferindo cada uma: tema `apoio-profissional`; cliente BFF habilitado com callback e web origin
   exatos e o segredo do arquivo autorizado; contas sintéticas CENTRAL e REGULADOR (senha e TOTP pendente) e a conta
   **operacional**;
7. valida a autorização efetiva da conta operacional e, com `--remover-admin-temporario`, só então remove os
   administradores temporários do master **que tenham autorização de exclusão vinculada ao ID** (seção 12.4), declarando a
   remoção **somente** com a ausência confirmada (abaixo).

Em reexecução, o que já está correto é preservado (IDs, senhas, TOTP, papéis, segredo vigente). Uma conta com o marcador
do provisionamento (e-mail, nome e sobrenome sintéticos, habilitada) e **sem papéis** é tratada como execução interrompida
e retomada com os papéis exigidos, preservando ID, senha e credenciais, **depois** da prova de identidade (abaixo).
Qualquer outro estado divergente interrompe com diagnóstico, sem sobrescrita. Não há modo `force` nem redefinição
automática de senha. O progresso, sem segredos, fica em `<DEMO_STATE_DIR>/trabalho/provisionamento.log`.

**Ponto de entrada único e exclusão mútua.** O provisionamento online e a recuperação offline (`--recuperar-autoridade`,
seção 12.2) são **modos do mesmo script** e compartilham **o mesmo** `flock` não bloqueante sobre um arquivo **estável e
nunca removido**, `<estado canônico>/trabalho/provisionar-<ID do daemon Docker>-<projeto>.flock`, adquirido logo após a
validação do `.env` e do estado e **antes** de qualquer consulta administrativa, parada do servidor, credencial,
bootstrap, reconciliação ou remoção. A reconciliação da recuperação roda no mesmo processo, sem segunda aquisição; não há
opção ou variável que declare o lock como já adquirido. Um link simbólico para o estado converge para o mesmo arquivo;
uma cópia do estado é recusada antes do bloqueio. O mesmo arquivo (mesmo daemon, projeto de **destino** e diretório de
estado canônico) é adquirido por `trocar_para_restaurado` (seção 20.4): provisionamento, recuperação
e troca do mesmo ambiente são mutuamente exclusivos. O descritor é herdado pelos subprocessos: o bloqueio só é liberado
quando a execução **e** qualquer subprocesso administrativo local ainda vivo terminam (inclusive após `SIGKILL`, quando o
kernel o libera, sem remoção manual). A garantia vale para o mesmo host, o mesmo daemon Docker e o mesmo diretório de
estado canônico; **não** há exclusão distribuída entre hosts, e um contêiner já criado no daemon (por exemplo, um
`bootstrap-admin` em curso) não é encerrado pelo término do cliente.

**Sinais.** `SIGINT` e `SIGTERM` não iniciam novas operações: o processo termina depois do subprocesso em curso, com o
código 130 ou 143 (mantido mesmo que a limpeza ou o registro de progresso falhem), e o bloqueio é liberado somente então.
Encerrar o cliente **não garante** o cancelamento de uma requisição já recebida pelo Keycloak; reexecute o mesmo comando
para reconciliar o estado.

**Códigos de saída.** `0` sucesso; `1` falha, divergência ou **erro** ao abrir ou adquirir o lock; `2` uso; `75`
**somente** conflito: outro procedimento administrativo (provisionamento ou recuperação) do mesmo projeto em andamento no
mesmo daemon (nada foi alterado); `130`/`143` interrompido.

**Identidade antes de privilégios.** Nenhuma conta existente recebe papéis sem prova de identidade; correspondência de
nome, atributos sintéticos ou ausência de papéis não bastam. Para a conta operacional, o Keycloak autentica a credencial de
`secrets/operador-senha` (password grant de `admin-cli` com `scope=openid`, por dentro do contêiner) e o `id_token` da
**mesma** resposta precisa ter `sub` igual ao ID localizado pela Admin REST, `preferred_username`, emissor canônico e
audiência `admin-cli`; a sessão (`sid`) também precisa constar das sessões administrativas desse ID. (O access token de
`admin-cli` na 26.8.1 é *lightweight* e não traz `sub`.) A prova ocorre na verificação prévia, antes da primeira mutação,
e de novo imediatamente antes de cada concessão; uma conta criada na execução é localizada e provada antes do mapeamento.
Para `central-demo`/`regulador-demo` sem papéis, a prova só é possível com a matrícula TOTP pendente e sem OTP: o provedor
precisa aceitar a senha autorizada e responder `Account is not fully set up` (nenhum token é emitido antes da matrícula,
logo não há `sub`). Credencial recusada, vínculo divergente ou erro de transporte interrompem **sem** conceder papéis, sem
redefinir a senha, sem remover a conta e sem criar outra. Nenhum JWT fornecido pelo operador é aceito como prova.

**Remoção verificável dos temporários.** Com `--remover-admin-temporario` (implícito na recuperação), o inventário do
realm master é lido por SQL **somente leitura** (`default_transaction_read_only`) no cluster de identidade cujo
datasource foi provado, como um **array JSON** com ID, `username`, realm e o atributo nativo `is_temporary_admin` de cada
conta (tabelas `realm`, `user_entity` e `user_attribute`; o `bootstrap-admin` da 26.8.1 grava `is_temporary_admin=true`,
conferido no banco e na Admin REST). Um inventário vazio só é aceito como o array `[]`; saída vazia, nula, malformada ou
falha da consulta interrompem como estado não confirmado. **Identificação:** uma conta só é temporário quando tem um dos
nomes deste procedimento (`temp-admin`, `temp-bootstrap`, `temp-recuperacao-<carimbo UTC>`) **e** o atributo nativo
exatamente `true`; qualquer outra conta — inclusive uma conta comum com nome coincidente, um temporário com outro nome ou um
atributo ausente ou inválido — interrompe com diagnóstico (nome e ID), **antes** de qualquer exclusão e sem alterá-la.
**Autorização:** ser temporário **não** autoriza a exclusão. Cada conta só é excluída com autorização **vinculada ao seu ID**
(seção 12.4): registro de procedência do próprio procedimento, vinculado ao daemon, ao projeto, ao cluster e ao realm, ou
confirmação explícita do operador. A limpeza tem **duas fases**. **Fase 1 (validação integral, sem nenhum `DELETE`):**
confere o daemon, o contêiner e a identidade física do cluster de identidade, o realm master e as autorizações por ID,
autentica a autoridade e consulta pela Admin REST **todos** os alvos, conferindo ID, nome e atributo nativo de cada um.
Se qualquer temporário presente não tiver autorização, ou se **qualquer** consulta for rejeitada, divergir ou ficar
indeterminada, **nenhuma** conta é excluída, todas são preservadas e o procedimento interrompe informando nome e ID — a
limpeza não é declarada concluída. **Fase 2 (execução):** exclui somente os IDs validados na fase 1, a autoridade em uso
por último. Não há atomicidade entre as chamadas REST: uma falha **durante** a fase 2 pode deixar estado parcial,
reconciliável pela reexecução; o objetivo é apenas impedir exclusões quando a falha de pré-validação já era detectável. Temporários
autorizados e presentes: a credencial disponível precisa autenticar com o papel `admin` do master; recusa (`invalid_grant`)
significa "existe com credencial inválida" e **não** é tratada como exclusão — use a seção 12.2. O `DELETE` usa o ID
autorizado e validado na fase 1, a autoridade em uso por último (sua exclusão impede novas consultas por ela). A remoção só é declarada depois
de **novo inventário do banco** sem nenhum ID; um `DELETE` sem resposta ou com resposta perdida é reconciliado pelo banco
antes de qualquer conclusão (a reexecução do mesmo comando trata um ID autorizado já ausente como já removido). Nenhuma
tabela interna do Keycloak é alterada diretamente e nenhum hash ou semente é lido.

**Seleção da credencial administrativa.** A conta operacional só é usada se **autenticar e** tiver, efetivamente, os oito
papéis exigidos de `realm-management`. Uma autenticação válida **sem** esses papéis (por exemplo, conta criada e execução
interrompida antes da atribuição) não é autoridade. O administrador temporário `temp-bootstrap` (realm master) só é usado
quando a conta operacional for recusada ou não autorizada, `secrets/bootstrap-admin-senha` existir e o temporário
autenticar com o papel `admin` do master; erro de transporte ou indisponibilidade **nunca** leva a esse fallback, e nenhuma
conta de outro ambiente é tentada. Usar o temporário **não** dispensa a prova de identidade da conta operacional: uma conta
cuja senha não confere com `secrets/operador-senha` interrompe antes de qualquer escrita.

**Privilégios da conta operacional.** `operador-demo` reside no realm `pre-hospitalar` e recebe `manage-clients`,
`manage-realm`, `manage-users`, `query-clients`, `query-users`, `view-clients`, `view-realm` e `view-users`. Esses papéis
dão **administração ampla do realm da aplicação** (clientes, usuários, configurações e atribuição de papéis); **não** são
privilégios mínimos. A recusa de acesso ao realm master, verificada pelo provisionador, não demonstra, isoladamente, a
impossibilidade de autoatribuição de permissões dentro do realm. A delegação administrativa deve ser revista antes de
qualquer exposição externa (seção 24).

```bash preparar
# 8. Provisionamento e remoção dos administradores temporários (somente depois de validar a conta operacional).
provisionar_inicial
```

Contas sintéticas: `central-demo` (CENTRAL), `regulador-demo` (REGULADOR) e `operador-demo` (operação do realm). As
senhas estão em `secrets/usuario-*-senha` e `secrets/operador-senha`. O realm master fica **sem usuários**.

### 12.1. Interrupções e atomicidade

O provisionamento **não é atômico**: cada criação, configuração ou atribuição de papel é uma chamada independente. Após
uma interrupção (sinal, queda de transporte, falha do Keycloak), o estado pode ficar parcial; reexecute o mesmo comando,
que reconcilia o que já foi aplicado e retoma o que falta. Idempotência **não** é atomicidade: a reexecução converge, mas
não desfaz uma operação parcial. Uma divergência que não corresponda a um estado parcial identificável interrompe com
diagnóstico e exige análise. A única publicação local tratada como atômica é a da pendência de recuperação (seção 12.2),
por `rename` no mesmo filesystem, protegida contra interrupção do **processo**; não há `fsync` nem garantia validada
contra perda de energia ou falha do filesystem, e não há atomicidade entre o filesystem local e o Keycloak.

### 12.2. Recuperação administrativa (banco preservado)

Use quando não houver autoridade administrativa válida: a conta operacional perdeu a autorização (papéis removidos), foi
criada sem os papéis e o temporário já não existe, `secrets/bootstrap-admin-senha` está indisponível, ou um temporário
**existe** mas sua credencial foi perdida (o provisionador recusa a remoção nesses casos e aponta esta seção). A
recuperação é o modo `--recuperar-autoridade` do provisionador, executado **sob o mesmo lock** do provisionamento online
(um concorrente termina com `75` sem alterar nada). O procedimento **não** recria o realm, o banco nem o volume e
**não** substitui `secrets/bootstrap-admin-senha`:

1. adquire o lock e confere o estado, o arquivo Compose do projeto, o guard do cluster de identidade e o inventário
   estruturado do master (somente leitura); uma conta que não seja temporário (seção 12) interrompe sem alterar nada, e
   **todo** temporário presente precisa ter autorização de exclusão vinculada ao ID (seção 12.4) — caso contrário a
   recuperação **também** interrompe **antes** de qualquer alteração (sem criar autoridade, parar o Keycloak ou publicar
   pendência), listando nome e ID para a confirmação explícita;
2. prepara a **pendência**: um único diretório privado, `secrets/recuperacao.pendente/` (`conta` com o nome da autoridade
   **distinta** por tentativa, `temp-recuperacao-<carimbo UTC>`, e `senha`), montado por inteiro em um diretório temporário
   `secrets/.recuperacao-preparo.*` e **publicado por `rename`** no mesmo filesystem, nunca sobre uma pendência existente.
   Se já houver pendência válida, ela é **retomada**: nenhuma nova senha é gerada sobre uma operação ainda não esclarecida;
3. se essa autoridade ainda não existe: para o Keycloak, confirma **positivamente** sua inatividade (inclusive de
   execuções avulsas), cria a conta pelo mecanismo nativo `bootstrap-admin user` offline e confirma a criação **no banco**
   (na 26.8.1 o comando termina com `0` mesmo quando a conta já existe, sem alterá-la; por isso o nome é novo a cada
   tentativa e o código de saída não basta); a criação é registrada na pendência (marcador `criada`). Com a conta
   comprovadamente **ausente** imediatamente antes do bootstrap offline (Keycloak confirmado inativo), o marcador grava o
   **registro de procedência** (`v2|<daemon>|<projeto>|<cluster>|master|<ID>|<nome>`), que é a autorização de exclusão dessa
   autoridade e só vale no mesmo daemon, projeto, cluster de identidade e realm; sem essa procedência (marcador vazio —
   interrupção antes do registro, retomada com a conta já existente —, UUID puro de versão anterior ou registro de outro
   ambiente) nenhuma exclusão é inferida e o ID precisa ser confirmado explicitamente (seção 12.4). O login profissional fica indisponível durante a parada; o registro público
   continua;
4. **término confirmado antes de religar.** A presença da conta prova a **criação**, não o **término** do processo avulso
   (o encerramento do cliente Docker não encerra o contêiner no daemon). Por isso, imediatamente antes de **todo** início do
   Keycloak permanente pela recuperação — inclusive na retomada com a conta já existente —, o procedimento para o
   permanente (`compose stop keycloak`, que **não** encerra contêineres avulsos), confirma com a mesma interpretação de
   estados de `consumidores_inativos` que **nenhum** contêiner do serviço `keycloak` do projeto (permanentes e avulsos de
   `compose run`) está ativo, reconfere o contêiner e o guard do cluster de identidade e a presença da conta no banco. Um
   avulso `running`, `paused` ou em qualquer estado não comprovadamente inativo, ou uma consulta Docker com falha, mantém o
   Keycloak **parado**, preserva a pendência e não inicia outro bootstrap; nenhum contêiner é encerrado ou removido
   automaticamente. Reexecute o mesmo bloco depois do término efetivo do avulso;
5. religa o Keycloak, autentica a autoridade com a credencial pendente (só então ela é adotada) e executa, no mesmo
   processo, a verificação prévia completa, a **prova de identidade** da conta operacional, a reconciliação (somente os
   papéis exigidos, sem redefinir senha nem remover TOTP) e a validação da autorização efetiva;
6. remove, **somente se autorizados por ID** (seção 12.4), `temp-admin`, `temp-bootstrap` (inclusive um existente cuja
   credencial foi perdida) e os `temp-recuperacao-*`, pelos IDs, a autoridade em uso por último, e confirma no banco que o
   realm master ficou **sem usuários**; só então descarta a pendência (`rename` para `secrets/.recuperacao-descartada.*` e
   remoção). Com temporário não autorizado, nada é excluído e a pendência é preservada.

**Estados e retomada.** Os estados são derivados das verificações, sem máquina de estados persistente:

| Estado encontrado na reexecução | Tratamento |
|---|---|
| Sem pendência | Nova pendência (passo 2) |
| Resto `.recuperacao-preparo.*` (preparação não publicada) ou `.recuperacao-descartada.*` | Removido sob o lock: nunca foi usado por um bootstrap, ou foi renomeado só depois das pós-condições |
| Pendência válida, autoridade ausente, sem `criada` | Bootstrap com a **mesma** credencial (passo 3) |
| Pendência válida, autoridade presente | Retomada: término confirmado (passo 4), sem novo bootstrap |
| Redefinição explícita já aplicada (seção 12.3) | A credencial autorizada já autentica o ID: **não** é repetida |
| Pendência com `criada`, autoridade já ausente e master vazio (interrupção antes do descarte) | A pendência só é descartada depois de a **conta operacional** provar autoridade e o inventário confirmar a ausência |
| Pendência com `criada`, autoridade ausente e master com outra conta | Indeterminado: interrompe, pendência preservada |
| Pendência incompleta ou malformada | Indeterminado: interrompe sem alterar nem descartar nada |
| Pendência válida, autoridade presente e marcador `criada` **vazio**, em formato anterior (UUID puro) ou com procedência de **outro** ambiente | Retomada normal; a exclusão da autoridade exige `--autorizar-temporario <ID>` (a recuperação interrompe antes de alterar nada enquanto o ID não for confirmado); o registro não é migrado |
| Temporário sem autorização de exclusão (por exemplo, `temp-admin` de outra intervenção) | Preservado; nenhuma exclusão; interrompe com nome e ID (seção 12.4) |

Interrupção ou falha em qualquer passo: a pendência é preservada, o diagnóstico informa o estado, e a **reexecução do
mesmo bloco** retoma. Até a conclusão, a autoridade de recuperação pode permanecer ativa no master. Se a autoridade
pendente existir mas **recusar** a credencial pendente (estado não esclarecido), o procedimento interrompe; após análise,
descarte a pendência **explicitamente** (mova o diretório `secrets/recuperacao.pendente` para fora do estado) e reexecute:
uma nova autoridade distinta é criada; a anterior só é removida ao final se o seu ID for autorizado explicitamente
(`--autorizar-temporario <ID>`, seção 12.4), pois o registro de procedência saiu junto com a pendência (a recuperação
interrompe antes de alterar nada, listando o ID). Um segredo pendente perdido não é recuperável: a recuperação gera outra
autoridade.

**Pendência no formato anterior** (dois arquivos, `secrets/recuperacao-admin-senha.pendente` e
`trabalho/recuperacao-admin.pendente`, de uma versão anterior deste procedimento): o provisionador interrompe sem alterar
nem descartar nada. Reconcilie explicitamente, sem apagar arquivos que possam corresponder a uma autoridade ativa:

- **os dois arquivos existem**: confira que a conta registrada consta do master ou que nenhum bootstrap foi executado e
  publique-os no formato atual (`mkdir secrets/recuperacao.pendente.manual`, mova a senha para `…/senha` e o nome para
  `…/conta`, depois `mv -T secrets/recuperacao.pendente.manual secrets/recuperacao.pendente`, com `umask 027`); reexecute;
- **somente a senha**: a versão anterior registrava o nome **antes** de qualquer bootstrap, logo nenhuma autoridade foi
  criada com ela; mova a senha para fora do estado e reexecute;
- **somente o nome**: a versão anterior removia a senha primeiro no descarte, depois da remoção verificada; confira no
  diagnóstico que a conta registrada não consta do master e mova o arquivo para fora do estado.

**Limites.** A exclusão mútua (`flock`) vale para os procedimentos deste documento no mesmo host, daemon e estado; não
impede comandos Docker executados deliberadamente fora deles (por exemplo, um `docker start` manual entre a verificação e
o início). Ver também a seção 12.1.

Uma conta operacional com papéis **divergentes** (alguns, mas não os esperados) ou com marcador diferente **não** é
corrigida automaticamente. Credencial da conta operacional perdida: seção 12.3.

```bash recuperar-admin
# Recuperação de autoridade administrativa sobre o banco de identidade preservado (sessão com os blocos "funcoes").
recuperar_autoridade_admin
```

### 12.3. Credencial perdida da conta operacional

Se a conta `operador-demo` existe com o marcador correto, mas `secrets/operador-senha` não autentica, o provisionador
interrompe **antes** de qualquer escrita, informando o ID localizado, e **nunca** redefine a senha sozinho. A recuperação é
uma ação explícita sobre esse ID, executada sob o mesmo lock e somente com autoridade temporária (`temp-bootstrap` com
credencial válida ou o modo de recuperação). O ID informado precisa ser o ID localizado e a credencial autorizada precisa
estar comprovadamente recusada. Se a credencial autorizada **já autentica** o ID informado (prova por `id_token` e `sid`),
a redefinição já foi aplicada — por exemplo, numa execução interrompida antes da limpeza do master — ou é desnecessária:
ela **não** é repetida e a reexecução do **mesmo comando** prossegue até a remoção dos temporários. A senha da conta passa a ser a de
`secrets/operador-senha` e o bloqueio temporário da proteção contra força bruta é limpo **somente para esse ID** (o realm
bloqueia a conta após 5 falhas, e o bloqueio recusa até a senha correta; o diagnóstico do provisionador informa quando a
conta está bloqueada); ID, TOTP e demais credenciais e contas são preservados; em seguida a identidade é provada e só
então os papéis faltantes são atribuídos. É um **modelo** (substitua `<ID-confirmado>` pelo ID do diagnóstico):

```bash
sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" --recuperar-autoridade --redefinir-senha-operador <ID-confirmado>
```

Limites: a operação substitui a credencial de senha da conta por uma conhecida pelo estado da demonstração; não recupera a
senha anterior e não se aplica a `central-demo`/`regulador-demo` (rotação manual, seção 21). Se a conta estiver
temporariamente bloqueada pela proteção contra força bruta na retomada, a credencial autorizada é recusada e a redefinição
(com o mesmo valor autorizado) e a limpeza do bloqueio desse ID são reaplicadas.

### 12.4. Autorização de exclusão dos administradores temporários

A exclusão de um administrador do realm master exige autorização **vinculada ao ID exato**, neste daemon Docker, neste
projeto, no cluster de identidade verificado (identidade física) e no realm `master`. Não há autorização por nome, prefixo,
carimbo ou atributo. Fontes (qualquer outra conta é **preservada**):

1. **Procedência registrada.** O `temp-bootstrap` da preparação inicial (registrado por `registrar_temporario_inicial`, seção
   11) e a autoridade `temp-recuperacao-*` criada pela própria recuperação (o registro fica no marcador `criada` da
   pendência, só quando a conta estava comprovadamente **ausente** imediatamente antes do bootstrap offline). Ambos usam o
   registro `v2|<ID do daemon>|<projeto>|<identidade física do cluster>|master|<ID da conta>|<nome>`, gravado **no momento** da
   operação autorizada e conferido campo a campo contra o ambiente efetivo antes de valer. Registros de **outro** daemon,
   projeto, cluster ou realm, registros do formato anterior (sem o daemon, `v1`, ou UUID puro na pendência) e registros
   incompletos **não** autorizam nada, **não** são migrados automaticamente e são sinalizados no diagnóstico (a restauração
   lógica preserva UUID e nome, mas não a procedência); um registro malformado interrompe sem alterar nada.
2. **Confirmação explícita do operador**, para contas sem registro — ambientes preparados antes desta versão, um
   administrador temporário legítimo criado por **outra** intervenção ou uma interrupção antes do registro do ID: confirme o
   ID no cluster verificado (o diagnóstico do provisionador lista nome e ID; a consulta abaixo é somente leitura) e informe
   `--autorizar-temporario <ID>` (repetível; vale **somente** para aquela execução e só se o ID constar do realm master do
   cluster verificado).

```bash
# Modelo (sessão com os blocos "funcoes"): lista as contas do realm master (ID e nome) sem alterar nada.
demo exec -T -e PGOPTIONS='-c default_transaction_read_only=on' identity-postgres \
  psql -U "$(param DEMO_IDENTITY_DB_ADMIN_USER)" -d "$(param DEMO_IDENTITY_DB_NAME)" -Atq -c \
  "select u.id, u.username from user_entity u join realm r on r.id = u.realm_id where r.name = 'master' order by u.username"
```

```bash
# Modelo (substitua <ID-confirmado> por cada ID conferido): remoção com autorização explícita.
sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" --remover-admin-temporario --autorizar-temporario <ID-confirmado>
```

Se existir temporário **sem** autorização, o procedimento não exclui **nenhuma** conta (evita exclusões parciais), informa a
divergência e **não** declara a limpeza concluída; o realm master permanece com usuários até a decisão do operador. Uma
conta cujo nome não é de um temporário deste procedimento (ou sem o atributo nativo) continua interrompendo o procedimento e
**não** pode ser autorizada por esta opção: investigue-a. Um ID autorizado que já não consta do inventário é tratado como já
removido (reexecução após resposta perdida). Antes do primeiro `DELETE`, **todos** os alvos autorizados são consultados pela
Admin REST (seção 12); uma consulta rejeitada ou indeterminada em qualquer alvo impede **todas** as exclusões.

Cobertura validada (DEPLOY-02-R5): em Keycloak 26.8.1 real, com dados sintéticos, a consulta do segundo alvo rejeitada ou
indeterminada resultou em **zero** `DELETE` (a versão anterior já excluía o primeiro); com todas as consultas aprovadas a ordem
efetiva foi `GET A, GET B, DELETE A, DELETE B`, a autoridade por último; registros de outro daemon, projeto, cluster ou realm
(no registro do bootstrap e na pendência), do formato anterior e com marcador vazio **não** autorizaram nada; o registro
completo foi aceito; a resposta perdida de um `DELETE` foi reconciliada pela reexecução; e o bootstrap, a recuperação e a
reexecução idempotente funcionaram com o registro v2. A falha **durante** a fase 2 foi exercitada apenas com a resposta
perdida do primeiro `DELETE`.

## 13. Ativação do TOTP

A matrícula TOTP usa o **fluxo nativo** do Keycloak: no primeiro login de `central-demo` ou `regulador-demo`, a página
do Keycloak exige a configuração do autenticador (escaneie o QR Code com um aplicativo TOTP e informe o código). A
partir daí cada login exige **senha e TOTP**. A credencial TOTP vive no banco de identidade e **sobrevive** a
reexecuções do provisionador, à recriação dos contêineres e à restauração. Não registre sementes nem QR Codes.

## 14. Inicialização cotidiana

Com imagens, bancos, segredos, TLS e identidade preparados, a stack inteira sobe com **um único comando**, precedido da
checagem somente leitura do ingresso cidadão (`subir_stack`, definida nos blocos `bash funcoes`):

```bash
export DEMO_RUNTIME_DIR="$HOME/.local/state/pre-hospitalar/demo"   # o diretório de estado desta stack
PROJETO=pre-hospitalar-demo
subir_stack -d --wait --no-build --pull never    # = conferir_ingresso_cidadao + demo up (seção 25.4)
```

`conferir_ingresso_cidadao` roda **antes** de o Compose recriar qualquer serviço e recusa, sem alterar nada, o estado cujo modelo
efetivo tenha portas HTTPS e cidadã inválidas (fora de 1024-65535) ou iguais, ou cujo diretório
`<DEMO_STATE_DIR>/secrets/ingresso-cidadao` não exista, não seja um diretório ou não seja legível e atravessável. O motivo: o
`proxy` e o `web` montam esse diretório com `create_host_path: false`, e um `up` que os recrie sem ele **falha e derruba o
HTTPS local**, inclusive com o ingresso remoto desabilitado. O diretório **pode estar vazio** (ingresso remoto desabilitado); a
checagem nunca o cria nem altera segredos ou permissões. Em estados anteriores à DEPLOY-03.3-A, crie-o explicitamente antes
(seção 25.4). O `docker compose … up` direto, sem `subir_stack`, é equivalente, mas **não** executa a checagem.

Use **sempre o mesmo projeto, arquivo e `.env`** nas operações posteriores. `--no-build --pull never` consome somente
as imagens já preparadas. Tempos observados (uma execução local, imagens locais): primeira subida integrada ≈ 27 s;
subida cotidiana a partir de contêineres parados ≈ 22 s e após `down` (sem `-v`) ≈ 32 s. O `up --wait` retorna
com erro se algum serviço não ficar saudável (inclusive o Keycloak), sem que isso signifique falha do registro público.

## 15. Endereços de acesso

| Uso | URL |
|---|---|
| Portal e registro público | `https://portal.prehospitalar.test:8443/` |
| Acesso profissional | `https://portal.prehospitalar.test:8443/profissional` |
| Emissor OIDC (descoberta) | `https://identidade.prehospitalar.test:8443/realms/pre-hospitalar/.well-known/openid-configuration` |
| Callback registrado | `https://portal.prehospitalar.test:8443/api/profissional/auth/callback` |
| Ingresso HTTP do portal cidadão (destino futuro de um túnel; **não** é endereço de navegador) | `http://127.0.0.1:8081/`: responde `503` até a habilitação efetiva (seção 25) |

Os nomes `*.prehospitalar.test` **não existem em DNS público**. Para um navegador **descartável**, sem alterar DNS nem a
confiança global, use um `HOME` e um perfil próprios, registre a CA somente no NSS desse `HOME` e resolva os hosts por
regra do navegador (sem opções de ignorar erros de certificado):

```bash
H="$DEMO_RUNTIME_DIR/trabalho/navegador"; mkdir -p "$H/home/.pki/nssdb" "$H/perfil"
certutil -d "sql:$H/home/.pki/nssdb" -N --empty-password
certutil -d "sql:$H/home/.pki/nssdb" -A -n ca-demo -t "C,," -i "$DEMO_RUNTIME_DIR/ca/ca.pem"
env -i PATH="$PATH" HOME="$H/home" XDG_CONFIG_HOME="$H/home/.config" XDG_CACHE_HOME="$H/home/.cache" \
  brave-browser --user-data-dir="$H/perfil" \
  --host-resolver-rules="MAP portal.prehospitalar.test 127.0.0.1, MAP identidade.prehospitalar.test 127.0.0.1" \
  https://portal.prehospitalar.test:8443/
```

(O nome do executável varia: `chromium`, `google-chrome` etc. Editar `/etc/hosts` e instalar a CA no sistema são
alterações **globais** que esta documentação não realiza.)

Superfície da identidade na borda: somente o fluxo OIDC do realm da aplicação (descoberta, autorização, PAR, token,
JWKS, `login-actions` de autenticação/ação obrigatória/reinício e recursos estáticos do tema). Console de administração,
Admin REST, realm `master`, conta, health, métricas e demais rotas respondem `404` gerado pelo Caddy.

## 16. Health checks

| Serviço | Verificação | Observação |
|---|---|---|
| `app-postgres`, `identity-postgres` | `pg_isready` por TCP (`127.0.0.1:5432`) | Indica que o servidor aceita conexões. **Não** prova autenticação do papel proprietário, privilégios, schema nem capacidade de escrita |
| `api` | HTTP `401` em `GET /api/v1/ocorrencias` anônimo (via `bash` e `/dev/tcp`) | Indica que o servidor HTTP responde e que a cadeia de segurança recusa o anônimo. **Não** prova Flyway, Hibernate, conexão ao banco nem escrita: valide-os pelos registros (Flyway V1–V3) e por um registro de teste |
| `web` | `GET /` por Node | Indica que o Next.js responde; não prova a disponibilidade da API nem do Keycloak |
| `keycloak` | `/health/ready` na porta privada `9000` | Indica prontidão do servidor; **não** prova que um login real (senha e TOTP) funciona e pode ficar `healthy` por instantes após a perda do banco |
| `proxy` | HTTPS local (`wget`, CA confiável por `SSL_CERT_FILE`, host resolvido por `extra_hosts`) | |

A disponibilidade real de **gravação** só é demonstrada por um registro concluído (HTTP `201` com o identificador
conferido no banco); a de **autenticação**, por um login completo com senha e TOTP.

Não há Spring Boot Actuator nem geração periódica de ocorrências. O Docker **não reinicia** um contêiner apenas por estar
`unhealthy`; a política `unless-stopped` reinicia contêineres que **saem**. Falhas de configuração, de health check e de
recuperação estão em "Resolução de problemas".

Endurecimento: `no-new-privileges`, `cap_drop: ALL` (os bancos recebem somente `CHOWN`, `DAC_OVERRIDE`, `FOWNER`,
`SETGID`, `SETUID`, exigidos pelo entrypoint oficial), sistema de arquivos somente leitura para `api`, `web` e `proxy`
(com `tmpfs` para `/tmp`, para o cache do Next.js e para o armazenamento do Caddy), Caddy não privilegiado em porta alta,
`SIGTERM` com janela de encerramento por serviço, sem `privileged` e sem socket Docker.

## 17. Logs

```bash
docker compose --env-file "$DEMO_RUNTIME_DIR/.env" -p pre-hospitalar-demo -f infra/compose.demo.yaml logs --no-color --tail 100 <serviço>
```

Os registros usam `json-file` com rotação (`10m` × 3). O **log de acesso do Caddy**, nos dois ingressos (local e
cidadão), remove por inteiro `request>headers`, `resp_headers` e `request>uri` (a URI e todos os cabeçalhos, inclusive
cookies, `Authorization`, `Set-Cookie`, `Referer`, `Location`, a chave de idempotência e a prova interna), porque o callback
e o PAR carregam `code`, `state` e `request_uri` e as requisições cidadãs podem carregar dados do cidadão; permanecem
método, status, duração, host, endereço remoto e o identificador do logger. O logger padrão (erros e mensagens do
Caddy, nível `INFO`) aplica o mesmo filtro, e `debug`, `trace`, `verbose_logs` e `log_credentials` não são usados. Essa
sanitização vale **somente** para os registros do Caddy; os registros da
API, do Next.js, do Keycloak e do PostgreSQL seguem a configuração própria de cada aplicação e não foram revisados para
todos os caminhos de erro. Não use `set -x` nem preserve `docker inspect`/`docker compose config` completos em
evidências. O Keycloak mantém a senha do banco no ambiente do **próprio** processo (o launcher a exporta como
`KC_DB_PASSWORD`); a API a recebe como propriedade Spring lida do arquivo montado, sem variável de ambiente. Usuários
privilegiados do host e do daemon leem ambos.

## 18. Reinicialização e ciclo de vida

Use as funções `demo` e `subir_stack` dos blocos `bash funcoes`, com `PROJETO=pre-hospitalar-demo`. Toda operação que possa recriar o `proxy` ou o `web` (`up` após atualização, `--force-recreate`, mudança de variáveis do ingresso cidadão) deve passar por `subir_stack`.

| Operação | Comando | Efeito |
|---|---|---|
| Estado | `demo ps` | |
| Parar | `demo stop` | mantém contêineres, redes e volumes |
| Iniciar | `demo start` | reaproveita os mesmos contêineres |
| Reiniciar | `demo restart [serviço]` | **não reaplica** alterações do modelo Compose |
| Recriar | `subir_stack -d --force-recreate --wait --no-build --pull never` | contêineres novos, volumes preservados; confere antes o diretório da prova e as portas (seção 14) |
| Atualização controlada de configuração | edite o `.env`/arquivo e rode o comando cotidiano (`subir_stack`, seção 14) | só `up -d` recria o que mudou, depois da checagem do ingresso cidadão |
| Derrubar | `demo down` | remove contêineres e redes; **preserva** os volumes |
| Nova subida | comando cotidiano (seção 14) | |

**Nunca** use `down -v` como rotina. Quando o `web` reinicia, o processo Node é novo e as **sessões em memória são
perdidas**: cada profissional precisa se autenticar novamente com senha e TOTP; o registro público não é afetado.
Alterar `BFF_CIDADAO_REMOTE_ENABLED`, `BFF_CIDADAO_REMOTE_ORIGIN` ou a prova interna exige **recriar o `proxy` e o
`web` juntos** (`restart` não reaplica o ambiente) e, depois, **testar os dois consumidores** (seção 25.5). Em
parada global, o `stop` completo levou ≈ 1,5 s e o `down` ≈ 3 s (observados).

## 19. Backup

Backup **lógico** com `pg_dump -Fc` (mesma versão principal 17) dos dois bancos. Para formar um par **coerente**,
`fazer_backup` confere o destino dos dois clusters (seção "Funções operacionais"), suspende os escritores (`api` e
`keycloak`), gera os dois dumps e o `origem.json` e os religa. O `origem.json` registra, sem segredos: projeto, bancos,
papéis proprietários, volumes, identidade física de cada cluster, versão do `pg_dump`, histórico Flyway, contagens por
tabela e, da identidade, realms, clientes da aplicação, IDs das contas e contagens de credenciais. Registra também o bloco
`oidc`, somente com campos **públicos**: realm, client ID, porta, emissor, origem pública e callback efetivos da origem
(modelo Compose) e, do cliente `pre-hospitalar-bff` no banco, habilitação, redirect URIs, web origins e `frontendUrl` do
realm (nenhum segredo do cliente). Uma origem com configuração OIDC incoerente é recusada antes do backup. O `SHA256SUMS` cobre
**exatamente** `app.dump`, `identidade.dump` e `origem.json` e só é escrito depois do sucesso de todos os dumps; um backup
com falha fica em `<carimbo>.incompleto` e não é utilizável. **O backup da identidade é material sensível** (contém
hashes de senha, credenciais TOTP e o segredo do cliente): proteja-o e não o inclua em evidências compartilháveis.

```bash backup
# Backup coerente dos dois bancos (sessão com os blocos "funcoes", DEMO_RUNTIME_DIR e PROJETO do ambiente). Define B.
fazer_backup
```

O backup restaura o conjunto **mais** o arquivo `secrets/bff-oidc.env` e as senhas das contas (`secrets/usuario-*-senha`,
`secrets/operador-senha`), que acompanham a identidade. Papéis exigidos: o administrativo (executa o `pg_restore`) e o
proprietário (`DEMO_APP_DB_OWNER` / `DEMO_IDENTITY_DB_OWNER`) já existentes. Agendamento, retenção e cópia externa **não**
estão implementados.

## 20. Recuperação

Sempre **primeiro em destino isolado**, nunca sobre o volume original e nunca com backups de ambientes preexistentes:
projeto Compose **distinto** (novos volumes), novo diretório de estado (CA, TLS e segredos de banco próprios), clusters
inicializados de novo (**identidade física própria**, que **não** reaproveita a referência da origem) e papéis
compatíveis. Copie para o novo estado somente `bff-oidc.env` e as senhas das contas. Como o realm restaurado guarda o
callback e a origem com a porta de origem e a autoria das avaliações registra o emissor (com host e porta), o ambiente
restaurado usa a **mesma** porta pública e os mesmos hosts — o projeto de origem é parado (sem `down -v`) **somente
depois** de o destino ser aprovado, na troca controlada (seção 20.4). Informe `PORTA_HTTPS` com a porta da origem
(`jq -r .oidc.porta "$B/origem.json"`): o bloco abaixo assume `8443` quando a variável está vazia, e a barreira OIDC recusa
um destino com outra porta **antes** de parar a origem; um destino preparado com a porta errada exige reconfiguração
deliberada do seu `.env` (`DEMO_HTTPS_PORT`) antes da troca. Uma restauração representa o estado **do backup**, não
necessariamente o último estado da origem: dados gravados depois do backup não são recuperados.

### 20.1. Pré-condições verificadas antes de qualquer `pg_restore`

`restaurar_par` só inicia a primeira restauração depois de aprovar **todas** as verificações abaixo, para os **dois**
backups e os **dois** destinos; a reprovação de qualquer uma impede as duas restaurações:

- `validar_backup`: `SHA256SUMS` presente, com exatamente três entradas bem formadas (`app.dump`, `identidade.dump`,
  `origem.json`) e checksums conferidos em modo estrito; `origem.json` com os campos e formatos esperados;
- `validar_destino_restauracao`: projeto diferente do de origem; nenhuma restauração anterior neste destino; `api` e
  `keycloak` **comprovadamente inativos** (`consumidores_inativos`); destino efetivo dos dois clusters conferido (projeto, contêiner, arquivo Compose,
  volume, montagens, rede, guard e identidade física); identidade física **diferente** da origem; banco e papel
  proprietário iguais aos do backup; cada dump pertencente ao banco correspondente (`pg_restore -l`); bancos **vazios**;
  papel proprietário existente, sem privilégios administrativos e dono do banco.

Cada restauração usa `--exit-on-error --single-transaction` e é registrada em `trabalho/restauracao.estado`.

### 20.2. Procedimento

Em uma **nova sessão**, a partir da raiz do repositório, cole os blocos `bash funcoes` e então:

```bash restaurar
# 1. Destino isolado: OUTRO projeto, OUTRO estado e OUTRA sub-rede; a MESMA porta pública da origem.
ORIGEM_ESTADO="${ORIGEM_ESTADO:-$HOME/.local/state/pre-hospitalar/demo}"   # estado do ambiente de origem (somente leitura)
ORIGEM_PROJETO="${ORIGEM_PROJETO:-}"                                         # OBRIGATÓRIO: projeto de origem a interromper na troca (confirmação explícita)
B="${B:-}"                                                                   # diretório do backup de origem (backups/<carimbo>)
export DEMO_RUNTIME_DIR="${DEMO_RUNTIME_DIR:-$HOME/.local/state/pre-hospitalar/demo-restauracao}"
PROJETO="${PROJETO:-pre-hospitalar-restauracao}"
PORTA_HTTPS="${PORTA_HTTPS:-8443}"
SUBREDE="${SUBREDE:-10.213.78.0/24}"
IP_PROXY="${IP_PROXY:-10.213.78.10}"
umask 077
validar_backup "$B"
preparar_estado
verificar_imagens
gerar_segredos
copiar_identidade_da_origem "$ORIGEM_ESTADO"
gerar_certificados
preparar_clusters
```

```bash restaurar
# 2. Restauração dos dois bancos, somente após validar os dois backups e os dois destinos. Consumidores permanecem parados.
restaurar_par "$B"
```

```bash restaurar
# 3. Validação do destino SEM efeito sobre a origem; troca controlada (a origem confirmada só é parada depois da aprovação do
#    destino, a parada é confirmada e o destino é revalidado antes de subir); depois, o provisionador deve só preservar.
validar_restaurado "$B"
trocar_para_restaurado "$B" "$ORIGEM_ESTADO" "$ORIGEM_PROJETO"
provisionar_restaurado
```

Os blocos são **modelos** com parâmetros: defina `ORIGEM_ESTADO`, `ORIGEM_PROJETO` e `B` com os valores reais antes de
colá-los. O provisionador deve responder "preservado" para o tema, o cliente e as três contas. Não execute o bootstrap nem a
importação do realm em um destino de restauração. Um `pg_restore` sobre banco **não vazio** já é recusado pela
pré-condição; se ocorrer, falha explicitamente (`already exists`) e, por usar transação única, não altera o banco. Nenhuma
sessão em memória é recuperada. Na validação da DEPLOY-02, a restauração em projeto isolado recuperou ocorrência,
avaliação, autoria, histórico Flyway, realm, contas, cliente e TOTP; um registro feito **depois** do backup não foi
recuperado (o RPO é o intervalo entre backups).

### 20.3. Restauração parcial

Os dois `pg_restore` são independentes e **não** formam uma transação distribuída: a aplicação pode ser restaurada e a
identidade falhar. Nesse caso `restaurar_par` retorna `3`, registra `PARCIAL` em `trabalho/restauracao.estado` e mantém os
consumidores parados; `validar_restaurado`, `trocar_para_restaurado` (que **não** para a origem) e uma nova
`restaurar_par` **recusam** esse destino. Não restaure novamente sobre o banco preenchido, não inicie parcialmente a stack
e não use o projeto de origem. Caminho de recuperação:

1. preserve o destino parcial como está (para diagnóstico) e investigue a causa (`trabalho/restauracao.estado`, saída do
   `pg_restore`, integridade e origem do backup);
2. prepare **outro** destino autorizado (novo `PROJETO`, novo `DEMO_RUNTIME_DIR`, nova sub-rede) e repita a seção 20.2 com
   um backup validado;
3. somente depois de concluir a recuperação, e após conferir as labels `com.docker.compose.project` e
   `com.docker.compose.volume`, remova **manualmente e individualmente** os volumes do destino parcial
   (`docker volume rm <projeto>_app_data <projeto>_identity_data`, após `docker compose … -p <projeto> down` sem `-v`).
   Nada é removido automaticamente.

Rollback operacional: registre os IDs das imagens (seção 2), a versão deste arquivo Compose, o `Caddyfile`, a CA/TLS
do estado e as identidades físicas dos clusters; para voltar, restaure primeiro em destino isolado.

### 20.4. Troca de ambiente, falhas e recuperação manual

`validar_restaurado` não para nem inicia serviços e não altera os dados persistidos da origem nem do destino; ela cria
somente sondas e arquivos transitórios próprios (por exemplo, o contêiner `--rm` e o `pgpass` temporário da sonda JDBC, em
`trabalho/`). Confere a restauração completa (`restauracao.estado` não basta; as barreiras pós-restauração verificam o
estado **atual** dos dois clusters: histórico Flyway, contagens, realm, clientes, IDs das contas e credenciais), o backup,
a inatividade de `api`, `keycloak`, `web` e `proxy` do destino, o **ingresso cidadão do destino** (`conferir_ingresso_cidadao`:
portas HTTPS e cidadã válidas e distintas e diretório `secrets/ingresso-cidadao` existente, legível e atravessável, conforme o
modelo Compose efetivo; seção 25.4) e a **compatibilidade OIDC** (`conferir_oidc_restaurado`), sem iniciar o Keycloak do
destino:

- o modelo Compose **efetivo** do destino (`docker compose config`, não os nomes das variáveis): `KC_HOSTNAME` igual a
  `https://<host de identidade>:<porta>`, sem outros `KC_HOSTNAME_*` além de `STRICT=true` e `BACKCHANNEL_DYNAMIC=false`;
  emissor do BFF e da API iguais a `KC_HOSTNAME/realms/pre-hospitalar`; JWKS da API sob esse emissor; client ID do BFF e
  `authorized party` da API iguais a `pre-hospitalar-bff`; origem pública do BFF `https://<host do portal>:<porta>`; **exatamente
  duas** portas publicadas (a HTTPS local e a do ingresso cidadão), distintas, ambas em `127.0.0.1`/`tcp` e com destino igual à
  publicada, iguais às da configuração;
- os metadados `oidc` do backup (seção 19): realm, cliente, porta, emissor, origem pública e callback **idênticos** aos do
  destino; cliente da origem habilitado, com redirect URI igual ao callback, web origin igual à origem pública e sem
  `frontendUrl`;
- o cliente restaurado, lido por SQL somente leitura no cluster de identidade **verificado** do destino (`redirect_uris`,
  `web_origins`, `client.enabled`, `realm_attribute`), idêntico ao registrado no backup.

Configuração ausente, divergente ou indeterminada (falha de consulta, resposta nula, modelo indisponível) recusa o destino.
**Backups sem o bloco `oidc`** (anteriores a esta versão) ou com o bloco incompleto não têm a origem presumida nem
reconstruída: a troca automatizada não se aplica; faça um novo backup da origem (que precisa estar acessível para a troca)
e restaure-o. A barreira comprova a **compatibilidade de configuração**; ela não garante, antes de o destino subir, que um
login real funcione (isso é verificado depois, seção 16).

**Exclusão mútua da troca.** `trocar_para_restaurado` só decide e executa sob um `flock`
não bloqueante no arquivo estável `<estado canônico>/trabalho/provisionar-<ID do daemon Docker>-<projeto de destino>.flock`
— o **mesmo** do provisionador (seção 12) —, nunca removido nem substituído, adquirido **antes** de qualquer verificação ou
leitura. Todas as pré-condições são **revalidadas dentro** da região crítica. O bloqueio permanece até o fim do comando
Compose (`stop` ou `up`) e do registro do resultado em `troca.estado`; o descritor é herdado pelos subprocessos, de modo que
uma interrupção da sessão (`SIGINT`, `SIGTERM` ou `SIGKILL`) **não** o libera enquanto um subprocesso local ainda estiver
ativo. **Isso não prova que uma operação de parada ou de subida já enviada ao daemon terminou.** Uma execução concorrente é
recusada com o código `75`: **não** modifica `troca.estado` e **não** executa `stop`, `start` ou `up`, embora a preparação
do arquivo de lock possa alterar os metadados dele; reexecute depois do término da outra. Caminhos alternativos para o mesmo
estado (por exemplo, um link simbólico) convergem para o mesmo arquivo pelo caminho canônico. A garantia vale para o mesmo
host, daemon e estado do **destino**; não cobre comandos Docker executados fora destes procedimentos, nem recuperações de
destinos **diferentes** que compartilhem a mesma origem (ver a restrição operacional abaixo).


`trocar_para_restaurado` executa, nesta ordem, e cada etapa impede a seguinte se falhar:

1. `validar_restaurado` (destino aprovado, inclusive o ingresso cidadão do destino e a compatibilidade OIDC; uma falha aqui, como o
   diretório `secrets/ingresso-cidadao` ausente no destino, ocorre **antes** de qualquer parada da origem);
2. identificação inequívoca da origem: o projeto informado em `ORIGEM_PROJETO` (confirmação explícita) é o registrado no
   backup e difere do destino; o `.env` de `ORIGEM_ESTADO` pertence a esse estado; as identidades físicas registradas no
   estado de origem são as do backup; os dois volumes de dados existem com as labels do projeto de origem; existe
   **exatamente um** contêiner de cada um dos seis serviços (listagem vazia ou ambígua recusa), criado por este arquivo
   Compose, e os bancos montam as referências desse estado e os volumes esperados; a **geração do `proxy` da origem** é determinada
   pela configuração **efetiva do contêiner** (`geracao_proxy_origem`: `entrypoint` e montagem da prova), nunca pelas portas
   publicadas nem pelo `.env`: **legada** = sem `entrypoint` e sem a montagem de `/run/ingresso-cidadao`; **atualizada** =
   `entrypoint` `/bin/sh /opt/demo/ingresso-cidadao-launcher.sh` **e** montagem `bind` somente leitura de `/run/ingresso-cidadao`.
   Qualquer outra combinação (indicadores inconsistentes) ou falha da inspeção recusa a origem. Cada geração aceita
   **somente o seu** conjunto de publicações (`publicacoes_aceitas_origem`, derivado da configuração efetiva da origem:
   `.env` da origem e modelo Compose, com `DEMO_HTTPS_PORT` e `DEMO_CIDADAO_HTTP_PORT` válidas e distintas e portas do modelo
   coerentes com elas): **(a) origem legada**, somente o HTTPS local (`127.0.0.1:<HTTPS>→<HTTPS>/tcp`); **(b) origem
   atualizada**, o HTTPS local e o ingresso cidadão dedicado (`127.0.0.1:<HTTPS>→<HTTPS>/tcp` e
   `127.0.0.1:<CIDADÃ>→<CIDADÃ>/tcp`). Assim, um proxy atualizado **sem** a publicação cidadã **não** é aceito como legado, e um
   proxy legado cujo `.env` já foi atualizado é tratado como legado. Cada vínculo é conferido por IP de publicação,
   protocolo, porta publicada e porta de destino. O conjunto autorizado **não** é deduzido da quantidade de portas: IP
   diferente de `127.0.0.1` (inclusive vazio ou `0.0.0.0`), porta adicional ou inesperada, protocolo divergente, porta de
   destino incorreta, vínculo ausente, publicação duplicada em outro IP ou configuração ambígua ou inconsistente recusam a
   origem **antes** de qualquer parada;
3. **registro do par**, antes da primeira parada, em `trabalho/troca.estado` (arquivo com modo `600`; linha `inicio … formato=r4`
   e linha `par {…}`, sem credenciais): ID do daemon Docker; **origem** (projeto, estado, IDs dos seis contêineres, volumes,
   identidades físicas e publicação); **destino** (projeto, estado, volumes, IDs dos contêineres e identidades físicas dos dois
   clusters, conferidos por `conferir_destino_pg`); identidade do backup (diretório e SHA-256 do `SHA256SUMS`). O registro é
   relido; se não confirmar, a origem não é parada. Os contêineres da origem e do destino precisam ser os **permanentes** do
   Compose (labels efetivas `com.docker.compose.oneoff=False` e `container-number=1`): um contêiner avulso (`compose run`) com
   as mesmas labels de projeto e serviço **não** substitui um serviço permanente;
4. parada da origem (`stop`, sem remover nada) e confirmação **positiva** de que os seis serviços da origem estão inativos;
5. revalidação do destino (inclusive o ingresso cidadão e a compatibilidade OIDC);
6. **autorização de subida do destino**: a linha `subida do destino: AUTORIZADA <carimbo>` é gravada em `trabalho/troca.estado`
   **e relida antes** do `up`. Se a gravação ou a leitura falhar, o `up` **não** é executado (a origem permanece parada e
   preservada);
7. subida do destino (`up -d --wait`); só então a etapa `restaurado-iniciado` é registrada.

**Fronteira da subida do destino.** O `up -d --wait` inicia `api`, `web`, `proxy` e `keycloak` **antes** de a saúde global
ser confirmada: com o Keycloak não saudável (ou diante de um tempo esgotado, de uma resposta perdida ou da interrupção do
processo), o comando pode retornar erro enquanto a API, o BFF e o proxy já aceitam ocorrências no destino. Uma falha de
subida **não é prova** de ausência de escritas. A linha `subida do destino: AUTORIZADA` registra apenas a **intenção** de subir
o destino; ela é somente acrescentada (nunca apagada nem retrocedida por uma nova tentativa) e não comprova nem exclui
escritas no destino.

O andamento fica em `trabalho/troca.estado`. Consequências das falhas (em todas, **nenhum** procedimento deste documento
inicia ou religa a origem; ver a recuperação manual controlada abaixo):

- destino rejeitado (inclusive OIDC incompatível ou ingresso cidadão do destino inválido) ou origem não identificada: a origem **não** é parada pelo procedimento, o
  destino **não** sobe e nenhum volume é alterado;
- parada falhou ou não foi confirmada, ou revalidação reprovada: o destino **não** sobe; a origem pode estar parcialmente
  parada, e uma operação de parada pode ainda estar em curso no daemon mesmo depois de o cliente Docker ter terminado;
  trate o estado como **indeterminado** (recuperação manual controlada);
- autorização de subida não registrada: o destino **não** sobe; a origem fica parada e preservada;
- falha, tempo esgotado ou resultado indeterminado do `up` **depois** do registro da autorização: o destino **pode** ter
  aceitado escritas; os dois ambientes e os volumes são preservados; nada é parado, iniciado ou removido pelo procedimento.

O procedimento **não** oferece retorno à origem: não há função, opção ou sequência que execute `start` ou `up` na origem
diante de uma troca interrompida, falha ou indeterminada. O encerramento do cliente Docker e a liberação do `flock` não
comprovam que uma operação de parada terminou no daemon, de modo que religar a origem de forma automatizada poderia
sobrepor-se a uma parada ainda em execução. Não há rollback, sincronização de bancos nem reconciliação automática de
ocorrências.

**Recuperação manual controlada.** Qualquer falha ou interrupção da troca exige **intervenção administrativa**. Não há
recuperação automática, e este documento não promete ausência de perda de dados nem disponibilidade contínua. Na ordem:

1. **Interrompa** novas operações de troca e de recuperação concorrentes (inclusive de outros destinos que usem a mesma
   origem), até o encerramento da tentativa.
2. **Identifique inequivocamente** os projetos, os volumes e os clusters envolvidos (par registrado em
   `trabalho/troca.estado`, rótulos Compose, identidades físicas dos clusters e porta publicada).
3. **Preserve integralmente os dois ambientes**: não use `down -v`, não remova contêineres, volumes ou o
   `trabalho/troca.estado`.
4. **Consulte o estado registrado** (`trabalho/troca.estado`) **e o estado efetivo** dos contêineres
   (`docker compose … ps`, `docker ps -a`, `docker inspect`) dos dois projetos.
5. **Resolva operações pendentes ou indeterminadas no Docker Engine** antes de qualquer retomada. Isso abrange a **parada da
   origem**, a **inicialização do destino** (`up`) e qualquer operação que possa continuar no daemon depois de o cliente
   Docker ter terminado: verifique, por exemplo, os eventos do daemon (`docker events`) e processos `docker compose`,
   `docker stop` ou `docker start` ainda ativos no host. **Uma observação isolada de `running` ou `exited` não prova que uma
   operação anterior terminou.** Se não for possível estabelecer um estado seguro, **mantenha a recuperação suspensa**.
6. **Verifique a possibilidade de escritas posteriores no destino** (a linha `subida do destino: AUTORIZADA`, contêineres
   `api`/`proxy`/`web`/`keycloak` do destino existentes ou em execução, registros novos nos bancos do destino).
7. **Preserve os dados**: mantenha intactos os volumes e os dados dos dois ambientes, além do `trabalho/troca.estado`. O
   backup da seção 19 **não** deve ser usado nesta etapa, pois esse procedimento pode religar a API e o Keycloak. Se for
   necessário produzir backups para a reconciliação, exige-se um procedimento **específico** que não inicie escritores
   (API, Keycloak ou qualquer outro serviço) nem altere os dados persistidos; este documento **não** o fornece. Se não for
   possível realizar esse backup com segurança, **mantenha a recuperação suspensa**.
8. **Reconcilie os dados** quando houver possibilidade de divergência (por exemplo, comparando as ocorrências do destino com
   o backup da origem): as ocorrências gravadas no destino não são levadas à origem por nenhum procedimento, e ligar uma
   origem defasada as tornaria inacessíveis ao operador.
9. Somente depois, e mediante **decisão administrativa explícita** com confirmação das pré-condições acima, considere uma
   retomada. **Se não for possível estabelecer um estado operacional seguro, mantenha a recuperação suspensa.**

Este documento **não** apresenta comando de reinicialização como solução para uma parada indeterminada.

**Restrição operacional: uma única recuperação por vez para cada ambiente de origem, desde a preparação até a conclusão ou o
encerramento explícito e seguro da tentativa.** A restrição inclui recuperações direcionadas a projetos de destino
**diferentes**. O `flock` descrito acima protege operações locais associadas ao **destino**; ele não oferece coordenação
distribuída nem exclusão global por origem, e nenhum outro mecanismo de lock foi implementado.

Cobertura validada (DEPLOY-02-R4 e R5, anteriores à retirada do retorno): em Docker real, com dados sintéticos, um destino
aceitou uma ocorrência (HTTP 201, UUID persistido) enquanto o `up -d --wait` falhava por tempo esgotado (Keycloak ainda não
saudável). Em harness determinístico, a gravação da autorização falha → sem `up`; a troca concorrente foi recusada sem `stop`
ou `up` enquanto o bloqueio estava retido; um link simbólico para o estado convergiu para o mesmo arquivo; e a interrupção
(`SIGINT` ao grupo de processos e `SIGKILL` da sessão) não liberou o bloqueio enquanto o subprocesso local estava ativo. As
disputas entre `stop` e `up` reais e a interrupção foram exercitadas somente em harness. A DEPLOY-02-R6 retirou o retorno
automatizado (`retornar_a_origem`) e as verificações que o amparavam; as coberturas acima que o envolviam deixaram de se aplicar.


## 21. Rotação de credenciais

| Credencial | Procedimento |
|---|---|
| Senha do papel proprietário (aplicação ou identidade) | Gere o novo valor em `secrets/*-db-password`; altere o papel (`ALTER ROLE … PASSWORD`) com o SQL por **stdin** no serviço do banco; recrie o consumidor (`demo up -d --force-recreate --no-deps api` ou `keycloak`) |
| Senha administrativa do PostgreSQL | O arquivo só é lido na **primeira** inicialização do cluster; para alterar a senha de um cluster existente use `ALTER ROLE` e atualize o arquivo |
| Segredo do cliente BFF | **Antes de qualquer alteração**, com `DEMO_RUNTIME_DIR` e `PROJETO` definidos (seção 14), execute `conferir_ingresso_cidadao`; se recusar, **interrompa**: nada deve ser alterado (nem `secrets/bff-oidc.env`, nem a credencial do cliente no Keycloak, nem o `web`) até corrigir a causa, em geral o diretório `secrets/ingresso-cidadao` ausente (seção 25.4). Só então escreva o novo valor em `secrets/bff-oidc.env` e execute `sh infra/demo/provisionar-identidade.sh --projeto <projeto> --rotacionar-segredo-bff` (única forma de redefinir o segredo; sem a opção, a divergência interrompe); recrie `web` com `subir_stack -d --force-recreate --no-deps web`, que repete a checagem imediatamente antes da recriação (um `up` direto a ignora) |
| CA e certificado TLS | Repita a seção 8 em um novo diretório (ou substitua os arquivos de `ca` e `tls`) e recrie `proxy`, `web` e `api`; renove também a confiança do navegador descartável |
| Senhas das contas sintéticas e da operacional | **Não automatizado** (limitação); exige a Admin REST/console com credencial administrativa. Credencial **perdida** da conta operacional: recuperação explícita da seção 12.3 |

## 22. Resolução de problemas

| Sintoma | Causa provável | Ação |
|---|---|---|
| `up` falha com `Defina DEMO_…` | `.env` incompleto | Compare com `infra/demo/.env.example` |
| Contêiner de banco sai com código 78 e `guard[...]: RECUSADO` | Volume inexistente/diferente, referência ausente ou divergente | **Não** apague a referência para "passar". Confirme o projeto e o volume; para um volume novo, faça a preparação explícita (seção 9) |
| `pool overlaps with other one on this address space` | Sub-rede já usada | Escolha outra faixa em `DEMO_IDENTITY_PROXY_SUBNET` e `DEMO_IDENTITY_PROXY_IP` |
| Porta `8443` ocupada | Outro processo/projeto publicando | Pare-o; a porta é a do emissor registrada no realm |
| Porta `8081` ocupada | Outro processo/projeto publicando | Pare-o ou defina outra `DEMO_CIDADAO_HTTP_PORT` (>= 1024 e diferente de `DEMO_HTTPS_PORT`; do contrário o proxy sai com código `78`) |
| `subir_stack` recusa com `diretório da prova ausente…` (ou `up` direto falha com `bind source path does not exist: …/secrets/ingresso-cidadao`) | Estado anterior à DEPLOY-03.3-A, sem o diretório da prova interna | Crie o diretório **antes** do `up` (seção 25.4). `subir_stack` recusa **antes** de recriar qualquer serviço; um `up` direto sem o diretório recria o `proxy`, falha e deixa o ingresso local indisponível até o diretório existir |
| `ingresso-cidadao: modo remoto desabilitado (…)` nos registros do `proxy` ou do `web` | Condição de habilitação ausente ou inválida (flag, origem ou prova); o motivo, sem valores, é informado | Esperado enquanto o ingresso estiver desabilitado; para habilitar, corrija a causa e recrie os dois serviços (seção 25.5) |
| Navegador: `ERR_CERT_AUTHORITY_INVALID` | CA não registrada no perfil descartável | Importe `ca/ca.pem` no NSS do `HOME` do navegador (seção 15) |
| Login mostra "O serviço de identidade está indisponível" | Keycloak parado/não saudável | `demo ps`, `demo logs keycloak`, aguarde `healthy` (a primeira checagem leva até ≈ 2 min) |
| `Já existe um login em andamento neste navegador` | Cookie de transação de um login abandonado | Conclua o login, aguarde alguns minutos ou limpe os cookies do perfil descartável |
| Após `logout`, o formulário do Keycloak só pede a senha | O logout é **local**; o SSO do Keycloak permanece (RP-Initiated Logout adiado) | Use "Reiniciar login" do formulário |
| API `healthy`, mas registros falham (`504`/`503`) | O health check é HTTP, não prova o banco | Verifique `app-postgres`. Um `504` **não garante** que a gravação não ocorreu: confira a ocorrência no painel profissional ou no banco autorizado **antes** de decidir reenviar (seção 23) |
| Falha de DNS ao baixar imagens | Docker Desktop sem resolução intermitente | Repita; como contingência, `skopeo` (seção 2) |
| `provisionar-identidade.sh` interrompe com "divergente" ou "não corresponde" | Estado diferente do esperado | Leia o diagnóstico, corrija a causa (não há `force`) |
| `provisionar-identidade.sh` ou `trocar_para_restaurado` terminam com código `75` ("outro procedimento administrativo ou troca … em andamento") | Outro procedimento (provisionamento, recuperação ou troca) do mesmo projeto de destino em andamento (ou um subprocesso dele ainda ativo) | Nenhum `stop`, `start` ou `up` foi executado e `troca.estado` não foi modificado (o arquivo de lock pode ter metadados alterados). Aguarde o término; **não** remova o arquivo `.flock` (o bloqueio é liberado pelo kernel) |
| "erro ao adquirir a exclusão mútua" ou "não foi possível abrir o arquivo de exclusão mútua" (código `1`) | Falha local (permissão, arquivo inválido, `flock` indisponível); **não** é conflito | Corrija a causa; nada foi alterado |
| `provisionar-identidade.sh` termina com `130`/`143` | Interrompido por sinal | Reexecute o mesmo comando para reconciliar (seção 12.1); na recuperação, a pendência é retomada (seção 12.2) |
| Provisionador: "conta operacional sem autoridade e administrador temporário indisponível" | Conta operacional sem os papéis e sem `temp-bootstrap` | Recuperação administrativa (seção 12.2) |
| Provisionador: "administrador temporário … EXISTE, mas a credencial disponível foi recusada" ou "presentes … sem credencial disponível" | Temporário com credencial perdida ou divergente; a remoção **não** foi declarada | Recuperação administrativa (seção 12.2) |
| Provisionador: "autoridade administrativa inesperada no realm master" ou "administrador temporário não relacionado" | Conta do master que não é temporário autorizado: sem o atributo nativo `is_temporary_admin=true` (por exemplo, conta comum com nome coincidente) ou com nome fora deste procedimento | Investigue a conta (nome e ID no diagnóstico); nenhuma conta do master foi criada ou removida e ela é preservada |
| Provisionador: "inventário do realm master malformado ou indeterminado" ou "consulta … indisponível" | Consulta somente leitura com falha ou resposta vazia, nula ou malformada | Corrija a causa e reexecute; nada é tratado como inventário vazio |
| Recuperação: "operação offline do Keycloak … ativa ou com término não confirmado" | Contêiner avulso do serviço `keycloak` (por exemplo, um `bootstrap-admin` cujo cliente perdeu a resposta) ainda ativo, pausado ou com estado não confirmado | Keycloak mantido parado e pendência preservada. Acompanhe o avulso (`docker ps -a --filter label=com.docker.compose.oneoff=True`), **não** o remova sem análise e reexecute o mesmo bloco depois do término |
| Recuperação: "pendência … no formato anterior" ou "incompleta ou indeterminada" | Pendência de versão anterior ou diretório `secrets/recuperacao.pendente` sem `conta`/`senha` válidas | Nada foi alterado nem descartado; siga a seção 12.2 |
| `validar_restaurado`/troca: "OIDC do destino … difere da origem preservada no backup" | Porta, host ou emissor do destino diferentes da origem (por exemplo, destino preparado com `8443` para origem em outra porta) | Origem **não** parada. Reconfigure deliberadamente o `.env` do destino (seção 20) e valide de novo |
| `validar_restaurado`/troca: "metadados OIDC do backup ausentes, incompletos" ou "cliente … restaurado … diferente" | Backup anterior a esta versão, origem não provisionada ou cliente restaurado divergente | Faça um novo backup da origem com esta versão e restaure-o (seção 20.4) |
| `trocar_para_restaurado`: "a autorização de subida do destino NÃO foi registrada" | Falha ao gravar ou reler `trabalho/troca.estado` imediatamente antes do `up` | O destino **não** subiu; origem parada e preservada; corrija a causa (permissões, espaço) e siga a recuperação manual controlada (seção 20.4); nenhum retorno automatizado existe |
| Provisionador: "exclusão NÃO autorizada para: …" | Temporário presente sem autorização de exclusão vinculada ao ID (por exemplo, `temp-admin` de outra intervenção, ambiente anterior a esta versão, interrupção antes do registro do ID) | Todas as contas foram **preservadas** e nada foi excluído. Confirme o ID e use `--autorizar-temporario <ID>` (seção 12.4) ou mantenha a conta |
| Provisionador: "registro de autorizações de exclusão malformado" | Linha inválida em `trabalho/admin-temporarios.autorizados` | Nada foi alterado; corrija ou remova a linha inválida (o arquivo só guarda IDs já criados) e reexecute |
| Provisionador: "exclusão NÃO autorizada … registro(s) de autorização sem procedência comprovada … IGNORADO(S)" | Registro do formato anterior (sem o daemon) ou de outro daemon, projeto, cluster ou realm; marcador `criada` vazio ou com UUID puro | Nada foi excluído. Confirme o ID no cluster verificado e use `--autorizar-temporario <ID>` (seção 12.4); o registro não é migrado |
| Provisionador: "validação: … NENHUMA conta foi excluída" | A fase 1 da limpeza não conseguiu confirmar um alvo pela Admin REST (rejeitado, divergente, ausente ou indeterminado) | Nenhuma exclusão foi iniciada; reexecute o mesmo comando depois de conferir o Keycloak (seção 12) |
| Provisionador: "credencial autorizada … foi recusada pelo provedor: identidade não confirmada" | Senha da conta operacional diverge de `secrets/operador-senha` | Nenhum papel foi concedido; seção 12.3 |
| `trocar_para_restaurado` recusa ou falha | Destino rejeitado, origem não identificada, parada falha/parcial ou subida falha | Leia `trabalho/troca.estado` e o diagnóstico; siga a seção 20.4. Toda falha ou interrupção exige recuperação manual controlada (seção 20.4); não há retorno automatizado, e um estado de parada indeterminado não autoriza religar a origem. Se a falha ocorreu **depois** de `subida do destino: AUTORIZADA`, o destino pode ter aceitado escritas |
| `RECUSADO: …` em um bloco do documento | Pré-condição reprovada; a operação **não** foi executada | Leia o diagnóstico; as etapas seguintes também recusam até a causa ser corrigida |
| `restaurar_par` termina com código `3` (`RESTAURAÇÃO PARCIAL`) | Uma restauração concluída e a outra revertida | Não inicie nem reutilize o destino; siga a seção 20.3 |

## 23. Limitações conhecidas

- Demonstração local de **um único nó**; sem alta disponibilidade, sem monitoramento nem alertas, sem agendamento de
  backup e sem cópia externa. Sessões **em memória**: perdidas ao reiniciar o `web` (uma única instância Node).
- **Registro público e idempotência.** O backend aceita `Idempotency-Key` de forma **opcional**; **sem** a chave, o registro
  continua **não idempotente** (repetir o `POST` cria outra ocorrência). A **PWA atual** envia **uma chave por tentativa lógica**
  (UUID v4) e preserva o corpo JSON da tentativa; um resultado indeterminado (inclusive `504` por tempo esgotado, que **não
  significa** ausência de gravação: com o banco indisponível, a requisição pode ser concluída pela API **depois**, observado na
  DEPLOY-02) oferece o reenvio **manual** da mesma tentativa, com a mesma chave e o mesmo corpo, e a interface comunica a
  incerteza ("A ocorrência pode ter sido registrada; verifique antes de tentar novamente."). **Não há reenvio automático.**
  A tentativa existe **somente em memória**: ao **recarregar ou fechar a página** a chave e o corpo se perdem, e um novo envio
  usa **outra** chave, sem proteção contra duplicidade. A idempotência vale apenas para a repetição da mesma tentativa e
  **não garante** "no máximo uma vez": o resultado de uma tentativa pode permanecer **indeterminado**, inclusive porque o
  prazo do BFF não cancela a transação Java. Na demonstração local controlada, confira a ocorrência no painel profissional ou
  no banco autorizado antes de decidir iniciar uma nova tentativa, sabendo que uma consulta imediata sem resultado **não**
  garante que uma gravação tardia deixou de ocorrer. A confirmação inequívoca do resultado e a perda da tentativa após
  recarregar ou fechar a página são requisitos anteriores à exposição externa desse fluxo (seção 24).
- O Keycloak em modo `start` (não otimizado) repete a etapa de *augmentation* do Quarkus a cada início (≈ 12 s observados,
  mais ≈ 5 s de inicialização), o que explica o `up --wait` de cerca de 30 s.
- O health check da API não prova a conexão com o banco; o do Keycloak pode ficar `healthy` por instantes após a perda do
  banco de identidade (seção 16).
- O provisionamento não é atômico (seção 12.1) e a exclusão mútua vale somente para o mesmo host, daemon Docker e
  diretório de estado canônico. Os dois `pg_restore` da recuperação não formam uma transação distribuída (seção 20.3).
- A exclusão mútua da troca é a do **destino** (mesmo arquivo do provisionador): não cobre recuperações de
  destinos diferentes que compartilhem a mesma origem, e **não** há coordenação distribuída nem exclusão global por origem;
  admite-se **uma única recuperação por vez para cada ambiente de origem** (seção 20.4). Também não cobre comandos Docker executados fora dos procedimentos. A limpeza dos
  administradores temporários valida todos os alvos antes do primeiro `DELETE`, mas não é atômica: uma falha durante as
  exclusões pode deixar estado parcial, reconciliado pela reexecução.
- As confirmações de inatividade e a troca de ambiente valem para um ambiente operado somente por estes procedimentos:
  um comando Docker externo entre a verificação e a operação (por exemplo, `docker start` manual) não é impedido. A
  troca de ambiente não é atômica e não há retorno automatizado à origem: qualquer falha ou interrupção exige recuperação
  manual controlada (seção 20.4), com a origem possivelmente parada, a parada talvez ainda pendente no daemon e o destino
  possivelmente com escritas; não há sincronização de bancos nem reconciliação automática de ocorrências.
- A barreira OIDC anterior à troca comprova a compatibilidade de **configuração** (modelo Compose, cliente restaurado e
  metadados do backup); não antecipa todos os resultados de runtime. Backups sem metadados OIDC não são usados na troca
  automatizada.
- A identificação de administradores temporários depende do atributo nativo `is_temporary_admin` gravado pelo
  `bootstrap-admin` do Keycloak 26.8.1 (conferido nesta versão). A **exclusão** exige, além disso, autorização vinculada ao ID
  (seção 12.4), vinculada ao daemon, projeto, cluster e realm: ambientes preparados antes desta versão (registro sem o daemon),
  restaurados em outro ambiente ou com o registro incompleto exigem a confirmação explícita do ID (`--autorizar-temporario`);
  registros de procedência indeterminada não são migrados.
- A pendência de recuperação é publicada e descartada por `rename` (resistente à interrupção do processo); não há garantia
  validada contra perda de energia ou falha do filesystem.
- A prova de identidade de `central-demo`/`regulador-demo` sem papéis depende da resposta do Keycloak 26.8.1 para conta
  com matrícula TOTP pendente (`Account is not fully set up`); não há `sub` antes da matrícula.
- A conta operacional tem administração **ampla** do realm da aplicação (seção 12), não privilégios mínimos.
- Compose secrets e o `docker inspect` não substituem um cofre; o Docker Desktop mapeia a propriedade dos arquivos e o
  caso de daemon nativo (`DEMO_SECRET_GID`) **não foi validado**. A plataforma validada é `linux/amd64`; a validação
  multiplataforma pertence à DEPLOY-04.
- Contas sintéticas únicas por perfil; sem isolamento por instituição, central ou unidade (limitação funcional
  preexistente). A rotação das senhas das contas não é automatizada.
- Tema, realm versionado, Dockerfiles e código das aplicações não foram alterados nesta etapa. A cadeia ESLint tem dois
  advisories somente de desenvolvimento (seção 2.1).

## 24. Requisitos anteriores à exposição pública

Esta stack **não** está pronta para acesso externo. Antes de qualquer exposição são necessários, entre outros:
a conclusão das etapas DEPLOY-03.3-B e 03.3-C (seção 25.13),
proteção pré-login contra requisições cross-site e controle de admissão (DEPLOY-03), túnel/acesso remoto avaliado,
certificado emitido por uma CA reconhecida e domínio real (os `*.test` e a CA descartável não servem), gestão de segredos
em cofre com rotação, política e automação de backup com retenção e cópia externa testada, monitoramento e alertas,
revisão de limites de taxa, reavaliação da superfície do Keycloak, revisão da delegação administrativa da conta
operacional (seção 12), confirmação inequívoca do resultado do registro público e tratamento da tentativa perdida ao recarregar ou fechar a página (seção 23), atualização
controlada das dependências sinalizadas (seção 2.1), validação multiplataforma (DEPLOY-04) e uma avaliação formal de
segurança e privacidade. Nenhuma dessas
etapas foi antecipada aqui.

## 25. Ingresso remoto do portal cidadão (DEPLOY-03.3-A)

### 25.1. Estado e escopo

Esta seção descreve a **configuração** do ingresso HTTP dedicado ao portal cidadão (destino futuro de um túnel). Ela foi
implementada e validada **somente em laboratório descartável**, com *upstream* sintético: **não** houve build de imagem,
início da stack persistente, acesso a banco, login no Keycloak, migration nem túnel. O ingresso nasce **desabilitado** e,
mesmo habilitado, **não está apto para exposição**: faltam o inventário definitivo dos *assets* e a validação com a
imagem real (25.6) e as etapas 03.3-B e 03.3-C (25.13). **Exposição pública: não autorizada.**

A demonstração usa exclusivamente dados sintéticos, sem acionamento real do SAMU. A PWA continua sem login próprio; o
Basic Auth, quando houver, será aplicado somente na borda do túnel (03.3-C). Painel profissional, Keycloak, MFA, API Java
e bancos permanecem inacessíveis por esse ingresso, que responde `404` a qualquer coisa fora da lista positiva.

### 25.2. Topologia

| Ingresso | Publicação no host | Finalidade |
|---|---|---|
| HTTPS local | `127.0.0.1:8443` (`DEMO_HTTPS_PORT`) | Portal cidadão, área profissional e identidade (inalterado) |
| HTTP cidadão dedicado | `127.0.0.1:8081` (`DEMO_CIDADAO_HTTP_PORT`, opcional) | Portal cidadão em lista positiva; destino futuro do túnel |

Somente o `proxy` publica portas (`host_ip: 127.0.0.1`, `protocol: tcp`). O listener cidadão é HTTP/1.1 (`protocols h1`,
sem h2c), com `read_header` de 10 s (valor generoso para redes móveis; o prazo de leitura do corpo é o do BFF, 3 s) e
o proxy encaminha somente para `web:3000` na rede interna `http_app`. As redes, os usuários, o `read_only`, o `cap_drop`
e o `no-new-privileges` existentes foram preservados; o `proxy` ganhou apenas o grupo suplementar `DEMO_SECRET_GID` para
ler a prova (25.4).

### 25.3. Habilitação efetiva

`proxy` e `web` executam o **mesmo** `infra/demo/ingresso-cidadao-launcher.sh` (`/bin/sh`, `exec` do comando final
original, sem `eval` nem `source`). A habilitação efetiva exige, **cumulativamente**:

1. `BFF_CIDADAO_REMOTE_ENABLED` igual ao literal `true`;
2. `BFF_CIDADAO_REMOTE_ORIGIN` igual a `https://` + FQDN ASCII convencional em minúsculas: pelo menos dois rótulos de letras
   minúsculas, dígitos e hífen (sem hífen no início ou no fim), de até 63 caracteres, no máximo 253 no total, **último rótulo
   somente de letras** (mínimo de duas) e **nenhum rótulo `xn--`** (Punycode); **sem** porta, caminho, barra final,
   credenciais, query, fragmento, curinga, endereço IP ou forma numérica (`127.1`, `0x7f.1`, `2130706433`…). O
   launcher não implementa um *parser* genérico de URLs: restringe o formato para que **toda origem aceita seja também aceita
   pelo contrato do BFF** (`frontend/src/lib/ingresso-cidadao.ts`), sem que o Node a normalize para outra origem ou a rejeite
   (verificado na R1: nove origens aceitas pelo launcher, todas aceitas pelo BFF);
3. a prova interna: **exatamente** 64 caracteres hexadecimais **minúsculos**, lida de `/run/ingresso-cidadao/proxy-proof`, no
   arquivo **inteiro** (leitura única limitada a 66 bytes), com **no máximo uma quebra de linha final**. São rejeitados: segunda
   linha (inclusive vazia), conteúdo adicional, espaços, CR, maiúsculas, caracteres ou bytes inválidos (inclusive NUL, que um
   `read` do *shell* descartaria em silêncio; e `@` ou `#` literais, que não se confundem com a quebra de linha), comprimento
   diferente de 64 e arquivo vazio, ausente ou ilegível. Os bytes são validados em hexadecimal (`od`) a partir dessa única leitura,
   e é essa mesma sequência que se torna a prova (sem segunda leitura do arquivo).

Se qualquer condição falhar, o launcher exporta `BFF_CIDADAO_REMOTE_ENABLED=false`, remove origem, host derivado e prova do
ambiente (inclusive uma prova que tenha sido injetada como variável), registra **somente o motivo** (nunca valores) e inicia o
serviço normalmente: o listener cidadão responde `503` e o ingresso local segue funcionando. Quando habilita, exporta também
`BFF_CIDADAO_REMOTE_HOST` (o FQDN), usado pelo Caddy. O launcher recusa a inicialização (código `78`) se
`DEMO_CIDADAO_HTTP_PORT` for inválida, menor que 1024 ou igual a `DEMO_HTTPS_PORT`. Com configuração inválida, a habilitação
efetiva é sempre `false` (a decisão é única e vale para o `proxy` e o `web`).

Como o Compose entrega o mesmo `BFF_CIDADAO_REMOTE_ENABLED`/`BFF_CIDADAO_REMOTE_ORIGIN` (padrões `false` e vazio) e o mesmo
arquivo ao `proxy` e ao `web`, os dois chegam à mesma decisão. **Qualquer divergência de habilitação, origem ou prova entre
eles é bloqueio de ativação.** Para conferir sem imprimir a prova (tamanho e prefixo de 8 caracteres do SHA-256):

```bash
for s in proxy web; do
  echo "== $s"
  demo exec -T "$s" sh -c '
    tr "\0" "\n" </proc/1/environ | grep -E "^BFF_CIDADAO_REMOTE_(ENABLED|ORIGIN|HOST)="
    p="$(tr "\0" "\n" </proc/1/environ | sed -n "s/^BFF_CIDADAO_PROXY_PROOF=//p")"
    printf "prova: %s caracteres, sha256=%s\n" "${#p}" "$(printf %s "$p" | sha256sum | cut -c1-8)"'
done
```

### 25.4. Prova interna

A prova é um segredo de 32 bytes aleatórios (`openssl rand -hex 32`), **independente** de qualquer outro segredo,
armazenado **somente** em `<DEMO_STATE_DIR>/secrets/ingresso-cidadao/proxy-proof` (fora do repositório e das imagens), nunca
em argumentos de processo, em variáveis `NEXT_PUBLIC_` nem em arquivos versionados. A **geração e o uso reais pertencem à
etapa de ativação** (03.3-C); esta etapa usou apenas valores sintéticos.

| Item | Valor |
|---|---|
| Diretório `secrets/ingresso-cidadao` | modo `0750`, grupo igual ao de `DEMO_SECRET_GID` |
| Arquivo `proxy-proof` | modo `0640`, mesmo grupo |
| Montagem | dedicada (`/run/ingresso-cidadao`), somente leitura, `create_host_path: false`, no `proxy` e no `web` |
| `bff_oidc_env` | inalterado (carregamento `node --env-file` preservado) |

O diretório precisa **existir antes de qualquer `up`**, mesmo com o ingresso remoto desabilitado: novos estados o recebem de
`gerar_segredos` (seção 7.1); estados anteriores à DEPLOY-03.3-A devem criá-lo **explicitamente**, **vazio**, antes de recriar
a stack:

```bash
install -d -m 0750 "$DEMO_RUNTIME_DIR/secrets/ingresso-cidadao"   # estado anterior; o grupo é o do usuário que prepara o estado
```

Essa preparação **não** é feita pelos procedimentos (nada é criado automaticamente). Eles apenas a **exigem**:
`conferir_ingresso_cidadao` (chamada por `subir_stack`, seção 14) lê o modelo Compose efetivo e recusa, sem alterar nada, a subida
cotidiana, a recriação do `proxy` ou do `web` e a atualização da stack quando o diretório de origem da montagem
`/run/ingresso-cidadao` (idêntico no `proxy` e no `web`, `bind`, somente leitura, `create_host_path: false`) estiver ausente,
não for um diretório ou não for legível e atravessável, ou quando `DEMO_HTTPS_PORT` e `DEMO_CIDADAO_HTTP_PORT` não forem
portas válidas (1024-65535), distintas e idênticas às publicadas pelo `proxy`. Na recuperação, `validar_restaurado` executa a
mesma checagem para o **destino**, antes do `stop` da origem e novamente na revalidação posterior à parada (seção 20.4).

Sem o arquivo da prova, a stack sobe normalmente com o ingresso remoto desabilitado (compatível com estados anteriores).
A leitura por grupo (`0640` + `group_add`) **não foi validada em um daemon nativo**: no Docker Desktop a propriedade dos
arquivos aparece como a do usuário do contêiner (seção 7).

### 25.5. Ciclo de habilitação e desabilitação (procedimento previsto; não executado nesta etapa)

1. **Habilitar** (03.3-C, após a 03.3-B): gerar a prova com `umask 027` (`openssl rand -hex 32 > …/proxy-proof`, `chmod 640`),
   definir `BFF_CIDADAO_REMOTE_ENABLED=true` e `BFF_CIDADAO_REMOTE_ORIGIN=https://<fqdn>` no `.env`, recriar **juntos**
   `proxy` e `web` (`subir_stack -d --force-recreate --no-deps proxy web`, que confere antes o diretório da prova e as portas) e
   conferir a configuração efetiva (25.3).
2. **Testar os dois consumidores** depois de qualquer recriação: o ingresso local (POSTs cidadãos com
   `X-BFF-Proxy-Proof: local:…` e login profissional) **e** o remoto (listener `8081`). Recriar apenas um dos serviços
   deixa a configuração divergente: o BFF recusa por falha fechada (`403 INGRESSO_NAO_AUTORIZADO` ou `503 SERVICO_NAO_CONFIGURADO`).
3. **Desabilitar**: `BFF_CIDADAO_REMOTE_ENABLED=false` (ou remover o arquivo da prova) e recriar `proxy` e `web`; o listener volta
   a responder `503`. Gere uma **nova** prova a cada habilitação; descarte a anterior.
4. **Recriar o `web` descarta as sessões profissionais em memória** (cada profissional autentica de novo com senha e TOTP).

### 25.6. Decisões do listener e lista positiva

Ordem das decisões no listener cidadão (`infra/demo/Caddyfile`):

1. **Desabilitado → `503`, sem *upstream*.** Nos dois POSTs cidadãos a resposta é o JSON do BFF
   (`SERVICO_NAO_CONFIGURADO`, `Cache-Control: no-store`); nos demais caminhos, texto simples.
2. **Host diferente do host da origem configurada → `421`** (comparação literal: maiúsculas ou porta explícita também
   resultam em `421`). A origem nunca é derivada de `Host`, `Origin`, `Forwarded` ou `X-Forwarded-*` recebidos.
3. **Método e URI da lista positiva** → controles específicos e encaminhamento.
4. **Todo o resto → `404`, sem *upstream*** (inclusive métodos não listados nas URIs permitidas).

| Método | URI (literal, sem query) | Observação |
|---|---|---|
| `GET`, `HEAD` | `/`, `/ambulancia-banner.webp`, `/manifest.webmanifest`, `/icons/icon-192.png`, `/icons/icon-512.png`, `/icons/icon-maskable-512.png` | Recursos fixos conferidos em `frontend/public` e `app/manifest.ts` |
| `POST` | `/api/v1/ocorrencias` | Registro; limite de 65536 bytes |
| `POST` | `/api/v1/localizacoes/sugestao-endereco` | Sugestão; limite de 1024 bytes |

Ficam **sem rota** (`404`): `/profissional`, `/api/profissional/*`, autenticação e sessão, Keycloak/OIDC, administração, consulta
e avaliação de ocorrências (`GET /api/v1/ocorrencias` inclusive), `/api/v1/transcricoes` (transcrição e IA), `/_next/image`,
saúde e métricas, e qualquer `/_next/*`. Isso é bloqueio de **rotas**: não garante a inexistência de código cliente
compartilhado nos *bundles* estáticos.

**Inventário pendente (DEPLOY-03.3-B), associado ao ID da imagem web.** Dependem do build e **não** foram liberados: as URLs
efetivas de `app/icon.png` e `app/apple-icon.png` (com a *query* de versionamento do Next.js, se houver), os arquivos exatos
sob `/_next/static/` usados pelo portal cidadão e as *queries* exatas de versionamento comprovadamente necessárias. Eles
entram como itens exatos (nunca `/_next/static/*` nem `/_next/*`) na expressão `@get_head_permitido` do Caddyfile. Até lá, a
página inicial não carrega seus *scripts* e estilos por esse ingresso, e **o ingresso não está apto para exposição**.

### 25.7. Normalização de URI

A comparação usa a URI **original** recebida (`{http.request.orig_uri}`) em uma expressão CEL de igualdade literal, antes
de qualquer encaminhamento ou reescrita. Recebem `404` (sem *upstream*): codificação percentual simples ou dupla, segmentos de
navegação, barras duplicadas ou invertidas, parâmetros de segmento (`;`), sufixos, barra final, variações de caixa, byte nulo
e *queries* não autorizadas. Os testes usaram sockets crus (o cliente não normaliza o caminho). O Caddy não avalia o que o
ngrok ou o *parser* HTTP já descartaram ou normalizaram antes dele.

### 25.8. Fronteira de confiança e cabeçalhos

- **Remoto:** `header_up -*` limpa **todos** os cabeçalhos do cliente e reconstrói somente: `Host` (host da origem
  configurada), `X-Forwarded-Proto: https`, `X-BFF-Ingresso-Remoto: 1`, `X-BFF-Proxy-Proof: remoto:<segredo>` (lido do
  ambiente em tempo de execução, `{env.…}`; o valor **nunca** aparece no Caddyfile adaptado) e, nos POSTs, `Origin`,
  `Content-Type`, `Idempotency-Key` (somente no registro) e `Content-Encoding: identity` (quando presente). Nada é
  fabricado quando o valor original falta: `Origin` e `Content-Type` ausentes recebem a recusa do BFF (`403 ORIGEM_NAO_PERMITIDA`,
  `415`) e `Idempotency-Key` ausente no registro, `400 CHAVE_IDEMPOTENCIA_AUSENTE`, todas geradas no Caddy antes de encaminhar.
  `Authorization`, `Proxy-Authorization`, `Cookie`, `Forwarded`, `X-Forwarded-*`, marcadores e provas forjados,
  `X-Middleware-*`, `X-Nextjs-*`, `X-Matched-Path`, `X-Now-Route-Matches`, `RSC`, `Next-Action`, `Next-Router-*`, `Next-Url` e
  `Next-Resume` não chegam ao *upstream*. Cabeçalhos condicionais (`If-None-Match`…) e `Accept-Encoding` também não são
  reencaminhados. Não há reenvio automático de POST (`lb_retries` padrão, 0).
- **Local, somente nos dois POSTs cidadãos:** os cabeçalhos internos do cliente são removidos. Com o modo remoto
  habilitado, injeta-se `X-BFF-Proxy-Proof: local:<segredo>` e o marcador remoto fica ausente; desabilitado, nenhum dos dois é
  encaminhado. O Caddy aplica as definições **antes** das remoções no mesmo conjunto: por isso, com o modo habilitado a
  prova local é apenas *definida* (substitui qualquer valor do cliente). As demais rotas locais não mudam.
- **Cabeçalhos singulares duplicados** (`Content-Type`, `Content-Encoding`, `Origin`, `Idempotency-Key`): o Caddy junta os
  valores repetidos com vírgula; qualquer valor com vírgula (repetido ou combinado) é recusado **antes** da limpeza e do
  encaminhamento, com o código do BFF (`415 TIPO_DE_CONTEUDO_NAO_SUPORTADO`, `403 ORIGEM_NAO_PERMITIDA`,
  `400 CHAVE_IDEMPOTENCIA_INVALIDA`). `Content-Length` duplicado **idêntico** é colapsado pelo *parser* do Go e encaminhado uma vez;
  o **divergente**, ou inválido, é recusado pelo *parser* (`400` em texto simples, sem o JSON do BFF), nunca pela configuração.

### 25.9. Framing, corpo e prazos

- Recusados com `400 CORPO_INVALIDO` (sem *upstream*): `Trailer` declarado, `Upgrade`, corpo declarado em `GET`/`HEAD`
  (`Content-Length` diferente de zero) e POST **sem** `Content-Length`. Como o *parser* do Go remove `Transfer-Encoding` dos
  cabeçalhos antes do Caddy, a recusa de `Transfer-Encoding` nos POSTs é obtida exigindo `Content-Length` (POST *chunked*, e o
  conflito `Content-Length` + `Transfer-Encoding`, são recusados). Para `GET`/`HEAD` *chunked* o Caddy **não consegue observar**
  o framing (nem os nomes de *trailers* declarados, que o servidor Go remove de `Trailer` antes do Caddy); por isso, nas seis
  URIs da lista positiva, o `reverse_proxy` descarta o corpo: a diretiva `method POST` altera o método da requisição e o
  `method GET`/`method HEAD` do próprio `reverse_proxy` **restaura o método original**. O Caddy 2.11.9 (`reverseproxy.go`,
  `prepareRequest`, e a documentação do `reverse_proxy`) só omite o corpo quando o método é **alterado para** `GET`/`HEAD`; é
  esse retorno que zera `Content-Length` e o corpo e impede o *framing* `chunked` e os *trailers*. O *upstream* recebe
  `GET`/`HEAD` com o método original, **sem corpo, sem `Transfer-Encoding`, sem `Trailer` e sem *trailers* de requisição** (corpo
  *chunked* de qualquer tamanho, *trailers* declarados ou não; o corpo recebido é descartado e a resposta é `200`). Somente o
  `method GET`/`HEAD` no `reverse_proxy`, sem a alteração prévia, **não** funciona: não tem efeito sobre um `GET` que já é `GET` e
  alteraria um `HEAD` para `GET`. A limpeza de cabeçalhos comuns (`header_up -*`) e `request_body max_size` também não eliminam o
  *framing* nem os *trailers* (`max_size 1` ainda encaminhava corpo de 1 byte, `Transfer-Encoding` e *trailers* declarados). A
  técnica depende do comportamento da versão fixada (2.11.9): reavalie-a ao atualizar a imagem. O registro de acesso continua
  mostrando o método original. Não se confundem *trailers* de requisição com *trailers* de resposta nem com o HTTP `103`, cuja
  validação com a imagem real permanece na DEPLOY-03.3-B. O listener não define `read_body`: a leitura do corpo descartado
  depende do ritmo do cliente (limitação preexistente, sem relação com o encaminhamento).
- Registro: `Content-Length` acima de 65536 → `413 CORPO_MUITO_GRANDE` antes de encaminhar; sugestão: acima de 1024.
  `request_body max_size` complementa a proteção para o fluxo em *streaming*. Não se afirma ausência de encaminhamento
  parcial quando o limite é excedido durante a leitura do fluxo. `request_buffers` **não** é usado: o corpo com comprimento
  conhecido é repassado em *streaming* (verificado com upload de 3 s: o *upstream* recebeu o primeiro byte ≥ 2 s antes do último).
- Os limites do BFF permanecem: 3 s de leitura, 10 s de comunicação com o Java e 13 s de prazo total no registro; quatro vagas
  e 12 admissões por 60 s no registro remoto, quatro vagas e 30 por 60 s na sugestão; `Retry-After` preservado. Nenhum outro
  mecanismo de *rate limiting* foi introduzido.
- Se o agente do túnel encaminhar POSTs legítimos em *chunked*, esta configuração os recusará (`400`): é **bloqueio de
  compatibilidade** a ser registrado na 03.3-C, sem enfraquecer a proteção sem revisão.

### 25.10. Respostas remotas

Do *upstream* são removidos `Set-Cookie`, `Location`, `Refresh`, `X-Powered-By`, `X-Nextjs-*`, `X-Middleware-*`,
`X-Matched-Path` e `X-Now-Route-Matches`. Respostas `300`, `301`, `302`, `303`, `305`, `307` e `308` do *upstream* viram
`502` genérico, sem `Location`; um `304` legítimo é preservado (sem `Location`). Os códigos relevantes (`201`, `422`, `429`
com `Retry-After`, `5xx`) e os comprovantes chegam ao cliente inalterados; uma conexão fechada pelo *upstream* vira `502`
gerado pelo Caddy, sem nova tentativa. As respostas geradas pelo próprio Caddy não carregam cookies nem redirecionamentos.

### 25.11. Sanitização de logs

Veja a seção 17. Nos dois ingressos são removidos por inteiro `request>headers`, `resp_headers` e `request>uri`; o nível
global permanece `INFO`. Foram exercitados canários distintos (chave de idempotência, descrição, coordenadas, *query*,
`Cookie`, `Authorization`, `Proxy-Authorization`, `Referer`, `Location`, corpo de erro e *trailer* do *upstream*, e a própria
prova) em sucesso, recusa (`403`, `404`, `413`, `415`, `421`), erro de *upstream* (`500`, conexão fechada, redirecionamento) e
inicialização, em ambos os ingressos: **nenhum** apareceu nos registros do `proxy`. A validação dos logs **deve anteceder** a
instalação de qualquer nova imagem web na stack persistente.

### 25.12. Validação em laboratório e limitações comprovadas

Executados em projeto Compose descartável e exclusivo (portas `127.0.0.1:18081`/`18443`), com o `proxy` real (via `extends`,
imagem Caddy 2.11.9 fixada por digest, launcher e montagens reais), um *upstream* Node sintético com contador de chamadas, o
serviço `web` real apenas para comparar a configuração efetiva do launcher, certificados e prova **sintéticos**:

- Compose válido (`config`), publicações somente em loopback, Caddyfile válido e formatado (`caddy fmt`/`validate`);
- launcher em `ash` (Caddy) e `dash` (Node), 34 casos (flag, origem, prova);
- 303 verificações do ingresso remoto e 174 de configuração (fechado por padrão, valores inválidos, prova ausente, ingresso
  local), **todas aprovadas**; as recusas anteriores ao encaminhamento foram corroboradas pelo contador do *upstream*;
- `proxy` e `web` com a mesma configuração efetiva nos cenários habilitado, `false`, origem inválida e variáveis ausentes.

**Correções focais da R1 (mesmo laboratório descartável, valores e identidades sintéticos; stack persistente, bancos, imagens,
Java, frontend e dependências intactos):**

- *Launcher* (formato da origem e arquivo da prova): 107 casos idênticos em `ash` (Caddy) e `dash` (imagem web real); origem
  confrontada com o contrato real do BFF (`ingresso-cidadao.ts`, executado sem modificação no Node 22.23.5 da imagem web): das 71
  origens avaliadas, as 9 aceitas pelo launcher são aceitas pelo BFF e nenhuma é normalizada pelo Node para outra origem;
  `xn--0.example` e as formas numéricas (`127.1`, `0x7f.0.0.1`, `2130706433`, `1.2.3`) são recusadas. Em 29 verificações com
  origem ou prova inválidas, o HTTPS local e o `POST` local seguem funcionando e o listener cidadão responde `503`.
- `proxy` e `web` real (mesmo launcher): ambiente efetivo (habilitação, origem, host e prova, esta somente por tamanho e prefixo do
  SHA-256) idêntico em 12 cenários (válido com e sem quebra de linha final, `false`, ausente, `TRUE`, `xn--`, IP, porta, segunda
  linha, NUL, prova ausente, CRLF).
- `GET`/`HEAD` (A-V-F4): 305 verificações, inclusive controle positivo da instrumentação (o *upstream* sintético registra
  corpo, `Transfer-Encoding` e *trailers* quando enviados direto): nas seis URIs, nenhum corpo, `Transfer-Encoding`, `Trailer` ou
  *trailer* de requisição chega ao *upstream* em `GET`/`HEAD` simples, `Content-Length: 0` e *chunked* (vazio, 1 byte, 5 bytes,
  100 KiB e 300 KiB, com *trailers* declarados ou não), com o método original; corpo declarado e `Trailer` declarado com
  `Content-Length` recebem `400`; 14 caminhos não permitidos (`GET`, `HEAD`, `GET` *chunked* e `POST`) com zero encaminhamentos;
  regressão dos dois `POST` cidadãos (limites de 65536 e 1024 bytes, `POST` *chunked* e com `Trailer`, `Origin` e
  `Idempotency-Key`, remoção de credenciais, *streaming* sem *buffering*).
- Recuperação (A-V-F1 e A-V-F2): as funções **extraídas deste manual** foram executadas com seis contêineres de origem sintéticos
  *criados, não iniciados* e estados sintéticos (68 verificações): origem legada e atualizada reconhecidas; IP externo ou vazio,
  porta adicional ou inesperada, protocolo `udp`, porta de destino incorreta, vínculo ausente, publicação duplicada em outro IP e
  configuração ambígua (portas iguais ou inválidas) recusados; diretório da prova ausente, arquivo no lugar do diretório, sem
  permissão, link quebrado e portas inválidas recusados por `subir_stack` **sem** `up`; na troca, um destino sem a montagem é
  recusado **antes do `stop` da origem** (zero `stop`, zero `up`), uma origem com publicação indevida também, e o diretório que
  desaparece depois do `stop` é pego pela revalidação (um `stop`, zero `up`). As barreiras de banco e do backup foram simuladas
  (somente elas); `stop` e `up` foram registrados sem execução. `oidc_efetivo` aprovou a configuração válida e recusou portas
  iguais e porta cidadã abaixo de 1024.
- Evidências operacionais: `docker compose config` e `caddy fmt`/`validate`/`adapt` na configuração final; a prova não aparece nos
  argumentos de nenhum processo do `proxy`, no `docker inspect`, no `Caddyfile` adaptado (o valor vem de `{env.…}` em tempo de
  execução) nem no `compose config`; 15 canários sintéticos (11 enviados nas requisições: chave de idempotência, descrição,
  coordenadas, *query*, `Cookie`, `Authorization`, `Proxy-Authorization`, `Referer`, *trailer* de requisição, prova forjada e
  parâmetros OIDC; e 4 literais do *upstream* sintético: `Set-Cookie`, `Location`, corpo de erro e *trailer* de resposta) e a própria
  prova (inclusive com os prefixos `remoto:` e `local:`) **não** aparecem nos registros do `proxy`, nos dois ingressos, em sucesso,
  recusa e erro do *upstream*. Um Caddy descartável com o registro padrão (sem filtro) mostrou o canário da *query* e do cabeçalho,
  o que valida a busca; os campos do registro de acesso são somente método, host, protocolo, endereço remoto, TLS, status,
  duração e tamanhos.

Observação de ambiente: no Docker Desktop validado, o `Source` dos *binds* reportado por `docker inspect` apareceu de forma
**não determinística** com o prefixo `/host_mnt`; as funções do manual comparam esse caminho literalmente e, nesse caso, recusam
(falha segura, preexistente à R1). O harness da R1 normalizou o prefixo somente na leitura do `docker inspect`.

Limitações comprovadas (**não** afirmam proteção sobre o que não foi exercitado):

- `OPTIONS *` é respondido (`200` vazio) pelo servidor HTTP do Go antes do Caddy, sem *upstream*; `CONNECT` recebe `421`.
- `Transfer-Encoding` em `GET`/`HEAD` não é observável pelo Caddy; o corpo, o *framing* e os *trailers* de requisição deles não são
  encaminhados ao *upstream* (25.9). A validação do `POST` *chunked* através do túnel permanece na 03.3-C.
- *Trailers* e respostas informativas (`103`) enviados pelo *upstream* **são repassados** ao cliente (o *trailer* sintético chegou).
  Cabe verificar na imagem real que o Next.js não os emite; não há proteção configurada contra eles.
- Sem `Accept-Encoding` do cliente, o Caddy pede `gzip` ao *upstream* e entrega o corpo sem compressão ao cliente.
- A comparação do `Host` é literal; a leitura de grupo dos arquivos de prova não foi validada em daemon nativo (25.4).
- Nada comprova OIDC, MFA, avaliação profissional, Java, bancos nem o comportamento real do Next.js: o *upstream* é sintético.

### 25.13. Pendências das próximas etapas (não executadas)

**DEPLOY-03.3-B** (aplicação real, local): consulta atualizada de *advisories*; *build* local autorizado; novas *tags* e IDs
das imagens e preservação das anteriores; *backup* consistente; conferência das identidades físicas dos bancos; aplicação da
migration `V4`; **inventário definitivo dos *assets*** (25.6) associado ao ID da imagem web; validação da stack local
atualizada; login, MFA, consulta, avaliação, autoria e *logout* reais; listener cidadão fechado; criação do diretório
`secrets/ingresso-cidadao` nos estados existentes (25.4).

**DEPLOY-03.3-C** (túnel): confirmação da conta gratuita e do domínio do ngrok; credencial nova do agente; Basic Auth
temporário; desativação da inspeção e da captura integral; validação do *framing* e da normalização através do agente
(incluindo o bloqueio de compatibilidade de POST em *chunked*, 25.9); testes externos autorizados; QR Code sem credenciais;
encerramento seguro do acesso.
