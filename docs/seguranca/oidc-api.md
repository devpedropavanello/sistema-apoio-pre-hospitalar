# Identidade OIDC da API — infraestrutura Keycloak e integração com tokens reais

Este documento descreve a infraestrutura de identidade da API. Distingue o que foi **criado** (arquivos versionados), o que foi **testado** e o que permanece **pendente**.

- A configuração versionada (Compose, realm e exemplo de variáveis) foi criada e validada estaticamente na Etapa 1.
- As Etapas 5A e 5B validaram, **somente em testes automatizados** e em containers descartáveis (Testcontainers), a importação do realm versionado e a integração da API com tokens emitidos por um Keycloak real (veja [Etapa 5A](#etapa-5a--infraestrutura-keycloak-real) e [Etapa 5B](#etapa-5b--tokens-reais-e-integração-com-a-api)).
- Nenhum Keycloak está implantado ou operando em produção, e a aplicação **não** possui fluxo profissional completo pronto para produção.

## Estado atual

| Item | Estado |
| --- | --- |
| Compose, realm e exemplo de variáveis | Criados e validados **estaticamente** (Etapa 1) |
| Importação do realm pelo Keycloak 26.8.1 | **Validada em teste** (Etapa 5A), em container descartável |
| Inicialização dos containers (PostgreSQL e Keycloak) | **Validada em teste** (Etapa 5A) via Testcontainers, com imagens, comandos e healthcheck conferidos contra o Compose. O `infra/compose.oidc.yaml` em si **não** é executado pelos testes |
| Emissão de tokens, claims `iss`, `aud`, `azp`, `typ`, `acr` e papéis | **Validada em teste** (Etapa 5B), com tokens reais de usuários sintéticos |
| MFA (senha + TOTP) | **Não implementado nem validado.** A autenticação apenas com senha produziu `acr=1` (veja [MFA](#mfa-senha--totp)); a Etapa 5C é a responsável por configurar e comprovar o TOTP obrigatório |
| Spring Security, `JwtDecoder`, validação de claims e conversão de papéis | Implementados; testados com configuração sintética (Etapas 3 e 4) e com tokens reais do Keycloak em ambiente de testes (Etapa 5B) |
| RBAC aplicado a rotas de produção | **Não aplicado**: a cadeia protegida continua `denyAll`. O `204` para `CENTRAL` ocorre apenas em um endpoint exclusivo de teste |
| Frontend/BFF Next.js | **Não existe**; o client do BFF permanece **desabilitado** no realm versionado (os testes o habilitam apenas no Keycloak descartável) |

Nada aqui comprova conformidade com a LGPD nem adequação a produção.

## Arquitetura de identidade

```text
Navegador ──► (futuro) Next.js BFF ──► Keycloak (realm pre-hospitalar) ──► PostgreSQL de identidade
                      │
                      └── access token (aud=pre-hospitalar-api) ──► API Java (valida JWT via JWKS)
```

- O Keycloak é o provedor de identidade; a API apenas **valida** tokens (exercitado com um Keycloak real somente em testes; nenhuma rota profissional de produção exige token). O BFF Next.js ainda não existe. Não há banco de usuários próprio nem login na API.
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

> O endurecimento (`cap_drop`, `no-new-privileges`) e o healthcheck foram exercitados nos containers de teste da Etapa 5A, que reproduzem as mesmas opções via Testcontainers. O próprio `infra/compose.oidc.yaml` **não** é executado pelos testes automatizados. Os testes também diferem do Compose no armazenamento: usam `tmpfs` para os dados do PostgreSQL, sem volume.

> O Compose usa `start-dev`, destinado **somente** a desenvolvimento. Não é configuração de produção.

## Realm `pre-hospitalar`

Arquivo: `infra/keycloak/pre-hospitalar-realm.json`.

- Autorregistro desativado; recuperação de senha por e-mail e login por e-mail desativados.
- Proteção contra força bruta habilitada (bloqueio temporário após 5 falhas).
- `sslRequired: external`: aceita HTTP apenas em endereços locais/privados. Em produção, usar `all`.
- Sem usuários, sem credenciais, sem chaves privadas e sem concessão automática de papéis. As chaves de assinatura são geradas pelo Keycloak ao criar o realm.

Esta é a configuração **versionada**. A Etapa 5A confirmou, por consulta administrativa somente leitura a um Keycloak real, que o realm importado mantém essas propriedades. As alterações feitas pela Etapa 5B (client BFF habilitado, usuários e papel atribuído) existem **apenas** no Keycloak descartável dos testes e não alteram este arquivo (veja [Etapa 5B](#etapa-5b--tokens-reais-e-integração-com-a-api)).

### Clients

| Client | Estado | Função |
| --- | --- | --- |
| `pre-hospitalar-api` | Habilitado | **Audience** dos access tokens e **namespace** dos papéis. Todos os fluxos desabilitados: sem Authorization Code, Implicit, password grant e service account; sem redirect URIs |
| `pre-hospitalar-bff` | **Desabilitado** | Futuro BFF Next.js: cliente confidencial, Authorization Code com PKCE `S256`, sem Implicit, sem password grant, sem service account, **redirect URIs vazias** |

Redirect URIs, web origins e logout URIs do BFF **não foram inventados**. Serão definidos, exatas e sem curingas, quando existir o callback do BFF.

**Segredos de client:** o JSON **não contém** `secret`. A Etapa 5B define um segredo sintético aleatório apenas no Keycloak descartável. **Não foi verificado** se o Keycloak gera automaticamente um segredo ao importar um client confidencial sem `secret`. Antes de habilitar o BFF, o segredo deverá ser confirmado ou gerado/rotacionado e disponibilizado por variável de ambiente ou gestor de segredos, sem versioná-lo.

**Login real de teste:** a Etapa 5B reutiliza o client `pre-hospitalar-bff` do realm importado, habilitado temporariamente em ambiente descartável, com redirect URI e segredo exclusivos do teste. Nenhum client adicional foi criado, e nenhuma dessas alterações faz parte do realm versionado.

### Papéis

Client roles de `pre-hospitalar-api`: `CENTRAL` e `REGULADOR`.

- São papéis de **negócio**, não conferem acesso ao Admin Console do Keycloak.
- Não são atribuídos a nenhum usuário nem a papéis compostos/padrão.
- `fullScopeAllowed: false` nos dois clients e `clientScopeMappings` restringem o escopo do BFF a esses dois papéis; papéis administrativos ou de outros clients não devem entrar no access token. (Configuração e propriedade dos papéis confirmadas na Etapa 5A; nos tokens reais da Etapa 5B, `resource_access` continha apenas `pre-hospitalar-api`.)
- Semântica de `clientScopeMappings`, verificada no código-fonte do Keycloak 26.8.1: a **chave** do mapa é o client **dono das roles** e o campo `client` de cada entrada é o client que **recebe** o escopo. No import (`DefaultExportImportManager.createClientScopeMappings`), as roles são buscadas no client da chave (`clientModel.getRole(...)`) e aplicadas ao container devolvido por `getScopeContainerHavingScope`, que resolve o campo `client`. O export (`ExportUtils`) é simétrico. Por isso a chave aqui é `pre-hospitalar-api` e o `client` é `pre-hospitalar-bff`. Inverter os dois não falharia de forma visível: o import **criaria** `CENTRAL` e `REGULADOR` como roles do BFF (`clientModel.addRole`) e ampliaria o escopo da API.
- O conversor e a política RBAC da API consideram apenas `resource_access["pre-hospitalar-api"].roles`; essa política ainda não está aplicada às rotas de produção.

## Contrato JWT

| Item | Valor | Estado |
| --- | --- | --- |
| Algoritmo | `RS256` (`defaultSignatureAlgorithm` do realm e atributos do client BFF) | Configurado (5A); `RS256` observado em token real, com assinatura conferida pela chave pública do JWKS (5B) |
| Issuer | `http://<KEYCLOAK_HOSTNAME>:<KEYCLOAK_HOST_PORT>/realms/pre-hospitalar` (fixado via `KC_HOSTNAME`) | O Discovery devolve o issuer fixo, independentemente do `Host` da requisição (5A); `iss` do token real igual ao issuer configurado (5B). Nos testes, o host é `localhost` e a porta é dinâmica |
| JWKS | Fornecido pelo Keycloak em `<issuer>/protocol/openid-connect/certs` | Somente chaves públicas, com uma chave de assinatura `RS256` (5A); consultado pelo `NimbusJwtDecoder` de produção (5B). A resiliência a falhas foi testada com JWKS sintético (Etapa 4) |
| Audience | `pre-hospitalar-api`, por mapper **explícito** (`oidc-audience-mapper`) no client BFF, somente no access token | Configuração confirmada (5A); `aud` observado em token real (5B) |
| Authorized party | `pre-hospitalar-bff` (`azp`) | Observado em token real (5B) |
| Papéis | Client roles da API em `resource_access` | Observados com o escopo padrão `roles`: `["CENTRAL"]` para o usuário com o papel; ausentes para o usuário sem papel (5B) |
| Duração do access token | 300 s (cinco minutos), no realm e no client BFF | Configurada (5A); `exp - iat` = 300 s em token real (5B) |
| Access token × ID token | O ID token **não** é credencial para a API; o mapper de audience não é aplicado a ele | Configuração confirmada (5A); os testes da 5B **não** submeteram um ID token à API |

A API não emite JWT. O issuer varia com host e porta locais; a validação compara exatamente o issuer configurado. Valores dinâmicos observados nos testes (porta, `sub` e identificadores sintéticos) **não** são configuração permanente.

## MFA (senha + TOTP)

**Preparado:** política OTP do realm (`totp`, 6 dígitos, 30 s, `HmacSHA1`), autorregistro desativado, sem usuários padrão e sem papéis automáticos.

**Não feito e não validado:**

- Não há fluxo de autenticação que **exija** o segundo fator. O fluxo `browser` padrão apenas pede OTP a quem já o configurou.
- Verificação feita na documentação: o ACR/LoA do Keycloak exige (a) mapeamento ACR→LoA no realm/client e (b) um fluxo de autenticação com a condição *Level of Authentication*. **Um `acr` retornado não comprova MFA** sem esse fluxo e sem teste do fluxo correspondente. Nenhum mapeamento ACR/LoA foi criado.
- **Ainda não existe segundo fator obrigatório para usuários profissionais.** A exigência de TOTP e a ausência de caminhos de autenticação sem MFA deverão ser comprovadas na Etapa 5C.

**Observação da Etapa 5B (token real):** a autenticação **apenas com senha** produziu `acr` = `"1"` nos dois usuários sintéticos. A política atual (`minimum-acr` = `1`, configurada nos testes) aceita esse nível. Portanto, `acr=1` **não comprova autenticação multifator**, e os profissionais **não** estão protegidos por MFA. Uma variante de teste com nível mínimo `2` rejeita o mesmo token (`401`), o que confirma apenas a comparação numérica na API, não a existência de um fluxo com segundo fator. O valor de `minimum-acr` não deve ser alterado antes de a Etapa 5C comprovar o fluxo correspondente.

**Pendente (Etapa 5C):** configurar e comprovar TOTP obrigatório (ação obrigatória `Configure OTP` e/ou fluxo com LoA), a associação entre ACR/LoA e o segundo fator e, com autenticação real, que um login sem TOTP não produz um token aceito. Só então o MFA poderá ser declarado implementado.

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

## Como iniciar o Compose

Os testes automatizados (Etapas 5A e 5B) usam Testcontainers e **não** executam `infra/compose.oidc.yaml`. Após definir os segredos (seção anterior) e confirmar a porta livre:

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

- A importação do realm, a inicialização dos containers e a emissão de tokens foram validadas **somente em testes**, com recursos descartáveis. O `infra/compose.oidc.yaml` não é exercitado pelos testes, e o ambiente **não deve ser considerado pronto para produção**.
- Digest das imagens pendente.
- Comportamento da importação para segredos de client ausentes **não verificado** (os testes definem um segredo explicitamente).
- **MFA obrigatório não implementado nem validado**: `acr=1` foi observado após autenticação apenas com senha (**Etapa 5C pendente**; veja [MFA](#mfa-senha--totp)).
- Política de senha, eventos/auditoria e retenção não definidos.
- Redirect URIs e segredo do BFF reais dependem da existência do frontend; o client BFF permanece desabilitado no realm versionado.
- Nenhum fluxo profissional completo existe: não há login profissional, BFF nem endpoint `GET` profissional, e a cadeia protegida de produção continua `denyAll`.
- Os testes criptográficos com chaves e JWKS controlados foram feitos na Etapa 4; a conferência dos claims em tokens do Keycloak real foi feita na Etapa 5B (veja a seção correspondente).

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

Valores que dependiam de um token real foram conferidos na Etapa 5B: `azp` = `pre-hospitalar-bff`, cabeçalho JOSE `typ` = `JWT`, claim `typ` = `Bearer` no access token, `acr` = `"1"` e `resource_access` com o papel esperado (veja [Etapa 5B](#etapa-5b--tokens-reais-e-integração-com-a-api)). O ID token **não** foi submetido à API pelos testes; sua recusa (`typ` = `ID`) segue verificada apenas com tokens sintéticos.

### Limitação de MFA (`acr`)

- A API apenas compara `acr` com um nível numérico mínimo (`OIDC_MINIMUM_ACR`, inteiro `>= 1`). Nomes de nível não numéricos são recusados porque nenhum mapeamento ACR→LoA foi aprovado.
- Um token com `acr` aceito **não prova que houve segundo fator**. No realm atual não há mapeamento ACR→LoA nem fluxo com condição *Level of Authentication*, e a Etapa 5B confirmou que o Keycloak emite `acr=1` em login apenas com senha.
- **Pendente (Etapa 5C):** definir o mapeamento e o fluxo no Keycloak, escolher o valor de `OIDC_MINIMUM_ACR` correspondente e provar, com autenticação real, que um login sem TOTP **não** produz um token aceito.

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
- O formato real do JWKS do Keycloak e os claims dos tokens emitidos foram verificados nas Etapas 5A e 5B. Permanecem sem verificação com Keycloak real: rotação de chaves, indisponibilidade do JWKS e comportamento do cache, exercitados somente com JWKS sintético (esta etapa).

## Etapa 5A — infraestrutura Keycloak real

Classe `KeycloakRealmImportacaoRealTest`, com a infraestrutura de `IdentidadeDescartavel`. Um Keycloak e um PostgreSQL de identidade são iniciados em containers descartáveis (Testcontainers), o realm versionado é importado e a configuração resultante é consultada **somente para leitura** (`kcadm` e HTTP). A Etapa 5A **não altera** o realm importado. São **17 testes de integração**, todos aprovados segundo o resultado informado.

| Item | Evidência |
| --- | --- |
| Versões | Keycloak 26.8.1 (versão confirmada nos logs) e PostgreSQL 17.11 (`SHOW server_version`), exclusivo de identidade |
| Importação | Logs com `Realm 'pre-hospitalar' imported` e `Import finished successfully`, sem `ERROR`; realm persistido no PostgreSQL de identidade |
| Aderência ao Compose | O texto de `infra/compose.oidc.yaml` contém as mesmas imagens, os comandos `start-dev` e `--import-realm` e o mesmo healthcheck usados no teste. O Compose não é executado |
| Prontidão | O healthcheck usado no teste responde com sucesso dentro do container do Keycloak |
| Exposição de portas | PostgreSQL sem porta publicada; Keycloak com somente a porta HTTP publicada em `127.0.0.1`, em porta dinâmica; porta de gerenciamento (9000) não publicada |
| Rede e armazenamento | Rede `bridge` dedicada (não a padrão) com somente os dois containers; sem volumes nem bind mounts; dados do PostgreSQL em `tmpfs` |
| Endurecimento | Containers rotulados pelo Testcontainers, com `cap_drop: ALL` e `no-new-privileges` |
| Realm | `sslRequired: external`, autorregistro e recuperação de senha desabilitados, proteção contra força bruta, token de 300 s, `RS256` e política OTP `totp` |
| Usuários e papéis | Nenhum usuário nem grupo no realm importado (consulta administrativa e SQL); `CENTRAL` e `REGULADOR` não são concedidos por padrão |
| Client `pre-hospitalar-api` | Habilitado, sem Authorization Code, Implicit, Direct Access Grants nem service account; `fullScopeAllowed: false`; sem redirect URIs |
| Client `pre-hospitalar-bff` | **Desabilitado**; PKCE `S256`; sem redirect URIs nem web origins; audience somente no access token; escopo `roles` presente; sem Implicit, Direct Access Grants nem service account |
| Roles | `CENTRAL` e `REGULADOR` pertencem ao client da API (não são compostas); o BFF não é dono de papéis e recebe apenas o escopo desses dois |
| OIDC Discovery | `issuer`, `jwks_uri` e endpoints derivados do issuer fixo, **independentemente do `Host` da requisição**; `RS256` anunciado |
| JWKS | Somente chaves RSA públicas (sem campos privados); exatamente uma chave de assinatura `RS256`, com módulo de pelo menos 2048 bits |
| Encerramento | Ao final, os containers e a rede são removidos (verificado), e uma falha ao parar um recurso não impede a tentativa de encerrar os demais |

**Não afirmado:** o Keycloak não está implantado nem operando em produção. A importação foi exercitada com `start-dev`, em banco descartável.

## Etapa 5B — tokens reais e integração com a API

Classe `SegurancaTokensReaisKeycloakHttpTest`: um Keycloak real e descartável emite access tokens, e a API os valida pela cadeia de segurança de produção. São **20 novos testes** (contando cada caso parametrizado), todos aprovados segundo o resultado informado.

**Fluxo:** Authorization Code com PKCE `S256`. O teste (`FluxoAuthorizationCodePkce`) usa um cliente HTTP, **sem navegador**, que abre o formulário de login, autentica um usuário sintético, valida o `state`, captura o código no redirecionamento e o troca por um access token com `code_verifier` e o segredo do client confidencial.

**Lado da API:** `@WebMvcTest` (MockMvc) com as cadeias de `SegurancaHttpConfiguration`, o `NimbusJwtDecoder` de produção, os validadores e o conversor de papéis de produção, **sem simulação** (verificado no teste). O issuer, o JWKS, a audience, o `azp` e o nível mínimo de `acr` (`1`) são fornecidos ao contexto a partir do Keycloak descartável. A autorização é exercitada em um endpoint **exclusivo de teste** (`POST /__test__/acesso-profissional`, definido em `src/test`).

**Configuração temporária feita pelos testes** (somente no Keycloak descartável; o realm versionado não é modificado):

- habilita o client `pre-hospitalar-bff` e define uma redirect URI de teste (`http://127.0.0.1:1/callback-de-teste`, que nunca é acessada) e um segredo sintético aleatório;
- cria dois usuários sintéticos com senha aleatória, sem MFA: um com o papel `CENTRAL` e outro sem papel.

### Resultados HTTP

| Situação | Resultado |
| --- | --- |
| Token real válido, usuário com `CENTRAL` | `204`, `Cache-Control: no-store`, sem `Set-Cookie`, sem sessão |
| Token real válido, usuário sem papel autorizado | `403`, sem `Set-Cookie` |
| Token ausente | `401`, `WWW-Authenticate: Bearer` |
| Token real com assinatura adulterada, com payload `CENTRAL` e assinatura de outro usuário, sem assinatura, ou malformado | `401`, `WWW-Authenticate: Bearer error="invalid_token"` |
| Token real avaliado por variantes de política com issuer, audience, `azp`, `acr` mínimo (`2`) ou relógio (+10 min) incompatíveis | `401` em cada variante; a variante de controle, sem alteração, devolve `204` |
| Direct Access Grants (`grant_type=password`) no client BFF | `400`, `unauthorized_client`, sem `access_token` |
| Client Credentials no client BFF | `401`, `unauthorized_client`, sem `access_token` |
| Authorization Code sem `code_challenge` ou com `code_challenge_method=plain` | Rejeitado na autorização: redirecionamento com `error=invalid_request`, sem `code` |

A rota de teste autorizada **não** é uma rota operacional: nenhum endpoint profissional de produção foi liberado, e nenhum endpoint `GET` profissional foi publicado.

### Claims e propriedades observadas

| Claim ou propriedade | Resultado observado |
| --- | --- |
| Algoritmo | `RS256`, com `kid` e assinatura conferida pela chave pública do JWKS |
| Header `typ` | `JWT` |
| Payload `typ` | `Bearer` |
| `iss` | Igual ao issuer configurado |
| `aud` | Contém `pre-hospitalar-api` |
| `azp` | `pre-hospitalar-bff` |
| `sub` | UUID igual ao identificador do usuário sintético |
| `iat` e `exp` | Presentes; `exp - iat` = 300 s; `nbf` é verificado quando presente |
| `acr` após autenticação por senha | `"1"` (nos dois usuários) |
| Papéis | `resource_access.pre-hospitalar-api.roles` = `["CENTRAL"]` (e somente esse client em `resource_access`); sem a entrada da API para o usuário sem papel |

Os tokens reais foram validados pelo `NimbusJwtDecoder` e pelos validadores de produção, e os papéis do Keycloak foram convertidos pelo conversor de produção em authorities da API. Autenticação (login no Keycloak), validação criptográfica (assinatura e claims) e autorização por papel permanecem etapas distintas.

**Limites desta etapa:**

- `acr=1` não comprova MFA (veja [MFA](#mfa-senha--totp)); a Etapa 5C está **pendente**.
- A API não foi iniciada em servidor HTTP real nestes testes (MockMvc).
- Usuários, credenciais, segredo, redirect URI e habilitação do BFF são **exclusivos dos testes** e não existem no realm versionado.
- Não foram exercitados: logout, refresh token, expiração real de token (a expiração foi simulada por relógio adiantado) e rotação de chaves do Keycloak real.

## Ambiente de testes

Os testes das Etapas 5A e 5B exigem um daemon Docker acessível ao Testcontainers com as imagens `postgres:17.11` e `quay.io/keycloak/keycloak:26.8.1` **já disponíveis**: `IdentidadeDescartavel` verifica a presença das imagens e **não as baixa**, falhando com mensagem explícita se estiverem ausentes. No ambiente local usado, que possui Docker Desktop e um daemon Docker nativo, as imagens estavam no Docker Desktop, e a execução usou:

```bash
DOCKER_HOST="unix://${HOME}/.docker/desktop/docker.sock" \
    ./backend/mvnw -f backend/pom.xml clean verify
```

- `DOCKER_HOST` apenas seleciona o daemon utilizado pelo Testcontainers. O caminho do socket do Docker Desktop é específico deste ambiente local e **não** é requisito do projeto: em outro ambiente, basta um daemon acessível que possua as imagens.
- Nenhuma alteração global de Docker ou de Testcontainers foi necessária.
- Os recursos de identidade dos testes (containers, rede e dados do PostgreSQL em `tmpfs`) são descartáveis e removidos ao final de cada classe de teste.

## Resultados e rastreabilidade

Resultados **informados** para o commit `99e17ef` (não foram reexecutados na atualização desta documentação):

| Item | Resultado informado |
| --- | --- |
| Etapa 5A | 17 testes de integração |
| Etapa 5B | 20 testes novos |
| Baseline antes da Etapa 5B | 1.374 testes aprovados |
| Total após a Etapa 5B | **1.394 testes** |
| Falhas, erros e testes ignorados | 0, 0 e 0 |
| Maven `clean verify` | `BUILD SUCCESS` |

Commits: `aa66f4f` (Etapa 5A) e `99e17ef` (Etapa 5B).
