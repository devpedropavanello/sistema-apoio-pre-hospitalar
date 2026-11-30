# Identidade OIDC da API — infraestrutura Keycloak e integração com tokens reais

Este documento descreve a infraestrutura de identidade da API. Distingue o que foi **criado** (arquivos versionados), o que foi **testado** e o que permanece **pendente**.

- A configuração versionada (Compose, realm e exemplo de variáveis) foi criada e validada estaticamente na Etapa 1.
- As Etapas 5A e 5B validaram, **somente em testes automatizados** e em containers descartáveis (Testcontainers), a importação do realm versionado e a integração da API com tokens emitidos por um Keycloak real (veja [Etapa 5A](#etapa-5a--infraestrutura-keycloak-real) e [Etapa 5B](#etapa-5b--tokens-reais-e-integração-com-a-api)).
- A Etapa 5C e a correção 5C-R1 comprovaram, também **somente em testes automatizados** com Keycloak real descartável, o fluxo Browser `browser-mfa` (senha no nível 1, senha e TOTP no nível 2), a emissão de `acr=2` e a exigência operacional de nível mínimo 2 na API (veja [Etapa 5C](#etapa-5c--mfa-com-totp-e-nível-de-autenticação-2) e [Correção 5C-R1](#correção-5c-r1--piso-operacional-de-acr-2)).
- As Etapas 5D-A1 e 5D-A2 caracterizaram, **também somente em testes automatizados** com Keycloak real descartável e contas sintéticas, a ausência de autorização profissional sem papel, a concessão administrativa **simulada** de `CENTRAL` e a ativação inicial de uma conta (senha temporária, troca de senha e TOTP). Não representam um processo institucional real (veja [Etapa 5D-A1](#etapa-5d-a1--provisionamento-profissional-sintético) e [Etapa 5D-A2](#etapa-5d-a2--ativação-inicial-de-conta-sintética)).
- As etapas A4.1 e A4.2 aplicaram a autorização RBAC aos dois `GET` de consulta de ocorrências (papéis `CENTRAL` e `REGULADOR`, `acr` mínimo 2) e a validaram, **também somente em testes automatizados**, com tokens reais de um Keycloak 26.8.1 descartável obtidos por Authorization Code com PKCE, senha e TOTP (veja [Etapa A4.2](#etapa-a42--consultas-protegidas-com-tokens-reais-do-keycloak)).
- Nenhum Keycloak está implantado ou operando em produção, e a aplicação **não** possui fluxo profissional completo pronto para produção.

> **Sobre afirmações históricas.** As seções das Etapas 3 a 5D descrevem o estado de cada etapa quando foi concluída. Afirmações dessas seções de que nenhum `GET` existia ou de que nenhuma rota de produção aplicava o RBAC eram verdadeiras na época e foram **superadas** pelas etapas A4.1 e A4.2 para os dois `GET` de ocorrências. O endpoint `POST /__test__/acesso-profissional` continua existindo somente em `src/test`. Da mesma forma, as afirmações das Etapas 5C a A4.2 de que o BFF profissional não existia ou não havia sido implementado foram **superadas** pelas etapas BFF-01.1 a BFF-01.4, que o implementaram como protótipo não homologado, e a BFF-01.5 acrescentou uma interface profissional mínima (veja [Estado atual](#estado-atual)).

## Estado atual

| Item | Estado |
| --- | --- |
| Compose, realm e exemplo de variáveis | Criados e validados **estaticamente** (Etapa 1) |
| Importação do realm pelo Keycloak 26.8.1 | **Validada em teste** (Etapa 5A), em container descartável |
| Inicialização dos containers (PostgreSQL e Keycloak) | **Validada em teste** (Etapa 5A) via Testcontainers, com imagens, comandos e healthcheck conferidos contra o Compose. O `infra/compose.oidc.yaml` em si **não** é executado pelos testes |
| Emissão de tokens, claims `iss`, `aud`, `azp`, `typ`, `acr` e papéis | **Validada em teste** (Etapa 5B), com tokens reais de usuários sintéticos |
| MFA (senha + TOTP) | **Configurado no realm versionado e validado em teste** (Etapa 5C), com Keycloak real descartável: fluxo `browser-mfa`, `acr=2` somente após o TOTP e `acr=1` somente com senha em client de teste sem exigência de nível (veja [MFA](#mfa-senha--totp)). **Não habilitado operacionalmente**: o client BFF está desabilitado, não há Keycloak implantado e o provisionamento inicial do TOTP está pendente |
| Provisionamento e ativação de contas profissionais | **Caracterizados somente em testes** (Etapas 5D-A1 e 5D-A2), com contas sintéticas: sem papel não há autorização profissional, `CENTRAL` só aparece em token emitido após uma concessão administrativa simulada, e a ativação inicial segue a ordem de ações obrigatórias do realm. **Processo institucional de ativação e aprovação: não definido nem implementado** |
| Piso operacional de `OIDC_MINIMUM_ACR` | **Implementado e testado** (correção 5C-R1): a configuração operacional exige inteiro `>= 2`; `1`, `0`, negativos, valores inválidos e ausência da propriedade impedem a inicialização (veja [Correção 5C-R1](#correção-5c-r1--piso-operacional-de-acr-2)) |
| Spring Security, `JwtDecoder`, validação de claims e conversão de papéis | Implementados; testados com configuração sintética (Etapas 3 e 4) e com tokens reais do Keycloak em ambiente de testes (Etapas 5B e 5C) |
| RBAC aplicado a rotas de produção | **Aplicado somente a `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}`** (A4.1), com a política `acessoConsultaOcorrencias`: autenticado **e** papel `CENTRAL` ou `REGULADOR`, lido somente de `resource_access.pre-hospitalar-api.roles`. Na REG-01.4.2, `POST /api/v1/ocorrencias/{id}/avaliacao` passou a receber a política `acessoAvaliacaoOcorrencias` (autenticado **e** `REGULADOR`; `CENTRAL` isolado recebe `403`), com autoria derivada somente de `iss` e `sub` do JWT validado (veja [`avaliacao-ocorrencia-http.md`](../contratos/avaliacao-ocorrencia-http.md)). O restante da cadeia protegida continua `denyAll`. O `POST` público permanece independente de token. O endpoint `POST /__test__/acesso-profissional` existe apenas em `src/test` |
| Consultas protegidas com Keycloak real | **Validadas em teste** (A4.2): `CENTRAL` e `REGULADOR` com `acr=2` obtêm `200`; conta com MFA sem papel recebe `403`; `acr=1`, token ausente e assinatura adulterada recebem `401`. Keycloak 26.8.1 descartável, **sem** implantação nem homologação institucional |
| Isolamento institucional | **Não existe**: os dois papéis consultam todas as ocorrências do ambiente. Uso restrito ao contexto acadêmico com dados sintéticos |
| Frontend/BFF Next.js profissional | **BFF e interface mínima implementados como protótipo não homologado** (BFF-01.1 a BFF-01.5; [contrato](../contratos/bff-profissional-http.md)): infraestrutura OIDC, login Authorization Code com PKCE `S256`, callback profissional, sessões opacas, consulta de sessão, renovação de tokens, listagem autenticada de ocorrências pelo BFF e logout **local** (invalidação da sessão no BFF e cancelamento da transação OIDC identificável, sem revogação de tokens, sem RP-Initiated Logout e sem encerramento da sessão SSO do Keycloak) e, na BFF-01.5, a página `/profissional` (login por formulário nativo, callback com destino fixo `/profissional`, listagem paginada e logout local). Validado **somente** em testes automatizados e em um ensaio com Firefox headless e HTTPS local, com provedores OIDC e API sintéticos, **sem** login com o Keycloak real. **Pendentes**: homologação com o Keycloak real; habilitação e configuração do client (redirect URI exata e segredo) no Keycloak descartável; validação integrada com MFA, `acr` e papéis; HTTPS completo no ambiente definitivo; revogação de tokens e logout remoto (RP-Initiated Logout) com o Keycloak; funcionalidades profissionais posteriores (consulta por ID e painéis profissionais); autorização para exposição compartilhada ou uso operacional. O client do BFF permanece **desabilitado** no realm versionado (os testes da API o habilitam apenas no Keycloak descartável). O frontend e o BFF públicos de registro existem, sem autenticação |
| Reautenticação obrigatória no login profissional | **Implementada e validada em laboratório** (SEG-LOGOUT-A; [seção](#seg-logout-a--reautenticação-obrigatória-e-par-no-login-profissional)): todo novo login do BFF usa PAR com `prompt=login`, `max_age=0` e `acr_values=2`, e o callback exige `auth_time` dentro da janela da transação, cujo limite inferior inclusivo é o segundo de início. O client `pre-hospitalar-bff` exige PAR no realm versionado. Com a sessão SSO residual após o logout local, o Keycloak 26.8.1 descartável exigiu novamente senha e TOTP. A sessão SSO **não** é encerrada (RP-Initiated Logout adiado na SEG-LOGOUT-B-P e não implementado). Desde a SEG-LOGOUT-B-L, o logout local usa o CSRF da geração da interface e não expira cookies no navegador ([seção](#seg-logout-b-l--isolamento-do-logout-local-entre-sessões-concorrentes)) |
| Autoridade da sessão profissional por perfil de navegador | **Implementada** (SEG-LOGOUT-B-L-R1; [seção](#seg-logout-b-l-r1--autoridade-exclusiva-da-geração-vigente-por-perfil)): somente a geração vigente de cada perfil de navegador tem autoridade; a precedência é decidida no servidor no aceite do login após o PAR, independentemente da ordem de entrega dos cookies; leituras e escritas exigem o vínculo da sessão preparada pela interface. Validação: ver a seção |

Nada aqui comprova conformidade com a LGPD nem adequação a produção.

## Arquitetura de identidade

```text
Navegador ──► Next.js BFF (protótipo não homologado) ──► Keycloak (realm pre-hospitalar) ──► PostgreSQL de identidade
                   │
                   └── access token (aud=pre-hospitalar-api) ──► API Java (valida JWT via JWKS)
```

- O Keycloak é o provedor de identidade; a API apenas **valida** tokens (exercitado com um Keycloak real somente em testes; somente os dois `GET` de consulta de ocorrências exigem token e papel). O BFF profissional Next.js existe como protótipo validado com provedores OIDC sintéticos, sem login com o Keycloak real ([contrato](../contratos/bff-profissional-http.md)). Não há banco de usuários próprio nem login na API.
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
- Fluxo Browser `browser-mfa` (Etapa 5C): senha no nível 1 e senha mais TOTP no nível 2, com os mecanismos nativos de LoA do Keycloak (veja [MFA](#mfa-senha--totp)).

Esta é a configuração **versionada**. A Etapa 5A confirmou, por consulta administrativa somente leitura a um Keycloak real, que o realm importado mantém essas propriedades, e a Etapa 5C confirmou o fluxo `browser-mfa`. As alterações feitas pelas Etapas 5B e 5C (client BFF habilitado, usuários, papel atribuído e client de teste) existem **apenas** no Keycloak descartável dos testes e não alteram este arquivo (veja [Etapa 5B](#etapa-5b--tokens-reais-e-integração-com-a-api) e [Etapa 5C](#etapa-5c--mfa-com-totp-e-nível-de-autenticação-2)).

### Clients

| Client | Estado | Função |
| --- | --- | --- |
| `pre-hospitalar-api` | Habilitado | **Audience** dos access tokens e **namespace** dos papéis. Todos os fluxos desabilitados: sem Authorization Code, Implicit, password grant e service account; sem redirect URIs |
| `pre-hospitalar-bff` | **Desabilitado** | BFF profissional Next.js (protótipo não homologado): cliente confidencial, Authorization Code com PKCE `S256`, nível mínimo de autenticação 2 (`minimum.acr.value=2`), PAR obrigatório (`require.pushed.authorization.requests=true`, desde a SEG-LOGOUT-A), sem Implicit, sem password grant, sem service account, **redirect URIs vazias** |

Redirect URIs, web origins e logout URIs do BFF **não foram inventados** nem versionados no realm. O callback profissional já existe no protótipo (`/api/profissional/auth/callback`); a redirect URI exata, sem curingas (`<BFF_PUBLIC_ORIGIN>/api/profissional/auth/callback`), e os web origins serão registrados somente na homologação com o Keycloak real. O logout do BFF é somente local (BFF-01.4) e não usa o `end_session_endpoint`; por isso, nenhuma URI de logout (`post_logout_redirect_uri`) foi registrada. Elas dependem da avaliação do logout remoto na homologação.

**Segredos de client:** o JSON **não contém** `secret`. A Etapa 5B define um segredo sintético aleatório apenas no Keycloak descartável. **Não foi verificado** se o Keycloak gera automaticamente um segredo ao importar um client confidencial sem `secret`. Antes de habilitar o BFF, o segredo deverá ser confirmado ou gerado/rotacionado e disponibilizado por variável de ambiente ou gestor de segredos, sem versioná-lo.

**Login real de teste:** a Etapa 5B reutiliza o client `pre-hospitalar-bff` do realm importado, habilitado temporariamente em ambiente descartável, com redirect URI e segredo exclusivos do teste. Nenhum client adicional foi criado, e nenhuma dessas alterações faz parte do realm versionado. Como a Etapa 5B demonstrava o login apenas com senha, ela reduz, **somente no Keycloak descartável**, o `minimum.acr.value` desse client para `1`; o realm versionado mantém `2` (veja [Etapa 5C](#etapa-5c--mfa-com-totp-e-nível-de-autenticação-2)).

### Papéis

Client roles de `pre-hospitalar-api`: `CENTRAL` e `REGULADOR`.

- São papéis de **negócio**, não conferem acesso ao Admin Console do Keycloak.
- Não são atribuídos a nenhum usuário nem a papéis compostos/padrão.
- `fullScopeAllowed: false` nos dois clients e `clientScopeMappings` restringem o escopo do BFF a esses dois papéis; papéis administrativos ou de outros clients não devem entrar no access token. (Configuração e propriedade dos papéis confirmadas na Etapa 5A; nos tokens reais da Etapa 5B, `resource_access` continha apenas `pre-hospitalar-api`.)
- Semântica de `clientScopeMappings`, verificada no código-fonte do Keycloak 26.8.1: a **chave** do mapa é o client **dono das roles** e o campo `client` de cada entrada é o client que **recebe** o escopo. No import (`DefaultExportImportManager.createClientScopeMappings`), as roles são buscadas no client da chave (`clientModel.getRole(...)`) e aplicadas ao container devolvido por `getScopeContainerHavingScope`, que resolve o campo `client`. O export (`ExportUtils`) é simétrico. Por isso a chave aqui é `pre-hospitalar-api` e o `client` é `pre-hospitalar-bff`. Inverter os dois não falharia de forma visível: o import **criaria** `CENTRAL` e `REGULADOR` como roles do BFF (`clientModel.addRole`) e ampliaria o escopo da API.
- O conversor e a política RBAC da API consideram apenas `resource_access["pre-hospitalar-api"].roles`; essa política é aplicada aos dois `GET` de consulta de ocorrências (A4.1) e a nenhuma outra rota.

## Contrato JWT

| Item | Valor | Estado |
| --- | --- | --- |
| Algoritmo | `RS256` (`defaultSignatureAlgorithm` do realm e atributos do client BFF) | Configurado (5A); `RS256` observado em token real, com assinatura conferida pela chave pública do JWKS (5B) |
| Issuer | `http://<KEYCLOAK_HOSTNAME>:<KEYCLOAK_HOST_PORT>/realms/pre-hospitalar` (fixado via `KC_HOSTNAME`) | O Discovery devolve o issuer fixo, independentemente do `Host` da requisição (5A); `iss` do token real igual ao issuer configurado (5B). Nos testes, o host é `localhost` e a porta é dinâmica |
| JWKS | Fornecido pelo Keycloak em `<issuer>/protocol/openid-connect/certs` | Somente chaves públicas, com uma chave de assinatura `RS256` (5A); consultado pelo `NimbusJwtDecoder` de produção (5B). A resiliência a falhas foi testada com JWKS sintético (Etapa 4) |
| Audience | `pre-hospitalar-api`, por mapper **explícito** (`oidc-audience-mapper`) no client BFF, somente no access token | Configuração confirmada (5A); `aud` observado em token real (5B) |
| Authorized party | `pre-hospitalar-bff` (`azp`) | Observado em token real (5B) |
| Papéis | Client roles da API em `resource_access` | Observados com o escopo padrão `roles`: `["CENTRAL"]` para o usuário com o papel; ausentes para o usuário sem papel (5B) |
| `acr` | `"2"` após senha e TOTP no client BFF; `"1"` apenas com senha em um client de teste sem exigência de nível | Observado em tokens reais (5C). A claim vem do escopo nativo `acr` (`oidc-acr-mapper`); nenhum mapper fixo a define |
| Duração do access token | 300 s (cinco minutos), no realm e no client BFF | Configurada (5A); `exp - iat` = 300 s em token real (5B) |
| Access token × ID token | O ID token **não** é credencial para a API; o mapper de audience não é aplicado a ele | Configuração confirmada (5A); os testes da 5B **não** submeteram um ID token à API |

A API não emite JWT. O issuer varia com host e porta locais; a validação compara exatamente o issuer configurado. Valores dinâmicos observados nos testes (porta, `sub` e identificadores sintéticos) **não** são configuração permanente.

## MFA (senha + TOTP)

**Configurado no realm versionado e validado em teste (Etapa 5C):**

- Fluxo Browser `browser-mfa` (definido como `browserFlow` do realm), com os mecanismos **nativos** de LoA do Keycloak 26.8.1 (condição `conditional-level-of-authentication`):
    - nível **1**: usuário e senha (`auth-username-password-form`);
    - nível **2**: senha e TOTP obrigatório (`auth-otp-form`), com cadastro inicial do OTP quando o usuário ainda não o configurou (veja [pendências](#pendências-de-segurança-da-etapa-5c)).
- O client `pre-hospitalar-bff` exige nível mínimo **2** (`minimum.acr.value=2`) e permanece **desabilitado** no realm versionado.
- A claim `acr` é emitida pelo escopo nativo `acr` (`oidc-acr-mapper`). **Nenhum mapper fixo** atribui `acr=2` sem que o fluxo correspondente tenha sido cumprido; o único mapper próprio do client BFF é o de audience.
- Política OTP do realm: `totp`, `HmacSHA1`, 6 dígitos, período de 30 s e janela de tolerância (`otpPolicyLookAheadWindow`) igual a `1`. Os códigos TOTP e os segredos usados nos testes são **sintéticos**, gerados somente em `src/test` (`TotpDeTeste`); nenhum segredo TOTP ou credencial consta do realm versionado.

**Separação de responsabilidades:** o **Keycloak** decide qual autenticação é exigida e, só após cumpri-la, emite `acr`; a **API** apenas valida a assinatura e compara `acr` com o piso numérico configurado (`OIDC_MINIMUM_ACR`, que deve ser `>= 2`; veja [Correção 5C-R1](#correção-5c-r1--piso-operacional-de-acr-2)). Um `acr` aceito pela API só tem valor como evidência de MFA porque o fluxo do Keycloak foi comprovado; a API não verifica o TOTP.

**Observação histórica da Etapa 5B:** a autenticação apenas com senha produziu `acr` = `"1"`. Isso ocorreu porque, naquela etapa, o realm ainda não tinha o fluxo `browser-mfa`. A Etapa 5C substituiu esse comportamento no realm versionado: com o fluxo e o `minimum.acr.value=2` do client BFF, o login apenas com senha **não** produz authorization code (veja os cenários da [Etapa 5C](#etapa-5c--mfa-com-totp-e-nível-de-autenticação-2)).

**Não afirmado:** MFA **não está habilitado em produção**. Não há Keycloak implantado, o client BFF está desabilitado e o processo de ativação das contas profissionais não foi definido. Os cenários foram exercitados em containers descartáveis; não se declara ausência absoluta de caminhos de bypass, apenas a rejeição dos cenários listados na Etapa 5C.

## Provisionamento futuro (administrativo)

1. Criar o usuário no realm `pre-hospitalar` (sem autorregistro), com senha temporária.
2. Garantir que o cadastro inicial do TOTP ocorra de forma confiável (processo **ainda não definido**; veja [pendências](#pendências-de-segurança-da-etapa-5c)).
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
- **MFA validado somente em testes**: o fluxo `browser-mfa` existe no realm versionado e foi comprovado com Keycloak real descartável (Etapa 5C), mas não está habilitado operacionalmente (veja [MFA](#mfa-senha--totp) e [pendências da Etapa 5C](#pendências-de-segurança-da-etapa-5c)).
- Política de senha, eventos/auditoria e retenção não definidos.
- Redirect URIs e segredo do BFF reais dependem da homologação do protótipo com o Keycloak real; o client BFF permanece desabilitado no realm versionado.
- Não há fluxo profissional pronto para produção: o BFF e a interface profissional mínima são protótipos acadêmicos, exercitados com Keycloak 26.8.1 real apenas em laboratórios descartáveis (SEG-LOGOUT-A, SEG-LOGOUT-B-L e SEG-LOGOUT-B-L-R1) — isso não é homologação clínica, institucional ou operacional. Somente os dois `GET` de consulta de ocorrências e a avaliação manual por `REGULADOR` (REG-01.4.2) são autorizados por papel; o restante da cadeia protegida continua `denyAll`, e não há isolamento institucional.
- Os testes criptográficos com chaves e JWKS controlados foram feitos na Etapa 4; a conferência dos claims em tokens do Keycloak real foi feita na Etapa 5B (veja a seção correspondente).

## Etapa 3 — claims JWT e RBAC

Implementado na API (`seguranca/infrastructure/configuration`); detalhes e tabela de validadores no `README.md`, seção *Segurança HTTP da API*.

| Item | Estado |
| --- | --- |
| Validação de `iss`, `aud`, `exp` (obrigatória), `nbf` (quando presente), `iat`, `sub`, `azp`, `typ` e `acr` | Implementada; testada **isoladamente e em composição com relógio fixo** |
| Tolerância temporal | 60 s por padrão (`OIDC_CLOCK_SKEW`, máximo 5 min) |
| Conversão de `resource_access["pre-hospitalar-api"].roles` (`CENTRAL`, `REGULADOR`) | Implementada; estruturas inválidas resultam em nenhuma authority |
| Política `acessoConsultaOcorrencias` | Implementada; **não aplicada a nenhuma rota de produção nesta etapa** (aplicada depois, aos dois `GET` de ocorrências, na A4.1) |
| Endpoint de teste `POST /__test__/acesso-profissional` | Existe **somente em `src/test`** |
| Variáveis novas | `OIDC_AUTHORIZED_PARTY` e `OIDC_MINIMUM_ACR` (obrigatórias), `OIDC_CLOCK_SKEW` (opcional) |

Valores que dependiam de um token real foram conferidos na Etapa 5B: `azp` = `pre-hospitalar-bff`, cabeçalho JOSE `typ` = `JWT`, claim `typ` = `Bearer` no access token e `resource_access` com o papel esperado (veja [Etapa 5B](#etapa-5b--tokens-reais-e-integração-com-a-api)); o `acr` real foi conferido nas Etapas 5B (`"1"`, antes do fluxo `browser-mfa`) e 5C (`"2"`). O ID token **não** foi submetido à API pelos testes; sua recusa (`typ` = `ID`) segue verificada apenas com tokens sintéticos.

### Limitação de MFA (`acr`)

- A API apenas compara `acr` com um nível numérico mínimo (`OIDC_MINIMUM_ACR`). Nomes de nível não numéricos são recusados porque nenhum mapeamento de nomes de ACR foi aprovado. Desde a correção 5C-R1, a **configuração operacional** exige valor `>= 2` (veja [Correção 5C-R1](#correção-5c-r1--piso-operacional-de-acr-2)); o construtor de `SegurancaJwtProperties` ainda admite `>= 1` para permitir políticas sintéticas nos testes.
- Um token com `acr` aceito só evidencia segundo fator porque o fluxo `browser-mfa` do Keycloak associa o nível 2 a senha e TOTP, comprovado na Etapa 5C. A API não verifica o TOTP.
- Os testes desta etapa e da Etapa 4 com `acr` ausente, não numérico, `0` ou `1` usam tokens **sintéticos** e a política de teste vigente; a rejeição de `acr=1` com token real é tratada na Etapa 5C.

### Fora de escopo e riscos remanescentes

- RBAC **não** é isolamento por instituição, central ou unidade.
- Nenhum endpoint `GET` havia sido criado nesta etapa (os dois `GET` de ocorrências vieram na A4.1), e não há auditoria de acessos.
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

> **Contexto histórico.** Esta seção descreve a Etapa 5B no momento em que foi concluída: realm sem fluxo `browser-mfa` e política de teste com nível mínimo `1`. A Etapa 5C e a correção 5C-R1 alteraram esse cenário: o realm versionado exige nível 2 e a configuração operacional exige `OIDC_MINIMUM_ACR >= 2`. Na classe atual, o nível `1` só aparece como decoder e variantes **sintéticos** de teste e o `minimum.acr.value` do client BFF é reduzido a `1` apenas no Keycloak descartável. Nenhum deles é a política operacional.

**Fluxo:** Authorization Code com PKCE `S256`. O teste (`FluxoAuthorizationCodePkce`) usa um cliente HTTP, **sem navegador**, que abre o formulário de login, autentica um usuário sintético, valida o `state`, captura o código no redirecionamento e o troca por um access token com `code_verifier` e o segredo do client confidencial.

**Lado da API:** `@WebMvcTest` (MockMvc) com as cadeias de `SegurancaHttpConfiguration`, o `NimbusJwtDecoder` de produção, os validadores e o conversor de papéis de produção, **sem simulação** (verificado no teste). O issuer, o JWKS, a audience e o `azp` são obtidos do Keycloak descartável. A configuração principal dos testes exige ACR mínimo `2`; a comparação com mínimo `1` utiliza um decoder com política sintética exclusivo dos testes. A autorização é exercitada em um endpoint **exclusivo de teste** (`POST /__test__/acesso-profissional`, definido em `src/test`).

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

A rota de teste autorizada **não** é uma rota operacional. À época desta etapa, nenhum endpoint profissional de produção havia sido liberado nem `GET` profissional publicado; os dois `GET` de ocorrências vieram na A4.1 e foram validados com tokens reais na [A4.2](#etapa-a42--consultas-protegidas-com-tokens-reais-do-keycloak).

### Header `WWW-Authenticate` por tipo de resposta

O comportamento **não é uniforme** e depende de quem trata a resposta:

| Resposta | Tratada por | `WWW-Authenticate` | Evidência |
| --- | --- | --- | --- |
| `401` sem credencial | `BearerEntryPointSemDetalhes` (entry point customizado) | `Bearer` | Testado |
| `401` com token inválido | `BearerEntryPointSemDetalhes` | `Bearer error="invalid_token"`, sem `error_description`, `error_uri` nem `resource_metadata` | Testado. O código `invalid_request` também é tratado pelo entry point, mas não há teste dedicado |
| `401` em `/.well-known/**` | `HttpStatusEntryPoint` (cadeia 0) | Ausente | Testado (HTTP real) |
| `503` por indisponibilidade do JWKS | `BearerEntryPointSemDetalhes` | Ausente, sem corpo | Testado |
| `403` com token válido e sem papel autorizado | `BearerTokenAccessDeniedHandler`, padrão do Spring Security 7.1.1 registrado pelo Resource Server (a API não define `AccessDeniedHandler` próprio) | Segundo o código-fonte inspecionado: `Bearer error="insufficient_scope"` com `error_description` e `error_uri` fixos do Spring, sem dados do token | Status, `Cache-Control: no-store`, ausência de `Set-Cookie` e corpo vazio são testados. **Nenhum teste verifica o valor do header no `403`** |

O `POST` público de ocorrências não emite o header (testado). Não se deve afirmar que todo `403` tenha `WWW-Authenticate` vazio, nem que o header nunca contenha descrição de erro.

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

- `acr=1` não comprova MFA (veja [MFA](#mfa-senha--totp)); o fluxo com TOTP foi comprovado na [Etapa 5C](#etapa-5c--mfa-com-totp-e-nível-de-autenticação-2).
- A API não foi iniciada em servidor HTTP real nestes testes (MockMvc).
- Usuários, credenciais, segredo, redirect URI e habilitação do BFF são **exclusivos dos testes** e não existem no realm versionado.
- Não foram exercitados: logout, refresh token, expiração real de token (a expiração foi simulada por relógio adiantado) e rotação de chaves do Keycloak real.

## Etapa 5C — MFA com TOTP e nível de autenticação 2

Classes: `KeycloakRealmImportacaoRealTest` (configuração do realm importado, somente leitura), `SegurancaMfaTotpKeycloakHttpTest` (login real, tokens e HTTP) e `TotpDeTeste`/`TotpDeTesteTest` (gerador de códigos **sintéticos**, em `src/test`). Keycloak 26.8.1 e PostgreSQL 17.11 em containers descartáveis; o `infra/compose.oidc.yaml` **não** é executado. O fluxo de login usa Authorization Code com PKCE `S256` por cliente HTTP, **sem navegador**. Resultados informados no commit `49700f8`.

### Configuração versionada comprovada

| Item | Evidência |
| --- | --- |
| Fluxo Browser | `browserFlow` = `browser-mfa`; sequência verificada: cookie SSO (`ALTERNATIVE`) ou subfluxo de formulários (`ALTERNATIVE`), com nível 1 (LoA 1 + `auth-username-password-form`) e nível 2 (LoA 2 + `auth-otp-form`), ambos `CONDITIONAL` e nessa ordem |
| ACR → LoA | Condições `conditional-level-of-authentication` com `loa-condition-level` `1` e `2` (mecanismo nativo do Keycloak) |
| Client BFF | `minimum.acr.value` = `2` e `enabled` = `false` (permanece desabilitado no realm versionado) |
| Origem de `acr` | Escopo `acr` com o mapper nativo `oidc-acr-mapper` (claim no access token); o client BFF não define mapper fixo além do de audience |
| Política OTP | `totp`, `HmacSHA1`, 6 dígitos, período 30 s, `otpPolicyLookAheadWindow` = 1 |

### Cenários validados

Todos os cenários abaixo são **testes automatizados** com Keycloak real descartável. Nenhum comportamento é registrado aqui com base apenas em exploração manual.

| Cenário | Resultado |
| --- | --- |
| Senha e TOTP válido no client BFF | Authorization code emitido; access token com `acr=2`; `iss`, `aud` e `azp` conforme a política |
| Login apenas com senha em client de teste sem exigência de nível (`cliente-loa1-teste`, criado só no Keycloak descartável) | `acr=1`; a API com política de nível 2 responde `401`. Com uma política sintética de nível mínimo 1, o token passa da autenticação (resposta `403`, sem `invalid_token`) |
| Usuário sem TOTP configurado | O Keycloak apresenta o cadastro de OTP; o authorization code só é emitido após um código válido de cadastro (`acr=2`); no login seguinte, o OTP cadastrado passa a ser exigido |
| TOTP incorreto, ausente ou expirado | O fluxo não avança; o código correto fornecido em seguida é aceito |
| Reutilização de um código TOTP já consumido | Rejeitada em outra autenticação |
| Falhas repetidas de TOTP | Acionam o bloqueio temporário; mesmo o código correto depois não gera authorization code |
| Autenticação interrompida antes do segundo fator (com e sem OTP configurado) | Não cria sessão reutilizável: `prompt=none` resulta em `login_required` e um novo fluxo volta ao login |
| Sessão SSO que alcançou apenas o nível 1 solicitando o nível 2 | O OTP é exigido; após o código válido, `acr=2` |
| Sessão SSO que alcançou o nível 2 | Reutilizada sem novo TOTP, mantendo `acr=2` (inclusive com `acr_values=1`) |
| Sem `acr_values`, `acr_values=1`, `acr_values=2` e `claims` com `acr=1` não essencial | Em todos, a senha não basta: o TOTP é exigido e o token sai com `acr=2` |
| Password grant (com TOTP) e Client Credentials no BFF | Rejeitados com `unauthorized_client` (`400` e `401`), sem `access_token` |
| Token real `acr=2` com `CENTRAL` | `204` no endpoint de teste |
| Token real `acr=2` sem papel autorizado | `403` |
| Token ausente, com assinatura adulterada, payload `acr=2` sobre assinatura de token `acr=1`, sem assinatura ou malformado | `401` com `invalid_token` (ou desafio `Bearer` quando ausente) |
| Política com issuer, audience, `azp` ou nível mínimo incompatíveis, ou relógio adiantado (+10 min) | `401`; a variante de controle devolve `204` |

Observações:

- Os resultados protegidos (`204`, `403`, `401`) foram observados em **endpoints exclusivos de teste** (`src/test`). Nenhum endpoint profissional de produção foi liberado.
- `acr` ausente ou inválido gera `401` em testes com tokens **sintéticos** (Etapas 3 e 4), não com tokens do Keycloak real.
- A expiração é simulada por relógio adiantado; a expiração real de um token do Keycloak não foi exercitada.
- Não se declara ausência absoluta de bypass: apenas os cenários acima têm evidência. Logout, refresh token e rotação de chaves seguem sem teste.

### Pendências de segurança da Etapa 5C

- **Provisionamento inicial de TOTP.** Uma conta sem OTP que se autentica apenas com senha pode cadastrar o segundo fator no primeiro acesso (comportamento confirmado no teste acima). O processo de ativação das contas profissionais deverá garantir que esse cadastro ocorra de forma confiável. O cadastro inicial **não** deve ser considerado totalmente seguro enquanto esse processo não for definido e validado. A sequência técnica de ativação foi caracterizada posteriormente na [Etapa 5D-A2](#etapa-5d-a2--ativação-inicial-de-conta-sintética), sem que isso defina ou valide o processo institucional.
- **Validade do nível de autenticação.** Ambas as condições de LoA usam `loa-max-age` = `36000` (10 horas). Esse valor influencia por quanto tempo o nível alcançado na sessão SSO pode ser reutilizado sem novo TOTP; **não** é a duração do access token (300 s). O prazo deve ser avaliado conforme os requisitos de segurança e **não foi alterado** nesta etapa.
- **Fluxo Browser.** O fluxo `browser-mfa` não inclui os autenticadores `IdentityProviderRedirector` e `Organization` do fluxo Browser padrão. Se integrações futuras (provedores de identidade externos, organizações) dependerem deles, será necessário avaliá-los.
- Permanecem as demais pendências: produção, homologação, gerenciamento de contas, BFF e frontend (veja [Limitações e pendências](#limitações-e-pendências)).

## Correção 5C-R1 — piso operacional de ACR 2

Commit `746a099`. A Etapa 5C deixava o nível mínimo configurável com `OIDC_MINIMUM_ACR` a partir de `1`, o que permitiria iniciar a API aceitando `acr=1` (apenas senha). A correção impõe o piso na **configuração operacional**:

| Item | Comportamento |
| --- | --- |
| `OIDC_MINIMUM_ACR` | Continua **obrigatória**, sem valor padrão |
| Piso | Valor numérico inteiro `>= 2` |
| Rejeitados | `1`, `0`, negativos, valores não numéricos ou inválidos (`alto`, `2.5`, `99999999999`) e ausência da propriedade: a API **não inicia** |
| Aceitos nos testes | `2` e `3` |
| Mecanismo | `PisoDeAcrOperacionalValidator`, registrado como validador de propriedades de configuração (`configurationPropertiesValidator`) e executado durante o *binding* das propriedades pelo Spring Boot (falha na inicialização do contexto) |
| Mensagem de falha | Indica a propriedade `app.security.jwt.minimum-acr` e o piso (`maior ou igual a 2`) |

Não utilizar `OIDC_MINIMUM_ACR=1`: esse valor equivale a aceitar autenticação apenas com senha.

**Políticas operacional e sintéticas.** O construtor de `SegurancaJwtProperties` ainda admite mínimo `1` **intencionalmente**, para que os testes construam políticas sintéticas (por exemplo, o decoder de nível 1 da Etapa 5B e a variante de client sem exigência de ACR). A validação do piso é aplicada pelo Spring ao processar `SegurancaJwtProperties` no contexto, inclusive quando registrada como `@Bean` de teste. Instâncias construídas diretamente com `new` fora desse processamento preservam apenas a validação do construtor. Os resultados dessas variantes não representam a política operacional. A configuração de testes (`src/test/resources/config/application.yaml`) usa `minimum-acr: 2`.

Evidências: testes de `SegurancaJwtConfiguration` (falha de inicialização para `1`, `0`, `-1`, `alto`, `2.5` e `99999999999`; inicialização com `2` e `3`; mensagem de falha) e adaptação dos testes com Keycloak real (a política operacional dos testes passou a `2`).

**Valor de `OIDC_MINIMUM_ACR` por ambiente:** este documento não define valores para homologação ou produção. A API exige o piso 2; a coerência com o fluxo do Keycloak implantado deverá ser confirmada quando o ambiente existir.

## Etapa 5D-A1 — provisionamento profissional sintético

Classe `SegurancaProvisionamentoProfissionalKeycloakHttpTest` (7 testes; commit `284c3c5`). Keycloak 26.8.1 e PostgreSQL 17.11 descartáveis; API validada por MockMvc com as cadeias de produção e o endpoint **exclusivo de teste** (`POST /__test__/acesso-profissional`). Todos os cenários são **testes automatizados** com contas **sintéticas**; a concessão de papel é uma operação administrativa **simulada** pelo próprio teste (`add-roles` via `kcadm`), e não um processo institucional.

| Cenário | Resultado |
| --- | --- |
| Conta nova, sem concessão | Sem grupos nem papéis do client `pre-hospitalar-api` (diretos ou efetivos) nem do `realm-management`; ninguém no realm possui `CENTRAL` ou `REGULADOR` |
| Conta criada pelo caminho administrativo padrão | Recebe apenas o papel default do realm; nenhum papel profissional |
| Conta autenticada com senha e TOTP (`acr=2`), sem papel | Token real válido (`RS256`, assinatura conferida no JWKS, `iss`, `aud`, `azp` corretos), sem `roles` do client da API e sem authorities profissionais; endpoint de teste responde `403` |
| Concessão administrativa simulada de `CENTRAL` | Somente `CENTRAL`, somente ao usuário esperado; `REGULADOR` e papéis do `realm-management` não são concedidos; a conta de controle não é afetada |
| Token emitido **antes** da concessão | Não ganha o papel retroativamente; continua `403` |
| Novo token emitido **depois** da concessão | `acr=2`, mesmo `sub`, `resource_access` somente com `pre-hospitalar-api` e `roles` = `["CENTRAL"]`; endpoint de teste responde `204` |
| Conta de controle sem concessão | `acr=2`, sem papel; `403` |

Observação: nesta etapa, as contas de teste foram criadas com senha definitiva e credencial TOTP **importada** pelo teste. A ativação inicial real pelos formulários do Keycloak é o objeto da Etapa 5D-A2.

**Limites:** não existe aprovação institucional automatizada; o endpoint `204`/`403` é de teste e nenhuma rota profissional de produção foi liberada (`denyAll`); o BFF versionado permanece desabilitado.

## Etapa 5D-A2 — ativação inicial de conta sintética

Classe `SegurancaAtivacaoInicialKeycloakHttpTest` (9 testes na suíte, contando os casos parametrizados; commit `b7514b0`). O total informado passou de 1.461 para **1.471**. Os formulários reais do Keycloak são percorridos por cliente HTTP, sem navegador. Os resultados são **testes automatizados** com contas sintéticas, não um processo institucional.

| Cenário | Resultado |
| --- | --- |
| Criação administrativa da conta com senha temporária | Sem papéis, sem grupos, sem TOTP; credencial `password` e ação obrigatória `UPDATE_PASSWORD` pendente |
| Ordem das ações obrigatórias no realm | `CONFIGURE_TOTP` tem prioridade menor (executa antes) que `UPDATE_PASSWORD` |
| Primeiro acesso no **client BFF** (nível 2), com e sem `CONFIGURE_TOTP` atribuído explicitamente | Senha temporária → **configuração de TOTP** → **troca obrigatória de senha** → authorization code. Código TOTP inválido e confirmação de senha divergente não concluem a etapa. Token com `acr=2`, sem papel profissional; endpoint de teste responde `403` |
| Após a ativação | A senha temporária deixa de valer; novo login com a nova senha exige o TOTP cadastrado e emite `acr=2` |
| Sequência inversa (senha primeiro, TOTP depois) | Demonstrada **somente** com um client descartável de nível 1: a primeira fase emite `acr=1`, e o login seguinte no BFF ainda exige o TOTP, resultando em `acr=2` sem papel (`403`). Esse client existe apenas no Keycloak descartável e **não** é a política operacional |
| Senha inicial inválida | Não avança para as ações obrigatórias nem consome a troca pendente |
| Ações obrigatórias pendentes (na etapa do TOTP e na da troca de senha) | Não são contornadas por `prompt=none` (`login_required`), `acr_values=1` nem pela reutilização da sessão interrompida; nenhum authorization code é emitido |
| Concessão administrativa posterior de `CENTRAL` | O token emitido antes continua `403`; o emitido depois traz `CENTRAL` e recebe `204` no endpoint de teste |

**Limites preservados (Etapas 5D-A1 e 5D-A2):**

- Nenhum teste prova um processo institucional de ativação ou de aprovação de contas; **não existe aprovação institucional automatizada**, e o provisionamento operacional de contas profissionais **não está concluído**.
- A **recuperação e a substituição seguras de TOTP** (por exemplo, perda do dispositivo) permanecem **pendentes**.
- Os JWTs emitidos **não** têm revogação imediata por usuário: um token permanece válido até `exp` (300 s no realm).
- O BFF versionado permanece **desabilitado**, as rotas profissionais de produção continuam bloqueadas por `denyAll` e o `POST` público de ocorrências permanece independente do JWKS.
- O protótipo **não** está pronto para operação profissional real.

## Etapa A4.2 — consultas protegidas com tokens reais do Keycloak

Classe `ConsultaOcorrenciasKeycloakRealIntegrationTest` (16 casos, contando os parametrizados). Resultado informado: regressão completa com **1.638 testes aprovados**, sem falhas, erros ou ignorados. Contrato HTTP e papéis: [`../contratos/consulta-ocorrencias-http.md`](../contratos/consulta-ocorrencias-http.md).

**Montagem.** Servidor real (`@SpringBootTest` em porta aleatória, `127.0.0.1`) com a cadeia de segurança de produção, o `NimbusJwtDecoder` de produção (verificado como não simulado) e política com `acr` mínimo `2`. O Keycloak 26.8.1 e o PostgreSQL 17.11 de identidade são descartáveis (Testcontainers), e a aplicação usa PostgreSQL 17 descartável com as verificações de isolamento de `TestcontainersConfiguration`. Issuer, JWKS, audiência e `azp` vêm do Keycloak descartável.

**Obtenção dos tokens.** Authorization Code com PKCE `S256`, por cliente HTTP e **sem navegador**, no client BFF habilitado temporariamente **somente** no Keycloak descartável. Contas sintéticas: uma com `CENTRAL`, uma com `REGULADOR` e uma sem papel, todas com senha e TOTP sintético (`acr=2`). Uma conta `CENTRAL` adicional autentica somente com senha, depois de o `minimum.acr.value` do client BFF ser reduzido a `1` **apenas** no Keycloak descartável, para obter um token real com `acr=1`. O realm versionado não é modificado.

**Origem dos papéis.** Os papéis vêm exclusivamente de `resource_access.pre-hospitalar-api.roles` do access token, conforme o conversor existente. O teste confere `acr=2`, `azp=pre-hospitalar-bff`, issuer, audiência e a lista de papéis esperada em cada token.

| Cenário | Resultado |
| --- | --- |
| Token real `CENTRAL` com `acr=2` em `GET /api/v1/ocorrencias` | `200`, `Cache-Control: no-store`, sem `Set-Cookie`; apenas `id`, `status` e `registradaEm` por item, ordenados do mais recente ao mais antigo, sem descrição, telefone nem localização |
| Token real `REGULADOR` com `acr=2` em `GET /api/v1/ocorrencias/{id}` | `200`, `no-store`, sem `Set-Cookie`; exatamente os seis campos aprovados |
| `CENTRAL` no detalhe e `REGULADOR` na listagem | `200` nos dois casos |
| Conta autenticada com MFA, sem papel autorizado, nas duas rotas | `403`, corpo vazio, `no-store`, sem `Set-Cookie` |
| Token real com papel `CENTRAL` e `acr=1`, nas duas rotas | `401`, `WWW-Authenticate: Bearer error="invalid_token"`, corpo vazio; as demais claims esperadas estão corretas, e a rejeição se deve ao nível |
| Token ausente, nas duas rotas | `401`, `WWW-Authenticate: Bearer`, corpo vazio, `no-store` |
| Token real com assinatura adulterada, nas duas rotas | `401`, `invalid_token`, corpo vazio |
| `PUT`, `PATCH` e `DELETE` nas duas rotas, `POST` em `/{id}`, `GET` em `/{id}/pre-avaliacao`, `/api/v1/outra-rota` e `/actuator/health`, com `CENTRAL` e `REGULADOR` com `acr=2` | `403`; o banco não é alterado |
| Consultas com tokens reais | Não alteram o banco (contagem de linhas preservada) |
| `POST /api/v1/ocorrencias` sem token | `201`; a ocorrência criada é consultável com token real `REGULADOR`, e a listagem com `CENTRAL` reflete o total |

**Limites.**

- É validação **acadêmica**, com Keycloak descartável e dados sintéticos; **não** é homologação institucional, e o sistema **não** está operacionalmente integrado ao SAMU nem a outra instituição.
- O BFF profissional **não** foi implementado: o fluxo foi exercitado por cliente HTTP de teste, sem navegador, e o client BFF permanece desabilitado no realm versionado.
- **Não existe isolamento institucional**: os dois papéis consultam todas as ocorrências do ambiente.
- Não foram exercitados logout, refresh token, expiração real de token nem rotação de chaves do Keycloak real. Um token continua válido até `exp` (300 s), sem revogação imediata.
- O MFA **não** está habilitado operacionalmente, e o processo institucional de ativação de contas, a recuperação de TOTP e a aprovação de papéis permanecem indefinidos (veja as Etapas 5C, 5D-A1 e 5D-A2).

## SEG-LOGOUT-A — reautenticação obrigatória e PAR no login profissional

**Problema.** O logout do BFF é local (BFF-01.4): invalida a sessão opaca e, até a SEG-LOGOUT-B-L, também expirava os cookies, mas não encerra a sessão SSO do Keycloak. O login usava `acr_values=2` sem exigir autenticação recente; com a sessão SSO de nível 2 ainda válida (`loa-max-age` de 10 horas, veja [pendências da Etapa 5C](#pendências-de-segurança-da-etapa-5c)), o Keycloak emitia novo código sem senha nem TOTP, e uma nova sessão do BFF era criada silenciosamente (reentrada comprovada na REG-01-D).

**Solução implementada** (detalhes no [contrato do BFF](../contratos/bff-profissional-http.md), seção 1, "Autenticação recente e PAR"):

- **PAR (RFC 9126).** O BFF envia os parâmetros de autorização diretamente ao `pushed_authorization_request_endpoint`, autenticando o client confidencial; o navegador recebe somente `client_id` e `request_uri`. A descoberta exige que o endpoint PAR anunciado seja exatamente a rota canônica `<issuer>/protocol/openid-connect/ext/par/request` em HTTPS, sem credenciais embutidas, query ou fragmento (SEG-LOGOUT-A-R1). Essa rota foi confirmada contra um Keycloak 26.8.1 real com o realm versionado (`KeycloakRealmImportacaoRealTest.discoveryAnunciaOEndpointParNaRotaCanonicaSobOIssuer`). Falhas do PAR resultam em `503 PROVEDOR_INDISPONIVEL`, **sem fallback** para a autorização comum.
- **Autenticação recente.** A solicitação inclui `prompt=login` e `max_age=0`, além de `acr_values=2`. O ACR mínimo, o fluxo `browser-mfa` e o TOTP não foram alterados.
- **`auth_time`.** O instante de início é guardado na transação OIDC; o callback recusa ID token sem `auth_time`, com tipo inválido, anterior ao segundo de início da transação, mais de 5 s no futuro ou posterior ao prazo da transação. A verificação é do BFF; o `maxAge` do `openid-client` não é usado porque não se vincula à transação.
- **Exigência no provedor.** `require.pushed.authorization.requests=true` foi versionado **somente** no client `pre-hospitalar-bff` (que continua desabilitado no arquivo). A discovery do Keycloak continua anunciando `require_pushed_authorization_requests=false`, pois a exigência é por client. Ambientes que não importam o realm devem configurar o atributo manualmente (*Clients → pre-hospitalar-bff → Advanced → Pushed authorization request required*).

**Realms já existentes e configuração coordenada (SEG-LOGOUT-A-R1).** Alterar `infra/keycloak/pre-hospitalar-realm.json` **não** aplica a exigência de PAR a um realm persistente já importado: o `--import-realm` ignora realms existentes (veja [Importação do realm e volumes](#importação-do-realm-e-volumes)). A atualização de um realm existente segue o procedimento oficial (Admin Console ou Admin API, após backup), e **não** foi executada em nenhum ambiente persistente nesta etapa. BFF e Keycloak precisam ser configurados de forma coordenada: o BFF usa PAR incondicionalmente e falha com `503 PROVEDOR_INDISPONIVEL` se o provedor não anunciar o endpoint; se o client não exigir PAR, o BFF continua funcionando, mas o Keycloak aceitaria solicitações de autorização comuns montadas fora do BFF, e a proteção contra reaproveitamento da sessão SSO passaria a depender somente da validação de `auth_time` no callback.

**Compatibilidade dos consumidores Java (SEG-LOGOUT-A-R1).** A exigência de PAR no client `pre-hospitalar-bff` quebrou os testes de integração Java que iniciavam a autorização diretamente nesse client: o Keycloak passou a responder `invalid_request` antes de avaliar PKCE. A correção ficou **restrita aos testes** (`src/test`); nenhum código Java de produção foi alterado.

- O helper `FluxoAuthorizationCodePkce` passou a iniciar a autorização por PAR autenticado (`client_secret_basic`) quando o client é o `pre-hospitalar-bff`, usando o `request_uri` devolvido pelo Keycloak e exigindo `expires_in` útil. Authorization Code, PKCE `S256`, `state`, `nonce`, parâmetros de ACR, fluxos de MFA, primeiro acesso, cookies de sessão e a troca do código permanecem inalterados. **Não há fallback** para autorização comum, e a exigência de PAR não foi desabilitada em nenhum teste.
- Os clients sintéticos de controle criados pelos próprios testes (por exemplo, os de nível 1 e os sem exigência de ACR) **não** exigem PAR e continuam usando a autorização direta, o que preserva o contraste entre os cenários.
- Os negativos de PAR e de PKCE passaram a ser independentes em `SegurancaTokensReaisKeycloakHttpTest`: (a) autorização direta com PKCE `S256` válido é recusada com `invalid_request` e a descrição `Pushed Authorization Request is only allowed.`; (b) solicitações PAR autenticadas sem `code_challenge_method`, sem `code_challenge`, com `code_challenge` malformado e com `plain` são recusadas pelo endpoint PAR com `400` e descrições distintas, demonstrando que os demais pré-requisitos estavam satisfeitos; (c) o controle positivo, com os mesmos parâmetros e PKCE `S256` válido, recebe `201`, `request_uri` com o prefixo `urn:ietf:params:oauth:request_uri:` e conduz ao formulário de login. Nenhum caso se apoia apenas no código genérico `invalid_request`.
- `KeycloakRealmImportacaoRealTest` passou a confirmar, no realm importado, que a exigência de PAR existe no `pre-hospitalar-bff`, que nenhum outro client do realm a possui e que os demais atributos de segurança do client foram preservados.

**Validação com Keycloak real** (laboratório descartável `int01-seglogouta-20261126t165724z-24786ed6`: Compose INT-01 exclusivo, PostgreSQL em `tmpfs`, loopback, CA própria, realm versionado importado com o tema profissional, BFF e API de cópia isolada, navegador headless com perfis temporários; contas sintéticas CENTRAL e REGULADOR com senha e TOTP):

| Cenário | Resultado observado |
| --- | --- |
| Configuração importada | `require.pushed.authorization.requests=true` somente no `pre-hospitalar-bff`; PKCE `S256` e `minimum.acr.value=2` preservados |
| Login, logout local e novo acesso com SSO residual | Login com senha e TOTP; logout `204`; `/auth/sessao` e listagem `401`; 1 sessão SSO ativa no Keycloak e cookies `KEYCLOAK_IDENTITY`/`KEYCLOAK_SESSION` presentes; novo acesso apresentou "Please re-authenticate to continue" (senha), depois TOTP; nenhum cookie de sessão do BFF antes do TOTP; sessão criada somente após o TOTP |
| Autorização comum sem PAR, com SSO ativo (com e sem `prompt=none`) | Recusada: retorno ao callback com `error`, sem `code`; nenhuma sessão |
| `request_uri` removido da URL | Recusado, sem `code` |
| `prompt=none`, `max_age=86400` e `acr_values=1` acrescentados no navegador | Ignorados: reautenticação por senha e, depois, TOTP; nenhuma sessão sem o TOTP |
| `redirect_uri`, `state` e `scope` conflitantes na URL de autorização (cenário B2) | O Keycloak apresentou o formulário de senha ("Please re-authenticate to continue"), sem redirecionamento externo até esse ponto, sem `code` e sem cookie de sessão do BFF. O cenário **não prosseguiu até o callback**: não foi observado retorno com o `state` original nem retorno na `redirect_uri` do PAR. Não há evidência experimental sobre o tratamento de `response_mode`; qualquer garantia sobre esses parâmetros decorre do código e dos testes, não deste ensaio |
| `claims` acrescentado; `prompt`/`max_age` vazios; `request_uri` forjado | Página de erro do Keycloak, sem `code` |
| PAR sem autenticação do client ou com segredo incorreto | `401`; PAR autenticado com `redirect_uri` divergente ou sem PKCE: `400` |
| Troca de identidade (CENTRAL → REGULADOR no mesmo navegador) | Botão nativo "reiniciar login" do Keycloak; senha e TOTP do REGULADOR exigidos; a sessão SSO da CENTRAL foi encerrada pelo Keycloak nesse navegador |
| Papéis | CENTRAL: listagem e detalhe `200` (`podeAvaliar=false`), avaliação `403 ACESSO_NEGADO`; REGULADOR: listagem, detalhe (`podeAvaliar=true`) e avaliação `200` |
| Keycloak parado | Consulta com sessão vigente `200`; logout local `204`; login `503 PROVEDOR_INDISPONIVEL` sem navegação ao provedor; após o restabelecimento, login com senha e TOTP |
| BFF reiniciado | Cookie anterior `401`; novo login com senha e TOTP, com o SSO ainda ativo |

**Observações e limites.**

- **Reutilização do `request_uri`.** O que foi observado: o Keycloak 26.8.1 aceitou **abrir** o mesmo `request_uri` mais de uma vez dentro da validade (60 s), inclusive em outro perfil de navegador, e apresentou o formulário de senha em cada abertura. Os ensaios de reutilização **não concluíram senha e TOTP** nessas aberturas; portanto não há comprovação experimental de conclusão cruzada entre navegadores nem do resultado da autorização após a reabertura. A garantia de consumo da transação (o `code` só é aceito pelo BFF com o cookie e o `state` da transação original, de uso único) é atribuída ao código e aos testes automatizados correspondentes, não a esses ensaios. Não há vínculo criptográfico entre o `request_uri` e o navegador que iniciou a autenticação: essa garantia **não** foi comprovada, e a proteção efetiva vem do cookie e do `state` da transação.
- **Reautenticação completa com SSO residual.** A comprovação de senha e TOTP exigidos novamente com SSO residual ativo vem da validação complementar SEG-LOGOUT-A-R1-I (cenário I-04 e fase 1b): novo desafio de senha, novo desafio de TOTP, sessão do BFF ausente (`401 SESSAO_AUSENTE`, consultada por segunda aba) durante os dois desafios e sessão estabelecida (`200`) somente após o TOTP completo.
- **Divergência de relógios.** A verificação de `auth_time` compara o relógio do provedor (que emite `auth_time`) com o do BFF (que registra o início da transação). Diferença entre os relógios pode causar `401 AUTENTICACAO_REJEITADA` mesmo após autenticação válida, em especial com o relógio do provedor **atrasado** em relação ao BFF (`auth_time` anterior ao segundo de início). Os limites implementados foram preservados (sem tolerância para o passado; 5 s para o futuro).
- A sessão SSO continua ativa no provedor após o logout local, até expirar ou ser encerrada por outro meio; o encerramento remoto (RP-Initiated Logout) foi adiado e não foi implementado (seção SEG-LOGOUT-B-L).
- `acr=2` e `auth_time` recente não comprovam isoladamente senha e TOTP; a comprovação vem do fluxo do Keycloak observado no laboratório.
- A verificação estática `infra/int01/validar-estatico.sh` (item 14, "realm intacto") reportou falha enquanto a alteração do realm versionado não estava no `HEAD`. Com o commit funcional da SEG-LOGOUT-A (`bd41875`), o comando equivalente do item 14 (`git diff --quiet HEAD -- infra/compose.yaml infra/compose.oidc.yaml infra/keycloak infra/.env.example`) passou a retornar sem diferença; o script não foi modificado nem reexecutado nesta correção documental.

## SEG-LOGOUT-B-L — isolamento do logout local entre sessões concorrentes

**Decisão.** O planejamento SEG-LOGOUT-B-P identificou impedimentos ao RP-Initiated Logout com o Keycloak 26.8.1 (seleção da sessão SSO após o despacho do encerramento remoto) e ao vínculo da interface profissional com sua sessão de origem. O encerramento remoto foi **adiado**: não há `end_session_endpoint`, `id_token_hint`, armazenamento adicional do ID token, rota nem feature flag de logout remoto. A sessão SSO do Keycloak pode continuar ativa após o logout local; todo novo login continua exigindo senha e TOTP (SEG-LOGOUT-A: PAR, `prompt=login`, `max_age=0`, ACR 2, PKCE S256, `state`, `nonce` e `auth_time`), sem alteração no realm nem no código Java.

**B-L-01 — logout vinculado à geração da interface.** A interface obtinha o CSRF por `GET /auth/csrf` no clique; com a sessão B estabelecida por outra aba, uma interface ainda apresentada para A obtinha o CSRF de B e encerrava B. O logout passou a usar o CSRF obtido pela listagem da geração apresentada (o mesmo vínculo da avaliação), capturado antes de avançar a geração. Com o cookie de B, o token de A é rejeitado com `403 CSRF_INVALIDO`, B é preservada e a interface é revalidada; o POST não é repetido; um logout explícito posterior de B usa o vínculo de B. Sem vínculo, nenhum POST é enviado e a sessão é revalidada ([contrato, seção 9](../contratos/bff-profissional-http.md#9-interface-profissional)).

**B-L-02 — cookies de nome fixo e respostas tardias.** Como o navegador aplica `Set-Cookie` na ordem de entrega, e `Set-Cookie` não expira condicionalmente pelo valor anterior, qualquer `Max-Age=0` de uma resposta antiga podia apagar o cookie de uma autenticação posterior. Nenhuma resposta do BFF profissional emite mais expiração de `__Host-aph-sessao` ou `__Host-aph-transacao` (logout, `/auth/sessao`, callback, listagem, detalhe e avaliação). A invalidação no servidor continua imediata e obrigatória; o cookie residual não autentica, não renova, não restaura a sessão e perde validade pelo prazo original (no máximo 60 minutos) ou ao ser substituído. A publicação tardia de cookies permaneceu como limite residual da B-L; a auditoria SEG-LOGOUT-B-L-V a classificou como P1 de isolamento, corrigido na SEG-LOGOUT-B-L-R1 (seção seguinte) ([contrato, seção 7](../contratos/bff-profissional-http.md#política-de-cookies-e-respostas-tardias-seg-logout-b-l)).

**Validação.** Testes automatizados (RED/GREEN) e laboratório descartável com Keycloak 26.8.1, Next.js de produção e Brave headless (cenários L-01 a L-05: logout local, interface de A com sessão B, respostas tardias retidas no navegador, provedor indisponível e perfis independentes), descritos na [seção 10 do contrato](../contratos/bff-profissional-http.md#10-testes-e-ordem-de-execução). Senha e TOTP foram exigidos em todos os novos logins observados, inclusive com a sessão SSO residual; o logout local funcionou com o Keycloak parado.

## SEG-LOGOUT-B-L-R1 — autoridade exclusiva da geração vigente por perfil

**Problema (P1, SEG-LOGOUT-B-L-V).** Identificado por inspeção do código, sem incidente de exposição observado: duas sessões válidas podiam coexistir no BFF para o mesmo perfil de navegador, e a entrega tardia do cookie de uma sessão anterior ainda válida a fazia reassumir a autoridade — inclusive com outra identidade (por exemplo, `CENTRAL` depois de `REGULADOR`). Reproduzido por teste determinístico antes da correção.

**Correção (R1-01).**

- **Marcador de perfil** `__Host-aph-perfil` (`Secure`, `SameSite=Lax`, `Path=/`, sem `Domain`, cookie de sessão do navegador, legível por JavaScript): 32 bytes aleatórios criados somente pela interface, na preparação explícita do login, sob lock exclusivo da Web Locks API; nenhuma resposta HTTP o escreve. Não é credencial: isoladamente não obtém CSRF autenticado, não recupera sessão, não acessa dados, não autoriza logout nem avaliação. Sem Web Locks, fora de HTTPS ou fora do documento de primeiro nível, a preparação falha de modo seguro, sem fallback.
- **Uma geração vigente por perfil**, em memória do processo Node. A precedência é estabelecida **somente** no aceite síncrono do `POST /login`, depois do PAR válido: reconferência de marcador, contexto, CSRF, geração de base, vigência, sessão apresentada e capacidade; consumo do contexto; nova geração; invalidação da sessão e da transação superadas; instalação da transação nova — sem `await` intermediário. Falha do PAR antes do aceite não altera a precedência; abandono ou expiração depois do aceite não restaura a geração superada.
- **Callback** valida marcador, perfil e geração, reivindica a transação de forma exclusiva, preserva PKCE, `state`, `nonce`, assinatura, `acr` e `auth_time` (sem alteração da política) e instala a sessão atomicamente; transação cancelada, vencida ou superada não cria sessão (`400 TRANSACAO_INVALIDA`).
- **Operações vinculadas.** `GET /auth/sessao` devolve `autenticado` e `csrfToken` da mesma sessão; listagem e detalhe exigem `X-CSRF-Token` correspondente (`403 VINCULO_SESSAO_INVALIDO` antes da API; `401 SESSAO_AUSENTE` para sessão sem autoridade); a avaliação perde a vigência antes do despacho com `401` (sem encaminhamento) e depois do despacho com `409 SESSAO_ALTERADA` e `avaliacaoIncerta: true`, sem confirmar nada para a geração posterior. A autoria continua derivada de `iss`/`sub` do JWT validado pela API; a operação já encaminhada termina com a autoria original. Respostas da API recebidas depois da perda de autoridade não são expostas; um `401` da API invalida somente a sessão que originou a chamada. A renovação respeita perfil, geração, identificador e versão das credenciais, inclusive após o retorno do provedor.
- **Logout** continua local, independente do Keycloak, protegido por `Origin` e CSRF, síncrono quanto à retirada de autoridade, `204` vazio e sem `Set-Cookie` destrutivo; passa a invalidar os contextos e transações correlacionáveis **do mesmo perfil** (por geração), e uma ação originada em sessão superada não afeta a geração posterior.

**Interface (R1-02, R1-03).** A `AreaProfissional` prepara o vínculo com uma única resposta de `GET /auth/sessao` (sem `GET /auth/csrf`) e o entrega, imutável por geração, à listagem e ao detalhe. Após `204` do logout, informa "A sessão que você solicitou encerrar foi encerrada." e revalida imediatamente a sessão, apresentando a sessão ativa do perfil, a ausência de sessão utilizável ou "Não foi possível verificar a sessão atual."; o `POST` nunca é repetido automaticamente. Falha da preparação oferece "Verificar novamente" sem habilitar operações protegidas; durante uma revalidação pendente, o vínculo anterior serve somente ao logout explícito da última sessão apresentada.

**Validação.** Testes determinísticos RED/GREEN (autoridade e precedência, operações vinculadas, marcador e interface) e regressão final na cópia isolada (`lint`, `typecheck`, 2999 testes padrão e 126 HTTP com build). Laboratório descartável com Keycloak 26.8.1, API Spring Boot e PostgreSQL reais, Next.js de produção e Brave headless (cenários I-01 a I-06): inicialização coordenada do marcador por Web Locks; callback de A/CENTRAL entregue depois da sessão B/REGULADOR sem devolver autoridade a A e sem acesso à API depois da supersessão; vínculo divergente recusado antes da API e autoria persistida pelo `iss`/`sub` do REGULADOR; `204` tardio sem encerrar a sessão posterior; perfil independente preservado; recuperação com senha e TOTP. Detalhes na [seção 10 do contrato](../contratos/bff-profissional-http.md#10-testes-e-ordem-de-execução). É validação acadêmica descartável, não homologação clínica ou operacional.

**Alcance das evidências de concorrência (R2, ajuste documental).** Os testes determinísticos cobrem a conclusão dos callbacks em ordem invertida, a entrega tardia de cookies, a supersessão e a autoridade da geração vigente; a composição HTTP cobre um callback pendente de A superado pelo aceite de B e a rejeição da transação superada, sem exercitar dois callbacks bem-sucedidos em ordem invertida; o I-02 comprova a entrega controlada de uma resposta real anterior de A depois da sessão B (A com `401`, sem encaminhamento à API, recuperação por novo login), o que não é inversão da conclusão dos callbacks. O Keycloak real não impediu nenhuma das ordens exercitadas. O navegador exercitado foi somente Brave headless (Chromium).

**Limites.** A publicação tardia de cookies continua possível no navegador, mas fica limitada à **disponibilidade**: uma sessão superada não recupera autoridade, e o perfil pode precisar de novo login explícito (senha e TOTP). A garantia vale para o perfil de navegador correlacionado pelo marcador e para um único processo Node; não abrange todos os dispositivos ou navegadores de um profissional, réplicas do BFF nem armazenamento distribuído. Exige origem HTTPS com host dedicado ao portal (cookies não são isolados por porta; Web Locks é delimitada pela origem) e navegadores com Web Locks; não se afirma compatibilidade universal. Reiniciar o BFF elimina o estado em memória e exige novo login. A capacidade em memória é limitada (100 perfis, sessões, transações e contextos). A sessão SSO do Keycloak continua podendo permanecer ativa; todo novo login exige senha e TOTP (SEG-LOGOUT-A). O RP-Initiated Logout permanece **adiado e não implementado**. Sem alteração Java, no realm ou em dependências.

**Limitações residuais (R2).** (a) *Revalidação da interface*: ocorre por foco, visibilidade, restauração do cache, `204` do logout, `403 VINCULO_SESSAO_INVALIDO` da listagem e "Verificar novamente"; não há sincronização instantânea entre abas. (b) *Prioridade dos erros*: sob concorrência, `503 PROVEDOR_INDISPONIVEL` ou erros de transporte (descoberta e renovação do provedor, callback, listagem e detalhe) podem ser retornados antes da reconferência da vigência; não se afirma `401` para toda sessão superada, e as garantias de não restauração de autoridade, não instalação de credenciais superadas, não publicação indevida de sessão e não exposição de dados da geração superada permanecem. O refinamento é melhoria futura não bloqueante, não implementada. (c) *Preparação pré-login*: `GET /auth/csrf?finalidade=login` pode ser acionado por navegação cross-site de primeiro nível e publicar o cookie de contexto, com consumo temporário de capacidade, interferência na preparação concorrente e necessidade de repetir a ação; não altera precedência, não concede sessão, CSRF autenticado nem dados, e não dispensa `Origin` e CSRF no `POST /login`. **Requisitos anteriores à exposição pública** (etapa de acesso remoto seguro, não implementados): restringir a criação de contexto à origem autorizada do portal; avaliar e implementar proteção proporcional de admissão pré-login; validar que as proteções não comprometem o fluxo legítimo. O protótipo não deve ser disponibilizado publicamente antes disso. (d) Nenhuma compatibilidade experimental com Safari, Firefox, iOS ou Android é declarada.

Contrato detalhado: [seções 2, 7 e 9 do contrato do BFF](../contratos/bff-profissional-http.md#autoridade-por-perfil-de-navegador-seg-logout-b-l-r1).

## Ambiente de testes

Os testes das Etapas 5A, 5B, 5C, 5D-A1, 5D-A2 e A4.2 exigem um daemon Docker acessível ao Testcontainers com as imagens `postgres:17.11` e `quay.io/keycloak/keycloak:26.8.1` **já disponíveis**: `IdentidadeDescartavel` verifica a presença das imagens e **não as baixa**, falhando com mensagem explícita se estiverem ausentes. No ambiente local usado, que possui Docker Desktop e um daemon Docker nativo, as imagens estavam no Docker Desktop, e a execução usou:

```bash
DOCKER_HOST="unix://${HOME}/.docker/desktop/docker.sock" \
    ./backend/mvnw -f backend/pom.xml clean verify
```

- `DOCKER_HOST` apenas seleciona o daemon utilizado pelo Testcontainers. O caminho do socket do Docker Desktop é específico deste ambiente local e **não** é requisito do projeto: em outro ambiente, basta um daemon acessível que possua as imagens.
- Nenhuma alteração global de Docker ou de Testcontainers foi necessária.
- Os recursos de identidade dos testes (containers, rede e dados do PostgreSQL em `tmpfs`) são descartáveis e removidos ao final de cada classe de teste.

## Resultados e rastreabilidade

Resultados **informados** (não foram reexecutados na atualização desta documentação; nenhum teste, Maven ou Docker foi executado para escrevê-la):

| Marco | Testes aprovados |
| --- | ---: |
| Baseline antes da Etapa 5B | 1.374 |
| Final da Etapa 5B (commit `99e17ef`) | 1.394 |
| Final da Etapa 5C (commit `49700f8`) | 1.445 |
| Final da correção 5C-R1 (commit `746a099`) | 1.454 |
| Final da Etapa 5D-A1 (commit `284c3c5`) | 1.461 |
| Final da Etapa 5D-A2 (commit `b7514b0`) | 1.471 |
| Final das Etapas A4.1 e A4.2 (branch `feat/consulta-ocorrencias-protegida`) | **1.638** |

Para A4.1 e A4.2: `./backend/mvnw clean verify` foi informado como `BUILD SUCCESS`, com 1.638 testes, 0 falhas, 0 erros e 0 ignorados. Na atualização desta documentação, os relatórios Surefire existentes em `backend/target` foram somados (63 suítes e 1.638 testes, 0 falhas, 0 erros e 0 ignorados); a suíte **não** foi reexecutada. Os relatórios, isoladamente, não comprovam as demais fases do Maven.

Etapa 5A: 17 testes de integração. Etapa 5B: 20 testes novos. Etapa 5D-A1: 7 testes (1.454 → 1.461). Etapa 5D-A2: 1.461 → 1.471. Resultado informado do `clean verify` da correção 5C-R1: `Tests run: 1454, Failures: 0, Errors: 0, Skipped: 0` e `BUILD SUCCESS`.

**Verificação da auditoria AF-01 (commit `b7514b0`):** os relatórios Surefire existentes em `target` somam **59 suítes e 1.471 testes, com 0 falhas, 0 erros e 0 ignorados**. O `clean verify` completo foi reportado como `BUILD SUCCESS` anteriormente, mas **não foi reexecutado** na auditoria; os relatórios Surefire, isoladamente, não comprovam as demais fases do Maven.

Commits: `aa66f4f` (Etapa 5A), `99e17ef` (Etapa 5B), `49700f8` (Etapa 5C), `746a099` (correção 5C-R1), `284c3c5` (Etapa 5D-A1) e `b7514b0` (Etapa 5D-A2).
