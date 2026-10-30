# Identidade OIDC da API — Etapa 1: infraestrutura Keycloak

Este documento descreve a infraestrutura de identidade **preparada** para a API. Distingue o que foi **criado** (arquivos versionados) do que foi **testado**. Nesta etapa, **nenhum container foi iniciado** e **nenhum fluxo OIDC foi executado**.

## Estado atual

| Item | Estado |
| --- | --- |
| Compose, realm e exemplo de variáveis | Criados e validados **estaticamente** |
| Importação do realm pelo Keycloak 26.8.1 | **Não testada** |
| Inicialização dos containers (PostgreSQL e Keycloak) | **Não testada** |
| Emissão de tokens, claims `aud`, `iss` e papéis | **Não testada** |
| MFA (senha + TOTP) | **Apenas preparação de política OTP; não implementado nem validado** |
| Spring Security, `JwtDecoder`, validação de claims e conversão de papéis | Implementados e testados com configuração sintética (veja [Etapa 3](#etapa-3--claims-jwt-e-rbac)); **sem Keycloak real** |
| RBAC aplicado a rotas de produção | **Não aplicado**: a cadeia protegida continua `denyAll` |
| Frontend/BFF Next.js | **Não existe**; o client do BFF está desabilitado |

Nada aqui comprova conformidade com a LGPD nem adequação a produção.

## Arquitetura de identidade

```text
Navegador ──► (futuro) Next.js BFF ──► Keycloak (realm pre-hospitalar) ──► PostgreSQL de identidade
                      │
                      └── access token (aud=pre-hospitalar-api) ──► API Java (futuro: valida JWT via JWKS)
```

- O Keycloak é o provedor de identidade; a API apenas **validará** tokens (etapa futura). Não há banco de usuários próprio nem login na API.
- O PostgreSQL de identidade é **exclusivo** do Keycloak e independente do PostgreSQL da aplicação (`infra/compose.yaml`).

## Serviços e isolamento

Arquivo: `infra/compose.oidc.yaml` (projeto Compose `pre-hospitalar-identidade`).

| Aspecto | Configuração |
| --- | --- |
| Imagens | `quay.io/keycloak/keycloak:26.8.1` e `postgres:17.11` (tags fixadas, sem `latest`) |
| Digest | **Pendente**: nenhum digest foi registrado. Antes de uso fora do ambiente acadêmico, resolver e fixar o digest das duas imagens (`docker buildx imagetools inspect <imagem:tag>`) |
| PostgreSQL | **Sem porta publicada** no host; acessível apenas na rede Docker `pre-hospitalar-identidade-rede` |
| Keycloak | Publicado somente em `127.0.0.1:${KEYCLOAK_HOST_PORT}`; porta de gerenciamento (9000) não publicada |
| Volume | `pre-hospitalar-identidade-postgres-data` (próprio; não reutiliza `pre-hospitalar_postgres_data`) |
| Rede | `pre-hospitalar-identidade-rede` (própria) |
| Realm | Montado como **somente leitura** em `/opt/keycloak/data/import/` |
| Dependência | Keycloak aguarda o healthcheck do PostgreSQL (`service_healthy`) |
| Reinício | `unless-stopped` |
| Privilégios | `no-new-privileges`; `cap_drop: ALL`; PostgreSQL recebe apenas `CHOWN`, `DAC_OVERRIDE`, `FOWNER`, `SETGID`, `SETUID` |

Portas do host: não usar **5432** (em uso no ambiente de desenvolvimento) nem **5433** (PostgreSQL da aplicação). O exemplo sugere `8180` para o Keycloak, mas essa porta **não foi presumida livre**: verifique antes de iniciar (por exemplo, `ss -ltn | grep ':8180'`) e altere `KEYCLOAK_HOST_PORT` se necessário.

O healthcheck do Keycloak usa o comando documentado oficialmente pelo projeto (guia *Health checks*): a imagem não traz cliente HTTP de linha de comando, então o teste abre a porta de gerenciamento por `/dev/tcp` do Bash, envia `HEAD /health/ready` e exige a linha de status `HTTP/1.0 200`. Isso não depende da formatação do corpo JSON. O Bash é invocado explicitamente (`CMD bash -c`), porque `/dev/tcp` é recurso do Bash e `CMD-SHELL` usa `/bin/sh`. A porta 9000 é acessada **de dentro do container** e **não é publicada** no host; o healthcheck exige `KC_HEALTH_ENABLED=true`, já definido.

> O endurecimento (`cap_drop`) e o healthcheck **não foram exercitados em execução real**. Se a inicialização falhar por esse motivo, ajuste na etapa de integração e registre a mudança.

> O Compose usa `start-dev`, destinado **somente** a desenvolvimento. Não é configuração de produção.

## Realm `pre-hospitalar`

Arquivo: `infra/keycloak/pre-hospitalar-realm.json`.

- Autorregistro desativado; recuperação de senha por e-mail e login por e-mail desativados.
- Proteção contra força bruta habilitada (bloqueio temporário após 5 falhas).
- `sslRequired: external`: aceita HTTP apenas em endereços locais/privados. Em produção, usar `all`.
- Sem usuários, sem credenciais, sem chaves privadas e sem concessão automática de papéis. As chaves de assinatura são geradas pelo Keycloak ao criar o realm.

### Clients

| Client | Estado | Função |
| --- | --- | --- |
| `pre-hospitalar-api` | Habilitado | **Audience** dos access tokens e **namespace** dos papéis. Todos os fluxos desabilitados: sem Authorization Code, Implicit, password grant e service account; sem redirect URIs |
| `pre-hospitalar-bff` | **Desabilitado** | Futuro BFF Next.js: cliente confidencial, Authorization Code com PKCE `S256`, sem Implicit, sem password grant, sem service account, **redirect URIs vazias** |

Redirect URIs, web origins e logout URIs do BFF **não foram inventados**. Serão definidos, exatas e sem curingas, quando existir o callback do BFF.

**Segredos de client:** o JSON **não contém** `secret`. O Keycloak gera segredos aleatórios ao importar clients confidenciais; eles ficam apenas no banco de identidade, nunca no repositório. O segredo do BFF será lido no Admin Console (ou definido/rotacionado) e entregue ao BFF por variável de ambiente ou gestor de segredos, na etapa que habilitar o client. O comportamento de importação para segredos ausentes **não foi verificado**.

**Login real de teste (futuro):** usar um client isolado e temporário, em ambiente descartável, criado apenas para a etapa de integração. Ele não faz parte deste realm versionado.

### Papéis

Client roles de `pre-hospitalar-api`: `CENTRAL` e `REGULADOR`.

- São papéis de **negócio**, não conferem acesso ao Admin Console do Keycloak.
- Não são atribuídos a nenhum usuário nem a papéis compostos/padrão.
- `fullScopeAllowed: false` nos dois clients e `clientScopeMappings` restringem o escopo do BFF a esses dois papéis; papéis administrativos ou de outros clients não devem entrar no access token. (Configurado, **não testado**.)
- Semântica de `clientScopeMappings`, verificada no código-fonte do Keycloak 26.8.1: a **chave** do mapa é o client **dono das roles** e o campo `client` de cada entrada é o client que **recebe** o escopo. No import (`DefaultExportImportManager.createClientScopeMappings`), as roles são buscadas no client da chave (`clientModel.getRole(...)`) e aplicadas ao container devolvido por `getScopeContainerHavingScope`, que resolve o campo `client`. O export (`ExportUtils`) é simétrico. Por isso a chave aqui é `pre-hospitalar-api` e o `client` é `pre-hospitalar-bff`. Inverter os dois não falharia de forma visível: o import **criaria** `CENTRAL` e `REGULADOR` como roles do BFF (`clientModel.addRole`) e ampliaria o escopo da API.
- A API (futuramente) deve autorizar apenas com base em `resource_access["pre-hospitalar-api"].roles`.

## Contrato JWT (planejado)

| Item | Valor planejado | Estado |
| --- | --- | --- |
| Algoritmo | `RS256` (`defaultSignatureAlgorithm` do realm e atributos do client BFF) | Configurado, não testado |
| Issuer | `http://<KEYCLOAK_HOSTNAME>:<KEYCLOAK_HOST_PORT>/realms/pre-hospitalar` (fixado via `KC_HOSTNAME`) | Não testado |
| JWKS | Fornecido pelo Keycloak em `<issuer>/protocol/openid-connect/certs` | Não testado com Keycloak real; a API foi testada com JWKS sintético (Etapa 4) |
| Audience | `pre-hospitalar-api`, por mapper **explícito** (`oidc-audience-mapper`) no client BFF, somente no access token | Configurado, não testado |
| Papéis | Client roles da API em `resource_access` | Dependem do escopo padrão `roles` do Keycloak; não testado |
| Duração do access token | 300 s (cinco minutos), no realm e no client BFF | Configurado, não testado |
| Access token × ID token | O ID token **não** é credencial para a API; o mapper de audience não é aplicado a ele | Configurado, não testado |

A API não emite JWT. O issuer varia com host e porta locais; a validação futura deve comparar exatamente o issuer configurado. Os escopos padrão (`roles`, `profile` etc.) dependem do comportamento de importação do Keycloak e devem ser conferidos na etapa de integração, inspecionando um token real.

## MFA (senha + TOTP)

**Preparado:** política OTP do realm (`totp`, 6 dígitos, 30 s, `HmacSHA1`), autorregistro desativado, sem usuários padrão e sem papéis automáticos.

**Não feito e não validado:**

- Não há fluxo de autenticação que **exija** o segundo fator. O fluxo `browser` padrão apenas pede OTP a quem já o configurou.
- Verificação feita na documentação: o ACR/LoA do Keycloak exige (a) mapeamento ACR→LoA no realm/client e (b) um fluxo de autenticação com a condição *Level of Authentication*. **Um `acr` retornado não comprova MFA** sem esse fluxo e sem teste do fluxo correspondente. Nenhum mapeamento ACR/LoA foi criado.
- Não há bypass de segundo fator para usuários operacionais.

Para exigir TOTP, na etapa de integração: atribuir a ação obrigatória `Configure OTP` a cada usuário provisionado e/ou definir um fluxo com LoA, testando com autenticação real. Só então o MFA poderá ser declarado implementado.

## Provisionamento futuro (administrativo)

1. Criar o usuário no realm `pre-hospitalar` (sem autorregistro), com senha temporária.
2. Adicionar a ação obrigatória de configuração de TOTP.
3. Atribuir **explicitamente** `CENTRAL` e/ou `REGULADOR` (client roles de `pre-hospitalar-api`).
4. Revisar periodicamente usuários e papéis. Remover o administrador temporário de bootstrap após criar um administrador nominal com MFA.

Usar apenas dados fictícios no ambiente acadêmico.

## Variáveis externas e segredos

Exemplo versionado: `infra/keycloak/.env.example` (somente nomes e valores não secretos; senhas e usuário administrador **vazios**).

| Variável | Uso |
| --- | --- |
| `IDENTITY_DB_NAME`, `IDENTITY_DB_USER`, `IDENTITY_DB_PASSWORD` | Banco e credenciais do PostgreSQL de identidade |
| `KEYCLOAK_BOOTSTRAP_ADMIN_USERNAME`, `KEYCLOAK_BOOTSTRAP_ADMIN_PASSWORD` | Administrador temporário (apenas no primeiro start com banco vazio) |
| `KEYCLOAK_HOSTNAME`, `KEYCLOAK_HOST_PORT` | Hostname exposto e porta local em `127.0.0.1` |

Todas são obrigatórias; o Compose falha se alguma estiver ausente ou vazia. Não existem valores padrão para senhas nem para o administrador.

Como fornecer os segredos **sem versioná-los**:

- Copie `infra/keycloak/.env.example` para `infra/keycloak/.env` e preencha com segredos gerados localmente. O `.gitignore` atual já ignora `**/.env` (confirmado com `git check-ignore`), mas **confirme antes de criar o arquivo real** e não o inclua em commits; ou
- Exporte as variáveis no shell da sessão (por exemplo, com `read -r -s`), sem gravá-las em arquivo.

Sempre passe `--env-file` explicitamente: sem ele, o Compose carregaria o `infra/.env` da aplicação (outro conjunto de variáveis).

Nunca versionar `.env` operacional, senhas, tokens, client secrets, chaves privadas ou credenciais de administrador.

## Como validar a configuração (estática)

Sem iniciar containers. Use variáveis sintéticas e transitórias, fora do repositório:

```bash
jq empty infra/keycloak/pre-hospitalar-realm.json

# arquivo temporário FORA do repositório, apenas com valores sintéticos
docker compose --env-file /caminho/temporario/sintetico.env \
  -f infra/compose.oidc.yaml config --quiet
```

Conferir também: ausência de `latest`; nenhuma chave `ports` no serviço `identity-postgres`; Keycloak publicado apenas em `127.0.0.1` (porta 9000 não publicada); ausência de segredos no JSON e no `.env.example`.

Direção dos `clientScopeMappings` (chave = dono das roles, `client` = quem recebe o escopo):

```bash
jq '.clientScopeMappings' infra/keycloak/pre-hospitalar-realm.json
# esperado: {"pre-hospitalar-api": [{"client": "pre-hospitalar-bff", "roles": ["CENTRAL","REGULADOR"]}]}
```

## Como iniciar futuramente (etapa de integração)

Não executado nesta etapa. Após definir os segredos (seção anterior) e confirmar a porta livre:

```bash
docker compose --env-file infra/keycloak/.env -f infra/compose.oidc.yaml up -d
docker compose --env-file infra/keycloak/.env -f infra/compose.oidc.yaml ps
```

Parar sem apagar dados:

```bash
docker compose --env-file infra/keycloak/.env -f infra/compose.oidc.yaml down
```

**Não use `down -v`** nem remova o volume de identidade para aplicar mudanças no realm.

## Importação do realm e volumes

- O `--import-realm` lê `/opt/keycloak/data/import/*.json` na inicialização e **ignora a importação se o realm já existir** (confirmado na documentação oficial do Keycloak). Alterar `pre-hospitalar-realm.json` **não** atualiza um realm já importado.
- Para aplicar mudanças a um realm existente: usar o Admin Console ou o Admin API/ferramentas de importação com `--override` seguindo o procedimento oficial, **após backup** do banco de identidade. Apagar o volume **não** é o procedimento e destruiria usuários, credenciais TOTP e chaves.
- O volume `pre-hospitalar-identidade-postgres-data` guarda a identidade; trate-o como dado a preservar e faça backup.
- Variáveis `${...}` em JSON de realm são resolvidas pelo Keycloak; por isso nenhum segredo deve ser escrito no arquivo versionado.

## Desenvolvimento acadêmico × produção

| Aspecto | Acadêmico (esta etapa) | Produção (requisitos, não implementados) |
| --- | --- | --- |
| Execução | Local, `start-dev`, Compose | Modo `start` otimizado, orquestração adequada |
| Dados | Sintéticos | Dados reais somente com base legal e governança definidas |
| Rede/TLS | HTTP em `127.0.0.1` | HTTPS obrigatório, hostname confiável, TLS entre componentes conforme a topologia, `sslRequired: all` |
| Segredos | `.env` local ignorado ou variáveis de sessão | Gestor de segredos, rotação, nenhum bootstrap admin persistente |
| Admin | Console no loopback | Interface administrativa protegida e isolada, MFA para administradores |
| Operação | — | Backups testados, gestão de certificados, monitoramento, política de retenção e de logs/eventos |

## Limitações e pendências

- Nenhuma inicialização, importação ou fluxo OIDC foi testado; o ambiente **não deve ser considerado funcional** até a etapa de integração.
- Digest das imagens pendente.
- Comportamento da importação para segredos ausentes, escopos padrão e claims de papéis/audience a verificar com tokens reais.
- MFA obrigatório (ação obrigatória e/ou fluxo ACR/LoA) não definido.
- Política de senha, eventos/auditoria e retenção não definidos.
- Redirect URIs e segredo do BFF dependem da existência do frontend.
- Os testes criptográficos com chaves e JWKS controlados foram feitos na Etapa 4 (veja a seção correspondente). A conferência dos claims `azp`, `typ`, `acr` e `resource_access` em tokens emitidos pelo Keycloak real pertence à Etapa 5.
- O MFA continua não validado (veja a seção anterior e a Etapa 3).

## Etapa 3 — claims JWT e RBAC

Implementado na API (`seguranca/infrastructure/configuration`); detalhes e tabela de validadores no `README.md`, seção *Segurança HTTP da API*.

| Item | Estado |
| --- | --- |
| Validação de `iss`, `aud`, `exp` (obrigatória), `nbf` (quando presente), `iat`, `sub`, `azp`, `typ` e `acr` | Implementada; testada **isoladamente e em composição com relógio fixo** |
| Tolerância temporal | 60 s por padrão (`OIDC_CLOCK_SKEW`, máximo 5 min) |
| Conversão de `resource_access["pre-hospitalar-api"].roles` (`CENTRAL`, `REGULADOR`) | Implementada; estruturas inválidas resultam em nenhuma authority |
| Política `acessoConsultaOcorrencias` | Implementada; **não aplicada a nenhuma rota de produção** |
| Endpoint de teste `POST /__test__/acesso-profissional` | Existe **somente em `src/test`** |
| Variáveis novas | `OIDC_AUTHORIZED_PARTY` e `OIDC_MINIMUM_ACR` (obrigatórias), `OIDC_CLOCK_SKEW` (opcional) |

Valores a confirmar com um token real na Etapa 5 (**ainda não verificados**): `azp` igual ao client do BFF (`pre-hospitalar-bff`), cabeçalho JOSE `typ` = `JWT`, claim `typ` = `Bearer` no access token (e `ID` no ID token), presença e formato de `acr` e a presença de `resource_access` com os papéis esperados.

### Limitação de MFA (`acr`) para a Etapa 5

- A API apenas compara `acr` com um nível numérico mínimo (`OIDC_MINIMUM_ACR`, inteiro `>= 1`). Nomes de nível não numéricos são recusados porque nenhum mapeamento ACR→LoA foi aprovado.
- Um token com `acr` aceito **não prova que houve segundo fator**. No realm atual não há mapeamento ACR→LoA nem fluxo com condição *Level of Authentication*; o Keycloak pode emitir `acr` em logins sem segundo fator (não verificado neste realm).
- Antes de declarar MFA implementado, a Etapa 5 deve definir o mapeamento e o fluxo no Keycloak, escolher o valor de `OIDC_MINIMUM_ACR` correspondente e provar, com autenticação real, que um login sem TOTP **não** produz um token aceito.

### Fora de escopo e riscos remanescentes

- RBAC **não** é isolamento por instituição, central ou unidade.
- Nenhum endpoint `GET` foi criado, e não há auditoria de acessos.
- Sem lista de revogação: um access token permanece válido até `exp` (300 s no realm).

## Etapa 4 — validação criptográfica e resiliência do JWKS

Verificada com o `NimbusJwtDecoder` e a configuração Spring de produção, JWTs `RS256` assinados por chaves RSA **sintéticas** (em memória) e um servidor JWKS local controlado (`127.0.0.1`, porta dinâmica, somente chaves públicas). **Nenhum Keycloak real foi usado.** Detalhes e tabela de resultados no `README.md`, seção *Validação criptográfica, cache e indisponibilidade do JWKS*.

| Item | Estado |
| --- | --- |
| Assinatura `RS256`, seleção de chave por `kid`, rejeição de assinatura adulterada, payload alterado, chave não confiável, `HS256`, `none` e `RS384`/`RS512`/`PS256` | Testado (`401`) |
| Claims fora da política (`iss`, `aud`, `exp`, `sub`, `iat`, `nbf`, `azp`, `typ`, `acr`) com assinatura válida | Testado (`401`) |
| Papéis `CENTRAL`/`REGULADOR` pela cadeia real; token válido sem papel; headers de identidade falsificados | Testado (`204`/`403`) |
| Rotação de chaves e cache | Testado por contagem de requisições ao JWKS; **TTL de 5 min não exercitado** |
| Falhas do JWKS (HTTP 404/500/502/503, JSON inválido, conexão recusada, timeout) | Testado: `503` genérico, sem sessão, `no-store`, sem vazamento; token nunca aceito sem assinatura validada |
| `POST /api/v1/ocorrencias` com JWKS indisponível, `Bearer` inválido ou sem token | Testado em HTTP real com PostgreSQL descartável: `201` e nenhuma requisição ao JWKS |
| Timeouts do JWKS | `2s` de conexão e `3s` de leitura por padrão (antes: 30 s/30 s), configuráveis de `1ms` a `10s` |
| Variáveis novas | `OIDC_JWK_SET_CONNECT_TIMEOUT` e `OIDC_JWK_SET_READ_TIMEOUT` (opcionais) |

Mudança de comportamento em produção: falha técnica ao obter ou interpretar o JWKS passou a responder `503` (antes, a exceção era relançada pelo Spring Security e resultava em erro `500`).

### Limites do cache e riscos desta etapa

- Cache de chaves do Nimbus: TTL de 5 minutos, sem tolerância a indisponibilidade após a expiração. Chave retirada do JWKS **continua válida enquanto estiver no cache**: não é revogação imediata.
- `kid` desconhecido força uma consulta ao JWKS por requisição, sem limitação de taxa. Mitigação (por exemplo, limitar a taxa de atualização) **não** foi implementada por não ter sido aprovada.
- O cliente HTTP do JWKS segue redirecionamentos e não limita o tamanho da resposta.
- O timeout de conexão não tem teste de comportamento (somente de configuração).
- Ainda não verificado com um Keycloak real: formato real do JWKS (`alg`, `use`, múltiplas chaves), `kid` e claims dos tokens emitidos (Etapa 5).
