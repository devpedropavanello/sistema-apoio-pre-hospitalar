# Validação integrada INT-01 — INT-01.1: preparação do ambiente isolado

> **Escopo desta etapa.** Somente a **preparação estática** da infraestrutura. **Nenhum serviço foi iniciado**, nenhum container, rede ou volume Docker foi criado, nenhuma migration foi executada e nenhum certificado foi gerado. Este documento **não** declara TLS funcional, login realizado, Keycloak operacional nem persistência comprovada. Toda a validação futura usará **somente dados sintéticos**.

## Sumário

1. [Objetivo acadêmico](#1-objetivo-acadêmico)
2. [Estratégia de isolamento](#2-estratégia-de-isolamento)
3. [Infraestrutura planejada](#3-infraestrutura-planejada)
4. [Os dois PostgreSQL](#4-os-dois-postgresql)
5. [Keycloak](#5-keycloak)
6. [Estratégia de HTTPS](#6-estratégia-de-https)
7. [Convenções de portas e hostnames](#7-convenções-de-portas-e-hostnames)
8. [Proteção dos recursos anteriores](#8-proteção-dos-recursos-anteriores)
9. [Barreiras antes de iniciar a API e o Flyway](#9-barreiras-antes-de-iniciar-a-api-e-o-flyway)
10. [Validação estática](#10-validação-estática)
11. [Pendências para a INT-01.2](#11-pendências-para-a-int-012)
12. [Limitações ainda não verificadas](#12-limitações-ainda-não-verificadas)

## 1. Objetivo acadêmico

A INT-01 pretende comprovar, em etapas posteriores e com dados sintéticos, o fluxo:

PWA do cidadão → BFF público → API Java real → PostgreSQL → BFF profissional autenticado → interface `/profissional`.

A INT-01.1 entrega apenas o ambiente reproduzível e isolado em que essa comprovação poderá ocorrer. Protótipo acadêmico: não há integração com SAMU, SUS ou qualquer instituição, e nada aqui indica adequação à LGPD ou a produção.

## 2. Estratégia de isolamento

- **Compose independente:** `infra/compose.int01.yaml` declara todos os serviços sozinho. **Não** se usa `-f compose.yaml -f compose.int01.yaml`, e os dois Composes existentes **não foram modificados**.
- **Projeto exclusivo por execução:** o arquivo usa `name: ${INT01_PROJETO:?...}`. O nome é informado pelo operador e não existe nome global fixo. Os nomes de containers e redes derivam dele, mas devem ser lidos do modelo resolvido pelo Compose (seção 8) e nunca presumidos.
- **Identidade do projeto não substituível:** `COMPOSE_PROJECT_NAME` (no shell ou no arquivo de ambiente) tem precedência sobre `name:` e foi comprovado que redirecionaria o projeto para outro nome existente. Por isso o ambiente da INT-01 usa formato estrito (seção 10), rejeita qualquer chave `COMPOSE_*` e confere que o nome resolvido pelo Compose é exatamente `INT01_PROJETO`.
- **Variáveis só com prefixo `INT01_`, todas obrigatórias (`:?`), sem valores padrão.** O `infra/.env` da aplicação é lido automaticamente pelo Compose quando não há `--env-file`, mas não define nenhuma variável `INT01_*`; portanto a interpolação silenciosa falha em vez de apontar para recursos existentes (comprovado: sem `--env-file`, `config` termina com erro `INT01_PROJETO` ausente).
- **Sem armazenamento persistente:** os dois bancos usam `tmpfs`; não há volume nomeado, anônimo nem bind de dados.
- **Sem recursos compartilhados:** nenhuma rede `external`, nenhum `name:` de rede ou volume, nenhum `network_mode`, nenhum `privileged`, nenhum socket do Docker.

## 3. Infraestrutura planejada

| Serviço | Imagem | Rede | Porta no host | Armazenamento |
| --- | --- | --- | --- | --- |
| `app-postgres` | `postgres:17.11` | `app` | `127.0.0.1:<dinâmica>` → 5432 | `tmpfs` |
| `identity-postgres` | `postgres:17.11` | `identity` | nenhuma | `tmpfs` |
| `keycloak` | `quay.io/keycloak/keycloak:26.8.1` | `identity` | `127.0.0.1:<INT01_KEYCLOAK_HTTPS_PORT>` → 8443 | nenhum (realm e TLS somente leitura) |

- A rede `identity` conecta **somente** o Keycloak ao seu banco; a rede `app` é separada e contém só o banco da aplicação.
- A API Java, o Next.js, o proxy HTTPS e o navegador executam **no host**, fora do Compose.
- As imagens `postgres:17.11` e `keycloak:26.8.1` já existem localmente (conferido por `docker images`). Digests **não** foram fixados.

Recursos adicionais (todos sem execução nesta etapa):

- `infra/int01/.env.example`: modelo de variáveis, só nomes e placeholders.
- `infra/int01/proxy-https.mjs`: proxy HTTPS mínimo para o Next.js (seção 6).
- `infra/int01/validar-estatico.sh`: validação estática somente leitura (seção 10).

## 4. Os dois PostgreSQL

| Aspecto | `app-postgres` | `identity-postgres` |
| --- | --- | --- |
| Dados | `tmpfs` em `/var/lib/postgresql/data` (sintaxe longa, 256 MiB, modo 0700) | idem |
| Volumes nomeados, anônimos ou binds de dados | nenhum | nenhum |
| Publicação | `127.0.0.1::5432` (porta do host atribuída pelo Docker) | nenhuma |
| Rede | `app` | `identity` |
| Credenciais | `INT01_APP_DB_*` | `INT01_IDENTITY_DB_*` |
| Endurecimento | `no-new-privileges`, `cap_drop: ALL` e `CHOWN`, `DAC_OVERRIDE`, `FOWNER`, `SETGID`, `SETUID` (mesmo conjunto já adotado em `compose.oidc.yaml`) | idem |
| Reinício | padrão (`no`): nada volta sozinho | idem |

Não se usam as portas fixas 5432 nem 5433. A porta dinâmica é descoberta com `docker compose ... port app-postgres 5432`.

A imagem declara `VOLUME /var/lib/postgresql/data`; o `tmpfs` explícito no mesmo destino deve impedir o volume anônimo. Isso **só pode ser comprovado com o container em execução** (seção 9).

## 5. Keycloak

- Imagem `26.8.1`, comando `start --import-realm --http-enabled=false` com `--https-certificate-file` e `--https-certificate-key-file`; `KC_HTTP_ENABLED=false` também é definido.
- Banco: apenas `identity-postgres`, por `KC_DB_URL_HOST=identity-postgres`.
- `KC_HOSTNAME=https://<INT01_KEYCLOAK_HOSTNAME>:<INT01_KEYCLOAK_HTTPS_PORT>` (URL completa, definida a cada execução).
- Publicação somente `127.0.0.1:<porta HTTPS>:8443`. A porta 9000 (gerenciamento) e qualquer porta HTTP **não** são publicadas.
- Montagens **somente leitura** com `create_host_path: false`: o realm versionado (`infra/keycloak/pre-hospitalar-realm.json`) e o diretório TLS temporário (`INT01_KEYCLOAK_TLS_DIR`, com `keycloak.pem` e `keycloak-key.pem`).
- `no-new-privileges` e `cap_drop: ALL`.
- Administrador de bootstrap (`INT01_KEYCLOAK_ADMIN_*`): variáveis externas obrigatórias, como em `compose.oidc.yaml`. Serão necessárias na INT-01.2 para habilitar o client; **nada foi criado agora**.
- O realm **não foi alterado**: o client `pre-hospitalar-bff` continua desabilitado, sem usuários, papéis ou credenciais.

**Healthcheck (pendência documentada).** O healthcheck de `compose.oidc.yaml` abre a porta de gerenciamento 9000 por `/dev/tcp` em **HTTP puro**. Com TLS nativo no Keycloak 26, a interface de gerenciamento herda a configuração TLS da interface principal (comportamento recordado da documentação do Keycloak, **não confirmado** em fonte nem em execução neste ambiente), o que tornaria esse teste incompatível; por isso ele **não foi copiado**, e nenhum controle foi relaxado para simular funcionamento. Não foi possível inspecionar o conteúdo da imagem sem criar um container. Mecanismo previsto para a INT-01.2, a partir do host: `curl --cacert <CA temporária> https://<hostname>:<porta>/realms/pre-hospitalar/.well-known/openid-configuration`, esperando `200` e o `issuer` igual ao configurado. Se um healthcheck interno for desejado, ele deverá ser definido e testado na INT-01.2.

## 6. Estratégia de HTTPS

**Nada foi gerado ou instalado.** A estratégia a executar na INT-01.2, em diretório temporário **fora do repositório**, em caminho compartilhado com o Docker (veja a seção 12), com permissão `0700` e removido ao final:

1. **CA descartável** (`openssl`, chave EC P-256, `basicConstraints=CA:TRUE`, validade curta). A chave da CA nunca entra nos diretórios montados.
2. **Dois certificados de servidor**, com `extendedKeyUsage=serverAuth` e SANs correspondentes aos nomes realmente usados:
   - Keycloak: `DNS:<INT01_KEYCLOAK_HOSTNAME>`, `IP:127.0.0.1` (e `IP:::1`);
   - painel (proxy do Next.js): `DNS:<hostname do painel>`, `IP:127.0.0.1` (e `IP:::1`).
3. **Keycloak:** HTTPS nativo com `keycloak.pem` e `keycloak-key.pem` montados somente leitura.
4. **Origem HTTPS do Next.js:** `next start` em HTTP no loopback e `infra/int01/proxy-https.mjs` na frente:
   `node infra/int01/proxy-https.mjs --cert <painel.pem> --key <painel-key.pem> --listen-port <porta> --upstream-port <porta do next>`.
5. **Navegador:** CA importada somente em **perfil temporário** (por exemplo, `certutil -A -d sql:<perfil> ...`), com `acceptInsecureCerts=false`.
6. **Node:** `NODE_EXTRA_CA_CERTS=<CA>` apenas no processo do Next.js (padrão já usado nos testes HTTP do BFF).
7. **JVM da API:** truststore PKCS12 temporário (`keytool -importcert`) passado por `-Djavax.net.ssl.trustStore` apenas ao processo da API. O `cacerts` do Java e a CA global do sistema **não** são alterados; a validação TLS **não** é desabilitada.

**Por que um script Node e não Caddy.** O Caddy foi usado manualmente na PWA-02, mas não está no `PATH`, não há imagem local e sua configuração **não está versionada** (conferido: nenhum `Caddyfile` no repositório); usá-lo exigiria instalação. Node 22, `openssl`, `keytool` e `certutil` já estão instalados e o repositório já usa Node `https` nos testes HTTP do BFF. O proxy tem ~70 linhas, sem dependências: escuta somente em `127.0.0.1`, encaminha ao Next.js em `127.0.0.1` (destino fixo; não é um proxy aberto), acrescenta `x-forwarded-proto: https` e remove `x-forwarded-host`/`x-forwarded-for` recebidos (o BFF não os utiliza para o callback, conforme o [contrato](contratos/bff-profissional-http.md)). Ciclo de vida das conexões: a requisição encaminhada tem tempo limite de inatividade de 30 s (resposta `504` se a origem não responde antes de iniciar a resposta); se o cliente interrompe, a requisição à origem é cancelada; erros no corpo da resposta ou resposta incompleta da origem destroem a conexão com o cliente (sem acrescentar texto a uma resposta já iniciada); não há retry nem log de cabeçalhos, cookies ou corpos. Foi verificado apenas por `node --check` (sintaxe); **não foi executado**. Se a INT-01.2 preferir o Caddy, bastará instalá-lo sob autorização e substituir esse arquivo.

### Coerência de URLs

Todos os valores derivam do mesmo hostname e das mesmas portas escolhidos na execução:

| Item | Valor |
| --- | --- |
| Issuer | `https://<INT01_KEYCLOAK_HOSTNAME>:<INT01_KEYCLOAK_HTTPS_PORT>/realms/pre-hospitalar` |
| `BFF_OIDC_ISSUER` e `OIDC_ISSUER_URI` | exatamente o issuer |
| `OIDC_JWK_SET_URI` | issuer + `/protocol/openid-connect/certs` |
| `BFF_PUBLIC_ORIGIN` | `https://<hostname do painel>:<porta do proxy>` |
| Redirect URI | `BFF_PUBLIC_ORIGIN` + `/api/profissional/auth/callback` |
| `BACKEND_API_ORIGIN` | `http://127.0.0.1:<SERVER_PORT da API>` |

A porta HTTPS do Keycloak **não** é dinâmica: como o issuer a contém, o operador a escolhe e a confirma livre **antes** de subir o ambiente. O certificado não contém porta, portanto não há acoplamento com a escolha.

## 7. Convenções de portas e hostnames

- Hostnames sugeridos: `identidade.int01.localhost` (Keycloak) e `painel.int01.localhost` (Next.js). Nomes distintos evitam que cookies do Keycloak e do BFF compartilhem o mesmo host.
- Nesta máquina, `getent` resolve `*.localhost` para `127.0.0.1` e `::1` (sem alterar `/etc/hosts`). As publicações do Docker e o proxy escutam **somente em IPv4**; clientes que tentarem `::1` primeiro dependem de fallback (**não verificado**).
- Portas **proibidas**: 5432, 5433 e 55000 (recursos existentes) e 8080 (**em uso** por outro processo Java no host; defina `SERVER_PORT` explicitamente para a API). A porta HTTPS do Keycloak deve ser um inteiro decimal entre 1024 e 65535, sem zeros à esquerda e fora dessas quatro; o script de validação rejeita qualquer outro valor, inclusive `0`.
- Cada execução escolhe: porta HTTPS do Keycloak, porta do proxy, porta do Next.js e porta da API; todas confirmadas com `ss -ltn` antes de usar. O banco da aplicação recebe porta dinâmica do Docker.
- Somente `127.0.0.1`; nenhuma porta é aberta em `0.0.0.0`.

## 8. Proteção dos recursos anteriores

Inspecionados em modo **somente leitura** e **não alterados**:

| Recurso | Estado observado |
| --- | --- |
| Container `pre-hospitalar-postgres-1` | parado; volume `pre-hospitalar_postgres_data`; rede `pre-hospitalar_default` |
| Container `sfimoveis-postgres-1` | ativo (PostgreSQL 18, `127.0.0.1:5432`); volume `sfimoveis_postgres-data`; rede `sfimoveis_default` |
| Container `prehosp-a42-wkzyobiv-postgres-1` | parado; sem volume nomeado; rede `prehosp-a42-wkzyobiv_default` |
| Volume sem nome legível (hash) | origem não determinada; não tocado |

O novo Compose não referencia nenhum deles: não há `external`, nomes globais nem volumes. A validação estática verifica a ausência desses nomes no modelo e que o nome do projeto não coincide com `pre-hospitalar`, `pre-hospitalar-identidade`, `sfimoveis`, `infra` nem `prehosp-a42-*`. Também **não** se usa `down -v`, `down --remove-orphans`, `prune` nem remoção de recurso que não tenha sido identificado pelo procedimento abaixo.

**Exclusividade do projeto (inspeção de labels, somente leitura).** O Compose grava o nome do projeto no label `com.docker.compose.project` de **todos** os containers e redes. Os demais labels dependem do tipo de recurso (conferido por `docker inspect` e `docker network inspect` em recursos Compose já existentes neste ambiente, Docker Compose v5.3.1): redes **não** recebem `com.docker.compose.service` nem `com.docker.compose.project.config_files`. Com `P` igual a `INT01_PROJETO`, os labels exigidos são:

| Tipo | Labels exigidos |
| --- | --- |
| Container | `com.docker.compose.project` = `P`; `com.docker.compose.service` ∈ {`app-postgres`, `identity-postgres`, `keycloak`}; `com.docker.compose.project.config_files` = caminho absoluto de `infra/compose.int01.yaml` **deste repositório**, e somente ele |
| Rede | `com.docker.compose.project` = `P`; `com.docker.compose.network` ∈ {`app`, `identity`} |

Não se exigem labels de container nas redes. Para as redes, a identificação é completada pelas conferências do item "Antes de encerrar" abaixo. Quando o nome do projeto, um label, uma ID ou um nome divergir do esperado, **o procedimento falha de forma segura**: nada é iniciado nem removido, e o operador investiga manualmente.

- **Antes de iniciar:** `docker ps -a`, `docker network ls` e `docker volume ls`, todos com `--filter label=com.docker.compose.project=<P>`, devem retornar **vazio**; qualquer recurso já rotulado com esse nome indica reutilização e interrompe o procedimento. Obtenha também os nomes das redes do modelo resolvido (comando abaixo) e confirme, por `docker network ls --filter name=^<nome>$` (correspondência exata, um nome por vez), que nenhum deles já existe. Use sempre o mesmo `--env-file` e o mesmo `-f infra/compose.int01.yaml`, sem exportar nenhuma variável `COMPOSE_*`, e execute a validação estática imediatamente antes.
- **Nomes das redes (modelo resolvido):** os nomes efetivos não são presumidos; são lidos do Compose, e o filtro abaixo imprime somente chave e nome (o modelo, que contém credenciais, trafega apenas pela entrada padrão do `jq`):

  ```bash
  docker compose --env-file <arquivo-env> -f infra/compose.int01.yaml config --format json | jq -r '.networks | to_entries[] | "\(.key)\t\(.value.name)"'
  ```

  A saída deve ter **exatamente duas linhas**, com as chaves `app` e `identity`. Na verificação de uma execução com valores sintéticos, o nome resolvido foi `<P>_app` e `<P>_identity`; isso é apenas uma observação, e o procedimento usa os nomes impressos.
- **Antes de encerrar (`down`) ou remover qualquer recurso:** todas as conferências abaixo devem ser satisfeitas; a primeira divergência interrompe o procedimento sem executar `down`.
  1. **Containers:** listar com `docker ps -a --filter label=com.docker.compose.project=<P>` e confirmar, por `docker inspect --format`, os três labels de container da tabela acima, sem repetir serviço e sem serviço fora da lista. Registrar o ID de cada container.
  2. **Redes, identificação do projeto:** listar com `docker network ls --no-trunc --filter label=com.docker.compose.project=<P> --format '{{.ID}} {{.Name}}'`. O resultado deve ter **exatamente duas** redes e nenhuma outra. Registrar as IDs completas.
  3. **Redes, `app` e `identity`:** para cada ID, `docker network inspect <ID> --format` deve confirmar `com.docker.compose.project` = `P` e `com.docker.compose.network` igual a `app` ou `identity` (cada um exatamente uma vez). O `.Name` real de cada rede deve ser igual ao nome resolvido (comando acima) da mesma chave, e o `.Id` deve ser igual ao registrado no passo 2.
  4. **Redes, vínculos com os containers do ensaio:** em `docker network inspect <ID>`, todo container listado em `.Containers` (aparecem apenas os em execução) deve estar entre os IDs do passo 1; a rede `app` só pode conter `app-postgres`, e a `identity` só `identity-postgres` e `keycloak`. Em sentido inverso, `docker inspect <ID do container> --format` sobre `.NetworkSettings.Networks` deve listar somente nomes de redes resolvidas desta execução.
  5. **Ausência de recursos desconhecidos:** qualquer container ou rede com o label do projeto que não esteja nos passos 1 a 4, qualquer rede vinculada aos containers que não seja `app` ou `identity`, e qualquer volume com o label do projeto (`docker volume ls --filter label=com.docker.compose.project=<P>`, esperado vazio) interrompem o procedimento. Recursos que não estejam identificados por esses passos **não são tocados**, e o operador decide manualmente.
  6. **Encerramento:** somente com os passos 1 a 5 satisfeitos, executar `down` (sem `-v` e sem `--remove-orphans`) com o mesmo `--env-file` e o mesmo `-f`. Em seguida, repetir as três listagens por label do item "Antes de iniciar" e confirmar que retornam vazio.

## 9. Barreiras antes de iniciar a API e o Flyway

**Configuração efetiva (verificada nos arquivos).** `backend/src/main/resources/application.yaml` lê `spring.datasource.url|username|password` de `${DB_URL}`, `${DB_USERNAME}` e `${DB_PASSWORD}` **sem valor padrão**, e `spring.flyway.enabled: true` sem URL própria (o Flyway usa o datasource). Não existe `application-*.yaml` em `src/main`, nem `config/`, `.properties` ou `.env` em `backend/`; os arquivos em `src/test/resources/config` não fazem parte da execução normal. Sem `DB_URL`, a API **não** inicia. A proteção de Testcontainers de `src/test` **não** se aplica à execução normal.

**Barreiras obrigatórias na INT-01.2, antes de executar a API (qualquer falha encerra o procedimento):**

1. **Ambiente limpo:** executar a API com `env -i` e somente as variáveis necessárias (`PATH`, `JAVA_HOME`, `DB_*`, `OIDC_*`, `SERVER_*`). Confirmar a ausência de `SPRING_*` (`SPRING_DATASOURCE_*`, `SPRING_FLYWAY_*`, `SPRING_PROFILES_ACTIVE`, `SPRING_CONFIG_*`), `JAVA_TOOL_OPTIONS` e `JDK_JAVA_OPTIONS` herdados.
2. **`DB_URL` exclusivo do descartável:** `jdbc:postgresql://127.0.0.1:<porta>/<INT01_APP_DB_NAME>`, com a porta obtida de `docker compose port app-postgres 5432`. A porta não pode ser 5432, 5433 nem 55000, e o nome do banco deve ter o prefixo `int01_` e diferir de `pre_hospitalar`.
3. **Inspeção do container** (`docker inspect`, somente leitura): o label `com.docker.compose.project` é igual a `INT01_PROJETO`; as montagens do container contêm **apenas** `tmpfs` em `/var/lib/postgresql/data` (nenhum `volume` ou `bind`); a publicação é `127.0.0.1` com a porta usada em `DB_URL`; `docker volume ls` não ganhou volumes.
4. **Identidade independente do banco, por TCP, antes da API.** Abrir uma conexão SQL **distinta da API** com um cliente do host (`psql`), usando exatamente o mesmo endereço e a mesma porta publicada que irão no `DB_URL` (`host=127.0.0.1 port=<porta de docker compose port app-postgres 5432>`), com `PGOPTIONS='-c default_transaction_read_only=on'`; a senha só pode ir por `PGPASSWORD` no processo do cliente ou por arquivo temporário `0600` (nunca em argumento). Conferir:
   - `current_database()` = `INT01_APP_DB_NAME` e `current_user` = `INT01_APP_DB_USER`;
   - identificação do cluster: `SELECT system_identifier FROM pg_control_system()` pela conexão TCP **deve ser igual** ao obtido, no mesmo instante, por `docker compose ... exec app-postgres psql` (soquete local do container deste projeto); diferença interrompe o procedimento;
   - `current_setting('data_directory')` = `/var/lib/postgresql/data`, `to_regclass('public.flyway_schema_history')` nulo (banco vazio) e `stat -f -c %T /var/lib/postgresql/data` (por `exec`) igual a `tmpfs`;
   - metadados do container (somente leitura, com `docker inspect --format`; **nunca** imprimir `.Config.Env`, que contém a senha): `POSTGRES_DB` e `POSTGRES_USER` lidos por filtro de template devem coincidir com `current_database()` e `current_user`; labels `com.docker.compose.project` (= `INT01_PROJETO`), `com.docker.compose.service` (= `app-postgres`) e `com.docker.compose.project.config_files`; `.Mounts` somente com `tmpfs` em `/var/lib/postgresql/data` (nenhum `volume` ou `bind`); `.NetworkSettings.Ports["5432/tcp"]` com `HostIp` `127.0.0.1` e a `HostPort` usada no `DB_URL`; `docker volume ls` sem volumes novos.
   - `inet_server_port()` informa a porta **de escuta do PostgreSQL**, normalmente a interna `5432`, e **não** a porta publicada dinâmica do host; portanto não se exige igualdade entre os dois valores. A correspondência entre a porta publicada e o container é provada pela comparação do identificador do cluster e pelo `docker inspect`.
5. **Listener e processo da API.** `ss -ltn` confirma a escuta em `127.0.0.1:<porta de DB_URL>` e que a `5432` continua do `sfimoveis`. O dono do listener pode não ser identificável no Docker Desktop; ele **não** substitui a prova do item 4. A API é iniciada com `env -i` e lista fixa de variáveis (item 1) e com argumentos controlados: apenas o comando do Maven Wrapper definido para a execução, **sem** `--spring.*`, `-Dspring.*` nem arquivos de configuração externos.
6. Somente então iniciar a API pelo Maven Wrapper; o Flyway rodará exclusivamente nesse banco.

## 10. Validação estática

Sem iniciar containers, criar redes ou volumes. Com um arquivo de variáveis **sintéticas fora do repositório**:

```bash
infra/int01/validar-estatico.sh <arquivo-env-sintetico>
```

O script recusa os `.env` operacionais existentes, recusa variáveis `INT01_*`/`COMPOSE_*` herdadas do shell e exige **formato estrito** no arquivo de ambiente: linhas em branco, comentários com `#` na primeira coluna ou `CHAVE=valor`, somente com as 12 chaves `INT01_*` obrigatórias, sem repetição, **sem `export`**, sem aspas e sem espaço, `$` ou `\` no valor; qualquer chave `COMPOSE_*` é rejeitada. O valor de `INT01_KEYCLOAK_HTTPS_PORT` deve ser inteiro decimal de 1024 a 65535 fora de 5432, 5433, 8080 e 55000, e `INT01_PROJETO` só pode usar minúsculas, dígitos, `-` e `_`. As mensagens de erro informam apenas o número da linha e o nome da chave, nunca valores. O script então executa `docker compose --env-file ... -f infra/compose.int01.yaml config --quiet`, imprime uma **projeção sanitizada** (sem variáveis de ambiente), confere que o nome do projeto resolvido pelo Compose é exatamente `INT01_PROJETO`, que não há `container_name`, que o hostname anunciado e a porta publicada correspondem aos valores do arquivo, verifica as demais condições da etapa e confirma, uma variável por vez, que a ausência de cada valor crítico é rejeitada. O modelo resolvido (que contém credenciais) trafega somente por entrada padrão do `jq`, nunca por argumentos de subprocessos. Equivalente manual da primeira verificação:

```bash
docker compose --env-file <arquivo-env-sintetico> -f infra/compose.int01.yaml config --quiet
```

### Resultados obtidos

Execução com valores sintéticos transitórios (arquivo no diretório temporário da sessão, fora do repositório):

| Verificação | Resultado |
| --- | --- |
| `docker compose config --quiet` | Aprovado |
| 1. Ambos os PostgreSQL com `tmpfs` em `/var/lib/postgresql/data` | Aprovado |
| 2. Nenhum volume nomeado/anônimo/de topo | Aprovado |
| 3. Nenhuma rede externa, nome global ou `network_mode` | Aprovado |
| 4. Nenhuma referência a containers, volumes ou projetos anteriores; nome do projeto inédito | Aprovado |
| 5. PostgreSQL da aplicação somente em `127.0.0.1`, porta dinâmica | Aprovado |
| 6. PostgreSQL da identidade sem portas | Aprovado |
| 7. Keycloak somente HTTPS (8443) em `127.0.0.1` | Aprovado |
| 8. Porta 9000 não publicada | Aprovado |
| 9. Sem publicação HTTP; `KC_HTTP_ENABLED=false` e `--http-enabled=false` | Aprovado |
| 10. Binds limitados ao realm e ao diretório TLS (fora do repositório) | Aprovado |
| 11. Binds somente leitura, sem criação silenciosa; realm = arquivo versionado | Aprovado |
| 12. Sem `privileged`, `pid`/`ipc` do host, devices, socket do Docker; `cap_drop: ALL`, `no-new-privileges`; Keycloak sem `cap_add` | Aprovado |
| 13. Ausência de cada uma das 12 variáveis obrigatórias é rejeitada; sem `--env-file` o `config` falha | Aprovado |
| 14. `compose.yaml`, `compose.oidc.yaml`, realm e `.env.example` existentes sem diferença em relação ao `HEAD` | Aprovado |
| Redes e imagens | Aplicação separada da identidade; imagens com tags fixas |
| 0, 0b, 0c, 3b (INT-01.1-R1) | Formato estrito sem `COMPOSE_*`; porta HTTPS válida; projeto resolvido = `INT01_PROJETO`; nenhum `container_name`; hostname e porta publicada coerentes com o arquivo | Aprovado |

Saída final do script: **37 verificações aprovadas, 0 falhas** (as 33 originais mais 0, 0b, 0c e 3b). Os filtros foram exercitados por mutações deliberadas em cópia fora do repositório (porta 9000 publicada, volume nomeado, `privileged`, rede externa, bind gravável, `container_name`, `KC_HOSTNAME` com outra porta ou outro host, porta publicada divergente do arquivo): todas foram detectadas.

### Correções da auditoria independente (INT-01.1-R1)

| Achado | Correção | Evidência |
| --- | --- | --- |
| A01 | Chaves `COMPOSE_*` rejeitadas (shell e arquivo); nome resolvido deve ser igual a `INT01_PROJETO`; inspeção de labels documentada (seção 8) | `COMPOSE_PROJECT_NAME=sfimoveis` no arquivo alterava o nome do projeto; agora é rejeitado |
| A02 | Porta decimal 1024–65535, fora das proibidas, correspondente ao hostname anunciado | `0`, `abc`, `1023`, `65536`, `018443`, `5432`, `5433`, `8080`, `55000` rejeitadas; `1024`, `18443`, `65535` aprovadas |
| A03 | Proxy com tempo limite, cancelamento ao desconectar e tratamento de erros de fluxo (seção 6) | `node --check`; **testes funcionais pendentes** (seção 12) |
| A04 | Modelo processado por entrada padrão do `jq` | Senhas sintéticas apareciam 2–4 vezes em argumentos de subprocessos; agora 0 |
| A05 | Procedimento de identidade do banco por TCP (seção 9) | Somente documentação; nenhuma consulta executada |
| A06 | Verificação 3b contra `container_name` | Mutação com `container_name` detectada |
| A07 | Formato estrito declarado e validado (sem `export`) | `export VAR=valor`, aspas, `$`, `\`, espaço e CRLF rejeitados com mensagem clara |
| A08 | Contexto Docker corrigido (seção 12) | `docker context show` informou `desktop-linux` |

Estado do Docker **antes e depois** idêntico: mesmos três containers, três volumes e redes; nenhum recurso criado.

## 11. Pendências para a INT-01.2

- Escolher e confirmar livres as portas; gerar CA, certificados e truststores temporários (seção 6) em caminho compartilhado com o Docker.
- Subir somente o `identity-postgres` e o Keycloak e verificar: TLS, issuer, JWKS e SANs; `KC_HOSTNAME` com porta; leitura da chave pelo usuário do container; importação do realm; readiness (seção 5) e comportamento da porta 9000.
- Habilitar o client `pre-hospitalar-bff` **somente no Keycloak descartável** (redirect URI exata, segredo sintético), criar contas sintéticas, papéis e TOTP, sem alterar o realm versionado.
- Subir o `app-postgres` e executar as barreiras da seção 9; só então iniciar a API (Flyway) e o Next.js com o proxy.
- Executar o fluxo completo do navegador e as verificações de persistência; encerrar e comprovar a limpeza pelo procedimento "Antes de encerrar" da seção 8 (conferência de containers e redes, `down` sem `-v` e sem `--remove-orphans`, e listagens por label vazias).

## 12. Limitações ainda não verificadas

Tudo abaixo foi **inferido ou não testado**, pois nenhum serviço foi iniciado:

- O contexto do Docker observado nesta máquina foi `desktop-linux` (Docker Desktop, VM); em outro ambiente o contexto pode ser diferente: confira com `docker context show`. Caminhos de bind precisam estar em área compartilhada com o Docker Desktop (o diretório pessoal costuma estar; `/tmp` e `/run/user` podem não estar); a publicação em `127.0.0.1` e o mapeamento de UID/permissões do arquivo da chave **não** foram verificados.
- O `tmpfs` com modo `0700` e o `chown` do entrypoint do PostgreSQL com o conjunto reduzido de capacidades; a ausência de volume anônimo.
- `start` do Keycloak (não `start-dev`) com `KC_HOSTNAME` em URL com porta e certificado montado; tempo da construção inicial no primeiro start.
- Comportamento TLS da porta de gerenciamento 9000 e o healthcheck (seção 5).
- Resolução de `*.localhost` por Node, Java e Firefox e o fallback IPv6 → IPv4.
- O proxy `proxy-https.mjs` (apenas sintaxe verificada). Testes funcionais **pendentes** para a INT-01.2 (exigem iniciar servidores): tempo limite com origem lenta, cancelamento quando o cliente desconecta, origem que fecha no meio do corpo, preservação de métodos, corpo, caminho, query, `Host`, `Location` e `Set-Cookie`, e recusa de destinos diferentes do loopback fixo.
- Digests das imagens não fixados; `restart` desativado (um reinício do Docker Desktop descarta os bancos `tmpfs`, o que é o comportamento desejado).
- O `.env.example` e este documento não substituem uma auditoria independente.
