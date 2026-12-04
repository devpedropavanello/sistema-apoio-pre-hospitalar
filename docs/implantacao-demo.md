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
- As imagens já preparadas localmente (a stack **não baixa nem constrói**) do conjunto escolhido (seção 2): `anterior`
  (`pre-hospitalar/api:deploy01-r1`, `pre-hospitalar/web:deploy01`, PostgreSQL 17.11, Keycloak 26.8.1 e Caddy 2.11.9), `nova` (dupla
  `deploy03.3-b-4d3b0c5` com os mesmos auxiliares, **só** na atualização persistente autorizada) ou `definitiva` (dupla `deploy03.3-b-4d3b0c5`,
  PostgreSQL 17.12, Keycloak 26.8.2-3 e Caddy 2.11.9; adotado na DEPLOY-03.3-B2.1, seção 25.15), todas fixadas por referência literal e digest.
- Armazenamento de imagens **containerd** no daemon, com os metadados `Descriptor`, e **API Docker 1.49 ou superior** (suporte a `docker image
  inspect --platform`; observados Docker 29.10.1 e API 1.55), em plataforma `linux/amd64`: `verificar_imagens` recusa, sem alterar nada,
  quando esses recursos faltam (seção 2.2). Este guia não altera configurações do daemon nem migra o armazenamento de imagens.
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
automatizado à origem: falhas e interrupções da troca exigem recuperação manual controlada (seção 20.4). Toda
operação que **inicia ou recria** serviços (`subir_stack`, `preparar_clusters`, `bootstrap_identidade`, a religação dos escritores no backup, a subida
da troca, os provisionadores, a recuperação administrativa — inclusive a redefinição da senha operacional da seção 12.3 — e
`atualizar_aplicacao`) **refaz a verificação completa das imagens** (`reverificar_imagens`, seção 2.2) antes de agir e só prossegue com o
retorno `0`; na troca, essa verificação e a compatibilidade com o backup são exigidas **antes** da parada da origem (seção 20.4). Um
`docker compose up`, `run`, `start` ou `restart` **direto** (inclusive `demo start`/`demo restart`, `docker start`/`docker restart` e
`provisionar-identidade.sh --recuperar-autoridade` chamado diretamente), fora destas funções, **contorna a barreira** e **não** é um
procedimento deste guia: `start` e `restart` reutilizam contêineres já criados sem conferir a imagem efetivamente associada a eles. As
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
invalidar_aprovacao_imagens() { # remove trabalho/etapas/imagens ANTES da sessão e de qualquer conferência, se o estado for identificável com segurança
  local d="${DEMO_RUNTIME_DIR:-}" e m   # Estado não identificável (vazio, relativo, caminho que não é o FÍSICO — link simbólico no próprio diretório, num
  e="$d/trabalho/etapas"                # ancestral, em trabalho ou em trabalho/etapas, ".", ".." ou "//" —, sem trabalho/etapas): recusa SEM alterar arquivos.
  { [[ "$d" == /?* ]] && [ "$(cd -P -- "$d" 2>/dev/null && pwd -P)" = "$d" ] && [ ! -L "$d/trabalho" ] && [ ! -L "$e" ] && [ -d "$e" ] \
      && [ "$(cd -P -- "$e" 2>/dev/null && pwd -P)" = "$e" ]; } \
    || { falhar "diretório de estado não identificável com segurança (DEMO_RUNTIME_DIR ausente, relativo, diferente do caminho físico — link simbólico no diretório, em ancestral ou em trabalho/etapas, ou caminho não normalizado — ou sem trabalho/etapas); nenhum arquivo foi alterado"; return 1; }
  m="$e/imagens"
  { rm -f -- "$m" && [ ! -e "$m" ] && [ ! -L "$m" ]; } 2>/dev/null || { falhar "a aprovação anterior das imagens não pôde ser invalidada (a remoção falhou; o marcador antigo pode permanecer); operação interrompida"; return 1; }
}
reverificar_imagens() { # nova verificação COMPLETA (verificar_imagens) no modo da última aprovação, imediatamente antes de uma operação que inicie ou recrie serviços
  local m modo          # Sem aprovação (ausente, invalidada por uma recusa ou sem modo registrado) a operação é recusada e nada é alterado.
  exigir_sessao || { invalidar_aprovacao_imagens; return 1; }   # sessão recusada: a aprovação do estado identificável também é invalidada
  m="$DEMO_RUNTIME_DIR/trabalho/etapas/imagens"
  [ -f "$m" ] || { falhar "sem aprovação atual das imagens; execute verificar_imagens anterior|nova|definitiva antes desta operação; nenhum serviço foi alterado"; return 1; }
  modo="$(cat "$m")" || { falhar "marcador das imagens ilegível; execute verificar_imagens anterior|nova|definitiva; nenhum serviço foi alterado"; return 1; }
  case "$modo" in
    anterior|nova|definitiva) ;;
    *) falhar "marcador das imagens sem modo válido (aprovação obsoleta); execute verificar_imagens anterior|nova|definitiva; nenhum serviço foi alterado"; return 1 ;;
  esac
  verificar_imagens "$modo" || {
    if [ -e "$m" ] || [ -L "$m" ]; then falhar "imagens NÃO aprovadas no modo $modo e a aprovação anterior NÃO foi invalidada (ver a recusa acima); nenhum serviço foi alterado"
    else falhar "imagens efetivas NÃO aprovadas no modo $modo (a aprovação anterior foi invalidada); nenhum serviço foi alterado"; fi
    return 1; }
}
subir_stack() { # argumentos do "up" (ex.: -d --wait --no-build --pull never [serviços]); o "up" só é executado se a verificação ATUAL das imagens e a checagem do ingresso cidadão passarem
  reverificar_imagens || return 1
  conferir_ingresso_cidadao || return 1
  demo up "$@"
}
exigir_etapa() { [ -f "$DEMO_RUNTIME_DIR/trabalho/etapas/$1" ] || { falhar "etapa '$1' não concluída; corrija a falha anterior"; return 1; }; }
recusar_repeticao() { [ ! -f "$DEMO_RUNTIME_DIR/trabalho/etapas/$1" ] || { falhar "etapa '$1' já concluída neste estado; não será repetida"; return 1; }; }
exigir_saudaveis() { # serviço...; confirmação POSITIVA: exatamente um contêiner em execução e com saúde "healthy" por serviço (o "--no-deps" não substitui esta checagem)
  local s id st
  for s in "$@"; do
    id="$(docker ps -q --no-trunc --filter "label=com.docker.compose.project=$PROJETO" --filter "label=com.docker.compose.service=$s" --filter status=running)" \
      || { falhar "$s: consulta ao Docker falhou; saúde não confirmada"; return 1; }
    [ "$(printf '%s\n' "$id" | grep -c .)" = 1 ] || { falhar "$s: esperado exatamente um contêiner em execução no projeto $PROJETO"; return 1; }
    st="$(docker inspect -f '{{.State.Health.Status}}' "$id" 2>/dev/null)" || { falhar "$s: inspeção da saúde falhou; saúde não confirmada"; return 1; }
    [ "$st" = healthy ] || { falhar "$s: saúde '$st' (esperado healthy); nenhum serviço foi alterado"; return 1; }
  done
}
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
SQL_KEYCLOAK_VERSAO="select coalesce(json_agg(version order by version), '[]') from migration_model where update_time = (select max(update_time) from migration_model)"   # versão registrada pelo último Keycloak que iniciou sobre o banco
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
preparar_estado() { # [anterior|nova|definitiva [diretório-do-backup]]; sem argumento = anterior (preparação inicial). Na recuperação (seção 20.2) o modo e o
  local modo=anterior ref_api ref_web id_api id_web rev ref_pg man_pg ref_kc man_kc versao_kc ref_px man_px   # backup são obrigatórios: a compatibilidade
  [ "$#" -le 2 ] || { falhar "uso: preparar_estado [anterior|nova|definitiva [diretório-do-backup]]"; return 1; }   # é comprovada ANTES de criar o estado e as
  [ "$#" -eq 0 ] || modo="$1"                                                       # cinco referências e BUILD_REVISION do modo são gravadas no .env antes de verificar_imagens
  definir_conjunto "$modo" || return 1
  if [ "$#" -eq 2 ]; then
    conferir_compatibilidade_backup "$2" "$modo" || { falhar "estado NÃO preparado: compatibilidade entre o backup e o modo $modo não comprovada (seção 20.2.1); nada foi criado"; return 1; }
  fi
  [ -f infra/compose.demo.yaml ] || { falhar "execute a partir da raiz do repositório"; return 1; }
  [[ "${PROJETO:-}" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || { falhar "nome de projeto inválido"; return 1; }
  [[ "${DEMO_RUNTIME_DIR:-}" == /* ]] || { falhar "DEMO_RUNTIME_DIR deve ser um caminho absoluto"; return 1; }
  [ ! -e "$DEMO_RUNTIME_DIR" ] || { falhar "o diretório de estado já existe; não será reutilizado"; return 1; }
  local vols; vols="$(docker volume ls -q --filter "label=com.docker.compose.project=$PROJETO")" || { falhar "consulta de volumes ao Docker falhou"; return 1; }
  [ -z "$vols" ] || { falhar "já existem volumes do projeto $PROJETO; escolha outro nome"; return 1; }
  mkdir -p "$DEMO_RUNTIME_DIR"/{ca,ca-privada,tls,secrets,referencias/app-postgres,referencias/identity-postgres,backups,trabalho/etapas} || return 1
  chmod 750 "$DEMO_RUNTIME_DIR" "$DEMO_RUNTIME_DIR"/{ca,tls,secrets,referencias,referencias/app-postgres,referencias/identity-postgres,backups}
  chmod 700 "$DEMO_RUNTIME_DIR/ca-privada" "$DEMO_RUNTIME_DIR/trabalho"
  cp infra/demo/.env.example "$DEMO_RUNTIME_DIR/.env" || return 1
  sed -i "s|^DEMO_STATE_DIR=.*|DEMO_STATE_DIR=$DEMO_RUNTIME_DIR|; s|^DEMO_SECRET_GID=.*|DEMO_SECRET_GID=$(id -g)|; s|^DEMO_HTTPS_PORT=.*|DEMO_HTTPS_PORT=$PORTA_HTTPS|; s|^DEMO_IDENTITY_PROXY_SUBNET=.*|DEMO_IDENTITY_PROXY_SUBNET=$SUBREDE|; s|^DEMO_IDENTITY_PROXY_IP=.*|DEMO_IDENTITY_PROXY_IP=$IP_PROXY|; s|^DEMO_API_IMAGE=.*|DEMO_API_IMAGE=$ref_api|; s|^DEMO_WEB_IMAGE=.*|DEMO_WEB_IMAGE=$ref_web|; s|^DEMO_POSTGRES_IMAGE=.*|DEMO_POSTGRES_IMAGE=$ref_pg|; s|^DEMO_KEYCLOAK_IMAGE=.*|DEMO_KEYCLOAK_IMAGE=$ref_kc|; s|^DEMO_PROXY_IMAGE=.*|DEMO_PROXY_IMAGE=$ref_px|; s|^BUILD_REVISION=.*|BUILD_REVISION=$rev|" "$DEMO_RUNTIME_DIR/.env" || return 1
  chmod 640 "$DEMO_RUNTIME_DIR/.env"
  { [ "$(param DEMO_API_IMAGE)" = "$ref_api" ] && [ "$(param DEMO_WEB_IMAGE)" = "$ref_web" ] && [ "$(param DEMO_POSTGRES_IMAGE)" = "$ref_pg" ] \
      && [ "$(param DEMO_KEYCLOAK_IMAGE)" = "$ref_kc" ] && [ "$(param DEMO_PROXY_IMAGE)" = "$ref_px" ] && [ "$(param BUILD_REVISION)" = "$rev" ]; } \
    || { falhar "conjunto do modo $modo (cinco referências de imagem e BUILD_REVISION) não configurado no .env"; return 1; }
  if [ "$#" -eq 2 ]; then   # vínculo do destino ao backup e ao modo comprovados acima; restaurar_par o exige igual antes do primeiro pg_restore
    ( umask 077; vinculo_restauracao "$2" "$modo" > "$DEMO_RUNTIME_DIR/trabalho/backup-autorizado" ) && [ -s "$DEMO_RUNTIME_DIR/trabalho/backup-autorizado" ] \
      || { falhar "vínculo entre o destino e o backup não registrado (trabalho/backup-autorizado); estado não concluído"; return 1; }
  fi
  demo config --quiet || { falhar "modelo Compose inválido"; return 1; }
  concluir_etapa estado
}
# Referências LITERAIS aprovadas. Em cada modo o .env deve conter exatamente as duas referências da dupla (alias, referência
# por digest, ID completo ou curto, ou outra tag que resolva para o mesmo ID é recusado) e cada referência deve resolver para o ID
# completo fixado. As três imagens oficiais devem ser exatamente as referências por digest do modo, com o digest do índice e o do
# manifesto linux/amd64 confirmados nos metadados locais do Docker (somente leitura; exige o armazenamento de imagens containerd,
# que fornece "Descriptor"; metadados ausentes recusam). Não executa pull nem altera imagens. Depois destas conferências locais,
# conferir_modelo_imagens confere o modelo EFETIVO do Compose (variáveis exportadas no shell vencem o .env) e a plataforma (inclusive
# DOCKER_DEFAULT_PLATFORM do ambiente resolvido pelo Compose: shell ou --env-file), e só então o marcador "imagens" (com o modo) é
# gravado; qualquer nova verificação invalida antes a aprovação anterior, inclusive antes da conferência da sessão.
definir_conjunto() { # anterior|nova|definitiva; FONTE ÚNICA das referências aprovadas. Define, nas variáveis locais do CHAMADOR: ref_api ref_web id_api id_web rev
  ref_pg="postgres:17.11@sha256:31ba9c94a03ada9988f2bb493a22a75eef3a185884533e5cdbcd498ea835b08f"; man_pg="sha256:0b81cec82228160abfa753aeaad0609b709eb26eeb950f2e404ad2326e1cc370"
  ref_kc="quay.io/keycloak/keycloak:26.8.1@sha256:3f3c5f8e03c614774b4bd9173b88391fefa4153bfc010d8012d59ad825377332"; man_kc="sha256:de6ed510b59cfcd25f129ba4118696fa10d4165eee921a8d846178b6d35d30f7"
  versao_kc="26.8.1"   # ref_pg man_pg ref_kc man_kc versao_kc ref_px man_px (auxiliares da B1 nos modos históricos anterior e nova; o modo definitiva os substitui abaixo)
  ref_px="caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0"; man_px="sha256:fc9cbc100585871d18d4e451cca7021785c90a7006087427ae5ceb3e4efe6424"
  case "$1" in
    anterior) ref_api="pre-hospitalar/api:deploy01-r1"; ref_web="pre-hospitalar/web:deploy01"; rev="deploy01"
              id_api="sha256:b93fb359239eb99cc29d11146f74eed2ff83d006d39874a78efed126e06892a0"
              id_web="sha256:4a27763325956f537610ceaa9bc604ce9e03597ca43917f6c0b964818e52ac98" ;;
    nova)     ref_api="pre-hospitalar/api:deploy03.3-b-4d3b0c5"; ref_web="pre-hospitalar/web:deploy03.3-b-4d3b0c5"; rev="4d3b0c55c4ad2e522fad4549ff793366d3d07eeb"
              id_api="sha256:28b20bf7ed8157d019dfbc97e95771ede2aa93de649f780b06c0b85da937ff69"
              id_web="sha256:ebfbc8912db7e5f691b45755f5aedf323353afaade98f3f2184067b4717e42be" ;;
    definitiva) ref_api="pre-hospitalar/api:central01-d-247f781"; ref_web="pre-hospitalar/web:central01-d-247f781"; rev="247f7812762aadf1248b8dcb2914c57a61208f43"
              id_api="sha256:ab8aed4913306650fdccd13efc4d44e5ee197ba3e0f56e3ce5f16d09d75209f0"
              id_web="sha256:b9a967ac878bef3c92d3f376c6f3edd2a54d14e2d415d15480e8ed4a7c27c6b2"
              ref_pg="postgres:17.12-trixie@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9"; man_pg="sha256:e711be2c7ff64c9eb8883fc87571621be6caa2f943d825a49e5d20ac5b0221d7"
              ref_kc="quay.io/keycloak/keycloak:26.8.2-3@sha256:7e66a96e4739239070aeaf72e4c5decf0f7f682cfc725b9f7ea2b336eaba38b3"; man_kc="sha256:75b5c435a83b530caba5923922f93d47b2e3f8b4ad9e79200581122996653e55"
              versao_kc="" ;;   # versão de schema (migration_model) NÃO comprovada: só é observada na implantação autorizada; vazia recusa a compatibilidade de backups
    *) falhar "modo de verificação desconhecido (use anterior, nova ou definitiva)"; return 1 ;;
  esac
}
conferir_imagem_fixada() { # nome valor-no-.env referência-aprovada digest-do-manifesto-linux/amd64
  local nome="$1" valor="$2" aprovada="$3" manifesto="$4" indice repo dig plat
  indice="${aprovada##*@}"; repo="${aprovada%%[:@]*}"
  [ "$valor" = "$aprovada" ] || { falhar "referência de $nome diferente da aprovada"; return 1; }
  dig="$(docker image inspect --format '{{.Descriptor.digest}}' "$aprovada" 2>/dev/null)" \
    || { falhar "imagem ausente ou metadados insuficientes: $nome"; return 1; }
  [ "$dig" = "$indice" ] || { falhar "digest do índice de $nome divergente"; return 1; }
  docker image inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' "$aprovada" 2>/dev/null | grep -Fxq -- "$repo@$indice" \
    || { falhar "RepoDigests de $nome sem $repo@$indice"; return 1; }
  plat="$(docker image inspect --platform linux/amd64 --format '{{.Descriptor.digest}} {{.Os}}/{{.Architecture}}' "$aprovada" 2>/dev/null)" \
    || { falhar "manifesto linux/amd64 de $nome ausente ou metadados insuficientes"; return 1; }
  [ "$plat" = "$manifesto linux/amd64" ] || { falhar "manifesto linux/amd64 de $nome divergente"; return 1; }
}
conferir_modelo_imagens() { # api web postgres keycloak proxy (referências aprovadas); confere o modelo Compose EFETIVO do projeto e a plataforma
  local cfg est k=x-verificacao-plataforma lin s img plat esperado efetiva fonte daemon="" dp=""   # O modelo e o ambiente respeitam a precedência real: variáveis exportadas no shell vencem o .env.
  [ "$#" -eq 5 ] || { falhar "uso interno: conferir_modelo_imagens api web postgres keycloak proxy"; return 1; }
  cfg="$(demo config --format json)" || { falhar "modelo Compose indisponível ou inválido; imagens efetivas não conferidas"; return 1; }   # o modelo nunca é impresso (pode conter segredos)
  lin="$(printf '%s' "$cfg" | jq -re --arg p "$PROJETO" 'if .name == $p and (.services | keys) == ["api", "app-postgres", "identity-postgres", "keycloak", "proxy", "web"]
        and ([.services[] | .image | type] | all(. == "string"))
      then .services | to_entries[] | "\(.key)|\(.value.image)|\(.value.platform // "")" else error("incoerente") end' 2>/dev/null)" \
    || { falhar "modelo Compose efetivo incoerente (nome do projeto, conjunto exato dos seis serviços ou imagem ausente)"; return 1; }
  [ "$(printf '%s\n' "$lin" | grep -c .)" = 6 ] || { falhar "modelo Compose efetivo sem os seis serviços"; return 1; }
  # DOCKER_DEFAULT_PLATFORM efetiva pela interpolação NATIVA do Compose (mesmos contexto, --env-file, projeto e arquivo da função demo, mais um
  # arquivo SINTÉTICO só de leitura por stdin com uma única chave de extensão): valor delimitado em JSON, sem ler o ambiente integral; ${VAR:-} = vazio se ausente ou vazia.
  est="$(printf '%s: "${DOCKER_DEFAULT_PLATFORM:-}"\n' "$k" | docker compose --env-file "$DEMO_RUNTIME_DIR/.env" -p "$PROJETO" -f infra/compose.demo.yaml -f - config --format json)" \
    || { falhar "consulta estruturada da plataforma ao Compose falhou; DOCKER_DEFAULT_PLATFORM efetiva não determinada; imagens efetivas não conferidas"; return 1; }   # nunca impresso nem arquivado
  dp="$(printf '%s\n%s\n' "$cfg" "$est" | jq -rse --arg k "$k" 'if length == 2 and (.[0] | type == "object" and (has($k) | not)) and (.[1][$k] | type == "string" and test("^[A-Za-z0-9._/-]*$"))
      and (.[1] | del(.[$k])) == .[0] then .[1][$k] else error("ambigua") end' 2>/dev/null)" \
    || { est=""; falhar "plataforma efetiva: resposta estruturada do Compose malformada ou ambígua (chave ausente, valor inválido ou modelo divergente do da operação); imagens efetivas não conferidas"; return 1; }
  est=""   # valor vazio = não definido (nível seguinte)
  daemon="$(docker version --format '{{.Server.Os}}/{{.Server.Arch}}' 2>/dev/null)" && [ -n "$daemon" ] \
    || { falhar "plataforma do daemon Docker não determinada"; return 1; }
  while IFS='|' read -r s img plat; do
    case "$s" in
      api) esperado="$1" ;; web) esperado="$2" ;; app-postgres | identity-postgres) esperado="$3" ;; keycloak) esperado="$4" ;; proxy) esperado="$5" ;;
      *) falhar "serviço inesperado no modelo efetivo: $s"; return 1 ;;
    esac
    [ "$img" = "$esperado" ] \
      || { falhar "imagem efetiva de $s no modelo Compose ($img) diferente da aprovada ($esperado); variável exportada no shell ou .env divergente"; return 1; }
    if [ -n "$plat" ]; then efetiva="$plat"; fonte="declarada no serviço"   # declarada > DOCKER_DEFAULT_PLATFORM resolvida pelo Compose > plataforma do daemon
    elif [ -n "$dp" ]; then efetiva="$dp"; fonte="DOCKER_DEFAULT_PLATFORM resolvida pelo Compose (shell ou --env-file)"
    else efetiva="$daemon"; fonte="plataforma do daemon"; fi
    [ "$efetiva" = linux/amd64 ] || { falhar "plataforma efetiva de $s ($efetiva) incompatível com os artefatos aprovados (linux/amd64); origem: $fonte"; return 1; }
    [ "$(docker image inspect --platform linux/amd64 --format '{{.Os}}/{{.Architecture}}' "$esperado" 2>/dev/null)" = linux/amd64 ] \
      || { falhar "imagem de $s sem manifesto linux/amd64 ou metadados de plataforma insuficientes"; return 1; }
  done <<<"$lin"
}
verificar_imagens() { # [anterior|nova|definitiva]; sem argumento equivale a "anterior"; qualquer outro valor (inclusive vazio) é recusado
  invalidar_aprovacao_imagens || return 1   # Uma nova verificação INVALIDA a aprovação anterior antes da sessão e de qualquer conferência; só o sucesso integral grava o marcador.
  exigir_sessao || return 1
  local marcador="$DEMO_RUNTIME_DIR/trabalho/etapas/imagens"
  exigir_etapa estado || return 1
  [ "$#" -le 1 ] || { falhar "uso: verificar_imagens [anterior|nova|definitiva]"; return 1; }
  local par="anterior" ref_api ref_web id_api id_web rev ref_pg man_pg ref_kc man_kc versao_kc ref_px man_px api web pg kc px
  [ "$#" -eq 0 ] || par="$1"
  definir_conjunto "$par" || return 1
  api="$(param DEMO_API_IMAGE)" || return 1; web="$(param DEMO_WEB_IMAGE)" || return 1
  [ "$api" = "$ref_api" ] || { falhar "DEMO_API_IMAGE diferente da referência literal do modo $par ($ref_api)"; return 1; }
  [ "$web" = "$ref_web" ] || { falhar "DEMO_WEB_IMAGE diferente da referência literal do modo $par ($ref_web)"; return 1; }
  [ "$(docker image inspect --format '{{.Id}}' "$ref_api" 2>/dev/null)" = "$id_api" ] || { falhar "imagem da API ausente ou com ID divergente"; return 1; }
  [ "$(docker image inspect --format '{{.Id}}' "$ref_web" 2>/dev/null)" = "$id_web" ] || { falhar "imagem do web ausente ou com ID divergente"; return 1; }
  pg="$(param DEMO_POSTGRES_IMAGE)" || return 1; kc="$(param DEMO_KEYCLOAK_IMAGE)" || return 1; px="$(param DEMO_PROXY_IMAGE)" || return 1
  conferir_imagem_fixada postgres "$pg" "$ref_pg" "$man_pg" || return 1
  conferir_imagem_fixada keycloak "$kc" "$ref_kc" "$man_kc" || return 1
  conferir_imagem_fixada proxy "$px" "$ref_px" "$man_px" || return 1
  conferir_modelo_imagens "$ref_api" "$ref_web" "$ref_pg" "$ref_kc" "$ref_px" || return 1
  printf '%s\n' "$par" > "$marcador" || { rm -f "$marcador"; falhar "aprovação das imagens não registrada"; return 1; }
  echo "ETAPA CONCLUÍDA: imagens ($par)"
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
  reverificar_imagens || return 1   # "run" e "up" abaixo executam imagens: a verificação efetiva é refeita antes de qualquer contêiner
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
  reverificar_imagens || return 1   # os "run" abaixo executam a imagem do Keycloak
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
  reverificar_imagens || return 1   # o provisionador pode executar o Keycloak por conta própria (recuperação): imagens reverificadas antes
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
imagens_em_uso() { # somente leitura: imprime {serviço: {referencia, id, manifesto, plataforma}} dos SEIS contêineres PERMANENTES do projeto da sessão
  local s id r p sv o n img ref man md mp ml saida="{}"   # referência com que o contêiner foi criado, ID da imagem associada (no containerd, o digest do
  exigir_sessao || return 1                               # índice OCI) e manifesto EFETIVAMENTE selecionado para o contêiner (ImageManifestDescriptor)
  for s in api web proxy keycloak app-postgres identity-postgres; do
    id="$(docker ps -aq --no-trunc --filter "label=com.docker.compose.project=$PROJETO" --filter "label=com.docker.compose.service=$s" --filter "label=com.docker.compose.oneoff=False")" \
      || { falhar "$s: consulta ao Docker falhou; imagens em uso não determinadas"; return 1; }
    [[ "$id" =~ ^[0-9a-f]{64}$ ]] || { falhar "$s: esperado exatamente um contêiner permanente no projeto $PROJETO; imagens em uso não determinadas"; return 1; }
    r="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}|{{index .Config.Labels "com.docker.compose.service"}}|{{index .Config.Labels "com.docker.compose.oneoff"}}|{{index .Config.Labels "com.docker.compose.container-number"}}|{{.Image}}|{{.Config.Image}}|{{json .ImageManifestDescriptor}}' "$id")" \
      || { falhar "$s: inspeção do contêiner falhou; imagens em uso não determinadas"; return 1; }
    IFS='|' read -r p sv o n img ref man <<<"$r"
    { [ "$p|$sv|$o|$n" = "$PROJETO|$s|False|1" ] && [[ "$img" =~ ^sha256:[0-9a-f]{64}$ ]] && [ -n "$ref" ]; } \
      || { falhar "$s: contêiner com labels de projeto ou serviço divergentes, avulso, réplica ou imagem indeterminada; imagens em uso não determinadas"; return 1; }
    md="$(jq -re 'select(type == "object" and (.mediaType == "application/vnd.oci.image.manifest.v1+json" or .mediaType == "application/vnd.docker.distribution.manifest.v2+json")
        and (.digest | type == "string" and test("^sha256:[0-9a-f]{64}$")) and (.platform | type == "object"))
        | .digest + " " + .platform.os + "/" + .platform.architecture + (if .platform.variant then "/" + .platform.variant else "" end)' <<<"$man" 2>/dev/null)" \
      || { falhar "$s: manifesto do contêiner ausente ou malformado (ImageManifestDescriptor); manifesto efetivamente executado não determinado; imagens em uso não determinadas"; return 1; }
    mp="${md#* }"; md="${md%% *}"
    [ "$mp" = linux/amd64 ] || { falhar "$s: plataforma do manifesto do contêiner ($mp) diferente de linux/amd64; imagens em uso não determinadas"; return 1; }
    ml="$(docker image inspect --platform linux/amd64 --format '{{.Descriptor.digest}}' "$img" 2>/dev/null)" && [ "$md" = "$ml" ] \
      || { falhar "$s: manifesto do contêiner ($md) diferente do manifesto linux/amd64 da imagem associada $img (${ml:-indeterminado}); imagens em uso não determinadas"; return 1; }
    saida="$(jq -ce --arg s "$s" --arg r "$ref" --arg i "$img" --arg m "$md" '. + {($s): {referencia: $r, id: $i, manifesto: $m, plataforma: "linux/amd64"}}' <<<"$saida")" \
      || { falhar "registro das imagens não montado"; return 1; }
  done
  printf '%s\n' "$saida"
}
conferir_registro_imagens() { # diretório-do-backup; integridade e vínculo do registro complementar gravado por fazer_backup (imagens.json + IMAGENS.SHA256SUMS)
  local b="${1:-}" mh
  { [ -f "$b/imagens.json" ] && [ -f "$b/IMAGENS.SHA256SUMS" ]; } \
    || { falhar "backup sem registro das imagens (imagens.json e IMAGENS.SHA256SUMS): compatibilidade NÃO comprovada; recuperação suspensa (seção 20.2.1)"; return 1; }
  { [ "$(wc -l < "$b/IMAGENS.SHA256SUMS")" = 1 ] && grep -Eqx '[0-9a-f]{64}  imagens\.json' "$b/IMAGENS.SHA256SUMS"; } \
    || { falhar "manifesto do registro das imagens malformado"; return 1; }
  ( cd "$b" && sha256sum --strict --quiet -c IMAGENS.SHA256SUMS ) 2>/dev/null || { falhar "registro das imagens com checksum divergente; compatibilidade NÃO comprovada"; return 1; }
  jq -e '.formato == "registro-imagens-v2"' "$b/imagens.json" >/dev/null 2>&1 \
    || { falhar "registro das imagens em formato anterior ou desconhecido, sem os manifestos efetivamente executados pelos contêineres: registro insuficiente; compatibilidade NÃO comprovada; recuperação suspensa (seção 20.2.1)"; return 1; }
  mh="$(sha256sum < "$b/SHA256SUMS" | cut -c1-64)" || return 1
  jq -e --arg mh "$mh" --slurpfile o "$b/origem.json" '.formato == "registro-imagens-v2" and .backup.manifesto_sha256 == $mh
      and .backup.projeto == $o[0].projeto and .backup.data_utc == $o[0].data_utc and .flyway == $o[0].app.flyway
      and (.imagens | keys) == ["api", "app-postgres", "identity-postgres", "keycloak", "proxy", "web"]
      and ([.imagens[] | (keys == ["id", "manifesto", "plataforma", "referencia"]) and (.referencia | type == "string" and length > 0)
        and (.id | type == "string" and test("^sha256:[0-9a-f]{64}$")) and (.manifesto | type == "string" and test("^sha256:[0-9a-f]{64}$"))
        and .plataforma == "linux/amd64"] | all)
      and (.keycloak.versao_schema | type == "array")' "$b/imagens.json" >/dev/null 2>&1 \
    || { falhar "registro das imagens incoerente ou não vinculado a este backup (manifesto, projeto, data ou histórico Flyway divergentes); compatibilidade NÃO comprovada"; return 1; }
}
conjunto_do_backup() { # diretório-do-backup; imprime o conjunto (anterior|nova|definitiva) registrado nos contêineres no momento do backup, com os auxiliares do conjunto
  # (auxiliares: referência, ID do índice E manifesto linux/amd64 aprovados; api/web: referência e ID fixados, com manifesto e plataforma já conferidos no registro)
  local b="$1" m ref_api ref_web id_api id_web rev ref_pg man_pg ref_kc man_kc versao_kc ref_px man_px
  for m in anterior nova definitiva; do
    definir_conjunto "$m" || return 1
    if jq -e --arg a "$ref_api" --arg ia "$id_api" --arg w "$ref_web" --arg iw "$id_web" --arg pg "$ref_pg" --arg kc "$ref_kc" --arg px "$ref_px" \
        --arg mpg "$man_pg" --arg mkc "$man_kc" --arg mpx "$man_px" '.imagens as $i
        | ($i.api | del(.manifesto, .plataforma)) == {referencia: $a, id: $ia} and ($i.web | del(.manifesto, .plataforma)) == {referencia: $w, id: $iw}
        and $i["app-postgres"] == {referencia: $pg, id: ($pg | sub(".*@"; "")), manifesto: $mpg, plataforma: "linux/amd64"} and $i["identity-postgres"] == $i["app-postgres"]
        and $i.keycloak == {referencia: $kc, id: ($kc | sub(".*@"; "")), manifesto: $mkc, plataforma: "linux/amd64"}
        and $i.proxy == {referencia: $px, id: ($px | sub(".*@"; "")), manifesto: $mpx, plataforma: "linux/amd64"}' "$b/imagens.json" >/dev/null 2>&1; then
      printf '%s\n' "$m"; return 0
    fi
  done
  falhar "imagens registradas no backup não correspondem a nenhum conjunto aprovado (referência, ID ou manifesto linux/amd64 divergente, mistura entre os conjuntos anterior, nova e definitiva ou auxiliar fora deles): compatibilidade NÃO comprovada; recuperação suspensa"; return 1
}
conferir_compatibilidade_backup() { # diretório-do-backup anterior|nova|definitiva; somente leitura de arquivos. Comprova POSITIVAMENTE (seção 20.2.1) que o conjunto
  local b="${1:-}" modo="${2:-}" v fly dupla kcv ref_api ref_web id_api id_web rev ref_pg man_pg ref_kc man_kc versao_kc ref_px man_px   # do modo serve ao backup
  [ "$#" -eq 2 ] || { falhar "uso: conferir_compatibilidade_backup <diretório-do-backup> anterior|nova|definitiva"; return 1; }
  validar_backup "$b" >/dev/null || return 1
  conferir_registro_imagens "$b" || return 1
  definir_conjunto "$modo" || return 1
  v="$(jq -r 'if (.app.flyway | all(.sucesso == true)) then [.app.flyway[].versao | tostring] | join(",") else "com falha" end' "$b/origem.json" 2>/dev/null)"
  case "$v" in
    1,2,3) fly="anterior à V4" ;;
    1,2,3,4) fly="posterior à V4" ;;
    *) falhar "histórico Flyway do backup ($v) não reconhecido (esperado 1-3 ou 1-4, todas com sucesso); compatibilidade NÃO comprovada"; return 1 ;;
  esac
  dupla="$(conjunto_do_backup "$b")" || return 1
  case "$fly|$dupla" in
    "anterior à V4|anterior" | "posterior à V4|nova" | "posterior à V4|definitiva") ;;
    *) falhar "histórico Flyway do backup ($fly) incoerente com a dupla registrada nos contêineres ($dupla); compatibilidade NÃO comprovada"; return 1 ;;
  esac
  if [ "$dupla" = definitiva ] || [ "$modo" = definitiva ]; then   # sem downgrade presumido nem atualização do schema de identidade por meio de uma recuperação
    [ "$dupla" = "$modo" ] || { falhar "backup do conjunto $dupla recusado no modo $modo: um backup do conjunto definitiva (PostgreSQL 17.12 e Keycloak 26.8.2-3) só é recuperado no modo definitiva, e o modo definitiva não recupera backups dos conjuntos históricos (downgrade e atualização do schema de identidade não são presumidos); compatibilidade NÃO comprovada"; return 1; }
  fi
  [ -n "$versao_kc" ] \
    || { falhar "versão de schema do Keycloak do conjunto $modo ainda não comprovada (migration_model só é observado na implantação autorizada): aceitação do backup condicionada à validação da implantação; recuperação bloqueada; compatibilidade NÃO comprovada"; return 1; }
  kcv="$(jq -c '.keycloak.versao_schema' "$b/imagens.json")"
  [ "$kcv" = "[\"$versao_kc\"]" ] \
    || { falhar "versão efetiva do Keycloak registrada no backup ($kcv) indeterminada ou diferente da aceita pelo conjunto autorizado ($versao_kc); compatibilidade NÃO comprovada"; return 1; }
  [ "$fly|$modo" != "posterior à V4|anterior" ] \
    || { falhar "backup posterior à V4 exige o modo nova: a API anterior desconhece a V4 e não há migration reversa; modo anterior recusado"; return 1; }
  echo "COMPATIBILIDADE DO BACKUP COMPROVADA: histórico Flyway $fly, dupla registrada $dupla, Keycloak $versao_kc; modo $modo"
}
fazer_backup() { # define B com o diretório do backup concluído (inclui o registro vinculado das imagens e da versão do Keycloak)
  exigir_sessao || return 1
  local b dba dbi adma admi owna owni cida cidi sida sidi fly cont dados versao oidc cli img kcv ok=1
  dba="$(param DEMO_APP_DB_NAME)" || return 1; dbi="$(param DEMO_IDENTITY_DB_NAME)" || return 1
  adma="$(param DEMO_APP_DB_ADMIN_USER)" || return 1; admi="$(param DEMO_IDENTITY_DB_ADMIN_USER)" || return 1
  owna="$(param DEMO_APP_DB_OWNER)" || return 1; owni="$(param DEMO_IDENTITY_DB_OWNER)" || return 1
  oidc="$(oidc_efetivo)" || { falhar "backup não realizado (configuração OIDC da origem não determinada)"; return 1; }
  conferir_destino_pg app-postgres || return 1; cida="$CID_PG"; sida="$SID_PG"
  conferir_destino_pg identity-postgres || return 1; cidi="$CID_PG"; sidi="$SID_PG"
  img="$(imagens_em_uso)" || { falhar "backup não realizado (imagens em uso não determinadas); nada foi suspenso"; return 1; }
  b="$DEMO_RUNTIME_DIR/backups/$(date -u +%Y%m%dT%H%M%SZ)"
  ( umask 077; mkdir "$b" ) || { falhar "não foi possível criar o diretório do backup"; return 1; }
  demo stop --timeout 30 api keycloak || { falhar "não foi possível suspender os escritores; backup não realizado"; return 1; }
  if ! consumidores_inativos "$PROJETO" api keycloak; then   # permanentes E avulsos (compose run, por exemplo um bootstrap-admin) de api e keycloak
    mv "$b" "$b.incompleto" 2>/dev/null
    falhar "backup NÃO realizado: inatividade dos escritores não confirmada depois da suspensão (permanente ou avulso de api/keycloak ativo, estado indeterminado ou consulta com falha); nenhum dump foi gerado e o backup não foi publicado. A parada de api e keycloak foi solicitada por este backup e eles NÃO foram religados automaticamente (um avulso ativo não pode coexistir com o Keycloak permanente): acompanhe o avulso sem removê-lo sem análise (seção 22) e, depois do término confirmado, religue com subir_stack -d --wait --no-build --pull never api keycloak"; return 1
  fi
  ( umask 077; docker exec "$cida" pg_dump -U "$adma" -d "$dba" -Fc > "$b/app.dump" ) || ok=0
  if [ "$ok" = 1 ]; then ( umask 077; docker exec "$cidi" pg_dump -U "$admi" -d "$dbi" -Fc > "$b/identidade.dump" ) || ok=0; fi
  if [ "$ok" = 1 ]; then
    fly="$(sql_admin "$cida" "$adma" "$dba" "$SQL_FLYWAY")" || ok=0
    cont="$(sql_admin "$cida" "$adma" "$dba" "$SQL_CONTAGENS")" || ok=0
    dados="$(sql_admin "$cidi" "$admi" "$dbi" "$SQL_IDENTIDADE")" || ok=0
    cli="$(sql_admin "$cidi" "$admi" "$dbi" "$SQL_OIDC")" || ok=0
    kcv="$(sql_admin "$cidi" "$admi" "$dbi" "$SQL_KEYCLOAK_VERSAO")" || ok=0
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
  if [ "$ok" = 1 ]; then   # registro complementar VINCULADO ao backup (SHA-256 do SHA256SUMS) e protegido por manifesto próprio; o origem.json não muda
    ( umask 077; jq -n --arg mh "$(sha256sum < "$b/SHA256SUMS" | cut -c1-64)" --arg projeto "$PROJETO" --arg data "$(jq -r .data_utc "$b/origem.json")" \
        --argjson img "$img" --argjson kcv "$kcv" --argjson fly "$fly" \
        '{formato: "registro-imagens-v2", backup: {manifesto_sha256: $mh, projeto: $projeto, data_utc: $data}, imagens: $img, keycloak: {versao_schema: $kcv}, flyway: $fly}' \
        > "$b/imagens.json" && cd "$b" && sha256sum imagens.json > IMAGENS.SHA256SUMS ) || ok=0
  fi
  subir_stack -d --wait --no-build --pull never api keycloak || echo "AVISO: os escritores NÃO foram religados ou não voltaram saudáveis (a verificação das imagens ou o up falhou); nada foi iniciado fora da barreira; verifique 'demo ps'" >&2
  if [ "$ok" != 1 ]; then
    mv "$b" "$b.incompleto"; falhar "backup INCOMPLETO em $b.incompleto (dumps, origem.json ou registro das imagens ausentes; não utilizável)"; return 1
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
identidade_backup() { # diretório-do-backup; imprime {diretorio, manifesto_sha256, imagens_sha256}: caminho físico e SHA-256 dos DOIS manifestos do par
  local b="${1:-}" d h1 h2   # (SHA256SUMS cobre dumps e origem.json; IMAGENS.SHA256SUMS cobre o registro): dois backups íntegros com metadados iguais diferem aqui
  [ -n "$b" ] && d="$(cd -P -- "$b" 2>/dev/null && pwd -P)"; h1="$(sha256sum < "$b/SHA256SUMS" 2>/dev/null | cut -c1-64)"; h2="$(sha256sum < "$b/IMAGENS.SHA256SUMS" 2>/dev/null | cut -c1-64)"
  { [ -n "$d" ] && [[ "$h1$h2" =~ ^[0-9a-f]{128}$ ]]; } || { falhar "identidade do backup não determinada (diretório ou manifestos ausentes)"; return 1; }
  jq -cn --arg d "$d" --arg h1 "$h1" --arg h2 "$h2" '{diretorio: $d, manifesto_sha256: $h1, imagens_sha256: $h2}'
}
vinculo_restauracao() { # diretório-do-backup modo; imprime o vínculo {backup, modo, destino} da operação ATUAL (projeto e estado físico da sessão)
  local ib e
  ib="$(identidade_backup "$1")" || return 1
  [ -n "${DEMO_RUNTIME_DIR:-}" ] && [ -n "${PROJETO:-}" ] && e="$(cd -P -- "$DEMO_RUNTIME_DIR" 2>/dev/null && pwd -P)" || { falhar "destino da restauração não identificado"; return 1; }
  jq -cn --argjson b "$ib" --arg m "$2" --arg p "$PROJETO" --arg e "$e" '{backup: $b, modo: $m, destino: {projeto: $p, estado: $e}}'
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
restaurar_par() { # diretório-do-backup; backup, compatibilidade com o modo APROVADO do destino, vínculo e os dois destinos validados ANTES de qualquer pg_restore
  local b="${1:-}" est="$DEMO_RUNTIME_DIR/trabalho/restauracao.estado" aut="$DEMO_RUNTIME_DIR/trabalho/backup-autorizado" modo vin
  exigir_sessao || return 1
  validar_backup "$b" || return 1
  modo="$(cat "$DEMO_RUNTIME_DIR/trabalho/etapas/imagens" 2>/dev/null)"
  case "$modo" in anterior|nova|definitiva) ;; *) falhar "restauração NÃO iniciada: sem aprovação das imagens do destino com modo válido (execute verificar_imagens anterior|nova|definitiva); nenhum pg_restore executado"; return 1 ;; esac
  conferir_compatibilidade_backup "$b" "$modo" \
    || { falhar "restauração NÃO iniciada: backup incompatível com o modo aprovado $modo ou compatibilidade não comprovada (seção 20.2.1); nenhum pg_restore executado"; return 1; }
  vin="$(vinculo_restauracao "$b" "$modo")" || return 1
  # autorização OBRIGATÓRIA (B1-R5), estabelecida por preparar_estado <modo> <backup>: ausente, não regular, link simbólico, ilegível ou diferente do vínculo atual recusa
  { [ -f "$aut" ] && [ ! -L "$aut" ] && [ -r "$aut" ] && printf '%s\n' "$vin" | cmp -s - "$aut"; } \
    || { falhar "restauração NÃO iniciada: autorização ausente, inválida ou divergente (trabalho/backup-autorizado deve existir, ser arquivo regular legível e idêntico ao vínculo do backup, do modo e do destino atuais; execute preparar_estado <modo> <backup>); nenhum pg_restore executado"; return 1; }
  validar_destino_restauracao "$b" || return 1
  printf 'inicio %s backup=%s\nvinculo %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$b" "$vin" > "$est" || return 1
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
  if [ "$(vinculo_restauracao "$b" "$modo" 2>/dev/null)" != "$vin" ] || ! validar_backup "$b" >/dev/null 2>&1; then
    echo "backup alterado durante a restauracao: NAO CONFIRMADO" >> "$est"
    falhar "o backup mudou durante a restauração (identidade ou checksums divergentes): par NÃO registrado como restaurado; não reutilize nem inicie este destino (seção 20.3)"; return 1
  fi
  echo "completo $(printf '%s' "$vin" | sha256sum | cut -c1-64)" >> "$est"; concluir_etapa restaurado   # conclusão VINCULADA ao registro do par
  echo "RESTAURAÇÃO CONCLUÍDA (dois bancos); consumidores ainda parados"
}
validar_restaurado() { # diretório-do-backup; não para nem inicia serviços e não altera dados persistidos da origem ou do destino
  local b="${1:-}" est="$DEMO_RUNTIME_DIR/trabalho/restauracao.estado" aut="$DEMO_RUNTIME_DIR/trabalho/backup-autorizado" modo db adm kcv vin   # (cria somente sondas e arquivos transitórios próprios;
  exigir_sessao || return 1; exigir_etapa restaurado || return 1                           #  uma recusa das imagens invalida a aprovação do DESTINO)
  vin="$(sed -n 's/^vinculo //p' "$est" 2>/dev/null)"
  { [ "$(grep -c '^vinculo ' "$est" 2>/dev/null)" = 1 ] && [ -n "$vin" ] && grep -qx 'app-postgres: concluido' "$est" \
      && [ "$(tail -n 1 "$est" 2>/dev/null)" = "completo $(printf '%s' "$vin" | sha256sum | cut -c1-64)" ]; } \
    || { falhar "restauração não está completa ou sem o vínculo do par restaurado (trabalho/restauracao.estado)"; return 1; }
  validar_backup "$b" || return 1
  [ "$PROJETO" != "$(jq -r '.projeto' "$b/origem.json")" ] || { falhar "o destino é o próprio projeto de origem"; return 1; }
  reverificar_imagens || { falhar "destino rejeitado (imagens do destino não aprovadas: referências efetivas, plataforma ou identidade)"; return 1; }
  modo="$(cat "$DEMO_RUNTIME_DIR/trabalho/etapas/imagens" 2>/dev/null)" || { falhar "destino rejeitado (modo aprovado das imagens ilegível)"; return 1; }
  [ "$(vinculo_restauracao "$b" "$modo")" = "$vin" ] \
    || { falhar "destino rejeitado: o backup informado ($b), o modo aprovado ($modo) ou o destino difere do par efetivamente restaurado (trabalho/restauracao.estado); históricos, contagens ou metadados iguais não substituem a identidade do backup"; return 1; }
  { [ -f "$aut" ] && [ ! -L "$aut" ] && [ -r "$aut" ] && printf '%s\n' "$vin" | cmp -s - "$aut"; } \
    || { falhar "destino rejeitado: autorização original (trabalho/backup-autorizado) ausente, inválida ou divergente do vínculo atual e do registrado pela restauração; a origem não foi alterada"; return 1; }
  conferir_compatibilidade_backup "$b" "$modo" || { falhar "destino rejeitado (conjunto de imagens do modo $modo incompatível com o backup ou compatibilidade não comprovada)"; return 1; }
  consumidores_inativos "$PROJETO" api keycloak web proxy || { falhar "consumidores do destino não comprovadamente inativos"; return 1; }
  conferir_ingresso_cidadao || { falhar "destino rejeitado (portas ou diretório da prova do ingresso cidadão)"; return 1; }
  barreira_jdbc restaurado "$b" || { falhar "destino rejeitado (barreira JDBC)"; return 1; }
  barreira_identidade restaurado "$b" || { falhar "destino rejeitado (barreira de identidade)"; return 1; }
  db="$(param DEMO_IDENTITY_DB_NAME)" || return 1; adm="$(param DEMO_IDENTITY_DB_ADMIN_USER)" || return 1
  conferir_destino_pg identity-postgres || return 1
  kcv="$(sql_admin "$CID_PG" "$adm" "$db" "$SQL_KEYCLOAK_VERSAO")" && [ "$(printf '%s' "$kcv" | jq -c . 2>/dev/null)" = "$(jq -c '.keycloak.versao_schema' "$b/imagens.json")" ] \
    || { falhar "destino rejeitado (versão do Keycloak do banco de identidade restaurado ausente ou diferente da registrada no backup)"; return 1; }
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
  if ! subir_stack -d --wait --no-build --pull never; then
    echo "subida do destino: FALHOU" >> "$est"
    falhar "a subida do destino falhou ou não foi confirmada (inclusive recusa da verificação das imagens imediatamente antes do up, caso em que o up não foi executado): o destino PODE ter aceitado escritas; preserve os dois ambientes e siga a recuperação manual controlada (seção 20.4)"; return 1
  fi
  echo "troca concluida" >> "$est"; concluir_etapa restaurado-iniciado
}
provisionar_restaurado() {
  exigir_sessao || return 1; exigir_etapa restaurado-iniciado || return 1
  reverificar_imagens || return 1
  sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" || { falhar "provisionador recusou o estado restaurado"; return 1; }
}
recuperar_autoridade_admin() { # [--redefinir-senha-operador <ID>] [--autorizar-temporario <ID>]...; ÚNICA entrada do modo --recuperar-autoridade (mesmo flock)
  local a=() r=""   # Repassa somente estas opções, com ID no formato UUID; o provisionador só é chamado depois do retorno 0 da rechecagem das imagens.
  exigir_sessao || return 1
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --redefinir-senha-operador | --autorizar-temporario)
        [[ "${2:-}" =~ ^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$ ]] || { falhar "$1 exige o ID (UUID) confirmado; nada foi alterado"; return 1; }
        if [ "$1" = --redefinir-senha-operador ]; then [ -z "$r" ] || { falhar "--redefinir-senha-operador repetido; nada foi alterado"; return 1; }; r=1; fi
        a+=("$1" "$2"); shift 2 ;;
      *) falhar "opção não aceita pela recuperação administrativa: $1 (use --redefinir-senha-operador <ID> ou --autorizar-temporario <ID>); nada foi alterado"; return 1 ;;
    esac
  done
  reverificar_imagens || return 1   # a recuperação para, executa e religa o Keycloak: imagens reverificadas antes
  sh infra/demo/provisionar-identidade.sh --projeto "$PROJETO" --recuperar-autoridade "${a[@]}" \
    || { falhar "recuperação administrativa NÃO concluída; leia o diagnóstico acima e reexecute o mesmo bloco (seção 12.2)"; return 1; }
  echo "RECUPERAÇÃO ADMINISTRATIVA CONCLUÍDA"
}
atualizar_aplicacao() { # diretório-do-backup-pareado; recriação FOCAL de api, web e proxy; SOMENTE na atualização persistente autorizada (seção 25.14.10)
  local b="${1:-}" m="$DEMO_RUNTIME_DIR/trabalho/etapas/imagens"
  exigir_sessao || return 1
  validar_backup "$b" || return 1
  [ "$PROJETO" = "$(jq -r '.projeto' "$b/origem.json")" ] || { falhar "o backup pertence a outro projeto; nada foi alterado"; return 1; }
  conferir_destino_pg app-postgres || return 1
  [ "$SID_PG" = "$(jq -r '.app.system_identifier' "$b/origem.json")" ] || { falhar "identidade física do cluster da aplicação diferente da registrada no backup; nada foi alterado"; return 1; }
  conferir_destino_pg identity-postgres || return 1
  [ "$SID_PG" = "$(jq -r '.identidade.system_identifier' "$b/origem.json")" ] || { falhar "identidade física do cluster de identidade diferente da registrada no backup; nada foi alterado"; return 1; }
  exigir_saudaveis app-postgres identity-postgres keycloak || return 1   # "--no-deps" abaixo NÃO verifica as dependências: elas são exigidas aqui
  [ "$(cat "$m" 2>/dev/null)" = nova ] || { falhar "aprovação das imagens ausente ou não é a da dupla nova; execute verificar_imagens nova; nada foi alterado"; return 1; }
  subir_stack -d --force-recreate --no-deps --wait --no-build --pull never api web proxy || { falhar "a recriação focal de api, web e proxy falhou ou não foi confirmada (seção 25.14.10, passo 6)"; return 1; }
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
| `api` (dupla nova, DEPLOY-03.3-B1; **não** instalada na stack persistente) | `pre-hospitalar/api:deploy03.3-b-4d3b0c5` | ID local `sha256:28b20bf7ed8157d019dfbc97e95771ede2aa93de649f780b06c0b85da937ff69` |
| `web` (dupla nova, DEPLOY-03.3-B1; **não** instalada na stack persistente) | `pre-hospitalar/web:deploy03.3-b-4d3b0c5` | ID local `sha256:ebfbc8912db7e5f691b45755f5aedf323353afaade98f3f2184067b4717e42be` |
| `app-postgres`, `identity-postgres` | `postgres:17.11@sha256:31ba9c94a03ada9988f2bb493a22a75eef3a185884533e5cdbcd498ea835b08f` | índice multiplataforma (PostgreSQL 17.11) |
| `keycloak` | `quay.io/keycloak/keycloak:26.8.1@sha256:3f3c5f8e03c614774b4bd9173b88391fefa4153bfc010d8012d59ad825377332` | índice multiplataforma |
| `app-postgres`, `identity-postgres` (conjunto `definitiva`, DEPLOY-03.3-B2.1) | `postgres:17.12-trixie@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9` | índice multiplataforma (PostgreSQL 17.12) |
| `keycloak` (conjunto `definitiva`, DEPLOY-03.3-B2.1) | `quay.io/keycloak/keycloak:26.8.2-3@sha256:7e66a96e4739239070aeaf72e4c5decf0f7f682cfc725b9f7ea2b336eaba38b3` | índice multiplataforma (Keycloak 26.8.2) |
| `proxy` | `caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0` | índice multiplataforma (Caddy v2.11.9) |

Os IDs locais das imagens das aplicações **não** são digests de manifesto de registry. As imagens de terceiros são
fixadas por tag **e** digest do índice multiplataforma (que contém `linux/amd64`). A tag `postgres:17.11` foi
republicada depois da DEPLOY-01 (o índice atual da tag difere); o digest fixado é o da imagem já auditada e usada em
todas as campanhas anteriores, ainda resolvível no registry. Obtenha uma imagem ausente com
`docker pull <referência-com-digest>`.

**Identidades.** No armazenamento de imagens containerd do daemon auditado (Docker 29.6.2 no laboratório; Docker 29.10.1 e API 1.55 na B1-R2), o
ID local de uma imagem é o digest do *índice* local (`Descriptor`, `application/vnd.oci.image.index.v1+json`) e `docker image inspect
--platform linux/amd64` expõe o digest do *manifesto* da plataforma. **Essa igualdade entre ID local e digest do índice é uma observação
desse daemon, não um comportamento universal do Docker:** outros armazenamentos (por exemplo, o *graph driver* clássico) usam outro ID e
não fornecem `Descriptor`. Por isso `verificar_imagens` **exige** os metadados do containerd e **recusa** quando faltam (falha segura),
sem alterar a configuração do daemon nem migrar o armazenamento. Para as três imagens oficiais, o ID local, o digest do índice e o
`RepoDigests` coincidem nesse daemon; o digest do manifesto `linux/amd64` abaixo foi lido dos metadados locais do Docker (somente
leitura; **não** confrontado com o registry):

| Imagem | ID local = digest do índice | Manifesto `linux/amd64` |
|---|---|---|
| `postgres:17.11` | `sha256:31ba9c94a03ada9988f2bb493a22a75eef3a185884533e5cdbcd498ea835b08f` | `sha256:0b81cec82228160abfa753aeaad0609b709eb26eeb950f2e404ad2326e1cc370` |
| `quay.io/keycloak/keycloak:26.8.1` | `sha256:3f3c5f8e03c614774b4bd9173b88391fefa4153bfc010d8012d59ad825377332` | `sha256:de6ed510b59cfcd25f129ba4118696fa10d4165eee921a8d846178b6d35d30f7` |
| `postgres:17.12-trixie` (B2.1) | `sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9` | `sha256:e711be2c7ff64c9eb8883fc87571621be6caa2f943d825a49e5d20ac5b0221d7` |
| `quay.io/keycloak/keycloak:26.8.2-3` (B2.1) | `sha256:7e66a96e4739239070aeaf72e4c5decf0f7f682cfc725b9f7ea2b336eaba38b3` | `sha256:75b5c435a83b530caba5923922f93d47b2e3f8b4ad9e79200581122996653e55` |
| `caddy:2.11.9-alpine` | `sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0` | `sha256:fc9cbc100585871d18d4e451cca7021785c90a7006087427ae5ceb3e4efe6424` |

`verificar_imagens` (seção 2.2) exige exatamente essas referências e esses digests, conforme o modo. Nas imagens das aplicações, o ID é o
digest do índice local gerado pelo *build* (não existe em registry). As duas imagens da B2.1 foram obtidas **somente** por digest (o *pull*
por `tag@digest` não cria a tag local: `RepoTags` mostra `repositório@sha256:…`); a verificação usa a referência literal `tag@digest`, que
resolve para o mesmo índice, e **não** exige *retag*.

**Conjuntos de imagens.** O guia distingue três conjuntos aprovados (modos de `verificar_imagens`); as referências literais e os IDs dos modos
históricos **não** foram substituídos:

| Modo | API e web | PostgreSQL (dois serviços) | Keycloak | Caddy | Uso |
|---|---|---|---|---|---|
| `anterior` | `api:deploy01-r1` e `web:deploy01` (DEPLOY-02) | 17.11 | 26.8.1 | 2.11.9 | histórico (preparação inicial sem argumento) |
| `nova` | `api:deploy03.3-b-4d3b0c5` e `web:deploy03.3-b-4d3b0c5` (B1) | 17.11 | 26.8.1 | 2.11.9 | histórico (atualização persistente do Caminho A, 25.14.10) |
| `definitiva` | `api:deploy03.3-b-4d3b0c5` e `web:deploy03.3-b-4d3b0c5` (B1) | **17.12** | **26.8.2-3** | 2.11.9 | implantação definitiva (B2.1; provisionamento novo na B2.2) |

Misturas entre os conjuntos (por exemplo, a dupla da B1 com PostgreSQL 17.12 e Keycloak 26.8.1, ou os auxiliares corretivos num modo
histórico) são **recusadas**.

**Auxiliares corretivos adotados (DEPLOY-03.3-B2.1; decisão consolidada na B1-V2, não reaberta).** Obtidos por *pull* autorizado por digest
(`linux/amd64`), com ID local, digest do índice, `RepoDigests` e manifesto `linux/amd64` conferidos, e validados por sondas efêmeras
(seção 25.15). **Não** foram validados operacionalmente (nenhum cluster, servidor ou *bootstrap* real):

| Serviço | Referência adotada | Decisão |
|---|---|---|
| `app-postgres`, `identity-postgres` | `postgres:17.12-trixie@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9` (manifesto `linux/amd64` `sha256:e711be2c7ff64c9eb8883fc87571621be6caa2f943d825a49e5d20ac5b0221d7`) | **ATUALIZAR** os dois serviços para o PostgreSQL 17.12; a major 17 e o `PGDATA` compatível são preservados (25.14.11) |
| `keycloak` | `quay.io/keycloak/keycloak:26.8.2-3@sha256:7e66a96e4739239070aeaf72e4c5decf0f7f682cfc725b9f7ea2b336eaba38b3` (manifesto `linux/amd64` `sha256:75b5c435a83b530caba5923922f93d47b2e3f8b4ad9e79200581122996653e55`) | **ATUALIZAR** para o 26.8.2-3 (o produto se identifica como `Keycloak 26.8.2`, JVM `21.0.13.1`). A disponibilidade de AVX-512 VBMI e as *flags* efetivas da JVM permanecem **indeterminadas** e **não** reabrem a decisão: são verificações da implantação (25.14.11) |

**Adoção dos auxiliares corretivos.** Os passos previstos foram cumpridos na B2.1: (1) proveniência e identidade; (2) validação dos artefatos
por sondas efêmeras; (3) inclusão do modo `definitiva` em `definir_conjunto` (fonte única), sem alterar os modos históricos e **sem**
enfraquecer as recusas, e `.env.example` com o conjunto definitivo; (4) validação focal do conjunto (25.15). O passo (5), executar o
procedimento autorizado, pertence à B2.2 (provisionamento novo, Caminho B). A versão de schema gravada pelo Keycloak 26.8.2-3 em
`migration_model` **não** foi observada: até a observação operacional, a recuperação de backups do conjunto `definitiva` permanece
**bloqueada** (20.2.1).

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
| Novos builds manuais | Condicionados a nova consulta de advisories autorizada imediatamente antes do build, plataforma controlada e registro de proveniência. Consulta de 2026-12-03 (2.1.1) e build local `deploy03.3-b-4d3b0c5` (25.14) realizados |
| Automatização de builds | Bloqueada |
| Publicação de imagens | Bloqueada |

A atualização e a validação da cadeia ESLint (`cross-spawn` ≥ 7.1.0, `minimatch` ≥ 11.0.1) pertencem a uma tarefa própria,
anterior a qualquer automação.

#### 2.1.1. Consulta atualizada de 2026-12-03 (DEPLOY-03.3-B1)

Realizada imediatamente antes do build, na base OSV (`querybatch`) e no endpoint de advisories do npm, enviando somente
ecossistema, nome público e versão. **Nenhum** `npm audit fix`, atualização, alteração de `package.json`/lockfile ou troca de
imagem-base foi feita. As conclusões anteriores **não** foram presumidas: foram reavaliadas.

| Insumo | Cobertura | Resultado |
|---|---|---|
| Frontend (`package-lock.json`, 502 entradas, 491 pares únicos; 397 `dev`, 48 `dev` opcionais, 2 `devOptional`, 18 de produção, 37 de produção opcionais de plataforma) | OSV e npm bulk | Apenas `cross-spawn@7.0.6` (GHSA-ghv9-86vm-4v8m; só Windows) e `minimatch@10.2.6` (GHSA-g3hv-75wg-m249 e **novo** GHSA-c859-jr93-m5j4, `minimatch.escape()`, publicado em 2026-12-01; corrigido na 11.0.8). Todos `dev`, via `eslint` e `@typescript-eslint/typescript-estree`; `minimatch@3.1.5` e os 55 pares de produção **sem** advisory. Ausentes de `node_modules` de produção e de `.next` da imagem nova |
| Componentes vendorizados do Next.js (`next/dist/compiled`) | Inventário preservado (131 registros de `package.json`); a consulta OSV desses componentes **não** está entre as evidências arquivadas | Somente **5** registros trazem versão explícita (`client-only` 0.0.1, `react-is` 19.3.0-canary-278794d7-20261002, `react-refresh` 0.12.0, `regenerator-runtime` 0.13.4, `server-only` 0.0.1); nos outros 126 a versão **não** está determinada pelo manifesto interno. A afirmação relatada na execução anterior (39 pares versionados, sem advisory) **não pôde ser reconciliada** com os artefatos existentes e **não** é mantida (uma leitura complementar do `node_modules` do *checkout*, que **não** é a imagem, achou mais 5 `package.json` aninhados com versão: `@babel/runtime` 7.27.0, `@vercel/og` 1.0.1 e três `@edge-runtime/*`; ainda longe de 39). `cross-spawn` está presente no *runtime* sem versão explícita; a versão `7.0.3` foi identificada pela B1-V como insumo do *bundle* na fonte do Next.js 16.4.5 (**inferida**, não reverificada na B1-R1). Se confirmada, está dentro da faixa do GHSA-ghv9-86vm-4v8m (`>=7.0.0 <7.1.0`), cujo advisory examinado depende de condições específicas do Windows; o *runtime* auditado é Linux. **Decisão consolidada: MANTER** (sem reconstruir o frontend por esse advisory); a versão `7.0.3` permanece **inferida** e o uso real do módulo não foi avaliado. A cobertura pelo `next@16.4.5` (sem advisory no lockfile) não substitui a avaliação individual |
| Backend (JAR: 119 jars; 55 com `pom.properties`, 64 identificados somente pelo nome do arquivo) | OSV Maven | Ver tabela abaixo. Os inventários (nome do arquivo e, para 55 jars, coordenadas Maven) dos 119 jars da imagem nova e dos consultados antes do *build* **coincidem** (a única diferença é o recurso `V4`); isso **não** comprova igualdade binária individual (os SHA-256 dos jars não foram comparados) |
| Plugins e Maven 3.10.0 (`compiler` 3.15.0, `resources` 3.5.0, `jar` 3.5.1, `surefire` 3.5.6, `spring-boot` 4.1.1; 14 artefatos Maven, 9 do Resolver, 4 do Wagon e bibliotecas) | OSV Maven | Somente `guava@33.7.1-jre` (GHSA-xxph-c9ww-hj94), ferramenta de build que não vai para a imagem e não desserializa dados não confiáveis. SHA-256 da distribuição conferido com `distributionSha256Sum`; plugins usados no build com as mesmas versões das consultadas |
| Imagens-base (pacotes dpkg/apk) | OSV Ubuntu 24.04, Debian 12/13, Alpine 3.24 | Temurin JRE: 58 ocorrências, 55 sem correção na distribuição e 3 corrigíveis (`ca-certificates`, `expat`); Node (Debian 12): 114, das quais 8 corrigíveis (`libzstd`, `pam`, `zlib`); PostgreSQL 17.11 (Debian 13): **`postgresql-17` 17.11 afetado por dezenas de CVEs corrigidos na 17.12**, além de `glibc`, `krb5`, `zlib`, `apt`, `shadow`; Caddy (Alpine): `openssl` 3.5.9-r0 (12 CVEs), `busybox`, `zlib`. **Não** foi verificado quais pacotes o processo da aplicação carrega; mitigações: contêineres sem *root* de runtime (API e web), sem capacidades, `no-new-privileges` e sistema de arquivos somente leitura |
| Caddy 2.11.9 (módulos Go e `stdlib`) | OSV Go (147 módulos e `go1.27.3`) | `stdlib` GO-2026-6859 (queda do servidor HTTP/1 por corrida em `MaxBytesReader`; corrigido no Go 1.27.4), `golang.org/x/net` 0.60.0 (GO-2026-6860 e GO-2026-6866, corrigidos na 0.62.0), `go-jose/v3` (3 GHSA), `klauspost/compress` 1.20.1, `otel` 1.46.0 e `x/crypto` 0.57.0 (`openpgp`). Sem `govulncheck` no host: a alcançabilidade **não** foi comprovada. Condições de mitigação anteriores à exposição remota: 25.14.11 |
| Keycloak 26.8.1 (UBI/RHEL 9.8) | Somente versão e SO | Pacotes RPM e jars **não** avaliáveis pelo OSV nesta etapa (limitação de cobertura); imagem não alterada e parada no laboratório |

Advisories do backend (artefatos da imagem nova; inventário coincidente com o da imagem `deploy01-r1`, sem alteração de versão). Nas linhas do Tomcat, a severidade **oficial da Apache** difere da dos agregadores (GHSA/OSV), informada pela auditoria B1-V e não reconsultada na B1-R1:

| Advisory | Componente | Aplicabilidade verificada |
|---|---|---|
| GHSA-9xv2-5v5q-p794 (CVE-2026-65905, autenticador DIGEST): agregadores **crítica**; Apache **baixa** | `tomcat-embed-core` 11.0.24 (corrigido na 11.0.25) | Autenticador DIGEST: o código não o usa (autorização por Spring Security; sem `web.xml`, `server.xml`, `context.xml`, `Realm`, autenticador ou customizador do Tomcat, conferido por busca) |
| GHSA-gcx9-497g-6cp6 (CVE-2026-65182, contorno de *security constraint* conforme a ordem dos caminhos): agregadores **crítica**; Apache **importante** | `tomcat-embed-core` 11.0.24 (corrigido na 11.0.25) | *Constraints* de segurança do Tomcat: não usadas (mesma busca); a autorização é do Spring Security |
| GHSA-h3x4-894j-xpx5 (CVE-2026-68525, autenticação FORM): agregadores **crítica**; Apache **baixa** | `tomcat-embed-core` 11.0.24 (corrigido na 11.0.25) | Autenticador FORM: o código não o usa (mesma busca) |
| GHSA-f525-44xv-f2qj (CVE-2026-65637, HTTP/2 e *strict SNI*): agregadores **crítica**; Apache **moderada** | `tomcat-embed-core` 11.0.24 (corrigido na 11.0.25) | A API não habilita TLS nem HTTP/2 (sem configuração em `src/main`). No laboratório: sem *h2c* com conhecimento prévio (conexão encerrada) e sem *upgrade* `h2c` (resposta `401`, sem `101`) |
| GHSA-p6pp-m3f8-5c89 (alta, ReDoS) | `jackson-core` 3.1.5 e 2.21.5 | Alcançável por coerção de *string* para número. O leitor estrito do registro (`DoubleSomenteComoNumeroJson` e coerção `Fail`) rejeita *strings*: no laboratório, latitude em *string* com 1.000 a 160.000 dígitos recebeu `400` em 5 a 7 ms (controle positivo: latitude numérica válida, `201`) |
| GHSA-7hhh-6rmp-j9qf, GHSA-cxp5-3px4-pw24, GHSA-wv8q-qhhj-9h54, GHSA-gx83-3vf8-gh7j, GHSA-q4xh-88c3-wmh7, GHSA-wjgm-6hv5-3cvf | `jackson-core`/`jackson-databind` 3.1.5 e 2.21.5 | Recursos não usados no código-fonte (`DataInput`, `@JsonIdentityInfo`, `@JsonTypeInfo`, *default typing*, `XMLGregorianCalendar`, `Path`); verificado por busca no código, **sem** teste dinâmico individual. O Jackson 2 (e o Guava) entram via `google-genai`, que os declara no próprio POM (integrações de IA desabilitadas) |
| GHSA-xxph-c9ww-hj94 | `guava` 33.4.0-android (declarado pelo `google-genai`) | Desserialização Java nativa de dados não confiáveis: sem `ObjectInputStream` no código; integrações de IA desabilitadas |

**Alcance das conclusões de aplicabilidade.** A decisão para cada advisory acima decorre da **configuração e do código auditados**
(busca no código-fonte e testes dinâmicos apenas onde indicado), não da severidade. Manter as versões atuais **não** comprova a ausência
de vulnerabilidades: configurar autenticadores, *realms*, *constraints*, TLS ou HTTP/2 no Tomcat, ou habilitar as integrações de IA
(que trazem o Jackson 2 e o Guava via `google-genai`), invalida a análise e exige reavaliação. A análise do Jackson e do Guava vale
**somente** com a IA desabilitada. As decisões consolidadas estão na tabela abaixo.

**Decisões consolidadas de segurança (2026-12-03; B1-V, B1-V2 e B1-R2).** *Build* **local liberado**: as dependências são as mesmas das
imagens já aprovadas (nenhuma versão foi alterada), o *build* é local, aditivo e reversível e as imagens não foram publicadas. As decisões
abaixo valem **somente** para a configuração auditada (inclusive a **IA desabilitada**, sem autenticadores, *realms*, *constraints*, TLS ou
HTTP/2 do Tomcat) e **não** representam ausência absoluta de vulnerabilidades; **não** devem ser reabertas sem alteração material da
configuração ou evidência nova:

| Componente | Decisão | Observação |
|---|---|---|
| Tomcat 11.0.24 (CVE-2026-65905 baixa; CVE-2026-65182 importante; CVE-2026-68525 baixa; CVE-2026-65637 moderada, classificações da Apache) | **MANTER** | Mecanismos afetados não usados; ver aplicabilidade acima |
| Jackson 2.21.5 e 3.1.5 | **MANTER** | Leitor estrito (`400`); recursos não usados; Jackson 2 só via `google-genai` (IA desabilitada) |
| Guava | **MANTER** | Sem `ObjectInputStream`; IA desabilitada; `guava` 33.7.1-jre do build não vai para a imagem |
| `cross-spawn` e `minimatch` do *lockfile* (desenvolvimento) | **MANTER** | Ausentes do *runtime* e de `.next` da imagem; Windows/`dev` |
| `cross-spawn` vendorizado pelo Next.js (7.0.3 **inferida**) | **MANTER** | Presente; advisory examinado depende de condições do Windows; *runtime* Linux; sem reconstrução do frontend |
| Bases Temurin e Node.js | **MANTER** | Carregamento efetivo de bibliotecas e caminhos específicos dos advisories **não** verificados; sem reconstrução generalizada |
| Base Alpine do Caddy | **MANTER** | Idem |
| Caddy 2.11.9 | **MANTER** | Condições anteriores à exposição remota em 25.14.11 (`read_body` etc.) |
| PostgreSQL 17.11 | **ATUALIZAR PARA 17.12** | Condições em 25.14.11; adoção em 2 |
| Keycloak 26.8.1 | **ATUALIZAR PARA 26.8.2-3** | Verificações da implantação em 25.14.11; adoção em 2 |

Permanecem **bloqueadas** a implantação definitiva e a exposição pública até a autorização explícita das etapas correspondentes.
**Limitações:** OSV não cobre pacotes RPM nem jars do Keycloak; sem `govulncheck` (alcançabilidade do GO-2026-6859 não avaliada);
componentes vendorizados do Next.js em sua maioria sem versão (**131 registros, 5 versões explícitas** e **39 pares relatados não
reconciliados**); pacotes de SO avaliados por nome e versão de origem, sem verificar quais são carregados; os resultados valem para o
instantâneo de 2026-12-03. As evidências brutas estão em 25.14.

### 2.2. Verificação das imagens

```bash preparar
# 1. As imagens preparadas devem existir localmente com a identidade esperada (a stack nunca baixa nem constrói).
verificar_imagens
```

`verificar_imagens` aceita um único modo opcional. Sem argumento ou com `anterior`, exige a dupla da DEPLOY-02 (todas as chamadas
deste guia sem argumento usam este modo); com `nova`, exige a dupla da DEPLOY-03.3-B (`nova` só deve ser usado na atualização persistente
autorizada e na recuperação conforme a seção 20.2.1); com `definitiva`, exige o conjunto definitivo (25.15: a mesma dupla da DEPLOY-03.3-B com
PostgreSQL 17.12 e Keycloak 26.8.2-3). **Em cada modo** o `.env` deve conter exatamente as referências literais da dupla
(seção 2) e cada uma deve resolver para o ID completo fixado: alias, referência por digest, `tag@digest`, ID completo ou curto e outra tag
que resolva para o mesmo ID são recusados, assim como as misturas entre os conjuntos e qualquer referência que resolva para ID divergente
ou ausente. As três imagens oficiais devem ser exatamente as referências por digest **do modo** (seção 2), com o digest do índice, o `RepoDigests` e o
digest do manifesto `linux/amd64` confirmados nos metadados locais do Docker. Modo desconhecido, vazio, com caixa diferente ou com mais de um
argumento, `.env` sem os parâmetros e metadados insuficientes (por exemplo, sem `Descriptor`) são recusados. A função não executa *pull*,
*retag* nem altera imagens. Nos modos históricos (`anterior` e `nova`), as imagens oficiais continuam sendo as da campanha B1 (PostgreSQL 17.11,
Keycloak 26.8.1, Caddy 2.11.9) e os auxiliares corretivos são **recusados**; no modo `definitiva`, só os auxiliares corretivos (com o mesmo
Caddy) são aceitos. `preparar_estado [modo]` grava no `.env` do estado as **cinco** referências e o `BUILD_REVISION` do modo (de
`definir_conjunto`), de modo que o conteúdo do `.env.example` (hoje o conjunto `definitiva`) não altera os modos históricos.

**Modelo efetivo do Compose (B1-R2).** O `.env` **não** é a fonte final: o Docker Compose dá precedência às variáveis **exportadas no
shell** sobre o arquivo de ambiente, de modo que `DEMO_API_IMAGE=… docker compose up` ou uma variável exportada numa sessão anterior
alteram a imagem efetivamente iniciada sem alterar o `.env`. Por isso, depois das conferências locais, `verificar_imagens` chama
`conferir_modelo_imagens`, que lê `demo config --format json` (mesmos arquivo Compose, `--env-file`, nome do projeto e diretório da operação
subsequente, pois ambas usam a função `demo`) e **recusa**: falha ao resolver o modelo; nome do projeto diferente de `PROJETO`; conjunto de
serviços diferente dos seis esperados (serviço obrigatório ausente ou serviço extra não verificado); serviço sem imagem; **imagem efetiva
diferente da aprovada** em qualquer um dos seis serviços (`api`, `web`, `proxy`, `app-postgres`, `identity-postgres`, `keycloak`), inclusive
mistura das duas duplas; **plataforma efetiva diferente de `linux/amd64`**; e imagem sem manifesto `linux/amd64` ou sem metadados de
plataforma. A plataforma **não** é presumida: o Compose do repositório não a declara, então vale a declarada no serviço (modelo), senão
`DOCKER_DEFAULT_PLATFORM` do **ambiente resolvido pelo Compose**, senão a do daemon (`docker version --format '{{.Server.Os}}/{{.Server.Arch}}'`).

**Plataforma efetiva (B1-R3, mecanismo corrigido na B1-R4).** O Compose não lê `DOCKER_DEFAULT_PLATFORM` só do shell: ele também a recebe do
arquivo indicado por `--env-file` (o shell vence o arquivo), e o modelo `config --format json` **não** a reflete no campo `platform` (observado no
Compose 5.3.1). A B1-R3 lia a variável no texto de `config --environment`, que **não** delimita valores multilinha: uma linha
`DOCKER_DEFAULT_PLATFORM=…` contida no valor de **outra** variável era tomada pela definição legítima e podia substituir a plataforma do daemon
(auditoria B1-V4). Desde a B1-R4, `conferir_modelo_imagens` obtém o valor pela **interpolação nativa** do próprio Compose: repete a consulta do modelo
com o **mesmo** contexto Docker (`DOCKER_CONTEXT`, `DOCKER_HOST` da sessão), `--env-file`, nome do projeto, diretório e arquivo Compose da função
`demo`, acrescentando por stdin (`-f -`, confirmado no Compose 5.3.1) um arquivo **sintético** de uma única chave de extensão,
`x-verificacao-plataforma: "${DOCKER_DEFAULT_PLATFORM:-}"`, e lê o valor como **string JSON** (limites inequívocos). Esse arquivo existe somente nessa
consulta de leitura: não é gravado em disco nem usado por `up`, `run` ou qualquer outra operação. A resposta só é aceita se for JSON, se o modelo
operacional (`demo config --format json`) **não** contiver a chave, se o valor for texto com caracteres de plataforma
(`[A-Za-z0-9._/-]*`) e se o restante da resposta for **idêntico** ao modelo operacional (mesmo projeto e mesma configuração, o que comprova que a chave
sintética não alterou nada); caso contrário, recusa como resposta **malformada ou ambígua**. Uma falha da consulta (código diferente de zero) recusa
e nunca equivale a "variável ausente". O ambiente integral **não** é mais consultado, impresso, arquivado nem incluído em mensagens. A sintaxe
`${VAR:-}` preserva a semântica anterior: chave ausente ou com valor **vazio** é tratada como não definida e passa ao nível seguinte (plataforma do
daemon); o efeito do valor vazio sobre um `up` real **não** foi observado (nenhum serviço foi criado). A precedência permanece: plataforma declarada no
serviço (modelo) > `DOCKER_DEFAULT_PLATFORM` resolvida pelo Compose (shell > `--env-file`) > plataforma do daemon; qualquer resultado diferente de
`linux/amd64` recusa, com a origem do valor na mensagem. Do modelo só se extraem nome, serviços, imagem e plataforma; ele **nunca** é impresso
(pode conter segredos) e é comparado por stdin, nunca por argumento de linha de comando.

**Marcador `imagens` e barreira da subida.** A aprovação é o arquivo `trabalho/etapas/imagens`, cujo conteúdo é o **modo** aprovado.
`verificar_imagens` **invalida** a aprovação anterior (remove o marcador, `invalidar_aprovacao_imagens`) **antes da conferência da sessão e de
qualquer outra conferência**, desde que o diretório de estado seja **identificável com segurança**: `DEMO_RUNTIME_DIR` absoluto e igual ao seu
**caminho físico** (`cd -P … && pwd -P`), o que recusa link simbólico no próprio diretório ou em **qualquer ancestral** e caminhos com `.`, `..`,
`//` ou barra final; `trabalho` e `trabalho/etapas` existentes, sem link simbólico, e `trabalho/etapas` também igual ao seu caminho físico (B1-R4;
a B1-R3 conferia só `trabalho` e `trabalho/etapas` e podia remover, através de um link no diretório ou num ancestral, o marcador de **outro**
estado). Só o sucesso integral (inclusive o modelo efetivo) grava o marcador de novo. Assim, uma sessão recusada (projeto inválido, `.env` ausente
ou de outro estado), uma recusa, um modo inválido ou um erro de uso deixam o marcador **ausente**: uma aprovação antiga nunca sobrevive a uma nova
tentativa recusada. Se o estado **não** for identificável com segurança, a função recusa **sem** remover nenhum arquivo (nenhum outro estado é
tocado); se a remoção falhar (por exemplo, `imagens` é um diretório), recusa e **interrompe** a operação, informando que o marcador antigo pode
permanecer, e `reverificar_imagens` **não** declara a aprovação como invalidada nesse caso; qualquer nova tentativa repete a verificação completa.
Por isso `DEMO_RUNTIME_DIR` (e o `DEMO_STATE_DIR` gravado no `.env`) deve ser o caminho físico: se `$HOME` ou outro ancestral for um link
simbólico, use o caminho resolvido por `pwd -P`. A garantia vale para o ambiente operado somente por estes procedimentos; corridas com alterações
concorrentes dos diretórios não são tratadas (risco classificado como aceitável no ambiente controlado). `reverificar_imagens` (usada por `subir_stack`, `preparar_clusters`, `bootstrap_identidade`, `provisionar_inicial`,
`provisionar_restaurado`, `recuperar_autoridade_admin`, `validar_restaurado` e `atualizar_aplicacao`) também invalida a aprovação quando a sessão
é recusada, lê o modo do marcador e executa **de novo, na mesma sessão e com os mesmos parâmetros**, a verificação **completa**; sem marcador,
com marcador vazio ou sem modo válido (formato anterior à B1-R2) ela recusa e nada é alterado, e uma alteração de referência ou de plataforma
posterior à aprovação é detectada **antes** da operação, que só prossegue com o retorno explícito `0` (nenhum bloco depende de `set -e`). Um
marcador vazio, deixado por uma versão anterior das funções, exige executar `verificar_imagens` outra vez. As referências aprovadas dos dois modos
estão num único lugar (`definir_conjunto`), usado pela verificação, pela preparação do estado e pela compatibilidade do backup.

**Pré-requisitos do ambiente para esta verificação** (a função recusa se faltarem; nada é alterado): armazenamento de imagens **containerd**
do Docker; metadados `Descriptor` disponíveis nas imagens; suporte a `docker image inspect --platform` (**API Docker 1.49 ou superior**;
observados 1.55 na B1-R2); daemon e imagens `linux/amd64`, compatíveis com os artefatos aprovados; `jq` no host. Sem eles, a verificação
recusa, e as configurações do daemon **não** devem ser alteradas por este guia.

Validação focal da B1-R1 (preservada): 63 casos sobre a função **extraída deste documento** (com `falhar`, `param`, `exigir_sessao`,
`exigir_etapa` e `concluir_etapa` também extraídas e um `.env` sintético de imagens): **41 sem simulação** e **22 simulados**. Dos 41 casos
sem simulação, **12 consultam efetivamente o Docker** (aprovações e recusas decididas por `docker image inspect` real, entre elas os
aliases reais por digest e `tag@digest` e os IDs completo e curto); os **outros 29 terminam em guardas locais** (comparação das referências
literais, modo inválido, argumentos, `.env` sem parâmetros e etapa ausente) antes de qualquer consulta. Os 22 simulados usam um invólucro de
`docker image inspect` que altera a resposta de **uma** imagem (ID divergente, imagem ausente, digest do índice, `RepoDigests`, manifesto e
arquitetura divergentes, metadados insuficientes), pois os casos negativos exigiriam alterar as imagens. Resultado: **3 aceitações e 60
recusas esperadas, nenhuma falha na matriz final**, com o código de saída e a ausência da etapa `imagens` conferidos em cada caso. Contra a
função da B1, o mesmo conjunto detectou **25 aceitações indevidas** (aliases, IDs diretos e auxiliares). **Limitação:** quatro casos foram
corrigidos durante a execução da R1 e suas versões iniciais não estão arquivadas; os simulados exercitam o fluxo de decisão da função, **não**
o comportamento de imagens adulteradas no Docker.

Validação focal da B1-R2 (seção 25.14.13): os 63 casos foram preservados (com `.env` sintético completo, exigido pelo modelo efetivo) e
62 casos novos cobrem o modelo efetivo, as variáveis exportadas, a plataforma, os marcadores, a subida e a atualização focal. A B1-R3
(seção 25.14.14) reexecutou esses 125 casos e acrescentou 61 (plataforma do ambiente resolvido, marcadores, entradas e fluxos de recuperação).
A B1-R4 (seção 25.14.15) acrescentou 56 casos focais (plataforma estruturada, marcadores, manifestos, inatividade dos escritores e vínculo da
restauração) e reexecutou as regressões da R2 e da R3. A B2.1 (seção 25.15) acrescentou 68 casos focais do modo `definitiva` (aceitação dos três
modos, misturas, *overrides*, plataforma, marcadores, `preparar_estado` e compatibilidade de backups).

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
| Pendência válida, autoridade presente e marcador `criada` **vazio**, em formato anterior (UUID puro) ou com procedência de **outro** ambiente | Retomada normal; a exclusão da autoridade exige `recuperar_autoridade_admin --autorizar-temporario <ID>` (a recuperação interrompe antes de alterar nada enquanto o ID não for confirmado); o registro não é migrado |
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

`recuperar_autoridade_admin` é a **única** entrada documentada do modo `--recuperar-autoridade`: confere a sessão, aceita somente
`--redefinir-senha-operador <UUID>` (seção 12.3) e `--autorizar-temporario <UUID>` (repetível, seção 12.4), recusa qualquer outra opção ou ID
fora do formato e só então executa a rechecagem completa das imagens; o provisionador é chamado **somente** depois do retorno `0` (projeto,
`.env` e contexto Docker da sessão), e uma falha dele é propagada. Por exemplo, para autorizar a exclusão de uma autoridade cujo ID foi
confirmado: `recuperar_autoridade_admin --autorizar-temporario <ID-confirmado>`. As operações internas do provisionador depois dessa chamada
(parada, bootstrap offline e religação do Keycloak) permanecem as descritas acima.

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
então os papéis faltantes são atribuídos. É um **modelo** (sessão com os blocos `funcoes`; substitua `<ID-confirmado>` pelo ID do
diagnóstico). A chamada passa pelo **mesmo** ponto de entrada protegido da seção 12.2 (`recuperar_autoridade_admin`), que confere a sessão,
aceita somente `--redefinir-senha-operador <UUID>` e `--autorizar-temporario <UUID>` e **só** chama o provisionador (com `--projeto`,
`--recuperar-autoridade` e essas opções, no mesmo contexto Docker, projeto e `.env` da sessão) depois do retorno `0` da rechecagem completa
das imagens (`reverificar_imagens`); uma recusa não alcança o provisionador. **Não** chame `provisionar-identidade.sh --recuperar-autoridade`
diretamente: o modo de recuperação para, executa e religa o Keycloak, e a chamada direta contorna a barreira das imagens.

```bash
recuperar_autoridade_admin --redefinir-senha-operador <ID-confirmado>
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
   cluster verificado). Na **recuperação**, use `recuperar_autoridade_admin --autorizar-temporario <ID>` (seção 12.2), nunca o
   provisionador com `--recuperar-autoridade` diretamente; o modelo abaixo é do modo online (`--remover-admin-temporario`), que não
   para, não executa e não religa serviços.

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
verificação **atual** das imagens (`reverificar_imagens`, seção 2.2) e da checagem somente leitura do ingresso cidadão (`subir_stack`, definida nos blocos
`bash funcoes`):

```bash
export DEMO_RUNTIME_DIR="$HOME/.local/state/pre-hospitalar/demo"   # o diretório de estado desta stack
PROJETO=pre-hospitalar-demo
verificar_imagens                                # aprova (e registra o modo de) o conjunto de imagens desta sessão (seção 2.2)
subir_stack -d --wait --no-build --pull never    # = reverificar_imagens + conferir_ingresso_cidadao + demo up (seções 2.2 e 25.4)
```

`conferir_ingresso_cidadao` roda **antes** de o Compose recriar qualquer serviço e recusa, sem alterar nada, o estado cujo modelo
efetivo tenha portas HTTPS e cidadã inválidas (fora de 1024-65535) ou iguais, ou cujo diretório
`<DEMO_STATE_DIR>/secrets/ingresso-cidadao` não exista, não seja um diretório ou não seja legível e atravessável. O motivo: o
`proxy` e o `web` montam esse diretório com `create_host_path: false`, e um `up` que os recrie sem ele **falha e derruba o
HTTPS local**, inclusive com o ingresso remoto desabilitado. O diretório **pode estar vazio** (ingresso remoto desabilitado); a
checagem nunca o cria nem altera segredos ou permissões. Em estados anteriores à DEPLOY-03.3-A, crie-o explicitamente antes
(seção 25.4). O `docker compose … up` direto, sem `subir_stack`, **não** é equivalente: não executa a checagem do ingresso cidadão **nem** a
verificação das imagens (um `up` com variável exportada no shell pode iniciar outra imagem), e **não** deve ser usado. Se não houver aprovação
atual (marcador ausente, invalidado por uma recusa ou sem modo, como o deixado por versões anteriores das funções), `subir_stack` recusa e
nada é alterado: execute `verificar_imagens` (ou `verificar_imagens nova`, conforme a seção 25.14.10) e repita.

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

Use as funções `demo` e `subir_stack` dos blocos `bash funcoes`, com `PROJETO=pre-hospitalar-demo`. Toda operação que possa iniciar ou recriar serviços (iniciar a stack parada, reiniciar um serviço, `up` após atualização, `--force-recreate`, mudança de variáveis do ingresso cidadão) deve passar por `subir_stack`, que refaz a verificação das imagens (seção 2.2) e a checagem do ingresso cidadão. `demo start`, `demo restart`, `docker start`/`docker restart` e o `up` direto **não** são procedimentos deste guia: `start` e `restart` reutilizam contêineres **já criados** sem conferir a imagem efetivamente associada a eles, e a verificação do modelo Compose **não** atesta essa imagem. Para conferir, sem alterar nada, a referência e o ID da imagem de cada um dos seis contêineres permanentes, use `imagens_em_uso` (blocos `funcoes`) e compare com a seção 2.

| Operação | Comando | Efeito |
|---|---|---|
| Estado | `demo ps`; imagens efetivas dos contêineres: `imagens_em_uso` | somente leitura |
| Parar | `demo stop` | mantém contêineres, redes e volumes; não inicia nem recria nada |
| Iniciar (stack parada) | comando cotidiano: `subir_stack -d --wait --no-build --pull never` (seção 14) | precedido da verificação atual das imagens e do ingresso cidadão; o `up` reaproveita ou recria os contêineres conforme o modelo efetivo aprovado. **Não** use `demo start` |
| Reiniciar um serviço | `subir_stack -d --force-recreate --no-deps --wait --no-build --pull never <serviço>` (mesmo padrão da seção 21) | contêiner **novo** com a imagem aprovada; `--no-deps` não verifica as dependências (confira-as antes com `exigir_saudaveis`). **Não** use `demo restart` |
| Recriar | `subir_stack -d --force-recreate --wait --no-build --pull never` | contêineres novos, volumes preservados; confere antes o diretório da prova e as portas (seção 14) |
| Recriação focal da aplicação (`api`, `web`, `proxy`), **somente** na atualização persistente autorizada | `atualizar_aplicacao "$B"` = `subir_stack -d --force-recreate --no-deps --wait --no-build --pull never api web proxy` com os guardas da seção 25.14.10 | `--force-recreate` recria os **três** contêineres selecionados (o `proxy` também, pois o `Caddyfile` é *bind mount*: alterar o conteúdo do arquivo **não** altera a configuração do serviço no Compose); `--no-deps` impede a recriação automática das dependências nesta operação, **sem** substituir as verificações de saúde, que a função exige antes. **Não** é um procedimento de implantação suficiente por si só |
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
`keycloak`), **confirma positivamente a inatividade deles** (abaixo), gera os dois dumps e o `origem.json` e os religa. O `origem.json` registra, sem segredos: projeto, bancos,
papéis proprietários, volumes, identidade física de cada cluster, versão do `pg_dump`, histórico Flyway, contagens por
tabela e, da identidade, realms, clientes da aplicação, IDs das contas e contagens de credenciais. Registra também o bloco
`oidc`, somente com campos **públicos**: realm, client ID, porta, emissor, origem pública e callback efetivos da origem
(modelo Compose) e, do cliente `pre-hospitalar-bff` no banco, habilitação, redirect URIs, web origins e `frontendUrl` do
realm (nenhum segredo do cliente). Uma origem com configuração OIDC incoerente é recusada antes do backup. O `SHA256SUMS` cobre
**exatamente** `app.dump`, `identidade.dump` e `origem.json` e só é escrito depois do sucesso de todos os dumps; um backup
com falha fica em `<carimbo>.incompleto` e não é utilizável. **O backup da identidade é material sensível** (contém
hashes de senha, credenciais TOTP e o segredo do cliente): proteja-o e não o inclua em evidências compartilháveis.

A religação dos escritores passa por `subir_stack` e, portanto, **exige a aprovação atual das imagens** (seção 2.2): execute
`verificar_imagens` (no modo que corresponde às imagens em uso) **antes** do backup. Sem ela, o backup é concluído, mas os escritores **não** são
religados (a função avisa) e permanecem parados até uma nova subida autorizada.

**Inatividade dos escritores antes do primeiro dump (B1-R4).** O `stop` de `api` e `keycloak` não alcança contêineres **avulsos** do mesmo projeto
(por exemplo, um `bootstrap-admin` de `compose run keycloak` cujo cliente perdeu a resposta, que continuaria escrevendo no banco de identidade).
Depois do `stop` e **antes** do primeiro `pg_dump`, `fazer_backup` executa `consumidores_inativos "$PROJETO" api keycloak`, a mesma guarda já usada
na restauração: ela lista **todos** os contêineres de cada serviço no projeto, sem filtro de `oneoff` (permanentes e avulsos de `compose run`), e só
aprova ausência confirmada ou contêineres `exited`/`created` com labels do projeto e do serviço coerentes. Escritor permanente ou avulso ativo
(`running`, `paused`, `restarting`, `removing`, `dead` ou outro), identificador malformado, inspeção ou consulta com falha **recusam**: nenhum dump
é gerado, o diretório vai para `<carimbo>.incompleto`, `B` não é definido e nada é publicado como concluído. A mensagem informa que a parada de
`api` e `keycloak` foi solicitada por este backup e que eles **não** são religados automaticamente (um avulso ativo não pode coexistir com o
Keycloak permanente, regra já aplicada pelo provisionador): acompanhe o avulso sem removê-lo sem análise (seção 22) e, depois do término
confirmado, religue pela retomada controlada (`subir_stack -d --wait --no-build --pull never api keycloak`). Nenhum contêiner avulso é parado,
removido ou alterado pelo procedimento. Outros contêineres que não pertençam aos serviços `api`/`keycloak` do projeto (por exemplo, iniciados
fora destes procedimentos) não são cobertos (seção "Funções operacionais e barreiras").

**Registro das imagens vinculado ao backup (B1-R3; manifestos desde a B1-R4).** O `origem.json` não muda de formato; `fazer_backup` grava, **no momento da captura**, um
registro complementar no mesmo diretório:

- `imagens.json` (formato `registro-imagens-v2`): para cada um dos seis contêineres **permanentes** do projeto, a referência com que foi criado
  (`.Config.Image`), o ID da imagem associada (`.Image`, que no armazenamento containerd é o digest do **índice** OCI multiplataforma) e o
  **manifesto efetivamente selecionado** para o contêiner (`.ImageManifestDescriptor`: digest e plataforma), lidos por `imagens_em_uso` **antes** de
  suspender os escritores. `imagens_em_uso` exige labels de projeto e serviço iguais aos da sessão, contêiner permanente único
  (`oneoff=False`, `container-number=1`), manifesto presente e bem formado, plataforma `linux/amd64` e digest **igual** ao do manifesto
  `linux/amd64` da imagem associada nos metadados locais (`docker image inspect --platform linux/amd64`); ausência, ambiguidade, contêiner
  avulso, manifesto ausente, divergente ou de outra plataforma e falha de consulta recusam o backup **sem** suspender nada. Índice, manifesto
  de plataforma e ID local permanecem distintos no registro; a versão efetiva do Keycloak registrada no próprio banco de identidade
  (`migration_model`: a versão gravada pelo último Keycloak que iniciou sobre o banco, `SQL_KEYCLOAK_VERSAO`), lida com os escritores suspensos;
  o histórico Flyway (igual ao do `origem.json`); e a identificação do backup (SHA-256 do `SHA256SUMS`, projeto e data do `origem.json`);
- `IMAGENS.SHA256SUMS`: manifesto próprio do registro. O `SHA256SUMS` continua cobrindo **exatamente** os três arquivos (seção 20.1) e é,
  por sua vez, vinculado pelo registro; adulterar ou trocar o registro, ou associá-lo a outro backup, é detectado por `conferir_registro_imagens`,
  que também exige o formato `registro-imagens-v2` com manifesto e plataforma `linux/amd64` em cada serviço. Os auxiliares precisam registrar o
  **manifesto aprovado** da seção 2 (`conjunto_do_backup`); `api` e `web` mantêm a identificação pela referência e pelo ID fixados, com o manifesto
  conferido na captura contra os metadados locais (nenhum digest de manifesto da dupla é fixado por este guia).

Uma falha ao obter a versão do Keycloak ou ao gravar o registro deixa o backup `<carimbo>.incompleto`. A existência da tabela `MIGRATION_MODEL`
(colunas `VERSION` e `UPDATE_TIME`, com unicidade de ambas desde o 26.2.6) foi conferida no *changelog* da imagem aprovada do Keycloak 26.8.1
(somente leitura); o valor efetivamente gravado por esse Keycloak (esperado `26.8.1`) **não** foi observado num banco real nesta etapa: a primeira
captura real o confirma, e qualquer outro valor torna a compatibilidade **não comprovada** (falha segura).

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
- compatibilidade do backup **efetivamente recebido** com o **modo aprovado** das imagens do destino (`trabalho/etapas/imagens`, ausente ou
  sem modo válido recusa): `conferir_compatibilidade_backup` (seção 20.2.1: registro íntegro e vinculado no formato com manifestos, conjunto
  aprovado com os manifestos dos auxiliares, histórico Flyway coerente, versão do Keycloak determinada e aceita, backup pós-`V4` só no modo
  `nova`) é exigida **antes** do primeiro `pg_restore` (B1-R4), e não apenas depois da restauração;
- vínculo com o backup autorizado na preparação (B1-R4): `preparar_estado <modo> <backup>` grava em `trabalho/backup-autorizado` a identidade
  do backup (caminho físico e SHA-256 do `SHA256SUMS` e do `IMAGENS.SHA256SUMS`), o modo e o destino (projeto e estado físico); o backup
  informado a `restaurar_par` (e o modo aprovado) precisa produzir **exatamente** o mesmo vínculo. Outro diretório, o
  mesmo diretório com conteúdo substituído ou outro modo são recusados sem nenhum `pg_restore`. A autorização é **obrigatória** (B1-R5):
  `trabalho/backup-autorizado` ausente, que não seja arquivo regular, que seja link simbólico, ilegível ou diferente (byte a byte) do vínculo
  calculado agora também interrompe `restaurar_par` **antes** de `validar_destino_restauracao` e de qualquer `pg_restore`; não há exceção para
  destino sem autorização — prepare o destino com `preparar_estado <modo> <backup>`;
- `validar_destino_restauracao`: projeto diferente do de origem; nenhuma restauração anterior neste destino; `api` e
  `keycloak` **comprovadamente inativos** (`consumidores_inativos`); destino efetivo dos dois clusters conferido (projeto, contêiner, arquivo Compose,
  volume, montagens, rede, guard e identidade física); identidade física **diferente** da origem; banco e papel
  proprietário iguais aos do backup; cada dump pertencente ao banco correspondente (`pg_restore -l`); bancos **vazios**;
  papel proprietário existente, sem privilégios administrativos e dono do banco.

Cada restauração usa `--exit-on-error --single-transaction` e é registrada em `trabalho/restauracao.estado`, cuja segunda linha
(`vinculo {…}`) registra a identidade do backup **efetivamente usado nos dois `pg_restore`**, o modo e o destino. Depois das duas restaurações,
a identidade e os checksums do backup são conferidos de novo; só então a última linha `completo <SHA-256 do vínculo>` e a etapa `restaurado` são
gravadas. Uma restauração parcial, com falha ou com o backup alterado durante a operação **não** recebe o indicador de conclusão.

### 20.2. Procedimento

Em uma **nova sessão**, a partir da raiz do repositório, cole os blocos `bash funcoes` e então:

```bash restaurar
# 1. Destino isolado: OUTRO projeto, OUTRO estado e OUTRA sub-rede; a MESMA porta pública da origem.
ORIGEM_ESTADO="${ORIGEM_ESTADO:-$HOME/.local/state/pre-hospitalar/demo}"   # estado do ambiente de origem (somente leitura)
ORIGEM_PROJETO="${ORIGEM_PROJETO:-}"                                         # OBRIGATÓRIO: projeto de origem a interromper na troca (confirmação explícita)
B="${B:-}"                                                                   # diretório do backup de origem (backups/<carimbo>)
IMAGENS_MODO="${IMAGENS_MODO:-}"                                             # OBRIGATÓRIO: anterior | nova | definitiva, COMPROVADO pelo registro do backup (seção 20.2.1); vazio é recusado
export DEMO_RUNTIME_DIR="${DEMO_RUNTIME_DIR:-$HOME/.local/state/pre-hospitalar/demo-restauracao}"
PROJETO="${PROJETO:-pre-hospitalar-restauracao}"
PORTA_HTTPS="${PORTA_HTTPS:-8443}"
SUBREDE="${SUBREDE:-10.213.78.0/24}"
IP_PROXY="${IP_PROXY:-10.213.78.10}"
umask 077
validar_backup "$B"
preparar_estado "$IMAGENS_MODO" "$B"   # comprova a compatibilidade (20.2.1) ANTES de criar o estado e grava no .env a dupla do modo
verificar_imagens "$IMAGENS_MODO"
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
# 3. Validação do destino SEM efeito sobre a origem (inclui imagens, plataforma e compatibilidade com o backup); troca controlada (a
#    origem confirmada só é parada depois da aprovação do destino, a parada é confirmada e o destino é revalidado antes de subir);
#    depois, o provisionador deve só preservar.
validar_restaurado "$B"
trocar_para_restaurado "$B" "$ORIGEM_ESTADO" "$ORIGEM_PROJETO"
provisionar_restaurado
```

Os blocos são **modelos** com parâmetros: defina `ORIGEM_ESTADO`, `ORIGEM_PROJETO`, `B` e `IMAGENS_MODO` (seção 20.2.1) com os valores
reais antes de colá-los. A ordem do bloco 1 é deliberada: `preparar_estado "$IMAGENS_MODO" "$B"` comprova a compatibilidade entre o backup e o
modo (`conferir_compatibilidade_backup`) **antes** de criar o estado, copia o `.env.example` (que traz o conjunto `definitiva`) e grava nele, pelo mesmo
mecanismo dos demais parâmetros, o conjunto do modo (`DEMO_API_IMAGE`, `DEMO_WEB_IMAGE`, `DEMO_POSTGRES_IMAGE`, `DEMO_KEYCLOAK_IMAGE`,
`DEMO_PROXY_IMAGE` e `BUILD_REVISION`, conferidos em seguida); só depois
`verificar_imagens "$IMAGENS_MODO"` confere imagens, modelo efetivo e plataforma, e só com essa aprovação as etapas seguintes (segredos,
certificados e `preparar_clusters`) prosseguem. Uma incompatibilidade não cria o estado; como cada etapa exige a anterior, nenhum cluster é
preparado. `preparar_estado` também grava o vínculo do destino com o backup e o modo (`trabalho/backup-autorizado`, seção 20.1): trocar `B` entre
os blocos, ou o conteúdo do diretório de `B`, faz `restaurar_par` recusar **antes** de qualquer `pg_restore`, e o bloco 3 recusa um `B` diferente
do par efetivamente restaurado **antes** de parar a origem. O `.env` não deve ser editado à mão para trocar a dupla. O provisionador deve responder "preservado" para o tema, o cliente e as três contas. Não execute o bootstrap nem a
importação do realm em um destino de restauração. Um `pg_restore` sobre banco **não vazio** já é recusado pela
pré-condição; se ocorrer, falha explicitamente (`already exists`) e, por usar transação única, não altera o banco. Nenhuma
sessão em memória é recuperada. Na validação da DEPLOY-02, a restauração em projeto isolado recuperou ocorrência,
avaliação, autoria, histórico Flyway, realm, contas, cliente e TOTP; um registro feito **depois** do backup não foi
recuperado (o RPO é o intervalo entre backups).

### 20.2.1. Seleção das imagens conforme o estado do backup

A recuperação **não** usa automaticamente a dupla anterior para qualquer backup, e a escolha manual de `IMAGENS_MODO` **não** basta: o modo
precisa ser **positivamente comprovado** pelo registro vinculado ao backup (seção 19). `conferir_compatibilidade_backup "$B" "$IMAGENS_MODO"`
(somente leitura de arquivos; chamada por `preparar_estado` na recuperação e de novo por `validar_restaurado`) recusa, sem criar nada, quando:

- o backup não passa em `validar_backup`, ou o registro `imagens.json`/`IMAGENS.SHA256SUMS` falta, tem checksum divergente ou não está vinculado a
  **este** backup (SHA-256 do `SHA256SUMS`, projeto, data ou histórico Flyway diferentes);
- o histórico Flyway do backup não é exatamente `1` a `3` (anterior à `V4`) ou `1` a `4` (posterior à `V4`), todas com `sucesso` verdadeiro;
- as imagens registradas nos contêineres não formam um conjunto aprovado (`anterior` ou `nova`: dupla com os IDs fixados, PostgreSQL 17.11,
  Keycloak 26.8.1 e Caddy 2.11.9; `definitiva`: dupla da B1, PostgreSQL 17.12, Keycloak 26.8.2-3 e Caddy 2.11.9; auxiliares por referência, ID e
  manifesto `linux/amd64`), inclusive misturas entre os conjuntos;
- o histórico Flyway é incoerente com o conjunto registrado (dupla anterior com `V4`, ou dupla nova/definitiva sem `V4`);
- o backup é do conjunto `definitiva` e o modo pedido é histórico (`anterior` ou `nova`), ou o modo pedido é `definitiva` e o backup é de um
  conjunto histórico (B2.1: nem *downgrade* nem atualização do schema de identidade por meio de uma recuperação são presumidos);
- a versão de schema do Keycloak aceita pelo modo ainda não foi comprovada (modo `definitiva`, até a observação de `migration_model` na
  implantação autorizada: aceitação **condicionada** à validação da implantação);
- a versão efetiva do Keycloak registrada no banco do backup é indeterminada (nenhuma ou mais de uma) ou diferente da aceita pelo conjunto
  autorizado (`26.8.1` nos modos históricos);
- o backup é posterior à `V4` e o modo pedido é `anterior`.

Não há migrations reversas e **nenhuma restauração real foi executada ou validada nesta etapa** (os fluxos foram exercitados por simulação,
seção 25.14.14). Critério aplicado:

| Estado do backup | Como é comprovado | Modo aceito | Observação |
|---|---|---|---|
| Aplicação **anterior à migration `V4`** | `.app.flyway` com `1` a `3` e dupla **anterior** registrada nos contêineres | `anterior` (reproduz o estado do backup) **ou** `nova` (a API definitiva aplica a `V4`, aditiva, na primeira inicialização) | Escolher `nova` é uma decisão de atualização, não de recuperação |
| Aplicação **posterior à `V4`** | `.app.flyway` com `1` a `4` e dupla **nova** registrada | **somente `nova`** | **Não** presumir que a API anterior suporta um banco com a `V4` (o Flyway da imagem anterior desconhece a migration) |
| Identidade **anterior à atualização do Keycloak** | Keycloak 26.8.1 registrado (referência e ID) **e** `migration_model` = `["26.8.1"]` | Keycloak 26.8.1 (modos `anterior` e `nova`) | O modo `definitiva` **recusa** estes backups: subir o 26.8.2-3 sobre eles seria uma atualização, não uma recuperação |
| Conjunto **`definitiva`** (Keycloak 26.8.2-3 e PostgreSQL 17.12 registrados, `V4` aplicada) | Conjunto `definitiva` registrado (referência, ID e manifesto) **e** `migration_model` igual à versão comprovada | **somente `definitiva`**, e só depois de comprovada a versão de schema | **Recusado** nos modos históricos (sem *downgrade* presumido). No modo `definitiva`, **bloqueado** até que a implantação autorizada observe o valor efetivo de `migration_model` (o produto se identifica como `26.8.2`, mas o valor gravado **não** é presumido) e uma etapa própria o registre em `definir_conjunto` |

**Ferramentas corrigidas na recuperação (B2.1).** `restaurar_par` executa `pg_restore` **dentro** dos contêineres do destino: um destino
`definitiva` usa as ferramentas da 17.12 e um destino histórico usa as da 17.11 da sua imagem aprovada. Nenhum mecanismo de restauração histórica
com cliente PostgreSQL 17.12 efêmero (por exemplo, no *namespace* de rede do destino) foi implementado; os procedimentos históricos permanecem
como estão, e as recuperações que dependam de ferramentas corretivas ainda não validadas para esse uso permanecem **bloqueadas** até uma
preparação específica.

**Backups sem o registro com manifestos** (anteriores à B1-R3, sem `imagens.json`, inclusive os feitos com anotação manual do operador, e os de
formato `registro-imagens-v1`, que só existiram nas simulações da B1-R3) **não** têm compatibilidade presumida. Eles **não** são declarados perdidos
nem tecnicamente inválidos, e nenhum registro retrospectivo deve ser criado sem evidência confiável: (a) com a **origem disponível**, gere um **novo**
backup com `fazer_backup`, que grava o registro exigido; (b) com a **origem indisponível**, **preserve** o backup anterior intacto e mantenha a
recuperação **suspensa** até que a compatibilidade possa ser demonstrada de forma confiável (decisão administrativa fora deste guia).
A compatibilidade é exigida **duas vezes antes** de qualquer efeito: por `preparar_estado` (antes de criar o estado) e por `restaurar_par` (antes do
primeiro `pg_restore`, com o modo aprovado do destino e o vínculo da seção 20.1). Depois da restauração, `validar_restaurado` exige, **antes** de
qualquer parada da origem: a **autorização original** (B1-R5: `trabalho/backup-autorizado` deve existir, ser arquivo regular legível e não link
simbólico, e ser idêntica ao vínculo calculado agora **e** à linha `vinculo` registrada pela restauração, cujo indicador `completo` a referencia; ausente,
alterada ou divergente impede a aprovação e, portanto, a parada da origem), o **vínculo do par restaurado** (B1-R4: a linha `vinculo` de `trabalho/restauracao.estado`, com o indicador `completo`
que a referencia, deve ser idêntica à identidade calculada para o backup informado **agora**, com o modo aprovado e o destino atual; outro backup,
ainda que íntegro e com histórico Flyway, contagens e metadados resumidos iguais, conteúdo substituído no mesmo diretório, registro ausente ou de
outra restauração são recusados), a aprovação atual das imagens do destino
(`reverificar_imagens`: referências efetivas, plataforma e identidade), a compatibilidade entre o **modo aprovado** e o backup (a coincidência
entre o histórico restaurado e o do backup **não** basta: um modo incompatível é recusado mesmo com históricos iguais), o histórico Flyway
restaurado igual ao do backup (`barreira_jdbc`) e a versão do Keycloak do banco de identidade **restaurado** igual à registrada. Se uma
atualização do Keycloak alterar o schema de identidade e precisar ser revertida, use a **imagem anterior em conjunto com o backup compatível
anterior à atualização**, nunca a imagem anterior sobre o banco já atualizado. A restauração lógica usa a major 17 do PostgreSQL; as ferramentas
corrigidas da 17.12 são as do próprio destino `definitiva` (ver "Ferramentas corrigidas na recuperação" acima e 25.14.11).

### 20.3. Restauração parcial

Os dois `pg_restore` são independentes e **não** formam uma transação distribuída: a aplicação pode ser restaurada e a
identidade falhar. Nesse caso `restaurar_par` retorna `3`, registra `PARCIAL` (sem a linha `completo`) em `trabalho/restauracao.estado` e mantém os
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
`trabalho/`) e, se a rechecagem das imagens do destino recusar, invalida a aprovação `trabalho/etapas/imagens` **do destino**. Confere a restauração completa (`restauracao.estado` não basta; as barreiras pós-restauração verificam o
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

1. `validar_restaurado` (destino aprovado: **vínculo do par restaurado** — o backup informado, o modo aprovado e o destino reproduzem
   exatamente a linha `vinculo` registrada pela restauração, seção 20.2.1 —, **imagens do destino** — referências efetivas do Compose de destino,
   plataforma efetiva e identidade das imagens, pela rechecagem completa no modo aprovado —, **compatibilidade do backup** com esse modo — histórico Flyway, conjunto
   registrado e versão do Keycloak, seção 20.2.1 —, versão do Keycloak do banco restaurado, consumidores inativos, ingresso cidadão do destino,
   barreiras JDBC e de identidade e compatibilidade OIDC; uma falha aqui, como uma variável `DEMO_*_IMAGE` exportada, `DOCKER_DEFAULT_PLATFORM`
   incompatível no `.env` do destino ou o diretório `secrets/ingresso-cidadao` ausente, ocorre **antes** de qualquer parada da origem);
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
5. revalidação do destino (a mesma `validar_restaurado`, inclusive imagens, compatibilidade do backup, ingresso cidadão e OIDC);
6. **autorização de subida do destino**: a linha `subida do destino: AUTORIZADA <carimbo>` é gravada em `trabalho/troca.estado`
   **e relida antes** do `up`. Se a gravação ou a leitura falhar, o `up` **não** é executado (a origem permanece parada e
   preservada);
7. subida do destino por `subir_stack` (`up -d --wait`), que repete a rechecagem **final** das imagens e do ingresso cidadão imediatamente
   antes do `up`; só então a etapa `restaurado-iniciado` é registrada.

**Verificações antecipadas e dependentes da parada.** Tudo o que pode ser verificado sem parar a origem é exigido **antes** do passo 4:
identificação da origem e do destino, identidade do backup efetivamente restaurado (vínculo), compatibilidade do backup, seleção do conjunto aprovado, referências efetivas do Compose de destino,
plataforma efetiva, identidade das imagens e pré-requisitos (ingresso cidadão, barreiras, OIDC). Uma incompatibilidade detectável nesse ponto
**não** para a origem. Dependem necessariamente da parada: a **inatividade confirmada** da origem (passo 4) e a liberação da **porta pública**
compartilhada (o destino usa a mesma porta, só disponível depois da parada; um conflito aparece no `up`). As revalidações dos passos 5 e 7 não
substituem as antecipadas: detectam alterações ocorridas **depois** delas (janela residual descrita em 25.14.13).

**Fronteira da subida do destino.** O `up -d --wait` inicia `api`, `web`, `proxy` e `keycloak` **antes** de a saúde global
ser confirmada: com o Keycloak não saudável (ou diante de um tempo esgotado, de uma resposta perdida ou da interrupção do
processo), o comando pode retornar erro enquanto a API, o BFF e o proxy já aceitam ocorrências no destino. Uma falha de
subida **não é prova** de ausência de escritas. A linha `subida do destino: AUTORIZADA` registra apenas a **intenção** de subir
o destino; ela é somente acrescentada (nunca apagada nem retrocedida por uma nova tentativa) e não comprova nem exclui
escritas no destino.

O andamento fica em `trabalho/troca.estado`. Consequências das falhas (em todas, **nenhum** procedimento deste documento
inicia ou religa a origem; ver a recuperação manual controlada abaixo):

- destino rejeitado (inclusive imagens do destino não aprovadas, backup incompatível com o modo aprovado, OIDC incompatível ou ingresso cidadão do destino inválido) ou origem não identificada: a origem **não** é parada pelo procedimento, o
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
| Senha do papel proprietário (aplicação ou identidade) | Gere o novo valor em `secrets/*-db-password`; altere o papel (`ALTER ROLE … PASSWORD`) com o SQL por **stdin** no serviço do banco; recrie o consumidor (`subir_stack -d --force-recreate --no-deps --no-build --pull never api` ou `keycloak`; o `up` direto contorna a barreira de imagens) |
| Senha administrativa do PostgreSQL | O arquivo só é lido na **primeira** inicialização do cluster; para alterar a senha de um cluster existente use `ALTER ROLE` e atualize o arquivo |
| Segredo do cliente BFF | **Antes de qualquer alteração**, com `DEMO_RUNTIME_DIR` e `PROJETO` definidos (seção 14), execute `conferir_ingresso_cidadao`; se recusar, **interrompa**: nada deve ser alterado (nem `secrets/bff-oidc.env`, nem a credencial do cliente no Keycloak, nem o `web`) até corrigir a causa, em geral o diretório `secrets/ingresso-cidadao` ausente (seção 25.4). Só então escreva o novo valor em `secrets/bff-oidc.env` e execute `sh infra/demo/provisionar-identidade.sh --projeto <projeto> --rotacionar-segredo-bff` (única forma de redefinir o segredo; sem a opção, a divergência interrompe); recrie `web` com `subir_stack -d --force-recreate --no-deps --no-build --pull never web`, que repete a verificação das imagens e a checagem imediatamente antes da recriação (um `up` direto as ignora) |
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
| `subir_stack` (ou outra função) recusa com `sem aprovação atual das imagens`, `marcador das imagens sem modo válido` ou `imagens efetivas NÃO aprovadas` | Marcador `imagens` ausente, vazio (formato anterior à B1-R2) ou invalidado por uma recusa (inclusive de sessão); ou imagem/plataforma do modelo efetivo diferente da aprovada (por exemplo, `DEMO_*_IMAGE` exportada no shell ou `DOCKER_DEFAULT_PLATFORM` incompatível no shell **ou** no `.env`) | Nada foi iniciado. Remova a variável exportada (`env | grep -E '^(DEMO_|DOCKER_DEFAULT_PLATFORM)'`), corrija o `.env` (inclusive uma linha `DOCKER_DEFAULT_PLATFORM`), execute `verificar_imagens` (modo correto) e repita |
| `preparar_estado` ou `validar_restaurado` recusam com `compatibilidade … NÃO comprovada`, `sem registro das imagens` ou `exige o modo nova` | Backup sem o registro vinculado (anterior à B1-R3), registro adulterado ou de outro backup, versão do Keycloak indeterminada ou não autorizada, conjunto não aprovado, ou modo incompatível com o histórico Flyway | Nenhum estado foi criado (ou a origem **não** foi parada). Use o modo comprovado (20.2.1); sem registro confiável, faça um **novo** backup da origem com `fazer_backup`; não edite o `.env` nem o registro à mão |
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
sem h2c), com `read_header` de 10 s (valor generoso para redes móveis) e `read_body` de 15 s (DEPLOY-03.3-C, 25.16; o prazo
de leitura do corpo no BFF continua de 3 s) e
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
  validação com a imagem real permanece na DEPLOY-03.3-B. Desde a DEPLOY-03.3-C o listener define `read_body 15s` (somente
  nele; o HTTPS local não muda): a leitura de qualquer corpo, inclusive o descartado, é encerrada 15 s após o início da
  requisição (25.16).
- Registro: `Content-Length` acima de 65536 → `413 CORPO_MUITO_GRANDE` antes de encaminhar; sugestão: acima de 1024.
  `request_body max_size` complementa a proteção para o fluxo em *streaming*. Não se afirma ausência de encaminhamento
  parcial quando o limite é excedido durante a leitura do fluxo. `request_buffers` **não** é usado: o corpo com comprimento
  conhecido é repassado em *streaming* (verificado com upload de 3 s: o *upstream* recebeu o primeiro byte ≥ 2 s antes do último).
- Os limites do BFF permanecem: 3 s de leitura, 10 s de comunicação com o Java e 13 s de prazo total no registro; quatro vagas
  e 12 admissões por 60 s no registro remoto, quatro vagas e 30 por 60 s na sugestão; `Retry-After` preservado. Nenhum outro
  mecanismo de *rate limiting* foi introduzido.
- Se o agente do túnel encaminhar POSTs legítimos em *chunked*, esta configuração os recusará (`400`): é **bloqueio de
  compatibilidade** a ser registrado na 03.3-C, sem enfraquecer a proteção sem revisão. Registrado na 03.3-C (25.16): com o
  `cloudflared`, o *upstream* recebeu `Content-Length` (sem `Transfer-Encoding`) também quando o cliente enviou *chunked* ou
  *stream* HTTP/2; não há bloqueio de compatibilidade.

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
  Verificado na imagem web real da DEPLOY-03.3-B1 (25.14.6): o Next.js não os emitiu nas respostas exercitadas; ainda não há proteção configurada contra eles.
- Sem `Accept-Encoding` do cliente, o Caddy pede `gzip` ao *upstream* e entrega o corpo sem compressão ao cliente.
- A comparação do `Host` é literal; a leitura de grupo dos arquivos de prova não foi validada em daemon nativo (25.4).
- Nada comprova OIDC, MFA, avaliação profissional, Java, bancos nem o comportamento real do Next.js: o *upstream* é sintético.

### 25.13. Pendências das próximas etapas (não executadas)

**DEPLOY-03.3-B** (aplicação real, local). *Bloco 1, executado na DEPLOY-03.3-B1 (25.14):* consulta atualizada de *advisories*
(2.1.1); *build* local; novas *tags* e IDs das imagens e preservação das anteriores; inventário definitivo dos *assets* (25.6)
associado ao ID da imagem web; validação integrada descartável; localização do ambiente persistente (**não localizado**).
*Bloco 2, bloqueado e não executado:* (as decisões sobre os *advisories* de 2.1.1 estão consolidadas: manter os componentes listados e atualizar
PostgreSQL e Keycloak, com adoção prévia dos auxiliares corretivos, seção 2); localização e confirmação do ambiente
persistente; *backup* consistente; conferência das identidades físicas dos bancos; aplicação da migration `V4` no banco
persistente; validação da stack local atualizada; login, MFA, consulta, avaliação, autoria e *logout* reais; listener cidadão
fechado; criação do diretório `secrets/ingresso-cidadao` nos estados existentes (25.4).

**DEPLOY-03.3-C** (túnel): confirmação da conta gratuita e do domínio do ngrok; credencial nova do agente; Basic Auth
temporário; desativação da inspeção e da captura integral; validação do *framing* e da normalização através do agente
(incluindo o bloqueio de compatibilidade de POST em *chunked*, 25.9); testes externos autorizados; QR Code sem credenciais;
encerramento seguro do acesso.

### 25.14. Build definitivo e validação integrada descartável (DEPLOY-03.3-B1)

#### 25.14.1. Estado e escopo

Executada em 2026-12-03 sobre a revisão `4d3b0c55c4ad2e522fad4549ff793366d3d07eeb` (branch `feat/acesso-remoto-demonstracao`, árvore
limpa, divergência `0 8` em relação a `origin/main`). Cobre somente o Bloco 1: consulta de *advisories* (2.1.1), *build*,
inventário dos *assets*, Caddyfile final, validação integrada descartável e localização **não invasiva** do ambiente persistente.
**Não** houve atualização persistente, *backup*, restauração, migration `V4` em banco persistente, alteração de credenciais ou do
contexto Docker global, publicação de imagens, chamadas a provedores de IA nem túnel. A implantação persistente **não** está
concluída; a atualização persistente e a exposição pública **não estão autorizadas**.

#### 25.14.2. Imagens construídas

Construção em cópia descartável de `git archive` da revisão, `docker buildx build --builder desktop-linux --platform linux/amd64
--load --no-cache` (BuildKit 0.31.2, Docker 29.6.2), com `BUILDKIT_CACHE_MOUNT_NS` próprio e `--progress=plain` (somente para
registrar o log). As *tags* não existiam e as anteriores não foram sobrescritas.

| Imagem | ID completo | Plataforma / usuário / revisão OCI |
|---|---|---|
| `pre-hospitalar/api:deploy03.3-b-4d3b0c5` | `sha256:28b20bf7ed8157d019dfbc97e95771ede2aa93de649f780b06c0b85da937ff69` | `linux/amd64`, `10001:10001`, `4d3b0c55…d3d07eeb` |
| `pre-hospitalar/web:deploy03.3-b-4d3b0c5` | `sha256:ebfbc8912db7e5f691b45755f5aedf323353afaade98f3f2184067b4717e42be` | `linux/amd64`, `node`, `4d3b0c55…d3d07eeb` |

Preservadas (IDs completos conferidos após o *build*): `api:deploy01-r1` `sha256:b93fb359…06892a0`, `api:deploy01`
`sha256:90f8cbfad0d57a9a464bf3fd00cbaa89b3421fe3497b8addeb398143716c0dda`, `web:deploy01` `sha256:4a277633…2ac98` e as imagens fixadas de
PostgreSQL, Keycloak e Caddy.

- **API:** Java `25.0.5.1`; `app.jar` `root:root` modo `0444`; migrations `V1` a `V4` empacotadas; 119 jars em `BOOT-INF/lib`,
  com inventário (nome do arquivo e, para 55 jars, coordenadas Maven) **coincidente** com o consultado antes do *build* (2.1.1; não
  comprova igualdade binária individual); plugins `compiler` 3.15.0, `resources` 3.5.0, `jar` 3.5.1, `surefire` 3.5.6 e
  `spring-boot` 4.1.1. A distribuição do Maven 3.10.0 confere com `distributionSha256Sum` (`1f6d9909…bddaff`) e o `mvnw` do
  repositório difere do `mvnw` oficial 3.3.4 apenas pelo endurecimento versionado no commit `ed7b266` (validação obrigatória dos
  *checksums* e recusa de distribuição não verificada; diff revisado).
- **Web:** Node.js `22.23.5` e npm `10.9.9`; `BUILD_ID` igual à revisão; 43 itens em `node_modules` de produção, sem `minimatch`,
  `cross-spawn`, `typescript`, `eslint` nem `vitest`; binários de plataforma `linux-x64`; `.next/cache` `node:node` `0755`.
- **Credenciais:** nenhuma no histórico de camadas, na configuração da imagem nem nos *bundles* e `public` examinados; a única
  ocorrência é o **nome** `BFF_OIDC_CLIENT_SECRET` lido de `process.env` em tempo de execução.

#### 25.14.3. Inventário literal dos *assets* (associado à imagem web `ebfbc891…e42be`)

Coletado em Firefox 161 (perfil limpo, sem extensões, via WebDriver BiDi com `acceptInsecureCerts`) no ingresso HTTPS local do
laboratório, com a interação real do formulário (descrição, telefone, endereço, confirmação do endereço, declaração de
localização e envio: `POST` `201` e comprovante), e repetido pelo listener remoto (14 requisições, todas `200`). Não há fontes
nem `url()` em CSS; nenhum recurso foi carregado depois da interação.

| Tipo | URI literal (incluindo a *query* dos ícones de metadados) |
|---|---|
| HTML | `/` |
| CSS | `/_next/static/chunks/3fy4xog9gv-h9.css`, `/_next/static/chunks/1rt8i_fst_7qb.css` |
| JavaScript | `/_next/static/chunks/` + `1pcw6gskne7pf.js`, `0li7vzj18bfpo.js`, `3jn_x8ihwq16e.js`, `0iumlkwknlbd6.js`, `turbopack-2u1d16houkiyo.js`, `3qfy96eoyh-ek.js`, `41vyt0bmv2704.js`, `1o3bobm-zp1-g.js` |
| Imagens | `/ambulancia-banner.webp`, `/apple-icon.png?apple-icon.0ql4dfk7fgm86.png`, `/icon.png?icon.2mc23sftgriuw.png` |
| Manifesto e ícones (preexistentes) | `/manifest.webmanifest`, `/icons/icon-192.png`, `/icons/icon-512.png`, `/icons/icon-maskable-512.png` |

Fora da lista, por decisão: o *polyfill* `0cz1d0mv5g_q7.js` (`nomodule`, só carregado por navegador sem módulos ES, que também não
executaria o aplicativo), os dois *chunks* exclusivos de `/profissional` (`0yn6sepya2uf-.js`, `383z-1l0x8jo2.css`) e
`/ambulancia-entrada-profissional.webp`. O Firefox headless não busca o manifesto: ele e os três ícones foram conferidos por HTTP
(conteúdo idêntico ao da imagem). **Qualquer novo *build* gera outros nomes:** repita o inventário e atualize o `Caddyfile`.

#### 25.14.4. Caddyfile final

Somente `@get_head_permitido` foi alterado (lista positiva literal; sem `/_next/*` genérico e com todos os controles da 03.3-A
preservados). `caddy validate` (imagem fixada por digest, `Valid configuration`) e `caddy fmt --diff` sem diferenças.

#### 25.14.5. Validação integrada descartável

Projeto Compose exclusivo `deploy033b1-lab` (volumes e redes próprios; `127.0.0.1:28443` e `127.0.0.1:28081`), o `proxy` real
(Caddy 2.11.9 por digest, Caddyfile e launcher do repositório, mesmo endurecimento), as imagens **novas** de `web` e `api`,
PostgreSQL 17.11 descartável e CA, certificados, segredos e prova **sintéticos**; Keycloak parado. A `V4` foi aplicada pela
inicialização normal da API nova (histórico Flyway `1` a `4`, `success`). Modo remoto habilitado somente no laboratório
(`https://lab-remoto.example.test`).

**118 verificações aprovadas, 0 falhas** (`evidencias/validacao_integrada.txt`; resultado arquivado, bateria **não** repetida na B1-R1; vale somente para os casos exercitados):

- *Assets*: as 18 URIs da lista respondem `200` (`GET`) e `HEAD` sem corpo, com conteúdo idêntico ao da imagem; 19 URIs fora da lista
  (polyfill, *chunks* profissionais, *query* diferente ou extra, sem *query*, codificadas, `..`, `//`, barra final, `/_next/image`,
  `robots.txt`, `favicon.ico`) e `POST`/`PUT`/`DELETE`/`PATCH`/`OPTIONS` recebem `404`.
- Registro: `201` com comprovante; **uma** ocorrência e **uma** reserva; reenvio com a mesma chave e o mesmo conteúdo devolve o
  **mesmo** comprovante sem novo registro; conteúdo divergente com a mesma chave, `409` sem novo registro; telefone inválido, `422`
  `FORMATO_INVALIDO` sem registro; sugestão sintética `(0,0)` devolve o endereço do catálogo e coordenadas fora dele `SEM_COBERTURA`.
- Ingresso: remoto sem chave `400`; `Origin` divergente, do ingresso local ou ausente `403`; `Host` divergente ou com porta `421`
  (comparação literal); `Content-Type` incorreto `415`; corpo acima de 65536 bytes `413`; cabeçalhos internos e `Cookie` forjados
  neutralizados; ingresso local aceita só `Origin` local e recusa `Origin` remota (inclusive com marcador remoto forjado).
- 17 rotas profissionais, de autenticação, de consulta e de transcrição (`/profissional`, `/api/profissional/**`, `GET` de
  ocorrências, `/api/v1/transcricoes`) respondem `404` no listener cidadão; no ingresso local, a consulta profissional sem sessão
  responde `401`.
- Publicação somente em `127.0.0.1` (`28081`, `28443`); `web`, `api` e PostgreSQL sem portas publicadas; escuta do host em
  loopback.
- Backend: latitude em *string* de 1.000 a 160.000 dígitos, direto na API, `400` em 5 a 7 ms (controle: numérica válida, `201`);
  sem *h2c* nem *upgrade* `h2c` (2.1.1).

Observação **não investigada** (resultado relatado na execução da B1; **não** consta nos scripts nem nos resultados arquivados): um
`POST` com `Content-Length` de 70000 e somente 10 bytes enviados **não** recebeu `413` em 30 s (o mesmo cabeçalho com o corpo completo
recebe `413`, caso arquivado). O tempo limite de leitura de corpo do Caddy não está configurado (somente `read_header 10s`). A
explicação técnica considerada é que o servidor HTTP/1 descarta o corpo antes de emitir a resposta; é uma **hipótese** sem confirmação
instrumental do ponto exato da espera e **não** deve ser associada ao GO-2026-6859 (2.1.1). A mitigação candidata (`read_body`) e a
validação estão em 25.14.11; o *framing* através do agente pertence à 03.3-C.

#### 25.14.6. Respostas reais: `103`, *trailers* e cabeçalhos

Analisador de respostas brutas (TCP) aplicado, em 11 requisições (`/`, CSS, JS, `webp`, ícone, manifesto, `HEAD /`, registro
válido, registro inválido, sugestão e rota inexistente), diretamente ao Next.js real da imagem nova (dentro da rede descartável) e
pelo listener cidadão: **nenhuma** resposta informativa `1xx` (nem `103`), **nenhum** *trailer*, **nenhum** `Set-Cookie`,
`X-Powered-By`, `Location`, `Link` ou `Refresh`, nenhum redirecionamento. Controle positivo: um servidor sintético que emite `103`,
`Set-Cookie`, `X-Powered-By` e *trailer* foi detectado pelo mesmo analisador. A ausência vale somente para essas 22 respostas (11
requisições por dois caminhos): **não** comprova que o Caddy ou o Next.js bloqueiem respostas `103` e *trailers* em geral; a proteção
contra `103` e *trailers* do *upstream* continua **não configurada** (25.12).

#### 25.14.7. Logs reais com canários

Canários distintos (chave de idempotência, descrição, telefone, endereço, `Cookie`, `Authorization`, `Proxy-Authorization`,
`Referer`, *query*, *trailer* declarado, a prova interna com os prefixos `remoto:` e `local:`, a senha do banco e o segredo do
cliente OIDC) em 18 requisições (sucesso, reenvio, `409`, `422`, `403`, `400`, `415`, `413`, `404`, `421`, páginas e rotas
profissionais) nos dois ingressos: **0 ocorrências** nos logs de `proxy` (374 linhas), `web` (5), `api` (55) e PostgreSQL (58),
incluindo a inicialização. Controle positivo: um Caddy descartável sem filtro (`caddy respond --access-log`) registrou a chave, o
`Referer` e a *query* (`Cookie`, `Authorization` e `Proxy-Authorization` já são redigidos por padrão pelo Caddy). A ausência vale somente para os canários, os
serviços e as requisições examinados; o controle positivo existe **apenas** para o *log* de acesso do Caddy: não houve controle
positivo para os *logs* de `web`, `api` e PostgreSQL.

#### 25.14.8. Localização do ambiente persistente: NÃO LOCALIZADO

Investigação somente de leitura e de metadados, sem iniciar serviços e sem ler credenciais, *dumps* ou volumes:

- Contextos Docker: `desktop-linux` (ativo; Docker Desktop) e `default` (daemon nativo `avellbon`, `/var/run/docker.sock`), este
  consultado explicitamente (`--context default`) sem alterar o contexto global.
- Nenhum contêiner, rede, volume ou imagem com o projeto `pre-hospitalar-demo` ou com `demo` no nome, nos dois daemons. Volumes do
  `desktop-linux`: `pre-hospitalar_postgres_data` (projeto antigo `pre-hospitalar`), `sfimoveis_postgres-data` (outro projeto) e,
  durante o laboratório, o volume descartável (removido). O `default` tem apenas dois contêineres `postgres:17` parados e volumes
  anônimos, sem rótulo de projeto. As campanhas anteriores (`int01-*`, incluindo `int01-evid01-…`) permanecem intactas.
- O diretório documentado `~/.local/state/pre-hospitalar/demo` (e o pai `~/.local/state/pre-hospitalar`) **não existe**.
- As imagens `api:deploy01-r1`, `api:deploy01` e `web:deploy01` existem no `desktop-linux`, mas **não** comprovam a existência da
  stack nem de seus bancos.

A origem do ambiente persistente permanece **não localizada**: sua existência e sua localização atuais **não foram determinadas**.
Estes resultados **não** permitem concluir perda, exclusão ou inexistência de dados; as hipóteses (outro computador, outro daemon ou
contexto, estado removido ou nunca criado neste daemon) continuam abertas. O **Bloco 2 permanece bloqueado** e **nenhuma** stack
persistente substituta foi criada. Os dois caminhos operacionais estão em 25.14.10.

#### 25.14.9. Evidências preservadas

`~/.local/state/pre-hospitalar-lab-b1/evidencias/` (fora do repositório; 71 arquivos com `MANIFESTO.sha256`): consultas e inventários
de *advisories*, logs integrais dos dois *builds*, IDs das imagens, navegações (local e remota) com captura de tela do
comprovante sintético, bateria de 118 verificações, canários e logs sanitizados, respostas brutas, resultado do teste do backend,
scripts usados e estado final do banco descartável. Todos os dados eram sintéticos; segredos, CA, certificados e a cópia
descartável da fonte foram removidos e os recursos Docker do laboratório foram encerrados (0 resíduos). Os 71 hashes SHA-256 cobrem
**exclusivamente** os arquivos arquivados no manifesto (não cobrem imagens, volumes, JARs, o repositório nem o laboratório já
removido); foram conferidos novamente na DEPLOY-03.3-B1-R1 (71 de 71 íntegros), cujas evidências ficam em
`~/.local/state/pre-hospitalar-lab-b1-r1/evidencias/` (manifesto próprio, sem modificar as da B1).

#### 25.14.10. Limitações e procedimento para a atualização posterior (corrigido na B1-R1)

Limitações: Keycloak parado (login, MFA, consulta autenticada, avaliação, autoria e *logout* **não** foram exercitados); navegador
único (Firefox 161); fluxos de GPS e microfone no navegador não exercitados (a sugestão foi validada por HTTP); Docker Desktop
somente (leitura de grupo dos segredos em daemon nativo não validada); *advisories* e cobertura em 2.1.1; `POST` *chunked*
através do túnel e *framing* pertencem à 03.3-C.

O procedimento abaixo é **previsto e NÃO foi executado**. Só pode começar com autorização explícita e cumprimento das condições de
25.14.11 (as decisões sobre os *advisories* estão consolidadas em 2.1.1). Os serviços são os nomes do Compose (`api`, `web`, `proxy`,
`app-postgres`, `identity-postgres`, `keycloak`). Há dois caminhos, conforme o ambiente persistente (25.14.8); a escolha **não** é feita por
este guia.

**Caminho A: origem anterior localizada** (os passos abaixo valem somente para ele):

1. Definir `DEMO_RUNTIME_DIR` e `PROJETO`, colar os blocos `funcoes` e executar `verificar_imagens` (sem argumento) com a dupla anterior
   **ainda instalada**; isso registra o modo `anterior` e confere o modelo **efetivo** do Compose (sem variáveis `DEMO_*_IMAGE` ou
   `DOCKER_DEFAULT_PLATFORM` exportadas no shell além do necessário, e sem `DOCKER_DEFAULT_PLATFORM` incompatível no `.env`).
2. Identificar os clusters e os volumes: `conferir_destino_pg app-postgres` e `conferir_destino_pg identity-postgres` (contêiner
   único, montagens e volumes `<projeto>_app_data` e `<projeto>_identity_data`, rede interna, guarda `proteger-postgres.sh
   --verificar` e `system_identifier` coincidente entre `pg_controldata`, `pg_control_system()` e `referencias/<serviço>/system-identifier`).
3. *Backup* lógico **pareado** com `fazer_backup` (seção 19), ainda com a dupla anterior, e validação do `origem.json` (histórico
   Flyway anterior à `V4`, identidades físicas, bloco `oidc`) com `validar_backup`. `fazer_backup` grava o registro vinculado das imagens em
   uso, da versão do Keycloak e do histórico Flyway (seção 19); confirme que esse backup é o **retorno** possível com
   `conferir_compatibilidade_backup "$B" anterior` (somente leitura). Sem backup validado **e** compatibilidade comprovada, nenhum passo seguinte.
4. Com a autorização, trocar `DEMO_API_IMAGE`, `DEMO_WEB_IMAGE` e `BUILD_REVISION` do `.env` para as referências da dupla nova e a revisão
   `4d3b0c55c4ad2e522fad4549ff793366d3d07eeb`, e executar `verificar_imagens nova` (registra o modo `nova` **somente** se o modelo
   efetivo também corresponder). Os auxiliares **não** mudam neste passo: PostgreSQL e Keycloak seguem as referências da B1 aceitas pelo
   verificador. A atualização dos auxiliares para 17.12 e 26.8.2-3 é uma etapa **separada**, que exige a adoção descrita na seção 2 (revisão
   do verificador **antes** de qualquer uso das novas imagens) e a conclusão de 25.14.11.
5. Criar `secrets/ingresso-cidadao` (25.4) e executar a recriação **focal** com o guarda integrado:
   `atualizar_aplicacao "$B"`, que valida o backup pareado, a identidade física dos dois clusters contra o `origem.json`, a **saúde** de
   `app-postgres`, `identity-postgres` e `keycloak`, o modo `nova` e então executa `subir_stack -d --force-recreate --no-deps --wait --no-build
   --pull never api web proxy` (equivalente a `docker compose up -d --force-recreate --no-deps api web proxy` com os parâmetros do projeto,
   que **sozinho não** é o procedimento: ele não verifica imagens, plataforma, backup nem dependências). `--force-recreate` **garante** a
   recriação dos três contêineres (inclusive o `proxy`, cujo `Caddyfile` é *bind mount* e **não** altera o *hash* de configuração do
   serviço), e `--no-deps` impede a recriação automática das dependências **nesta** operação focal; `--no-deps` **não** substitui as
   verificações de saúde. A `api` **precisa** ser recriada: é a imagem da API que aplica a migration `V4` na primeira inicialização. Os
   bancos e o `keycloak` não são recriados por este passo. O listener cidadão permanece **fechado** (ingresso remoto desabilitado).
6. **Critérios de aceite** (a verificar depois da futura atualização autorizada; **não** executados): (a) `api`, `web` e `proxy` com IDs de
   contêiner **novos** e saudáveis; (b) imagens **efetivamente associadas** aos contêineres recriados (`imagens_em_uso`, que já recusa manifesto
   ausente, de outra plataforma ou diferente do manifesto `linux/amd64` da imagem associada, ou `docker inspect -f '{{.Image}} {{.Config.Image}}
   {{json .ImageManifestDescriptor}}'` por contêiner): `api` e `web` com as referências e os IDs da dupla nova e manifesto `linux/amd64` igual ao
   manifesto `linux/amd64` local dessas imagens; o **`proxy`** com a referência por digest aprovada do Caddy (`caddy:2.11.9-alpine@sha256:003a9780…6836f0`),
   o ID (digest do índice) `sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0` **e** o manifesto efetivamente selecionado
   (`ImageManifestDescriptor`) `sha256:fc9cbc100585871d18d4e451cca7021785c90a7006087427ae5ceb3e4efe6424` com plataforma `linux/amd64` (a
   coincidência da referência e do índice **não** basta: o mesmo índice pode resolver outro manifesto; a recriação do `proxy` não pode trocar a
   imagem do Caddy); os auxiliares mantêm as referências, os IDs e os manifestos `linux/amd64` aprovados da seção 2;
   (c) proxy executando a configuração aprovada: `sha256sum infra/demo/Caddyfile` igual a `d84105315012db5c9abd724dcb7f13b73c5dff6582d33ae5681b91b7177193cb`,
   o mesmo SHA-256 do arquivo visto dentro do contêiner (`demo exec -T proxy sha256sum /etc/caddy/Caddyfile`) e o contêiner iniciado **depois** da
   recriação (o Caddy lê o arquivo ao iniciar); (d) histórico Flyway `1` a `4` com `success` (consulta administrativa somente leitura),
   mostrando a `V4` aplicada pela API definitiva; (e) **IDs dos contêineres auxiliares** (`app-postgres`, `identity-postgres`, `keycloak`)
   **iguais** aos de antes (comparar as listas de `docker ps -aq --no-trunc` por serviço antes e depois): a preservação vale **para a
   etapa focal**, não para as etapas que expressamente autorizarem a atualização dos auxiliares; (f) volumes (`<projeto>_app_data` e
   `<projeto>_identity_data`) e `system_identifier` dos clusters **preservados**; (g) portas somente em `127.0.0.1` e listener cidadão
   fechado (`503`); (h) exposição pública **não** autorizada.
7. Preservar o provisionamento de identidade e a recuperação já documentados (seções 12, 12.2 e 20): esta atualização não os
   reexecuta. O retorno à dupla anterior após a `V4` exige o *backup* pré-`V4` e a restauração controlada (seções 20.2.1 e 20.4), pois o
   Flyway da imagem anterior desconhece a `V4`; esse comportamento **não** foi testado.

**Caminho B: origem anterior indisponível:** provisionamento definitivo **novo** (seções "Preparação inicial" a 13) somente mediante
autorização explícita e específica, **não** escolhido unilateralmente por este guia, e **sem** declarar os dados perdidos ou inexistentes. As
referências de imagem do `.env` serão as da decisão autorizada, conferidas por `verificar_imagens` no modo correspondente; se a decisão
incluir os auxiliares corretivos, a adoção da seção 2 precede o provisionamento (concluída na B2.1: modo `definitiva`, ambiente proposto e
sequência em 25.15).

#### 25.14.11. Condições pendentes antes da implantação definitiva e da exposição remota (não executadas)

- **PostgreSQL (decisão: ATUALIZAR PARA 17.12):** a atualização de **ambos** os serviços (`app-postgres` e `identity-postgres`) é condição da
  implantação definitiva; a referência adotada está na seção 2 (obtida e validada por sondas na B2.1, 25.15) e a major 17 é preservada, assim
  como o `PGDATA` compatível. Numa atualização de clusters existentes (Caminho A): confirmar a identidade dos clusters (passo 2 de 25.14.10) e
  fazer *backup* lógico pareado verificado antes da alteração persistente; usar ferramentas corrigidas (17.12) nas operações de restauração;
  inspecionar índices, extensões e condições efetivamente aplicáveis às notas da versão (não consultadas) e avaliar as recomendações de
  `REINDEX` pertinentes (clusters **novos** do Caminho B já nascem na 17.12). Pré-condição cumprida: adoção dos auxiliares corretivos (B2.1).
  Além do *pull* e das sondas da B2.1, nada disso foi executado (sem *backup*, restauração ou atualização).
- **Keycloak (decisão: ATUALIZAR PARA 26.8.2-3):** a decisão **não** depende mais da investigação anteriormente pendente. Para a
  futura implantação autorizada, registrar: a versão efetiva do Java; a inspeção dos recursos de CPU disponibilizados pelo daemon e das
  *flags* efetivas da JVM (AVX-512 VBMI e intrínseco Base64 permaneceram indeterminados na B1-V2); a preservação dos clientes, contas, tema e
  credenciais; a preservação do *realm* existente **sem reimportação indevida**; e a validação de login, TOTP, MFA, consulta, avaliação,
  autoria e *logout*. Se for preciso reverter uma atualização que altere o schema de identidade, usar a imagem anterior com o *backup*
  compatível anterior à atualização (20.2.1); **não** presumir compatibilidade de *downgrade* do banco. Pré-condição cumprida: adoção dos
  auxiliares corretivos (B2.1; versão do Java da imagem observada por sonda: OpenJDK `21.0.13.1`; recursos de CPU e *flags* efetivas da JVM
  ainda **não** observados; valor de `migration_model` a observar na implantação). Nenhum Keycloak foi atualizado ou iniciado.
- **Caddy (decisão: MANTER 2.11.9 e a base Alpine):** preservar o digest aprovado (`caddy:2.11.9-alpine@sha256:003a9780…6836f0`), o listener
  cidadão HTTP/1, `admin off`, o *log* de acesso, a lista literal de *assets*, os filtros de cabeçalhos e as publicações em *loopback*.
  Condições **anteriores à exposição remota**: `read_body` configurado **exclusivamente** no listener cidadão (prazo inicial candidato de
  15 s); validação de uma requisição legítima; encerramento da conexão no caso de corpo incompleto; ausência de encaminhamento indevido ao
  BFF; compatibilidade do agente de acesso remoto com `Content-Length` e *chunked*; preservação da lista literal, dos filtros e dos
  controles anteriores. O `Caddyfile` **não** foi alterado na B1-R1 nem na B1-R2. **Executado na DEPLOY-03.3-C (25.16):**
  `read_body 15s` somente no listener cidadão e as validações acima.
- **Ambiente persistente:** localização/confirmação (Caminho A) ou autorização de provisionamento novo (Caminho B), conforme 25.14.10.
- **Dependências e bases:** decisões **consolidadas** em 2.1.1 (MANTER Tomcat 11.0.24, Jackson, Guava, `cross-spawn` e `minimatch` do
  *lockfile*, `cross-spawn` vendorizado, bases Temurin, Node.js e Alpine do Caddy; sem reconstruir imagens por esses advisories). Só
  voltam a ser avaliadas diante de alteração material da configuração auditada (por exemplo, IA habilitada, autenticadores do Tomcat) ou
  evidência nova; a reconciliação dos componentes vendorizados do Next.js (131 registros, 5 versões explícitas, 39 pares não
  reconciliados) permanece como limitação.
- **Validações não executadas:** login profissional, MFA, consulta e avaliação, autoria, *logout* e a compatibilidade do agente de
  acesso remoto quanto a `Content-Length` e *chunked*.

#### 25.14.12. Alcance das evidências e correções da B1-R1

Correções da auditoria B1-V (DEPLOY-03.3-B1-R1; as da B1-V2 estão em 25.14.13): `verificar_imagens` passou a exigir referências literais nos dois modos e a confirmar as
imagens oficiais por digest (2.2); a cobertura dos componentes vendorizados foi corrigida (2.1.1); as severidades do Tomcat distinguem
agregadores e Apache; o procedimento de atualização contempla a recriação da `api`. Classificação das conclusões:

| Conclusão | Classe | Alcance |
|---|---|---|
| Inventário dos 119 jars coincidente | Corroborada (inventários arquivados) | Nomes e coordenadas; **não** igualdade binária individual |
| Manifesto SHA-256 de 71 arquivos | Corroborada (conferido 71 de 71 na B1-R1) | Somente os arquivos arquivados |
| 118 verificações e 17 rotas recusadas | Resultado arquivado | Casos exercitados no laboratório descartável; não repetidos na B1-R1 |
| Segurança das respostas, `103` e *trailers* | Resultado arquivado | 22 respostas examinadas; **não** prova bloqueio universal |
| Sanitização dos logs | Resultado arquivado | Canários e serviços examinados; controle positivo só no Caddy |
| `POST` com corpo incompleto sem `413` em 30 s | Relatado, sem artefato arquivado | Explicação (descarte do corpo HTTP/1) é **hipótese**; não associar ao GO-2026-6859 |
| Componentes vendorizados do Next.js | Parcial | 5 versões diretamente comprovadas; `cross-spawn` 7.0.3 **inferida**; 126 sem versão determinada; os 39 pares relatados **não** reconciliados |
| Aplicabilidade dos *advisories* | Dependente da configuração auditada | Não prova ausência de vulnerabilidades; Jackson e Guava valem com a IA desabilitada |
| Ambiente persistente | Não localizado | Existência e localização atuais **não determinadas**; nada se conclui sobre perda de dados |
| Matriz de 63 casos da `verificar_imagens` (R1) | Resultado arquivado e reexecutado na R2 | 41 sem simulação (12 consultam o Docker; 29 terminam em guardas locais) e 22 simulados; 3 aceitações e 60 recusas; quatro casos corrigidos durante a R1 não têm a versão inicial arquivada |

#### 25.14.13. Correção da barreira operacional (DEPLOY-03.3-B1-R2)

Correções dos achados da auditoria B1-V2 (somente documentação, `README.md` e `.env.example`; Caddyfile, arquivos Compose, imagens, serviços e
ambientes persistentes **não** foram alterados):

| Achado B1-V2 | Correção | Onde |
|---|---|---|
| 1. Divergência entre verificação e execução (`param` lê o `.env`; o Compose dá precedência às variáveis exportadas); `subir_stack` sem conferência das imagens; marcador antigo após recusa | `conferir_modelo_imagens` confere o modelo **efetivo** (imagens dos seis serviços e plataforma); `reverificar_imagens` refaz a verificação completa antes de cada operação que inicia ou recria serviços; o marcador `imagens` guarda o modo e é **invalidado** no início de cada verificação | 2.2, blocos `funcoes` |
| 2. Recriação incompleta (`proxy` reutilizado; `Caddyfile` por *bind mount*; reconciliação de dependências) | `atualizar_aplicacao`: `subir_stack -d --force-recreate --no-deps --wait --no-build --pull never api web proxy`, com backup pareado, identidade dos clusters, dependências **saudáveis** e modo `nova` como pré-condições; critérios de aceite registrados | 18, 25.14.10 |
| 3. Inconsistência documental (decisões reabertas; pré-requisitos do containerd; conjuntos de imagens; recuperação) | Decisões consolidadas; pré-requisitos (containerd, `Descriptor`, API 1.49, `linux/amd64`); quatro conjuntos de imagens e adoção dos auxiliares corretivos em cinco passos; recuperação por estado do backup (20.2.1); descrição correta dos 63 casos da R1 | Pré-requisitos, 2, 2.1.1, 2.2, 20.2.1, 25.14.10 a 25.14.12 |

**Validação focal** (funções **extraídas deste documento**, sem implementação paralela; configuração e segredos **sintéticos**; nenhum ambiente
persistente acessado; `docker compose up`, `run` e demais operações de ciclo de vida **nunca** executados: um invólucro apenas os registra). As
classes são distintas: **resolução real do modelo** (`docker compose config` real sobre configuração sintética, que comprovou a precedência da
variável exportada sobre o `.env` e a ausência de `platform` no modelo); **consultas reais** de leitura ao Docker (`image inspect`, `version`);
**simulações de metadados** e de falhas do `config`; **simulação da subida**; **guardas locais**; e, na atualização focal, as dependências
`validar_backup` e `conferir_destino_pg` **simuladas** (já validadas em etapas anteriores).

- Parte A: os **63 casos da R1 preservados**, com a mesma expectativa e a mesma verificação do código de saída e do marcador, adaptados somente
  para o `.env` sintético **completo** (o modelo efetivo exige todos os parâmetros): **63 de 63 conforme**.
- Parte B: **62 casos acrescentados** (B01 a B48 e U01 a U14): aceitações dos modos `anterior` e `nova`; API, web, PostgreSQL, Keycloak e Caddy
  sobrescritos por variável exportada (inclusive os candidatos 17.12 e 26.8.2-3 e misturas das duplas); plataforma declarada, exportada e do
  daemon incompatíveis ou indeterminadas; modelo indisponível, inválido, sem serviço obrigatório, com serviço extra, de outro projeto e sem
  imagem; primeira verificação recusada; rechecagem recusada com marcador preexistente (marcador **removido**); alteração de referência depois
  da aprovação; subida após verificação recusada; subida sem aprovação (ausente, vazia e inválida); subida autorizada e guarda do ingresso
  cidadão; e a atualização focal (argumentos exatos, aprovação `anterior` ou ausente, dependências não saudáveis, ausentes ou inconsultáveis,
  backup de outro projeto, identidades físicas divergentes, backup não validado, variável exportada depois da aprovação): **62 de 62 conforme**,
  cada caso com resultado esperado e observado, código de saída, motivo da recusa (a mensagem esperada foi conferida, para que uma falha
  incidental anterior não conte como sucesso), estado do marcador e alcance (ou não) do caminho de subida.
- Detectabilidade dos defeitos: contra as funções do estado auditado na B1-V2 (HEAD mais as correções da R1, reconstituídas a partir da evidência
  arquivada da R1 e do HEAD), os quatro cenários reproduzem os defeitos: variável exportada **aceita** pela `verificar_imagens`; subida **com
  outra imagem** depois da aprovação; marcador antigo **permanente** após recusa; subida **sem** nenhuma verificação das imagens. Com as funções
  corrigidas, os quatro são barrados. Mutantes das funções corrigidas (sem a conferência do modelo, sem a invalidação do marcador, `subir_stack` sem
  reverificação, marcador sem modo aceito e sem a checagem de plataforma) são detectados pelo conjunto: 29, 12, 11, 2 e 5 casos reprovados,
  respectivamente (a parte A permanece conforme).
- Consistência documental estática (79 verificações): comando focal com `--force-recreate --no-deps`, serviços `api web proxy`, dependências
  saudáveis antes da recriação, backup pareado, seleção de imagens por estado do backup, adoção dos auxiliares, pré-requisitos do
  containerd e API 1.49, decisões e bloqueios; e todo caminho documentado que inicia ou recria serviços passa pela barreira.
- Sintaxe: os 27 blocos `bash` do manual passam em `bash -n`, exceto os mesmos 3 modelos com marcadores `<…>` do HEAD.

**Limitações e pendências.** (a) Os procedimentos de atualização, provisionamento e recuperação foram **apenas inspecionados e testados por
simulação**: **nenhuma** recriação, atualização ou recuperação foi validada operacionalmente. (b) O `provisionar-identidade.sh` (fora do escopo
desta etapa) executa `stop`, `run` e `up` do Keycloak por conta própria no modo de recuperação: a barreira é refeita **imediatamente antes** da sua
chamada, mas as operações internas dele não passam pelo marcador. (c) Há uma janela curta entre a verificação e o `up` (o Compose resolve o
modelo de novo); a garantia vale para o ambiente operado somente por estes procedimentos. (d) O verificador **recusa** os auxiliares corretivos
até a adoção (seção 2): a atualização dos auxiliares e as recuperações que dependem do Keycloak 26.8.2-3 permanecem **bloqueadas**. (e) O
`origem.json` não registra as imagens nem a versão do Keycloak do backup (20.2.1; tratado na B1-R3 por registro complementar, 25.14.14). (f) Um contêiner `Created` (`caddy:2.11.9-alpine`, criado antes
desta etapa) existe no daemon e não foi tocado. A implantação definitiva e a exposição pública permanecem **bloqueadas**/**não autorizadas**.
Evidências: `~/.local/state/pre-hospitalar-lab-b1-r2/evidencias/` (fora do repositório, com `MANIFESTO.sha256`); as da B1 (71 arquivos) e da R1
(18 arquivos) foram reconferidas (71 de 71 e 18 de 18) sem modificação.

#### 25.14.14. Correção dos fluxos operacionais e de recuperação (DEPLOY-03.3-B1-R3)

Correções dos três impedimentos da auditoria B1-V3 (somente documentação, `README.md`, `.env.example` e o **comentário** de orientação do
cabeçalho de `infra/compose.demo.yaml`; o modelo efetivo do Compose, o `Caddyfile`, o `provisionar-identidade.sh`, imagens, serviços e ambientes
persistentes **não** foram alterados):

| Impedimento B1-V3 | Correção | Onde |
|---|---|---|
| 1. Plataforma efetiva: `DOCKER_DEFAULT_PLATFORM` lida só do shell; um valor do `--env-file` escapava | `conferir_modelo_imagens` lê o valor do ambiente **resolvido pelo próprio Compose** (`demo config --environment`, mesmo comando da operação), extrai só essa chave, recusa falha ou resposta vazia da consulta e informa a origem do valor | 2.2, blocos `funcoes`, `.env.example` |
| 2. Marcador e entradas: sessão recusada preservava a aprovação; a 12.3 chamava o provisionador diretamente; `demo start`/`restart` e `up` direto no guia e no Compose | `invalidar_aprovacao_imagens` antes da sessão (também em `reverificar_imagens`), só com estado identificável com segurança; `recuperar_autoridade_admin` aceita `--redefinir-senha-operador`/`--autorizar-temporario` (UUID) e é a única entrada do modo de recuperação; `start`/`restart` substituídos por `subir_stack`; `imagens_em_uso` confere a imagem dos contêineres existentes | Introdução, 2.2, 12.2 a 12.4, 18, cabeçalho do Compose |
| 3. Recuperação e troca: dupla não configurada no destino; Flyway não vinculado ao modo; versão do Keycloak não comprovada; origem parada antes de detectar incompatibilidades | Registro vinculado ao backup (`imagens.json` + `IMAGENS.SHA256SUMS`, gravado por `fazer_backup`); `conferir_compatibilidade_backup`; `preparar_estado <modo> <backup>` comprova antes de criar o estado e grava a dupla; `validar_restaurado` exige imagens, compatibilidade e versão do Keycloak restaurada **antes** da parada; aceite da atualização focal inclui a imagem do `proxy` | 19, 20.2, 20.2.1, 20.4, 22, 25.14.10 |

**Validação** (funções e blocos **extraídos deste documento**, sem implementação paralela; configuração e segredos **sintéticos**; nenhum
ambiente persistente, marcador real, credencial ou *dump* acessado; `up`, `stop`, `start`, `restart`, `run`, `exec`, `docker run`, `pg_restore`
e o provisionador **nunca** executados: um invólucro os registra em ordem num registro sequencial por caso). Os fluxos de recuperação executam
**literalmente** os blocos `restaurar` 1 a 3 (e os blocos `backup`, `recuperar-admin` e o da 12.3); as funções que exigiriam bancos reais e que
**não** foram alteradas (conferidas byte a byte contra o baseline: `conferir_destino_pg`, `validar_destino_restauracao` — cujas guardas locais de
etapa foram preservadas no stub —, `consumidores_inativos`, `barreira_jdbc`, `barreira_identidade`, `conferir_oidc_restaurado`,
`identificar_origem`, `sql_admin`) são substituídas por stubs que também se registram.

- **Reprodução antes da correção:** o mesmo conjunto de 61 casos, contra o documento anterior à R3 (preservado fora do repositório), reprovou
  **40**: plataforma incompatível só no `--env-file` **aceita** (inclusive com `platform` declarada num único serviço) e falha da consulta
  ignorada; aprovação antiga **preservada** após sessão recusada (projeto inválido, `.env` ausente ou de outro estado, também na rechecagem) e
  removida através de link simbólico; provisionador **alcançado** pela 12.3 sem nenhuma aprovação; recuperação de backup pós-`V4` com a dupla
  anterior **levada até a subida**; versão do Keycloak indeterminada, divergente ou candidata **não detectada**; backup sem registro aceito;
  origem **parada** antes de uma divergência de imagem detectável (e, com a plataforma no `.env` do destino, parada **e** destino iniciado);
  fluxo `nova` impossível (dupla não configurada); nenhum registro no backup.
- **Depois da correção:** **61 de 61 conformes** — plataforma (13: arquivo, shell sobre arquivo nos dois sentidos, ausência, vazio, declarada no
  serviço, daemon, falha e resposta vazia da consulta, nenhum valor do ambiente integral nas saídas), marcadores e entradas (20: sessão recusada,
  `.env` ausente e inconsistente, estado não identificável — relativo, vazio, link —, falha da invalidação, aprovação integral, recuperação e
  redefinição recusadas pela rechecagem, repasse exato após aprovação, opções e IDs inválidos, falha do provisionador propagada), recuperação e
  troca (22, fluxos completos) e registro do backup (6, inclusive o fluxo `fazer_backup` → recuperação → troca → provisionador). Cada caso
  negativo confere o **motivo** da recusa, para que uma falha incidental anterior não conte como sucesso, e o registro sequencial comprova
  quais operações seriam alcançadas: nos casos inválidos, **nenhum** `run`/`up` de clusters, `pg_restore`, `stop` da origem, subida ou
  provisionador além do ponto do guarda.
- **Regressão:** os **125 casos da R2** (63 da R1 e 62 da R2) reexecutados contra as funções da R3: **125 de 125 conformes**, com uma única
  adaptação do invólucro (a consulta `config --environment`, que não é JSON, é encaminhada sem os mutadores do modelo); sem a adaptação, os 7
  casos que mutam o modelo (B03, B13, B14, B23 a B26) falham por esse motivo, e não pela função.
- **Consistência e sintaxe:** 62 verificações estáticas (funções preservadas idênticas ao baseline, inclusive `atualizar_aplicacao`, a troca e
  `subir_stack`; ordem das verificações; ausência de `up`/`run`/`start`/`restart` e de `--recuperar-autoridade` diretos nos blocos; aceite do `proxy`;
  decisões e bloqueios preservados); `docker compose config` do arquivo anterior e do atual **idênticos** (o diff do Compose é só de comentário).

**Limitações e pendências.** (a) Tudo foi exercitado por **simulação**: nenhuma recuperação, troca, backup ou atualização foi validado
operacionalmente. (b) A versão gravada em `migration_model` pelo Keycloak 26.8.1 (esperada `26.8.1`) **não** foi observada num banco real; a
tabela e as colunas foram conferidas no *changelog* da imagem aprovada. (c) O efeito de `DOCKER_DEFAULT_PLATFORM` **vazia** sobre um `up` real
não foi observado (tratada como não definida; o daemon precisa ser `linux/amd64`). (d) `imagens_em_uso` e o registro usavam somente o ID da
imagem do contêiner, que no armazenamento containerd auditado é o digest do índice (2) (complementado pelo manifesto efetivamente selecionado na
B1-R4, 25.14.15). (e) Backups sem registro (anteriores à R3) **não** são recuperáveis por este procedimento sem comprovação de compatibilidade
(tratamento detalhado na B1-R4, 20.2.1). (f) A adoção futura dos auxiliares
corretivos exigirá estender `definir_conjunto` e o critério da 20.2.1. (g) Permanecem as limitações classificadas como aceitáveis: operações
internas do provisionador após a chamada guardada, janela residual entre verificação e execução, baseline reconstruído da R2, *placeholders*
preexistentes nos modelos e o contêiner `Created` preexistente. A implantação definitiva e a exposição pública permanecem
**bloqueadas**/**não autorizadas**. Evidências: `~/.local/state/pre-hospitalar-lab-b1-r3/evidencias/` (fora do repositório, com
`MANIFESTO.sha256`); as da B1, R1 e R2 foram reconferidas sem modificação.

#### 25.14.15. Integridade dos procedimentos de implantação e recuperação (DEPLOY-03.3-B1-R4)

Correções dos cinco impedimentos da auditoria B1-V4 (somente este documento e o `README.md`; `Caddyfile`, `.env.example`, `infra/compose.demo.yaml`,
`provisionar-identidade.sh`, imagens, serviços, bancos, marcadores reais e ambientes persistentes **não** foram alterados):

| Impedimento B1-V4 | Correção | Onde |
|---|---|---|
| 1. Leitura textual de `config --environment`: parte de um valor multilinha de outra variável podia ser tomada por `DOCKER_DEFAULT_PLATFORM` e substituir o *fallback* do daemon | `conferir_modelo_imagens` obtém o valor pela interpolação nativa do Compose (`${DOCKER_DEFAULT_PLATFORM:-}` numa chave de extensão de um arquivo sintético lido por stdin, mesmos contexto, `--env-file`, projeto e arquivo da `demo`), como string JSON; recusa falha, resposta malformada, chave preexistente ou modelo divergente do operacional; o ambiente integral não é mais consultado | 2.2, blocos `funcoes` |
| 2. A invalidação antecipada seguia links simbólicos em `DEMO_RUNTIME_DIR` ou em ancestrais e podia remover o marcador de outro estado | `invalidar_aprovacao_imagens` exige que `DEMO_RUNTIME_DIR` e `trabalho/etapas` sejam iguais aos seus caminhos físicos (`pwd -P`), além da recusa de links internos; falha de remoção interrompe e `reverificar_imagens` não a declara como invalidação | 2.2, blocos `funcoes` |
| 3. O registro identificava o índice OCI, não o manifesto efetivamente associado ao contêiner | `imagens_em_uso` lê `ImageManifestDescriptor`, confere labels de projeto e serviço, plataforma `linux/amd64` e igualdade com o manifesto `linux/amd64` local da imagem associada; registro `registro-imagens-v2` com manifesto e plataforma; auxiliares exigem o manifesto aprovado; aceite do `proxy` na atualização focal exige `sha256:fc9cbc10…6424` | 19, 20.2.1, 25.14.10 |
| 4. O backup podia prosseguir com consumidores avulsos ativos após o `stop` | `fazer_backup` executa `consumidores_inativos "$PROJETO" api keycloak` (guarda existente, sem filtro de `oneoff`) depois do `stop` e antes do primeiro `pg_dump`; recusa sem dump, sem publicação e sem religação automática, informando os serviços suspensos | 19 |
| 5. A recuperação podia validar um backup diferente do restaurado; incompatibilidades alcançavam o `pg_restore` | `preparar_estado` grava `trabalho/backup-autorizado`; `restaurar_par` exige o modo aprovado, a compatibilidade e o vínculo **antes** do primeiro `pg_restore`, registra a linha `vinculo` (hashes dos dois manifestos do par, modo e destino) e só grava `completo <hash>` depois de reconferir a identidade; `validar_restaurado` exige o mesmo vínculo **antes** da parada da origem; orientação para backups anteriores à R3 | 20.1, 20.2, 20.2.1, 20.3, 20.4 |

**Validação** (funções e blocos **extraídos deste documento**, pelo mesmo extrator da R3; configuração e segredos **sintéticos**; nenhum ambiente
persistente, marcador real, credencial ou *dump* acessado; `up`, `stop`, `start`, `restart`, `run`, `exec`, `docker run`, `pg_dump`, `pg_restore` e o
provisionador **nunca** executados: um invólucro os registra em ordem). Classes: **consultas reais de leitura** (`docker compose config`, inclusive a
consulta estruturada por stdin, sobre configuração sintética; `docker image inspect`, inclusive `--platform linux/amd64` dos manifestos locais;
`docker version`; `docker volume ls`); **respostas simuladas** (todo `docker ps`/`docker inspect` de contêiner — nenhum contêiner foi criado ou
consultado para obter metadados —, daemon `linux/arm64`, falhas e respostas malformadas); **operações interceptadas**; **guardas locais**; e
**validações estáticas**. O formato do `ImageManifestDescriptor` simulado reproduz o observado (somente leitura) num contêiner real preexistente do
daemon (Keycloak 26.8.1: índice `3f3c5f8e…7332`, manifesto `de6ed510…30f7`, `linux/amd64`).

- **Reprodução antes da correção:** o conjunto focal de 56 casos contra o documento anterior à R4 (preservado fora do repositório) reprovou os
  **26 casos que reproduzem os achados** — falsa definição multilinha aceita como plataforma (inclusive `linux/amd64` falsa com daemon `linux/arm64`
  **aprovada**); marcador de **outro** estado removido por link no diretório, em ancestral e por `..` após link; falha de remoção anunciada como
  invalidação; manifesto divergente, ausente ou de outra plataforma e registro sem manifestos **aceitos**; dumps gerados com escritor permanente ou
  avulso ativo, estado indeterminado ou consulta com falha; `pg_restore` alcançado com backup pós-`V4` em modo anterior e com backup trocado depois
  de `preparar_estado`; troca da origem alcançada com outro backup de metadados iguais, conteúdo substituído, registro alterado, sem vínculo ou de
  outra restauração — e 14 casos de cobertura cujo mecanismo não existia; os outros 16 passaram nos dois documentos.
- **Depois da correção:** **56 de 56 conformes** — plataforma (18: arquivo, precedência da exportada nos dois sentidos, ausência, vazio, declarada
  no serviço, falsa definição multilinha em três combinações, cinco respostas malformadas ou ambíguas, falha da consulta, canários e uma
  demonstração real de que o valor estruturado coincide com o ambiente resolvido e de que o modelo operacional não muda), marcadores (9: estado
  legítimo, link no diretório, em ancestral e interno, `..` após link, caminho não normalizado, falha de remoção sem alcançar o `up`, sessão
  inválida e aprovação integral; nos redirecionamentos, o marcador do outro estado foi conferido **por hash**), manifestos (11), inatividade (6:
  todos inativos, permanente ativo, avulso ativo, estado transitório, inspeção e consulta com falha — sem `pg_dump`, sem `BACKUP CONCLUÍDO`, sem
  `B` e sem religação) e vínculo da restauração (12, inclusive falha simulada de um dos `pg_restore` e os fluxos completos com os blocos
  `restaurar` 1 a 3 e a partir de `fazer_backup`). Cada caso negativo confere o motivo da recusa e o registro sequencial das operações alcançadas.
- **Regressão:** os **125 casos da R2** (harness da R3) **sem nenhuma adaptação**: 125 de 125 (a reordenação que confere o modelo antes da
  consulta da plataforma preservou o motivo de B22); os **61 casos da R3**: 61 de 61 com quatro adaptações do harness, arquivadas em diff
  (`SIM_AMB` aplicado à consulta estruturada, mensagens de C09/C09b, registro sintético v2 e resposta do `inspect` ao template vigente); sem elas,
  27 casos (C09, C09b, C10, 20 fluxos E e G01, G02, G05, G06) reprovam por essas causas, e não por regressão.
- **Consistência e sintaxe:** 61 verificações estáticas (as funções alteradas são exatamente as dez dos achados, com duas novas —
  `identidade_backup` e `vinculo_restauracao` —, as demais preservadas byte a byte, inclusive `demo`, `consumidores_inativos`, `subir_stack`,
  `trocar_para_restaurado_exclusivo` e `atualizar_aplicacao`; blocos operacionais idênticos; ordem das guardas; arquivos protegidos idênticos ao
  baseline; decisões e bloqueios preservados); `bash -n` com as mesmas falhas do baseline (modelos com marcadores `<…>`).

**Limitações e pendências.** (a) Tudo foi exercitado por **simulação**: nenhum backup, recuperação, troca ou atualização foi validado
operacionalmente, e o `ImageManifestDescriptor` de contêineres da stack só será observado na primeira captura real. (b) `-f -` e a interpolação
`${VAR:-}` foram confirmados no Compose 5.3.1 observado; outra versão exige reconfirmação (a função recusa resposta inesperada). (c) `DEMO_RUNTIME_DIR`
precisa ser o caminho físico; um ambiente cujo `$HOME` passe por link simbólico deve usar o caminho resolvido. (d) Backups sem o registro v2 — os
anteriores à R3 e os de formato v1 das simulações da R3 — seguem 20.2.1 (novo backup com a origem disponível; preservação e recuperação suspensa sem
ela). (e) A autorização `trabalho/backup-autorizado`, gravada por `preparar_estado <modo> <backup>`, é **obrigatória** (B1-R5) em `restaurar_par` (antes de
qualquer `pg_restore`) e novamente em `validar_restaurado` (antes da troca), além da identidade do par restaurado. (f) Permanecem as limitações aceitas:
`migration_model` não observado num banco real, janela residual entre verificação e execução, operações internas do provisionador, corridas
concorrentes sobre os diretórios de estado e contêineres criados fora destes procedimentos. A implantação definitiva e a exposição pública permanecem
**bloqueadas**/**não autorizadas**. Evidências: `~/.local/state/pre-hospitalar-lab-b1-r4/evidencias/` (fora do repositório, com `MANIFESTO.sha256`);
as da B1, R1, R2 e R3 foram reconferidas sem modificação.

### 25.15. Adoção dos auxiliares corretivos e modo `definitiva` (DEPLOY-03.3-B2.1)

#### 25.15.1. Estado e escopo

Executada em 2026-12-03 sobre `feat/acesso-remoto-demonstracao` (HEAD `71c0b8c`), contexto `desktop-linux` (Docker 29.10.1, Engine 29.6.2,
API 1.55, Compose 5.3.1, armazenamento containerd, `linux/amd64`). Alterados somente este documento, o `README.md` e o `infra/demo/.env.example`;
o `Caddyfile` (SHA-256 `d84105315012db5c9abd724dcb7f13b73c5dff6582d33ae5681b91b7177193cb`), o `infra/compose.demo.yaml` (modelo efetivo e
comentários), os *launchers*, o guard dos clusters e o provisionador de identidade **não** foram alterados. As imagens da aplicação **não** foram
reconstruídas e nenhuma imagem foi removida, substituída ou retagueada. **Nenhum** ambiente persistente, diretório de estado, segredo,
certificado, rede ou volume foi criado; nenhum *bootstrap*, importação de *realm*, migration, backup ou restauração real foi executado.

#### 25.15.2. Imagens obtidas e identidades

*Pull* autorizado das **duas** referências corretivas, exclusivamente por digest e com `--platform linux/amd64` (sem tags flutuantes):

| Referência | ID local = `Descriptor.digest` (índice OCI) | `RepoDigests` | Manifesto `linux/amd64` |
|---|---|---|---|
| `postgres:17.12-trixie@sha256:97fb5337…af1a9` | `sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9` | `postgres@sha256:97fb5337…af1a9` | `sha256:e711be2c7ff64c9eb8883fc87571621be6caa2f943d825a49e5d20ac5b0221d7` (`linux/amd64`) |
| `quay.io/keycloak/keycloak:26.8.2-3@sha256:7e66a96e…8b3` | `sha256:7e66a96e4739239070aeaf72e4c5decf0f7f682cfc725b9f7ea2b336eaba38b3` | `quay.io/keycloak/keycloak@sha256:7e66a96e…8b3` | `sha256:75b5c435a83b530caba5923922f93d47b2e3f8b4ad9e79200581122996653e55` (`linux/amd64`) |

Todos os valores coincidem com os aprovados. As imagens anteriores (duplas `deploy01-r1`/`deploy01`, `api:deploy01`, `deploy03.3-b-4d3b0c5`,
PostgreSQL 17.11, Keycloak 26.8.1, Caddy 2.11.9) permaneceram com os mesmos IDs; a listagem do daemon só ganhou as duas entradas novas.

#### 25.15.3. Sondas efêmeras

Contêineres descartáveis com `--rm`, `--network none`, `--pull never`, sem credenciais e sem volumes persistentes; no PostgreSQL, `tmpfs` sobre o
`VOLUME` declarado (`/var/lib/postgresql/data`), o que impede volume anônimo, e as capacidades do serviço no Compose; no Keycloak, `--cap-drop ALL`.
O *entrypoint* padrão do PostgreSQL (`docker-entrypoint.sh`) **nunca** foi executado (substituído pelo binário consultado); no Keycloak só foram
usadas consultas de versão e ajuda. Nenhum contêiner, volume ou rede residual (conferido por diferença das listagens e por rótulo próprio).

| Componente | Verificação | Resultado (código de saída) |
|---|---|---|
| PostgreSQL 17.12 | `postgres --version`; `pg_restore`, `pg_dump`, `psql`, `pg_isready` e `pg_controldata --version` | `17.12 (Debian 17.12-1.pgdg13+1)` em todos (0) |
| PostgreSQL 17.12 | `gosu` (1.20) e `gosu postgres pg_controldata --version`, com as capacidades do serviço | disponíveis (0) |
| PostgreSQL 17.12 | `docker-entrypoint.sh` e `docker-enforce-initdb.sh` (usados pelo guard), `bash` 5.2.37, `PGDATA` | presentes; `docker-enforce-initdb.sh` idêntico ao da 17.11; `docker-entrypoint.sh` difere só em `/var/run/postgresql` → `/run/postgresql` (`/var/run` é link para `/run`) (0) |
| PostgreSQL 17.12 | guard do repositório (`proteger-postgres-app.sh --verificar` e `--identificar`) sobre `PGDATA` vazio | recusa esperada, `cluster inexistente` (78), sem iniciar servidor |
| Keycloak 26.8.2-3 | `kc.sh --version` (direto e pelo `keycloak-launcher.sh` do repositório) | `Keycloak 26.8.2`, JVM `21.0.13.1` (0) |
| Keycloak 26.8.2-3 | `java -version` | OpenJDK `21.0.13.1` 2026-11-17 LTS, Red Hat (0) |
| Keycloak 26.8.2-3 | `bootstrap-admin user --help` e `import --help` | sintaxe **idêntica** à do 26.8.1 (`--username`, `--password:env`, `--no-prompt`, `--file`, `--override`) (0) |
| Keycloak 26.8.2-3 | `start --help` | única diferença para o 26.8.1: `--proxy-trusted-addresses` passou a aceitar também *hostname* e porta; o IP literal usado continua válido (0) |
| Keycloak 26.8.2-3 | `bash` (5.1.8, *launcher* e *healthcheck*) e `/opt/keycloak/bin/kc.sh` | presentes; usuário `1000` (0) |

As mesmas sondas foram executadas nas imagens 17.11 e 26.8.1 como referência de comparação. A sonda **não** comprova inicialização de cluster,
*bootstrap*, importação, migração do schema de identidade nem a versão gravada em `migration_model`: o produto se identifica como `26.8.2`, mas
esse valor **não** é presumido como o registrado no banco.

#### 25.15.4. Modo `definitiva`

- `definir_conjunto definitiva` (fonte única): dupla `pre-hospitalar/{api,web}:deploy03.3-b-4d3b0c5` com os IDs fixados, `BUILD_REVISION`
  `4d3b0c55c4ad2e522fad4549ff793366d3d07eeb`, PostgreSQL 17.12 e Keycloak 26.8.2-3 por referência literal, índice e manifesto `linux/amd64`, Caddy
  2.11.9 inalterado e `versao_kc` **vazia** (versão de schema não comprovada). Os modos `anterior` e `nova` mantêm literalmente os valores históricos.
- `verificar_imagens definitiva`, `reverificar_imagens`, `subir_stack` e `restaurar_par` reconhecem o terceiro modo com as **mesmas** guardas:
  referências literais, IDs, digests, manifestos, modelo efetivo do Compose, plataforma, invalidação do marcador antes de qualquer conferência,
  rechecagem antes de cada operação que inicia ou recria serviços, recusa de misturas e propagação explícita das falhas.
- `preparar_estado [modo]` grava as **cinco** referências e o `BUILD_REVISION` do modo; o `.env.example` traz o conjunto `definitiva`, mas não
  influencia os modos históricos.
- `atualizar_aplicacao` (Caminho A) continua exigindo o modo `nova` (não alterada).

#### 25.15.5. Recuperação e limitações de compatibilidade

- O registro `registro-imagens-v2`, `trabalho/backup-autorizado` e o vínculo entre backup e restauração foram preservados sem alteração.
- `conjunto_do_backup` reconhece o conjunto `definitiva` (referências, IDs e manifestos). `conferir_compatibilidade_backup` exige `V4` para ele,
  **recusa** um backup `definitiva` nos modos históricos e um backup histórico no modo `definitiva` e, enquanto a versão de schema do Keycloak
  26.8.2-3 não for comprovada, **recusa** também o backup `definitiva` no próprio modo (aceitação condicionada à validação da implantação). Uma
  versão vazia registrada no backup não satisfaz a comparação.
- Para liberar a recuperação de backups `definitiva`, a implantação autorizada deve observar o valor efetivo de `migration_model`
  (`SQL_KEYCLOAK_VERSAO`) e uma etapa própria deve registrá-lo em `definir_conjunto`, com nova validação focal.
- Restauração histórica com cliente PostgreSQL 17.12 efêmero **não** implementada (20.2.1); procedimentos históricos preservados.
- O provisionador de identidade e o registro do `temp-bootstrap` foram validados com o 26.8.1 (o atributo `is_temporary_admin` e o código de
  retorno do `bootstrap-admin` foram conferidos nessa versão); o comportamento com o 26.8.2-3 só será observado na B2.2. Os recursos de CPU e as
  *flags* efetivas da JVM continuam pendentes (25.14.11).

#### 25.15.6. Ambiente proposto para a B2.2 (NÃO criado)

Provisionamento definitivo **novo** (Caminho B, 25.14.10), sem reutilizar a origem anterior não localizada:

| Parâmetro | Valor |
|---|---|
| Contexto Docker | `desktop-linux` |
| Projeto Compose (`PROJETO`) | `pre-hospitalar-demo-definitivo` |
| Diretório de estado (`DEMO_RUNTIME_DIR`) | `~/.local/state/pre-hospitalar/demo-definitiva` (caminho **físico**, `pwd -P`) |
| Porta HTTPS (`PORTA_HTTPS`) | `8443`, somente `127.0.0.1` |
| Porta do ingresso cidadão | `8081` (padrão de `DEMO_CIDADAO_HTTP_PORT`), somente `127.0.0.1`, listener **fechado** (`503`) |
| Sub-rede / IP do proxy | `10.213.77.0/24` / `10.213.77.10` |
| Conjunto de imagens | modo `definitiva` |

Preservados: publicações somente em *loopback*, ingresso remoto **desabilitado** (`BFF_CIDADAO_REMOTE_ENABLED=false`, sem prova interna), IA
**desabilitada** (fixada no Compose) e isolamento das rotas profissionais. Na inspeção da B2.1 as portas `8443` e `8081` estavam livres, a sub-rede
não colidia com redes Docker existentes e nem o estado nem volumes do projeto existiam; isso deve ser reconferido no início da B2.2.

Sequência prevista (modelo; **não** executada), numa nova sessão, a partir da raiz do repositório, depois dos blocos `bash funcoes`. Ela segue os
blocos `bash preparar` das seções 0 a 12, com uma única diferença: **o modo explícito** em `preparar_estado` e `verificar_imagens` (sem argumento
seria `anterior`); as etapas seguintes leem o modo do marcador por `reverificar_imagens`:

```bash
# B2.2 (modelo): confirme antes que "docker context show" responde desktop-linux.
export DEMO_RUNTIME_DIR="$HOME/.local/state/pre-hospitalar/demo-definitiva"
PROJETO=pre-hospitalar-demo-definitivo
PORTA_HTTPS=8443
SUBREDE=10.213.77.0/24
IP_PROXY=10.213.77.10
umask 077
preparar_estado definitiva
verificar_imagens definitiva
gerar_segredos
gerar_certificados
preparar_clusters
barreira_jdbc novo
bootstrap_identidade
iniciar_api_primeira_vez
provisionar_inicial
```

Depois: ativação do TOTP (seção 13) e os registros pendentes de 25.14.11 (valor de `migration_model`, versão do Java, recursos de CPU e
*flags* da JVM, preservação de clientes, contas, tema e credenciais; login, MFA, consulta, avaliação, autoria e *logout*). Cada etapa só prossegue
com o retorno `0` da anterior; uma recusa exige ler o diagnóstico e, em estado incerto, descartar o estado e o projeto antes de repetir.

#### 25.15.7. Validação focal

Funções extraídas literalmente dos blocos `bash funcoes` deste documento, sem *stubs* das funções alteradas; configuração, estados e backups
**sintéticos** em diretório temporário; `docker` restrito a leituras reais (`image inspect`, inclusive `--platform linux/amd64`, `version`, `info`,
`volume ls`, `compose config`, inclusive a consulta estruturada por stdin) e toda outra chamada **interceptada** (registrada, sem chegar ao daemon).

- **Reprodução antes da alteração (RED):** os 68 casos contra o documento do HEAD reprovaram **33** pelo motivo esperado (modo desconhecido,
  marcador sem modo válido, conjunto não reconhecido); contra o documento do HEAD com o novo `.env.example`, reprovaram **37**, entre eles a
  preparação dos modos `anterior` e `nova` (inclusive com backup), que gravaria PostgreSQL 17.12 e Keycloak 26.8.2-3 nos modos históricos.
- **Depois da alteração:** **68 de 68 conformes**, cada um com código de saída, motivo da recusa e estado do marcador conferidos: aceitação dos
  três modos (4); misturas, tags flutuantes, alias por digest, modo inválido e argumentos (16); *overrides* exportados incompatíveis (5); plataforma
  `linux/arm64` exportada e no `.env`, com controle `linux/amd64` (3); marcador invalidado após recusa, rechecagem aprovada e recusada, `subir_stack`
  alcançando o `up` **somente** após rechecagem aprovada (único caso com chamada interceptada) e marcador inválido (8); `preparar_estado` com as
  cinco referências e o `BUILD_REVISION` de cada modo, seguido de `verificar_imagens` aprovada, e modo inválido sem criar estado (5); compatibilidade
  de backups, guardas históricas preservadas (registro ausente, formato v1, `V4` no modo anterior) e recusa do backup `definitiva` em destino
  histórico (21); `restaurar_par` recusando antes de qualquer `pg_restore` (incompatibilidade, autorização ausente ou divergente, marcador ausente) (6).
- **Mutantes:** sem a guarda da versão vazia, sem a recusa cruzada entre `definitiva` e os modos históricos e sem a gravação dos auxiliares em
  `preparar_estado`, o conjunto reprova 2, 5 e 4 casos, respectivamente.
- **Configuração:** `bash -n` dos blocos operacionais e `docker compose config --quiet` com configuração sintética; modelo efetivo do Compose
  idêntico ao do HEAD. As campanhas da B1 (R1 a R4) **não** foram repetidas integralmente.

#### 25.15.8. Evidências

`~/.local/state/pre-hospitalar-lab-b2-1/evidencias/` (fora do repositório, com `MANIFESTO.sha256` próprio): estado inicial do Git e do Docker,
identidades das imagens, registros do *pull*, sondas com códigos de saída e listagens antes e depois, *harness*, funções extraídas, resultados
RED, GREEN e dos mutantes e conferências finais. Sem credenciais nem configurações sensíveis (somente dados sintéticos). As evidências das
etapas anteriores não foram modificadas. A implantação definitiva (B2.2) depende de autorização explícita; a exposição pública **não** está autorizada.

### 25.16. Ativação temporária do acesso remoto para a defesa (DEPLOY-03.3-C)

**Escopo.** Exposição **temporária**, autorizada pelo responsável **somente** para a defesa, **somente** do portal cidadão (listener
`127.0.0.1:8081`) e somente com dados sintéticos. Os demais requisitos da seção 24 continuam pendentes; esta seção não declara a stack
pronta para acesso externo em geral. A IA externa permanece desabilitada e `/api/v1/transcricoes` continua sem rota no listener.

**Caddy.** `read_body 15s` no bloco `servers :{$DEMO_CIDADAO_HTTP_PORT}` (única alteração no `Caddyfile`). `caddy fmt` sem diferença e
`caddy adapt` com a imagem aprovada: `read_timeout` de 15 s e `read_header_timeout` de 10 s **somente** no servidor `:8081`; o servidor
`:8443` segue sem prazos de leitura configurados. Laboratório descartável (Caddy real e *launcher* real, prova e certificados sintéticos,
*upstream* sintético instrumentado): POST válido `201`; corpo incompleto (100 de 1000 bytes) encerrado em 15,0 s (`504`), com o *upstream*
observando `aborted` **sem** fim de corpo; gotejamento de 1 byte/s cortado aos 15 s; respostas lentas legítimas do *upstream* (12 s e 17 s)
entregues (`201`); corpo incompleto no HTTPS local ainda aberto aos 25 s; POST *chunked* `400` (inalterado). Stack definitiva: corpo
incompleto no listener real encerrado em 15,0 s (`408`), sem ocorrência criada e sem requisição na API.

**Agente.** `cloudflared` 2026.11.2 (binário oficial `cloudflared-linux-amd64`, SHA-256 conferido com o *digest* da API e as notas da
*release*, instalado em `~/.local/bin`, sem `sudo`), em modo *quick tunnel* (`*.trycloudflare.com`, sem conta), encaminhando **somente** para
`http://127.0.0.1:8081`, como serviço de usuário (`systemd-run --user`). Através do agente: POSTs com `Content-Length`, *chunked* HTTP/1.1 e
*stream* HTTP/2 chegaram ao Caddy com `Content-Length` e sem `Transfer-Encoding`; um corpo incompleto não chegou ao Caddy (o *edge* encerrou o
cliente em ~15 s). O Basic Auth e a conta ngrok previstos em 25.13 **não** foram adotados (o QR Code contém somente a URL); a proteção é a
lista positiva, a fronteira de cabeçalhos, a validação de origem e os limites do BFF.

**Ativação.** Procedimento de 25.5 (nova prova com `umask 027`, `BFF_CIDADAO_REMOTE_ENABLED=true`, `BFF_CIDADAO_REMOTE_ORIGIN` com a URL
atribuída pelo provedor, recriação conjunta de `proxy` e `web` por `subir_stack -d --wait --force-recreate --no-deps --no-build --pull never
proxy web` e conferência de 25.3), automatizado por scripts operacionais **fora do repositório**. Sem reinicializar bancos, reimportar o
*realm*, alterar volumes ou reconstruir imagens.

**Validação pela URL pública.** Certificado público válido; `http://` redireciona para `https://`; portal, 17 recursos e manifesto `200`;
registro em navegador com endereço manual: `201`, comprovante com UUID e persistência no banco definitivo; ocorrência visível e aberta no
painel local após login com senha e TOTP. 43 rotas e variantes fora da lista (área profissional, autenticação, consulta, transcrição,
Keycloak, *actuator*, `_next/image`, *chunks* não listados, codificações e *queries*) responderam `404`; a 44ª, `/robots.txt`, é respondida
pelo próprio *edge* (ver limitações). Origem externa, ausente ou `http://`
`403`; sem `Idempotency-Key` `400`; `text/plain` e `gzip` `415`; 70000 bytes `413`; 12 admissões por 60 s no registro remoto e depois `429`
com `Retry-After`. Nenhuma senha, segredo do cliente OIDC ou prova apareceu no HTML, *chunks* e manifesto públicos.

**Limitações observadas.** A URL do *quick tunnel* é aleatória, muda a cada início do agente e **não** sobrevive a uma queda de rede longa: numa
queda de Wi-Fi de ~20 min a Cloudflare descartou o túnel (`Tunnel not found`) e foi preciso abrir outro, reconfigurar a origem (o que recria
`proxy` e `web` e encerra as sessões profissionais) e gerar outro QR Code. O *edge* responde `/robots.txt` por conta própria (`200`, conteúdo
da Cloudflare; o listener responde `404`). O limite de 12 registros remotos por minuto é global. O acesso por celular físico depende de teste do
responsável.

## 26. Transcrição de áudio Groq/Whisper na demonstração (DEPLOY-03.3-D)

**Escopo.** Ativação da transcrição **já implementada** (IA-01, contratos em `docs/contratos/transcricao-audio-*.md`) na stack
definitiva, pelo ingresso local e pelo ingresso cidadão remoto, somente com dados sintéticos. **Sem** novas imagens: a dupla
`pre-hospitalar/{api,web}:deploy03.3-b-4d3b0c5` e o modo `definitiva` de `verificar_imagens` foram mantidos. O Gemini e a
estruturação continuam **desabilitados** (`GEMINI_ESTRUTURACAO_ENABLED: "false"` fixo no Compose).

**Configuração (somente infraestrutura).**

| Item | Onde | Efeito |
|---|---|---|
| `DEMO_TRANSCRICAO_ENABLED` (padrão `false`) | `.env` do estado | `true` habilita juntos `BFF_TRANSCRICAO_ENABLED`, `GROQ_TRANSCRICAO_ENABLED` e `TRANSCRICAO_HTTP_ENABLED`; modelo fixo `whisper-large-v3-turbo` |
| `BFF_TRANSCRICAO_ALLOWED_ORIGINS` | Compose (`web`) | Portal local e, quando definida, `BFF_CIDADAO_REMOTE_ORIGIN` |
| `secrets/groq-api-key` (`0640`, sem quebra de linha) | estado | Segredo Compose montado por *configtree* como `app.transcricao.groq.api-key`; o arquivo deve **existir** (vazio enquanto desabilitada) |
| `DEMO_API_TRUSTSTORE` (padrão `truststore.p12`) | `.env` do estado | `truststore-ia.p12` em `ca/`: CAs públicas do próprio JRE da imagem da API (`keytool -importkeystore` do `cacerts`, em contêiner sem rede) mais a CA da demo (118 entradas). O padrão só contém a CA da demo e impede a conexão TLS com a Groq |
| Rede `egresso_api` (não interna) | Compose | Somente a `api`; sem portas publicadas. As demais redes continuam internas |
| `secrets/ingresso-cidadao/acesso-remoto.bcrypt` (`0640`) | estado | Hash bcrypt (custo 10) da senha da autenticação básica do ingresso remoto |

**Ingresso remoto.** O *launcher* passou a exigir, além da flag, da origem e da prova, o hash bcrypt válido (60 caracteres,
prefixo `$2a$`/`$2b$`/`$2y$`, no máximo 61 bytes); qualquer desvio desabilita o modo remoto (proxy e web recebem a mesma decisão) e
exporta um hash de valor aleatório descartado, apenas para manter o Caddy provisionável (arquivo ausente lido por `{file.*}` impedia a
inicialização do Caddy, inclusive do ingresso local). O Caddy lê o hash por `{env.BFF_CIDADAO_ACESSO_HASH}` e exige autenticação
básica (usuário `banca`) em todo o listener cidadão, exceto manifesto e ícones; o `Authorization` não chega ao *upstream*
(`remoto_base`). `POST /api/v1/transcricoes` entrou na lista positiva **depois** da autenticação, com `Content-Length` obrigatório,
até 2 MiB (`413` antes de encaminhar e `request_body max_size`), `Origin` e `Content-Type` únicos, sem `Content-Encoding`,
*trailers* ou `Upgrade`. O BFF e a API mantêm os próprios limites (2 simultâneas, 6/min, 100/dia cada). A senha **não** vai no QR
Code; fica fora do repositório para o apresentador. Origin isolado não protege a quota: a proteção é a autenticação mais os limites.

**Advisories (2.1.1).** A condição "IA desabilitada" da análise de Jackson 2 e Guava continua válida: ambos entram somente via
`google-genai`, usado apenas pelo adaptador Gemini, que segue desabilitado. O adaptador Groq usa `java.net.http` e Jackson 3 em árvore
(`readTree`), sem coerção de *string* para número. Habilitar o Gemini exige reavaliação.

**Validação (2026-12-03).** `caddy fmt` sem diferença e `caddy adapt` com a imagem aprovada; *launcher* nas imagens do proxy e do web
(hash válido com e sem LF: habilitado; ausente, malformado ou com 62 bytes: desabilitado com hash inutilizável; valor injetado no
ambiente ignorado). `subir_stack -d --wait --force-recreate --no-deps --no-build --pull never api web proxy`: seis serviços saudáveis,
volumes e *system identifiers* inalterados, Flyway V4, portas somente em `127.0.0.1`. Pela URL pública: sem credencial `401`
(`WWW-Authenticate: Basic`), manifesto `200`, senha errada `401`, transcrição sem credencial `401`, sem `Origin` ou com origem externa
`403`, `text/plain` `415`, 3 MB `413`, assinatura inválida `415 CONTEUDO_INCOMPATIVEL` (sem chamar a Groq); área profissional,
sessão, Keycloak, *actuator* e `GET` da transcrição `404`. Chamadas reais à Groq (`whisper-large-v3-turbo`): **3**, todas `200`, com
áudios sintéticos (espeak-ng) dos experimentos; no navegador (microfone sintético) a gravação foi transcrita literalmente, revisada,
aplicada e registrada (`201`), depois avaliada no painel local após senha e TOTP. Falha do provedor simulada no navegador: mensagem de
indisponibilidade, formulário preservado e registro manual `201`. Chave, hash e senha ausentes dos logs e dos 571 KB públicos
inspecionados. Celulares físicos **não** foram testados.

**Desativar somente a transcrição:** `DEMO_TRANSCRICAO_ENABLED=false` no `.env` do estado e
`subir_stack -d --wait --force-recreate --no-deps --no-build --pull never api web proxy` (a autenticação básica permanece).

### 26.1. Correção da transcrição no celular e orientação universal da PWA (DEPLOY-03.3-D-R1)

**Causa raiz.** No celular físico, todas as `POST /api/v1/transcricoes` receberam `401` do Caddy (autenticação básica, corpo não
lido), enquanto as `GET` passavam: o cliente da PWA usava `credentials: "omit"`, e com esse modo o navegador não envia a credencial
HTTP já informada. O `401` caía no caso genérico ("respondeu de forma inesperada"). A validação da 03.3-D não reproduziu o defeito
porque injetava `Authorization` em todas as requisições (`Network.setExtraHTTPHeaders`). Reproduzido no Chromium com desafio real:
`omit` → `401`; `same-origin` → requisição chega ao BFF (`415` para corpo sintético inválido, sem chamar a Groq).

**Correção.** `credentials: "same-origin"` no cliente de transcrição (o mesmo do registro e da sugestão de endereço); o BFF continua
sem copiar `Cookie`/`Authorization` ao backend; Basic Auth, origem, limites e Whisper (`whisper-large-v3-turbo`) inalterados. Texto de
"Como instalar" substituído por orientação universal, sem citar fabricantes, sistemas ou navegadores (visibilidade do botão inalterada).

**Imagem.** Somente o `web`, construído de cópia `git archive` de `b5ef427` mais os arquivos da correção (sem as alterações locais
não versionadas do Gemini; nenhum arquivo `estruturacao-relato` na imagem), com permissões `go+rX` no contexto (um primeiro *build*
com arquivos `0600` falhou com `EACCES` em `next.config.ts` e foi descartado): `pre-hospitalar/web:deploy03.3-d-r1-b5ef427`,
`sha256:5e1de523f31038c05b81ae7c3b2f54c176eb85030cf867036bba22d57f35fb63`, `linux/amd64`, usuário `node`, revisão OCI/buildId
`b5ef42783f0d41e609ea9b9648eba66749d721de-d-r1`. O modo `definitiva` de `definir_conjunto` passou a exigir essa referência e esse ID
para o `web` (API, auxiliares e `BUILD_REVISION` do conjunto inalterados). Na lista positiva do listener cidadão, o *chunk*
`1o3bobm-zp1-g.js` foi substituído por `3zzs_xbak0ovd.js` (demais nomes iguais). Sem Service Worker; *chunks* imutáveis com nomes
novos e HTML com o buildId novo. A imagem `web:deploy03.3-b-4d3b0c5` foi preservada para retorno.

**Validação (2026-12-03).** Suíte do frontend no contexto isolado (71 arquivos, 3361 testes), `tsc` e ESLint sem erros; `caddy fmt`
sem diferença e `caddy adapt` válido; `subir_stack -d --wait --force-recreate --no-deps --no-build --pull never proxy web`, seis serviços
saudáveis, volumes inalterados. Pela URL pública, com Basic Auth pelo desafio do navegador (sem injeção): gravação sintética
`audio/webm;codecs=opus` transcrita (`200`), revisada, aplicada e registrada (`201`); `audio/mp4` AAC fragmentado (`ftyp iso5`) transcrito
(`200`); registro manual `201` sem chamada de transcrição; novo texto exibido. **Duas** chamadas reais à Groq. Celular físico **não**
retestado nesta etapa.

**Retorno.** Restaurar `DEMO_WEB_IMAGE=pre-hospitalar/web:deploy03.3-b-4d3b0c5`, o `id_web` anterior em `definir_conjunto` e o
*chunk* anterior no `Caddyfile`, e recriar `proxy` e `web` pelo mesmo comando.

### 26.2. Tema claro padrão do painel profissional (DEPLOY-FINAL-R1)

**Causa.** `area-profissional.module.css` (`.portal`) e `entrada-profissional.module.css` (`.entrada`) redefiniam toda a paleta em
`@media (prefers-color-scheme: dark)`, e `globals.css` declara `color-scheme: light dark`; com o sistema ou navegador em tema escuro, o
painel (entrada, lista, detalhe e avaliação) abria escuro. O portal cidadão já fixava `color-scheme: light` (`.publico`).

**Correção.** Removidos os dois blocos escuros e fixado `color-scheme: light` em `.portal` e `.entrada` (controles nativos, campos e
barras de rolagem claros); `<meta name="color-scheme">` do documento de erro de autenticação passou a `light`. Sem seletor de temas,
sem alteração de componentes, do portal cidadão, do backend ou de autenticação.

**Imagem.** Somente o `web`, de cópia `git archive` de `b5ef427` mais os arquivos da correção da seção 26.1 e esta (sem os arquivos
`estruturacao-relato` do Gemini): `pre-hospitalar/web:deploy03.3-e-r1-b5ef427`,
`sha256:4d3e0dc6db94c5aa5512a464ff1b869d233e6a1f159490ff06487480492593cf`, `linux/amd64`, usuário `node`, revisão OCI/buildId
`b5ef42783f0d41e609ea9b9648eba66749d721de-e-r1`. Os *chunks* do portal cidadão são idênticos aos da imagem anterior (o `Caddyfile`
não muda); só o CSS do painel profissional ganhou nome novo. A imagem `deploy03.3-d-r1-b5ef427` foi preservada para retorno.

**Retorno.** Restaurar `DEMO_WEB_IMAGE=pre-hospitalar/web:deploy03.3-d-r1-b5ef427` no `.env`, o `id_web`/`ref_web` anteriores em
`definir_conjunto` e recriar o `web` com `subir_stack`.

### 26.3. Nitidez da fotografia da entrada profissional (DEPLOY-FINAL-R2)

**Causa.** A fotografia (`public/ambulancia-entrada-profissional.webp`, 1024 × 683 px, com perda) passava pelo otimizador do
`next/image` (`/_next/image`, qualidade 75). Com `fill`, `sizes="58vw"` e `object-fit: cover` em um quadro alto, o otimizador escolhia
a variante pela **largura** (`w=750` em 1280 × 900 com DPR 1), reamostrada e recomprimida, e o navegador a ampliava de novo (cerca de
1,62×, contra 1,19× do arquivo original). O limite residual é a resolução do próprio arquivo, que não foi alterado.

**Correção.** `unoptimized` no `<Image>` da entrada em `area-profissional.tsx` (uma linha; o mesmo padrão já usado em `src/app/page.tsx`):
o arquivo original é entregue sem reamostragem nem recompressão. Sem alteração de CSS, de outras telas, da PWA, do portal cidadão, do
backend ou de funcionalidades.

**Imagem.** Somente o `web`, de cópia `git archive` de `b5ef427` mais os arquivos das correções das seções 26.1, 26.2 e esta (sem os
arquivos `estruturacao-relato`, `cliente-bff.ts` e `producao.ts` do Gemini): `pre-hospitalar/web:deploy03.3-f-r1-b5ef427`,
`sha256:6a0cf29b865ec01173351e5ce99efe07b8a75407fb3a8415218e9136a89c996c`, `linux/amd64`, usuário `node`, revisão OCI/buildId
`b5ef42783f0d41e609ea9b9648eba66749d721de-f-r1`. Construída com `docker buildx build --builder desktop-linux --platform linux/amd64
--load --no-cache`; tag inédita (as anteriores foram preservadas). Suíte do contexto isolado: 71 arquivos, 3361 testes, `tsc` e ESLint
sem erros. Em relação à imagem `e-r1`, mudam apenas o buildId e **um** *chunk* da rota `/profissional`; os dez *chunks* da lista
positiva do listener cidadão existem na imagem nova e o `Caddyfile` **não** muda. O SHA-256 da fotografia na imagem é idêntico ao do
repositório (`b2275077…c699`).

**Retorno.** Restaurar `DEMO_WEB_IMAGE=pre-hospitalar/web:deploy03.3-e-r1-b5ef427` no `.env`, o `id_web`/`ref_web` anteriores em
`definir_conjunto` e recriar o `web` com `subir_stack`.

### 26.4. Consulta da avaliação pela CENTRAL (CENTRAL-01-D)

**Escopo.** Implantação das alterações já validadas em `cc2fd06` (API: avaliação no detalhe profissional, mediante cabeçalho
explícito) e `247f781` (painel: seção "Avaliação do médico regulador" com observações e data). Sem novas funcionalidades, sem
alteração de autenticação, permissões, banco, migrations, volumes, usuários, credenciais, portal cidadão ou `Caddyfile`.

**Imagens.** Construídas de cópia `git archive` de `247f7812762aadf1248b8dcb2914c57a61208f43` (sem o stash Gemini; nenhum arquivo
`estruturacao-relato` no web), com `docker buildx build --builder desktop-linux --platform linux/amd64 --load --no-cache`, tags
inéditas e revisão OCI igual ao commit. As imagens anteriores foram preservadas.

| Serviço | Referência | ID | Usuário |
|---|---|---|---|
| `api` | `pre-hospitalar/api:central01-d-247f781` | `sha256:ab8aed4913306650fdccd13efc4d44e5ee197ba3e0f56e3ce5f16d09d75209f0` | `10001:10001` |
| `web` | `pre-hospitalar/web:central01-d-247f781` | `sha256:b9a967ac878bef3c92d3f376c6f3edd2a54d14e2d415d15480e8ed4a7c27c6b2` | `node` |

`definir_conjunto definitiva` passou a exigir essas referências e IDs, com `BUILD_REVISION` `247f7812…c57a61208f43` (a revisão do
conjunto segue a da API). Conferências da imagem: migrations `V1` a `V4` com SHA-256 idênticos aos da API anterior, os mesmos 119 jars
em `BOOT-INF/lib` e `application.yaml` idêntico; `BUILD_ID` do web igual à revisão, fotografia profissional com o mesmo SHA-256
(`b2275077…`), `unoptimized`, `credentials: "same-origin"` e tema claro preservados. Os dez *chunks* da lista positiva do listener
cidadão mantêm os nomes (conteúdo inalterado) e o HTML do portal referencia exatamente a lista (o *polyfill* `nomodule`
`0cz1d0mv5g_q7.js` segue fora por decisão, 25.14.3): o `Caddyfile` **não** mudou e o `proxy` não foi recriado.

**DNS no Docker Desktop.** Na rede institucional usada antes da implantação, o servidor DNS da rede recusava consultas com EDNS0 e o
encaminhador interno do Docker Desktop (`192.168.65.7`) não resolvia nomes externos (builds sem acesso aos repositórios e
`api.groq.com` sem resolução na API), embora o resolvedor do host funcionasse em modo degradado. Na internet móvel do celular,
rede prevista para a defesa, a resolução voltou a funcionar sem alteração da configuração do Docker: 8/8 consultas no Docker e na
API, conexão TCP da API a `api.groq.com:443` e TLS público válido (`401` sem chave, sem consumo de quota). Em outra rede, confira
`docker exec <api> getent hosts api.groq.com` antes da demonstração.

**Implantação (2026-12-04).** `verificar_imagens definitiva`; `subir_stack -d --wait --force-recreate --no-deps --no-build --pull
never api` (Flyway: 4 migrations validadas, schema na versão 4, nenhuma migração aplicada); API nova conferida com o web anterior
(lista, detalhe, status e formulário do REGULADOR); em seguida o mesmo comando para `web`. PostgreSQL, Keycloak e `proxy` não foram
recriados; volumes, túnel e URL pública preservados.

**Validação.** Brave com sandbox e TLS validado pela CA da demo em NSS dedicado, via CDP (Playwright indisponível no ambiente),
somente leitura: REGULADOR com senha e TOTP, ocorrência sintética AVALIADA com a seção imediatamente após o cabeçalho, observações e
instante idênticos aos persistidos, sem controles de avaliação; ocorrência RECEBIDA sem a seção e com o formulário do REGULADOR (não
enviado); tema claro com preferência escura emulada e fotografia original; nenhuma resposta `>= 400` após o login. CENTRAL com senha
e TOTP digitado pelo responsável na janela do navegador: a mesma seção, com observações e instante idênticos aos persistidos, e
nenhum controle de avaliação nas ocorrências AVALIADA e RECEBIDA. Banco (contagens, avaliações, Flyway e `system_identifier`),
contas, credenciais OTP e volumes inalterados. Portal cidadão pela
URL pública: desafio Basic Auth real respondido pelo navegador, botão de gravação habilitado, recursos `200`, manifesto e ícones sem
credencial `200`, rotas profissionais e administrativas `404`; usuário `banca`, hash e QR Code inalterados.

**Sincronização das guardas operacionais.** Os scripts de operação fora do repositório carregam uma cópia das funções deste documento.
A cópia passou a ser regenerada por `sincronizar-funcoes.sh` depois de qualquer alteração de `definir_conjunto`, e a carga da sessão
avisa quando a cópia diverge deste documento; os guardas continuam recusando imagens fora do conjunto aprovado.

**Retorno.** Restaurar em `definir_conjunto definitiva` a referência `pre-hospitalar/api:deploy03.3-b-4d3b0c5`
(`sha256:28b20bf7ed8157d019dfbc97e95771ede2aa93de649f780b06c0b85da937ff69`), a referência `pre-hospitalar/web:deploy03.3-f-r1-b5ef427`
(`sha256:6a0cf29b865ec01173351e5ce99efe07b8a75407fb3a8415218e9136a89c996c`) e a revisão `4d3b0c55c4ad2e522fad4549ff793366d3d07eeb`;
regenerar a cópia das funções; restaurar `DEMO_API_IMAGE`, `DEMO_WEB_IMAGE` e `BUILD_REVISION` no `.env`; `verificar_imagens definitiva`
e `subir_stack -d --wait --force-recreate --no-deps --no-build --pull never api web`. Sem restauração de banco: o schema e os dados
são compatíveis com as duas versões.
