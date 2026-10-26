# Contrato interno do motor de pré-avaliação

Este documento descreve o comportamento **efetivamente implementado** no código da branch `feat/motor-pre-avaliacao`. Quando houve diferença entre o planejamento e o código, vale o código. As referências a classes, enumerações, constantes, códigos de erro e limites foram conferidas diretamente nas classes de `ocorrencia/domain/` e nos testes correspondentes. O que não existe no código aparece apenas na seção de [evoluções futuras](#23-evoluções-futuras), identificado como **não implementado**.

> **Escopo.** É um contrato **interno** de um protótipo acadêmico. O motor **não calcula gravidade clínica** nesta versão: ele inspeciona a completude e a consistência técnica dos dados estruturados recebidos e sempre devolve a indicação `INDETERMINADA`. Não existe endpoint HTTP, persistência, integração com IA nem critério clínico ativo, autorizado ou validado. O resultado **não substitui** a avaliação nem a decisão do médico regulador. Todos os exemplos usam dados fictícios.

## Sumário

1. [Objetivo do motor](#1-objetivo-do-motor)
2. [Escopo e limitações](#2-escopo-e-limitações)
3. [Relação com o fluxo do TCC](#3-relação-com-o-fluxo-do-tcc)
4. [Separação entre relato, estruturação, validação, indicação e decisão](#4-separação-entre-relato-estruturação-validação-indicação-e-decisão)
5. [Pacotes e componentes implementados](#5-pacotes-e-componentes-implementados)
6. [Entrada: `DadosPreAvaliacao`](#6-entrada-dadospreavaliacao)
7. [Estados de `AchadoEstruturado`](#7-estados-de-achadoestruturado)
8. [Códigos de achados disponíveis](#8-códigos-de-achados-disponíveis)
9. [`EvidenciaRef` e suas invariantes](#9-evidenciaref-e-suas-invariantes)
10. [Pendências e conflitos](#10-pendências-e-conflitos)
11. [Saída: `ResultadoPreAvaliacao`](#11-saída-resultadopreavaliacao)
12. [Indicações previstas e indicação emitida](#12-indicações-previstas-e-indicação-emitida)
13. [Justificativa fixa](#13-justificativa-fixa)
14. [Incertezas implementadas](#14-incertezas-implementadas)
15. [Verificações técnicas e sua ordem](#15-verificações-técnicas-e-sua-ordem)
16. [Versionamento interno](#16-versionamento-interno)
17. [Determinismo e imutabilidade](#17-determinismo-e-imutabilidade)
18. [Dados ausentes e negativas explícitas](#18-dados-ausentes-e-negativas-explícitas)
19. [Exemplos sintéticos](#19-exemplos-sintéticos)
20. [Limitações das evidências declaradas](#20-limitações-das-evidências-declaradas)
21. [Limitações clínicas e acadêmicas](#21-limitações-clínicas-e-acadêmicas)
22. [Estratégia de testes](#22-estratégia-de-testes)
23. [Evoluções futuras](#23-evoluções-futuras)

## 1. Objetivo do motor

O `MotorPreAvaliacao` recebe um `DadosPreAvaliacao` (achados estruturados e pendências declaradas) e produz um `ResultadoPreAvaliacao`. O objetivo desta versão é estabelecer, de forma testável, o **contrato e a estrutura** de uma pré-avaliação preliminar e experimental:

- receber somente dados já estruturados, sem texto livre;
- inspecionar a completude e a consistência técnica desses dados;
- registrar de forma explícita **o que está incerto** (incertezas) e **quais verificações técnicas foram executadas**;
- nunca interpretar ausência de informação como baixa urgência;
- devolver sempre a indicação `INDETERMINADA`, porque não há critérios clínicos ativos.

O motor é um serviço de domínio puro, determinístico e sem estado (seções 5 e 17). Não é um classificador de risco.

## 2. Escopo e limitações

| Dentro do escopo (implementado) | Fora do escopo (não implementado) |
| --- | --- |
| Tipos imutáveis para a entrada e para a saída. | Qualquer regra ou critério clínico. |
| Inspeção técnica de completude e consistência. | Cálculo de gravidade, prioridade ou risco. |
| Catálogos fechados de achados, estados, pendências, incertezas e verificações. | Classificação Manchester oficial e seus fluxogramas. |
| Resultado fixo `INDETERMINADA`, com justificativa e versionamento. | Estruturação por IA, transcrição de áudio e integração com o relato estruturado. |
| Testes unitários do contrato. | Endpoint HTTP, persistência, despacho e seleção de hospitais. |

As limitações obrigatórias estão consolidadas na [seção 21](#21-limitações-clínicas-e-acadêmicas).

## 3. Relação com o fluxo do TCC

O fluxo-alvo do projeto é: **cidadão → central → médico regulador → equipe → hospital**.

Hoje existe, no código, apenas o início do fluxo: o registro técnico da ocorrência (`POST /api/v1/ocorrencias`, com status `RECEBIDA`). O motor está posicionado, conceitualmente, **entre o registro da ocorrência e o médico regulador**, como um apoio futuro à leitura dos dados estruturados. Essa posição é uma intenção de projeto, **não uma integração existente**:

- nenhum caso de uso chama o motor;
- nenhum adapter, controller ou configuração Spring o referencia (verificado por busca no código de produção e de teste fora dos seus próprios pacotes);
- não há etapas implementadas para "equipe" nem para "hospital".

A decisão clínica permanece integralmente com o médico regulador.

## 4. Separação entre relato, estruturação, validação, indicação e decisão

Cada responsabilidade abaixo é distinta. A coluna "Situação" diz o que existe no código.

| Responsabilidade | O que é | Situação |
| --- | --- | --- |
| **Relato original** | O texto da ocorrência informado pelo cidadão (`descricao`), registrado pelo fluxo existente. | Implementado (registro da ocorrência). |
| **Estruturação futura por IA** | Transformar o relato livre em achados estruturados e evidências. | **Não implementado.** Nenhum componente produz `DadosPreAvaliacao` a partir do relato. |
| **Validação técnica** | Invariantes dos tipos de entrada (seções 6 a 10) e verificações do motor (seção 15). Verifica **forma e consistência**, não a verdade clínica. | Implementado. |
| **Indicação preliminar** | `ResultadoPreAvaliacao`, sempre `INDETERMINADA` nesta versão. | Implementado, sem critérios clínicos. |
| **Decisão do regulador** | Julgamento clínico e decisão operacional. | Humana. Fora do sistema. |

Sobre a relação com o relato estruturado V1 ([contrato JSON V1](relato-estruturado-v1.md)): os dois contratos são **independentes**. `DadosPreAvaliacao` não possui identificador de ocorrência, e não existe conversão entre `RelatoEstruturado`/`EstadoInformacao` e `DadosPreAvaliacao`/`EstadoAchado`. O relato V1 contém somente a `queixaPrincipal` como texto, não representa resposta negativa e não é lido pelo motor.

A ocorrência mínima deve continuar disponível mesmo quando um enriquecimento futuro (estruturação por IA ou pré-avaliação) falhar. Isso é um **requisito arquitetural**. Ele ainda **não foi verificado por teste de integração**, pois o enriquecimento não está integrado ao fluxo de registro.

## 5. Pacotes e componentes implementados

Pacote base: `backend/src/main/java/br/com/pavanello/prehospitalar/ocorrencia/domain/`.

| Pacote | Elemento | Tipo | Papel |
| --- | --- | --- | --- |
| `model/preavaliacao` | `DadosPreAvaliacao` | `record` | Entrada: achados e pendências. |
| `model/preavaliacao` | `AchadoEstruturado` | `record` | Um achado: código, estado e evidências. |
| `model/preavaliacao` | `CodigoAchado` | `enum` | Catálogo fechado de achados. |
| `model/preavaliacao` | `EstadoAchado` | `enum` | `AFIRMADO`, `NEGADO_EXPLICITAMENTE`, `DESCONHECIDO`, `NAO_INFORMADO`. |
| `model/preavaliacao` | `EvidenciaRef` | `record` | Referência opaca: `fonte` (`UUID`) e `revisao` (`int`). |
| `model/preavaliacao` | `PendenciaDados` | `record` | Pendência declarada na entrada: motivo e evidências. |
| `model/preavaliacao` | `MotivoPendencia` | `enum` | `AMBIGUIDADE`, `CONFLITO`, `CONTEUDO_NAO_REPRESENTAVEL`. |
| `model/preavaliacao` | `ResultadoPreAvaliacao` | `record` | Saída: incertezas, verificações e dados considerados. |
| `model/preavaliacao` | `IndicacaoPreliminar` | `enum` | `ALTA`, `MODERADA`, `BAIXA`, `INDETERMINADA`. |
| `model/preavaliacao` | `CodigoJustificativaPreAvaliacao` | `enum` | Um único valor: `SEM_CRITERIOS_CLINICOS_ATIVOS`. |
| `model/preavaliacao` | `CodigoIncerteza` | `enum` | Cinco incertezas, cada uma ligada à verificação que a origina. |
| `model/preavaliacao` | `CodigoVerificacaoTecnica` | `enum` | Quatro verificações técnicas. |
| `service` | `MotorPreAvaliacao` | classe `final` | Serviço de domínio com o método público `avaliar(DadosPreAvaliacao)`. |

Os erros de dados usam `OcorrenciaInvalidaException` (`domain/model`), já existente, com `getCampo()` e `getCodigo()`. A mensagem tem o formato `Campo '<campo>' inválido: <CODIGO>` e não inclui o valor rejeitado.

Propriedades verificadas no código:

- o domínio do motor **não importa** Spring, JPA nem Jackson;
- nenhum desses elementos é um bean Spring, e nenhum código de produção fora dos pacotes acima os referencia;
- o motor não tem campos de instância nem dependências, e tem um único método público, `avaliar`;
- não há serialização JSON nem contrato HTTP para estes tipos.

## 6. Entrada: `DadosPreAvaliacao`

`public record DadosPreAvaliacao(List<AchadoEstruturado> achados, List<PendenciaDados> pendencias)`

| Componente | Regra |
| --- | --- |
| `achados` | Lista obrigatória. Pode ser vazia. Não pode ser `null` nem conter elementos `null`. |
| `pendencias` | Lista obrigatória. Pode ser vazia. Não pode ser `null` nem conter elementos `null`. |

- Violações lançam `OcorrenciaInvalidaException` com o campo (`achados` ou `pendencias`) e o código `OBRIGATORIO`.
- As listas são copiadas na construção (`List.copyOf`): ficam imutáveis, e alterações posteriores na lista original não afetam o objeto.
- A **ordem** de entrada é preservada.
- **Nada é deduplicado ou sobrescrito**: achados repetidos, ou do mesmo código com estados diferentes, são mantidos como foram informados.
- `versaoEsquema()` devolve a constante `1` (`DadosPreAvaliacao.VERSAO_ESQUEMA`). **Não é um componente do `record`**: o chamador não pode informá-la.
- Não há texto livre nem dados do cidadão: nenhum componente é do tipo texto (verificado por teste).
- Uma entrada vazia (`new DadosPreAvaliacao(List.of(), List.of())`) é **válida**.

## 7. Estados de `AchadoEstruturado`

`public record AchadoEstruturado(CodigoAchado codigo, EstadoAchado estado, List<EvidenciaRef> evidencias)`

| Estado | Significado | Evidências |
| --- | --- | --- |
| `AFIRMADO` | O achado foi declarado como presente. | Ao menos uma. |
| `NEGADO_EXPLICITAMENTE` | O achado foi declarado, de forma explícita, como ausente. | Ao menos uma. |
| `DESCONHECIDO` | Declarou-se que não se sabe se o achado está presente. | Ao menos uma. |
| `NAO_INFORMADO` | Nada foi informado sobre o achado. | **Nenhuma** (lista vazia). |

Regras de construção, na ordem verificada:

1. `codigo` `null`: `OBRIGATORIO` no campo `codigo`.
2. `estado` `null`: `OBRIGATORIO` no campo `estado`.
3. `evidencias` `null`, ou com elemento `null`: `OBRIGATORIO` no campo `evidencias`.
4. A lista é copiada de forma imutável.
5. `NAO_INFORMADO` com evidências: `COMBINACAO_INVALIDA` no campo `evidencias`.
6. Qualquer outro estado sem evidências: `OBRIGATORIO` no campo `evidencias`.

Ou seja: **toda declaração (afirmação, negativa ou desconhecimento) exige ao menos uma referência de evidência**, e a ausência de informação **não pode** vir acompanhada de evidência. Não há texto livre no achado.

Afirmação e negativa do mesmo código são **achados distintos** e podem coexistir (seção 10).

## 8. Códigos de achados disponíveis

`CodigoAchado` é um catálogo **fechado** com três valores:

| Código | Observação |
| --- | --- |
| `SANGRAMENTO` | Identificador técnico. Não define volume, local, causa nem gravidade. |
| `DIFICULDADE_RESPIRATORIA` | Identificador técnico. Não define critério de gravidade. |
| `ALTERACAO_RESPONSIVIDADE` | Identificador técnico. Não define escala nem critério de gravidade. |

Os códigos são apenas rótulos de achados. **Nenhum deles carrega regra clínica**: o motor não atribui peso, limiar ou prioridade a nenhum. O catálogo é pequeno por escolha de escopo e **não cobre** o conjunto de achados relevantes para uma avaliação clínica real.

## 9. `EvidenciaRef` e suas invariantes

`public record EvidenciaRef(UUID fonte, int revisao)`

É uma referência **opaca** à origem de uma informação: um identificador (`fonte`) e um número de revisão (`revisao`). Não carrega texto, trecho, posição, autor nem data.

| Componente | Invariante | Erro |
| --- | --- | --- |
| `fonte` | Não pode ser `null`. | `OBRIGATORIO` no campo `fonte`. |
| `revisao` | Deve ser maior que zero (`revisao <= 0` é rejeitado). | `FORMATO_INVALIDO` no campo `revisao`. |

- É imutável e comparada por conteúdo (`equals` e `hashCode` do `record`).
- A mensagem de erro não inclui o valor rejeitado.
- O que `fonte` e `revisao` **representam** (por exemplo, uma versão do relato) é uma convenção de quem produzir os dados. Esta versão **não define nem verifica** essa semântica (seção 20).

## 10. Pendências e conflitos

`public record PendenciaDados(MotivoPendencia motivo, List<EvidenciaRef> evidencias)`

Uma pendência é uma **declaração feita na entrada**: quem produziu os dados informa que há algo a esclarecer.

| Motivo (`MotivoPendencia`) | Uso previsto |
| --- | --- |
| `AMBIGUIDADE` | Informação ambígua. |
| `CONFLITO` | Informações em conflito, declaradas por quem produziu os dados. |
| `CONTEUDO_NAO_REPRESENTAVEL` | Conteúdo que não pôde ser representado nos achados do catálogo. |

Regras:

- `motivo` `null`: `OBRIGATORIO` no campo `motivo`.
- `evidencias` `null` ou com elemento `null`: `OBRIGATORIO` no campo `evidencias`.
- Diferentemente dos achados, a lista de evidências **pode ser vazia**: a pendência pode não ter evidência localizada.
- A lista é copiada de forma imutável, e a ordem é preservada.

### Comportamento do motor

- **Qualquer** pendência presente produz a incerteza `PENDENCIA_DECLARADA_NA_ENTRADA`, uma única vez, **sem distinguir o motivo**. O motor não interpreta `AMBIGUIDADE`, `CONFLITO` nem `CONTEUDO_NAO_REPRESENTAVEL`.
- O motor **não cria pendências**: todas vêm da entrada e são preservadas, na ordem, em `dadosConsiderados`.
- O motor **não resolve conflitos**. A única detecção automática relacionada a conflito é a coexistência de afirmação e negativa explícita do mesmo código (abaixo).

### Coexistência de afirmação e negativa

Se a entrada contém, para o **mesmo `CodigoAchado`**, ao menos um achado `AFIRMADO` e ao menos um `NEGADO_EXPLICITAMENTE`, o motor registra `POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES`.

- Nenhum dos achados é descartado, sobrescrito ou reordenado: ambos, com suas evidências, permanecem em `dadosConsiderados`.
- O motor **não decide** qual declaração prevalece. O nome indica uma **possível** divergência: as declarações podem ser reconciliáveis (por exemplo, referir-se a momentos distintos), e esta versão não modela o tempo.
- Afirmação e negativa de **códigos diferentes** não são divergência.
- Afirmação ou negativa com `DESCONHECIDO` do mesmo código **não** é divergência por esta regra.
- A detecção independe da ordem dos achados na entrada.

## 11. Saída: `ResultadoPreAvaliacao`

`public record ResultadoPreAvaliacao(List<CodigoIncerteza> incertezas, List<CodigoVerificacaoTecnica> verificacoesTecnicasExecutadas, DadosPreAvaliacao dadosConsiderados)`

O `record` tem **três componentes**. Os demais itens abaixo são **métodos de valor fixo**, definidos no código e **não informáveis** pelo chamador:

| Item | Tipo | Valor nesta versão | Origem |
| --- | --- | --- | --- |
| `incertezas` | `List<CodigoIncerteza>` | Depende da entrada (seção 14). | Componente |
| `verificacoesTecnicasExecutadas` | `List<CodigoVerificacaoTecnica>` | Sempre as quatro, na ordem da seção 15. | Componente |
| `dadosConsiderados` | `DadosPreAvaliacao` | A própria entrada recebida. | Componente |
| `indicacao()` | `IndicacaoPreliminar` | `INDETERMINADA` | Método fixo |
| `codigoJustificativa()` | `CodigoJustificativaPreAvaliacao` | `SEM_CRITERIOS_CLINICOS_ATIVOS` | Método fixo |
| `justificativa()` | `String` | Descrição do código acima (seção 13). | Método fixo |
| `versaoMotor()` | `String` | `0.1.0` | Método fixo |
| `versaoRegras()` | `String` | `SEM_REGRAS_CLINICAS` | Método fixo |
| `carater()` | `String` | `PRELIMINAR` | Método fixo |
| `experimental()` | `boolean` | `true` | Método fixo |

### Invariantes do construtor

O construtor é público e, por isso, **revalida** o que recebe. Esse é um segundo ponto de defesa, independente do motor: não é possível construir um resultado que oculte ou invente incertezas. Quanto às verificações técnicas, o construtor apenas **valida a sequência esperada** das quatro verificações; essa validação **não comprova que elas foram executadas**, pois o construtor, sendo público, pode ser chamado fora do motor. A execução real é feita por `MotorPreAvaliacao.avaliar`, que executa as quatro verificações e registra seus códigos. A ordem das verificações do construtor é:

1. `incertezas` `null` ou com elemento `null`: `OBRIGATORIO` no campo `incertezas`.
2. `verificacoesTecnicasExecutadas` `null` ou com elemento `null`: `OBRIGATORIO` no campo `verificacoesTecnicasExecutadas`.
3. `dadosConsiderados` `null`: `OBRIGATORIO` no campo `dadosConsiderados`.
4. Códigos duplicados em `incertezas`: `COMBINACAO_INVALIDA` no campo `incertezas`. O mesmo vale para `verificacoesTecnicasExecutadas`.
5. O **conjunto** de `incertezas` deve ser **exatamente** o conjunto derivado de `dadosConsiderados` pelas mesmas definições da seção 14. Omitir uma incerteza presente, ou declarar uma inexistente, é `COMBINACAO_INVALIDA` no campo `incertezas`. O construtor valida o conjunto, **não a ordem**.
6. `verificacoesTecnicasExecutadas` deve ser **exatamente** a sequência da seção 15, na ordem. Lista vazia, parcial, fora de ordem ou com repetição é `COMBINACAO_INVALIDA` no campo `verificacoesTecnicasExecutadas`.

O resultado **não contém** texto livre, dados do cidadão, regras clínicas nem histórico de execução de regras (verificado por teste).

## 12. Indicações previstas e indicação emitida

`IndicacaoPreliminar` declara quatro valores, nesta ordem: `ALTA`, `MODERADA`, `BAIXA` e `INDETERMINADA`.

- **`ALTA`, `MODERADA` e `BAIXA` existem apenas no `enum`**, como vocabulário previsto para uma evolução futura. **Nenhum código as produz.** `ResultadoPreAvaliacao.indicacao()` não tem ramificação: ele retorna a constante `INDETERMINADA`.
- **Indicação efetivamente emitida nesta versão: somente `INDETERMINADA`**, para **qualquer** entrada válida.

Pontos de interpretação:

- `INDETERMINADA` significa que **o motor não produziu indicação**, porque não há critérios clínicos ativos. **Não significa baixa prioridade assistencial**, nem ausência de risco.
- A presença de um achado `AFIRMADO` não gera `ALTA`, e a negativa explícita não gera `BAIXA`. Isso é verificado por teste (seção 22).
- Esses valores **não são classificação Manchester**: não há cores, fluxogramas, discriminadores nem tempos-alvo.

## 13. Justificativa fixa

`CodigoJustificativaPreAvaliacao` possui um único valor:

| Código | Descrição (`descricao()` e `justificativa()`) |
| --- | --- |
| `SEM_CRITERIOS_CLINICOS_ATIVOS` | `Não há critérios clínicos ativos para produzir uma indicação preliminar.` |

- `codigoJustificativa()` sempre devolve `SEM_CRITERIOS_CLINICOS_ATIVOS`, e `justificativa()` devolve a descrição desse código.
- A justificativa é **fixa**: não reproduz dados da entrada (verificado por teste, que confere a ausência do identificador da fonte e do código do achado no texto).
- Ela explica **por que não há indicação**, e não por que o caso seria leve ou grave.

## 14. Incertezas implementadas

`CodigoIncerteza` possui cinco códigos. Cada um está ligado à verificação técnica que o origina (`verificacaoDeOrigem()`). Os códigos descrevem **a qualidade técnica dos dados**, e não têm significado clínico nem peso.

| Código | Verificação de origem | Condição |
| --- | --- | --- |
| `SEM_ACHADOS_ESTRUTURADOS` | `PRESENCA_ACHADOS` | A lista `achados` está vazia. |
| `ACHADO_DESCONHECIDO` | `ESTADOS_ACHADOS` | Existe ao menos um achado em `DESCONHECIDO`. |
| `ACHADO_NAO_INFORMADO` | `ESTADOS_ACHADOS` | Existe ao menos um achado em `NAO_INFORMADO`. |
| `PENDENCIA_DECLARADA_NA_ENTRADA` | `PRESENCA_PENDENCIAS` | A lista `pendencias` não está vazia. |
| `POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES` | `COEXISTENCIA_AFIRMACAO_NEGACAO` | Existe um mesmo código com achado `AFIRMADO` e achado `NEGADO_EXPLICITAMENTE`. |

Regras de emissão:

- **Sem repetição:** cada código aparece no máximo uma vez, mesmo com vários achados ou pendências que o justifiquem.
- **Ordem canônica:** o motor acumula as incertezas em um `EnumSet` e as devolve na ordem de declaração do `enum` (a ordem da tabela acima), **independentemente** da ordem da entrada (verificado por teste).
- **Nenhuma incerteza** é gerada para um achado `AFIRMADO` ou `NEGADO_EXPLICITAMENTE` isolados. Lista vazia de incertezas **não significa** "sem risco": significa apenas que as quatro verificações técnicas não encontraram o que procuram.
- Os códigos `ACHADO_DESCONHECIDO` e `ACHADO_NAO_INFORMADO` são **distintos**: o primeiro é desconhecimento declarado, e o segundo é ausência de informação.

## 15. Verificações técnicas e sua ordem

`CodigoVerificacaoTecnica` possui quatro códigos, e o motor executa **as quatro**, sempre, nesta ordem:

| Ordem | Verificação | O que inspeciona | Incerteza que pode gerar |
| --- | --- | --- | --- |
| 1 | `PRESENCA_ACHADOS` | Se há ao menos um achado. | `SEM_ACHADOS_ESTRUTURADOS` |
| 2 | `ESTADOS_ACHADOS` | Estados `DESCONHECIDO` e `NAO_INFORMADO`. | `ACHADO_DESCONHECIDO`, `ACHADO_NAO_INFORMADO` |
| 3 | `PRESENCA_PENDENCIAS` | Se há ao menos uma pendência declarada. | `PENDENCIA_DECLARADA_NA_ENTRADA` |
| 4 | `COEXISTENCIA_AFIRMACAO_NEGACAO` | Afirmação e negativa explícita do mesmo código. | `POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES` |

- `verificacoesTecnicasExecutadas` contém sempre essas quatro, nessa ordem, **inclusive para entrada vazia** e quando nenhuma incerteza é gerada.
- A lista registra o que foi **executado**, e não o que foi **encontrado**. Verificações não implementadas não aparecem.
- O construtor de `ResultadoPreAvaliacao` exige a sequência exata das quatro verificações (seção 11), mas isso não prova execução: somente a execução de `MotorPreAvaliacao.avaliar` permite afirmar que essas operações foram realizadas.
- Estas verificações são **técnicas**. Nenhuma delas é uma regra clínica.

## 16. Versionamento interno

Há três marcadores independentes, todos **constantes no código**:

| Marcador | Onde | Valor | Significado |
| --- | --- | --- | --- |
| Versão do esquema de entrada | `DadosPreAvaliacao.versaoEsquema()` | `1` | Versão da estrutura de `DadosPreAvaliacao`. |
| Versão do motor | `ResultadoPreAvaliacao.versaoMotor()` (`VERSAO_MOTOR`) | `0.1.0` | Versão do comportamento do motor. |
| Versão das regras | `ResultadoPreAvaliacao.versaoRegras()` (`VERSAO_REGRAS`) | `SEM_REGRAS_CLINICAS` | Indica que **não há conjunto de regras clínicas**. |

Complementam o resultado `carater()` (`PRELIMINAR`) e `experimental()` (`true`).

- `SEM_REGRAS_CLINICAS` **não é um número de versão**: é a declaração explícita de que nenhum conjunto de regras é aplicado.
- Os valores são constantes, não configuráveis e **não persistidos**: não existe persistência do resultado.
- Quando existirem regras clínicas, deverá haver uma versão de regras real. Isso não está implementado.

## 17. Determinismo e imutabilidade

**Determinismo.** `MotorPreAvaliacao.avaliar` é uma função da entrada:

- a classe é `final`, sem campos de instância e sem dependências;
- o código do motor e dos tipos não usa relógio, aleatoriedade, E/S, estado global nem configuração (verificado por busca no código);
- a mesma entrada, ou entradas equivalentes, produzem resultados iguais em execuções repetidas (verificado por teste);
- a ordem das incertezas e das verificações é fixa (seções 14 e 15);
- a ordem dos achados e das pendências da entrada é preservada em `dadosConsiderados`.

**Imutabilidade.**

- Todos os tipos de dados são `record`s ou `enum`s, com componentes `private final`.
- As listas são copiadas por `List.copyOf` na construção: são imutáveis (`UnsupportedOperationException` em qualquer modificação), e alterar a lista original depois não afeta o objeto.
- O motor **não altera a entrada**. `dadosConsiderados` é a **mesma referência** da entrada recebida (`assertSame` no teste), o que é seguro porque `DadosPreAvaliacao` é imutável.
- A igualdade é por conteúdo (`equals` e `hashCode` do `record`).

## 18. Dados ausentes e negativas explícitas

O motor distingue quatro situações e **não converte nenhuma em baixa urgência**:

| Situação nos dados | Estado / mecanismo | Incerteza gerada | Efeito na indicação |
| --- | --- | --- | --- |
| Nenhum achado informado | Lista `achados` vazia | `SEM_ACHADOS_ESTRUTURADOS` | Nenhum: `INDETERMINADA` |
| Achado sem informação | `NAO_INFORMADO` | `ACHADO_NAO_INFORMADO` | Nenhum: `INDETERMINADA` |
| Desconhecimento declarado | `DESCONHECIDO` | `ACHADO_DESCONHECIDO` | Nenhum: `INDETERMINADA` |
| Negativa explícita | `NEGADO_EXPLICITAMENTE` | Nenhuma | Nenhum: `INDETERMINADA` |

Diretrizes:

- **Ausência de informação não implica ausência de risco.** `NAO_INFORMADO` e uma lista de achados vazia significam apenas que não há dado.
- **Negativa explícita não é liberação clínica.** `NEGADO_EXPLICITAMENTE` registra que uma fonte declarou o achado como ausente. O motor a preserva e exige evidência para ela, mas **não a trata como garantia de segurança** e não a converte em `BAIXA`.
- `DESCONHECIDO` (desconhecimento **declarado**, com evidência) e `NAO_INFORMADO` (nada declarado, sem evidência) são estados e incertezas distintos.
- Esse comportamento é coberto por testes que varrem todas as combinações possíveis (seção 22).

Diferença em relação ao relato estruturado V1: o V1 **não representa resposta negativa** (`NAO_INFORMADO` e `DESCONHECIDO` não são negativas). `EstadoAchado` introduz `NEGADO_EXPLICITAMENTE`, mas, como não há conversão entre os dois contratos, nada hoje produz esse estado a partir do relato.

## 19. Exemplos sintéticos

Os exemplos usam **somente** construtores e métodos existentes no código. Os identificadores são fictícios, sem dados reais ou pessoais. Os resultados abaixo foram obtidos executando estes mesmos trechos contra as classes compiladas do projeto.

Importações comuns (pacote base `br.com.pavanello.prehospitalar.ocorrencia.domain`):

```java
import java.util.List;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.AchadoEstruturado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.DadosPreAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EvidenciaRef;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.PendenciaDados;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.ResultadoPreAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.service.MotorPreAvaliacao;

MotorPreAvaliacao motor = new MotorPreAvaliacao();

EvidenciaRef evidencia = new EvidenciaRef(UUID.fromString("00000000-0000-4000-8000-000000000001"), 1);
EvidenciaRef outraEvidencia = new EvidenciaRef(UUID.fromString("00000000-0000-4000-8000-000000000002"), 1);
```

Em todos os exemplos, os métodos fixos do resultado são os mesmos:

| Método | Valor |
| --- | --- |
| `indicacao()` | `INDETERMINADA` |
| `codigoJustificativa()` | `SEM_CRITERIOS_CLINICOS_ATIVOS` |
| `justificativa()` | `Não há critérios clínicos ativos para produzir uma indicação preliminar.` |
| `verificacoesTecnicasExecutadas()` | `[PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS, COEXISTENCIA_AFIRMACAO_NEGACAO]` |
| `versaoMotor()` / `versaoRegras()` | `0.1.0` / `SEM_REGRAS_CLINICAS` |
| `carater()` / `experimental()` | `PRELIMINAR` / `true` |

Cada exemplo mostra, portanto, apenas o que varia, principalmente `incertezas()`.

### Exemplo 1: `DadosPreAvaliacao` vazio

```java
DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(), List.of());
ResultadoPreAvaliacao resultado = motor.avaliar(dados);
```

| Item | Valor |
| --- | --- |
| `incertezas()` | `[SEM_ACHADOS_ESTRUTURADOS]` |
| `indicacao()` | `INDETERMINADA` |

A ausência de dados **não** resulta em `BAIXA`.

### Exemplo 2: um achado afirmado com evidência

```java
DadosPreAvaliacao dados = new DadosPreAvaliacao(
        List.of(new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(evidencia))),
        List.of());
ResultadoPreAvaliacao resultado = motor.avaliar(dados);
```

| Item | Valor |
| --- | --- |
| `incertezas()` | `[]` |
| `indicacao()` | `INDETERMINADA` |

Um achado afirmado **não** gera `ALTA`, porque nenhuma regra clínica está ativa. A lista vazia de incertezas só indica que as verificações técnicas não encontraram lacunas.

### Exemplo 3: um achado desconhecido

```java
DadosPreAvaliacao dados = new DadosPreAvaliacao(
        List.of(new AchadoEstruturado(
                CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.DESCONHECIDO, List.of(evidencia))),
        List.of());
ResultadoPreAvaliacao resultado = motor.avaliar(dados);
```

| Item | Valor |
| --- | --- |
| `incertezas()` | `[ACHADO_DESCONHECIDO]` |
| `indicacao()` | `INDETERMINADA` |

Variação com os outros dois estados: um achado `NAO_INFORMADO` é criado **sem evidências**, e uma negativa explícita é criada **com** evidência:

```java
DadosPreAvaliacao dados = new DadosPreAvaliacao(
        List.of(
                new AchadoEstruturado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO, List.of()),
                new AchadoEstruturado(
                        CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(evidencia))),
        List.of());
```

Resultado: `incertezas()` é `[ACHADO_NAO_INFORMADO]` e `indicacao()` é `INDETERMINADA`. A negativa explícita não gera incerteza e não produz `BAIXA`.

### Exemplo 4: afirmação e negativa coexistentes

```java
DadosPreAvaliacao dados = new DadosPreAvaliacao(
        List.of(
                new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(evidencia)),
                new AchadoEstruturado(
                        CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(outraEvidencia))),
        List.of());
ResultadoPreAvaliacao resultado = motor.avaliar(dados);
```

| Item | Valor |
| --- | --- |
| `incertezas()` | `[POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES]` |
| `dadosConsiderados().achados()` | Os **dois** achados, na ordem informada, com suas evidências. |
| `indicacao()` | `INDETERMINADA` |

O motor sinaliza a possível divergência, **preserva ambas as declarações** e não decide qual delas prevalece.

### Exemplo 5: pendência declarada

```java
DadosPreAvaliacao dados = new DadosPreAvaliacao(
        List.of(new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(evidencia))),
        List.of(new PendenciaDados(MotivoPendencia.AMBIGUIDADE, List.of(evidencia))));
ResultadoPreAvaliacao resultado = motor.avaliar(dados);
```

| Item | Valor |
| --- | --- |
| `incertezas()` | `[PENDENCIA_DECLARADA_NA_ENTRADA]` |
| `dadosConsiderados().pendencias()` | A pendência informada, preservada. |
| `indicacao()` | `INDETERMINADA` |

### Exemplos de rejeição

| Situação | Campo | Código |
| --- | --- | --- |
| `new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of())` | `evidencias` | `OBRIGATORIO` |
| `new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO, List.of(evidencia))` | `evidencias` | `COMBINACAO_INVALIDA` |
| `new EvidenciaRef(null, 1)` | `fonte` | `OBRIGATORIO` |
| `new EvidenciaRef(fonte, 0)` | `revisao` | `FORMATO_INVALIDO` |
| `motor.avaliar(null)` | `dados` | `OBRIGATORIO` |

Todas lançam `OcorrenciaInvalidaException`. Nenhum exemplo apresenta `ALTA`, `MODERADA` ou `BAIXA` como saída do motor, porque ele **não as produz**.

## 20. Limitações das evidências declaradas

`EvidenciaRef` é uma **declaração**, não uma prova. O código **não**:

- verifica se a `fonte` existe ou se pode ser resolvida (não há resolvedor, repositório ou catálogo de fontes);
- verifica se a `revisao` existe para a `fonte`, nem se é a mais recente;
- verifica se a evidência **sustenta** o estado do achado (por exemplo, que uma fonte referenciada em uma afirmação realmente diga isso);
- verifica autoria, autenticidade, integridade ou data da evidência;
- elimina evidências repetidas, dentro de um achado ou entre achados: o mesmo `EvidenciaRef` pode ser usado em vários achados e pendências;
- limita a quantidade de evidências por achado ou pendência, nem de achados na entrada;
- armazena trecho de texto, posição no relato ou qualquer conteúdo do cidadão.

A semântica de `fonte` e `revisao` é uma convenção de quem produzir os dados. A rastreabilidade entre um achado e o relato original **depende dessa convenção**, que ainda não foi definida nem implementada. Nenhuma garantia de proveniência deve ser inferida do tipo.

Do mesmo modo, uma pendência pode existir **sem** evidência, e o motor só confirma que ela foi declarada, não que é procedente.

## 21. Limitações clínicas e acadêmicas

**Limitações obrigatórias desta versão:**

1. O motor **não calcula gravidade clínica** nesta versão.
2. `ALTA`, `MODERADA` e `BAIXA` **existem no `enum`, mas não são emitidas**.
3. `INDETERMINADA` **não significa baixa prioridade assistencial**.
4. **Ausência de informação não implica ausência de risco.**
5. A estruturação por IA **ainda não está integrada**.
6. A API HTTP **não expõe** o motor.
7. O motor **não persiste** resultados.
8. O motor **não realiza despacho**.
9. O motor **não seleciona hospitais**.
10. O motor **não implementa os fluxogramas oficiais do Manchester**.
11. **Não existem critérios clínicos ativos, autorizados ou validados.**
12. O resultado **não substitui avaliação ou decisão médica**. O médico regulador mantém integralmente a responsabilidade pela decisão clínica.
13. A ocorrência mínima **deve continuar disponível** mesmo quando o enriquecimento futuro falhar. Este é um **requisito arquitetural**; **não foi verificado por teste de integração**, porque o enriquecimento ainda não está integrado ao fluxo.

**Limitações acadêmicas e de validação:**

- Não existe validação clínica, nem avaliação com profissionais de saúde, nem estudo de acurácia, sensibilidade ou segurança.
- O catálogo de três achados é uma escolha de escopo e não representa uma cobertura clínica adequada.
- Os testes comprovam o **comportamento do código** descrito neste documento. Eles **não** comprovam adequação clínica, desempenho, segurança operacional nem conformidade com a LGPD.
- Qualquer regra de classificação futura exigirá fonte e justificativa documentadas, conforme `AGENTS-projeto.md`, e validação adequada antes de qualquer uso fora do protótipo.
- O projeto é um artefato acadêmico: não é um serviço de emergência e não substitui os números 192 (SAMU) e 193 (Bombeiros).
- Use somente dados fictícios ou anonimizados.

## 22. Estratégia de testes

Todos os testes do motor são **unitários puros**: sem Spring, sem Docker e sem banco (verificado: nenhuma importação de Spring ou Testcontainers).

A coluna "Execuções" é a contagem de casos de teste informada pelo Surefire em `clean verify`, na data desta documentação, e inclui as execuções de testes parametrizados.

| Classe (pacote `ocorrencia/domain/...`) | Execuções | Cobertura |
| --- | --- | --- |
| `model/preavaliacao/EvidenciaRefTest` | 13 | Preservação de `fonte` e `revisao`, rejeição de `fonte` nula e de revisão não positiva, mensagem sem o valor rejeitado, igualdade e imutabilidade, e contrato restrito a identificador opaco e revisão. |
| `model/preavaliacao/AchadoEstruturadoTest` | 26 | Os quatro estados, o catálogo de códigos, evidência obrigatória por estado e proibida em `NAO_INFORMADO`, rejeição de nulos, cópia defensiva e imutabilidade, coexistência de achados e ausência de texto livre. |
| `model/preavaliacao/PendenciaDadosTest` | 16 | Os três motivos, pendência com e sem evidência, rejeição de nulos, cópia defensiva, imutabilidade e ausência de texto livre. |
| `model/preavaliacao/DadosPreAvaliacaoTest` | 19 | Entrada vazia, preservação de ordem, de repetições e de achados conflitantes, versão de esquema fixa e não informável, rejeição de nulos, cópia defensiva, igualdade e ausência de texto livre. |
| `model/preavaliacao/ResultadoPreAvaliacaoTest` | 41 | Catálogos de indicação, justificativa, incertezas e verificações, valores fixos de indicação, justificativa, versões, caráter e marcador experimental, componentes informáveis, rejeição de nulos e duplicados, rejeição de incertezas ocultas ou inexistentes, exigência da sequência exata de verificações, imutabilidade e igualdade. |
| `service/MotorPreAvaliacaoTest` | 29 | Cada estado e cada incerteza, preservação de pendências e evidências, divergência independente da ordem, ordem canônica das incertezas, repetibilidade, não alteração da entrada, imutabilidade das coleções do resultado, ausência de `ALTA`, `MODERADA` e `BAIXA` por qualquer combinação, verificações executadas, justificativa sem dados da entrada, e serviço sem estado nem dependências. |

Destaque: o teste `nenhumaCombinacaoDeAchadosEPendenciasProduzPrioridadeClinica` avalia todas as sequências de 0 a 3 achados, escolhidos entre os 12 possíveis (3 códigos × 4 estados), cada uma com e sem pendência: `2 × (1 + 12 + 144 + 1728) = 3770` entradas. Para cada uma, confere indicação, justificativa, incertezas (contra um **oráculo escrito de forma independente do motor**), verificações e preservação da entrada.

Os testes de reflexão (`record`s e campos privados e finais, ausência de componentes textuais, motor `final` e sem estado) protegem as propriedades de imutabilidade, de ausência de texto livre e de ausência de dependências.

O que os testes **não** cobrem: integração com o fluxo de registro, falha de enriquecimento sem perda da ocorrência (requisito arquitetural da seção 21, item 13), HTTP, persistência, concorrência e qualquer aspecto clínico.

Para executar somente estes testes, a partir da raiz do repositório:

```bash
JAVA_HOME=/usr/lib/jvm/java-25-openjdk \
./backend/mvnw -f backend/pom.xml test \
  -Dtest='EvidenciaRefTest,AchadoEstruturadoTest,PendenciaDadosTest,DadosPreAvaliacaoTest,ResultadoPreAvaliacaoTest,MotorPreAvaliacaoTest'
```

A regressão completa é descrita no [README](../../README.md#testes-e-build).

## 23. Evoluções futuras

**Nenhum item desta seção está implementado.** São possibilidades registradas para orientar a continuidade do projeto, e não fazem parte do escopo atual.

- **Estruturação por IA:** produzir `DadosPreAvaliacao` a partir do relato livre, com `EvidenciaRef` apontando para a origem. Em conformidade com `AGENTS-projeto.md`, IA e voz são evoluções futuras, fora do núcleo inicial. Exigirá definir a semântica de `fonte` e `revisao`, e o tratamento de falha sem prejuízo da ocorrência mínima.
- **Integração ao fluxo:** um caso de uso que invoque o motor, com verificação de existência da ocorrência, autenticação e autorização, e **teste de integração** da garantia de que a ocorrência mínima permanece disponível quando o enriquecimento falhar.
- **Exposição e persistência:** endpoint HTTP, contrato OpenAPI e persistência do resultado, com migration própria. Exigirá nova decisão de contrato e de modelo de dados.
- **Critérios clínicos:** regras com fonte e justificativa documentadas, aprovação e validação clínica, versão de regras real (em substituição a `SEM_REGRAS_CLINICAS`) e eventual emissão de `ALTA`, `MODERADA` ou `BAIXA`.
- **Manchester:** qualquer vínculo com fluxogramas oficiais exigirá análise de licenciamento, de fonte e de validação. Não é derivado deste contrato.
- **Catálogo e modelo de dados:** novos códigos de achado, tratamento temporal das declarações (para distinguir divergência de mudança de estado), semântica própria para os motivos de pendência e revisão do versionamento do esquema de entrada.
- **Integração com o relato estruturado V1:** conversão entre `EstadoInformacao` e `EstadoAchado`, considerando que o V1 não representa negativa explícita.
