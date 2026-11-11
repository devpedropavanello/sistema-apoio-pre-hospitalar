# Validação integrada INT-01

## Estado por etapa

| Etapa | Escopo | Situação | Registro |
| --- | --- | --- | --- |
| INT-01.1 | Preparação estática do ambiente isolado | Concluída; registro histórico preservado | Seções 1 a 12 |
| INT-01.2 | Ambiente descartável real, TLS, Keycloak, client e contas sintéticas, proxy HTTPS (etapas A, B, C, C2 e D) | Concluída no escopo planejado; sem login real, sem MFA e sem fluxo com API ou Next.js | [Seção 13](#13-validação-operacional-da-int-012-etapas-a-a-d) |
| INT-01.3 | Primeiro fluxo completo com API, Flyway, Next.js, navegador e autenticação real | Fluxo executado e registrado; auditorias Codex R1 e R2 com ajustes (sem P0/P1); laboratório ainda ativo, sem encerramento | [Seção 14](#14-validação-funcional-da-int-013-etapas-a1-a-d-e-consolidação); as pendências originais estão em [13.13](#1313-pendências-e-condições-de-entrada-da-int-013), reconciliadas em [14.13](#1413-reconciliação-com-as-pendências-da-seção-1313) |

> **Escopo da INT-01.1 (registro histórico preservado).** As seções 1 a 12 descrevem o estado ao final da INT-01.1 e não foram reescritas, **com uma única exceção normativa**: as barreiras 2 a 7 da [seção 9](#9-barreiras-antes-de-iniciar-a-api-e-o-flyway) foram revisadas na INT-01.2-DOC-FIX (identidade do PostgreSQL), com a mudança registrada na própria seção. O que ali consta como pendente, não iniciado ou não verificado é reconciliado com a INT-01.2 na [seção 13.14](#1314-reconciliação-com-as-pendências-da-int-011). Somente a **preparação estática** da infraestrutura. **Nenhum serviço foi iniciado**, nenhum container, rede ou volume Docker foi criado, nenhuma migration foi executada e nenhum certificado foi gerado. Este documento **não** declara TLS funcional, login realizado, Keycloak operacional nem persistência comprovada. Toda a validação futura usará **somente dados sintéticos**.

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
13. [Validação operacional da INT-01.2 (etapas A a D)](#13-validação-operacional-da-int-012-etapas-a-a-d)
    - [13.1 Identificação da execução e versões](#131-identificação-da-execução-e-versões)
    - [13.2 Matriz de etapas](#132-matriz-de-etapas)
    - [13.3 Ambiente descartável e recursos criados](#133-ambiente-descartável-e-recursos-criados)
    - [13.4 Isolamento e preservação dos recursos anteriores](#134-isolamento-e-preservação-dos-recursos-anteriores)
    - [13.5 Certificados e TLS](#135-certificados-e-tls)
    - [13.6 PostgreSQL descartáveis (etapa B)](#136-postgresql-descartáveis-etapa-b)
    - [13.7 Keycloak (etapa C)](#137-keycloak-etapa-c)
    - [13.8 Client e contas sintéticas (etapa C2)](#138-client-e-contas-sintéticas-etapa-c2)
    - [13.9 Testes negativos de segurança](#139-testes-negativos-de-segurança)
    - [13.10 Proxy HTTPS (etapa D)](#1310-proxy-https-etapa-d)
    - [13.11 Testes não realizados](#1311-testes-não-realizados)
    - [13.12 Limitações](#1312-limitações)
    - [13.13 Pendências e condições de entrada da INT-01.3](#1313-pendências-e-condições-de-entrada-da-int-013)
    - [13.14 Reconciliação com as pendências da INT-01.1](#1314-reconciliação-com-as-pendências-da-int-011)
    - [13.15 Lacunas de evidência e segurança do registro](#1315-lacunas-de-evidência-e-segurança-do-registro)
14. [Validação funcional da INT-01.3 (etapas A1 a D e consolidação)](#14-validação-funcional-da-int-013-etapas-a1-a-d-e-consolidação)
    - [14.1 Resultado em síntese](#141-resultado-em-síntese)
    - [14.2 Identificação, ambiente e versões](#142-identificação-ambiente-e-versões)
    - [14.3 Arquitetura efetivamente exercitada](#143-arquitetura-efetivamente-exercitada)
    - [14.4 Identidade e isolamento do banco](#144-identidade-e-isolamento-do-banco)
    - [14.5 Flyway V1 e Hibernate validate](#145-flyway-v1-e-hibernate-validate)
    - [14.6 Next.js e proxy HTTPS](#146-nextjs-e-proxy-https)
    - [14.7 Login real, TOTP e MFA](#147-login-real-totp-e-mfa)
    - [14.8 Autorização](#148-autorização)
    - [14.9 Sessão: renovação e logout](#149-sessão-renovação-e-logout)
    - [14.10 Fluxo do registro: PWA, PostgreSQL e CENTRAL](#1410-fluxo-do-registro-pwa-postgresql-e-central)
    - [14.11 Testes negativos e limitações](#1411-testes-negativos-e-limitações)
    - [14.12 Correção do proxy e teste de regressão](#1412-correção-do-proxy-e-teste-de-regressão)
    - [14.13 Reconciliação com as pendências da seção 13.13](#1413-reconciliação-com-as-pendências-da-seção-1313)
    - [14.14 Auditorias Codex R1 e R2 e reconciliações](#1414-auditorias-codex-r1-e-r2-e-reconciliações)
    - [14.15 Varredura final de segredos](#1415-varredura-final-de-segredos)
    - [14.16 Pendências para o encerramento seguro do laboratório](#1416-pendências-para-o-encerramento-seguro-do-laboratório)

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

> **Revisão normativa (INT-01.2-DOC-FIX).** Na redação da INT-01.1, a barreira 2 exigia que o nome do banco tivesse o prefixo `int01_`. A INT-01.2 criou bancos com o padrão `prehosp_int01_<app|idp>_<sufixo da execução>` (13.6), o que descumpria a regra literal. A regra de prefixo foi **substituída** por igualdade com o nome exato configurado, e as barreiras 3, 4 e 6 foram detalhadas e a nova barreira 6 (repetição imediata) foi acrescentada. Como a API e o Flyway não foram iniciados na INT-01.2, as barreiras passam a valer para a INT-01.3. Os nomes dos bancos e os arquivos operacionais **não** foram alterados. A identidade do banco **nunca** é validada por busca de substring ou de prefixo: um nome parecido não prova que se trata do banco descartável.

**Barreiras obrigatórias na INT-01.3, antes de executar a API (qualquer divergência encerra o procedimento, sem correção automática):**

1. **Ambiente limpo:** executar a API com `env -i` e somente as variáveis necessárias (`PATH`, `JAVA_HOME`, `DB_*`, `OIDC_*`, `SERVER_*`). Confirmar a ausência de `SPRING_*` (`SPRING_DATASOURCE_*`, `SPRING_FLYWAY_*`, `SPRING_PROFILES_ACTIVE`, `SPRING_CONFIG_*`), `JAVA_TOOL_OPTIONS` e `JDK_JAVA_OPTIONS` herdados.
2. **`DB_URL` exclusivo do descartável:** `jdbc:postgresql://127.0.0.1:<porta>/<INT01_APP_DB_NAME>`, com a porta obtida de `docker compose port app-postgres 5432`. A porta não pode ser 5432, 5433 nem 55000. O nome do banco no `DB_URL` deve ser **exatamente igual** (comparação de igualdade de texto, não de prefixo nem de substring) ao valor de `INT01_APP_DB_NAME` do arquivo de ambiente da execução descartável, e igual ao `POSTGRES_DB` do container e ao `current_database()` obtido na barreira 4. O nome deve diferir de `pre_hospitalar`. O padrão `prehosp_int01_app_<sufixo da execução>`, efetivamente usado na INT-01.2, serve apenas como verificação de coerência do nome; ele **não** comprova a identidade do banco, que depende das barreiras 3 e 4.
3. **Inspeção do container** (`docker inspect`, somente leitura), confirmando **projeto, serviço, container, labels e mapeamento TCP**: o label `com.docker.compose.project` é igual a `INT01_PROJETO`; o label `com.docker.compose.service` é `app-postgres`; o label `com.docker.compose.project.config_files` aponta somente para `infra/compose.int01.yaml` deste repositório; o nome e o ID completo do container são exatamente os registrados para esta execução e coincidem com o resultado de `docker compose ... ps` do mesmo projeto, e não existe outro container com esse serviço e esse projeto; as montagens do container contêm **apenas** `tmpfs` em `/var/lib/postgresql/data` (nenhum `volume` ou `bind`); a publicação `5432/tcp` é `127.0.0.1` com a `HostPort` usada em `DB_URL`; `docker volume ls` não ganhou volumes.
4. **Identidade independente do banco, por TCP, antes da API.** Abrir uma conexão SQL **distinta da API** com um cliente do host (`psql` ou uma sonda JDBC independente da API, como a da INT-01.2-B), usando exatamente o mesmo endereço e a mesma porta publicada que irão no `DB_URL` (`host=127.0.0.1 port=<porta de docker compose port app-postgres 5432>`), com `PGOPTIONS='-c default_transaction_read_only=on'`; a senha só pode ir por `PGPASSWORD` no processo do cliente ou por arquivo temporário `0600` (nunca em argumento). Conferir:
   - `current_database()` = `INT01_APP_DB_NAME` e `current_user` = `INT01_APP_DB_USER`;
   - identificação do cluster: `SELECT system_identifier FROM pg_control_system()` pela conexão TCP do host (`psql` ou JDBC) **deve ser igual** ao obtido, no mesmo instante, por `docker compose ... exec app-postgres psql` (soquete local do container deste projeto, identificado na barreira 3); diferença interrompe o procedimento e nada é iniciado;
   - `current_setting('data_directory')` = `/var/lib/postgresql/data`, `to_regclass('public.flyway_schema_history')` nulo (banco vazio) e `stat -f -c %T /var/lib/postgresql/data` (por `exec`) igual a `tmpfs`;
   - metadados do container (somente leitura, com `docker inspect --format`; **nunca** imprimir `.Config.Env`, que contém a senha): `POSTGRES_DB` e `POSTGRES_USER` lidos por filtro de template devem coincidir com `current_database()` e `current_user`; labels `com.docker.compose.project` (= `INT01_PROJETO`), `com.docker.compose.service` (= `app-postgres`) e `com.docker.compose.project.config_files`; `.Mounts` somente com `tmpfs` em `/var/lib/postgresql/data` (nenhum `volume` ou `bind`); `.NetworkSettings.Ports["5432/tcp"]` com `HostIp` `127.0.0.1` e a `HostPort` usada no `DB_URL`; `docker volume ls` sem volumes novos.
   - `inet_server_port()` informa a porta **de escuta do PostgreSQL**, normalmente a interna `5432`, e **não** a porta publicada dinâmica do host; portanto não se exige igualdade entre os dois valores. A correspondência entre a porta publicada e o container é provada pela comparação do identificador do cluster e pelo `docker inspect`.
5. **Listener e processo da API.** `ss -ltn` confirma a escuta em `127.0.0.1:<porta de DB_URL>` e que a `5432` continua do `sfimoveis`. O dono do listener pode não ser identificável no Docker Desktop; ele **não** substitui a prova do item 4. A API é iniciada com `env -i` e lista fixa de variáveis (item 1) e com argumentos controlados: apenas o comando do Maven Wrapper definido para a execução, **sem** `--spring.*`, `-Dspring.*` nem arquivos de configuração externos.
6. **Repetição imediata antes da API e do Flyway.** As verificações das barreiras 2, 3, 4 e 5 (nome exato do banco, projeto, serviço, container, labels e mapeamento TCP, identificador do cluster por TCP e no container, `tmpfs`, ausência de volumes e listener) devem ser **repetidas imediatamente antes** de iniciar a API, na mesma sessão e com a mesma porta, ainda que já tenham sido executadas antes (inclusive na INT-01.2-B). Resultados anteriores não substituem a repetição, porque o ambiente pode ter sido recriado e a porta dinâmica pode ter mudado. Qualquer divergência, em qualquer item, **interrompe o procedimento**: a API e o Flyway não são iniciados, nada é corrigido automaticamente e o operador investiga manualmente.
7. Somente então iniciar a API pelo Maven Wrapper; o Flyway rodará exclusivamente nesse banco.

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

> *Registro histórico da INT-01.1. Situação após a INT-01.2: [seção 13.14](#1314-reconciliação-com-as-pendências-da-int-011).*

- Escolher e confirmar livres as portas; gerar CA, certificados e truststores temporários (seção 6) em caminho compartilhado com o Docker.
- Subir somente o `identity-postgres` e o Keycloak e verificar: TLS, issuer, JWKS e SANs; `KC_HOSTNAME` com porta; leitura da chave pelo usuário do container; importação do realm; readiness (seção 5) e comportamento da porta 9000.
- Habilitar o client `pre-hospitalar-bff` **somente no Keycloak descartável** (redirect URI exata, segredo sintético), criar contas sintéticas, papéis e TOTP, sem alterar o realm versionado.
- Subir o `app-postgres` e executar as barreiras da seção 9; só então iniciar a API (Flyway) e o Next.js com o proxy.
- Executar o fluxo completo do navegador e as verificações de persistência; encerrar e comprovar a limpeza pelo procedimento "Antes de encerrar" da seção 8 (conferência de containers e redes, `down` sem `-v` e sem `--remove-orphans`, e listagens por label vazias).

## 12. Limitações ainda não verificadas

> *Registro histórico da INT-01.1. Situação após a INT-01.2: [seção 13.14](#1314-reconciliação-com-as-pendências-da-int-011).*

Tudo abaixo foi **inferido ou não testado**, pois nenhum serviço foi iniciado:

- O contexto do Docker observado nesta máquina foi `desktop-linux` (Docker Desktop, VM); em outro ambiente o contexto pode ser diferente: confira com `docker context show`. Caminhos de bind precisam estar em área compartilhada com o Docker Desktop (o diretório pessoal costuma estar; `/tmp` e `/run/user` podem não estar); a publicação em `127.0.0.1` e o mapeamento de UID/permissões do arquivo da chave **não** foram verificados.
- O `tmpfs` com modo `0700` e o `chown` do entrypoint do PostgreSQL com o conjunto reduzido de capacidades; a ausência de volume anônimo.
- `start` do Keycloak (não `start-dev`) com `KC_HOSTNAME` em URL com porta e certificado montado; tempo da construção inicial no primeiro start.
- Comportamento TLS da porta de gerenciamento 9000 e o healthcheck (seção 5).
- Resolução de `*.localhost` por Node, Java e Firefox e o fallback IPv6 → IPv4.
- O proxy `proxy-https.mjs` (apenas sintaxe verificada). Testes funcionais **pendentes** para a INT-01.2 (exigem iniciar servidores): tempo limite com origem lenta, cancelamento quando o cliente desconecta, origem que fecha no meio do corpo, preservação de métodos, corpo, caminho, query, `Host`, `Location` e `Set-Cookie`, e recusa de destinos diferentes do loopback fixo.
- Digests das imagens não fixados; `restart` desativado (um reinício do Docker Desktop descarta os bancos `tmpfs`, o que é o comportamento desejado).
- O `.env.example` e este documento não substituem uma auditoria independente.

## 13. Validação operacional da INT-01.2 (etapas A a D)

> **Escopo e leitura.** A INT-01.2 criou e operou o ambiente descartável real (dois PostgreSQL e um Keycloak), validou TLS, discovery e JWKS, configurou o client profissional e duas contas sintéticas **somente no Keycloak descartável** e testou funcionalmente o proxy HTTPS com uma origem sintética. **Não** comprovou login real pelo BFF, MFA, emissão ou validação de tokens, autorização `401`/`403`, Flyway, API Java, Next.js nem o fluxo cidadão → central. Todos os dados são sintéticos; nada aqui indica integração com SAMU, SUS ou adequação à LGPD ou a produção.
>
> **Base documental.** Esta seção foi redigida a partir de relatórios e evidências sanitizados do diretório da execução, que fica **fora do Git**. Os testes **não foram reexecutados** para esta documentação, e os arquivos com senhas, segredos, tokens, TOTP ou chaves privadas **não foram consultados**.
>
> **Situação da evidência.** *Evidenciado*: há saída ou relatório sanitizado consultado. *Reportado*: afirmado em manifesto, em relatório ou pelo executor da etapa, sem a saída bruta ou o artefato auditável correspondente; **não** é evidência independente, mas também **não** equivale a "não realizado". *Não realizado*: sem execução ou sem registro.

### 13.1 Identificação da execução e versões

| Item | Valor |
| --- | --- |
| Identificador da execução | `int01-20261110t123210z-46fabe15` (também é o nome do projeto Compose) |
| Branch e HEAD | `feat/int-01-2-validacao-operacional` e `84adcad` |
| Diretório da execução | `~/.cache/prehosp-int01/<identificador>`, fora do repositório, com permissão `0700`; contém CA, chaves, truststore e arquivos de ambiente, e **nada disso entra no Git** |
| Linha do tempo (UTC, 10/11/2026) | A: 12:32; B: bancos iniciados às 13:24:39; C: Keycloak iniciado às 13:44:13 e pronto às 13:44:52; C2: aproximadamente 13:57 a 13:58 (horário dos arquivos de evidência); D: execuções de 14:13:58 a 14:14:38 e de 14:15:08 a 14:15:47 |
| PostgreSQL | imagem `postgres:17.11` (PostgreSQL 17.11, Debian 17.11-1.pgdg13+2) |
| Keycloak | imagem `quay.io/keycloak/keycloak:26.8.1` (Quarkus 3.40.1); ID local da imagem `sha256:3f3c5f8e03c6…`; digest de registro **não** fixado |
| Node.js | v22.23.1 (harness e proxy) |
| Hostnames | `identidade-46fabe15.int01.localhost` (Keycloak) e `painel-46fabe15.int01.localhost` (painel) |
| Portas | Keycloak HTTPS 18443; proxy HTTPS 19443; origem sintética do harness 19081; banco da aplicação 40349 (dinâmica, somente `127.0.0.1`); reservadas e não utilizadas: Next.js 13000 e API 18081 |
| Issuer | `https://identidade-46fabe15.int01.localhost:18443/realms/pre-hospitalar` |
| Redirect URI do client | `https://painel-46fabe15.int01.localhost:19443/api/profissional/auth/callback` |

### 13.2 Matriz de etapas

| Etapa | Escopo | Resultado | Situação da evidência |
| --- | --- | --- | --- |
| A | Configuração e certificados temporários | CA descartável, dois certificados de servidor e truststore PKCS12; validações de OpenSSL, de x509 no Node, do truststore e do Compose estático aprovadas (seção 13.5) | **Reportado** (manifesto da execução, gerado na etapa A; seu `servicos_iniciados: false` reflete apenas aquele instante). O TLS do Keycloak foi depois **evidenciado** na etapa C |
| B | PostgreSQL descartáveis | Dois containers criados, iniciados e `healthy`; identidade do banco da aplicação confirmada por TCP (seção 13.6) | **Evidenciado** |
| C | Keycloak real, TLS, discovery e JWKS | Realm importado; TLS estrito aprovado; discovery e JWKS coerentes com o issuer (seções 13.5 e 13.7) | **Evidenciado** |
| C2 | Client OIDC e contas sintéticas | Client habilitado e endurecido somente no Keycloak descartável; duas contas criadas (seção 13.8). Testes negativos de protocolo OIDC relatados pelo executor (seção 13.9) | **Evidenciado** (relatório sanitizado) para a configuração; **Reportado**, sem artefato auditável, para os testes negativos |
| D | Testes funcionais do proxy HTTPS | 40 cenários aprovados e 0 falhas na segunda execução; a primeira teve 37 aprovados e 3 falhas do harness; S13 com ressalva de cobertura (seção 13.10) | **Evidenciado** (relatório e resultados das duas execuções) |

### 13.3 Ambiente descartável e recursos criados

A estratégia é a da [seção 2](#2-estratégia-de-isolamento): Compose independente (`infra/compose.int01.yaml`), projeto exclusivo por execução, bancos em `tmpfs`, publicações somente em `127.0.0.1` e montagens somente leitura. Recursos criados **exclusivamente** para a INT-01:

| Tipo | Nome | ID (12 caracteres) | Observação |
| --- | --- | --- | --- |
| Rede | `int01-20261110t123210z-46fabe15_identity` | `54324e13b4dc` | Contém somente `identity-postgres` e `keycloak` |
| Rede | `int01-20261110t123210z-46fabe15_app` | `e2e89d530c7b` | Contém somente `app-postgres` |
| Container | `int01-20261110t123210z-46fabe15-identity-postgres-1` | `462e9c9ffedf` | `postgres:17.11`; sem porta publicada |
| Container | `int01-20261110t123210z-46fabe15-app-postgres-1` | `46a4eefb7832` | `postgres:17.11`; `127.0.0.1:40349` → 5432 |
| Container | `int01-20261110t123210z-46fabe15-keycloak-1` | `475636f5bfcf` | `keycloak:26.8.1`; `127.0.0.1:18443` → 8443 |
| Volumes | nenhum | — | Volumes com o label do projeto: 0; a lista de volumes é idêntica à anterior à INT-01.2 |
| Processos temporários | harness e proxy HTTPS (etapa D) | — | Encerrados por `SIGTERM` ao final de cada execução; limpeza comprovada pelo cenário N14 da execução final |

Estado ao final da etapa D: os três containers e as duas redes **continuam em execução, de propósito**, para a INT-01.3. Estado de saúde registrado após a etapa D: `app-postgres` e `identity-postgres` `healthy`; `keycloak` em execução, **sem healthcheck configurado** (o Docker não informa estado de saúde para ele), e não `healthy`. A configuração do Keycloak não foi alterada para criar um healthcheck. Nenhuma limpeza foi executada; o procedimento "Antes de encerrar" da [seção 8](#8-proteção-dos-recursos-anteriores) **não foi exercitado**.

### 13.4 Isolamento e preservação dos recursos anteriores

Os recursos anteriores foram comparados em seis momentos: antes da etapa B, no fim da B, após o Keycloak, na linha de base da C2 (somente listagem) e antes e depois da D. Em todos os registros, estado, contagem de reinícios, instante de início (quando registrado), redes e volumes ficaram **idênticos**.

| Recurso anterior | ID | Estado observado em todos os momentos |
| --- | --- | --- |
| `prehosp-a42-wkzyobiv-postgres-1` | `1fd887ed3005` | Parado; iniciado em 04/11/2026; sem volume; reinícios 0 |
| `pre-hospitalar-postgres-1` | `5479f7c8468f` | Parado; iniciado em 05/11/2026; volume `pre-hospitalar_postgres_data`; reinícios 0 |
| `sfimoveis-postgres-1` | `11e0b00072a5` | Ativo e `healthy`; iniciado em 10/11/2026 às 11:08:47 UTC; `127.0.0.1:5432` mantida; reinícios 0 |
| Volumes anteriores | — | `fded3d74ddd9…`, `pre-hospitalar_postgres_data` e `sfimoveis_postgres-data`, inalterados |
| Redes anteriores | — | `pre-hospitalar_default`, `prehosp-a42-wkzyobiv_default` e `sfimoveis_default`, inalteradas, além de `bridge`, `host` e `none` |

Evidências complementares de isolamento:

- **Portas.** Nenhuma porta proibida (5432, 5433, 8080, 55000) foi usada pelo ambiente. O listener `8080` de outro processo Java permaneceu nos instantâneos de antes e depois da etapa D.
- **Segregação de redes.** A rede `identity` contém só `identity-postgres` e `keycloak`; a `app` contém só `app-postgres`. O Keycloak conecta apenas ao `identity-postgres` (conexões originadas no IP do Keycloak) e o `app-postgres` não tem tabelas do Keycloak nem conexões dele.
- **Labels do Keycloak.** `com.docker.compose.project` igual ao identificador da execução, serviço `keycloak` e `config_files` apontando somente para `infra/compose.int01.yaml` deste repositório.
- **Realm versionado.** O `sha256` de `infra/keycloak/pre-hospitalar-realm.json`, registrado antes da C2 (`65ef2240…d584`), é igual ao do arquivo atual do repositório.
- **Proxy.** O `sha256` de `infra/int01/proxy-https.mjs` (`3b535495…f3fe`) é o mesmo antes e depois de cada execução da etapa D e igual ao do arquivo atual: o proxy **não foi modificado**.
- **Docker na etapa D.** As listagens de containers, estados, redes e volumes de antes e de depois da etapa D são idênticas.
- **Não atribuído.** Um listener `127.0.0.1:39037` aparece no instantâneo posterior à etapa D e não no anterior. Nenhuma evidência o associa a processo (não é a porta do proxy nem a da origem sintética) e ele não existia na verificação feita ao redigir esta seção. Registrado como lacuna (13.15).

### 13.5 Certificados e TLS

**Certificados temporários (etapa A, reportado).** Todos com validade curta e emitidos pela CA descartável, cuja chave não está entre as montagens do Keycloak (somente o realm versionado e o diretório TLS).

| Certificado | `notBefore` | `notAfter` |
| --- | --- | --- |
| CA descartável | 10/11/2026 12:32:10 GMT | 17/11/2026 12:32:10 GMT |
| Servidor do Keycloak | 10/11/2026 12:32:10 GMT | **15/11/2026 12:32:10 GMT** |
| Servidor do painel (proxy) | 10/11/2026 12:32:10 GMT | **15/11/2026 12:32:10 GMT** |

Validações reportadas no manifesto: OpenSSL (cadeia, `serverAuth`, hostname exato, IP `127.0.0.1` e `::1`, SAN exato, `CA:FALSE`, rejeição de hostname errado), x509 no Node (`checkHost`, `checkIP`, emissor e assinatura, sem rede), truststore PKCS12 (uma `trustedCertEntry` com fingerprint igual ao da CA) e `infra/int01/validar-estatico.sh` sem falhas.

**TLS do Keycloak (etapa C, evidenciado).**

| Verificação | Resultado |
| --- | --- |
| `openssl s_client` estrito (cadeia, hostname e IP) | Conexão estabelecida; `Verification: OK`; nome verificado igual ao hostname do Keycloak; TLSv1.3 com `TLS_AES_256_GCM_SHA384`; assinatura ECDSA P-256 com SHA-256; certificado com `O=TCC INT-01 descartavel` |
| `curl --cacert` no discovery e no JWKS | `200` nos dois, com verificação TLS bem-sucedida |
| Sem a CA | Falha de verificação (emissor local não encontrado) |
| Hostname fora dos SANs | Falha de verificação (nenhum nome alternativo corresponde) |
| HTTP puro na porta 18443 | Sem resposta HTTP (resposta vazia) |

A versão do TLS vem do `openssl`: a variável `ssl_version` não existe no `--write-out` do `curl` instalado (falha de ferramenta, sem efeito no resultado).

**TLS do proxy (etapa D, evidenciado).** Ver 13.10: certificado válido com CA confiável (TLSv1.3, fingerprint conferido), conexão por nome e por IP, e rejeição de CA não confiável, de CA alheia e de hostname incompatível, sem requisição chegar à origem.

### 13.6 PostgreSQL descartáveis (etapa B)

| Verificação | Resultado | Situação |
| --- | --- | --- |
| Criação e início | Duas redes e dois containers criados e iniciados | Evidenciado |
| Saúde | Ambos `healthy`, sem reinícios e sem OOM | Evidenciado |
| Publicação | `app-postgres` em `127.0.0.1:40349` → 5432; `identity-postgres` somente em `5432/tcp` interno | Evidenciado |
| Volumes | Nenhum volume nomeado ou anônimo criado (volumes com o label do projeto: 0; lista de volumes inalterada) | Evidenciado |
| `tmpfs` em `/var/lib/postgresql/data` | O entrypoint concluiu com o conjunto reduzido de capacidades (containers `healthy`) e a ausência de volume é compatível com o `tmpfs`; **a inspeção direta da montagem não consta nas evidências sanitizadas** | Parcial |
| Nomes dos bancos | `prehosp_int01_app_46fabe15` e `prehosp_int01_idp_46fabe15`, distintos de `pre_hospitalar` | Evidenciado |
| Banco da identidade | Mesmo identificador de cluster na etapa B e na C (o Keycloak escreveu nele, sem trocá-lo); distinto do cluster da aplicação | Evidenciado |
| Banco da aplicação | Vazio: `flyway_schema_history` ausente, 0 relações em esquemas de usuário e 0 tabelas em `public` | Evidenciado |

**Identidade TCP do banco da aplicação (comprovada).** Uma sonda JDBC independente da API (`SondaIdentidade.java`, no diretório da execução) conectou por TCP em `127.0.0.1`, host exigido pelo próprio código, em sessão somente leitura (`default_transaction_read_only=on`, `transaction_read_only=on`). O resultado foi comparado com a referência registrada a partir do container:

| Campo | Referência do container | Sonda por TCP | Resultado |
| --- | --- | --- | --- |
| Banco | `prehosp_int01_app_46fabe15` | igual | Igual |
| Usuário | usuário sintético da aplicação | igual | Igual |
| Identificador do cluster (`system_identifier`) | `7706533175604465703` | `7706533175604465703` | Igual |
| Diretório de dados | `/var/lib/postgresql/data` | igual | Igual |
| `flyway_schema_history` | ausente | ausente | Igual |

O identificador do cluster da identidade (`7706533175670497319`) é diferente do da aplicação.

Divergências em relação ao procedimento da [seção 9](#9-barreiras-antes-de-iniciar-a-api-e-o-flyway), item 4: a prova usou JDBC e não `psql`; **não constam** nas evidências sanitizadas a porta efetivamente usada pela sonda (a única publicada era a 40349), `stat -f` com o tipo `tmpfs`, a inspeção do container (`POSTGRES_DB`, `POSTGRES_USER`, labels dos bancos e `.Mounts`) e a identificação do dono do listener. Esses itens devem ser repetidos na INT-01.3 antes de iniciar a API.

**Inconsistência reconciliada (INT-01.2-DOC-FIX).** A redação original da barreira 2 da seção 9 exigia o prefixo `int01_` no nome do banco, enquanto os nomes efetivos usam `prehosp_int01_`. A intenção (nome exclusivo e distinto de `pre_hospitalar`) foi atendida, mas a regra escrita não foi cumprida literalmente. A **regra foi corrigida** na seção 9: o padrão efetivo desta execução é reconhecido, e a validação exige igualdade com o nome exato configurado (`INT01_APP_DB_NAME`), confirmação de projeto, serviço, container, labels e mapeamento TCP, comparação do identificador do cluster entre a conexão por TCP e o container, inspeção de `tmpfs` e ausência de volumes, e **repetição de tudo isso imediatamente antes de iniciar a API e o Flyway**, com interrupção diante de qualquer divergência. Os nomes dos bancos e os arquivos operacionais não foram alterados. Esta correção é **documental**: nenhuma dessas verificações foi reexecutada para a reconciliação, e a evidência desta execução continua sendo a descrita acima (com as lacunas do parágrafo anterior).

### 13.7 Keycloak (etapa C)

| Verificação | Resultado | Situação |
| --- | --- | --- |
| Container | Criado e iniciado depois de o `identity-postgres` ficar `healthy`; usuário 1000, `privileged=false`, `cap_drop: ALL`, sem `cap_add`, `no-new-privileges`, política de reinício `no`, IPC privado; no processo, `CapEff` zerado e `NoNewPrivs=1` | Evidenciado |
| Comando | `start --import-realm --http-enabled=false` com certificado e chave montados | Evidenciado |
| Publicação | Somente `127.0.0.1:18443` → 8443; **nenhum** listener na porta 9000 e nenhuma porta HTTP; as portas do JGroups (7800 e 57800) escutam só dentro da rede interna | Evidenciado |
| Montagens | Realm versionado e diretório TLS, ambos `RW=false`; escrita no diretório TLS recusada (sistema de arquivos somente leitura) e no diretório do import recusada por permissão; chave legível pelo usuário 1000 (modo `0600`), sem exibir o conteúdo | Evidenciado |
| Inicialização | Esquema criado por Liquibase no `identity-postgres`; realm `master` inicializado; importação com estratégia `IGNORE_EXISTING`; realm `pre-hospitalar` importado com sucesso; servidor iniciado em 24,567 s escutando HTTPS em 8443; administrador temporário de bootstrap criado (credenciais não registradas) | Evidenciado |
| Logs | Três avisos `WARN` (funcionalidades descontinuadas `identity-brokering-api:v1` e `twitter-broker:v1`, registradas duas vezes, e a opção `shouldAttachRoute` do sticky session); nenhum `ERROR` nem `FATAL` | Evidenciado |
| Estado do realm | Realms `master` e `pre-hospitalar` presentes no banco (indicador de habilitação `t`); client `pre-hospitalar-bff` **desabilitado** logo após a importação, como no arquivo versionado | Evidenciado |
| Discovery | `200`; `issuer` igual ao esperado; todos os endpoints anunciados no host e na porta configurados; 0 URLs `http://`; `jwks_uri` igual a issuer + `/protocol/openid-connect/certs`; PKCE `plain` e `S256` anunciados | Evidenciado |
| JWKS | `200`; duas chaves RSA, `RS256` (`use=sig`) e `RSA-OAEP` (`use=enc`), com `x5c` e **sem** material privado | Evidenciado |
| Prontidão | O Keycloak não tem healthcheck no Compose; a prontidão foi verificada por requisição externa ao discovery (`200`), como previsto na [seção 5](#5-keycloak) | Evidenciado |

O relatório de C registra `algs_do_jwks_dentro_do_discovery: false`. Conferindo os metadados públicos, `RS256` consta na lista de algoritmos de assinatura do `id_token` e `RSA-OAEP` na lista de criptografia: o `false` vem de a verificação comparar as duas chaves contra a lista de assinatura, e não indica divergência.

### 13.8 Client e contas sintéticas (etapa C2)

Configuração sanitizada, aplicada **somente** no Keycloak descartável:

| Item | Valor |
| --- | --- |
| Client | `pre-hospitalar-bff`, habilitado e confidencial; o segredo é sintético e fica fora do Git |
| Fluxos | `standardFlow` ativo; implicit, direct grants e service accounts **desativados** |
| PKCE | `S256` |
| `fullScopeAllowed` | `false` |
| ACR mínimo | `minimum.acr.value=2`; nenhum mapper de `acr` |
| Redirect URI e web origin | Exatos, **sem curingas** |
| Post-logout redirect URIs | Vazio (o `+` herdado da importação foi esvaziado) |
| Mappers | Mapper de audience preservado; configuração esperada da API: audiência `pre-hospitalar-api` e `azp` `pre-hospitalar-bff` |
| Conta `central-46fabe15` | Papel de negócio `CENTRAL` |
| Conta `semacesso-46fabe15` | Sem papéis de negócio (alvo previsto do teste de `403`) |
| Credenciais | Senhas e segredo do client existem apenas no arquivo de ambiente sintético da execução, modo `0600`, **fora do Git** |
| TOTP | **Não matriculado**; a matrícula ocorrerá no primeiro login (fluxo `browser-mfa`) |
| Realm versionado | Sem alteração (13.4) |

Os dados do Keycloak vivem em `tmpfs`: se o `identity-postgres` for parado ou recriado, o client e as contas se perdem, e uma nova importação recria o client desabilitado.

O relatório da C2 registra expressamente: **login real, tokens e `401`/`403` não foram testados**.

### 13.9 Testes negativos de segurança

**TLS (evidenciado).** Keycloak: sem CA, hostname fora dos SANs e HTTP puro falham (13.5). Proxy: CA não confiável, CA alheia, hostnames incompatíveis, HTTP em texto puro e requisições com `Content-Length` e `Transfer-Encoding` conflitantes são recusados antes de alcançar a origem (13.10).

**OIDC de protocolo (reportado pelo executor da C2, sem artefato auditável).** O executor da etapa C2 **reportou** os resultados abaixo para requisições de autorização e de token contra o client `pre-hospitalar-bff` do Keycloak descartável:

| Teste negativo | Resultado reportado |
| --- | --- |
| PKCE ausente | Rejeitado |
| PKCE `plain` | Rejeitado |
| `redirect_uri` divergente | HTTP 400 |
| Implicit Flow | Rejeitado |
| Client secret incorreto | Rejeitado |
| Password Grant e Client Credentials | Rejeitados |

**Classificação da evidência.** Esses resultados são **reportados**, e **não** constituem evidência independente: nem o relatório sanitizado da C2, nem o manifesto, nem os demais arquivos sanitizados consultados contêm as requisições, as respostas ou os códigos de erro correspondentes. Esta documentação **não afirma que os testes não foram realizados**; afirma que **não há artefato auditável** que os comprove, e essa é uma **lacuna documental** preservada (13.15). Nada foi inferido nem reconstruído além do que o executor reportou. Os dados reportados não detalham os motivos de cada rejeição, e não se registra código de resposta além do HTTP 400 do `redirect_uri` divergente.

**Não registrados** nem reportados, e portanto sem resultado afirmado:

- ausência ou divergência de `state` e `nonce`;
- recusa, pela API, de token com `iss`, `aud`, `azp` ou `acr` incorretos, expirado ou reaproveitado;
- qualquer comportamento com **tokens reais**, MFA e autorização `401`/`403`, que dependem do login real e permanecem **pendentes**.

O discovery (`discovery.json` sanitizado) anuncia, para o servidor em geral, `plain` entre os métodos de PKCE (13.7) e os `grant_types` implicit, password e client credentials; a configuração do client desativa esses fluxos (13.8), e a recusa por parte do servidor consta apenas do relato acima. Os testes entram nas pendências da INT-01.3 (13.13): obter registro auditável dessas recusas e validar tokens reais, MFA e autorização.

### 13.10 Proxy HTTPS (etapa D)

O proxy `infra/int01/proxy-https.mjs` foi exercitado por um harness Node com **origem sintética em processo** (porta 19081) e certificado do painel (porta 19443), sem Next.js. Cenários de timeout usaram os 30 s reais do proxy.

| Execução | Início e fim (UTC) | PASS | FAIL | INFO |
| --- | --- | --- | --- | --- |
| 1 | 14:13:58 a 14:14:38 | 37 | 3 | 4 |
| 2 (final) | 14:15:08 a 14:15:47 | **40** | **0** | 4 |

**Três falhas do harness na primeira execução.** O `sha256` do proxy é o mesmo nas duas execuções: nenhuma falha exigiu mudança no proxy, e a versão do harness da primeira execução **não foi preservada** (somente a final).

| Teste | Sintoma na execução 1 | Causa | Resultado na execução 2 |
| --- | --- | --- | --- |
| S01 | Exceção `Cannot read properties of null (reading 'name')` | Leitura da cifra negociada (`getCipher()`) devolveu nulo; falha na leitura do atributo TLS pelo harness, inferida pela mensagem de erro | Aprovado: `authorized=true`, TLSv1.3, `TLS_AES_256_GCM_SHA384`, fingerprint do painel conferido, status `200` |
| N14 | Exceção `Command failed: pgrep -P <pid>` | O `pgrep -P` retorna código 1 quando não há processos-filho, que é o resultado esperado; o harness final trata o código 1 como "sem filhos" (conferido no código) | Aprovado: encerrado por `SIGTERM`, PID inexistente, sem filhos, portas 19443 e 19081 sem `LISTEN` nem `ESTAB` |
| S13 | 2 ocorrências na varredura de segredos nas evidências (9 arquivos, 26 valores procurados) | **Reportada pelo executor, não comprovada**: o executor atribuiu a falha à classificação indevida do `RUN_ID` como segredo. Os registros sanitizados consultados informam apenas as contagens (2 ocorrências, 9 arquivos, 26 valores); **não indicam qual valor ou arquivo gerou as ocorrências**, de modo que a ocorrência exata não está documentalmente comprovada | Aprovado: 0 ocorrências (11 arquivos, 16 valores procurados) |

**Reconciliação S13 (INT-01.2-DOC-FIX).** Execução 1: 37 aprovados e três falhas do harness (S01, N14 e S13); execução 2: 40 aprovados e nenhuma falha. Os **conjuntos verificados foram diferentes** (26 valores em 9 arquivos na execução 1; 16 valores em 11 arquivos na execução 2) e a mudança não está documentada. Por isso **não se declara equivalência de cobertura** entre as duas execuções: o PASS de S13 na execução 2 vale somente para o conjunto de 16 valores e 11 arquivos então varridos, e não prova que as 2 ocorrências da execução 1 eram falsos positivos nem que o conjunto da execução 2 cobre o da execução 1. A causa atribuída (classificação indevida do `RUN_ID` como segredo) é um relato do executor, sem artefato que a demonstre. **Pendência:** realizar, antes de publicar as evidências finais da INT-01.3, uma varredura **reproduzível e sanitizada** (conjunto de arquivos e de valores explícito e registrado, saída sem os valores procurados). Essa varredura **não foi executada** nesta documentação (13.13 e 13.15).

**Cenários aprovados na execução final** (agrupados):

| Grupo | IDs | O que foi verificado |
| --- | --- | --- |
| Inicialização | S11, S12 | Porta inválida (12 casos) e certificado ou chave ausente, inexistente ou incompatível impedem a inicialização, sem listener e sem PEM no erro |
| TLS e fronteira | S01 a S06, S08 | Certificado válido com CA confiável; conexão por nome (`*.localhost`) e por IP; CA não confiável, CA alheia e hostname incompatível rejeitados sem chegar à origem; HTTP em texto puro sem resposta |
| Superfície de rede | S09, S10, S10b | Listener somente em `127.0.0.1` (`127.0.0.2` e `::1` recusam); URL absoluta, `//host`, `CONNECT`, `Upgrade` e cabeçalhos arbitrários não desviam o destino fixo; `Content-Length` com `Transfer-Encoding` rejeitado antes da origem |
| Encaminhamento | F01 a F13 | Método, path, query, codificação e parâmetros repetidos preservados byte a byte; corpos de 1 MiB, chunked, vazio e de resposta de 2 MiB íntegros (SHA-256); `HEAD`; `Host` original; `X-Forwarded-Proto` igual a `https` (inclusive sobrescrevendo `http`); `X-Forwarded-Host` e `X-Forwarded-For` do cliente removidos; status, `Location` e múltiplos `Set-Cookie` (inclusive `Expires` com vírgula) preservados |
| Falhas da origem | N01, N01b, N02 | Origem indisponível: `502` sanitizado (inclusive com o proxy em uso); origem inativa antes dos headers: `504` aos 30,014 s |
| Interrupções | N03, N04, N10 | Resposta cortada, chunked sem terminador e origem silenciosa após corpo parcial: conexão encerrada, sem segunda resposta nem `504` anexado |
| Cancelamento | N05, N06, N07 | Cliente que desconecta no upload, aguardando a origem ou no download cancela o trabalho na origem |
| Tempo limite por inatividade | N08, N09 | Download e upload com atividade contínua por mais de 34 s não são encerrados |
| Limpeza e sigilo | N12, N13, N14, S13 | Sem conexões pendentes após ociosidade; proxy sem saída em `stdout` e `stderr` (nenhum log de cabeçalhos, cookies ou corpos); encerramento limpo por `SIGTERM`; varredura de segredos nas evidências sem ocorrências **no conjunto da execução 2, com ressalva de cobertura** (ver "Reconciliação S13" abaixo) |

**Observações informativas (não são falhas).**

| ID | Observação | Consequência |
| --- | --- | --- |
| S11b | O parser de porta usa `Number()`: formas como `0x4A3B`, `1e4` e ` 19443 ` seriam aceitas (análise de código; não executado para não abrir portas não autorizadas) | Risco baixo, pois a porta é definida pelo operador; **não corrigido** nesta etapa |
| F14 | Cabeçalhos hop-by-hop são repassados nos dois sentidos (`Connection: keep-alive` e `Keep-Alive: timeout=5` ao cliente) | Informativo |
| F15 | Cabeçalhos de proxy arbitrários do cliente (`Forwarded`, `X-Real-IP`, `X-Forwarded-Port`) chegam à origem | O proxy só remove `X-Forwarded-Host` e `X-Forwarded-For` e define `X-Forwarded-Proto`; exige inspeção da fronteira de confiança antes da integração com o Next.js |
| S07 | TLS 1.1 não pôde ser exercitado: o cliente local o recusou (`ERR_SSL_NO_PROTOCOLS_AVAILABLE`) | Evidência parcial; a versão mínima aceita pelo proxy **não foi comprovada** |
| S02 | `*.localhost` resolveu para `::1` e `127.0.0.1`; o proxy escuta só em IPv4 e o Node concluiu pelo fallback | Fallback comprovado no Node; Java e Firefox **não verificados** |

### 13.11 Testes não realizados

- Login real pelo BFF (Authorization Code com PKCE, callback, cookies de sessão em HTTPS), MFA e matrícula de TOTP.
- Emissão e validação de tokens, autorização `401`/`403`, renovação de sessão e logout.
- Validação com **tokens reais**, MFA e autorização `401`/`403` (acima). Os testes negativos de protocolo OIDC foram **reportados** como executados na C2, mas **não têm artefato auditável** (13.9); a lacuna documental permanece.
- Flyway e migrations; inicialização da API Java; uso real do banco da aplicação.
- Next.js e o proxy HTTPS com o Next.js real; navegador com perfil temporário.
- Fluxo completo PWA do cidadão → BFF público → API → PostgreSQL → BFF profissional → `/profissional`, persistência e correlação de UUIDs.
- Conexão da JVM da API ao Keycloak com o truststore temporário (o truststore só foi validado por listagem, de forma reportada).
- Resolução de `*.localhost` por Java e Firefox; versão mínima de TLS do proxy.
- Healthcheck interno do Keycloak e encerramento e limpeza do ambiente.

### 13.12 Limitações

- Os certificados temporários **expiram em 15/11/2026** (a CA, em 17/11/2026); depois disso, TLS, truststore e login deixam de funcionar e o ambiente precisa ser recriado.
- O client e as duas contas existem **apenas** no Keycloak descartável, em `tmpfs`; o realm versionado continua sem usuários e com o client desabilitado.
- O logout do BFF é **local**: invalida a sessão no servidor e não consulta o Keycloak (ver [contrato](contratos/bff-profissional-http.md)); a sessão no provedor de identidade não é encerrada por ele.
- O proxy ainda **não foi exercitado com o Next.js real**; os resultados valem para a origem sintética.
- O banco da aplicação **ainda não recebeu a migration** (sem `flyway_schema_history` e sem tabelas).
- O fluxo completo cidadão → central **ainda não foi executado**.
- Os cabeçalhos encaminhados pelo proxy (13.10, F15) exigem inspeção da fronteira de confiança antes da integração com o Next.js.
- MFA e login real pelo BFF **ainda não foram comprovados**.
- Imagens sem digest fixado; `restart` desativado, de modo que um reinício do Docker descarta os bancos `tmpfs` (comportamento desejado, mas apaga o client e as contas).
- Este documento não substitui uma auditoria independente.

### 13.13 Pendências e condições de entrada da INT-01.3

**Condições de entrada (verificar antes de iniciar):**

1. Os três containers e as duas redes do identificador `int01-20261110t123210z-46fabe15` seguem ativos (`app-postgres` e `identity-postgres` com saúde `healthy`; `keycloak` em execução, **sem healthcheck configurado**, portanto sem estado de saúde), ou o ambiente é recriado e as etapas B, C e C2 são repetidas. A prontidão do Keycloak é conferida por requisição externa ao discovery (13.7).
2. Os certificados estão dentro da validade (até 15/11/2026 12:32:10 GMT).
3. As portas 13000 (Next.js), 18081 (API), 19443 (proxy) e 18443 (Keycloak) estão livres ou ocupadas somente pelo ambiente; o listener `39037` foi esclarecido.
4. As barreiras da seção 9, na redação revisada (igualdade com o nome exato do banco, em vez do prefixo `int01_`), foram executadas em `env -i` e **repetidas imediatamente antes de iniciar a API e o Flyway** (barreira 6), incluindo os itens ausentes das evidências (13.6); qualquer divergência interrompe a INT-01.3.
5. A fronteira de confiança dos cabeçalhos encaminhados pelo proxy foi inspecionada contra o Next.js e o BFF, com decisão registrada sobre removê-los ou ignorá-los.

**Verificações objetivas da INT-01.3:**

- Flyway executado **somente** no banco descartável, a partir do estado vazio documentado em 13.6.
- API com validação real do issuer, do JWKS e do truststore temporário.
- Next.js atrás do proxy, com `NODE_EXTRA_CA_CERTS` restrito ao processo.
- Login real pelo BFF: Authorization Code com PKCE, matrícula de TOTP e MFA para `central-46fabe15`, `acr` mínimo, callback e atributos dos cookies.
- **Autenticação efetiva e autorização**: `401` sem sessão ou token, `403` para `semacesso-46fabe15` e acesso permitido para o papel `CENTRAL`.
- **Migrations**: criação do esquema e contagens pós-Flyway.
- **Correlação de UUIDs** ao longo do fluxo cidadão → API → banco → `/profissional`.
- Testes negativos de protocolo OIDC (13.9): obter registro auditável (reexecução ou captura sanitizada) das recusas reportadas na C2, e validar com tokens reais, MFA e autorização; logout local.
- Varredura de segredos **reproduzível e sanitizada** sobre as evidências, com conjunto de arquivos e de valores definido e registrado, **antes de publicar as evidências finais da INT-01.3** (13.10 e 13.15). Não foi executada nesta documentação.
- Encerramento pelo procedimento "Antes de encerrar" da seção 8 e remoção do diretório da execução (chaves e segredos).

### 13.14 Reconciliação com as pendências da INT-01.1

| Pendência ou limitação da INT-01.1 | Situação após a INT-01.2 |
| --- | --- |
| Portas, CA, certificados e truststores temporários | Cumprido (reportado); TLS do Keycloak evidenciado |
| Subir `identity-postgres` e Keycloak; verificar TLS, issuer, JWKS e SANs | Cumprido e evidenciado |
| `KC_HOSTNAME` com porta e leitura da chave pelo usuário do container | Cumprido; issuer correto e chave legível pelo usuário 1000 |
| Importação do realm e `start` (não `start-dev`) | Cumprido; realm importado e servidor iniciado em 24,567 s |
| Prontidão e porta 9000 | Sem listener na 9000; prontidão por discovery externo; sem healthcheck interno |
| Habilitar o client e criar contas sintéticas | Cumprido, sem TOTP; papéis `CENTRAL` e sem papéis |
| Subir `app-postgres` e executar barreiras da seção 9 | Banco subido; identidade por TCP comprovada por sonda JDBC; barreiras completas, API, Flyway e Next.js **adiados** à INT-01.3 |
| `tmpfs` com modo `0700` e `chown` com capacidades reduzidas; ausência de volume anônimo | Containers `healthy` e nenhum volume criado; montagem não inspecionada diretamente |
| Resolução de `*.localhost` e fallback IPv6 para IPv4 | Comprovado no Node; Java e Firefox pendentes |
| Testes funcionais do proxy (timeout, cancelamento, corte no meio do corpo, preservação de método, corpo, path, query, `Host`, `Location`, `Set-Cookie`, recusa de outros destinos) | Cumprido: 40 aprovados e 0 falhas |
| Fluxo completo no navegador, persistência e limpeza | **Pendente** (INT-01.3) |
| Digests das imagens não fixados | Mantido; ID local da imagem do Keycloak registrado |
| Caminhos de bind e permissão da chave | Bind em `~/.cache` funcionou e a chave foi lida pelo usuário 1000 |

### 13.15 Lacunas de evidência e segurança do registro

**Lacunas.**

1. Etapa A: só o manifesto; a saída bruta das validações de certificados e do truststore não foi sanitizada.
2. Banco da aplicação: sem registro da montagem `tmpfs`, dos labels e da porta efetiva da sonda (13.6).
3. Testes negativos de protocolo OIDC: resultados **reportados** pelo executor da C2 (PKCE ausente e `plain`, `redirect_uri` divergente, Implicit Flow, client secret incorreto, Password Grant e Client Credentials), **sem artefato auditável**; não são evidência independente (13.9).
4. S13: as 2 ocorrências da execução 1 foram atribuídas pelo executor à classificação indevida do `RUN_ID` como segredo, causa **não comprovada**; os conjuntos varridos nas duas execuções foram diferentes (26 valores e 9 arquivos; 16 valores e 11 arquivos), sem equivalência de cobertura declarada; o harness da execução 1 não foi preservado, nem a diferença que corrigiu S01. Pendente: varredura reproduzível e sanitizada antes de publicar as evidências finais da INT-01.3 (13.10).
5. Listener `127.0.0.1:39037` posterior à etapa D, sem atribuição (13.4).
6. Algumas consultas ao banco do Keycloak têm saída sem rótulo ou falharam por ambiguidade de coluna e foram repetidas; só se registram os resultados que a saída identifica.

**O que não foi copiado para o Git.** Senhas e segredos (inclusive o segredo do client), tokens OIDC ou administrativos, cookies, chaves privadas e a chave da CA, arquivos de ambiente operacionais, truststore e sua senha, segredos e QR codes de TOTP, nome e credencial do administrador de bootstrap do Keycloak, HAR bruto e qualquer evidência que permita reutilizar uma sessão. Os identificadores citados (IDs de containers, identificadores de cluster, nomes de bancos e de contas sintéticas) não são credenciais.

## 14. Validação funcional da INT-01.3 (etapas A1 a D e consolidação)

> **Escopo e leitura.** A INT-01.3 exercitou, no ambiente descartável da INT-01.2, o fluxo PWA do cidadão → BFF público → API Spring Boot → PostgreSQL → BFF profissional → interface da CENTRAL, com login real, TOTP/MFA e autorização por papel. **O protótipo foi validado somente em ambiente descartável, com dados sintéticos, sem integração institucional (SAMU, SUS ou outra) e sem validação clínica.** Nada aqui indica adequação à LGPD, a produção ou a uso em atendimento real.
>
> **Base documental.** Esta seção foi redigida na INT-01.3-E a partir de resultados sanitizados do diretório da execução (fora do Git) e do estado observável do repositório e do ambiente. As etapas A1 a D **não foram reexecutadas**; o POST de registro **não** foi repetido; nenhum container, migration, API, Next.js, proxy, Keycloak ou dado foi alterado. A única execução nova é o teste de regressão do proxy ([14.12](#1412-correção-do-proxy-e-teste-de-regressão)) e a varredura de segredos ([14.15](#1415-varredura-final-de-segredos)), que leu em memória, sem registrar valores, os arquivos sintéticos desta execução.
>
> **Situação da evidência** (acrescenta uma classe às da seção 13). *Observado*: há saída ou resultado sanitizado consultado, ou a verificação foi executada na consolidação. *Documentado*: afirmado por arquivo versionado, configuração ou script, sem saída da execução correspondente. *Reportado*: relato de executor ou de auditor, sem artefato auditável consultado; não é evidência independente, mas também não equivale a "não realizado".

### 14.1 Resultado em síntese

| Objetivo | Resultado | Situação |
| --- | --- | --- |
| Fluxo completo com um único registro sintético | O mesmo UUID aparece na PWA (HTTP 201), no PostgreSQL e na CENTRAL (BFF, API e interface) | Observado |
| Banco | `ocorrencias`: 0 → 1; marcador sintético em 1 linha; sem duplicação observada nesse único envio | Observado |
| Migration | Flyway V1 aplicada uma vez, em banco vazio, e Hibernate com `ddl-auto: validate` iniciando sem erro | Observado (Flyway); Documentado e Observado indiretamente (Hibernate) |
| Autenticação e autorização | Sem sessão `401`; sem papel `403`; `CENTRAL` `200` | Observado |
| Login real | Authorization Code com PKCE, TOTP/MFA, `acr` 2 | Observado |
| Renovação de sessão | Indício no Keycloak; **não demonstrada de forma independente** ([14.9](#149-sessão-renovação-e-logout)) | Parcial |
| Proxy | Defeito de validação do request-target corrigido (arquivo ainda não commitado) e coberto por teste novo, também ainda não commitado ([14.12](#1412-correção-do-proxy-e-teste-de-regressão)) | Observado |
| Varredura de segredos | Arquivos de texto candidatos sem ocorrências; 1 de 7 capturas bloqueada ([14.15](#1415-varredura-final-de-segredos)) | Observado |
| Encerramento do laboratório | **Não realizado** ([14.16](#1416-pendências-para-o-encerramento-seguro-do-laboratório)) | — |

### 14.2 Identificação, ambiente e versões

| Item | Valor | Situação |
| --- | --- | --- |
| Execução | `int01-20261110t123210z-46fabe15` (a da [seção 13](#13-validação-operacional-da-int-012-etapas-a-a-d)) | Observado |
| Branch e HEAD | `feat/int-01-3-integracao-funcional` e `a3328ab`. **Estado Git por etapa:** após a etapa B-FIX (registro histórico), a árvore de trabalho tinha **uma** alteração não commitada, em `infra/int01/proxy-https.mjs`. Após a etapa E (estado atual), há **três** arquivos da INT-01.3 ainda **não commitados**: `infra/int01/proxy-https.mjs` (modificado), `infra/int01/proxy-https.test.mjs` (**novo, não rastreado pelo Git**) e este documento (modificado). Nenhum commit da INT-01.3 foi criado | Observado |
| `sha256` do proxy | `6900e04a…a98e` (corrigido). O `3b535495…f3fe` citado na seção 13.4 é o do `HEAD` e **não** é mais o do arquivo local | Observado |
| Linha do tempo (UTC, 10/11/2026) | Barreiras e API: 18:23; login, autorização e sessão (C): 20:35 a 20:43; fluxo funcional (D): 22:47 a 22:52 | Observado |
| Java | 25.0.4.1 (Red Hat), `java-25-openjdk` | Observado |
| API | Spring Boot 4.1.1, Tomcat 11.0.24, Hibernate ORM 7.4.5.Final | Observado (log de inicialização) |
| Maven | 3.10.0, obtido pelo Maven Wrapper (`~/.m2/wrapper/dists/`) | Observado |
| Frontend | Next.js 16.4.5 (Turbopack) e React 19.3.1 (`frontend/package.json`) | Observado |
| Navegador | Firefox 159.0.1 em modo *headless*, perfis temporários, Marionette. A versão é a do binário instalado, conferida na consolidação; não consta nas evidências da execução | Observado (binário) |
| Node.js | v22.23.1 | Observado |
| PostgreSQL e Keycloak | `postgres:17.11` e `keycloak:26.8.1` (13.1) | Observado |
| Hostnames e portas | `painel-46fabe15.int01.localhost:19443` (proxy), `identidade-46fabe15.int01.localhost:18443` (Keycloak), Next.js `127.0.0.1:13000`, API `127.0.0.1:18081`, banco `127.0.0.1:40349` | Observado |

**Construção e inicialização.** A API foi construída com o **Maven Wrapper** a partir de uma cópia do código-fonte no diretório da execução (80 arquivos-fonte, `spring-boot:repackage`, `BUILD SUCCESS`, em 4,059 s). A fase de testes foi **ignorada** nesse build ("Tests are skipped" no log): a suíte do backend **não** foi executada na INT-01.3. A API foi iniciada por **`java -jar`** com um arquivo de argumentos JVM **temporário** (truststore PKCS12 temporário apenas para esse processo), em ambiente limpo (`env -i`), diretório de trabalho vazio, variáveis `DB_*`, `OIDC_*` e `SERVER_*` e as barreiras da [seção 9](#9-barreiras-antes-de-iniciar-a-api-e-o-flyway) repetidas imediatamente antes. O arquivo de argumentos e o arquivo de ambiente da API contêm configuração sensível e **não** são publicáveis.

**Reconciliação com a seção 9 (inicialização pelo Maven Wrapper).** A [seção 9](#9-barreiras-antes-de-iniciar-a-api-e-o-flyway) (barreiras 5 e 7) e o `AGENTS-projeto.md` ("Executar o backend pelo Maven Wrapper") exigem que a API seja **iniciada** pelo Maven Wrapper. Na INT-01.3 o Wrapper foi usado somente na **construção** do JAR; a **execução** foi feita por `java -jar`. Portanto, a exigência literal de inicialização pelo Wrapper **não foi cumprida**, e o atendimento aos critérios da seção 9 é **parcial** nesse ponto. Foram cumpridas as demais barreiras: ambiente limpo (`env -i`), sem `--spring.*`/`-Dspring.*` nem arquivos de configuração externos, diretório de trabalho vazio e repetição das barreiras imediatamente antes (14.4). O que as evidências sustentam (*Observado*, no lançador, no arquivo de argumentos JVM, sem seus valores, e na prova de TLS) é o **mecanismo**: o `java -jar` permitiu passar à JVM, por arquivo de argumentos temporário, as propriedades `javax.net.ssl.trustStore*` apontando para o truststore descartável, restritas ao processo da API (a JVM obteve `200` do discovery e do JWKS por TLS). **Não há registro nas evidências consultadas de uma justificativa formal** para escolher `java -jar` em vez do Wrapper, **nem de aprovação prévia de exceção** à seção 9: a necessidade técnica do `java -jar` não foi demonstrada, e o registro não afirma que o Wrapper seria incapaz de repassar essas propriedades. Esta limitação é **Documentada** e não altera o procedimento histórico, que não foi repetido nem reiniciado. O Next.js foi construído (`next build`) a partir de cópia do `HEAD` `a3328ab` e iniciado com `next start` em `127.0.0.1:13000`, com `NODE_EXTRA_CA_CERTS` restrito ao seu processo.

### 14.3 Arquitetura efetivamente exercitada

```text
Firefox (perfil temporário, CA descartável confiada só nele)
   │ HTTPS  painel-46fabe15.int01.localhost:19443
   ▼
proxy-https.mjs ── HTTP 127.0.0.1:13000 ──► Next.js (PWA, BFF público, BFF profissional)
                                                 │  HTTP 127.0.0.1:18081 (BFF profissional: Bearer)
                                                 ▼
                                          API Spring Boot ── JDBC 127.0.0.1:40349 ──► PostgreSQL 17.11 (tmpfs)

Next.js (OIDC) ── HTTPS ──► Keycloak 26.8.1 :18443 ◄── HTTPS (issuer e JWKS) ── API (truststore temporário da JVM)
```

Fluxo exercitado: `POST /api/v1/ocorrencias` pela PWA (BFF público) → API → PostgreSQL; consulta da CENTRAL por `GET /api/profissional/ocorrencias` (BFF profissional, com sessão no servidor) → `GET /api/v1/ocorrencias` na API (Bearer) → interface `/profissional`. Todos os serviços do host escutam em `127.0.0.1`. **Não** foi exercitada nenhuma integração externa (SAMU, SUS, MV ou outra).

### 14.4 Identidade e isolamento do banco

Antes de iniciar a API, o procedimento da [seção 9](#9-barreiras-antes-de-iniciar-a-api-e-o-flyway) foi executado por *script* em duas passagens (ensaio e imediatamente antes do início), com a mesma lista de verificações, **todas aprovadas** (saída final `BARREIRAS=APROVADAS`):

| Verificação | Resultado observado |
| --- | --- |
| Git | `HEAD` `a3328ab`, branch esperada, árvore sem arquivos modificados no instante das barreiras |
| Ambiente limpo | Sem `SPRING_*`, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS` nem `MAVEN_OPTS` |
| Container | ID completo, nome, `compose ps`, rótulos de projeto, serviço (`app-postgres`) e `config_files` conferidos; um único container com esse projeto e serviço |
| Armazenamento | Somente `tmpfs` em `/var/lib/postgresql/data`; `stat -f` do diretório de dados igual a `tmpfs`; 0 volumes do projeto; lista global de volumes idêntica à anterior |
| Publicação | `5432/tcp` em `127.0.0.1:40349`, igual a `docker compose port`; porta diferente de 5432, 5433 e 55000; `5432` continua do `sfimoveis` |
| Nome e usuário | Banco `prehosp_int01_app_46fabe15` e usuário `u_app_46fabe15` iguais (igualdade de texto) ao ambiente, ao `POSTGRES_DB`/`POSTGRES_USER` do container e ao obtido por TCP |
| Cluster | `system_identifier` `7706533175604465703` igual por TCP e no container, e igual ao registrado na INT-01.2 |
| Estado inicial | `flyway_schema_history` ausente, 0 relações de usuário, 0 tabelas em `public`, sessão de sonda somente leitura |
| Demais recursos | Seis containers e as redes idênticos aos da linha de base; nenhum processo de API, Next.js ou proxy anterior |

Isso fecha as lacunas de `tmpfs`, rótulos, `.Mounts` e `stat -f` registradas em [13.6](#136-postgresql-descartáveis-etapa-b) para o banco da aplicação. A identidade comprovada vale para o instante das barreiras; nas etapas C e D, a identidade foi reconferida a cada consulta ao banco (banco, `system_identifier` e sessão somente leitura nas três saídas da etapa D). O banco da identidade não foi reinspecionado nesta consolidação.

### 14.5 Flyway V1 e Hibernate validate

| Verificação | Resultado | Situação |
| --- | --- | --- |
| Flyway na inicialização | Tabela de histórico inexistente; 1 migration validada; esquema vazio migrado para a versão 1 (`create ocorrencias`); "Successfully applied 1 migration… now at version v1" | Observado (log sanitizado) |
| Estado pós-API (sonda somente leitura) | 1 migration (`V1__create_ocorrencias.sql`, sucesso); tabelas `flyway_schema_history` e `ocorrencias`; 10 *constraints* em `ocorrencias` (chave primária e 9 `CHECK`: status, descrição, telefone, endereço, latitude, longitude, coordenadas em par, localização obrigatória e data de registro finita); 0 linhas | Observado |
| Hibernate `ddl-auto: validate` | Configuração versionada em `application.yaml`; Hibernate ORM 7.4.5.Final inicializou e a API concluiu a subida ("Started … in 4.931 seconds") **sem erro de validação do esquema**. O log não contém uma linha explícita de validação, e **não** se induziu divergência de esquema para provar a recusa | Documentado e Observado indiretamente |
| Escopo | O Flyway rodou **somente** no banco descartável, a partir do estado vazio | Observado |

### 14.6 Next.js e proxy HTTPS

- **Next.js atrás do proxy.** A matriz de cabeçalhos adulterados (etapa B) foi executada por HTTPS pelo proxy e diretamente no Next.js, sem login real. CSRF/origem ausente, `http` ou externa: `403` `CSRF_INVALIDO`. Origem correta: `303` ao Keycloak com `redirect_uri` igual à origem pública configurada, `response_type=code`, `scope=openid`, `acr_values=2` e `code_challenge_method=S256`. `Host` externo, `X-Forwarded-Host`, `X-Forwarded-Proto: http`, `X-Forwarded-For`, `Forwarded`, `X-Forwarded-Port`, `X-Real-IP` e `X-Forwarded-Prefix` **não** alteraram a `redirect_uri`. O cookie de transação (`__Host-aph-transacao`) saiu com `Max-Age=300; Path=/; HttpOnly; Secure; SameSite=Lax`. Isso atende à condição de entrada 5 de [13.13](#1313-pendências-e-condições-de-entrada-da-int-013) para o fluxo de login; **não** examina os demais usos dos cabeçalhos pelo Next.js. Os atributos dos cookies de **sessão** não constam nas evidências sanitizadas consultadas. Situação: Observado.
- **Proxy.** Correção do request-target e teste de regressão em [14.12](#1412-correção-do-proxy-e-teste-de-regressão).
- **Logs.** Desde a linha de base da etapa D, os logs da API, do Next.js e do proxy **não** ganharam linhas (deslocamentos registrados no início e arquivos novos vazios ao final). Observado.

### 14.7 Login real, TOTP e MFA

| Verificação | Resultado | Situação |
| --- | --- | --- |
| Authorization Code com PKCE pelo BFF | Login válido: `303` ao Keycloak; `code` trocado uma vez (`200`); reaproveitamento (`code_replay`) `400` `invalid_grant` | Observado |
| TOTP/MFA | Segredos TOTP sintéticos das duas contas existem somente no diretório da execução. Na interface, o Firefox exibiu a tela de código de uso único e concluiu o login da `CENTRAL` (captura de MFA e lista da CENTRAL, [14.15](#1415-varredura-final-de-segredos)) | Observado |
| Claims dos tokens reais (as duas contas) | `iss` igual ao issuer, `aud` `pre-hospitalar-api`, `azp` `pre-hospitalar-bff`, `acr` `2`, tempo de vida de 300 s; papel `CENTRAL` somente na conta `central-46fabe15`. `nonce` presente no ID token e ausente no access token; `amr` ausente nos dois | Observado |
| Como foram exercitados | A interface, pelo Firefox; as sondas de login por BFF e Bearer, por cliente HTTP, **não** por navegador | Observado |

### 14.8 Autorização

| Caso | Resultado | Situação |
| --- | --- | --- |
| BFF sem sessão (`/api/profissional/ocorrencias` e `/sessao`) | `401` `SESSAO_AUSENTE` | Observado |
| Cookie de sessão forjado | `401` em `/sessao`, `/ocorrencias` e logout | Observado |
| Bearer real sem sessão no BFF; Bearer inválido sem sessão no BFF | `401` | Observado |
| API direta sem token | `401` | Observado |
| Conta sem papel (`semacesso-46fabe15`) com sessão no BFF; API sem papel | `403` `ACESSO_NEGADO` | Observado |
| Conta `CENTRAL` | `200`: lista vazia (`totalElementos` 0) antes do registro; 1 item após; detalhe da API por Bearer `200` | Observado |
| UUID inexistente; identificador inválido | `404` `OCORRENCIA_NAO_ENCONTRADA`; `400` `PARAMETRO_INVALIDO` | Observado |

### 14.9 Sessão: renovação e logout

**Renovação (reconciliação 1).** O `HTTP 200` obtido em t = 345 s (consulta posterior à expiração do access token original, de 300 s) **isoladamente não comprova renovação**: ele só é conclusivo se o BFF tiver renovado o token e nenhum log do BFF ou da API registra o *refresh*. A evidência de atualização da sessão é outra e tem limites:

- A consulta em t = 281 s (janela de renovação, a partir de 270 s do TTL de 300 s) retornou `200`.
- A verificação automática da etapa (`lastAccess` mudou?) registrou **FALHA** porque comparava somente a primeira das 7 sessões do Keycloak (defeito do *script*, conforme a reavaliação registrada).
- A reavaliação identificou, entre as 7 sessões, a sessão do usuário (início 20:37:21Z) com `lastAccess` = **20:42:02Z**, o instante da consulta de t = 281 s.
- **Limitações:** o `lastAccess` do Keycloak também é atualizado por outra atividade na mesma sessão e não identifica, por si, a concessão `refresh_token`; a correlação é temporal (mesmo segundo), de uma única execução; a reavaliação consta como entrada do registro sanitizado, sem exportação da resposta administrativa do Keycloak; não consta evento de renovação nem log do BFF. Conclusão: **os indícios são coerentes com a renovação, que não foi demonstrada de forma independente.**

**Logout.** O logout local do BFF retornou `204` e, depois dele, `/ocorrencias` e `/sessao` retornaram `401`; o logout só com origem e token válidos (sem origem, origem divergente, sem token e token errado: `403`, sessão mantida). A sessão SSO do Keycloak **permaneceu** (7 sessões antes e depois), e a reentrada pela interface ocorreu sem pedir credenciais, como previsto em [13.12](#1312-limitações) (o logout é local). As sessões SSO e BFF das contas sintéticas **não** foram encerradas ao final da etapa D.

### 14.10 Fluxo do registro: PWA, PostgreSQL e CENTRAL

O registro usou o marcador sintético `INT01D-46FABE15-AE683130`, descrição e endereço fictícios, telefone `+5500000000000` e sem geolocalização. Foi executado **um** POST, pela interface da PWA.

| Ponto | UUID | Status | `registradaEm` (UTC) | Situação |
| --- | --- | --- | --- | --- |
| PWA (`POST /api/v1/ocorrencias`, HTTP 201; também exibido na confirmação) | `6ad62e84-4880-47ac-a49b-86a10401864a` | `RECEBIDA` | 2026-11-10T22:49:25.072882Z | Observado |
| PostgreSQL (sonda JDBC somente leitura, por marcador) | `6ad62e84-4880-47ac-a49b-86a10401864a` | `RECEBIDA` | 2026-11-10T22:49:25.072882Z | Observado |
| CENTRAL: BFF `GET /api/profissional/ocorrencias` (`200`) | `6ad62e84-4880-47ac-a49b-86a10401864a` | `RECEBIDA` | 2026-11-10T22:49:25.072882Z | Observado |
| CENTRAL: API `GET /api/v1/ocorrencias/{id}` (`200`, Bearer) | `6ad62e84-4880-47ac-a49b-86a10401864a` | `RECEBIDA` | 2026-11-10T22:49:25.072882Z | Observado |
| CENTRAL: interface `/profissional` (Firefox, MFA) | `6ad62e84-4880-47ac-a49b-86a10401864a` | `RECEBIDA` | 10/11/2026, 22:49:25 UTC | Observado |

**Contagem.** `ocorrencias_total` foi **0** antes do envio e **1** depois e ao final (três consultas, a primeira às 22:48:39Z); o marcador aparece em **1** linha e `duplicados_por_descricao` é 0. O banco, o `system_identifier` e `flyway_migrations` (1, com sucesso) foram os mesmos nas três consultas.

**Alcance do resultado (reconciliação 5).** Esses números descrevem **um único envio**. Não foram testados reenvio, repetição do POST, concorrência, falha parcial nem *retry*; portanto **nada se afirma** sobre idempotência nem sobre processamento exatamente uma vez.

**Procedimento JDBC da etapa D (reconciliação 4), sanitizado.** A conferência no banco foi feita por uma sonda JDBC independente da API: (1) conexão **TCP** ao endereço publicado do banco da aplicação, `127.0.0.1:40349`, com o usuário sintético da aplicação (a senha não é registrada); (2) sessão **somente leitura**, o que as três saídas confirmam (`transaction_read_only=on`); (3) consultas **parametrizadas**, sem escrita: banco corrente, `system_identifier`, contagem de migrations e de sucessos, total de `ocorrencias`, e a(s) linha(s) cujo texto contém o marcador sintético, informado como parâmetro; (4) comparação, por **igualdade de texto**, do UUID lido no banco com o UUID devolvido pela PWA, pelo BFF e pela API. O código-fonte da sonda da etapa D **não foi preservado** no diretório da execução: o item (3) "parametrizadas" é **Reportado**, e os demais itens decorrem das saídas, **Observado**. Nas saídas, os caracteres acentuados do endereço aparecem como `?` por causa da codificação do `stdout` da sonda; por isso a correspondência do endereço foi feita pelo marcador ASCII, e o texto íntegro consta no detalhe da API.

**Coleta da interface na D4 (reconciliação 3).** O resultado da D4 registra o erro `WebDriver:ExecuteScript: javascript error SyntaxError: await is only valid in async functions, async generators and modules`. Falhou um *script* executado no navegador que usava `await`; pelos campos ausentes, a coleta afetada foi a das **respostas obtidas por `fetch` dentro da página** (**inferência**: o *script* da D4 não foi preservado, e o registro não nomeia a coleta). O mesmo arquivo contém coletas que foram concluídas (texto da página sem sessão, URL final, texto da lista, UUID, status e horário exibidos, e `perf_status`: `200` para `/api/profissional/auth/sessao` e `/api/profissional/ocorrencias`). O resultado se sustenta em evidências **independentes** dessa coleta: a consulta ao BFF por cliente HTTP (`200`, 1 item, mesmo UUID), o detalhe da API por Bearer (`200`), as três saídas JDBC, a captura da lista da CENTRAL e os logs sem novas linhas.

### 14.11 Testes negativos e limitações

**Testes negativos observados na INT-01.3 (etapa C).** O registro sanitizado da etapa C (60 entradas: 2 de claims, 7 de autorização, 44 de segurança do BFF e do OIDC e 7 de sessão) contém, entre outros: CSRF e origem (`403`, 6 variantes); transação ausente, forjada ou reaproveitada (`400`); `state` incorreto ou duplicado e `code` ausente (`400`); `redirect_uri` com host, esquema, caminho, query ou porta diferentes (`400`); PKCE com *verifier* incorreto ou ausente e *code* reaproveitado (`400` `invalid_grant`); autorização sem `code_challenge` e com PKCE `plain` (`invalid_request`); segredo do client incorreto (`401`); *password*, *client credentials* e *implicit* (`unauthorized_client`); erro do provedor no *callback* (`401` `AUTENTICACAO_REJEITADA`). Isso fornece **registro auditável** (no diretório da execução, fora do Git) para os testes que a seção 13.9 só **reportava**; a lacuna de artefato daquela seção fica reduzida a este registro não versionado. As duas entradas **FALHA** do registro (segredo incorreto e renovação) são defeitos de expectativa ou de verificação do *script*, ambas reavaliadas no próprio registro (o Keycloak devolveu `unauthorized_client`, e não o `invalid_client` presumido; renovação: [14.9](#149-sessão-renovação-e-logout)).

**Limitações.**

- Ambiente descartável, dados sintéticos, um único registro; sem integração institucional e sem validação clínica.
- Sondas HTTP de login (BFF e Bearer) por cliente HTTP, não por navegador; a interface foi exercitada pelo Firefox.
- Paginação com mais de uma página (21 registros) **não** foi executada.
- Embora o ID token traga `nonce`, os testes negativos registrados **não** cobrem `nonce` ausente ou divergente; `amr` ausente nos tokens.
- A suíte de testes do backend e do frontend **não** foi executada na INT-01.3 (build da API sem testes).
- Renovação de sessão sem demonstração independente ([14.9](#149-sessão-renovação-e-logout)).
- TLS mínimo do proxy, Java e Firefox com `*.localhost` (IPv6 → IPv4) e demais itens de [13.11](#1311-testes-não-realizados) que não aparecem aqui **permanecem não verificados**.
- Sem imagens por digest; certificados expiram em 15/11/2026 (13.12).

### 14.12 Correção do proxy e teste de regressão

**Defeito.** Na versão do `HEAD`, o proxy encaminhava `entrada.url` à origem **sem validar o formato do alvo da requisição**. O destino TCP continuou fixo (13.10, S10), mas alvos absolutos (`http://…`, `https://…`, esquemas arbitrários), iniciados por `//`, com barra invertida no caminho ou em forma de asterisco chegavam à origem como *path*. No harness operacional de 48 cenários, antes da correção, **23 falharam e 25 passaram**; após a correção, **48 passaram** (arquivos da etapa de correção, fora do Git).

**Correção (não commitada).** `alvoLocalValido` em `infra/int01/proxy-https.mjs`: aceita somente alvo iniciado por `/` e sem `//` no início, e sem `\` no caminho (antes da query); do contrário responde `400` com corpo fixo (que não reflete o alvo), consome o corpo recebido (`entrada.resume()`) e **não** encaminha à origem.

**Teste (novo, ainda não commitado).** `infra/int01/proxy-https.test.mjs` (arquivo não rastreado pelo Git), com `node:test` e bibliotecas nativas do Node 22, sem dependências novas. Ele inicia uma instância **própria** do proxy em `127.0.0.1`, com porta livre sorteada, uma origem HTTP sintética em processo, e um certificado de servidor autoassinado gerado por `openssl` em diretório temporário com `mkdtemp`, removido ao final; **não** usa o diretório da execução, as portas da demonstração, containers, banco ou Keycloak, e encerra apenas o processo e os arquivos que criou. Execução: `node --test infra/int01/proxy-https.test.mjs` (requer `openssl` no `PATH`).

| Grupo | Cobertura |
| --- | --- |
| Rejeição (16 alvos + 1) | `http://` e `https://` absolutos, `HTTP://` e `ftp://`, `//host`, `//`, `///host`, `//host?x=1`, barras invertidas em várias posições, `*`, `OPTIONS *`, `POST` com alvo absoluto: `400`, corpo "Requisição inválida", sem o alvo no corpo e **zero** requisições na origem. Um alvo sem barra inicial (`evil.example/x`) já é recusado pelo *parser* do Node, com `400` sem corpo, e também não chega à origem |
| Mesma conexão | `POST` com alvo absoluto e corpo, seguido de `GET /valida` na mesma conexão TLS: respostas `400` e `200`, e somente `/valida` chega à origem |
| Preservação (10 alvos) | `/`, `/profissional`, `/a//b`, `/a/b/`, `%2F` e `%5C` codificados, `//` apenas na query, parâmetros repetidos e `%20`, `?` vazio: encaminhados sem alteração |
| Demais | Método e corpo de `POST` legítimo; cookie do cliente à origem; dois `Set-Cookie` da origem; redirecionamento `308` com `Location` preservados e não seguidos; proxy sem saída em `stdout`/`stderr` |

**Resultado.** Com o proxy corrigido: 32 testes, 32 aprovados, 0 falhas. **Detecção do comportamento anterior:** a execução do mesmo teste contra uma **cópia** do proxy do `HEAD` (em diretório temporário fora do repositório, sem reverter o arquivo versionado) resultou em 32 testes, 15 aprovados e **17 reprovados** (todos os alvos rejeitados e o teste da mesma conexão). Os 15 aprovados são os de preservação, os de `POST` legítimo, cookies e redirecionamento, o de saída vazia e o do alvo sem barra, que o *parser* do Node já recusava. **Limite:** o teste verifica o comportamento (corpo consumido e requisição seguinte atendida), **não** o mecanismo: com `entrada.resume()` removido de uma cópia, os 32 testes continuaram aprovados, porque o próprio servidor HTTP do Node descarta o corpo ao concluir a resposta. O teste **não** cobre tempo limite, cancelamento, TLS (versão mínima, hostname) nem `CONNECT`; esses cenários seguem no harness operacional, que **não** foi incorporado.

### 14.13 Reconciliação com as pendências da seção 13.13

| Pendência ou condição de entrada (13.13) | Situação após a INT-01.3 |
| --- | --- |
| Condições 1 a 3 (containers, validade dos certificados, portas) | Containers e redes ativos; certificados dentro da validade (até 15/11/2026); portas 13000, 18081, 19443 e 18443 em uso apenas pelo ambiente. O listener `127.0.0.1:39037` (13.4, 13.15) **não** foi reexaminado |
| Condição 4 (barreiras da seção 9, em `env -i`, repetidas) | Barreiras de identidade, ambiente limpo e repetição: cumpridas e observadas ([14.4](#144-identidade-e-isolamento-do-banco)). **Parcial** quanto à inicialização pelo Maven Wrapper (barreiras 5 e 7): a API foi iniciada por `java -jar`, e a exigência literal não foi cumprida ([14.2](#142-identificação-ambiente-e-versões)) |
| Condição 5 (fronteira dos cabeçalhos do proxy) | Observada para o login ([14.6](#146-nextjs-e-proxy-https)); alcance limitado |
| Flyway somente no banco descartável | Observado ([14.5](#145-flyway-v1-e-hibernate-validate)) |
| API com issuer, JWKS e truststore temporário reais | Observado: a JVM, com as propriedades de truststore, obteve `200` do discovery e do JWKS por TLS, e a API aceitou tokens reais (`200`) e recusou os demais (`401`/`403`) |
| Next.js atrás do proxy, `NODE_EXTRA_CA_CERTS` restrito | Observado ([14.6](#146-nextjs-e-proxy-https)); a restrição ao processo consta no lançador (Documentado) |
| Login real, TOTP/MFA, `acr`, callback, cookies | Observado ([14.7](#147-login-real-totp-e-mfa)); atributos dos cookies de sessão não documentados |
| `401`, `403` e `CENTRAL` | Observado ([14.8](#148-autorização)) |
| Migrations e contagens | Observado ([14.5](#145-flyway-v1-e-hibernate-validate) e [14.10](#1410-fluxo-do-registro-pwa-postgresql-e-central)) |
| Correlação de UUIDs | Observada ([14.10](#1410-fluxo-do-registro-pwa-postgresql-e-central)) |
| Testes negativos OIDC e logout local | Observados em registro sanitizado fora do Git ([14.11](#1411-testes-negativos-e-limitações), [14.9](#149-sessão-renovação-e-logout)) |
| Varredura de segredos reproduzível | Executada ([14.15](#1415-varredura-final-de-segredos)); o *script* **não** está versionado |
| Encerramento e remoção do diretório da execução | **Pendente** ([14.16](#1416-pendências-para-o-encerramento-seguro-do-laboratório)) |

### 14.14 Auditorias Codex R1 e R2 e reconciliações

As auditorias independentes **INT-01.3-R1** e **INT-01.3-R2** (Codex) concluíram **APROVADO COM AJUSTES**, **sem achados P0 ou P1**. Os relatórios **não** estão no repositório nem no diretório da execução e **não** foram consultados na consolidação: o resultado e os ajustes abaixo vêm do pedido da INT-01.3-E e são **Reportados**.

| # | Ajuste | Tratamento | Onde |
| --- | --- | --- | --- |
| 1 | `200` em t = 345 s não prova renovação | Registrada a evidência de `lastAccess` no Keycloak e sua limitação | [14.9](#149-sessão-renovação-e-logout) |
| 2 | Registrar construção e início da API | Maven Wrapper, `java -jar` e argumentos JVM temporários; testes ignorados no build | [14.2](#142-identificação-ambiente-e-versões) |
| 3 | `SyntaxError` na D4 | Coleta afetada (inferida), causa e evidências independentes | [14.10](#1410-fluxo-do-registro-pwa-postgresql-e-central) |
| 4 | Procedimento JDBC da D | Descrito de forma sanitizada, com a parte reportada identificada | [14.10](#1410-fluxo-do-registro-pwa-postgresql-e-central) |
| 5 | Sem afirmar idempotência ou exatamente uma vez | Alcance do resultado delimitado a um único envio | [14.10](#1410-fluxo-do-registro-pwa-postgresql-e-central) |
| 6 | Distinguir observado, documentado e reportado | Coluna "Situação" e definições no início da seção | início desta seção |
| — | Teste de regressão do proxy e varredura de segredos | Entregues na INT-01.3-E | [14.12](#1412-correção-do-proxy-e-teste-de-regressão), [14.15](#1415-varredura-final-de-segredos) |

### 14.15 Varredura final de segredos

**Candidatos à publicação (lista explícita).** A varredura **não** foi executada contra o diretório da execução, cujos arquivos operacionais não são publicáveis.

| Arquivo candidato | `sha256` | Situação |
| --- | --- | --- |
| `infra/int01/proxy-https.mjs` (corrigido, não commitado) | `6900e04af4ba4bc173e55c8313ad68fe9d9ca8ca7ee5afed7345093fd4d0a98e` | Publicável |
| `infra/int01/proxy-https.test.mjs` | `a246288ef04b14385dffd3c8c617b14c47e75894a359d8473abbcf36d4ac898d` | Publicável |
| `docs/validacao-integrada-int-01.md` | não se registra o próprio `sha256` neste arquivo (circular); consta no relatório da entrega | Publicável |
| `d2-01-pwa-formulario-vazio.png` | `72f7c29e138c22f0b9a4ffeb3d1c2b765a91ec3345b0057e4f5283eb1d6c5d95` | Candidata, **não adicionada ao Git** (aguarda aprovação) |
| `d2-02-pwa-formulario-preenchido.png` | `fa4938cc23accb051be2778a61ae4b401061c9e71846d92c14a0f1918404e096` | Candidata, não adicionada |
| `d2-03-pwa-confirmacao.png` | `a16b577ecc4a639e5e4816e929e371090d00f67b6101ada3cbefb2a1e694aa87` | Candidata, não adicionada |
| `d4-01-profissional-sem-sessao.png` | `a26c396f39df255844834539adb4919b966582ce4e89da09fd2939aa12154ce7` | Candidata, não adicionada |
| `d4-03-keycloak-mfa.png` | `a0e52cf512f78a36afc0c3318d72ba3411ef07740e662978812df4a21ab1c8ec` | Candidata, não adicionada (mostra o nome da conta sintética; campo de código vazio) |
| `d4-04-profissional-lista-central.png` | `477a240228a4ad09f9515ccfc492f5211248b042e6e090e36408061e34112dd2` | Candidata, não adicionada |
| `d4-02-keycloak-credenciais.png` | `9516e2b301c8d26272da9665dfcd1ec035904dc7fc0d789391f9941b0a013011` | **BLOQUEADA**: formulário com o campo de senha preenchido (o comprimento da senha fica visível) e a conta sintética |

**Método.** *Script* de apoio em Python (`-I`), **fora do Git** (`sha256` `917c9a2b388b27278824b71a0944d3512cd600c88bb63535f3045c8552743e50`), sem dependências, com *core dump* desativado, que imprime somente categoria, arquivo, contagem e veredito:

- **Padrões** (arquivos de texto): JWT, chave privada PEM, `Bearer` longo, cabeçalho de cookie com valor longo, `access_token`/`refresh_token`/`id_token`/`client_secret`/`code_verifier` com valor, atribuição de senha, credencial em URL, URI de matrícula TOTP (esquema `otpauth`), sequência *base32* longa (segredo TOTP) e *hex* longo (**informativo**: *hashes* e identificadores).
- **Segredos sintéticos conhecidos:** **18 valores** lidos em memória, sem cópia nem registro, **somente** dos arquivos sintéticos desta execução (chaves de variáveis cujo nome contém `PASS`, `SECRET`, `TOKEN`, `KEY` ou `SENHA` nos dois arquivos de ambiente sintéticos; segredos TOTP das duas contas; senha do truststore; corpo das chaves privadas da CA, do Keycloak e do painel). Cada valor foi procurado em quatro formas (original, codificada em URL, *base64* e *base64url*). Não se gravam *hashes* de senhas nem de segredos; a comparação é direta e em memória. O código OTP de 6 dígitos **não** foi pesquisado, por ser ambíguo. Valores com menos de 8 caracteres seriam ignorados (nenhum).
- **Controle positivo:** antes da varredura, cada categoria e a busca de valores conhecidos foram verificadas com amostras fictícias em memória (resultado **OK**).
- **Capturas:** inspeção visual das 7 imagens, verificação da ausência de metadados textuais PNG (`tEXt`, `iTXt`, `zTXt`, `eXIf`, `tIME`) e busca dos valores e padrões nos bytes. A busca em bytes de PNG comprimido tem valor limitado; a conclusão das capturas se baseia na **inspeção visual**.

**Resultado.**

| Arquivo | Categorias com ocorrência bloqueante | *Hex* longo (informativo) | Veredito |
| --- | --- | --- | --- |
| `infra/int01/proxy-https.mjs` | 0 | 0 | LIMPO |
| `infra/int01/proxy-https.test.mjs` | 0 | 0 | LIMPO |
| `docs/validacao-integrada-int-01.md` | 0 | *hashes* e identificadores de containers, cluster e *commit* | LIMPO |
| 7 capturas | sem metadados textuais e sem valores nos bytes; inspeção visual: 6 sem credenciais, 1 (`d4-02`) com campo de senha preenchido | — | 6 candidatas, 1 **BLOQUEADA** |

**Falsos positivos (registrados para evitar o problema da S13, 13.10).** A primeira passagem acusou 2 ocorrências de "segredo sintético conhecido" neste documento. A causa foi o critério de seleção de variáveis: o nome `INT01_KEYCLOAK_HOSTNAME` casa com `KEY`, e o valor (o hostname do Keycloak, que já constava neste documento e não é segredo) foi tratado como segredo. O critério foi corrigido (`KEY` não seguido de `CLOAK`), o número de valores pesquisados passou a 18, e a varredura foi repetida com o controle positivo. Uma segunda ocorrência (`otpauth`, 1 no documento) era a própria descrição do padrão no método acima, e não uma URI de matrícula; a redação foi alterada, e o critério da varredura **não** foi relaxado. Os conjuntos de arquivos e de valores estão descritos acima e a saída contém contagens, sem valores.

**Materiais que permanecem no diretório da execução (não publicáveis):** arquivos de ambiente e de argumentos (`int01.env`, identidade sintética, `api.env`, `jvm.args`), segredos e último código TOTP, CA e chaves privadas, truststore e sua senha, perfis do Firefox (cookies e sessões), registros operacionais e brutos (`evidencias.jsonl`, logs da API, do Next.js e do proxy), arquivos `*.pid`, *scripts* operacionais e os demais artefatos das etapas A1 a D.

**Cobertura e limitações.** Cobertura realizada: 3 arquivos de texto (dois deles de código) e 7 imagens, nos estados descritos. Não cobre: o histórico do Git, outros arquivos do repositório, o diretório da execução, imagens futuras ou versões posteriores destes arquivos (a varredura deve ser repetida se qualquer um mudar). Os padrões são heurísticas e podem não detectar segredos fora do formato esperado; a busca de valores conhecidos só encontra o que está nas fontes sintéticas lidas (ficam de fora tokens de sessão, identificadores de sessão e códigos OTP). Não há OCR: o texto das capturas foi conferido **visualmente**. O *script* de varredura não está versionado; versioná-lo exige aprovação.

### 14.16 Pendências para o encerramento seguro do laboratório

O laboratório **continua ativo**: três containers e duas redes do projeto, a API, o Next.js e o proxy. Nada foi encerrado nem removido.

1. Encerrar o proxy, o Next.js e a API (`SIGTERM`) e confirmar a ausência de listeners nas portas 19443, 13000 e 18081.
2. Encerrar as sessões SSO e BFF das contas sintéticas, ou aceitar que desaparecem com os bancos `tmpfs`.
3. Aplicar o procedimento "Antes de encerrar" da [seção 8](#8-proteção-dos-recursos-anteriores), **ainda não exercitado**: conferência de containers e redes por rótulo e ID, `down` sem `-v` e sem `--remove-orphans`, e três listagens por rótulo vazias; os recursos anteriores (`sfimoveis`, `pre-hospitalar` e `prehosp-a42`) não podem ser tocados.
4. Decidir quais evidências brutas, se alguma, ainda serão necessárias (por exemplo, para a banca) **antes** de remover o diretório da execução; depois removê-lo (chaves, segredos, perfis do Firefox, truststore).
5. Aprovar, ou não, a inclusão das 6 capturas candidatas no Git; recapturar `d4-02` sem a senha preenchida, se for necessária.
6. Commitar a correção do proxy, o teste e esta documentação (dois *commits*, por responsabilidade) e decidir se a varredura de segredos será versionada.
7. Os certificados expiram em 15/11/2026: depois disso, o ambiente só pode ser recriado.
