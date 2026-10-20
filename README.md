# Sistema de Apoio Pré-Hospitalar

## Problema

O atendimento pré-hospitalar de urgência depende da coleta, da organização e do compartilhamento rápido de informações sobre o paciente. Quando esses dados são registrados de forma incompleta, desestruturada ou transmitidos tardiamente, a continuidade da assistência pode ser prejudicada e a unidade hospitalar receptora dispõe de menos tempo para se preparar para a chegada do paciente.

## Objetivo

Desenvolver um sistema web para apoiar o registro estruturado das informações obtidas durante o atendimento pré-hospitalar, a realização de uma classificação inicial de risco e a comunicação antecipada dos dados relevantes à unidade hospitalar receptora. A solução busca contribuir para a organização do fluxo de informações entre as equipes envolvidas e para a continuidade do atendimento.

## Limites do sistema

- O sistema atua como ferramenta de apoio e não substitui a avaliação dos profissionais de saúde.
- A classificação apresentada não substitui protocolos clínicos, a regulação médica ou a tomada de decisão humana.
- O sistema não realiza diagnóstico médico nem prescreve condutas ou tratamentos.
- O projeto não pressupõe integração real com o SAMU, o SUS ou sistemas hospitalares em seu escopo inicial.
- As interfaces e comunicações externas poderão ser simuladas para fins de desenvolvimento e avaliação acadêmica.

## Status

Projeto em desenvolvimento como artefato computacional de Trabalho de Conclusão de Curso.

**Implementado:** o fluxo interno de registro de ocorrência com persistência em PostgreSQL, invocado por meio do caso de uso `RegistrarOcorrenciaUseCase`.

- Modelo de domínio de ocorrência: `Ocorrencia`, `OcorrenciaId`, `Localizacao` e `StatusOcorrencia`.
- Caso de uso de registro, com portas hexagonais de entrada e de saída.
- Implementação do serviço de registro (`RegistrarOcorrenciaService`).
- Persistência PostgreSQL: migration Flyway `V1`, entidade e adapter JPA.
- Composição Spring das dependências.
- Testes unitários e testes de integração transacionais com PostgreSQL descartável.
- Infraestrutura local: PostgreSQL com Docker Compose e configuração de conexão por variáveis de ambiente.

**Não implementado:** endpoint HTTP para registro de ocorrência. Não existe controller de ocorrência: hoje o registro só pode ser exercitado por código (por exemplo, pelos testes). Um cidadão ainda não consegue registrar uma ocorrência por navegador ou por qualquer outro cliente HTTP.

Também não há integração com SAMU, Bombeiros ou hospitais, nem autenticação ou autorização. Veja [Limitações conhecidas](#limitações-conhecidas).

## Estrutura atual

- `backend/`: API Java/Spring Boot e testes.
- `infra/`: Docker Compose e exemplo de configuração do PostgreSQL.
- `AGENTS-projeto.md`: instruções específicas para agentes de desenvolvimento.

## Tecnologias

- Java 25.
- Spring Boot 4.1.1.
- Maven Wrapper.
- Spring MVC.
- Spring Data JPA e Hibernate.
- PostgreSQL 17.
- Flyway.
- Testcontainers.
- JUnit Jupiter.

## Arquitetura

O backend é uma aplicação única, organizada segundo DDD pragmático e arquitetura hexagonal. O código do contexto de ocorrência fica em `backend/src/main/java/br/com/pavanello/prehospitalar/ocorrencia/`, dividido em três camadas:

| Camada | Responsabilidade |
| --- | --- |
| `domain` | Regras e modelos do negócio. Não depende de Spring nem de JPA. |
| `application` | Casos de uso, comandos, resultados e portas de entrada e de saída. |
| `infrastructure` | Persistência, adapters e composição Spring. |

A camada `application` não é totalmente livre de framework: `RegistrarOcorrenciaService` usa a anotação `@Transactional` do Spring.

### Fluxo implementado

```text
RegistrarOcorrenciaUseCase
    |
    v
RegistrarOcorrenciaService
    |
    v
OcorrenciaRepository
    |
    v
OcorrenciaRepositoryJpaAdapter
    |
    v
SpringDataOcorrenciaRepository
    |
    v
PostgreSQL 17
```

Atualmente nada fora dos testes invoca `RegistrarOcorrenciaUseCase`.

### Responsabilidades

| Elemento | Responsabilidade |
| --- | --- |
| `Ocorrencia` | Agregado. Valida e normaliza descrição e telefone, exige localização e define o status inicial `RECEBIDA`. |
| `OcorrenciaId` | Identificador tipado, que encapsula um `UUID`. `generate()` cria um novo valor. |
| `Localizacao` | Objeto de valor. Aceita coordenadas, endereço informado ou ambos; coordenadas devem vir em par e dentro dos intervalos válidos. |
| `StatusOcorrencia` | Enumeração do estado da ocorrência. Só existe `RECEBIDA`. |
| `RegistrarOcorrenciaCommand` | Contrato interno de entrada do caso de uso: descrição, telefone de contato e localização. |
| `LocalizacaoInput` | Contrato interno com latitude, longitude e endereço informado, usado pelo comando. |
| `RegistrarOcorrenciaResult` | Contrato interno de saída: identificador, status e instante de registro. |
| `RegistrarOcorrenciaService` | Implementa o caso de uso: monta a localização, gera o identificador, obtém e trunca o instante, cria o agregado, chama a porta de saída e devolve o resultado. |
| `OcorrenciaRepository` | Porta de saída. Declara apenas `save(Ocorrencia)`. |

`RegistrarOcorrenciaCommand`, `LocalizacaoInput` e `RegistrarOcorrenciaResult` são contratos **internos** da aplicação, não DTOs HTTP. Ainda não existe contrato HTTP.

### Composição Spring

`RegistrarOcorrenciaService` não possui `@Service`. Ele é construído por configuração explícita, e o Spring o envolve em um proxy transacional. Quem o utiliza recebe o bean gerenciado, referenciado pela interface `RegistrarOcorrenciaUseCase`.

| Elemento | Papel |
| --- | --- |
| `OcorrenciaApplicationConfiguration` | Fornece `Clock.systemUTC()` (bean `ocorrenciaClock`). |
| `OcorrenciaUseCaseConfiguration` | Registra `RegistrarOcorrenciaUseCase`, construindo `RegistrarOcorrenciaService` com o repositório e o `Clock` reais. |
| `OcorrenciaPersistenceConfiguration` | Registra o mapper (`OcorrenciaJpaMapper`) e a porta de saída (`OcorrenciaRepository`, implementada por `OcorrenciaRepositoryJpaAdapter`). |
| `SpringDataOcorrenciaRepository` | Interface Spring Data JPA, implementada pelo Spring, que dá acesso à tabela `ocorrencias`. |

As configurações ficam em `infrastructure/configuration/` e `infrastructure/persistence/jpa/`.

## Persistência e Flyway

O Flyway é responsável pelas alterações versionadas do schema. O Hibernate está configurado com `ddl-auto: validate`: ele apenas valida o mapeamento contra o schema existente e **não cria nem atualiza tabelas**.

A migration atual é `backend/src/main/resources/db/migration/V1__create_ocorrencias.sql`, que cria a tabela `ocorrencias`. O Flyway guarda o histórico na tabela `flyway_schema_history`: cada migration é aplicada uma única vez por banco, e as já aplicadas são validadas a cada inicialização. O Flyway está habilitado na aplicação, portanto a V1 é aplicada ao banco quando a API inicia sobre um banco que ainda não a tem.

### Tabela `ocorrencias`

| Coluna | Tipo SQL | Nulo |
| --- | --- | --- |
| `id` | `UUID` | Não |
| `descricao` | `TEXT` | Não |
| `telefone_contato` | `VARCHAR(16)` | Não |
| `latitude` | `DOUBLE PRECISION` | Sim |
| `longitude` | `DOUBLE PRECISION` | Sim |
| `endereco_informado` | `TEXT` | Sim |
| `status` | `VARCHAR(20)` | Não |
| `registrada_em` | `TIMESTAMPTZ(6)` | Não |

Constraints definidas na V1:

| Constraint | Regra |
| --- | --- |
| `pk_ocorrencias` | Chave primária em `id`. |
| `ck_ocorrencias_descricao` | De 1 a 4000 caracteres e diferente de vazio após `BTRIM`. |
| `ck_ocorrencias_telefone_contato` | Formato `^[+][1-9][0-9]{1,14}$`. |
| `ck_ocorrencias_status` | Somente `RECEBIDA`. |
| `ck_ocorrencias_coordenadas_em_par` | Latitude e longitude são ambas nulas ou ambas preenchidas. |
| `ck_ocorrencias_latitude` | Nula ou entre -90 e 90. |
| `ck_ocorrencias_longitude` | Nula ou entre -180 e 180. |
| `ck_ocorrencias_endereco_informado` | Nulo ou de 1 a 500 caracteres e diferente de vazio após `BTRIM`. |
| `ck_ocorrencias_localizacao_obrigatoria` | Exige coordenadas ou endereço informado. |
| `ck_ocorrencias_registrada_em_finita` | `registrada_em` deve ser um instante finito. |

A migration não cria índices além do que decorre da chave primária.

### Comportamento da persistência

- **Identificador:** o `UUID` é atribuído pela aplicação (`OcorrenciaId.generate()`), não pelo banco.
- **`Persistable<UUID>`:** como o identificador já vem preenchido, `OcorrenciaJpaEntity` implementa `Persistable<UUID>` e se considera nova até ser persistida ou carregada. Assim, o Spring Data não faz consulta prévia para decidir entre inserir e atualizar.
- **Mapeamento:** `OcorrenciaJpaMapper.toNewEntity` converte o agregado em uma entidade nova. Não existe o mapeamento inverso, pois ainda não há consulta.
- **Semântica de INSERT:** cada registro gera um `INSERT`. Os testes verificam um insert, nenhum update e nenhuma carga prévia.
- **UUID duplicado:** a tentativa de gravar um identificador já existente falha com `DataIntegrityViolationException` (violação de `pk_ocorrencias`, SQLSTATE `23505`) e o registro anterior permanece inalterado.
- **Campos opcionais:** coordenadas e endereço são opcionais, desde que ao menos um dos dois exista. Coordenadas iguais a zero são preservadas, sem conversão para nulo.
- **Precisão de microssegundos:** o serviço trunca o `Instant` para microssegundos e a coluna é `TIMESTAMPTZ(6)`. O truncamento não é feito pelo mapper.

## Transações

`RegistrarOcorrenciaService.registrar` é anotado com `@Transactional`, com propagação padrão `REQUIRED` e sem `readOnly`. A transação só vale porque o serviço é acessado pelo bean gerenciado pelo Spring (proxy). `OcorrenciaRepositoryJpaAdapter` não declara transação própria: participa da transação ativa e, se chamado sem transação, usa a do `save` do Spring Data.

Termos usados abaixo:

- **`persist`:** torna a entidade gerenciada pela sessão JPA.
- **`flush`:** sincroniza as alterações pendentes com o banco, dentro da transação.
- **`commit`:** confirma a transação e torna as alterações visíveis a outras conexões.

O que os testes de integração demonstram:

- **Transação própria do serviço:** quando não há transação externa, o serviço abre a transação e o commit ocorre antes de o resultado voltar ao chamador. O registro é então visível em outra conexão.
- **Falha de persistência:** a exceção é propagada ao chamador e a transação é revertida, sem registro gravado. O cenário testado é uma descrição com U+0000 (veja [Limitações conhecidas](#limitações-conhecidas)).
- **Erro de domínio:** a exceção é propagada, a transação é revertida e nada é gravado.
- **Transação externa:** se já existe uma transação, o serviço **participa dela**. O retorno do caso de uso pode ocorrer **antes** do commit, e o registro só fica visível a outras conexões depois do commit externo. Se o chamador externo reverter, o registro é revertido, mesmo que o `INSERT` já tenha sido enviado ao banco.
- **Atomicidade:** se uma segunda inserção da mesma transação violar a chave primária, a primeira também é revertida.

Portanto, o retorno do caso de uso **não garante**, por si só, que o commit já aconteceu: isso vale apenas quando o serviço controla a própria transação. Os testes também não cobrem falha de comunicação com o banco durante o commit, cujo resultado o chamador não poderia determinar. Não há teste de resposta HTTP, pois não existe endpoint HTTP de registro de ocorrências.

## Ambientes

| Ambiente | Banco | Observações |
| --- | --- | --- |
| Desenvolvimento local | PostgreSQL 17 no Docker Compose, com volume persistente, acessível em `127.0.0.1:5433` | Flyway habilitado na aplicação. Credenciais por variáveis de ambiente. |
| Testes | PostgreSQL 17 descartável criado pelo Testcontainers | Sem reutilização, porta dinâmica em `127.0.0.1`. Não usa o Compose nem o banco de desenvolvimento. |
| Produção | — | Não documentada nem validada no escopo do projeto. O projeto não afirma disponibilidade, homologação ou prontidão para produção. |

Os testes nunca devem apontar para o banco persistente do Compose. A `TestcontainersConfiguration` impede isso: antes de o Flyway executar qualquer migration, ela confere a imagem, a ausência de reutilização, a porta dinâmica (rejeitando 5432 e 5433), o binding em `127.0.0.1` e a identidade do servidor (database, usuário, hostname igual ao do container e PostgreSQL 17). Se alguma verificação falhar, a inicialização é interrompida.

## Requisitos locais

- JDK 25, com `JAVA_HOME` e `PATH` configurados.
- Docker ativo e acessível ao usuário.
- Docker Compose.
- Porta `5433` disponível para o PostgreSQL de desenvolvimento.
- Porta `8080` disponível para a API.

Não é necessário instalar Maven globalmente: utilize o Wrapper do projeto.

Confira o Java utilizado pelo Maven:

```bash
./backend/mvnw -version
```

## PostgreSQL local

Execute os comandos a partir da raiz do repositório.

Na primeira configuração, copie o exemplo:

```bash
cp -i infra/.env.example infra/.env
chmod 600 infra/.env
```

Edite `infra/.env` e preencha `POSTGRES_PASSWORD` com uma senha local. Preserve os valores de banco e usuário caso utilize os comandos de execução deste README.

O arquivo `.env` não deve ser versionado.

Valide e inicie o banco:

```bash
docker compose --env-file infra/.env -f infra/compose.yaml config --quiet
docker compose --env-file infra/.env -f infra/compose.yaml up -d
docker compose --env-file infra/.env -f infra/compose.yaml ps
```

Aguarde o estado `healthy`.

O PostgreSQL fica acessível em `127.0.0.1:5433`. Os dados são armazenados no volume nomeado `pre-hospitalar_postgres_data`.

Para parar os serviços preservando o volume:

```bash
docker compose --env-file infra/.env -f infra/compose.yaml down
```

Não utilize `down -v` se quiser preservar os dados: essa opção remove o volume.

## Executar a API

A aplicação exige estas variáveis:

| Variável | Finalidade |
| --- | --- |
| `DB_URL` | URL JDBC do PostgreSQL |
| `DB_USERNAME` | Usuário do banco |
| `DB_PASSWORD` | Senha do banco |

O arquivo `infra/.env` é utilizado pelo Docker Compose e não é carregado automaticamente pela API.

Com o banco saudável, execute este bloco em Bash, a partir da raiz:

```bash
(
    export DB_URL='jdbc:postgresql://127.0.0.1:5433/pre_hospitalar'
    export DB_USERNAME='pre_hospitalar'

    read -r -s -p 'Senha do PostgreSQL local: ' DB_PASSWORD
    printf '\n'
    export DB_PASSWORD

    cd backend || exit
    ./mvnw spring-boot:run
)
```

Informe a mesma senha configurada em `infra/.env`. Caso tenha alterado o nome do banco ou o usuário, ajuste as variáveis correspondentes.

Na inicialização, o Flyway aplica ao banco as migrations pendentes (atualmente, a `V1`).

A aplicação inicia em `http://localhost:8080`. Como ainda não existem endpoints HTTP de negócio para registro de ocorrências, acessar a raiz pode retornar HTTP 404.

Encerre com `Ctrl + C`. As variáveis definidas no bloco são descartadas ao seu término.

## Testes e build

Com o JDK 25 e o Docker disponíveis, execute a partir da raiz do repositório:

```bash
JAVA_HOME=/usr/lib/jvm/java-25-openjdk \
./backend/mvnw -f backend/pom.xml clean verify
```

O caminho de `JAVA_HOME` acima é um exemplo e varia conforme o sistema; se a variável já aponta para o JDK 25, o prefixo é dispensável. O Docker é pré-requisito, porque os testes de integração usam Testcontainers. Não é necessário iniciar o Compose nem fornecer as credenciais do banco de desenvolvimento. A primeira execução pode baixar imagens Docker.

### Tipos de teste

**Testes unitários**, sem Spring e sem banco:

- Domínio: `Ocorrencia`, `OcorrenciaId` e `Localizacao`.
- Aplicação: `RegistrarOcorrenciaService`, com dependências simuladas.
- Mapper JPA: `OcorrenciaJpaMapper`.

**Testes de integração**, com Spring e PostgreSQL real e descartável:

- Conexão e validação do Flyway no contexto da aplicação.
- Schema: colunas, tipos, nulabilidade, constraints, aplicação da V1 e validação do mapeamento pelo Hibernate.
- Adapter JPA: gravação, preservação dos campos, UUID duplicado, participação em transação externa e erros de persistência.
- Composição Spring: beans, proxy transacional com propagação `REQUIRED` e vínculo com o adapter real.
- Registro completo pelo caso de uso: commit, rollback, transação externa e erros de domínio e de persistência.
- Segurança da inicialização: a estratégia do Flyway rejeita um banco que não seja o container descartável antes de qualquer migration.

Os testes de integração escrevem no PostgreSQL descartável e removem apenas os registros que criaram, identificados por UUIDs gerados nos próprios testes, que usam dados sintéticos.

Esses testes **não** comprovam disponibilidade em produção, desempenho, escalabilidade, segurança de uma API pública, integrações externas nem conformidade com a LGPD.

O build gera o JAR executável em:

```text
backend/target/pre-hospitalar-api-0.0.1-SNAPSHOT.jar
```

## Limitações conhecidas

- Não existe controller HTTP de ocorrência, nem contrato OpenAPI.
- Não há autenticação, autorização nem controle de acesso por perfil (RBAC).
- Não há Row-Level Security (RLS) no PostgreSQL.
- Não há integrações externas (SAMU, Bombeiros, hospitais).
- Não há consulta nem listagem de ocorrências.
- Não há atualização de ocorrências.
- `RECEBIDA` é o único status implementado.
- A propagação `REQUIRED` implica que, em uma transação externa, o caso de uso não controla o commit (veja [Transações](#transações)).
- **Descrição com U+0000:** o domínio não rejeita U+0000 (caractere nulo) na descrição, mas o PostgreSQL o recusa (`SQLSTATE 22021`). Os testes existentes caracterizam essa falha de persistência: hoje ela chega ao chamador como `DataIntegrityViolationException`, e não como `OcorrenciaInvalidaException`. A inconsistência **não está corrigida**.
- **Endereço informado:** o campo `enderecoInformado` merece análise semelhante, mas os testes atuais não reproduzem o problema com ele.

Recomenda-se tratar a questão do U+0000, e analisar o endereço, em demanda separada, antes de expor o registro publicamente.

## Segurança e dados pessoais

A aplicação poderá processar telefone, localização e descrições de emergências, que podem conter dados pessoais sensíveis.

Proteções existentes:

- Validações de entrada no domínio e restrições de integridade no PostgreSQL, incluindo constraints `CHECK`. Essas verificações não são equivalentes: por exemplo, a descrição com `U+0000` é aceita pelo domínio atual, mas rejeitada pelo PostgreSQL.
- Banco de desenvolvimento publicado somente em `127.0.0.1`.
- Credenciais fora do código: `infra/.env` é ignorado pelo Git e `infra/.env.example` contém apenas nomes de variáveis.
- Testes de integração isolados em um banco descartável, com verificações de identidade antes do Flyway.

O que **não** existe: autenticação, autorização, RLS, endpoint HTTP de registro de ocorrências e controle de acesso aos dados.

Esta versão não está pronta para processar informações reais de forma pública e não afirma conformidade integral com a LGPD. Use somente dados fictícios ou anonimizados, e não versione segredos nem dados de pacientes.
