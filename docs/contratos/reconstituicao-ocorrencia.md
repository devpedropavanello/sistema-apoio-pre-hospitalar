# REG-01.3.2 — Reconstituição de ocorrência

## Domínio

`Ocorrencia.reconstituir(id, descricao, telefoneContato, localizacao, status, registradaEm, avaliacao)`
recebe os valores existentes, valida o agregado e os preserva sem normalização ou truncamento.
O construtor permanece privado e todos os atributos de instância permanecem privados e finais.

| Status | Avaliação | Resultado |
| --- | --- | --- |
| `RECEBIDA` | Ausente | Válido |
| `AVALIADA` | Presente, válida e não anterior ao registro | Válido |
| `RECEBIDA` | Presente | `OcorrenciaInvalidaException` |
| `AVALIADA` | Ausente | `OcorrenciaInvalidaException` |
| Ausente | Qualquer | `OcorrenciaInvalidaException` |

ID, descrição, telefone, localização e instante de registro são obrigatórios. A descrição deve
ter conteúdo não branco, no máximo 4000 pontos de código incluindo as bordas, e não conter NUL.
O telefone deve respeitar o E.164 já exigido pelo domínio e pela V1, sem corrigir bordas na leitura.
Os instantes são `Instant`, com sua precisão original, inclusive nanossegundos; o domínio não os
trunca para a precisão do banco. O instante da avaliação pode ser igual ao registro.

`create()` continua normalizando descrição e telefone de novas entradas. `avaliar()` constrói uma
nova ocorrência preservando os dados originais e a instância anterior. A única transição continua
sendo `RECEBIDA → AVALIADA`, e uma segunda avaliação continua proibida.

## Persistência

`OcorrenciaRepository.buscarPorId(OcorrenciaId)` retorna `Optional<Ocorrencia>`. O adapter JPA
usa `SpringDataOcorrenciaRepository.findById(UUID)` e `OcorrenciaJpaMapper.toDomain()`.
UUID inexistente retorna vazio.

Tratamento de falhas na leitura:

- **Inconsistências identificadas no mapeamento** (`toDomain()`, depois que a entidade já foi
  hidratada): violações do contrato de reconstituição, localização ou avaliação não
  representáveis com os mesmos valores, ou argumento nulo recusado pelo domínio produzem
  `DadosPersistidosInconsistentesException`. Quando há uma exceção de origem (por exemplo,
  `OcorrenciaInvalidaException`), ela é preservada como causa; nas verificações de
  normalização, de papel e de status/avaliação do mapper, a causa é nula. A mensagem da própria
  `DadosPersistidosInconsistentesException` contém apenas o identificador da ocorrência. Este
  contrato não afirma sanitização das mensagens das causas preservadas nem de logs.
- **Falhas anteriores ao mapper**: a hidratação de `status` (`EnumType.STRING`) ocorre no
  Hibernate, durante `findById`, antes de `toDomain()`. Um valor textual que não corresponda a
  `StatusOcorrencia` falha nessa etapa; o tipo da exceção é definido pelo Hibernate/Spring, não
  pelo mapper, e não é convertido para `DadosPersistidosInconsistentesException`. A restrição
  `ck_ocorrencias_status` da V2 limita os valores aceitos no banco, mas não altera esse caminho.
- **Falhas técnicas de infraestrutura** (acesso ao banco, transação, conexão): propagam-se como
  lançadas pela infraestrutura; não são necessariamente convertidas para a exceção de
  inconsistência do mapper.

`OcorrenciaJpaEntity` mapeia as cinco colunas nullable da V2: `avaliacao_observacoes`,
`avaliada_em`, `avaliador_issuer`, `avaliador_subject` e `avaliador_papel`. Os textos são `TEXT`;
`avaliada_em` usa `Instant` com `secondPrecision = 6`, correspondente a `TIMESTAMPTZ(6)`.
O status continua sendo mapeado pelo JPA como `StatusOcorrencia` com `EnumType.STRING`.

O mapper exige ausência de todos os campos de avaliação para `RECEBIDA`, e presença de todos
para `AVALIADA`. Valida o papel exato `REGULADOR` e constrói `AutorAvaliacao` e
`AvaliacaoOcorrencia`. Compara os valores dos VOs com os originais, rejeitando qualquer
normalização silenciosa, inclusive observações com whitespace Java nas bordas.
Issuer e subject permanecem opacos, preservando caixa, espaços e Unicode suplementar.
Issuer não tem limite de 255; subject mantém o limite de 255 pontos de código do domínio.
O papel persistido não comprova autorização. O domínio não depende de JPA, JWT ou Spring Security.

`OcorrenciaJpaEntity` mapeia também as cinco colunas nullable da V3 (`precisao_metros`,
`origem_coordenadas`, `origem_endereco`, `endereco_confirmado` e `dispositivo_no_local`); os
enums `OrigemCoordenadas` e `OrigemEndereco` são persistidos por nome (`EnumType.STRING`).
O mapper repassa os oito valores a `Localizacao.create`, que reaplica as invariantes: metadados
persistidos incoerentes produzem `DadosPersistidosInconsistentesException` e nunca são aceitos
em silêncio. Registros anteriores à V3 são reconstituídos sem metadados (`Optional` vazio): nada
é inferido, inclusive `enderecoConfirmado` e `dispositivoNoLocal`, e `false` permanece distinto de
ausente. A atualização condicional da avaliação não toca nessas colunas. `toDetalhe()` carrega a
mesma `Localizacao`, mas a resposta HTTP v1 continua expondo somente `latitude`, `longitude` e
`enderecoInformado`.

`save()` mantém o caminho de criação: `toNewEntity()` produz uma entidade com `isNew() = true`;
`@PostPersist` e `@PostLoad` continuam marcando a entidade como persistida. A leitura não chama
`save()` nem altera a linha. Não há operação de atualização de avaliação nesta etapa.

## Dados históricos e consultas profissionais

A V1 permite descrições com bordas não canônicas: elas são preservadas ao reconstituir e avaliar.
Também permite, por exemplo, uma descrição composta apenas por tabulação; esse valor não satisfaz
o conteúdo obrigatório do domínio. A leitura do agregado falha de forma controlada e não modifica
o banco. A consulta de apresentação continua podendo retornar essa descrição.

`toDetalhe()` e `toResumo()` mantêm o fluxo próprio e os contratos existentes, incluindo o status
`AVALIADA`, sem campos novos nos payloads. Não passam pela fábrica de reconstituição.
Descrição e telefone de apresentação continuam preservados como recebidos da entidade.
A verificação preexistente de localização continua rejeitando endereços que exigiriam
normalização para construir `Localizacao`, sem corrigir o banco.

Atualização condicional, concorrência e conflitos pertencem à REG-01.3.3; coordenação temporal
e transacional do caso de uso de avaliação pertence à REG-01.4.
