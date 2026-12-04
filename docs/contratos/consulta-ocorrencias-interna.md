# Contrato interno de consulta de ocorrências

Este documento descreve o comportamento **efetivamente implementado** na feature `feat/consulta-ocorrencias`, incluindo a consulta individual, a listagem paginada, a persistência JPA e a composição Spring. Quando houve diferença entre o planejamento e o código, vale o código. As referências a classes, métodos, constantes, códigos de erro e limites foram conferidas diretamente nas classes de `ocorrencia/application/`, `ocorrencia/infrastructure/` e nos testes correspondentes. O que não existe no código aparece apenas nas seções [Segurança e limites de acesso](#12-segurança-e-limites-de-acesso) e [Funcionalidades não integradas](#13-funcionalidades-não-integradas), identificado como **não implementado**.

> **Escopo.** É um contrato **interno** de um protótipo acadêmico: duas operações de leitura (consulta individual e listagem paginada) sobre a tabela `ocorrencias`. As duas são expostas pelos endpoints protegidos `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}`, descritos em [`consulta-ocorrencias-http.md`](consulta-ocorrencias-http.md) (autenticação, papéis `CENTRAL` e `REGULADOR` e `acr` mínimo 2). **Não existe isolamento por instituição.** Os dados lidos são os mesmos gravados pelo `POST /api/v1/ocorrencias` público e podem ser sensíveis. Todos os exemplos usam dados fictícios.

## Sumário

1. [Objetivo das consultas](#1-objetivo-das-consultas)
2. [Arquitetura hexagonal existente](#2-arquitetura-hexagonal-existente)
3. [Portas de entrada (casos de uso)](#3-portas-de-entrada-casos-de-uso)
4. [Resultados e paginação](#4-resultados-e-paginação)
5. [Validação de parâmetros e exceções](#5-validação-de-parâmetros-e-exceções)
6. [Porta de saída e adapter JPA](#6-porta-de-saída-e-adapter-jpa)
7. [Paginação e ordenação](#7-paginação-e-ordenação)
8. [Mapeamento de localização e preservação dos dados](#8-mapeamento-de-localização-e-preservação-dos-dados)
9. [Composição Spring](#9-composição-spring)
10. [Transações somente leitura](#10-transações-somente-leitura)
11. [Testes](#11-testes)
12. [Segurança e limites de acesso](#12-segurança-e-limites-de-acesso)
13. [Funcionalidades não integradas](#13-funcionalidades-não-integradas)

## 1. Objetivo das consultas

Permitir que a aplicação **leia** ocorrências já registradas, de duas formas:

- **consulta individual:** devolve os dados completos de uma ocorrência a partir do seu identificador (`OcorrenciaId`);
- **listagem paginada:** devolve um **resumo mínimo** (identificador, status e instante de registro) das ocorrências, em ordem fixa, com metadados de paginação.

As duas operações foram implementadas em etapas sucessivas (consulta individual na aplicação, listagem paginada na aplicação, adapter JPA e composição Spring) e **não alteram** o fluxo de escrita (`RegistrarOcorrenciaUseCase`). Depois delas, o adapter HTTP de entrada `OcorrenciaController` passou a expô-las nos dois `GET` protegidos, sem alterar os contratos de domínio e aplicação descritos aqui (veja o [contrato HTTP](consulta-ocorrencias-http.md)).

## 2. Arquitetura hexagonal existente

As consultas seguem a mesma organização do restante do contexto de ocorrência (`backend/src/main/java/br/com/pavanello/prehospitalar/ocorrencia/`): o núcleo (`domain` e `application`) depende somente de portas, e a `infrastructure` fornece o adapter e a composição.

```text
OcorrenciaController (GET protegido)    ou outro chamador interno
    |
    v
ConsultarOcorrenciaUseCase | ListarOcorrenciasUseCase      porta de entrada
    |
    v
ConsultarOcorrenciaService | ListarOcorrenciasService      application/service
    |
    v
OcorrenciaConsultaRepository                               porta de saída
    |
    v
OcorrenciaConsultaRepositoryJpaAdapter                     infrastructure/persistence/jpa/adapter
    |
    v
SpringDataOcorrenciaRepository  +  OcorrenciaJpaMapper
    |
    v
PostgreSQL 17 (tabela ocorrencias)
```

No código de produção, o único chamador dos dois casos de uso é o `OcorrenciaController`, nas rotas `GET` protegidas descritas no [contrato HTTP](consulta-ocorrencias-http.md). Fora dele, os beans Spring são exercitados pelos testes.

| Elemento | Pacote (a partir de `ocorrencia/`) | Papel |
| --- | --- | --- |
| `ConsultarOcorrenciaUseCase` | `application/port/in` | Porta de entrada da consulta individual. |
| `ListarOcorrenciasUseCase` | `application/port/in` | Porta de entrada da listagem paginada. |
| `PaginacaoOcorrencias` | `application/port/in/query` | Parâmetros validados de paginação. |
| `OcorrenciaDetalheResult` | `application/port/in/result` | Resultado da consulta individual. |
| `OcorrenciaResumoResult` | `application/port/in/result` | Item da listagem. |
| `PaginaOcorrenciasResult` | `application/port/in/result` | Página com itens e metadados. |
| `OcorrenciaConsultaRepository` | `application/port/out` | Porta de saída de leitura. |
| `ConsultarOcorrenciaService` | `application/service` | Implementa a consulta individual. |
| `ListarOcorrenciasService` | `application/service` | Implementa a listagem. |
| `OcorrenciaNaoEncontradaException` | `application/exception` | Ocorrência inexistente. |
| `ParametrosConsultaInvalidosException` | `application/exception` | Paginação inválida. |
| `OcorrenciaConsultaRepositoryJpaAdapter` | `infrastructure/persistence/jpa/adapter` | Implementa a porta de saída com Spring Data JPA. |
| `OcorrenciaResumoProjecao` | `infrastructure/persistence/jpa/repository` | Projeção mínima da listagem. |
| `OcorrenciaJpaMapper` | `infrastructure/persistence/jpa/mapper` | `toDetalhe` e `toResumo` (além do `toNewEntity` da escrita). |
| `DadosPersistidosInconsistentesException` | `infrastructure/persistence/jpa/mapper` | Linha persistida não representável sem alterar valores. |
| `OcorrenciaUseCaseConfiguration` | `infrastructure/configuration` | Registra os dois casos de uso como beans. |
| `OcorrenciaPersistenceConfiguration` | `infrastructure/persistence/jpa` | Registra a porta de saída de consulta. |

As classes de consulta usam **tipos de resultado próprios** da camada de aplicação; nenhum resultado expõe entidade JPA, projeção Spring Data ou DTO HTTP. A camada `application` não é totalmente livre de framework: os dois serviços usam a anotação `@Transactional` do Spring (veja a [seção 10](#10-transações-somente-leitura)), como já ocorre com `RegistrarOcorrenciaService`.

## 3. Portas de entrada (casos de uso)

Contratos exatos inspecionados:

```java
public interface ConsultarOcorrenciaUseCase {
    OcorrenciaDetalheResult consultar(OcorrenciaId id);
}

public interface ListarOcorrenciasUseCase {
    PaginaOcorrenciasResult listar(PaginacaoOcorrencias paginacao);
}
```

### `ConsultarOcorrenciaService.consultar(OcorrenciaId id)`

1. Rejeita `id` nulo com `NullPointerException`, **antes** de consultar a porta de saída.
2. Chama `OcorrenciaConsultaRepository.buscarPorId(id)`.
3. Se o resultado for vazio, lança `OcorrenciaNaoEncontradaException`; caso contrário devolve o `OcorrenciaDetalheResult` **sem nova normalização**.
4. Falhas técnicas da porta (por exemplo, `DataAccessResourceFailureException`) são propagadas e **nunca** convertidas em "não encontrada".

### `ListarOcorrenciasService.listar(PaginacaoOcorrencias paginacao)`

1. Rejeita `paginacao` nula com `NullPointerException`, antes de consultar a porta.
2. Delega **exatamente** a paginação recebida a `OcorrenciaConsultaRepository.listar(paginacao)` e devolve a página fornecida pela porta, preservando a ordem e os metadados. O serviço não reordena em memória, não corrige a página e não a transforma em página vazia em caso de falha técnica.

Ambos os construtores rejeitam a porta de consulta nula (`NullPointerException`). Nenhum dos dois serviços depende da porta de escrita (`OcorrenciaRepository`), do relógio, do `MotorPreAvaliacao` nem de componente de IA; essa independência é verificada por testes (`naoDependeDePortaDeEscritaNemDeIaNemDePreAvaliacao`).

## 4. Resultados e paginação

### `OcorrenciaDetalheResult` (record)

| Campo | Tipo | Observação |
| --- | --- | --- |
| `id` | `OcorrenciaId` | Obrigatório. |
| `descricao` | `String` | Obrigatória; exatamente como persistida. |
| `telefoneContato` | `String` | Obrigatório; exatamente como persistido. |
| `localizacao` | `Localizacao` | Obrigatória (objeto de valor do domínio). |
| `status` | `StatusOcorrencia` | Obrigatório. `StatusOcorrencia` define `RECEBIDA` e `AVALIADA`, e o banco os aceita (V2). O endpoint de avaliação e o caso de uso que coordena a transição ainda não existem. |
| `registradaEm` | `Instant` | Obrigatório. |
| `avaliacao` | `OcorrenciaDetalheResult.Avaliacao` | Opcional (`null` quando ausente). Projetado somente para ocorrências `AVALIADA` com observações e instante persistidos (CENTRAL-01). |

O record aninhado `Avaliacao` contém **somente** `observacoes` (`String`) e `avaliadaEm` (`Instant`), ambos obrigatórios. Não contém issuer, subject, papel ou qualquer identificador técnico do autor. O construtor de seis argumentos foi preservado e equivale a `avaliacao = null`.

O construtor rejeita qualquer campo obrigatório nulo com `NullPointerException`, sem substituir por valor padrão. O record **não normaliza nem completa** valores. Não contém relato estruturado, pré-avaliação nem qualquer dado de IA.

### `OcorrenciaResumoResult` (record)

| Campo | Tipo |
| --- | --- |
| `id` | `OcorrenciaId` |
| `status` | `StatusOcorrencia` |
| `registradaEm` | `Instant` |

Campos nulos são rejeitados com `NullPointerException`. O resumo **não** contém descrição, telefone, coordenadas nem endereço (o teste confere, por reflexão, que os únicos componentes do record são `id`, `status` e `registradaEm`; o SQL capturado confirma o mesmo para a projeção).

### `PaginacaoOcorrencias` (record)

```java
public record PaginacaoOcorrencias(int page, int size) {
    public static final int SIZE_MINIMO = 1;
    public static final int SIZE_MAXIMO = 50;
    public static final long OFFSET_MAXIMO = Integer.MAX_VALUE;

    public long offset() { return (long) page * size; }
}
```

As regras de validação estão na [seção 5](#5-validação-de-parâmetros-e-exceções). Não há valor padrão de `page` ou `size` no código de produção; o valor `20` que aparece nos testes é apenas um argumento de teste.

### `PaginaOcorrenciasResult` (record)

| Campo | Tipo | Observação |
| --- | --- | --- |
| `itens` | `List<OcorrenciaResumoResult>` | Copiada com `List.copyOf` (imutável; rejeita lista e elementos nulos). |
| `page` | `int` | Não pode ser negativa. |
| `size` | `int` | Entre `SIZE_MINIMO` e `SIZE_MAXIMO`. |
| `totalElementos` | `long` | Não pode ser negativo. |

Método derivado: `long totalPaginas()`, calculado como `Math.ceilDiv(totalElementos, size)`.

Violações do construtor lançam `IllegalArgumentException`: `page` negativa, `size` fora do intervalo, `totalElementos` negativo e **mais itens do que `size`**. Esses erros indicam defeito do adapter ou da porta, não parâmetro inválido do chamador. O record **não** exige que `page` esteja dentro do total: uma página além do último elemento é válida (veja a [seção 7](#7-paginação-e-ordenação)).

## 5. Validação de parâmetros e exceções

### Parâmetros de paginação

A validação ocorre no construtor compacto de `PaginacaoOcorrencias`, ou seja, **antes** de qualquer chamada ao banco. Valores inválidos são rejeitados; **nada é ajustado ou truncado em silêncio** (por exemplo, `size` acima de 50 não vira 50).

| Ordem | Condição | `parametro` | `codigo` |
| --- | --- | --- | --- |
| 1 | `page < 0` | `page` | `PAGE_NEGATIVA` |
| 2 | `size < 1` ou `size > 50` | `size` | `SIZE_FORA_DO_INTERVALO` |
| 3 | `(long) page * size > Integer.MAX_VALUE` | `page` | `OFFSET_NAO_SUPORTADO` |

A ordem importa quando mais de uma regra é violada: vale o primeiro erro. O produto é calculado em `long`, de modo que não há estouro de `int` nem offset negativo por *overflow*. O limite de offset `Integer.MAX_VALUE` é aceito (inclusive); acima dele a construção falha.

### Exceções

| Exceção | Pacote | Quando | Conteúdo |
| --- | --- | --- | --- |
| `ParametrosConsultaInvalidosException` | `application/exception` | Paginação inválida. | `getParametro()` e `getCodigo()`. Mensagem: `Parâmetro de consulta '<parametro>' inválido: <codigo>`. |
| `OcorrenciaNaoEncontradaException` | `application/exception` | A porta devolve `Optional` vazio em `consultar`. | `getOcorrenciaId()`. Mensagem: `Ocorrência não encontrada: <uuid>`. |
| `DadosPersistidosInconsistentesException` | `infrastructure/persistence/jpa/mapper` | Na consulta de detalhe, localização não representável com os mesmos valores. Na leitura do agregado, qualquer violação do contrato de reconstituição. | `getOcorrenciaId()`. Mensagem: `Dados persistidos inconsistentes para a ocorrência <uuid>`, com a causa original quando houver. |
| `NullPointerException` | JDK | Argumento ou dependência nulos. | Mensagem fixa em português. |
| `IllegalArgumentException` | JDK | Invariante de `PaginaOcorrenciasResult` violada. | Mensagem fixa. |

Todas as três exceções específicas são `RuntimeException`. As mensagens **não incluem** descrição, telefone nem endereço (verificado por testes); somente o identificador da ocorrência. `OcorrenciaNaoEncontradaException` significa apenas que a leitura não encontrou a ocorrência: falhas de infraestrutura não devem ser convertidas nela. A tradução dessas exceções para status HTTP é feita pelo `OcorrenciaHttpExceptionHandler` no adapter HTTP e está descrita no [contrato HTTP](consulta-ocorrencias-http.md#5-erros); as exceções em si não foram alteradas.

## 6. Porta de saída e adapter JPA

```java
public interface OcorrenciaConsultaRepository {
    Optional<OcorrenciaDetalheResult> buscarPorId(OcorrenciaId id);
    PaginaOcorrenciasResult listar(PaginacaoOcorrencias paginacao);
}
```

A porta de consulta de apresentação é **separada** da porta de persistência do agregado (`OcorrenciaRepository`, que declara `save` para criação e `buscarPorId` para reconstituição). Um teste verifica que o adapter de consulta não implementa `OcorrenciaRepository` e vice-versa. A [reconstituição do agregado](reconstituicao-ocorrencia.md) não participa do fluxo de detalhe ou listagem.

`OcorrenciaConsultaRepositoryJpaAdapter` (classe `final`) recebe `SpringDataOcorrenciaRepository` e `OcorrenciaJpaMapper` pelo construtor (ambos obrigatórios) e **não** declara transação própria: participa da transação aberta pelo caso de uso.

- **`buscarPorId`:** rejeita `id` nulo e usa `SpringDataOcorrenciaRepository.findById(UUID)`, mapeando a entidade com `OcorrenciaJpaMapper.toDetalhe`. Ausência vira `Optional.empty()`. Um teste de integração comprova que a chamada executa **um único comando SQL**, um `SELECT`, sem escrita.
- **`listar`:** rejeita paginação nula, chama `SpringDataOcorrenciaRepository.findAllBy(Pageable)` com `PageRequest.of(page, size, ORDENACAO)`, mapeia cada item com `OcorrenciaJpaMapper.toResumo` e monta `PaginaOcorrenciasResult` com `page` e `size` da paginação recebida e `totalElementos` de `Page.getTotalElements()`.

Falhas do repositório Spring Data são propagadas, sem conversão em ausência ou em página vazia.

### Projeção mínima

`SpringDataOcorrenciaRepository` declara:

```java
Page<OcorrenciaResumoProjecao> findAllBy(Pageable pageable);
```

`OcorrenciaResumoProjecao` é um `record` com `UUID id`, `StatusOcorrencia status` e `Instant registradaEm`. Por ser uma projeção de classe (DTO), o SQL seleciona **somente** as colunas `id`, `status` e `registrada_em`. Um teste de integração captura o SQL enviado ao PostgreSQL e confirma que são três colunas e que `descricao`, `telefone_contato`, `latitude`, `longitude` e `endereco_informado` não aparecem. Isso reduz a leitura de dados sensíveis na listagem; **não** é um controle de acesso.

## 7. Paginação e ordenação

| Item | Comportamento |
| --- | --- |
| `page` | Base zero; deve ser `>= 0`. |
| `size` | De 1 a 50 (inclusive). |
| Offset | `(long) page * size`, calculado em `long`; máximo `Integer.MAX_VALUE`. |
| Ordenação | Fixa: `registradaEm DESC`, depois `id DESC`. Não é configurável pelo chamador. |
| Onde ocorre | No PostgreSQL: o SQL enviado contém `ORDER BY ... registrada_em DESC, ... id DESC`, além de `LIMIT`/`FETCH FIRST` e `OFFSET` (verificado por captura de SQL, com `page = 1` e `size = 3`). O código do adapter não pagina nem ordena em memória. |

**Desempate determinístico.** O identificador (`UUID`) desempata ocorrências com o mesmo `registradaEm`, evitando que elas troquem de posição entre consultas. A ordem de `id DESC` é a definida pelo PostgreSQL para o tipo `uuid`; os testes a verificam com identificadores como `ffffffff-...`, `80000000-...`, `7fffffff-...` e `00000000-...0001`. Como `registradaEm` tem precisão de microssegundos e o `id` é um UUID, a combinação é uma ordem total.

### Metadados e `totalPaginas`

- `totalElementos` é o total de linhas da tabela `ocorrencias` (não há filtro).
- `totalPaginas = ceilDiv(totalElementos, size)`. Exemplo (teste): 7 elementos com `size = 3` resultam em 3 páginas (`page` 0, 1 e 2, com 3, 3 e 1 itens). Sem nenhuma ocorrência, `totalElementos = 0` e `totalPaginas = 0`.
- Com `size = 1`, cada página traz uma ocorrência; um teste percorre todas as páginas e confirma que não há duplicatas nem omissões em uma tabela sem escritas concorrentes.

### Página vazia

Uma página dentro do domínio válido, mas **além do último elemento**, **não é erro**: `itens` vem vazia, `page` e `size` ecoam a requisição e `totalElementos` reflete o total real. Exemplo (teste): com 7 ocorrências, `page = 500, size = 50` devolve `itens` vazia, `page = 500`, `size = 50` e `totalElementos = 7`. O teste de SQL registra, nesse caso, dois comandos `SELECT`, um deles de contagem (`count(`), e nenhuma escrita. Com tabela vazia, a página 0 também é vazia com `totalElementos = 0`.

### Escritas concorrentes (limitação)

A listagem por deslocamento (`OFFSET`) executa uma consulta de conteúdo e, **quando necessário**, uma consulta separada de contagem. O Spring Data pode dispensar a contagem em alguns casos. O código não configura nível de isolamento diferente do padrão do banco, e nenhum teste exercita escritas concorrentes durante a listagem. Portanto, **sob inserções concorrentes**, é possível (inferência a partir do desenho, **não verificada por teste**) que:

- `totalElementos` não corresponda exatamente ao conteúdo da página retornada, por terem sido lidos em momentos distintos;
- uma ocorrência nova, que entra no início da ordenação (por ter o `registradaEm` mais recente), desloque os itens e faça um item reaparecer na página seguinte ou, entre duas chamadas sucessivas, mude de página;
- a mesma chamada, repetida, devolva resultados diferentes.

O determinismo garantido pelo desempate por `id` vale para uma tabela **estável**: o teste `listarRepetidoRetornaExatamenteOMesmoResultado` repete a mesma consulta sem escritas entre elas. Não há paginação por cursor.

## 8. Mapeamento de localização e preservação dos dados

O `OcorrenciaJpaMapper` converte a leitura **sem reaplicar as regras de criação** do agregado `Ocorrencia`:

- `descricao` e `telefoneContato` são repassados **como gravados**, sem `strip()` nem nova validação;
- `status` e `registradaEm` são repassados sem alteração; o instante mantém a precisão de microssegundos da coluna `TIMESTAMPTZ(6)`;
- a avaliação (`toDetalhe`, somente leitura) é projetada a partir das colunas existentes `avaliacao_observacoes` e `avaliada_em` apenas quando `status = AVALIADA` e ambas estão presentes; as observações e o instante são repassados **literalmente**, sem nova normalização. Ocorrências `RECEBIDA` (ou `AVALIADA` sem esses dados) resultam em `avaliacao = null`. A reconstituição do agregado (`toDomain`) e a persistência de escrita não foram alteradas;
- a `Localizacao` é reconstruída com `Localizacao.create(latitude, longitude, enderecoInformado)` a partir das colunas persistidas.

Regras do mapeamento de localização (`toLocalizacao`):

| Situação persistida | Resultado |
| --- | --- |
| Coordenadas e endereço | `Localizacao` com os três valores. |
| Somente endereço | Coordenadas ausentes (`Optional.empty()`); **não** são convertidas em zero. |
| Somente coordenadas | Endereço ausente. |
| Coordenadas `0.0` / `0.0` | Preservadas como valores reais (não são tratadas como ausência). |
| Coordenadas fora de par, fora do intervalo, endereço com `U+0000`, tamanho excedido ou nenhuma localização | `OcorrenciaInvalidaException` do domínio é capturada e relançada como `DadosPersistidosInconsistentesException`, com a causa original. |
| Endereço com espaços nas bordas (linha fora do padrão do domínio) | `Localizacao.create` normalizaria o endereço; o mapper detecta a diferença e lança `DadosPersistidosInconsistentesException` **em vez de normalizar**. |

Em resumo: o mapper **falha em vez de alterar silenciosamente** um valor persistido. Um teste de integração insere diretamente, por JDBC, uma linha com endereço de bordas em branco e confirma que `buscarPorId` lança `DadosPersistidosInconsistentesException` (e não devolve `Optional.empty()`). O fluxo normal (registrar e depois consultar) preserva o valor já normalizado pelo domínio no momento da gravação.

## 9. Composição Spring

Os dois serviços **não** possuem `@Service`; são criados por configuração explícita, e o Spring os envolve em proxy transacional. Quem os usa recebe o bean pela interface da porta de entrada.

| Bean | Definido em | Implementação |
| --- | --- | --- |
| `consultarOcorrenciaUseCase` (`ConsultarOcorrenciaUseCase`) | `OcorrenciaUseCaseConfiguration` | `new ConsultarOcorrenciaService(consultaRepository)` |
| `listarOcorrenciasUseCase` (`ListarOcorrenciasUseCase`) | `OcorrenciaUseCaseConfiguration` | `new ListarOcorrenciasService(consultaRepository)` |
| `ocorrenciaConsultaRepository` (`OcorrenciaConsultaRepository`) | `OcorrenciaPersistenceConfiguration` | `new OcorrenciaConsultaRepositoryJpaAdapter(repository, mapper)` |
| `ocorrenciaJpaMapper` | `OcorrenciaPersistenceConfiguration` | Mesmo bean usado pelo adapter de escrita. |

Testes de integração de composição (`ConsultaOcorrenciaCompositionIntegrationTest`) verificam que existe exatamente um bean para cada porta de entrada e para a porta de saída de consulta, que os dois serviços usam o **mesmo** adapter, que a porta de escrita permanece separada e que o caso de uso de registro continua com propagação `REQUIRED` e sem `readOnly`.

O mesmo teste verifica que os **únicos** mapeamentos HTTP do contexto são `[POST] [/api/v1/ocorrencias]`, `[GET] [/api/v1/ocorrencias]` e `[GET] [/api/v1/ocorrencias/{id}]` (desconsiderado o `/error` do Spring): a composição dos casos de uso não adiciona rota além do registro e das duas consultas aprovadas, que pertencem ao adapter HTTP. `spring.jpa.open-in-view` está `false` em `application.yaml`.

## 10. Transações somente leitura

`ConsultarOcorrenciaService.consultar` e `ListarOcorrenciasService.listar` são anotados com `@Transactional(readOnly = true)` (propagação padrão `REQUIRED`). A anotação só tem efeito porque os serviços são acessados pelo bean gerenciado (proxy).

Testes de integração com PostgreSQL 17 (`ConsultaOcorrenciaTransactionIntegrationTest`) comprovam:

- a transação é aberta pelo serviço, com nome `...ConsultarOcorrenciaService.consultar` / `...ListarOcorrenciasService.listar`, é somente leitura para o Spring e o PostgreSQL responde `on` a `SHOW transaction_read_only` dentro dela;
- após a chamada, não restam transação, sincronização nem recursos associados à thread;
- consulta e listagem não geram `INSERT`, `UPDATE`, `DELETE` nem `flush` (estatísticas do Hibernate) e não alteram nenhuma linha;
- uma ocorrência inexistente resulta em `OcorrenciaNaoEncontradaException` e a transação é encerrada;
- uma falha técnica do adapter (simulada) é propagada **sem** virar "não encontrada", e a transação é encerrada.

Como a propagação é `REQUIRED`, se já houver uma transação externa em andamento, o serviço **participa dela**; nesse caso o caráter somente leitura efetivo depende da transação externa. Os testes cobrem o caso sem transação externa.

## 11. Testes

Todos usam dados sintéticos. Os testes de integração usam **PostgreSQL 17** descartável (imagem `postgres:17`) criado pelo Testcontainers via `TestcontainersConfiguration`, que antes do Flyway confere a imagem, a ausência de reutilização, a porta dinâmica em `127.0.0.1` e a identidade do servidor; não usam o Docker Compose nem o banco de desenvolvimento. Exigem Docker ativo.

| Tipo | Classe de teste | O que cobre |
| --- | --- | --- |
| Unitário | `PaginacaoOcorrenciasTest` | Limites de `page`, `size` e offset; cálculo em `long`; códigos de erro. |
| Unitário | `PaginaOcorrenciasResultTest` | Invariantes do record, cópia defensiva, `totalPaginas`, página além do total. |
| Unitário | `OcorrenciaResumoResultTest` | Campos mínimos, nulos, ausência de dados sensíveis. |
| Unitário (Mockito) | `ConsultarOcorrenciaServiceTest`, `ListarOcorrenciasServiceTest` | Delegação à porta, não encontrada, propagação de falhas técnicas, `readOnly` por reflexão, ausência de dependência de escrita, IA e pré-avaliação. |
| Unitário (Mockito) | `OcorrenciaConsultaRepositoryJpaAdapterTest` | Ordenação fixa passada ao Spring Data, mapeamento, total, propagação de falhas. |
| Unitário | `OcorrenciaJpaMapperLeituraTest` | `toDetalhe` e `toResumo`, localização, falha em vez de normalizar, mensagens sem dados sensíveis. |
| Integração (`@SpringBootTest` + PostgreSQL 17) | `OcorrenciaConsultaRepositoryJpaAdapterIntegrationTest` | Consulta por id; ordenação; desempate por UUID; páginas primeira, intermediária, última e além do total; `size` 1 e 50; `LIMIT`/`OFFSET` e `ORDER BY` no SQL; projeção mínima; contagem; falha de mapeamento. |
| Integração | `ConsultaOcorrenciaCompositionIntegrationTest` | Beans, proxies `readOnly`, adapter único, ausência de rota além do `POST` e dos dois `GET` aprovados. |
| Integração | `ConsultaOcorrenciaTransactionIntegrationTest` | Transação somente leitura efetiva no PostgreSQL, ausência de escrita, fluxo registrar → consultar → listar, falhas. |

Os testes **não** cobrem: escritas concorrentes durante a listagem, grandes volumes de dados, desempenho, índices (a migration V1 não cria índice além da chave primária, e a ordenação por `registrada_em` não tem índice próprio) nem execução com transação externa. Os testes dos endpoints HTTP de consulta e da autorização estão no [contrato HTTP](consulta-ocorrencias-http.md#9-testes). Não comprovam disponibilidade em produção nem conformidade com a LGPD.

## 12. Segurança e limites de acesso

> **Leia antes de usar qualquer consulta.** As consultas descritas aqui leem dados que podem ser **pessoais e sensíveis** (descrição de emergência, telefone, localização). O acesso HTTP a elas exige autenticação e papel (veja abaixo), mas **não há isolamento por instituição**.

Situação atual, verificada no código:

- **Existem dois endpoints `GET` protegidos**, `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}`, que reutilizam estes casos de uso sem alterá-los. Contrato, erros e testes: [`consulta-ocorrencias-http.md`](consulta-ocorrencias-http.md).
- **O acesso HTTP exige token válido, `acr` mínimo 2 e o papel `CENTRAL` ou `REGULADOR`.** As demais rotas continuam bloqueadas (`denyAll`), e o `POST` público não exige credencial.
- **Não existe isolamento por instituição**: a tabela `ocorrencias` não tem coluna de instituição ou tenant, e as consultas não filtram por quem as solicita. A listagem retorna as ocorrências de **todas** as origens; o detalhe é obtido apenas pelo identificador. Por isso o uso se restringe ao contexto acadêmico com dados sintéticos.
- **Os casos de uso em si não verificam autorização.** A porta de entrada é uma interface Java; a autorização é aplicada pela cadeia de segurança HTTP, antes do controller. Qualquer outro chamador interno que invoque os casos de uso teria acesso aos dados completos de qualquer ocorrência cujo identificador conheça.
- **O `POST` público existente permanece** como está, sem autenticação, apenas para uso local em loopback (veja o `README.md`).
- **Nenhum dado de saúde real deve ser exposto** por esta API. A projeção mínima da listagem reduz o conteúdo devolvido, mas não substitui isolamento por instituição.
- Esta feature **não afirma conformidade integral com a LGPD**. Os testes não a comprovam.

A infraestrutura de segurança (feature `feat/seguranca-oidc`), aplicada pela feature `feat/consulta-ocorrencias-protegida` aos dois `GET`, sem alterar este contrato:

- Infraestrutura OIDC e validação JWT da API (Resource Server, validação de claims e conversão dos papéis `CENTRAL` e `REGULADOR`).
- MFA com TOTP e `acr=2` no realm Keycloak versionado, comprovados **somente em testes** com Keycloak real descartável, incluindo a validação A4.2 dos dois `GET`, e exigência de `OIDC_MINIMUM_ACR >= 2` na configuração operacional da API.
- Detalhes em [`../seguranca/oidc-api.md`](../seguranca/oidc-api.md) e no `README.md`.

Não implementado:

- Isolamento por instituição, central ou unidade; Keycloak implantado fora dos testes.
- O frontend profissional utilizará **Next.js como BFF** (*backend for frontend*), com cookies seguros. O BFF profissional existe como protótipo não homologado que consome somente a listagem ([contrato](bff-profissional-http.md)); o frontend profissional **não existe**.
- OpenAPI e controle de acesso por instituição.

Pontos que o contrato HTTP já define: o mapeamento de `ParametrosConsultaInvalidosException`, `OcorrenciaNaoEncontradaException` e `DadosPersistidosInconsistentesException` (esta última resulta em `500` sanitizado, e a mensagem original omite dados pessoais) e o tratamento do identificador inexistente (`404`, cuja implicação para enumeração deve ser reavaliada junto com o isolamento institucional). A paginação por cursor continua não implementada.

## 13. Funcionalidades não integradas

Os itens abaixo existem no repositório (ou são planejados), mas **não participam** das consultas:

- **Relato estruturado JSON V1** (`RelatoEstruturado`, `RelatoEstruturadoResult`, `RelatoEstruturadoJsonMapper`): **não está integrado à persistência das consultas**. O documento não é gravado nem lido; `OcorrenciaDetalheResult` não o contém. Veja [`relato-estruturado-v1.md`](relato-estruturado-v1.md).
- **`MotorPreAvaliacao`**: **não é executado automaticamente** na consulta nem na listagem; nenhum caso de uso de consulta o referencia (verificado por teste de dependências). Veja [`pre-avaliacao-interna.md`](pre-avaliacao-interna.md).
- **IA e Whisper (transcrição de áudio)**: **não participam** dessa leitura e não existem no projeto.
- **Decisão médica automatizada**: **não existe**. As consultas apenas devolvem dados registrados; não classificam risco, não indicam conduta e não substituem a avaliação de profissionais de saúde nem a regulação médica.
