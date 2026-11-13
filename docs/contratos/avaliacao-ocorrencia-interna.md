# REG-01.4.1 — Contrato interno da avaliação de ocorrências

Este documento descreve o caso de uso de aplicação **efetivamente implementado** na REG-01.4.1.
É um contrato **interno**: o caso de uso não conhece endpoint HTTP, DTO HTTP, extração de
identidade JWT nem verificação de papel. A exposição HTTP (`POST /api/v1/ocorrencias/{id}/avaliacao`),
a extração da identidade JWT e o controle de acesso (exclusivamente `REGULADOR`) pertencem à REG-01.4.2
e estão descritos em [`avaliacao-ocorrencia-http.md`](avaliacao-ocorrencia-http.md). Nenhum frontend
ou BFF executa avaliações.

> **Significado de `AVALIADA`.** Indica apenas que um profissional registrou uma avaliação manual
> (observações em texto livre, autoria e instante). Não representa classificação clínica, triagem
> Manchester, prioridade, despacho de equipe nem encaminhamento hospitalar.

## 1. Elementos

| Elemento | Pacote (a partir de `ocorrencia/`) | Papel |
| --- | --- | --- |
| `AvaliarOcorrenciaUseCase` | `application/port/in` | Porta de entrada: `AvaliarOcorrenciaResult avaliar(AvaliarOcorrenciaCommand)` |
| `AvaliarOcorrenciaCommand` | `application/port/in/command` | Record de entrada |
| `AvaliarOcorrenciaResult` | `application/port/in/result` | Record de saída mínimo |
| `AvaliarOcorrenciaService` | `application/service` | Coordenação transacional do caso de uso |
| `OcorrenciaRepository` | `application/port/out` | Porta de saída já existente (`buscarPorId`, `atualizarAvaliacaoSeRecebida`) |
| `OcorrenciaUseCaseConfiguration` | `infrastructure/configuration` | Registra o bean `avaliarOcorrenciaUseCase` com `@Bean`, reutilizando o `Clock` `ocorrenciaClock` |

O serviço não possui `@Service`; a composição é explícita, como nos demais casos de uso. O núcleo
não depende de HTTP, Spring Security, Keycloak ou JPA; a única dependência de framework do serviço
é a anotação `@Transactional`, como em `RegistrarOcorrenciaService`.

## 2. Command

`AvaliarOcorrenciaCommand(OcorrenciaId id, String observacoes, AutorAvaliacao autor)`

- `id` e `autor` são obrigatórios estruturalmente: nulos produzem `NullPointerException` na
  construção do record. São falhas de programação do chamador, não erros de entrada do usuário.
- `observacoes` não é validada nem normalizada pelo command. A autoridade é
  `AvaliacaoOcorrencia.create()`: remove whitespace das bordas e rejeita nulo, branco, mais de 4000
  pontos de código, NUL e surrogate isolado com `OcorrenciaInvalidaException`
  (`campo = "observacoes"`, códigos `OBRIGATORIO`, `TAMANHO_EXCEDIDO`, `FORMATO_INVALIDO`).
- **Pré-condição de autoria confiável:** `autor` já chega como Value Object válido, construído por um
  adapter de entrada confiável a partir de uma identidade autenticada. O caso de uso não normaliza,
  não reinterpreta e não verifica autorização sobre `issuer`/`subject`. Essa construção é
  responsabilidade da REG-01.4.2.
- Não há campos de papel, status, instante, dados do cidadão, dados clínicos adicionais,
  classificação ou despacho.

## 3. Result

`AvaliarOcorrenciaResult(OcorrenciaId id, StatusOcorrencia status, Instant avaliadaEm)`

`AvaliarOcorrenciaResult.from(Ocorrencia)` exige agregado não nulo (`NullPointerException`) com
status `AVALIADA` e avaliação presente (`IllegalArgumentException` caso contrário). O result não
expõe observações, autoria, descrição, localização nem telefone.

## 4. Fluxo do serviço

```text
avaliar(command)                                   @Transactional(isolation = READ_COMMITTED)
  1. command obrigatório
  2. ocorrencia = buscarPorId(id)                  ausente -> OcorrenciaNaoEncontradaException
  3. avaliadaEm = clock.instant().truncatedTo(MICROS)   leitura única do Clock
  4. avaliacao = AvaliacaoOcorrencia.create(observacoes, autor, avaliadaEm)
  5. avaliada = ocorrencia.avaliar(avaliacao)      novo agregado; regra RECEBIDA -> AVALIADA do domínio
  6. atualizarAvaliacaoSeRecebida(avaliada)        chamada única; UPDATE condicional nativo
       true  -> AvaliarOcorrenciaResult.from(avaliada)
       false -> releitura por buscarPorId(id) para classificar o desfecho
```

O serviço não chama `save()`, não altera entidades JPA, não abre nem confirma transações
manualmente e não implementa regra clínica. Uma ocorrência já `AVALIADA` na primeira leitura é
rejeitada pelo próprio domínio no passo 5 (`OcorrenciaJaAvaliadaException`), sem escrita.
Falhas de validação das observações ocorrem no passo 4, também sem escrita.

## 5. Tempo

- O instante vem exclusivamente do `Clock` injetado (`ocorrenciaClock`, `Clock.systemUTC()` em
  produção), lido uma única vez e **truncado** (sem arredondamento) para microssegundos, a precisão
  de `avaliada_em TIMESTAMPTZ(6)`.
- A regra `avaliadaEm >= registradaEm` continua sendo do domínio; igualdade é válida. O serviço não
  ajusta o instante.
- **Relógio do servidor anterior ao registro:** o domínio lança
  `OcorrenciaInvalidaException(campo = "avaliadaEm", codigo = "ANTERIOR_AO_REGISTRO")`. Como o
  instante é produzido pelo servidor, e não pelo cliente, o serviço converte **somente essa
  combinação** de campo e código em `IllegalStateException`, preservando a exceção do domínio como
  causa. Outras `OcorrenciaInvalidaException` lançadas por `avaliar()` são propagadas sem alteração.
  Assim, a falha não é apresentada como erro de dados enviados pelo usuário.

## 6. Retornos da persistência, conflitos e ausência

`atualizarAvaliacaoSeRecebida()` é a autoridade da transição: executa
`UPDATE ... WHERE id = :id AND status = 'RECEBIDA'` e devolve `true` para uma linha afetada e `false`
para nenhuma. O serviço não altera esse predicado e não usa `SELECT FOR UPDATE`, locks pessimistas,
versionamento nem retry.

- **`true`** significa que o UPDATE afetou a linha **dentro da transação corrente**. **Não** significa
  commit confirmado.
- **`false`** dispara uma única releitura, apenas para classificar o desfecho; a releitura não
  substitui o predicado SQL:

| Releitura após `false` | Exceção |
| --- | --- |
| `AVALIADA` | `OcorrenciaJaAvaliadaException` (domínio) |
| Ausente | `OcorrenciaNaoEncontradaException` (aplicação) |
| `RECEBIDA` | `IllegalStateException` — estado inesperado, falha técnica |

Exceções técnicas da leitura, do UPDATE ou da releitura (incluindo as do adapter e do banco) são
propagadas como lançadas e **não** são convertidas em conflito. Nenhum SQLSTATE é reinterpretado.

A releitura funciona porque o adapter desanexa a entidade do contexto de persistência após o UPDATE
nativo; `findById` consulta o banco novamente e, em READ COMMITTED, enxerga o último estado
confirmado no início do SELECT.

## 7. Transação

- `@Transactional(isolation = Isolation.READ_COMMITTED)` no método público, com propagação padrão
  `REQUIRED` e escrita (não `readOnly`). Leitura, avaliação e UPDATE ocorrem na mesma unidade
  transacional, compatível com `Propagation.MANDATORY` exigida por
  `SpringDataOcorrenciaRepository.atualizarAvaliacaoSeRecebida`.
- **Transação própria:** quando não existe transação ativa, o proxy Spring abre uma nova com
  isolamento READ COMMITTED declarado. O result só é devolvido ao chamador após a conclusão da
  transação sem exceção. O resultado percebido pelo chamador depende do ponto da falha:
  - **Falha antes do commit** (por exemplo, exceção em `beforeCommit`): o Spring reverte a
    transação, a avaliação não é persistida e a exceção é propagada, sem result de sucesso. Este é
    o único cenário de falha na conclusão coberto por teste (`cenarioF`, falha em `beforeCommit`).
  - **Falha durante a confirmação** (a requisição de commit ao banco ou a conexão falha): o
    desfecho pode ser indeterminado. O banco pode ter confirmado ou não a transação, e o chamador
    recebe uma exceção nos dois casos. Não há teste, verificação posterior, reconciliação nem
    retry implementados para esse cenário.
  - **Falha após o commit** (por exemplo, exceção em `afterCommit`): os dados já estão confirmados
    e não existe rollback de transação confirmada. A exceção pode chegar ao chamador sem result,
    mesmo com a avaliação persistida. Esse cenário não é coberto por teste.
  - Portanto, uma exceção recebida pelo chamador não implica, por si só, que a avaliação tenha sido
    revertida.
- **Transação externa:** com `REQUIRED`, o isolamento declarado aplica-se apenas a transações novas.
  Ao participar de uma transação existente, o serviço herda o contexto externo, e o result devolvido
  dentro dela **não** indica commit: a avaliação só se torna visível a outras sessões após o commit
  externo e é desfeita integralmente se a transação externa sofrer rollback.
- **Pré-condição de composição:** o contrato suportado para uso dentro de transação externa é uma
  transação de **escrita** em **READ COMMITTED**. Essa condição não é imposta por configuração global
  do transaction manager (que não foi alterado); o chamador é responsável por respeitá-la.
- Uma exceção lançada pelo serviço dentro de transação externa marca a transação para rollback. Se o
  chamador capturar a exceção e tentar confirmar, o commit externo falha com
  `UnexpectedRollbackException` e nada da unidade é persistido, inclusive avaliações anteriores
  da mesma transação.

## 8. Garantias e limites

- Uma avaliação confirmada não é sobrescrita: quando duas transações disputam a mesma ocorrência
  `RECEBIDA`, a segunda aguarda o bloqueio de linha da primeira. Se a primeira confirma, a segunda
  recebe `OcorrenciaJaAvaliadaException`; se a primeira sofre rollback, a segunda pode confirmar.
- Não há avaliação parcial: as seis colunas de avaliação (`status`, `avaliacao_observacoes`,
  `avaliada_em`, `avaliador_issuer`, `avaliador_subject`, `avaliador_papel`) são escritas por um
  único UPDATE e protegidas contra UPDATE ORM (REG-01.3.3). Os dados originais da ocorrência
  permanecem inalterados.
- `avaliador_papel` é gravado como `REGULADOR` pela persistência; o valor não comprova autorização.
- Garantias de concorrência dependem de READ COMMITTED no PostgreSQL 17. Outros níveis de
  isolamento em transação externa estão fora do contrato suportado.

## 9. Testes

| Classe | Cobertura |
| --- | --- |
| `AvaliarOcorrenciaServiceTest` | Unitário (Mockito sobre a porta, domínio real): fluxo válido, result mínimo, normalização pelo domínio, autoria preservada, novo agregado, leitura única e truncamento do Clock, igualdade e anterioridade ao registro, ausência, já avaliada, `true`/`false` com as três releituras, exceções técnicas, ausência de `save()` e de escrita em entradas inválidas |
| `AvaliarOcorrenciaTransactionIntegrationTest` | PostgreSQL descartável: bean e proxy, READ COMMITTED efetivo em transação própria, commit antes do retorno, participação e rollback de transação externa após UPDATE executado, falha em `beforeCommit` com rollback e sem result, relógio anterior ao registro, observações inválidas, ausência, segunda avaliação e rollback integral da unidade externa |
| `AvaliarOcorrenciaConcorrenciaIntegrationTest` | Duas sessões PostgreSQL distintas em READ COMMITTED, espera de bloqueio observada em `pg_stat_activity`, desfechos "A confirma" e "A faz rollback" com verificação do estado físico final |
