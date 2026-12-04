# REG-01.4.2 — Contrato HTTP da avaliação de ocorrências

Este documento descreve o endpoint **efetivamente implementado** na REG-01.4.2. Ele expõe por HTTP o
caso de uso interno da REG-01.4.1, descrito em
[`avaliacao-ocorrencia-interna.md`](avaliacao-ocorrencia-interna.md), sem alterar domínio, serviço,
persistência ou migrations.

> **Significado de `AVALIADA`.** Indica apenas que um profissional com papel `REGULADOR` registrou uma
> avaliação manual (observações em texto livre, autoria e instante). **Não** representa classificação
> clínica, triagem Manchester, prioridade, despacho de equipe nem encaminhamento hospitalar, e o
> sistema não executa nenhuma dessas ações a partir dela.

Validação **acadêmica**, com dados sintéticos e identidades descartáveis. Não é homologação
institucional. O BFF profissional expõe o `POST /api/profissional/ocorrencias/{id}/avaliacao` e o encaminha
a este endpoint (REG-01.5-B, sem validação integrada com Keycloak e PostgreSQL
reais), conforme o [contrato do BFF profissional](bff-profissional-http.md); a interface profissional
(REG-01.5-C) consome o BFF com revisão e confirmação explícita, validada somente em testes automatizados
com `fetch` simulado.

## 1. Rota

`POST /api/v1/ocorrencias/{id}/avaliacao`

- `Content-Type: application/json` (com ou sem `charset`); resposta `application/json`.
- `{id}`: UUID no formato canônico `8-4-4-4-12`, validado pela mesma regra do detalhe (`GET /{id}`).
- Toda resposta, de sucesso ou de erro, traz `Cache-Control: no-store` e não cria sessão, cookie,
  `Location` nem redirecionamento.

## 2. Requisição

```json
{
  "observacoes": "Avaliação manual registrada pelo profissional."
}
```

O corpo aceita **somente** `observacoes`, lido pelo mesmo leitor JSON estrito do registro público
(`OcorrenciaHttpConfiguration`), registrado por tipo, sem alterar o `JsonMapper` global:

- propriedade desconhecida é rejeitada; portanto `issuer`, `subject`, `autor`, `papel`, `status`,
  `avaliadaEm` e `id` enviados pelo cliente resultam em `400`, sem chamar o caso de uso;
- número, booleano, objeto ou array em `observacoes` **não** são convertidos em texto (`400`);
- corpo ausente, vazio, `null`, malformado ou com caractere de controle cru resulta em `400`.

`observacoes` recebe `@NotBlank` (Bean Validation, `spring-boot-starter-validation` com versão
gerenciada pelo Spring Boot) apenas como verificação estrutural: ausente, `null`, vazio ou somente
whitespace resultam em `422` antes do caso de uso. **Não** há `@Size`: as demais regras continuam
exclusivamente no domínio (`AvaliacaoOcorrencia`), que recebe o texto **bruto** e:

- remove whitespace das bordas (`strip()`);
- limita a **4000 pontos de código Unicode** após a normalização (4000 caracteres suplementares, que
  ocupam 8000 unidades UTF-16, são aceitos; 4001 são rejeitados);
- rejeita NUL e UTF-16 inválido (surrogate isolado), inclusive quando chegam por escape JSON.

## 3. Resposta de sucesso — `200 OK`

```json
{
  "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
  "status": "AVALIADA",
  "avaliadaEm": "2026-11-12T18:30:00.123456Z"
}
```

Exatamente três campos, derivados somente de `AvaliarOcorrenciaResult`. A resposta não contém
observações, autoria, papel nem dados do cidadão. `avaliadaEm` vem do relógio do servidor, truncado
para microssegundos, e é o mesmo valor persistido em `avaliada_em`.

## 4. Autenticação e autoria

- Token aceito **somente** em `Authorization: Bearer`, validado pela configuração existente (RS256
  pelo JWKS, `exp`/`iat`, `iss`, `aud`, `azp`, `sub`, `typ = Bearer` e `acr` mínimo). O decoder e os
  validadores não foram alterados.
- A autoria é derivada **exclusivamente** das claims `iss` e `sub` do JWT validado, recebido pelo
  controller como `@AuthenticationPrincipal Jwt`. `AutorAvaliacaoJwtMapper`
  (`ocorrencia/infrastructure/web`) constrói `AutorAvaliacao` pelo contrato do domínio, preservando os
  valores **literalmente**: sem `strip`, normalização Unicode, mudança de caixa ou conversão do subject
  para UUID, e sem substituir `iss` pela configuração da aplicação.
- Não são usados `preferred_username`, `email`, cabeçalhos próprios (`X-Forwarded-User`, `X-Role`
  etc.), o payload nem o token bruto.
- Identidade autenticada incompatível com `AutorAvaliacao` (por exemplo, `sub` com mais de 255 pontos
  de código, NUL ou surrogate isolado, ou `iss`/`sub` não textuais) resulta em **`401`** pelo mesmo
  entry point Bearer da cadeia: `WWW-Authenticate: Bearer error="invalid_token"`, corpo vazio, sem
  claims nem mensagens internas. Implementação: o mapper lança `IdentidadeAvaliacaoInvalidaException`
  (subclasse de `InvalidBearerTokenException`); `OcorrenciaHttpExceptionHandler` possui um
  `@ExceptionHandler` específico que a **relança**, impedindo que o handler genérico
  `@ExceptionHandler(Exception.class)` a converta em `500`; a exceção alcança o
  `ExceptionTranslationFilter`, que invoca `BearerEntryPointSemDetalhes`. O caso de uso não é chamado.
- O Spring MVC resolve e valida o corpo antes de executar o método do controller. Por isso, para um
  `REGULADOR` com token válido, um corpo inválido (`400`/`422`) é reportado antes da verificação de
  compatibilidade da identidade; a autorização por papel sempre ocorre antes, nos filtros.

## 5. Autorização

Política `PoliticasDeAcesso.acessoAvaliacaoOcorrencias()`: identidade autenticada **e**
`ROLE_REGULADOR`, aplicada somente a `POST /api/v1/ocorrencias/{id}/avaliacao` na cadeia protegida
(`@Order(2)`). Os papéis continuam lidos somente de `resource_access.pre-hospitalar-api.roles` por
`PapeisClientKeycloakConverter` (inalterado).

| Identidade | Resultado |
| --- | --- |
| `REGULADOR` | `200` (ou erro de aplicação) |
| `REGULADOR` e `CENTRAL` | `200` |
| `CENTRAL` isoladamente | `403` |
| `EQUIPE`, `HOSPITAL`, papel desconhecido, roles vazias ou sem `resource_access` | `403` |
| `REGULADOR` somente como realm role, em outro client, no topo do token ou em `scope`/`scp` | `403` |
| `ROLE_REGULADOR` ou `regulador` como nome de papel | `403` |
| Sem token | `401`, `WWW-Authenticate: Bearer` |
| Token inválido, expirado, adulterado ou com `acr` insuficiente | `401`, `Bearer error="invalid_token"` |

O `403` usa o `BearerTokenAccessDeniedHandler` padrão já existente
(`Bearer error="insufficient_scope"` com texto fixo do Spring), corpo vazio.

### Precedência das cadeias (inalterada)

| Ordem | Cadeia | Efeito sobre a avaliação |
| --- | --- | --- |
| 0 | `/.well-known/**` | Não corresponde |
| 1 | `POST /api/v1/ocorrencias` (registro público, exato) | Não corresponde: o registro continua público e sem JWT/JWKS |
| 2 | Resource Server JWT | `GET` de listagem e detalhe com `acessoConsultaOcorrencias`; `POST /{id}/avaliacao` com `acessoAvaliacaoOcorrencias`; restante `denyAll` |

Continuam bloqueados (`401` sem token, `403` com token, inclusive `REGULADOR`): `GET`, `HEAD`,
`OPTIONS`, `PUT`, `PATCH` e `DELETE` em `/{id}/avaliacao`; `POST` em `/{id}/avaliacao/` (barra final),
`/{id}/avaliacao/extra`, `/{id}/avaliacoes`, `/{id}/AVALIACAO`, `/api/v1/ocorrencias/avaliacao`,
`/API/V1/OCORRENCIAS/{id}/avaliacao` e `/{id}`. CSRF continua desabilitado (API *stateless* com Bearer)
e o CORS continua sem origens autorizadas.

## 6. Erros

Erros de aplicação usam `application/problem+json` (RFC 9457) com `type`, `title`, `status`,
`detail`, `instance` e, conforme o caso, somente `campo` e `codigo`. `instance` repete o caminho da
requisição. Falhas de autenticação e autorização têm corpo vazio.

| Situação | HTTP | `codigo` | `campo` |
| --- | --- | --- | --- |
| Avaliação concluída | `200` | — | — |
| `{id}` fora do UUID canônico | `400` | `PARAMETRO_INVALIDO` | `id` |
| JSON ausente, malformado, tipo incompatível ou propriedade desconhecida | `400` | `CORPO_INVALIDO` | — |
| Mídia diferente de `application/json` | `415` | — | — |
| `Accept` incompatível | `406` | — | — |
| Token ausente ou inválido | `401` | — (corpo vazio) | — |
| Identidade incompatível com `AutorAvaliacao` | `401` | — (corpo vazio) | — |
| Autenticado sem `REGULADOR` | `403` | — (corpo vazio) | — |
| Ocorrência inexistente | `404` | `OCORRENCIA_NAO_ENCONTRADA` | — |
| Ocorrência já avaliada | `409` | `OCORRENCIA_JA_AVALIADA` | — |
| `observacoes` ausente, nula ou em branco (`@NotBlank` ou domínio) | `422` | `OBRIGATORIO` | `observacoes` |
| Mais de 4000 pontos de código após `strip()` | `422` | `TAMANHO_EXCEDIDO` | `observacoes` |
| NUL ou surrogate isolado | `422` | `FORMATO_INVALIDO` | `observacoes` |
| Falha técnica, de banco, constraint ou transação | `500` | `ERRO_INTERNO` | — |

- O `422` de `@NotBlank` é tratado somente quando o parâmetro é `AvaliarOcorrenciaRequest` e o único
  erro é `NotBlank` em `observacoes`; o tratamento de `MethodArgumentNotValidException` dos demais
  endpoints segue o padrão do Spring.
- Falhas de banco, constraints ou transação **não** são convertidas em `409`. O `409` vem apenas de
  `OcorrenciaJaAvaliadaException`, lançada pelo domínio ou pela releitura após o UPDATE condicional
  recusado.
- Os logs registram somente o nome das classes de exceção (handler genérico existente); tokens,
  claims, observações e valores rejeitados não são registrados.

## 7. Operação executada e commit confirmado

O controller não abre transação (`spring.jpa.open-in-view=false`); a transação é a do serviço
(`@Transactional(isolation = READ_COMMITTED)`), e o `200` só é produzido depois que o método
transacional retorna, ou seja, após o commit bem-sucedido.

- **`200`**: a avaliação foi confirmada.
- **`4xx`**: nada foi escrito (validado em teste com leitura física independente).
- **`500`**: o resultado pode ser **indeterminado**. Uma falha durante a confirmação pode ter ocorrido
  com ou sem commit no banco, e uma falha após o commit devolve erro com a avaliação persistida. Não há
  retry automático. O cliente **não** deve repetir às cegas; deve consultar
  `GET /api/v1/ocorrencias/{id}` e verificar `status`. Uma repetição sobre avaliação já confirmada
  resulta em `409`, sem sobrescrita.

## 8. Persistência e integridade

Herdadas da REG-01.3/REG-01.4.1 e verificadas pelo endpoint com PostgreSQL descartável: UPDATE
condicional único (`WHERE status = 'RECEBIDA'`) grava `status`, observações normalizadas, `avaliada_em`
(microssegundos), `avaliador_issuer`, `avaliador_subject` e `avaliador_papel = 'REGULADOR'`; os dados
originais da ocorrência permanecem inalterados; uma avaliação confirmada não é sobrescrita.

As consultas (`GET` de listagem e detalhe) continuam com os mesmos campos e passam a refletir
`status = AVALIADA`; na representação padrão elas não expõem observações nem autoria. Desde a
CENTRAL-01, a consulta de detalhe posterior ao `POST` pode solicitar, com `X-Incluir-Avaliacao: true`,
a representação estendida com `avaliacao.observacoes` e `avaliacao.avaliadaEm` persistidos
([contrato de consulta](consulta-ocorrencias-http.md#41-representação-estendida-com-a-avaliação-central-01));
a autoria técnica (issuer, subject e papel) continua não exposta. A resposta deste `POST` permanece
inalterada (`id`, `status`, `avaliadaEm`), e a escrita continua exclusiva de `REGULADOR`.

## 9. Testes

| Classe | Tipo | Cobertura |
| --- | --- | --- |
| `AutorAvaliacaoJwtMapperTest` | Unitário | Preservação literal de `iss`/`sub` (whitespace, caixa, NFC/NFD, UUID, suplementares), limite de 255 pontos de código, NUL, surrogates, claims ausentes/não textuais, sem uso de username/e-mail, erro `invalid_token` sem valores |
| `PoliticaDeAvaliacaoOcorrenciasTest` | Unitário | `REGULADOR` (isolado e combinado) permitido; `CENTRAL` isolado, `EQUIPE`, `HOSPITAL`, escopos, prefixos e caixa negados; anônimo e não autenticado negados |
| `OcorrenciaAvaliacaoControllerTest` | `@WebMvcTest`, **JWT simulado** (`JwtDecoder` mockado) | Command e autoria, chamada única, resposta com três campos, autoria/estado falsificados no payload e em cabeçalhos, JSON estrito, `422` estrutural e do domínio (4000/4001 suplementares, bordas, NUL, surrogates), UUID, `404`, `409`, `500` para falhas técnicas, `401` sanitizado para identidade incompatível, `415`/`406`, logs sem dados sensíveis |
| `SegurancaAvaliacaoOcorrenciasHttpTest` | `@WebMvcTest`, **RS256 real** com JWKS sintético e decoder Nimbus de produção | Matriz RBAC, tokens rejeitados (adulterado, payload elevado, `alg=none`, HS256, RS512, `iss`/`aud`/`azp`/`acr`/`typ`), subject assinado incompatível (`401`), autoria do `sub` assinado, métodos e caminhos bloqueados, precedência das cadeias, consultas e registro público preservados, CORS e token fora do header |
| `AvaliacaoOcorrenciaProtegidaIntegrationTest` | `@SpringBootTest` (`RANDOM_PORT`), caso de uso real, PostgreSQL 17 descartável, RS256 com JWKS sintético | Autoria e precisão persistidas, transição `RECEBIDA → AVALIADA`, `409` sem sobrescrita, limite de 4000 pontos de código, nenhuma escrita em 21 requisições rejeitadas, `401` sanitizado no servidor real, consultas e registro preservados; estado físico lido por conexão independente |
| `AvaliacaoOcorrenciaKeycloakRealIntegrationTest` | Keycloak 26.8.1 descartável, tokens reais por Authorization Code + PKCE + TOTP (`acr=2`) | `REGULADOR` avalia com `iss`/`sub` do token real persistidos literalmente; `409` na repetição; `CENTRAL`, sem papel, token adulterado e ausência de token rejeitados sem escrita; `CENTRAL` consulta a ocorrência avaliada |

## 10. Limites

- Não há isolamento por instituição: qualquer `REGULADOR` pode avaliar qualquer ocorrência `RECEBIDA`.
- O BFF profissional encaminha a avaliação a este endpoint (REG-01.5-B), exigindo sessão profissional,
  `Origin` e token CSRF da sessão e anexando o access token mantido apenas no servidor. A autoria
  continua derivada exclusivamente de `iss`/`sub` do JWT validado por esta API, e a autorização
  definitiva de `REGULADOR` permanece aqui; o BFF não classifica, despacha nem encaminha. A interface
  profissional (REG-01.5-C) oferece formulário com revisão e confirmação explícita e reconcilia por nova
  consulta os resultados `409` e indeterminados, sem repetir o `POST`; foi exercitada somente em testes
  automatizados com `fetch` simulado. O encaminhamento pelo BFF foi exercitado somente por testes com provedor
  OIDC e API sintéticos, sem validação integrada com Keycloak e PostgreSQL reais.
- O decoder do Spring Security converte `iss` e `sub` em texto antes do mapper (por exemplo, um `sub`
  numérico assinado chega como `"12345"`); a exigência de valores textuais do mapper atua sobre as
  claims já convertidas.
- Não há contrato OpenAPI no projeto.
