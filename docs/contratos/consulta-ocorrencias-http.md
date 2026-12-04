# Contrato HTTP protegido de consulta de ocorrências

Este documento descreve o comportamento **efetivamente implementado** na feature `feat/consulta-ocorrencias-protegida` (etapa A4.1): a exposição HTTP autenticada e autorizada das consultas já existentes de ocorrências. As rotas, os campos, os códigos de erro e os limites foram conferidos diretamente em `OcorrenciaController`, nos DTOs de `infrastructure/web/dto/`, em `OcorrenciaHttpExceptionHandler`, em `SegurancaHttpConfiguration` e nos testes correspondentes. Quando houve diferença entre o planejamento e o código, vale o código.

> **Escopo e limitação de acesso.** É um contrato **provisório** de um protótipo acadêmico. Considera **somente ocorrências fictícias** em um ambiente isolado. Os papéis `CENTRAL` e `REGULADOR` consultam o **conjunto inteiro** de ocorrências do ambiente: não existe isolamento por instituição, central, unidade ou regulador, e a tabela `ocorrencias` não tem coluna que permita esse isolamento. **Este alcance não é adequado a dados reais nem a uso institucional.** Antes de qualquer uso real é preciso definir e implementar o isolamento institucional, o que está fora desta etapa.
>
> **Estado de validação.** Na A4.1, a autorização foi comprovada com JWT sintético assinado (RS256) e com a infraestrutura de segurança real. A A4.2 a validou, em seguida, com tokens reais de um Keycloak descartável e MFA (veja a [seção 11](#11-validação-a42-com-keycloak-real)). Trata-se de validação acadêmica, não de homologação institucional, e a funcionalidade **não está liberada para uso profissional**.

## Sumário

1. [Rotas aprovadas](#1-rotas-aprovadas)
2. [Autenticação e autorização](#2-autenticação-e-autorização)
3. [Listagem paginada](#3-listagem-paginada)
4. [Detalhamento](#4-detalhamento)
5. [Erros](#5-erros)
6. [Cabeçalhos e sessão](#6-cabeçalhos-e-sessão)
7. [Métodos e rotas bloqueados](#7-métodos-e-rotas-bloqueados)
8. [Responsabilidades por camada](#8-responsabilidades-por-camada)
9. [Testes](#9-testes)
10. [Limitações e itens não implementados](#10-limitações-e-itens-não-implementados)
11. [Validação A4.2 com Keycloak real](#11-validação-a42-com-keycloak-real)

## 1. Rotas aprovadas

| Método | Rota | Caso de uso reutilizado | Acesso |
| --- | --- | --- | --- |
| `GET` | `/api/v1/ocorrencias` | `ListarOcorrenciasUseCase` | Autenticado com papel `CENTRAL` ou `REGULADOR` |
| `GET` | `/api/v1/ocorrencias/{id}` | `ConsultarOcorrenciaUseCase` | Autenticado com papel `CENTRAL` ou `REGULADOR` |
| `POST` | `/api/v1/ocorrencias` | `RegistrarOcorrenciaUseCase` | **Público, inalterado** (sem credencial) |

As duas consultas reutilizam os serviços de aplicação, a porta de consulta e o adapter JPA descritos em [`consulta-ocorrencias-interna.md`](consulta-ocorrencias-interna.md), **sem alterar** domínio, regras, persistência ou migrations. Os dois `GET` produzem `application/json` e respondem com `Cache-Control: no-store`.

## 2. Autenticação e autorização

As duas rotas `GET` pertencem à cadeia protegida (Resource Server JWT, `@Order(2)`), cuja regra residual continua `denyAll`. Somente os dois `GET` aprovados recebem a política `PoliticasDeAcesso.acessoConsultaOcorrencias()` (autenticado **e** papel `CENTRAL` ou `REGULADOR`). A ordem das cadeias, o registro público por `POST`, a validação do JWT e o CORS restritivo não foram alterados.

O token é aceito **somente** no cabeçalho `Authorization: Bearer`. Não são aceitos token em query string, cookie, corpo de formulário nem cabeçalhos como `X-Role` ou `X-Authorities`. A API é *stateless*: não cria sessão nem cookie.

Validações herdadas da segurança existente: assinatura `RS256` pelo JWKS configurado, expiração e emissão, `iss`, `aud`, `azp`, `sub`, `typ` igual a `Bearer` e `acr` maior ou igual ao mínimo configurado (`OIDC_MINIMUM_ACR`, que a configuração operacional exige ser **maior ou igual a 2**). Os papéis são lidos **somente** de `resource_access.pre-hospitalar-api.roles`.

| Situação | Resposta |
| --- | --- |
| Sem token | `401`, `WWW-Authenticate: Bearer`, corpo vazio |
| Token inválido, expirado, adulterado ou assinado por chave não confiável | `401`, `WWW-Authenticate: Bearer error="invalid_token"`, corpo vazio |
| `iss`, `aud` ou `azp` incompatível; `typ` diferente de `Bearer`; `acr` insuficiente ou ausente | `401`, mesmo formato do item anterior |
| Token válido sem papel `CENTRAL` ou `REGULADOR` (inclui `EQUIPE`, `HOSPITAL`, papéis de outro *client*, papéis somente em `realm_access`, no topo do token ou em `scope`, `ROLE_CENTRAL` e variação de caixa) | `403`, corpo vazio |
| `CENTRAL` ou `REGULADOR` válido | Acesso permitido, com o **mesmo** alcance para os dois papéis |
| JWKS indisponível ao validar o token | `503` genérico, corpo vazio (semântica existente, preservada) |

As respostas de falha de segurança não trazem corpo, motivo interno, claims nem dados da ocorrência. Os dois papéis têm exatamente os mesmos direitos de consulta nesta versão; não há diferenciação entre `CENTRAL` e `REGULADOR`.

## 3. Listagem paginada

`GET /api/v1/ocorrencias?page=0&size=20`

| Parâmetro | Tipo | Padrão | Regra |
| --- | --- | --- | --- |
| `page` | inteiro | `0` | Base zero; `>= 0`. |
| `size` | inteiro | `20` | De `1` a `50`, inclusive. |

- A validação é a de `PaginacaoOcorrencias` (inalterada): `PAGE_NEGATIVA`, `SIZE_FORA_DO_INTERVALO` e `OFFSET_NAO_SUPORTADO` (`page * size` acima de `Integer.MAX_VALUE`). Valores fora das regras **não são ajustados**: devolvem `400`.
- **Ordenação fixa:** `registradaEm` decrescente e, em empate, `id` decrescente. Não é configurável: qualquer parâmetro de ordenação (`sort`, `order`, `direction` etc.) é **ignorado**, assim como qualquer outro parâmetro desconhecido.
- Parâmetro vazio (`?page=&size=`) usa o valor padrão. Parâmetro repetido (`?page=1&page=2`) usa o **primeiro** valor (comportamento padrão do Spring MVC).
- **Lista vazia** devolve `200` com `itens` vazio e `totalElementos` e `totalPaginas` iguais a zero.
- **Página além do total** devolve `200` com `itens` vazio, `page` e `size` ecoando a requisição e `totalElementos` real.

Resposta `200`:

```json
{
  "itens": [
    {
      "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
      "status": "RECEBIDA",
      "registradaEm": "2026-10-20T15:00:00.123456Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElementos": 1,
  "totalPaginas": 1
}
```

| Campo | Observação |
| --- | --- |
| `itens[].id` | UUID da ocorrência. |
| `itens[].status` | `RECEBIDA` ou, após a avaliação manual da REG-01.4.2, `AVALIADA` (veja [`avaliacao-ocorrencia-http.md`](avaliacao-ocorrencia-http.md)). `AVALIADA` não indica classificação clínica, despacho nem encaminhamento. |
| `itens[].registradaEm` | Instante UTC (ISO-8601), com precisão de microssegundos preservada. |
| `page`, `size` | Os valores efetivamente usados. |
| `totalElementos` | Total de ocorrências da tabela, sem filtro. |
| `totalPaginas` | `ceil(totalElementos / size)`; zero quando não há ocorrências. |

A listagem **não** contém descrição, telefone nem localização; a projeção SQL também não os seleciona. Sob escritas concorrentes, a paginação por deslocamento tem as limitações descritas na seção 7 do [contrato interno](consulta-ocorrencias-interna.md).

## 4. Detalhamento

`GET /api/v1/ocorrencias/{id}`, com `id` em formato UUID canônico (`8-4-4-4-12` dígitos hexadecimais; maiúsculas e minúsculas são aceitas).

Resposta `200`:

```json
{
  "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
  "status": "RECEBIDA",
  "registradaEm": "2026-10-20T15:00:00.123456Z",
  "descricao": "Descrição sintética de teste.",
  "telefoneContato": "+5500000000000",
  "localizacao": {
    "latitude": -23.55052,
    "longitude": -46.633308,
    "enderecoInformado": "Rua Fictícia, 100"
  }
}
```

- O objeto tem **exatamente** esses seis campos, e `localizacao` tem **exatamente** três. Não existem campos clínicos, prioridade, equipe, hospital, relato estruturado, pré-avaliação ou qualquer dado de IA: eles não existem no domínio consultado.
- `descricao` e `telefoneContato` são devolvidos **como foram persistidos**, sem normalização.
- **Valores opcionais** de `localizacao` (`latitude`, `longitude`, `enderecoInformado`) são sempre **serializados**, com `null` quando ausentes. Exemplo somente com endereço: `"latitude": null, "longitude": null, "enderecoInformado": "Rua Fictícia, 100"`.
- **Coordenadas zero** são valores reais: `0.0` e `0.0` são devolvidos como `0.0`, nunca como ausência.
- Os dados persistidos que não podem ser representados sem alterar valores (`DadosPersistidosInconsistentesException`) resultam em `500` sanitizado, não em dados normalizados.

### 4.1. Representação estendida com a avaliação (CENTRAL-01)

O cabeçalho opcional `X-Incluir-Avaliacao: true` seleciona, **somente** nesta rota (`GET /api/v1/ocorrencias/{id}`), a representação estendida. Apenas um único valor exatamente igual a `true` a seleciona; cabeçalho ausente, valor diferente (`TRUE`, `false`, `1`, vazio), lista (`true, true`) ou cabeçalho repetido preservam a representação padrão acima, sem erro. A listagem, o registro público e a resposta do `POST /{id}/avaliacao` ignoram o cabeçalho e permanecem inalterados.

Para uma ocorrência `AVALIADA` com avaliação persistida, a representação estendida acrescenta **somente** o objeto `avaliacao`:

```json
{
  "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
  "status": "AVALIADA",
  "registradaEm": "2026-10-20T15:00:00.123456Z",
  "descricao": "Descrição sintética de teste.",
  "telefoneContato": "+5500000000000",
  "localizacao": { "latitude": -23.55052, "longitude": -46.633308, "enderecoInformado": "Rua Fictícia, 100" },
  "avaliacao": {
    "observacoes": "Observações sintéticas registradas pelo regulador.",
    "avaliadaEm": "2026-10-20T16:30:00.654321Z"
  }
}
```

- `avaliacao` tem **exatamente** dois campos: `observacoes` (texto persistido, literal, com quebras de linha) e `avaliadaEm` (instante persistido, com microssegundos). Issuer, subject, papel e qualquer identificador técnico do autor **não** são devolvidos.
- Os seis campos da representação padrão são preservados sem alteração. Para ocorrências `RECEBIDA`, o campo `avaliacao` é **omitido** (não é serializado como `null`), mesmo com o cabeçalho.
- A autorização não muda: o cabeçalho não amplia acesso. `CENTRAL` e `REGULADOR` consultam pela política existente de consulta; sem token a resposta continua `401`. A visualização é consultiva: a escrita da avaliação continua exclusiva de `REGULADOR` (`POST /{id}/avaliacao`), e `CENTRAL` continua recebendo `403` nela.
- `Cache-Control: no-store` e os códigos HTTP existentes são preservados.

## 5. Erros

Os erros usam `application/problem+json` (RFC 9457) e carregam `Cache-Control: no-store`. Além dos campos padrão (`type`, `title`, `status`, `detail`, `instance`), podem trazer somente `campo` e `codigo`. O campo `instance` repete o caminho da requisição, como definido pelo padrão.

| Situação | Status | `codigo` | `campo` |
| --- | --- | --- | --- |
| `page` negativa | `400` | `PAGE_NEGATIVA` | `page` |
| `size` fora de `1..50` | `400` | `SIZE_FORA_DO_INTERVALO` | `size` |
| Deslocamento acima de `Integer.MAX_VALUE` | `400` | `OFFSET_NAO_SUPORTADO` | `page` |
| `page` ou `size` com tipo incompatível (texto, decimal, acima do intervalo de inteiro) | `400` | `PARAMETRO_INVALIDO` | `page` ou `size` |
| `id` fora do formato UUID canônico | `400` | `PARAMETRO_INVALIDO` | `id` |
| Ocorrência inexistente | `404` | `OCORRENCIA_NAO_ENCONTRADA` | não se aplica |
| Falha técnica, dado persistido inconsistente ou violação de invariante | `500` | `ERRO_INTERNO` | não se aplica |

Exemplo de `400`:

```json
{
  "type": "about:blank",
  "title": "Parâmetros de consulta inválidos",
  "status": 400,
  "detail": "Revise o parâmetro informado.",
  "instance": "/api/v1/ocorrencias",
  "campo": "size",
  "codigo": "SIZE_FORA_DO_INTERVALO"
}
```

- Os códigos de validação de paginação são os já existentes em `ParametrosConsultaInvalidosException`.
- Os erros **não** devolvem o valor recebido, o token, claims, dados da ocorrência, SQL, nome de classe nem *stack trace*.
- `500` é decidido pelo tratamento genérico já existente (`ERRO_INTERNO`). `IllegalArgumentException` e `NullPointerException` **não** são convertidas em erro do cliente: continuam sendo `500`. A causa é registrada no log somente pelo nome da classe da exceção e da causa raiz.
- Falhas de infraestrutura nunca são convertidas em `404`.

**Enumeração de identificadores.** `404` indica apenas que não há ocorrência com aquele UUID. Como o acesso é global para os dois papéis e os identificadores são UUID aleatórios, a distinção entre `404` e `200` não revela dado novo a quem já tem a autorização; isso deve ser reavaliado junto com o isolamento institucional.

## 6. Cabeçalhos e sessão

- Toda resposta das rotas de consulta (sucesso, erro de aplicação e falha de segurança) traz `Cache-Control: no-store`, sem duplicação do cabeçalho.
- Nenhuma resposta cria sessão, `Set-Cookie`, `Location` ou redirecionamento.
- Requisição de outra origem (CORS) continua sendo negada: nenhum `Access-Control-Allow-*` é emitido.

## 7. Métodos e rotas bloqueados

Tudo que não são os dois `GET` aprovados permanece bloqueado pela regra `denyAll`, **antes** do Spring MVC, exceto `POST /api/v1/ocorrencias/{id}/avaliacao`, liberado na REG-01.4.2 somente para `REGULADOR` (veja [`avaliacao-ocorrencia-http.md`](avaliacao-ocorrencia-http.md)). Sem token, a resposta é `401`; com token válido (inclusive `CENTRAL` e `REGULADOR`), é `403`. Nada chega aos casos de uso.

| Requisição | Resultado |
| --- | --- |
| `HEAD`, `OPTIONS`, `PUT`, `PATCH`, `DELETE` em `/api/v1/ocorrencias` e em `/api/v1/ocorrencias/{id}` | `401` / `403` |
| `POST /api/v1/ocorrencias/{id}` | `401` / `403` |
| `GET /api/v1/ocorrencias/` e `GET /api/v1/ocorrencias/{id}/` (barra final) | `401` / `403` |
| `GET /api/v1/ocorrencias/{id}/pre-avaliacao` e demais subrotas | `401` / `403` |
| `GET /API/V1/OCORRENCIAS` (caixa diferente), `/api/v1/outro`, `/actuator/**`, `/error` | `401` / `403` |
| `GET /.well-known/**` | `401`, sem processar token (cadeia própria, inalterada) |

O `POST /api/v1/ocorrencias` continua público e **não processa** nenhuma credencial; seu contrato, a validação do corpo e os erros permanecem os já documentados no `README.md`.

## 8. Responsabilidades por camada

| Camada | Elemento | Responsabilidade |
| --- | --- | --- |
| Entrada HTTP | `OcorrenciaController` (estendido) | Ler `page`, `size` e `id`; construir `PaginacaoOcorrencias` e `OcorrenciaId`; delegar às portas de aplicação; responder com `no-store`. Não contém regra de negócio. |
| Entrada HTTP | `PaginaOcorrenciasResponse`, `OcorrenciaResumoResponse`, `OcorrenciaDetalheResponse`, `LocalizacaoResponse` | Converter os resultados da aplicação, selecionar somente os campos aprovados e fixar o contrato JSON. Nenhuma entidade JPA nem objeto interno de domínio é serializado. |
| Entrada HTTP | `OcorrenciaHttpExceptionHandler` (estendido) | Traduzir `ParametrosConsultaInvalidosException` (`400`), `OcorrenciaNaoEncontradaException` (`404`), erros de tipo de parâmetro (`400`) e o identificador fora do formato (`400`); manter o `500` sanitizado já existente. |
| Entrada HTTP | `IdentificadorInvalidoException` | Sinaliza, na fronteira HTTP, um `id` fora do formato UUID canônico. A conversão padrão do Spring/JDK (`UUID.fromString`) aceita formas abreviadas e transformaria um identificador malformado em outro UUID; por isso o formato é verificado explicitamente. |
| Aplicação | `ListarOcorrenciasUseCase`, `ConsultarOcorrenciaUseCase`, resultados e `PaginacaoOcorrencias` | Reutilizados sem alteração. |
| Persistência | Adapter JPA de consulta | Reutilizado sem alteração. |
| Segurança | `SegurancaHttpConfiguration` | Somente as duas regras de autorização dos `GET` aprovados na cadeia protegida existente. |

## 9. Testes

Todos usam dados sintéticos. Os testes com banco usam **PostgreSQL 17 descartável** (Testcontainers), com as verificações de isolamento de `TestcontainersConfiguration`; não usam o Docker Compose nem o banco de desenvolvimento.

| Classe | Tipo | O que cobre |
| --- | --- | --- |
| `OcorrenciaConsultaControllerTest` | `@WebMvcTest` | Paginação padrão e explícita, limites, página vazia, página além do total, ordem preservada, parâmetros de ordenação ignorados, validações e códigos de erro, parâmetros incompatíveis, `404`, UUID malformado, `500` sanitizado, localização parcial, coordenadas zero, `no-store`. |
| `SegurancaConsultaOcorrenciasHttpTest` | `@WebMvcTest` com decoder Nimbus real | Matriz de segurança nas rotas reais com JWT RS256 assinado e JWKS sintético: sem token, token malformado/expirado/adulterado/de chave não confiável, `alg none`, HS256, `iss`/`aud`/`azp`/`typ`/`acr`, `CENTRAL`, `REGULADOR`, ausência de papel, papéis em outros namespaces, métodos e subrotas bloqueados, CORS. |
| `ConsultaOcorrenciasProtegidaIntegrationTest` | `@SpringBootTest` + PostgreSQL 17 | Fluxo completo com Tomcat real, JPA, JWT assinado: ordenação e desempate, paginação, precisão de microssegundos, localização parcial e coordenadas zero, `404`, `400`, `500` por linha inconsistente, ausência de escrita pelas consultas, bloqueio de métodos e registro público seguido de consulta. |
| `OcorrenciaControllerTest`, `SegurancaHttpPoliticaTest`, `SegurancaRbacHttpTest`, `RegistroPublicoIndependenteDoJwksIntegrationTest`, `ConsultaOcorrenciaCompositionIntegrationTest` | Regressão (ajustados) | Receberam os novos casos de uso como dependência do controller e/ou tiveram a expectativa de `GET` bloqueado atualizada para as rotas que continuam bloqueadas. Preservam o `POST` público, o número e a ordem das cadeias, a semântica do JWKS e as demais rotas bloqueadas. |
| `RegistrarOcorrenciaHttpIntegrationTest` | Regressão (sem alteração) | Registro público com PostgreSQL descartável e bloqueio dos demais métodos e caminhos. |

## 10. Limitações e itens não implementados

- **Acesso global:** os dois papéis veem todas as ocorrências do ambiente. Isolamento institucional **não existe** e é pré-requisito para qualquer uso real.
- **Keycloak real somente em teste:** a validação com tokens reais e MFA foi feita na A4.2 (seção 11), em ambiente descartável. O MFA não está habilitado operacionalmente.
- **Sem painel Next.js, despacho, IA ou áudio.** A única alteração de status é a avaliação manual por `REGULADOR` ([`avaliacao-ocorrencia-http.md`](avaliacao-ocorrencia-http.md)), consumida pela interface profissional desde a REG-01.5-C. O BFF profissional, com login e sessão, existe como protótipo, sem homologação com o Keycloak real. Ele consome a listagem e, desde a REG-01.5-A, a consulta protegida de detalhe (`GET /api/profissional/ocorrencias/{id}`, que chama `GET /api/v1/ocorrencias/{id}` com o access token da sessão e devolve o detalhe validado e o booleano `podeAvaliar`, calculado no servidor apenas para apresentação; a autorização efetiva continua na API). Desde a BFF-01.5, uma interface mínima em `/profissional` apresenta a listagem (identificador, status e data) e, desde a REG-01.5-C, o detalhe da ocorrência selecionada, sem painel de regulação. Desde a REG-01.5-B, o BFF também expõe `POST /api/profissional/ocorrencias/{id}/avaliacao`, que valida sessão, `Origin` e token CSRF e encaminha somente as observações à API; a autoria continua derivada do JWT validado pela API, e a autorização de `REGULADOR` permanece na API. Desde a REG-01.5-C, a interface oferece o formulário de avaliação somente quando `podeAvaliar` é `true`, com revisão, confirmação explícita e reconciliação por nova consulta após `409` ou resultado indeterminado; esse fluxo foi exercitado apenas em testes automatizados com `fetch` simulado, sem Keycloak e PostgreSQL reais (veja o [contrato do BFF profissional](bff-profissional-http.md)).
- **Sem OpenAPI** para as novas rotas (o projeto não possui documentação OpenAPI).
- **Sem paginação por cursor, filtros ou busca.** A paginação por deslocamento não é estável sob escritas concorrentes.
- **Sem índice** em `registrada_em`: a ordenação pode degradar com grande volume (sem verificação de desempenho).
- **Sem auditoria de acesso** às consultas.
- Este documento **não afirma conformidade com a LGPD** nem adequação a dados de saúde reais.

## 11. Validação A4.2 com Keycloak real

A etapa A4.2 não alterou o contrato das seções anteriores: validou-o com identidade real, em `ConsultaOcorrenciasKeycloakRealIntegrationTest` (16 casos). Detalhes da montagem e dos cenários: [`../seguranca/oidc-api.md`](../seguranca/oidc-api.md#etapa-a42--consultas-protegidas-com-tokens-reais-do-keycloak).

- **Ambiente:** Keycloak 26.8.1 e PostgreSQL de identidade descartáveis (Testcontainers), servidor da API em porta aleatória no loopback e PostgreSQL 17 descartável, com dados sintéticos.
- **Autenticação real com MFA:** tokens obtidos por Authorization Code com PKCE `S256`, senha e TOTP sintético, com `acr=2` e `azp=pre-hospitalar-bff`.
- **Papéis aceitos:** tokens `CENTRAL` e `REGULADOR` recebem `200` nas duas rotas, com o mesmo alcance, e as respostas trazem `no-store` e não criam sessão nem cookie.
- **Sem papel:** conta com MFA e sem `CENTRAL` ou `REGULADOR` recebe `403` com corpo vazio.
- **ACR insuficiente:** token real com papel `CENTRAL` e `acr=1` recebe `401` com `invalid_token`.
- **Token ausente ou adulterado:** `401`, com `WWW-Authenticate: Bearer` quando ausente e `invalid_token` quando adulterado.
- **Demais métodos e rotas:** permanecem negados (`403`) para os dois papéis com MFA, sem alterar o banco.
- **`POST` público preservado:** o registro continua sem token (`201`), e a ocorrência criada é consultável com token real.
- **Regressão completa:** `./backend/mvnw clean verify` informado com `BUILD SUCCESS` e **1.638 testes aprovados**, sem falhas, erros ou ignorados. Os relatórios Surefire em `backend/target` somam 63 suítes e os mesmos 1.638 testes, sem falhas, erros ou ignorados; a suíte não foi reexecutada ao atualizar este documento.

> **Natureza do resultado.** É uma validação **acadêmica**, em ambiente descartável e com dados sintéticos. **Não** é homologação institucional, não indica integração operacional com o SAMU, não implementa o BFF profissional e não cria isolamento institucional (seção 10).
