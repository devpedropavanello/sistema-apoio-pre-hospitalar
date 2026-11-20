# Contrato HTTP de estruturação de relato

Este documento descreve o comportamento **efetivamente implementado** na etapa IA-02.3: a exposição HTTP protegida da estruturação de relatos de ocorrências já registradas. Rotas, política de acesso, códigos, limites e proteções foram conferidos em `EstruturacaoRelatoController`, `EstruturacaoRelatoHttpExceptionHandler`, `EstruturacaoRelatoResponse`, `AdmissaoEstruturacaoRelato`, `EstruturacaoRelatoHttpProperties`, `EstruturacaoRelatoUseCaseConfiguration`, `PoliticasDeAcesso`, `SegurancaHttpConfiguration` e nos testes correspondentes. Quando houver diferença entre este texto e o código, vale o código.

> **Escopo.** É um contrato **provisório** de um protótipo acadêmico, para demonstração em ambiente controlado e com **dados sintéticos**. O endpoint **não foi homologado clinicamente**, **não está autorizado para uso real** e **não deve processar relatos reais de pacientes**. A autorização é por papel global (`REGULADOR`), e não por instituição ou por ocorrência atribuída: ver [seção 9](#9-limitações-conhecidas).

## Sumário

1. [Visão geral](#1-visão-geral)
2. [Habilitação](#2-habilitação)
3. [Requisição](#3-requisição)
4. [Resposta de sucesso](#4-resposta-de-sucesso)
5. [Erros](#5-erros)
6. [Segurança e autorização](#6-segurança-e-autorização)
7. [Transações e persistência](#7-transações-e-persistência)
8. [Concorrência e quotas](#8-concorrência-e-quotas)
9. [Limitações conhecidas](#9-limitações-conhecidas)
10. [O que o endpoint não faz](#10-o-que-o-endpoint-não-faz)
11. [Testes](#11-testes)

## 1. Visão geral

| Método | Rota | Casos de uso | Acesso |
| --- | --- | --- | --- |
| `POST` | `/api/v1/ocorrencias/{id}/estruturacao-relato` | `ConsultarOcorrenciaUseCase` + `EstruturarRelatoUseCase` | **Somente `ROLE_REGULADOR`** |

A operação é **sob demanda**: nada é estruturado automaticamente ao registrar uma ocorrência. O registro público (`POST /api/v1/ocorrencias`) permanece independente do fornecedor de IA.

Fluxo executado, nesta ordem:

1. autenticação e autorização (Spring Security, antes de qualquer acesso ao banco);
2. recusa de corpo, ainda na cadeia de segurança e **antes** do `DispatcherServlet` (e, portanto, do processamento multipart), seguida da validação do UUID do caminho no controller;
3. verificação de disponibilidade da integração;
4. consulta da ocorrência pelo UUID, **encerrando a transação de leitura**;
5. construção do `EstruturarRelatoCommand` apenas com a descrição registrada;
6. admissão local (concorrência e quotas);
7. execução do `EstruturarRelatoUseCase`, que chama o fornecedor **fora de transação**;
8. resposta com o contrato `ESTRUTURACAO_RELATO` v1, descrito em [`estruturacao-relato-v1.md`](estruturacao-relato-v1.md).

A composição ocorre na fronteira HTTP, sem serviço intermediário: o controller recebe as duas portas de entrada já existentes e não altera nenhum contrato anterior.

## 2. Habilitação

A **rota existe sempre** e está sempre protegida. O que depende de configuração é o fornecedor:

| Propriedade | Variável | Padrão | Efeito |
| --- | --- | --- | --- |
| `app.estruturacao.gemini.enabled` | `GEMINI_ESTRUTURACAO_ENABLED` | `false` | Cria o adaptador Gemini (exige chave e modelo) **e** o `EstruturarRelatoUseCase`. |

| Gemini | Comportamento da rota |
| --- | --- |
| desabilitado (padrão) | Inicialização normal, sem credencial e sem chamada externa. Requisição autorizada e válida recebe **`503` sanitizado** (`ESTRUTURACAO_INDISPONIVEL`). Nenhuma quota é consumida e a ocorrência **não é consultada**. |
| habilitado | Endpoint funcional, reutilizando o adaptador e as validações da IA-02.2. Nenhuma requisição é feita durante a inicialização. |

O modelo não possui valor padrão e deve ser definido explicitamente. A chave nunca é versionada nem registrada em log, exceção ou resposta.

Limites de admissão (sempre validados, independentemente do fornecedor):

| Propriedade | Variável | Padrão | Faixa |
| --- | --- | --- | --- |
| `app.estruturacao.http.max-concurrent` | `ESTRUTURACAO_HTTP_MAX_CONCURRENT` | `1` | 1 a 5 |
| `app.estruturacao.http.max-per-minute` | `ESTRUTURACAO_HTTP_MAX_PER_MINUTE` | `3` | 1 a 60 |
| `app.estruturacao.http.max-per-day` | `ESTRUTURACAO_HTTP_MAX_PER_DAY` | `20` | 1 a 1000 |

Valores fora da faixa impedem a inicialização, nomeando a propriedade.

## 3. Requisição

- Recebe **exclusivamente** o UUID canônico no caminho.
- **Não aceita corpo.** Qualquer conteúdo — com `Content-Length` ou `Transfer-Encoding: chunked` — resulta em `400` (`CORPO_NAO_PERMITIDO`). O corpo não é materializado em memória: a verificação lê, no máximo, um byte do fluxo.
- A recusa é feita por `RejeicaoDeCorpoDeRequisicaoFilter`, posicionado na cadeia protegida **imediatamente após** o `AuthorizationFilter`, somente para `POST /api/v1/ocorrencias/{id}/estruturacao-relato`. Assim, `401` e `403` têm precedência e o corpo de uma requisição não autorizada nunca é lido. A decisão segue esta ordem:
  1. `Content-Type` iniciado por `multipart/` (sem diferenciar caixa) é recusado **pelo tipo declarado**, sem ler o fluxo, sem chamar `getParts()` e sem criar arquivo temporário. Isso inclui `multipart/*` com corpo vazio ou sem `boundary`;
  2. `Content-Length` maior que zero é recusado sem ler o fluxo;
  3. `Content-Length: 0` é aceito;
  4. sem tamanho declarado (por exemplo, `chunked`), o filtro lê **um único byte**: fim imediato do fluxo indica requisição sem corpo (aceita); qualquer byte, ou falha de leitura, é recusado.
- A verificação precisa ocorrer antes do `DispatcherServlet`: ao receber `multipart/*`, o Spring MVC resolve as partes **antes** de selecionar o controller, o que consome o corpo e esvazia o fluxo. Quando a leitura era feita apenas no controller, uma requisição multipart `chunked` passava pela verificação e era processada. O corpo recusado não é descartado pela aplicação: o contêiner o descarta ou encerra a conexão, conforme o tamanho.
- O corpo da resposta `400` produzida pelo filtro usa o mesmo formato do tratamento de erros da rota (`application/problem+json`, `Cache-Control: no-store`, campos `detail`, `instance`, `status`, `title` e `codigo`), sem reproduzir qualquer parte da requisição.
- Não aceita descrição, identidade, papel ou UUID alternativo por corpo ou parâmetro. **Nenhum dado do cliente substitui a descrição persistida.**
- `Accept` deve ser compatível com `application/json`; caso contrário, `406`.
- O token é aceito **somente** no cabeçalho `Authorization: Bearer`.

## 4. Resposta de sucesso

`200 OK`, `Content-Type: application/json`, `Cache-Control: no-store`.

O corpo é a serialização exata do contrato `ESTRUTURACAO_RELATO` v1, com **seis campos e nenhum a mais**:

| Campo | Observação |
| --- | --- |
| `tipoContrato` | Sempre `"ESTRUTURACAO_RELATO"`. |
| `versaoContrato` | Sempre `1`. |
| `processadoEm` | Instante UTC gerado pela aplicação, com precisão de microssegundos. |
| `queixaPrincipal` | `estado`, `valor` (**`null` preservado** quando o estado não é `INFORMADO`) e `evidencias`. |
| `achados` | Todos os códigos do catálogo, na ordem do enum. |
| `pendencias` | Lista, possivelmente vazia; `alvo.codigo` é **`null` preservado** para a queixa principal. |

Campos obrigatórios que admitem `null` são serializados como `null`, e não omitidos. Listas vazias são serializadas como `[]`.

As evidências preservam as **citações literais** e os **índices em pontos de código Unicode** (`inicio` inclusivo, `fim` exclusivo) sobre o texto processado, incluindo emoji e caracteres suplementares. Não há normalização NFC/NFD, de caixa, de pontuação ou de quebras de linha em nenhum ponto da borda HTTP.

A resposta **não contém** campos cadastrais da ocorrência — telefone, endereço informado, coordenadas, status ou UUID — nem dados do regulador, claims do JWT, chave de API, JSON bruto do fornecedor, diagnóstico ou gravidade. O DTO não possui campo para nenhum desses dados.

**As citações literais (`trecho`) e os `valor`es da queixa principal reproduzem trechos da descrição registrada e, por isso, podem conter dados pessoais que o próprio relato mencione espontaneamente** (nome, idade, endereço, telefone, vínculos ou condições de saúde ditos no texto). A resposta não contém, por construção, a descrição como um todo, mas não há filtragem, mascaramento ou anonimização do conteúdo citado: as evidências textuais são necessárias à rastreabilidade e são devolvidas como escritas. Quem consome a resposta deve tratá-la com o mesmo nível de proteção da descrição da ocorrência, e o ambiente acadêmico permanece restrito a dados sintéticos (seção 9).

## 5. Erros

Formato `application/problem+json`, com `codigo` estável e mensagens fixas ou sanitizadas, sempre com `Cache-Control: no-store`.

| Situação | HTTP | `codigo` |
| --- | --- | --- |
| Anônimo ou token inválido | `401` | — (corpo vazio, cabeçalho `WWW-Authenticate`) |
| Autenticado sem autorização | `403` | — (corpo vazio) |
| UUID fora do formato canônico | `400` | `PARAMETRO_INVALIDO` |
| Corpo presente | `400` | `CORPO_NAO_PERMITIDO` |
| `Accept` incompatível | `406` | — |
| Ocorrência inexistente | `404` | `OCORRENCIA_NAO_ENCONTRADA` |
| Descrição registrada inválida para estruturação | `422` | `OBRIGATORIO`, `TAMANHO_EXCEDIDO` ou `FORMATO_INVALIDO` (com `campo`) |
| Admissão local excedida | `429` | `CONCORRENCIA_EXCEDIDA` ou `QUOTA_EXCEDIDA` |
| Candidato inválido ou extração rejeitada | `502` | `EXTRACAO_INVALIDA` |
| Integração desabilitada | `503` | `ESTRUTURACAO_INDISPONIVEL` |
| Timeout ou falha técnica do fornecedor | `503` | `ESTRUTURACAO_INDISPONIVEL` |
| Erro inesperado da aplicação | `500` | `ERRO_INTERNO` |

A decisão é **por tipo de exceção**, nunca por análise de mensagem livre do SDK. Resposta bloqueada ou incompleta do fornecedor é `502` (houve resposta, mas não há candidato utilizável); indisponibilidade, timeout e status HTTP do fornecedor são `503`. A distinção vem da IA-02.2 e está detalhada em [`estruturacao-relato-gemini.md`](estruturacao-relato-gemini.md).

Nenhuma resposta de erro reproduz relato, citações, corpo bruto do fornecedor, chave ou dados de contato, e nenhuma falha é convertida em resultado: **não existe resultado fictício** nem "tudo `NAO_INFORMADO`" após falha. Os logs registram apenas o nome da classe da causa.

O tratamento de exceções das rotas preexistentes não foi alterado: o handler novo é restrito ao controller de estruturação (`assignableTypes`).

## 6. Segurança e autorização

A rota é atendida **apenas** pela cadeia protegida com Resource Server, por um matcher específico de método e caminho (`POST /api/v1/ocorrencias/{id}/estruturacao-relato`) com a política `PoliticasDeAcesso.acessoEstruturacaoRelato()`: autenticado **e** `ROLE_REGULADOR`.

| Identidade | Resultado |
| --- | --- |
| `REGULADOR` | Permitido |
| `CENTRAL` + `REGULADOR` | Permitido |
| `CENTRAL` isolado, `EQUIPE`, `HOSPITAL`, papel desconhecido, sem papel | `403` |
| `REGULADOR` em outro client, como realm role, em `scope`/`scp` ou no topo do token | `403` |
| `ROLE_REGULADOR` (prefixo falsificado) ou `regulador` (caixa diferente) | `403` |
| ACR insuficiente ou ausente | `401` (política de MFA preservada) |
| Anônimo ou token inválido | `401` |

O conversor de papéis, os validadores de JWT e a política de ACR/MFA existentes foram preservados; nada foi enfraquecido e o realm Keycloak não foi alterado.

**A autorização precede o acesso ao banco e qualquer chamada externa.** Em `401` e `403` a porta de consulta não é invocada, o fornecedor não é acionado e **nenhuma quota é consumida** — comprovado por teste. Métodos alternativos, caminhos semelhantes, sufixos e variações de caixa não são autorizados. Origens externas não são permitidas por CORS, e as negativas da camada de segurança também trazem `Cache-Control: no-store`.

## 7. Transações e persistência

A consulta da ocorrência usa a transação de leitura já existente em `ConsultarOcorrenciaService` (`@Transactional(readOnly = true)`), que **termina antes** da estruturação. O controller **não é transacional** e não mantém conexão de banco ocupada durante a chamada ao SDK: um teste de integração verifica, no momento exato da invocação do fornecedor, `transacaoAtiva=false` e `conexoesAtivas=0` no pool.

A operação é **somente leitura**: não executa `INSERT`, `UPDATE` ou `DELETE`, não persiste o JSON estruturado, não introduz migration e não modifica descrição, status, localização, contato, avaliação profissional, pré-avaliação ou histórico. Um teste compara o instantâneo das ocorrências (incluindo `xmin`, a versão de linha do PostgreSQL) antes e depois de sucessos e falhas, e confirma que nada mudou.

## 8. Concorrência e quotas

O controle de admissão é **local, em memória e independente** do controle da transcrição (IA-01), com contadores atualizados atomicamente, aquisição imediata e **sem fila de espera**. A vaga é liberada em `finally`, inclusive após timeout ou exceção.

- Excedido o limite de simultâneas: `429` com `CONCORRENCIA_EXCEDIDA` e **sem** `Retry-After` (não há prazo confiável).
- Excedida uma quota: `429` com `QUOTA_EXCEDIDA` e `Retry-After` em segundos, arredondado para cima.
- Tentativas **admitidas** contam na quota mesmo que o fornecedor falhe depois.
- **Não consomem quota:** `401`, `403`, UUID inválido, corpo não permitido, `Accept` incompatível, ocorrência inexistente, descrição inválida e integração desabilitada.
- A rejeição por concorrência não consome quota, e a rejeição por quota não retém vaga.

> **A admissão é local e adequada apenas ao ensaio acadêmico de instância única.** Reinícios do processo reiniciam os contadores, e instâncias diferentes possuem limites independentes. Não há Redis, banco de contadores nem qualquer infraestrutura distribuída.

## 9. Limitações conhecidas

- **Autorização global, não por recurso.** Qualquer profissional com `REGULADOR` pode estruturar o relato de **qualquer** ocorrência. Não existe autorização por instituição nem atribuição individual de ocorrência. Isso é aceitável **exclusivamente** no ambiente acadêmico com dados sintéticos e **não** representa controle de acesso adequado para dados reais de pacientes.
- A admissão é local à instância (seção 8).
- Os P3 documentados na IA-02.2 (modo replay do SDK, fechamento tardio de conexão em determinados charsets incompatíveis, diagnóstico genérico de exceções inesperadas, classificação de corpos HTTP excessivos em respostas de erro) permanecem abertos e **não** fazem parte desta etapa. O modo replay e o gerenciamento de conexões devem ser verificados antes de qualquer ativação com credenciais reais (IA-02.4).
- A validação foi feita **somente** com servidor HTTP simulado em loopback e dados sintéticos. Nenhuma chamada a fornecedor real foi executada.
- Não há header de revisão textual (`Relato-Fonte-SHA256`) nesta etapa: quem reutilizar as posições sobre um texto obtido em outro momento deve conferir o campo `trecho`, como descrito no contrato v1.

## 10. O que o endpoint não faz

- Não calcula gravidade, não aplica Manchester, não produz diagnóstico e não decide despacho ou encaminhamento.
- Não executa pré-avaliação clínica nem altera a avaliação profissional.
- Não persiste a estruturação nem modifica a ocorrência.
- Não processa automaticamente após o registro.
- Não aceita texto do cliente nem edita a descrição.
- Não envia ao fornecedor contato, localização, status, identidade, avaliação ou qualquer campo além da **descrição registrada** — comprovado por teste com valores sintéticos distintos em cada campo.

## 11. Testes

| Arquivo | Cobertura |
| --- | --- |
| `AdmissaoEstruturacaoRelatoTest` | Concorrência, quotas por minuto e por dia, bordas temporais, liberação após sucesso/exceção, rejeições que não consomem quota, limite das estruturas em memória. |
| `EstruturacaoRelatoHttpPropertiesTest` | Padrões aprovados, faixas e validação nomeando a propriedade. |
| `EstruturacaoRelatoControllerTest` | Contrato JSON serializado pela aplicação (seis campos, nulos preservados, sem campos extras), citações literais, emoji e índices Unicode, ausência de normalização, ocorrências distintas, UUID inválido, corpo presente, `Accept`, mapeamento de erros e sanitização. |
| `EstruturacaoRelatoDesabilitadaHttpTest` | Gemini desabilitado: `503` sanitizado, rota protegida, sem consulta e sem consumo de quota. |
| `EstruturacaoRelatoAdmissaoHttpTest` | Admissão na borda HTTP, liberação após falha, independência em relação à admissão da transcrição. |
| `EstruturacaoRelatoUseCaseConfigurationTest` | Composição Spring, ausência de beans quando desabilitado, nenhuma requisição na inicialização. |
| `SegurancaEstruturacaoRelatoHttpTest` | Matriz de identidades com JWKS sintético, métodos e caminhos não aprovados, `no-store` nas negativas, quota não consumida por rejeições de segurança, posição do filtro de corpo imediatamente após o `AuthorizationFilter` e ausência de registro como filtro global do contêiner. |
| `RejeicaoDeCorpoDeRequisicaoFilterTest` | Recusa de `multipart/*` pelo tipo declarado sem tocar em fluxo, partes ou parâmetros; recusa por `Content-Length`; leitura de no máximo um byte sem tamanho declarado; aceitação de corpo vazio; rota, método e caminhos vizinhos não abrangidos; formato do `problem+json`. |
| `EstruturacaoRelatoProtegidaIntegrationTest` | Cadeia completa com PostgreSQL descartável e Gemini simulado em loopback: contrato v1, envio exclusivo da descrição, transação encerrada antes do fornecedor, ausência de persistência, falhas do fornecedor, corpo chunked, multipart (com `Content-Length`, `chunked`, caixa mista, vazio e sem `boundary`) recusado antes do processamento das partes em servidor HTTP real, `401`/`403` sem leitura do corpo, `chunked` vazio aceito, concorrência e independência do registro público. |

Todos os cenários usam **dados sintéticos** e **servidor local**. Nenhum teste acessa Gemini ou Groq reais.
