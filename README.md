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

**Implementado:** o registro de ocorrência com persistência em PostgreSQL, exposto pelo primeiro endpoint HTTP de negócio (`POST /api/v1/ocorrencias`) e invocado por meio do caso de uso `RegistrarOcorrenciaUseCase`.

- Modelo de domínio de ocorrência: `Ocorrencia`, `OcorrenciaId`, `Localizacao` e `StatusOcorrencia`.
- Caso de uso de registro, com portas hexagonais de entrada e de saída.
- Implementação do serviço de registro (`RegistrarOcorrenciaService`).
- Persistência PostgreSQL: migration Flyway `V1`, entidade e adapter JPA.
- Composição Spring das dependências.
- Adapter HTTP de entrada: `OcorrenciaController`, DTOs de requisição e resposta, leitura estrita de JSON e erros no formato `ProblemDetail` (veja [API HTTP](#api-http)).
- Testes unitários, testes MVC do adapter HTTP e testes de integração (transacionais e HTTP real) com PostgreSQL descartável.
- Infraestrutura local: PostgreSQL com Docker Compose e configuração de conexão por variáveis de ambiente.

**Também implementado, como contrato interno:** o relato estruturado (objetos de valor, envelope de aplicação e mapper JSON V1), descrito em [Relato estruturado](#relato-estruturado). Ele não possui endpoint HTTP nem persistência, e não é produzido por nenhum caso de uso.

**Também implementado, como contrato e adaptador internos (IA-02.1 e IA-02.2):** a estruturação de relatos em texto (contrato `ESTRUTURACAO_RELATO` v1, porta, caso de uso com evidências rastreáveis em [`docs/contratos/estruturacao-relato-v1.md`](docs/contratos/estruturacao-relato-v1.md)) e o adaptador do Gemini para a porta de saída ([`docs/contratos/estruturacao-relato-gemini.md`](docs/contratos/estruturacao-relato-gemini.md)). O adaptador é **desabilitado por padrão**, foi exercitado **somente com servidor HTTP simulado** (nenhuma chamada real ao Gemini), não possui endpoint HTTP, persistência nem integração com o registro de ocorrências, e não determina gravidade nem classificação clínica.

**Também implementado, como consulta de ocorrências:** consulta individual e listagem paginada de ocorrências com persistência JPA (`ConsultarOcorrenciaUseCase` e `ListarOcorrenciasUseCase`), descritas em [Consultas internas de ocorrências](#consultas-internas-de-ocorrências) e no [contrato interno](docs/contratos/consulta-ocorrencias-interna.md). Os dois casos de uso estão expostos pelos endpoints protegidos `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}` (veja [Consultas HTTP protegidas](#consultas-http-protegidas) e o [contrato HTTP](docs/contratos/consulta-ocorrencias-http.md)). Ambos exigem token válido, papel `CENTRAL` ou `REGULADOR` e `acr` mínimo 2. **Não há isolamento por instituição**: os dois papéis consultam todas as ocorrências do ambiente, o que restringe o uso ao contexto acadêmico com dados sintéticos.

**Também implementado e validado somente em ambiente de testes:** a segurança OIDC/JWT da API (Resource Server, validação de claims e conversão de papéis `CENTRAL` e `REGULADOR`), agora aplicada às duas consultas de ocorrências e à avaliação manual por `REGULADOR` (REG-01.4.2, [`docs/contratos/avaliacao-ocorrencia-http.md`](docs/contratos/avaliacao-ocorrencia-http.md)), exercitada com tokens reais de um Keycloak 26.8.1 descartável (Testcontainers), conforme [Integração com tokens reais do Keycloak](#integração-com-tokens-reais-do-keycloak) e a [documentação OIDC](docs/seguranca/oidc-api.md). Isso inclui o fluxo MFA do realm versionado (senha no nível 1, senha e TOTP no nível 2, `acr=2`), a exigência de `OIDC_MINIMUM_ACR >= 2` na configuração operacional da API e a validação A4.2, que obteve tokens reais por Authorization Code com PKCE e MFA e os submeteu aos dois `GET`. Nenhum Keycloak está implantado em produção, o client BFF permanece desabilitado no realm versionado, as demais rotas continuam bloqueadas (`denyAll`), e **o MFA não está habilitado operacionalmente**.

**Também implementado, em desenvolvimento (frontend público):** o frontend em `frontend/` (Next.js, React e TypeScript) oferece ao cidadão um formulário de registro de ocorrência, com validação no cliente, localização atual do dispositivo opcional (somente por solicitação explícita), declaração sobre o dispositivo estar no local, sugestão demonstrativa de endereço com confirmação humana explícita (REG-01-C, veja [Localização no formulário do cidadão](#localização-no-formulário-do-cidadão-reg-01-c)) e tratamento de resultado incerto sem reenvio automático. O envio passa por um BFF público mínimo: o Route Handler `POST /api/v1/ocorrencias` do próprio Next.js, que valida o corpo, o encaminha ao backend pela origem configurada em `BACKEND_API_ORIGIN` e traduz as falhas. Esse BFF não usa autenticação, sessão nem cookies. O manifesto, os ícones e os metadados de instalação da PWA também estão **em desenvolvimento**. A página pública oferece **Instalar aplicativo** somente quando o navegador emite o evento `beforeinstallprompt` (o prompt nativo abre apenas após o clique, sem instalação automática) e, no Safari do iPhone ou iPad, um **Como instalar** com orientação genérica (pelo menu do navegador, instalar o aplicativo ou adicioná-lo à tela inicial, sem citar navegadores ou sistemas); a área `/profissional` não oferece instalação. A instalação no iPhone foi **parcialmente homologada, de forma manual** (HTTPS local com Caddy, adição à Tela de Início e abertura em modo de aplicativo), e a PWA-02 **não está integralmente homologada**: permanecem pendentes o bloqueio de IP não autorizado, os testes completos de reconexão, a validação integrada no iPhone com o Spring Boot e os testes com geolocalização real. Não há Service Worker, cache nem suporte offline; é necessária conexão com o servidor para registrar uma ocorrência. Evidências e pendências em [Validação integrada A1 e PWA-02](docs/validacao-integrada-a1-e-pwa-02.md).

**Também implementado, em desenvolvimento (BFF profissional, protótipo):** Route Handlers do Next.js em `/api/profissional/` com login OIDC (Authorization Code com PKCE `S256`, `state`, `nonce` e `acr` mínimo 2), sessão opaca em memória com cookies `__Host-` `HttpOnly`, `Secure` e `SameSite=Lax`, proteção CSRF, renovação sob demanda do access token (single-flight por sessão, rotação de refresh token e compare-and-swap) e `GET /api/profissional/ocorrencias`, que encaminha a listagem à API com o Bearer anexado somente pelo servidor. Foi validado apenas com provedores OIDC sintéticos (inclusive em HTTPS local contra o `next start` real); **não** houve login com o Keycloak real, o client BFF continua desabilitado no realm, exige um único processo Node e não possui rate limiting. O logout é somente local (`POST /api/profissional/auth/logout`, com `Origin` e CSRF da sessão): encerra a sessão no BFF, mas não revoga tokens nem encerra a sessão SSO do Keycloak. Desde a BFF-01.5, há uma **interface profissional mínima** em `/profissional`: login por formulário nativo (o callback redireciona sempre a `<BFF_PUBLIC_ORIGIN>/profissional`), estados de sessão (ativa, ausente e indeterminada), listagem paginada com identificador, status e data UTC, detalhe da ocorrência selecionada e, para o `REGULADOR`, avaliação manual com revisão e confirmação explícita e reconciliação por nova consulta (REG-01.5-C), atualização manual e logout local, com descarte de respostas obsoletas. Os erros de navegação do login e do callback são apresentados em HTML estático quando o navegador prefere `text/html`, preservando o JSON para os demais clientes. Interface e fluxo foram exercitados em testes automatizados e, para login, listagem e logout, em um ensaio com Firefox headless, HTTPS local e provedor OIDC sintético, **sem** Keycloak real (o detalhe e a avaliação foram exercitados somente em testes automatizados com `fetch` simulado); não há painel de regulação completo, triagem ou despacho. Contrato e limitações em [`docs/contratos/bff-profissional-http.md`](docs/contratos/bff-profissional-http.md).

**Validação integrada (A1):** a comunicação HTTP entre BFF Next.js, API Spring Boot e PostgreSQL foi comprovada por requisições controladas, sem execução do formulário em navegador, segundo o relatório da etapa, em banco descartável e dados fictícios. A validação do backend **não** cobre a suíte integral (cinco classes de teste do Keycloak real excluídas e `clean verify` completo não executado). O PostgreSQL persistente de desenvolvimento **não** teve a migration `V1` aplicada nessa etapa. Veja [Validação integrada A1 e PWA-02](docs/validacao-integrada-a1-e-pwa-02.md) e a [validação PWA-01-A4](docs/pwa-01-a4-validacao.md).

**Protótipo local:** a API é um protótipo acadêmico, destinado à execução local em loopback (`127.0.0.1`). Não é um serviço de emergência, não é publicada e não substitui os números 192 (SAMU) e 193 (Bombeiros). O status `RECEBIDA` indica apenas o registro técnico da ocorrência neste sistema, e não atendimento confirmado.

**Não implementado:** outras atualizações e exclusão de ocorrências (a única atualização implementada é a avaliação manual, `POST /api/v1/ocorrencias/{id}/avaliacao`, exclusiva de `REGULADOR`), isolamento por instituição, fluxo profissional de autenticação (login) pronto para uso operacional, habilitação operacional do MFA, BFF profissional homologado com o Keycloak real e painéis profissionais da central, das equipes e do hospital (a área `/profissional` é apenas uma interface mínima de listagem, sem homologação). Os endpoints de negócio do backend são o `POST` público, os dois `GET` protegidos (`CENTRAL` ou `REGULADOR`), o `POST /api/v1/ocorrencias/{id}/avaliacao` (`REGULADOR`) e, **desabilitado por padrão**, o `POST /api/v1/transcricoes` (anônimo, somente quando habilitado explicitamente; [contrato](docs/contratos/transcricao-audio-http.md)). A PWA do cidadão está em desenvolvimento e não está concluída; a listagem é consumida somente pelo BFF profissional (protótipo) e pela interface mínima `/profissional`, e o detalhamento por ID não tem consumidor. Também não existem endpoint nem persistência para o relato estruturado.

Também não há integração com SAMU, Bombeiros ou hospitais. Veja [Limitações conhecidas](#limitações-conhecidas).

## Estrutura atual

- `backend/`: API Java/Spring Boot e testes.
- `frontend/`: frontend público Next.js (formulário de registro de ocorrência, BFF público de registro e manifesto da PWA em desenvolvimento), protótipo do BFF profissional (`src/app/api/profissional/`), interface profissional mínima (`src/app/profissional/` e `src/features/profissional/`) e seus testes.
- `infra/`: Docker Compose e exemplo de configuração do PostgreSQL; a stack integrada de demonstração (`compose.demo.yaml` e `demo/`) está descrita em [Stack integrada de demonstração (DEPLOY-02)](#stack-integrada-de-demonstração-deploy-02).
- `docs/`: contratos e documentação técnica, incluindo o [contrato interno de consulta de ocorrências](docs/contratos/consulta-ocorrencias-interna.md), o [contrato HTTP protegido das consultas](docs/contratos/consulta-ocorrencias-http.md), o [contrato do BFF profissional](docs/contratos/bff-profissional-http.md) e os registros de validação da integração ([PWA-01-A4](docs/pwa-01-a4-validacao.md) e [A1 e PWA-02](docs/validacao-integrada-a1-e-pwa-02.md)).
- `MotorPreAvaliacao` (`backend/.../ocorrencia/domain/service/`): motor técnico e determinístico de pré-avaliação, descrito no [contrato interno](docs/contratos/pre-avaliacao-interna.md). Ainda não realiza classificação clínica, sua indicação é sempre `INDETERMINADA` e não está integrado ao endpoint HTTP nem às consultas de ocorrências.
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
- Keycloak 26.8.1 e PostgreSQL 17.11 de identidade, em containers descartáveis, **somente** nos testes de integração de segurança.
- Frontend: Next.js 16.4.5, React 19.3.1, TypeScript 6.0.3, Vitest 5.1.0 e React Testing Library.

## Arquitetura

O backend é uma aplicação única, organizada segundo DDD pragmático e arquitetura hexagonal. O código do contexto de ocorrência fica em `backend/src/main/java/br/com/pavanello/prehospitalar/ocorrencia/`, dividido em três camadas:

| Camada | Responsabilidade |
| --- | --- |
| `domain` | Regras e modelos do negócio. Não depende de Spring nem de JPA. |
| `application` | Casos de uso, comandos, resultados e portas de entrada e de saída. |
| `infrastructure` | Adapter HTTP, persistência, adapters e composição Spring. |

A camada `application` não é totalmente livre de framework: `RegistrarOcorrenciaService`, `ConsultarOcorrenciaService` e `ListarOcorrenciasService` usam a anotação `@Transactional` do Spring.

### Fluxo implementado

```text
Cliente HTTP local
    |
    v
OcorrenciaController
    |
    v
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

Em produção, `OcorrenciaController` é o único chamador de `RegistrarOcorrenciaUseCase`. Ele não acessa JPA, não inicia transação, não gera identificador nem relógio. O mesmo controller é o único chamador de `ConsultarOcorrenciaUseCase` e `ListarOcorrenciasUseCase`, nas rotas `GET` protegidas.

### Responsabilidades

| Elemento | Responsabilidade |
| --- | --- |
| `Ocorrencia` | Agregado. Valida e normaliza descrição (que não pode conter `U+0000`) e telefone, exige localização e define o status inicial `RECEBIDA`. |
| `OcorrenciaId` | Identificador tipado, que encapsula um `UUID`. `generate()` cria um novo valor. |
| `Localizacao` | Objeto de valor. Aceita coordenadas, endereço informado (que não pode conter `U+0000`) ou ambos; coordenadas devem vir em par e dentro dos intervalos válidos. Aceita também cinco metadados opcionais (`precisaoMetros`, `origemCoordenadas`, `origemEndereco`, `enderecoConfirmado` e `dispositivoNoLocal`), cujas invariantes pertencem ao domínio (veja [Metadados opcionais de localização](#metadados-opcionais-de-localização)). `Localizacao.create(latitude, longitude, endereco)` permanece e não registra metadados. |
| `OrigemCoordenadas` e `OrigemEndereco` | Enumerações do vocabulário de procedência. `OrigemCoordenadas` tem somente `DISPOSITIVO`; `OrigemEndereco` tem `MANUAL`, `SUGESTAO` e `SUGESTAO_CORRIGIDA`. |
| `StatusOcorrencia` | Enumeração do estado da ocorrência. Existem `RECEBIDA` e `AVALIADA`; `AVALIADA` indica avaliação manual registrada, sem classificação clínica, despacho nem encaminhamento automático. |
| `RegistrarOcorrenciaCommand` | Contrato interno de entrada do caso de uso: descrição, telefone de contato e localização. |
| `LocalizacaoInput` | Contrato interno com latitude, longitude, endereço informado e os cinco metadados opcionais, usado pelo comando. O construtor de três argumentos continua disponível e deixa os metadados ausentes. |
| `RegistrarOcorrenciaResult` | Contrato interno de saída: identificador, status e instante de registro. |
| `RegistrarOcorrenciaService` | Implementa o caso de uso: monta a localização, gera o identificador, obtém e trunca o instante, cria o agregado, chama a porta de saída e devolve o resultado. |
| `OcorrenciaRepository` | Porta de saída. Declara `save(Ocorrencia)` (criação), `buscarPorId(OcorrenciaId)` (leitura, devolvendo `Optional<Ocorrencia>`) e `atualizarAvaliacaoSeRecebida(Ocorrencia)` (atualização condicional da avaliação, que devolve `true` somente quando a ocorrência estava `RECEBIDA` e foi atualizada). |
| `OcorrenciaController` | Adapter HTTP de entrada. No `POST`, recebe o JSON, converte em `RegistrarOcorrenciaCommand`, chama o caso de uso e responde `201 Created` com `RegistrarOcorrenciaResponse`. Nos dois `GET` protegidos, lê `page`, `size` e `id`, chama os casos de uso de consulta e responde com os DTOs de [Consultas HTTP protegidas](#consultas-http-protegidas). |
| `RegistrarOcorrenciaRequest` e `LocalizacaoRequest` | DTOs HTTP de entrada, separados dos contratos internos. Convertem-se por `toCommand()`, sem normalizar textos nem validar regras de domínio. |
| `RegistrarOcorrenciaResponse` | DTO HTTP de saída com `id`, `status` e `registradaEm`, montado a partir de `RegistrarOcorrenciaResult`. |
| `OcorrenciaHttpExceptionHandler` | `@RestControllerAdvice` que estende `ResponseEntityExceptionHandler` e traduz erros em `ProblemDetail`. |

`RegistrarOcorrenciaCommand`, `LocalizacaoInput` e `RegistrarOcorrenciaResult` são contratos **internos** da aplicação, não DTOs HTTP. O contrato HTTP é definido pelos DTOs de `infrastructure/web/dto` e descrito em [API HTTP](#api-http).

### Validações textuais do domínio

O domínio normaliza e valida os textos com `OcorrenciaInvalidaException`, que informa o campo e um código de erro. A mensagem da exceção nunca inclui o valor rejeitado.

| Campo | Normalização e regras | Ordem das verificações |
| --- | --- | --- |
| `descricao` | `strip()`; obrigatória; até 4000 pontos de código; sem `U+0000`. | Obrigatoriedade (`OBRIGATORIO`), tamanho (`TAMANHO_EXCEDIDO`) e `U+0000` (`FORMATO_INVALIDO`). |
| `enderecoInformado` | Opcional; `strip()`, e texto vazio ou em branco equivale a ausente; até 500 pontos de código; sem `U+0000`. | Coordenadas (par e intervalos), tamanho (`TAMANHO_EXCEDIDO`), `U+0000` (`FORMATO_INVALIDO`) e suficiência da localização. |
| `telefoneContato` | `strip()`; formato `^\+[1-9][0-9]{1,14}$`. | A expressão regular já rejeita `U+0000` (`FORMATO_INVALIDO`). |

Sobre `U+0000`:

- O domínio rejeita o caractere nulo real (`U+0000`) na descrição e no endereço informado, com o código `FORMATO_INVALIDO`, **antes** de `OcorrenciaRepository.save` ser chamado. O endereço é rejeitado mesmo quando há coordenadas válidas. O conteúdo não é removido, substituído nem truncado em silêncio.
- O PostgreSQL continua recusando `U+0000` em colunas de texto (`SQLSTATE 22021`, `invalid byte sequence for encoding "UTF8": 0x00`). Essa recusa não vem de uma constraint `CHECK`, e sim da representação textual do banco. A validação do domínio evita que a entrada chegue a ele.
- O texto formado pelos seis caracteres literais `\u0000` (barra invertida, `u`, `0`, `0`, `0`, `0`) não é `U+0000` e é aceito sem modificação. Pontos de código suplementares (como emojis) também continuam aceitos.

### Composição Spring

`RegistrarOcorrenciaService` não possui `@Service`. Ele é construído por configuração explícita, e o Spring o envolve em um proxy transacional. Quem o utiliza recebe o bean gerenciado, referenciado pela interface `RegistrarOcorrenciaUseCase`.

| Elemento | Papel |
| --- | --- |
| `OcorrenciaApplicationConfiguration` | Fornece `Clock.systemUTC()` (bean `ocorrenciaClock`). |
| `OcorrenciaUseCaseConfiguration` | Registra `RegistrarOcorrenciaUseCase`, construindo `RegistrarOcorrenciaService` com o repositório e o `Clock` reais, e os casos de uso de consulta `ConsultarOcorrenciaUseCase` e `ListarOcorrenciasUseCase`. |
| `OcorrenciaPersistenceConfiguration` | Registra o mapper (`OcorrenciaJpaMapper`) e as portas de saída: `OcorrenciaRepository` (escrita, `OcorrenciaRepositoryJpaAdapter`) e `OcorrenciaConsultaRepository` (leitura, `OcorrenciaConsultaRepositoryJpaAdapter`). |
| `SpringDataOcorrenciaRepository` | Interface Spring Data JPA, implementada pelo Spring, que dá acesso à tabela `ocorrencias`. |
| `OcorrenciaHttpConfiguration` | Configura a leitura estrita de JSON exclusivamente para `RegistrarOcorrenciaRequest` (incluindo a `LocalizacaoRequest` aninhada) e `AvaliarOcorrenciaRequest`, sem alterar o `JsonMapper` global. |

As configurações ficam em `infrastructure/configuration/`, `infrastructure/persistence/jpa/` e `infrastructure/web/configuration/`.

## API HTTP

Esta API é um protótipo acadêmico de execução local. O endpoint público `POST /api/v1/ocorrencias` registra uma ocorrência. Duas consultas, `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}`, são protegidas por token e papel (veja [Consultas HTTP protegidas](#consultas-http-protegidas)). A avaliação manual, `POST /api/v1/ocorrencias/{id}/avaliacao`, exige token e papel `REGULADOR` e muda o status de `RECEBIDA` para `AVALIADA` (contrato em [`docs/contratos/avaliacao-ocorrencia-http.md`](docs/contratos/avaliacao-ocorrencia-http.md)); ela não representa classificação clínica, despacho nem encaminhamento. Não há outro endpoint de atualização nem de exclusão.

### `POST /api/v1/ocorrencias`

Cabeçalho obrigatório: `Content-Type: application/json`.

Requisição (dados sintéticos):

```json
{
  "descricao": "Ocorrência sintética para teste.",
  "telefoneContato": "+5500000000000",
  "localizacao": {
    "latitude": 0.0,
    "longitude": 0.0,
    "enderecoInformado": "Local fictício"
  }
}
```

| Campo | Regra no contrato HTTP |
| --- | --- |
| `descricao` | Texto. Obrigatório. |
| `telefoneContato` | Texto. Obrigatório. |
| `localizacao` | Objeto. Obrigatório. |
| `localizacao.latitude` e `localizacao.longitude` | Números JSON (inteiros ou decimais, inclusive zero). Devem ser informados em par. |
| `localizacao.enderecoInformado` | Texto. Opcional. |
| `localizacao.precisaoMetros` | Número JSON finito, maior ou igual a zero (zero é válido). Opcional. |
| `localizacao.origemCoordenadas` | Texto. Opcional. Somente `DISPOSITIVO`. |
| `localizacao.origemEndereco` | Texto. Opcional. `MANUAL`, `SUGESTAO` ou `SUGESTAO_CORRIGIDA`. |
| `localizacao.enderecoConfirmado` | Booleano JSON. Opcional. |
| `localizacao.dispositivoNoLocal` | Booleano JSON. Opcional. |

A localização aceita endereço, coordenadas completas ou ambos. A coordenada isolada não é aceita. Essa suficiência, os formatos, os tamanhos e o `U+0000` continuam sendo verificados **somente pelo domínio**; a camada HTTP não duplica essas regras e não normaliza textos (por exemplo, não remove espaços das bordas).

#### Metadados opcionais de localização

Os cinco campos novos de `localizacao` são opcionais e retrocompatíveis: um cliente que não os envia (somente endereço, somente coordenadas ou ambos) continua sendo aceito, com a mesma resposta `201`. Ausente e `null` equivalem a "não informado". `false` e `0` são valores informados e são preservados até o PostgreSQL. Registros anteriores **não** recebem valores inferidos: ficam sem procedência, sem precisão e sem confirmação.

| Campo | Significado | Invariantes verificadas pelo domínio |
| --- | --- | --- |
| `precisaoMetros` | Precisão declarada das coordenadas. | Finita e `>= 0` (`FORA_DO_INTERVALO`); exige coordenadas e `origemCoordenadas = DISPOSITIVO` (`METADADOS_INCOMPATIVEIS`). Não há valor padrão. |
| `origemCoordenadas` | Procedência das coordenadas. | Exige o par de coordenadas e `dispositivoNoLocal = true` (`METADADOS_INCOMPATIVEIS`). Nunca é inferida. |
| `origemEndereco` | Como o texto do endereço foi formado. | Exige endereço informado (`METADADOS_INCOMPATIVEIS`). |
| `enderecoConfirmado` | `true`: o cidadão declarou confirmar o texto; `false`: estado conhecido, sem confirmação; ausente: desconhecido. | Qualquer valor exige endereço informado (`METADADOS_INCOMPATIVEIS`). |
| `dispositivoNoLocal` | `true`: declaração de que o dispositivo está no local; `false`: declaração de que não está; ausente: nenhuma declaração. | `false` exige endereço e não pode coexistir com latitude, longitude, precisão nem origem das coordenadas (`METADADOS_INCOMPATIVEIS`). |

Esses campos descrevem **declarações** do cliente. A procedência do endereço descreve a formação do texto; ela não comprova a veracidade do endereço, a existência de consulta a um geocodificador nem confirmação humana, que é um conceito separado (`enderecoConfirmado`). `dispositivoNoLocal = true` não confirma o endereço. Uma declaração de outro local (`false`) impede que a posição do dispositivo seja gravada como posição da ocorrência. Nenhum geocodificador, rota de sugestão ou interface de localização foi implementado nesta etapa.

Em caso de violação, o `422` informa o campo e o código do primeiro erro, na ordem: precisão fora do intervalo, `dispositivoNoLocal = false`, `origemCoordenadas`, `precisaoMetros`, `origemEndereco` e `enderecoConfirmado`. O código `METADADOS_INCOMPATIVEIS` indica combinação incompatível entre campos válidos isoladamente.

O `GET /api/v1/ocorrencias/{id}` (contrato v1) **não** expõe os novos campos: a localização continua com somente `latitude`, `longitude` e `enderecoInformado`.

Resposta de sucesso, `HTTP 201 Created`:

```json
{
  "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
  "status": "RECEBIDA",
  "registradaEm": "2026-10-20T15:00:00.123456Z"
}
```

- `id`, `status` e `registradaEm` vêm do resultado do caso de uso. O controller não gera UUID, não define o status nem consulta o relógio.
- `registradaEm` é um instante em UTC com precisão de até microssegundos. Zeros finais podem ser omitidos na representação textual (por exemplo, `.12Z`).
- A resposta não repete descrição, telefone, coordenadas nem endereço.
- A resposta traz `Cache-Control: no-store` e **não** traz `Location`: o `POST` não define esse cabeçalho, e o teste do controller verifica a sua ausência. O identificador devolvido no corpo pode ser usado em `GET /api/v1/ocorrencias/{id}` por quem tiver autorização (veja [Consultas HTTP protegidas](#consultas-http-protegidas)).

### Leitura estrita do JSON

A leitura estrita vale **somente** para os corpos `RegistrarOcorrenciaRequest` (incluindo a `LocalizacaoRequest` aninhada) e `AvaliarOcorrenciaRequest`, por meio de um mapper dedicado registrado no conversor JSON do Spring MVC para esses dois tipos (tipos de mídia `application/json` e `application/*+json`). O `JsonMapper` global e a leitura de outros tipos não são alterados. No registro, resultam em `400`:

- corpo ausente, vazio, `null` ou malformado, e raiz que não seja um objeto;
- propriedades desconhecidas na raiz ou em `localizacao` (inclusive `id`, `status` e `registradaEm` enviados pelo cliente);
- número ou booleano em campo textual;
- string, booleano, array ou objeto em `latitude`, `longitude` ou `precisaoMetros`, inclusive `"NaN"` e `"Infinity"` entre aspas;
- em `origemCoordenadas` e `origemEndereco`, qualquer representação diferente do literal textual exato (`DISPOSITIVO`; `MANUAL`, `SUGESTAO` ou `SUGESTAO_CORRIGIDA`): valor desconhecido, caixa diferente (`"manual"`), ordinal numérico ou textual (`1`, `"1"`), texto com espaços nas bordas (`" MANUAL "`), texto vazio, booleano, array ou objeto. Nenhum `trim` ou conversão de caixa é aplicado;
- texto (inclusive `"true"` e `"false"`), número ou texto vazio em `enderecoConfirmado` e `dispositivoNoLocal`;
- `NaN` ou `Infinity` sem aspas;
- caractere de controle `U+0000` cru dentro do JSON.

`null` e campos ausentes não são erros de leitura: são preservados e entregues ao domínio. Os cinco metadados de localização são opcionais, e ausente ou `null` significa "não informado", sem erro. Os campos obrigatórios existentes (`descricao`, `telefoneContato` e `localizacao` com endereço ou par de coordenadas) continuam sujeitos às validações do domínio. O `422` ocorre somente quando uma regra semântica ou uma obrigatoriedade efetiva é violada; uma combinação incompatível de metadados resulta no erro público correspondente (`METADADOS_INCOMPATIVEIS`, ou `FORA_DO_INTERVALO` para a precisão). Zero e `false` são preservados.

Sobre `U+0000` nas requisições:

| Entrada | Resultado |
| --- | --- |
| Escape JSON que decodifica para `U+0000` (barra invertida, `u`, `0000`) em descrição ou endereço | O domínio rejeita com `422` (`FORMATO_INVALIDO`). |
| `U+0000` cru dentro do JSON | Rejeitado na leitura, com `400`. |
| Texto literal de seis caracteres `\u0000` (barra invertida, `u`, `0`, `0`, `0`, `0`) | Válido; não é `U+0000`. |

### Erros

Os erros usam `ProblemDetail` (`application/problem+json`) e `Cache-Control: no-store`. Quando o tipo é `about:blank`, o Spring omite o campo `type`, que o RFC 9457 trata como equivalente.

| Status | Situação |
| --- | --- |
| `400` | JSON ausente, inválido ou incompatível com o contrato. A mensagem é fixa; o conteúdo recebido e as mensagens do Jackson não são devolvidos. O caso de uso não é chamado. |
| `422` | `OcorrenciaInvalidaException`, com o campo e o código do **primeiro** erro produzido pelo domínio. O valor rejeitado não é devolvido. |
| `500` | Falha inesperada, com mensagem genérica e `codigo` `ERRO_INTERNO`. Falhas de SQL ou JPA não são tratadas como `422`. |
| `406`, `415` | Tratados pelo Spring MVC, preservando status e cabeçalhos. |
| `401` | Qualquer método ou caminho não aprovado, sem credencial Bearer válida, é negado pela segurança antes do Spring MVC. Por isso `PUT`, `DELETE` e `PATCH` em `/api/v1/ocorrencias` deixaram de responder `405` com `Allow` (com token válido, a resposta é `403`). Os dois `GET` aprovados seguem [Consultas HTTP protegidas](#consultas-http-protegidas). Veja [Segurança HTTP da API](#segurança-http-da-api). |

Exemplo de `422`:

```json
{
  "detail": "Revise o campo informado.",
  "instance": "/api/v1/ocorrencias",
  "status": 422,
  "title": "Dados da ocorrência inválidos",
  "campo": "telefoneContato",
  "codigo": "FORMATO_INVALIDO"
}
```

Exemplo de `400`:

```json
{
  "detail": "O corpo da requisição está ausente, malformado ou incompatível com o contrato.",
  "instance": "/api/v1/ocorrencias",
  "status": 400,
  "title": "Requisição inválida",
  "codigo": "CORPO_INVALIDO"
}
```

Exemplo de `500`:

```json
{
  "detail": "Não foi possível processar a requisição.",
  "instance": "/api/v1/ocorrencias",
  "status": 500,
  "title": "Erro interno",
  "codigo": "ERRO_INTERNO"
}
```

O corpo da requisição não é registrado em log. Na falha inesperada, o log registra apenas a classe da exceção e a da causa raiz, e não as mensagens, que podem conter dados pessoais.

### Confirmação transacional e duplicidade

O `201` só é devolvido depois que o caso de uso retorna normalmente pelo proxy do Spring. O controller não é transacional. Como a propagação é `REQUIRED` e não há transação externa no fluxo HTTP, a transação do serviço é confirmada antes do retorno.

Cobertura de falhas no `commit`:

- **Falha no `commit` por violação da FK diferida:** validada (`SQLSTATE 23503`), com rollback e reutilização da chave.
- **Perda de conexão durante o `commit`:** não validada; o resultado pode ficar indeterminado para o cliente.
- **Perda real da resposta HTTP após o `commit`:** não validada; o reenvio foi apenas simulado, descartando-se o resultado recebido.

Sem o cabeçalho `Idempotency-Key`, o comportamento é o legado: repetir a mesma requisição cria outra ocorrência, com outro `id`.

#### Idempotência opcional (`Idempotency-Key`)

O backend aceita, de forma opcional, o cabeçalho `Idempotency-Key` com um UUID aleatório (v4, formato canônico de 36 caracteres, sem distinção entre maiúsculas e minúsculas). A chave identifica uma tentativa lógica de registro e permanece associada ao resultado original, inclusive após reinicialização, pois é persistida no PostgreSQL (tabela `ocorrencia_idempotencias`, migration `V4`) na mesma transação da ocorrência. A chave não substitui autenticação nem autorização, e o valor não é registrado em log.

| Cenário | Resposta |
| --- | --- |
| Sem o cabeçalho | Comportamento legado (`201`, nova ocorrência a cada requisição) |
| Chave válida inédita | `201` com o comprovante da nova ocorrência |
| Mesma chave e mesmo conteúdo | `201` com o comprovante original (mesmos `id`, `status` e `registradaEm`), sem nova gravação |
| Mesma chave e conteúdo diferente | `409` com `codigo` `CHAVE_IDEMPOTENCIA_CONFLITANTE`, sem nova gravação |
| Cabeçalho presente e inválido (vazio, fora do formato, não v4, duplicado ou com vários valores) | `400` com `codigo` `CHAVE_IDEMPOTENCIA_INVALIDA` |
| Conteúdo inválido | Contrato de validação existente (`422`); a chave não é reservada |
| Espera por lock além do limite (outra transação mantém a chave reservada e não confirmada) | Falha sanitizada `500` `ERRO_INTERNO` no backend, sem gravação; o BFF traduz esse `500` em `502` `FALHA_DE_COMUNICACAO` com `registroIncerto`; a transação é desfeita e o reenvio manual com a mesma chave é possível (veja [Limite de espera por locks](#limite-de-espera-por-locks-no-registro-idempotente-deploy-032-c)) |

- O conteúdo é comparado por um hash SHA-256 versionado (versão 1) de uma representação canônica dos valores já normalizados pelo domínio (descrição, telefone e todos os campos da localização). A tabela guarda somente a chave, a versão e o hash do conteúdo e a referência à ocorrência, nunca o conteúdo bruto.
- A repetição devolve sempre o comprovante original, com `status` `RECEBIDA`, mesmo que a ocorrência já tenha sido avaliada; nenhum outro dado da ocorrência é devolvido e não há endpoint de consulta por chave.
- A reserva da chave (`INSERT ... ON CONFLICT (chave) DO NOTHING`) e a gravação da ocorrência ocorrem na mesma transação (`READ COMMITTED`); requisições concorrentes com a mesma chave aguardam o desfecho da primeira. Se a transação for desfeita, a reserva também é, e a chave pode ser reutilizada.
- Não há expiração, limpeza nem retenção das chaves, e as ocorrências anteriores à `V4` não recebem chave retroativa.
- A obrigatoriedade da chave no ingresso remoto e o envio da chave pelo BFF e pela PWA foram implementados na DEPLOY-03.2-B (veja [Registro idempotente no BFF e na PWA](#registro-idempotente-no-bff-e-na-pwa-deploy-032-b)); a garantia de idempotência continua exclusivamente no PostgreSQL, não no BFF.

#### Limite de espera por locks no registro idempotente (DEPLOY-03.2-C)

Sem limite, uma requisição com chave que aguardasse uma transação concorrente não confirmada na mesma chave permanecia bloqueada, com a conexão do pool ocupada, enquanto essa transação durasse. Agora a reserva da chave limita a espera por locks no PostgreSQL.

- **Mecanismo.** Imediatamente antes do `INSERT ... ON CONFLICT` da reserva, o adaptador `RegistroIdempotenteJpaAdapter` executa, na mesma transação e na mesma conexão física, `set_config('lock_timeout', ..., true)` (equivalente a `SET LOCAL lock_timeout = '3s'`). O SQL fica na infraestrutura de persistência (`SpringDataOcorrenciaIdempotenciaRepository`); domínio e aplicação não o conhecem. O limite inicial aprovado é de três segundos e não é configurável.
- **Escopo.** Vale somente para o registro **com** `Idempotency-Key`, a partir da reserva e até o fim da transação física, incluindo o `flush` e o `commit`; o PostgreSQL desfaz a configuração no `COMMIT` ou no `ROLLBACK`, e ela não vaza para a próxima transação que reutilize a conexão. O registro legado sem chave, a avaliação e as consultas profissionais não recebem a configuração. Não são usados `ALTER SYSTEM`, `ALTER DATABASE`, `ALTER ROLE`, `SET SESSION`, `statement_timeout`, `REQUIRES_NEW` nem alteração do pool; a propagação `REQUIRED` e o isolamento `READ COMMITTED` foram preservados.
- **Não enfraquece limites existentes.** Se a transação já tiver um `lock_timeout` positivo menor ou igual a três segundos, ele é mantido; valores zero (sem limite) ou maiores são reduzidos para três segundos.
- **Transação externa.** Quando o caso de uso participa de uma transação externa, o limite permanece efetivo até o encerramento dessa transação física e, portanto, também alcança outros trabalhos executados nela depois da reserva. A proteção não é um isolamento absoluto em relação a esses trabalhos.
- **Resultado do timeout.** O PostgreSQL interrompe a tentativa individual de aquisição do lock com `SQLSTATE 55P03`; a aplicação não captura a exceção, e o Spring a traduz para `CannotAcquireLockException`, preservando o `SQLSTATE 55P03` na cadeia de causas. A transação é desfeita integralmente (nenhuma reserva ou ocorrência parcial), e a conexão volta ao pool. O tratamento HTTP sanitizado já existente do backend produz `500` `ERRO_INTERNO` (`Cache-Control: no-store`), sem chave, conteúdo ou detalhe do banco; não é `201`, `409` nem `422` e não há novo código HTTP. O BFF traduz esse `500` do backend em `502` `FALHA_DE_COMUNICACAO` com `registroIncerto` e a PWA o classifica como resultado indeterminado: preserva chave e corpo e oferece o reenvio **manual** da mesma tentativa. Não há reenvio automático.

**Validação (PostgreSQL 17 descartável via Testcontainers, dados sintéticos).** Sem a proteção, a requisição concorrente permaneceu aguardando além de 8 s (os testes falharam por esse motivo). Com a proteção: (1) a espera terminou com `SQLSTATE 55P03` e o caso de teste inteiro durou cerca de 3,1 s (a asserção exige entre 2,5 s e 8 s, medidos com relógio monotônico; o PostgreSQL só conta a espera a partir do bloqueio, e o tempo total da requisição inclui a aquisição da conexão e a execução, portanto três segundos não é um teto da requisição); (2) a conexão voltou ao pool (`HikariPoolMXBean.getActiveConnections()`) antes de o bloqueador ser liberado, e nenhuma sessão permaneceu aguardando lock; (3) nenhuma ocorrência ou reserva parcial foi gravada; (4) com o bloqueador confirmado, o reenvio da mesma chave devolveu o comprovante original (conteúdo equivalente) ou `409` (conteúdo divergente), e com o bloqueador desfeito registrou normalmente, sem duplicidade nem reserva órfã; (5) esperas curtas, que terminam antes do limite, continuaram devolvendo comprovante original, `409` ou novo registro; (6) o valor efetivo foi `3s` dentro da transação e `0` antes e depois (commit e rollback), na mesma conexão física (`pg_backend_pid()`), e o registro legado e a avaliação permaneceram em `0`; (7) pelo HTTP, a falha foi `500` `ERRO_INTERNO` sanitizada e o reenvio com a mesma chave devolveu `201`.

**Limitações.** `lock_timeout` limita cada tentativa individual de aquisição de lock; **não** limita a duração total da instrução nem da transação, **não** impõe teto à aquisição de conexão no pool (`connectionTimeout` do Hikari, 30 s por padrão, não foi alterado), **não** elimina outras causas de indisponibilidade e **não** representa o cancelamento do backend pelo BFF (o `504` do BFF continua sem cancelar a transação Java). Não se afirma que o pool nunca possa ser esgotado: o dimensionamento do pool não foi alterado e o esgotamento por outras causas não foi investigado. A mitigação do cenário de espera prolongada somente poderá ser considerada concluída após a auditoria independente desta etapa.

### Consultas HTTP protegidas

Contrato completo, erros e testes: [`docs/contratos/consulta-ocorrencias-http.md`](docs/contratos/consulta-ocorrencias-http.md). Todas as ocorrências envolvidas devem ser **sintéticas**.

| Rota | Resposta de sucesso |
| --- | --- |
| `GET /api/v1/ocorrencias?page=0&size=20` | `200` com `itens` (somente `id`, `status` e `registradaEm`), `page`, `size`, `totalElementos` e `totalPaginas`. `page >= 0` (padrão `0`) e `size` de 1 a 50 (padrão `20`); valores fora das regras resultam em `400`, sem ajuste. Ordenação fixa por `registradaEm` e `id`, ambos decrescentes. |
| `GET /api/v1/ocorrencias/{id}` | `200` com `id`, `status`, `registradaEm`, `descricao`, `telefoneContato` e `localizacao` (`latitude`, `longitude` e `enderecoInformado`, `null` quando ausentes). `id` fora do formato UUID canônico resulta em `400`, e ocorrência inexistente em `404`. |

Regras de acesso:

- Ambos exigem **token Bearer válido** (assinatura RS256 pelo JWKS e validação de `iss`, `aud`, `azp`, `typ` e `exp`) e `acr` mínimo **2** (MFA).
- Somente os papéis `CENTRAL` e `REGULADOR`, lidos de `resource_access.pre-hospitalar-api.roles`, têm autorização, com o mesmo alcance. Sem token, a resposta é `401`; token inválido ou com `acr` insuficiente também resulta em `401`; token válido sem esses papéis resulta em `403`.
- O `POST /api/v1/ocorrencias` permanece **público** e independente de autenticação e do JWKS.
- `POST /api/v1/ocorrencias/{id}/avaliacao` exige papel `REGULADOR` (`CENTRAL` isoladamente recebe `403`); veja [`docs/contratos/avaliacao-ocorrencia-http.md`](docs/contratos/avaliacao-ocorrencia-http.md).
- Os demais métodos e rotas continuam bloqueados (`denyAll`), inclusive para `CENTRAL` e `REGULADOR`.
- Não há isolamento por instituição, central ou unidade: os dois papéis consultam **todas** as ocorrências do ambiente. Por isso o uso se restringe ao contexto acadêmico com dados sintéticos, e a funcionalidade não está liberada para uso profissional.
- A listagem é consumida somente pelo protótipo do BFF profissional (`GET /api/profissional/ocorrencias`) e pela interface mínima `/profissional`, sem homologação com o Keycloak real (veja o [contrato do BFF profissional](docs/contratos/bff-profissional-http.md)). Desde a REG-01.5-C, a interface `/profissional` também consome o detalhamento (`GET /api/profissional/ocorrencias/{id}`) e a avaliação manual do `REGULADOR`, exercitados somente em testes automatizados com `fetch` simulado; não existe painel de regulação completo.

## Persistência e Flyway

O Flyway é responsável pelas alterações versionadas do schema. O Hibernate está configurado com `ddl-auto: validate`: ele apenas valida o mapeamento contra o schema existente e **não cria nem atualiza tabelas**.

As migrations são `V1__create_ocorrencias.sql` (cria a tabela `ocorrencias`), `V2__add_avaliacao_ocorrencias.sql` (avaliação manual) e `V3__add_metadados_localizacao_ocorrencias.sql` (metadados opcionais de localização), todas em `backend/src/main/resources/db/migration/`. A V1 e a V2 permanecem inalteradas. O Flyway guarda o histórico na tabela `flyway_schema_history`: cada migration é aplicada uma única vez por banco, e as já aplicadas são validadas a cada inicialização. O Flyway está habilitado na aplicação, portanto a V1 é aplicada ao banco quando a API inicia sobre um banco que ainda não a tem.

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

#### V3 — metadados opcionais de localização

A V3 é exclusivamente aditiva: não remove nem altera colunas, tabelas ou constraints existentes, não define valores padrão e não faz backfill. As linhas anteriores ficam com `NULL` nas novas colunas. Ela não foi aplicada a nenhum banco persistente do laboratório; foi exercitada somente em PostgreSQL descartável.

| Coluna | Tipo SQL | Nulo |
| --- | --- | --- |
| `precisao_metros` | `DOUBLE PRECISION` | Sim |
| `origem_coordenadas` | `VARCHAR(16)` | Sim |
| `origem_endereco` | `VARCHAR(24)` | Sim |
| `endereco_confirmado` | `BOOLEAN` | Sim |
| `dispositivo_no_local` | `BOOLEAN` | Sim |

| Constraint | Regra |
| --- | --- |
| `ck_ocorrencias_precisao_metros` | Nula ou finita e `>= 0` (rejeita `NaN` e infinitos). |
| `ck_ocorrencias_origem_coordenadas` | Nula ou `DISPOSITIVO`. |
| `ck_ocorrencias_origem_endereco` | Nula ou `MANUAL`, `SUGESTAO` ou `SUGESTAO_CORRIGIDA`. |
| `ck_ocorrencias_origem_coordenadas_exige_coordenadas` | A origem das coordenadas exige latitude e longitude. |
| `ck_ocorrencias_origem_coordenadas_exige_dispositivo_no_local` | A origem das coordenadas exige `dispositivo_no_local` verdadeiro. |
| `ck_ocorrencias_precisao_exige_origem_dispositivo` | A precisão exige coordenadas e origem `DISPOSITIVO` (avaliada com `IS TRUE`, para que `NULL` não satisfaça o `CHECK`). |
| `ck_ocorrencias_origem_endereco_exige_endereco` | A origem do endereço exige endereço informado com conteúdo. |
| `ck_ocorrencias_endereco_confirmado_exige_endereco` | A confirmação (inclusive `false`) exige endereço informado com conteúdo. |
| `ck_ocorrencias_dispositivo_fora_do_local` | `dispositivo_no_local = false` exige endereço com conteúdo e proíbe latitude, longitude, precisão e origem das coordenadas. |

"Com conteúdo" segue a normalização do domínio (`String.strip()`): o texto não pode ser composto somente pelos caracteres que `Character.isWhitespace` reconhece (por exemplo, tabulação, quebras de linha, `U+2028` e `U+3000`). A verificação usa `BTRIM` com o mesmo repertório explícito da V2 e só se aplica quando o metadado correspondente está presente: linhas sem os novos metadados continuam regidas apenas pelas constraints da V1.

A entidade JPA persiste os enums por nome (`EnumType.STRING`). A avaliação manual atualiza somente as colunas de avaliação e não altera os metadados da localização.

### Comportamento da persistência

- **Identificador:** o `UUID` é atribuído pela aplicação (`OcorrenciaId.generate()`), não pelo banco.
- **`Persistable<UUID>`:** como o identificador já vem preenchido, `OcorrenciaJpaEntity` implementa `Persistable<UUID>` e se considera nova até ser persistida ou carregada. Assim, o Spring Data não faz consulta prévia para decidir entre inserir e atualizar.
- **Mapeamento:** `OcorrenciaJpaMapper.toNewEntity` converte o agregado em uma entidade nova. A leitura usa mapeamentos próprios, `toDetalhe` e `toResumo`, que produzem tipos de resultado da aplicação sem reconstruir o agregado `Ocorrencia` (veja [Consultas internas de ocorrências](#consultas-internas-de-ocorrências)).
- **Semântica de INSERT:** cada registro gera um `INSERT`. Os testes verificam um insert, nenhum update e nenhuma carga prévia.
- **UUID duplicado:** a tentativa de gravar um identificador já existente falha com `DataIntegrityViolationException` (violação de `pk_ocorrencias`, SQLSTATE `23505`) e o registro anterior permanece inalterado.
- **Campos opcionais:** coordenadas e endereço são opcionais, desde que ao menos um dos dois exista. Coordenadas iguais a zero são preservadas, sem conversão para nulo.
- **Precisão de microssegundos:** o serviço trunca o `Instant` para microssegundos e a coluna é `TIMESTAMPTZ(6)`. O truncamento não é feito pelo mapper.

## Transações

`RegistrarOcorrenciaService.registrar` é anotado com `@Transactional`, com propagação padrão `REQUIRED` e sem `readOnly`. A transação só vale porque o serviço é acessado pelo bean gerenciado pelo Spring (proxy). `OcorrenciaRepositoryJpaAdapter` não declara transação própria: participa da transação ativa e, se chamado sem transação, usa a do `save` do Spring Data. Os casos de uso de consulta, por sua vez, são `@Transactional(readOnly = true)` (veja [Consultas internas de ocorrências](#consultas-internas-de-ocorrências)).

Termos usados abaixo:

- **`persist`:** torna a entidade gerenciada pela sessão JPA.
- **`flush`:** sincroniza as alterações pendentes com o banco, dentro da transação.
- **`commit`:** confirma a transação e torna as alterações visíveis a outras conexões.

O que os testes de integração demonstram:

- **Transação própria do serviço:** quando não há transação externa, o serviço abre a transação e o commit ocorre antes de o resultado voltar ao chamador. O registro é então visível em outra conexão.
- **Erro de domínio:** a exceção é propagada, a transação própria é revertida e nada é gravado. Isso vale para telefone inválido e para `U+0000` na descrição, em que o proxy já abriu a transação e o relógio observa transação própria ativa antes de a exceção ocorrer.
- **`U+0000` no endereço:** `Localizacao` é construída antes de o relógio ser consultado, portanto a rejeição acontece sem nenhuma consulta ao relógio. A ausência dessa observação não significa ausência de transação: o proxy a abre antes de executar o corpo do serviço. O teste verifica a exceção de domínio, a ausência de registro e que o banco continua utilizável.
- **Transação externa:** se já existe uma transação, o serviço **participa dela**. O retorno do caso de uso pode ocorrer **antes** do commit, e o registro só fica visível a outras conexões depois do commit externo. Se o chamador externo reverter, o registro é revertido, mesmo que o `INSERT` já tenha sido enviado ao banco.
- **Atomicidade:** se uma segunda inserção da mesma transação violar a chave primária, a primeira também é revertida.

Portanto, o retorno do caso de uso **não garante**, por si só, que o commit já aconteceu: isso vale apenas quando o serviço controla a própria transação. Os testes também não cobrem falha de comunicação com o banco durante o commit, cujo resultado o chamador não poderia determinar.

**Falha tardia de persistência na transação própria do serviço:** o cenário transacional C exercitava esse caso usando uma descrição com `U+0000`, que fazia o PostgreSQL falhar durante a conclusão da transação. Como o domínio agora rejeita `U+0000` antes de `save`, o cenário C passou a verificar a rejeição de domínio e **deixou de exercitar uma falha tardia de persistência**. Essa cobertura específica não foi preservada, e nenhum outro teste a substitui:

- os testes de domínio não envolvem transação nem banco;
- a rejeição JDBC direta de `U+0000` (teste de schema) não passa pela transação controlada pelo serviço;
- o rollback pelo chamador externo (cenário E) é outra situação, em que a transação não é a do serviço;
- a atomicidade da infraestrutura (cenário G) usa uma transação criada pelo teste, e não a controlada pelo serviço.

Os cenários A, B, D, E, F e G foram mantidos, e o cenário H foi adicionado para `U+0000` no endereço. O teste HTTP real (veja [Testes e build](#testes-e-build)) exercita o fluxo completo pelo endpoint, mas não restaura a cobertura da falha tardia de persistência na transação própria do serviço.

## Relato estruturado

O relato estruturado é um **contrato interno** que organiza, em um documento JSON versionado, informações relatadas sobre uma ocorrência já registrada. A versão atual (V1) contém somente a `queixaPrincipal`. Esse único campo, isoladamente, não permite determinar gravidade clínica, e o sistema não atribui classificação de risco, incluindo Manchester, a esse documento.

Documentação detalhada, com regras, códigos de erro, exemplos e limitações: [`docs/contratos/relato-estruturado-v1.md`](docs/contratos/relato-estruturado-v1.md).

### Elementos disponíveis

| Camada | Elemento | Papel |
| --- | --- | --- |
| `domain` | `EstadoInformacao` | `INFORMADO`, `NAO_INFORMADO` ou `DESCONHECIDO`. |
| `domain` | `OrigemInformacao` | Proveniência da informação. Só existe `ESTRUTURACAO_MANUAL`. |
| `domain` | `InformacaoRelatada` | Objeto de valor imutável: estado, valor opcional e origem opcional, com a combinação validada por estado. |
| `domain` | `RelatoEstruturado` | Objeto de valor imutável que agrupa as informações (hoje, `queixaPrincipal`, obrigatória). |
| `application` | `OrigemRelato` | Origem do relato como um todo. Só existe `DESCRICAO_OCORRENCIA`. |
| `application` | `RelatoEstruturadoResult` | Envelope: `ocorrenciaId`, `origemRelato`, `processadoEm` e `informacoes`. |
| `infrastructure` | `RelatoEstruturadoJsonMapper` | Serializa e desserializa o contrato JSON V1 com Jackson 3. |

### Estados de informação

| Estado | `valor` | `origem` | Significado |
| --- | --- | --- | --- |
| `INFORMADO` | Obrigatório | Obrigatória | Há um texto relatado e sua origem. |
| `NAO_INFORMADO` | Proibido | Proibida | Ausência de informação. **Não** é uma resposta negativa. |
| `DESCONHECIDO` | Proibido | Obrigatória | Desconhecimento explícito, com proveniência. |

### Contrato JSON V1

Exemplo sintético (dados fictícios):

```json
{
  "versaoContrato": 1,
  "ocorrenciaId": "11111111-2222-4333-8444-555555555555",
  "origemRelato": "DESCRICAO_OCORRENCIA",
  "processadoEm": "2026-10-25T12:00:00.123456Z",
  "informacoes": {
    "queixaPrincipal": {
      "estado": "INFORMADO",
      "valor": "Relato sintético de exemplo.",
      "origem": "ESTRUTURACAO_MANUAL"
    }
  }
}
```

### Validação e serialização

- A leitura é estrita: rejeita JSON malformado, conteúdo após o documento, chaves duplicadas, propriedades desconhecidas e tipos incorretos (sem coerção, por exemplo `"1"` ou `1.0` em `versaoContrato`).
- `versaoContrato` deve ser o inteiro `1`.
- `valor` passa por `strip()`, não pode ficar vazio, tem no máximo 4000 pontos de código e não pode conter `U+0000`.
- O documento tem no máximo 64 KiB em UTF-8, na leitura e na escrita.
- `processadoEm` é um instante UTC (sufixo `Z`) com precisão de até microssegundos. Instantes com precisão superior são **rejeitados**, sem truncamento nem arredondamento.
- Os erros usam `OcorrenciaInvalidaException`, com o campo (por exemplo, `informacoes.queixaPrincipal.valor`) e um código. A mensagem não inclui o conteúdo rejeitado.

### Limites desta funcionalidade

- Não existe endpoint HTTP específico para o relato estruturado, nem persistência desse documento.
- Nenhum caso de uso produz o relato: a transcrição de áudio (IA-01) é opcional e independente deste contrato, e não há IA que estruture relatos, classificação Manchester, decisão clínica automatizada nem despacho de ambulâncias. A ocorrência mínima continua sendo registrada pelo fluxo de `POST /api/v1/ocorrencias`.
- O JSON não comprova a identidade nem a proveniência declaradas, e não representa autorização de acesso aos dados. A aplicação futura deverá definir por conta própria os metadados confiáveis e validar o acesso a dados sensíveis.
- O mapper não é um bean Spring e não é usado pelo código de produção.

## Consultas internas de ocorrências

**Implementado:** consulta individual e listagem paginada de ocorrências com persistência JPA, definidas como contrato de aplicação e expostas pelos endpoints protegidos descritos em [Consultas HTTP protegidas](#consultas-http-protegidas) (contrato HTTP em [`docs/contratos/consulta-ocorrencias-http.md`](docs/contratos/consulta-ocorrencias-http.md)). **Não implementado:** isolamento por instituição e frontend de consulta.

Documentação detalhada, com contratos exatos, validações, exceções, SQL, transações e testes: [`docs/contratos/consulta-ocorrencias-interna.md`](docs/contratos/consulta-ocorrencias-interna.md).

| Elemento | Papel |
| --- | --- |
| `ConsultarOcorrenciaUseCase` | `consultar(OcorrenciaId)`: devolve `OcorrenciaDetalheResult` ou lança `OcorrenciaNaoEncontradaException`. |
| `ListarOcorrenciasUseCase` | `listar(PaginacaoOcorrencias)`: devolve `PaginaOcorrenciasResult` com `OcorrenciaResumoResult` (identificador, status e instante de registro). |
| `OcorrenciaConsultaRepository` | Porta de saída de leitura, separada de `OcorrenciaRepository`. Implementada por `OcorrenciaConsultaRepositoryJpaAdapter`. |

Regras da listagem:

- `page >= 0` e `size` de 1 a 50. Valores inválidos são rejeitados com `ParametrosConsultaInvalidosException`, sem ajuste silencioso.
- O offset (`page * size`) é calculado em `long` e limitado a `Integer.MAX_VALUE`.
- Ordenação fixa por `registradaEm` decrescente e, em empate, por `id` decrescente. Paginação e ordenação são executadas no PostgreSQL, com projeção mínima (`id`, `status` e `registrada_em`).
- Uma página além do último elemento não é erro: devolve `itens` vazia e preserva `totalElementos`.
- Sob escritas concorrentes, o conteúdo da página e o total podem divergir (veja o contrato interno).

Os dois casos de uso são `@Transactional(readOnly = true)`. Foram verificados por testes de integração com PostgreSQL 17 descartável (Testcontainers). O acesso HTTP exige autenticação e o papel `CENTRAL` ou `REGULADOR`, mas não há isolamento por instituição: veja [Segurança e dados pessoais](#segurança-e-dados-pessoais). O relato estruturado, o `MotorPreAvaliacao`, a IA e a transcrição de áudio **não participam** dessas consultas, e não existe decisão médica automatizada.

## Ambientes

| Ambiente | Banco | Observações |
| --- | --- | --- |
| Desenvolvimento local | PostgreSQL 17 no Docker Compose, com volume persistente, acessível em `127.0.0.1:5433` | Flyway habilitado na aplicação. Credenciais por variáveis de ambiente. |
| Testes | PostgreSQL 17 descartável criado pelo Testcontainers | Sem reutilização, porta dinâmica em `127.0.0.1`. Não usa o Compose nem o banco de desenvolvimento. |
| Testes de identidade | PostgreSQL 17.11 e Keycloak 26.8.1 descartáveis, criados pelo Testcontainers | Rede dedicada, dados do PostgreSQL em `tmpfs`, porta do Keycloak dinâmica em `127.0.0.1`. Usuários, credenciais e habilitações temporárias existem somente durante os testes. Não usam o `infra/compose.oidc.yaml`. |
| Produção | — | Não documentada nem validada no escopo do projeto. O projeto não afirma disponibilidade, homologação ou prontidão para produção. |

Os testes nunca devem apontar para o banco persistente do Compose. A `TestcontainersConfiguration` impede isso: antes de o Flyway executar qualquer migration, ela confere a imagem, a ausência de reutilização, a porta dinâmica (rejeitando 5432 e 5433), o binding em `127.0.0.1` e a identidade do servidor (database, usuário, hostname igual ao do container e PostgreSQL 17). Se alguma verificação falhar, a inicialização é interrompida.

## Requisitos locais

- JDK 25, com `JAVA_HOME` e `PATH` configurados.
- Docker ativo e acessível ao usuário. Os testes de identidade exigem, no daemon utilizado pelo Testcontainers, as imagens `postgres:17.11` e `quay.io/keycloak/keycloak:26.8.1` já disponíveis (veja [Testes e build](#testes-e-build)).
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

O arquivo `infra/.env` é ignorado pelo Git. O `infra/.env.example` é versionado e contém os nomes das variáveis e valores locais de exemplo para `POSTGRES_DB` (`pre_hospitalar`) e `POSTGRES_USER` (`pre_hospitalar`). `POSTGRES_PASSWORD` permanece vazia no exemplo.

Edite `infra/.env` e preencha `POSTGRES_PASSWORD` com uma senha local. Preserve os valores de banco e usuário caso utilize os comandos de execução deste README.

Nenhuma credencial real deve ser versionada.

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
| `OIDC_ISSUER_URI` | Issuer exato dos tokens aceitos (`https`; `http` somente em loopback) |
| `OIDC_JWK_SET_URI` | URL do JWKS usado para verificar a assinatura (`https`; `http` somente em loopback) |
| `OIDC_AUDIENCES` | Audiências aceitas, separadas por vírgula |
| `OIDC_AUTHORIZED_PARTY` | Valor exigido na claim `azp`: o client autorizado a obter tokens para a API (o futuro BFF) |
| `OIDC_MINIMUM_ACR` | Nível numérico mínimo exigido na claim `acr`. A configuração operacional exige inteiro **`>= 2`**: `1`, `0`, negativos, valores inválidos ou ausência impedem a inicialização (veja [limitação de MFA](#segurança-http-da-api)) |
| `OIDC_CLOCK_SKEW` | *Opcional.* Tolerância de relógio para `exp`, `nbf` e `iat` (padrão `60s`; máximo `5m`) |
| `OIDC_JWK_SET_CONNECT_TIMEOUT` | *Opcional.* Timeout de conexão ao JWKS (padrão `2s`; entre `1ms` e `10s`) |
| `OIDC_JWK_SET_READ_TIMEOUT` | *Opcional.* Timeout de leitura da resposta do JWKS (padrão `3s`; entre `1ms` e `10s`) |

As cinco variáveis `OIDC_*` obrigatórias (todas, exceto `OIDC_CLOCK_SKEW` e os dois timeouts do JWKS) **não têm valor padrão**: a API não inicia se alguma estiver ausente, vazia ou inválida. Os timeouts do JWKS são sempre finitos: zero, valores negativos e valores acima de `10s` impedem a inicialização. Nenhuma delas exige que o Keycloak esteja disponível na inicialização (o JWKS só é consultado ao validar um token), portanto o registro público de ocorrências não depende do provedor de identidade.

O arquivo `infra/.env` é utilizado pelo Docker Compose e não é carregado automaticamente pela API.

### Transcrição de áudio (Groq/Whisper) — opcional

O adaptador de transcrição (IA-01.2) fica **desabilitado por padrão**: sem `GROQ_TRANSCRICAO_ENABLED=true` a API inicia normalmente, não cria o adaptador e não faz nenhuma chamada externa. A exposição HTTP (IA-01.3, `POST /api/v1/transcricoes`) é um **segundo interruptor, também desabilitado por padrão**, descrito em [Endpoint HTTP de transcrição](#endpoint-http-de-transcrição-ia-013).

| Variável | Finalidade |
| --- | --- |
| `GROQ_TRANSCRICAO_ENABLED` | *Opcional.* `true` habilita o adaptador (padrão `false`) |
| `GROQ_API_KEY` | Chave da Groq. Obrigatória somente quando habilitado; ausente, vazia, com espaços ou acima de 512 caracteres impede a inicialização. Exclusiva do backend: nunca em `NEXT_PUBLIC_*`, no frontend, em logs ou no repositório |
| `GROQ_TRANSCRICAO_MODEL` | *Opcional.* Modelo Whisper (padrão `whisper-large-v3-turbo`) |
| `GROQ_TRANSCRICAO_CONNECT_TIMEOUT` | *Opcional.* Timeout de conexão (padrão `2s`; entre `1ms` e `10s`) |
| `GROQ_TRANSCRICAO_TIMEOUT` | *Opcional.* Prazo total da chamada, incluindo a leitura da resposta (padrão `20s`; entre `1ms` e `60s`) |

O destino é fixo (`https://api.groq.com/openai/v1/audio/transcriptions`). A propriedade `app.transcricao.groq.endpoint` existe apenas para testes locais contra servidor simulado; aceita somente `https` (ou `http` em `localhost`, `127.0.0.1` e `[::1]`), sem credenciais, query ou fragmento. A chamada não segue redirecionamentos, não faz retry (inclusive em timeout e HTTP 429), mantém o áudio somente em memória e aceita respostas de até 64 KiB.

#### Endpoint HTTP de transcrição (IA-01.3)

`POST /api/v1/transcricoes` recebe o áudio binário (`audio/webm`, `audio/mp4` ou `audio/ogg`, até 2 MiB) e devolve `{"texto": "..."}` com `Cache-Control: no-store`. Está **desabilitado por padrão**, não está publicamente disponível, não foi homologado clinicamente e destina-se somente a dados sintéticos em ambiente controlado. Não cria ocorrência, não persiste áudio nem transcrição e a transcrição só deve ser aplicada à descrição após revisão explícita do cidadão (etapa posterior da PWA). Contrato completo, erros, limites e restrições em [`docs/contratos/transcricao-audio-http.md`](docs/contratos/transcricao-audio-http.md).

| Variável | Finalidade |
| --- | --- |
| `TRANSCRICAO_HTTP_ENABLED` | *Opcional.* `true` expõe o endpoint (padrão `false`). Exige também `GROQ_TRANSCRICAO_ENABLED=true`; sem o provedor, a API falha na inicialização |
| `TRANSCRICAO_HTTP_MAX_CONCURRENT` | *Opcional.* Transcrições simultâneas por instância (padrão `2`; de 1 a 10) |
| `TRANSCRICAO_HTTP_MAX_PER_MINUTE` | *Opcional.* Solicitações por minuto por instância (padrão `6`; de 1 a 600) |
| `TRANSCRICAO_HTTP_MAX_PER_DAY` | *Opcional.* Solicitações por dia por instância (padrão `100`; de 1 a 10000) |
| `TRANSCRICAO_HTTP_UPLOAD_TIMEOUT` | *Opcional.* Prazo total para receber o corpo do áudio, contado a partir da admissão (padrão `5s`; maior que zero e até `30s`) |

O acesso é anônimo (fluxo do cidadão), restrito a `POST` no caminho exato, sem interpretar token nem cookie profissional; as demais rotas continuam protegidas. Excesso de concorrência ou de quota responde `429`; corpo não recebido por completo dentro do prazo responde `408` (`ENVIO_EXPIRADO`), com a vaga devolvida e a quota consumida. As quotas são locais à instância, não distribuídas e reiniciam com o processo, e **não** substituem limites de servidor HTTP e proxy: a habilitação local não autoriza exposição na internet e, no laboratório, o acesso deve ser restrito por rede ou proxy.

Com o banco saudável, execute este bloco em Bash, a partir da raiz:

```bash
(
    export DB_URL='jdbc:postgresql://127.0.0.1:5433/pre_hospitalar'
    export DB_USERNAME='pre_hospitalar'
    export OIDC_ISSUER_URI='<issuer do realm, por exemplo http://127.0.0.1:<KEYCLOAK_HOST_PORT>/realms/pre-hospitalar>'
    export OIDC_JWK_SET_URI='<issuer>/protocol/openid-connect/certs'
    export OIDC_AUDIENCES='pre-hospitalar-api'
    export OIDC_AUTHORIZED_PARTY='pre-hospitalar-bff'
    export OIDC_MINIMUM_ACR='2'

    read -r -s -p 'Senha do PostgreSQL local: ' DB_PASSWORD
    printf '\n'
    export DB_PASSWORD

    cd backend || exit
    ./mvnw spring-boot:run
)
```

Informe a mesma senha configurada em `infra/.env`. Caso tenha alterado o nome do banco ou o usuário, ajuste as variáveis correspondentes.

Na inicialização, o Flyway aplica ao banco as migrations pendentes (atualmente, a `V1`).

A aplicação inicia em `http://127.0.0.1:8080`.

Com a API em execução, exemplo de registro com dados sintéticos:

```bash
curl -i -X POST http://127.0.0.1:8080/api/v1/ocorrencias \
  -H 'Content-Type: application/json' \
  -d '{"descricao":"Ocorrência sintética para teste.","telefoneContato":"+5500000000000","localizacao":{"enderecoInformado":"Local fictício"}}'
```

Não use dados pessoais reais.

Encerre com `Ctrl + C`. As variáveis definidas no bloco são descartadas ao seu término.

### Estruturação de relato (Gemini) — opcional (IA-02.2)

O adaptador do Gemini para estruturar relatos fica **desabilitado por padrão**: sem `GEMINI_ESTRUTURACAO_ENABLED=true` a API inicia normalmente, não exige chave nem modelo, não cria o adaptador e não faz nenhuma chamada externa. Ele **não está exposto por HTTP** nem ligado ao registro de ocorrências, e **nunca foi executado contra a API real**.

| Variável | Finalidade |
| --- | --- |
| `GEMINI_ESTRUTURACAO_ENABLED` | *Opcional.* `true` habilita o adaptador (padrão `false`) |
| `GEMINI_API_KEY` | Chave do Gemini. Obrigatória somente quando habilitado. Exclusiva do backend: nunca em `NEXT_PUBLIC_*`, no frontend, em logs ou no repositório |
| `GEMINI_ESTRUTURACAO_MODEL` | Modelo. Obrigatório quando habilitado (sem valor padrão) |
| `GEMINI_ESTRUTURACAO_API_VERSION` | *Opcional.* Versão da API (padrão `v1`) |
| `GEMINI_ESTRUTURACAO_TIMEOUT` | *Opcional.* Prazo por tentativa e total da chamada (padrão `20s`; entre `1ms` e `60s`) |
| `GEMINI_ESTRUTURACAO_MAX_OUTPUT_TOKENS` | *Opcional.* Limite de tokens de saída (padrão `4096`; entre `256` e `8192`) |

Há uma única requisição HTTP por chamada (sem retry automático nem repetição interna do OkHttp, inclusive após `503` com `Retry-After: 0`), redirecionamentos não são seguidos, o JSON candidato é limitado a 64 KiB (em bytes UTF-8) e texto Unicode inválido (por exemplo, surrogate isolado) é rejeitado, nunca substituído. O corpo de uma resposta HTTP de sucesso com UTF-8 malformado, ou com `charset` diferente de UTF-8, também é rejeitado antes de o SDK decodificá-lo, sem substituir bytes inválidos por U+FFFD; U+FFFD legítimo continua aceito. Essa proteção cobre o caminho `generateContent` por meio do cliente HTTP do adaptador e não cobre o modo replay do SDK (abaixo). Antes de ativar com credenciais reais, garantir que as variáveis `GOOGLE_GENAI_CLIENT_MODE`, `GOOGLE_GENAI_REPLAY_ID` e `GOOGLE_GENAI_REPLAYS_DIRECTORY` do SDK não estejam definidas. O relato é enviado integralmente ao fornecedor quando a integração está habilitada: usar somente dados fictícios. Detalhes, limitações do SDK e pendências da validação real em [`docs/contratos/estruturacao-relato-gemini.md`](docs/contratos/estruturacao-relato-gemini.md).

### Endereço de escuta HTTP

Por padrão, a API escuta somente em `127.0.0.1` (loopback). O padrão vem de `server.address` em `application.yaml` (`${SERVER_ADDRESS:127.0.0.1}`) e vale também para a execução pela IDE e pelo Maven, desde que não exista um override explícito. Não é necessário passar nenhum argumento para obter o loopback.

O endereço pode ser substituído explicitamente:

- variável de ambiente `SERVER_ADDRESS`, por exemplo `SERVER_ADDRESS=127.0.0.2`;
- argumento de linha de comando `--server.address=<endereço>`, que tem precedência sobre o padrão do `application.yaml`.

Atenção: escolher uma interface externa (por exemplo, `0.0.0.0` ou o IP da rede local) expõe a API a outras máquinas da rede. O `POST` de registro é público e a API não tem TLS nativo; as consultas exigem token, mas não há isolamento por instituição. O loopback **não** substitui essas proteções: ele apenas limita o acesso à máquina local.

## Configuração do frontend

O frontend lê a origem da API em `BACKEND_API_ORIGIN`. Para configurá-la localmente, copie `frontend/.env.example` para `frontend/.env.local`, que é ignorado pelo Git, e ajuste o valor se necessário. O exemplo versionado contém somente valores fictícios.

- `BACKEND_API_ORIGIN` é usada apenas no servidor Next.js (Route Handler do BFF). Não use o prefixo `NEXT_PUBLIC_`: o valor nunca deve ser enviado ao navegador.
- Informe somente esquema, host e porta, sem caminho. Exemplo: `http://127.0.0.1:8080`.

### Transcrição de áudio no BFF (IA-01.4) — opcional

O Route Handler `POST /api/v1/transcricoes` do Next.js repassa o áudio binário (`audio/webm`, `audio/mp4` ou `audio/ogg`, até 2 MiB) à API Spring, sem persisti-lo, e devolve `{"texto": "..."}`. Está **desabilitado por padrão**, depende das habilitações do backend (`GROQ_TRANSCRICAO_ENABLED` e `TRANSCRICAO_HTTP_ENABLED`), **não foi homologado com a Groq real** e destina-se somente a dados sintéticos em laboratório. A PWA já oferece a captura opcional de áudio (IA-01.5) e a revisão humana com aplicação explícita da transcrição à descrição, por acrescentar ou substituir, sem registro automático (IA-01.6); contrato em [`docs/contratos/transcricao-audio-pwa.md`](docs/contratos/transcricao-audio-pwa.md). Não houve validação em dispositivo real nem homologação clínica. Contrato completo em [`docs/contratos/transcricao-audio-bff.md`](docs/contratos/transcricao-audio-bff.md).

| Variável (somente servidor) | Finalidade |
| --- | --- |
| `BFF_TRANSCRICAO_ENABLED` | `true` habilita a rota (padrão: desabilitada) |
| `BFF_TRANSCRICAO_ALLOWED_ORIGINS` | Origens do navegador aceitas (`Origin` exato), separadas por vírgula; obrigatória quando habilitada |

Os limites locais (2 simultâneas, 6 por minuto e 100 por dia, por processo) são voláteis e não distribuídos, e não substituem limites de proxy reverso; a rota não deve ser publicada na internet com base apenas neles.

### Sugestão sintética de endereço no BFF (REG-01-B)

O Route Handler público `POST /api/v1/localizacoes/sugestao-endereco` do Next.js recebe um par de coordenadas e devolve uma **sugestão demonstrativa** de endereço, consultando somente um catálogo local, fictício e imutável. Não há geocodificação real: nenhuma coordenada é enviada a serviços de mapas, geocodificadores, ao Spring Boot ou a qualquer outro serviço; a consulta não é persistida, não é registrada em log, não cria ocorrência e não depende de Spring Boot, PostgreSQL, Keycloak ou GPS do dispositivo. A sugestão **não** confirma um endereço real e destina-se apenas à revisão humana. Desde a REG-01-C, a PWA consome esta rota no formulário do cidadão (veja [Localização no formulário do cidadão](#localização-no-formulário-do-cidadão-reg-01-c)); o contrato acima não foi alterado.

Entrada (`Content-Type: application/json`, com `charset=utf-8` opcional; corpo de até 1.024 bytes UTF-8):

```json
{"latitude":0,"longitude":0}
```

- Exatamente as propriedades `latitude` e `longitude`, ambas números JSON finitos, sem coerção (strings numéricas, booleanos, `null`, objetos e arrays são rejeitados); latitude entre -90 e 90 e longitude entre -180 e 180, inclusive. Campos extras (inclusive `url`, `endereco` e `precisaoMetros`) são rejeitados.
- Coordenadas na query string são ignoradas; somente o corpo JSON é considerado.

Respostas `200`, com envelope fechado (sem eco das coordenadas, precisão, confiança ou identificadores):

```json
{"situacao":"DISPONIVEL","enderecoSugerido":"Rua Sintética Alfa, 10"}
```

```json
{"situacao":"SEM_COBERTURA"}
```

Fixtures do catálogo (coordenadas demonstrativas; os endereços **não** correspondem à localização real dos pontos):

| Latitude | Longitude | Endereço sugerido |
| --- | --- | --- |
| `0` | `0` | Rua Sintética Alfa, 10 |
| `12.5` | `-45.25` | Avenida Sintética Beta, 20 |

A correspondência é numérica e exata, sem arredondamento, tolerância ou vizinho mais próximo (`-0` equivale a `0`); qualquer outro par, como `12.5, -45.2501`, resulta em `SEM_COBERTURA`.

Erros, com envelope `{"codigo":"...","mensagem":"..."}` e mensagens fixas que não repetem corpo, coordenadas, endereço, `Origin` nem configuração:

| Status | Código | Situação |
| --- | --- | --- |
| `400` | `CORPO_INVALIDO` | Corpo ausente, vazio, malformado, UTF-8 inválido, `Content-Length` não decimal ou divergente do recebido, ou incompatível com o contrato. |
| `403` | `ORIGEM_NAO_PERMITIDA` | `Origin` ausente, `null`, múltiplo ou diferente de uma origem configurada. |
| `413` | `CORPO_MUITO_GRANDE` | `Content-Length` declarado ou corpo efetivamente recebido acima de 1.024 bytes. |
| `415` | `TIPO_DE_CONTEUDO_NAO_SUPORTADO` | `Content-Type` ausente, diferente de `application/json` ou com parâmetro além de `charset=utf-8`. |
| `429` | `CONCORRENCIA_EXCEDIDA` | Já há 4 consultas em andamento no processo. |
| `429` | `QUOTA_EXCEDIDA` | 30 admissões nos últimos 60 s no processo; inclui `Retry-After` em segundos inteiros. |
| `499` | `REQUISICAO_CANCELADA` | O cliente cancelou a requisição (resposta lógica; pode não ser entregue). |
| `503` | `SERVICO_NAO_CONFIGURADO` | `BFF_LOCALIZACAO_ALLOWED_ORIGINS` ausente, vazia ou inválida. |
| `503` | `SUGESTAO_INDISPONIVEL` | O catálogo falhou ou produziu um resultado incompatível. |
| `504` | `TEMPO_ESGOTADO` | O processamento, incluindo a leitura do corpo, excedeu 3 s. |

Todas as respostas do handler trazem `Content-Type: application/json; charset=utf-8`, `Cache-Control: no-store` e `X-Content-Type-Options: nosniff`, sem cookies nem cabeçalhos CORS. `GET` e `HEAD` recebem `405` e `OPTIONS` recebe `204` com `Allow: OPTIONS, POST`, ambos gerados pelo próprio Next.js e sem autorização CORS. Um `Content-Length` malformado é rejeitado com `400` pelo parser HTTP do Node antes de chegar ao handler.

| Variável (somente servidor) | Finalidade |
| --- | --- |
| `BFF_LOCALIZACAO_ALLOWED_ORIGINS` | Origens do navegador aceitas (`Origin` exato), separadas por vírgula: somente `http`/`https`, com porta opcional e barra final única, sem caminho, credenciais, query, fragmento, curinga, barra invertida, caracteres de controle ou segmentos vazios. Um segmento inválido invalida toda a lista. |

Limites: corpo de 1.024 bytes, resposta de até 4.096 bytes, 4 consultas simultâneas sem fila e 30 admissões por janela móvel de 60 s, ambos **por processo**, voláteis e não distribuídos, e orçamento de 3 s contado a partir da entrega da requisição ao handler (não inclui proxy nem transporte anteriores; os timers do Node são cooperativos, portanto não se trata de SLA de rede). A validação de `Origin` não é autenticação: um cliente HTTP arbitrário pode definir esse cabeçalho. Logs de proxies externos ao repositório não são controlados pelo BFF.

### Localização no formulário do cidadão (REG-01-C)

O formulário público (`RegistrarOcorrenciaForm`) integra a captura pontual do GPS, a sugestão sintética da REG-01-B e os metadados opcionais da REG-01-A. A localização é informação de apoio ao registro, não uma decisão clínica. Os contratos do BFF de registro, da rota de sugestão e da API **não** foram alterados.

- **Declaração sobre o dispositivo.** A pergunta "Este dispositivo está no local da ocorrência?" (Sim/Não) começa sem seleção e não é inferida do acionamento da captura. Ela não é exigida para registrar somente com endereço, mas a captura só fica disponível após a resposta **Sim**: o botão e o manipulador da captura exigem `dispositivoNoLocal === true`, e sem resposta ou com **Não** o GPS não é solicitado. Selecionar **Sim** apenas habilita o botão; a captura depende de um clique posterior. Selecionar **Não** descarta coordenadas, precisão e origem das coordenadas, cancela a captura e a consulta de sugestão em andamento, descarta a sugestão não aplicada, desabilita a captura e desfaz a confirmação do endereço, que é preservado. Voltar para **Sim** não recupera coordenadas descartadas nem inicia captura.
- **Captura pontual.** O GPS é solicitado somente pelo botão "Usar minha localização atual" (`getCurrentPosition` com `enableHighAccuracy: true`, `timeout: 15000` e `maximumAge: 0`), nunca no carregamento, ao digitar o endereço ou de forma contínua. Em contexto inseguro (`window.isSecureContext === false`) a posição não é solicitada e a interface pede o endereço. A posição é apresentada como posição estimada do dispositivo; o arredondamento é somente visual.
- **Precisão opcional.** `coords.accuracy` é preservada como `precisaoMetros` somente quando é número finito e `>= 0` (zero e decimais preservados); valores ausentes, nulos, textuais, `NaN`, infinitos ou negativos são omitidos, sem descartar coordenadas válidas.
- **Sugestão sintética.** Com uma captura válida e a declaração **Sim**, a PWA faz no máximo uma consulta automática por captura a `POST /api/v1/localizacoes/sugestao-endereco`, com corpo contendo somente `latitude` e `longitude` (sem arredondamento), `credentials: "same-origin"` (desde a DEPLOY-03.2-B, para que o navegador envie a credencial de borda da mesma origem), `cache: "no-store"`, `redirect: "error"`, `AbortController` próprio e prazo de 5 s no cliente, independente do prazo de 15 s do registro. O cabeçalho `Origin` é definido pelo navegador. Não há polling nem nova tentativa automática, inclusive após `429` com `Retry-After`; uma nova consulta depende de nova captura. A correspondência das fixtures é exata (veja a tabela da REG-01-B); qualquer outro par resulta em `SEM_COBERTURA`, apresentado como "Não há sugestão para esta posição. Você pode informar o endereço."
- **Respostas obsoletas.** Cada consulta pertence a uma geração; nova captura (inclusive com o mesmo par), remoção da localização, declaração **Não**, envio válido do registro e desmontagem invalidam a geração antes do `abort`. Respostas, erros e leituras de JSON de gerações antigas são descartados, mesmo quando o `fetch` não respeita o cancelamento.
- **Falhas da sugestão.** `400`, `403`, `413`, `415`, `429`, `499`, `503`, `504`, falha de rede, prazo esgotado e respostas fora do envelope fechado (JSON malformado, tipos inesperados, propriedades extras e endereço que viole as regras de saída do BFF: vazio ou somente com espaços, inclusive NBSP; com caracteres de controle `U+0000`–`U+001F`, `DEL`, controles C1, `U+2028` ou `U+2029`; ou acima de 500 pontos de código no texto bruto, sem remoção de espaços) apenas encerram a consulta com uma mensagem auxiliar. Coordenadas, precisão, endereço, confirmação, descrição e telefone são preservados, e o registro continua possível pelo endereço confirmado ou pelas coordenadas elegíveis.
- **Aplicação explícita e proveniência.** A sugestão aparece como "Sugestão demonstrativa, ainda não confirmada.", fora do campo de endereço, com as ações "Aplicar sugestão" e "Ignorar sugestão"; quando já há texto digitado, a interface avisa que aplicar o substituirá. Texto digitado é `MANUAL`, mesmo que igual a uma fixture. Texto aplicado é `SUGESTAO` enquanto coincide com o texto-base (comparação sem espaços das bordas) e `SUGESTAO_CORRIGIDA` quando diverge. Apagar o texto não abandona a proveniência; para isso existe a ação "Informar outro endereço", que limpa o campo e volta a `MANUAL`.
- **Confirmação humana.** O botão "Confirmar este endereço" confirma o texto vigente; digitar, aplicar uma sugestão ou informar outro endereço não confirma. Qualquer edição desfaz a confirmação, que não retorna ao desfazer a edição; apagar o texto a remove. Uma nova captura desfaz a confirmação de um endereço vindo de sugestão, preserva o texto e a proveniência e exibe, já ao iniciar a captura e independentemente do resultado dela (sucesso, falha, timeout ou cancelamento), "Este endereço veio de uma sugestão de localização anterior. Confira se corresponde ao local da ocorrência antes de confirmar." até a confirmação, a aplicação de outra sugestão ou "Informar outro endereço"; a sugestão da nova posição nunca substitui o texto automaticamente. Endereços exclusivamente manuais não recebem esse aviso. Texto vazio, em branco, com `U+0000` ou acima de 500 pontos de código não pode ser confirmado.
- **Envio.** Todo endereço incluído no payload precisa estar confirmado; caso contrário o envio é bloqueado, o rascunho é mantido e o foco vai para "Confirmar este endereço". Como a captura exige a declaração **Sim**, coordenadas sem essa declaração não chegam ao rascunho; a projeção ainda bloqueia essa combinação como defesa adicional. A montagem é feita pela função pura `projetarLocalizacao` (`frontend/src/features/ocorrencias/localizacao-registro.ts`): coordenadas vão com `origemCoordenadas = DISPOSITIVO` e `dispositivoNoLocal = true`; o endereço vai com `origemEndereco` e `enderecoConfirmado = true`; `dispositivoNoLocal` é omitido quando não houve resposta; metadados sem evidência são omitidos; zero e `false` são preservados. Um envio válido durante a consulta de sugestão não a aguarda: invalida e aborta a consulta e envia o payload já fixado. O formulário, as coordenadas, a declaração, a sugestão, a proveniência e a confirmação são limpos somente após `201` com confirmação válida; erros e resultados incertos preservam o rascunho, sem reenvio automático. Erros `422` em `origemEndereco` e `enderecoConfirmado` são associados ao endereço, e em `precisaoMetros`, `origemCoordenadas` e `dispositivoNoLocal`, à pergunta sobre o dispositivo.

Combinações possíveis no payload de `localizacao`:

| Situação | `localizacao` enviada |
| --- | --- |
| Dispositivo no local, somente GPS | `{"latitude":0,"longitude":0,"precisaoMetros":0,"origemCoordenadas":"DISPOSITIVO","dispositivoNoLocal":true}` |
| Dispositivo fora do local | `{"dispositivoNoLocal":false,"enderecoInformado":"Rua de Teste, 8","origemEndereco":"MANUAL","enderecoConfirmado":true}` |
| Endereço manual, sem declaração | `{"enderecoInformado":"Rua de Teste, 8","origemEndereco":"MANUAL","enderecoConfirmado":true}` |
| Declaração Sim, GPS indisponível | `{"dispositivoNoLocal":true,"enderecoInformado":"Rua de Teste, 8","origemEndereco":"MANUAL","enderecoConfirmado":true}` |
| Sugestão aceita | `{"latitude":0,"longitude":0,"origemCoordenadas":"DISPOSITIVO","dispositivoNoLocal":true,"enderecoInformado":"Rua Sintética Alfa, 10","origemEndereco":"SUGESTAO","enderecoConfirmado":true}` |
| Sugestão corrigida | `{"latitude":12.5,"longitude":-45.25,"origemCoordenadas":"DISPOSITIVO","dispositivoNoLocal":true,"enderecoInformado":"Avenida Sintética Beta, 22","origemEndereco":"SUGESTAO_CORRIGIDA","enderecoConfirmado":true}` |

A exigência de confirmação explícita pertence somente a esta interface: o BFF e a API continuam aceitando registros legados (somente endereço, somente coordenadas ou ambos, sem metadados).

**Configuração e limitações.** A rota de sugestão exige `BFF_LOCALIZACAO_ALLOWED_ORIGINS` com a origem exata usada pelo navegador (por exemplo, a origem HTTPS servida pelo Caddy local); sem ela, a sugestão falha com `503` e o registro continua possível. A Geolocation API exige contexto seguro, portanto o GPS só funciona em HTTPS ou em `localhost`. Coordenadas e precisão não são gravadas em `localStorage`, `sessionStorage`, URL ou console, e só chegam ao backend no registro autorizado pelo cidadão. As fixtures são demonstrativas e não correspondem à localização real dos pontos. A REG-01-C foi validada somente com testes unitários, de componente (jsdom, com GPS e `fetch` simulados) e com a suíte HTTP existente; **não** houve ensaio em navegador real, HTTPS/Caddy, geolocalização real, API Spring real nem verificação de persistência no PostgreSQL, que permanecem pendentes.

### Registro idempotente no BFF e na PWA (DEPLOY-03.2-B)

Esta etapa integra a idempotência do backend ao portal do cidadão e prepara o BFF para uma futura demonstração remota. Ela **não** altera o backend Java, as migrations, o Caddyfile, o Docker Compose nem a autenticação profissional, e **não** abre túnel nem expõe a aplicação: o modo remoto vem **desabilitado** e a exposição pública **não está autorizada**.

**Ciclo de vida da tentativa (PWA).** Após a validação dos campos, a PWA projeta o payload com as funções existentes, gera uma chave com `crypto.randomUUID()` (UUID v4; sem a API criptográfica nada é enviado e não há alternativa com `Math.random`), serializa o payload **uma única vez** e mantém o par imutável `{ chave, corpo }` em memória. O envio usa URL relativa, `Idempotency-Key`, `credentials: "same-origin"`, `redirect: "error"`, `cache: "no-store"` e prazo de 15 s; o bloqueio síncrono por referência impede envios concorrentes pela mesma interface.

| Resposta do BFF | Efeito na PWA |
| --- | --- |
| `201` com `id` (UUID), `status` `RECEBIDA` e `registradaEm` (somente essas três propriedades) | Encerra a tentativa, mostra o identificador recebido (sem recalcular `id` ou data) e limpa o rascunho |
| `422` válido (`campo` e `codigo`) | Rejeição conclusiva: libera a edição, descarta a tentativa e destaca o campo |
| `400` `CORPO_INVALIDO`, `CHAVE_IDEMPOTENCIA_AUSENTE` ou `CHAVE_IDEMPOTENCIA_INVALIDA`; `413`; `415` | Rejeição conclusiva, sem ocorrência registrada: libera a edição e descarta a tentativa. O `400` `CORPO_INVALIDO` pode ser produzido pelo BFF, antes do encaminhamento, ou pelo backend, durante a desserialização, antes da execução do caso de uso; nem todo `CORPO_INVALIDO` ocorre antes do encaminhamento ao Java |
| `409` `CHAVE_IDEMPOTENCIA_CONFLITANTE` | Preserva o contexto, informa que a chave está associada a outro conteúdo, **não** cria outra chave e desabilita o reenvio; resta “Iniciar nova tentativa” |
| `429` (`CONCORRENCIA_EXCEDIDA` ou `QUOTA_EXCEDIDA`), `503` `SERVICO_NAO_CONFIGURADO`, `403` e `408` reconhecidos | A requisição não foi encaminhada: preserva a tentativa e o rascunho bloqueado, informa `Retry-After` quando houver e permite “Reenviar mesma tentativa” |
| Timeout, falha de rede, `502`, `504`, `201` inválido e qualquer resposta não reconhecida | **Resultado indeterminado**: preserva chave e corpo, bloqueia o formulário, avisa que a ocorrência pode ter sido registrada e oferece o reenvio manual da mesma tentativa |

- O reenvio manual usa exatamente a chave e o JSON da primeira tentativa; a localização e o payload **não** são recalculados.
- A incerteza permanece até haver um `201` válido ou o descarte explícito: uma rejeição posterior (`400`, `422`, `429`, `503`) **não** a resolve, e o formulário continua bloqueado.
- “Iniciar nova tentativa” exige confirmação explícita sobre o risco de duplicidade quando há incerteza ou conflito; após confirmar, o rascunho continua preenchido e editável, e uma nova chave só é gerada no próximo envio válido. Sem incerteza, o descarte não pede confirmação.
- Operações assíncronas pendentes (geolocalização, sugestão de endereço e aplicação de áudio) são canceladas ou invalidadas ao enviar, e callbacks atrasados não alteram o rascunho bloqueado nem uma tentativa posterior.
- **Limitação:** o estado existe somente na memória do componente. Recarregar ou fechar a página durante uma situação indeterminada **perde** a tentativa e, com ela, a possibilidade de confirmar sem duplicar. Não há `localStorage`, `sessionStorage`, IndexedDB, fila offline, reenvio automático nem sincronização em segundo plano.

**Contratos do BFF (`POST /api/v1/ocorrencias`).** A chave é opcional no ingresso local e **obrigatória** no remoto (`400` `CHAVE_IDEMPOTENCIA_AUSENTE` antes de ler o corpo). Aceita um único UUID v4 canônico de 36 caracteres (maiúsculas ou minúsculas); valor vazio, malformado, duplicado ou combinado resulta em `400` `CHAVE_IDEMPOTENCIA_INVALIDA`. A chamada ao Java monta explicitamente somente `Content-Type`, `Accept` e `Idempotency-Key`, com `credentials: "omit"` e `redirect: "error"`: `Authorization`, `Proxy-Authorization`, cookies, tokens, prova interna e cabeçalhos de encaminhamento nunca são repassados. As respostas do Java são filtradas (nenhum `detail`, `instance`, título ou causa interna); no caminho com chave, `400` e `409` só são repassados com os códigos reconhecidos, e qualquer outra resposta inesperada vira `502` `RESPOSTA_INVALIDA` com `registroIncerto`. Sem chave (ingresso local), o contrato legado é preservado.

| Status | Código | Situação |
| --- | --- | --- |
| `400` | `CHAVE_IDEMPOTENCIA_AUSENTE` / `CHAVE_IDEMPOTENCIA_INVALIDA` | Chave obrigatória ausente (remoto) ou inválida |
| `403` | `ORIGEM_NAO_PERMITIDA` | `Origin` diferente da origem remota configurada (ou igual a ela no ramo local) |
| `403` | `INGRESSO_NAO_AUTORIZADO` | Prova ausente, incorreta ou incoerente com o marcador; ou cabeçalhos reservados com o modo remoto desabilitado |
| `408` | `ENVIO_EXPIRADO` | Corpo não recebido por completo em 3 s (também no ramo local) |
| `409` | `CHAVE_IDEMPOTENCIA_CONFLITANTE` | Mesma chave com conteúdo diferente |
| `413` / `415` | `CORPO_MUITO_GRANDE` / `TIPO_DE_CONTEUDO_NAO_SUPORTADO` | Acima de 64 KiB; formato incompatível |
| `429` | `CONCORRENCIA_EXCEDIDA` / `QUOTA_EXCEDIDA` | Quatro vagas simultâneas ou 12 admissões em 60 s (ingresso remoto); inclui `Retry-After` (`1` na concorrência; até a expiração da admissão mais antiga, arredondado para cima, na cota, que tem prioridade quando ambos os limites estão ativos) |
| `499` | `REQUISICAO_CANCELADA` | O cliente desconectou (resposta lógica; pode não ser entregue) |
| `502` / `504` | `RESPOSTA_INVALIDA`, `FALHA_DE_COMUNICACAO` / `TEMPO_ESGOTADO` | Resultado indeterminado (`registroIncerto`) |

As respostas cidadãs trazem `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, sem cookies e sem CORS.

**Modo remoto (desabilitado por padrão).** Variáveis exclusivas do servidor (nunca `NEXT_PUBLIC_*`; sem segredos reais em arquivos versionados):

| Variável | Finalidade |
| --- | --- |
| `BFF_CIDADAO_REMOTE_ENABLED` | Somente o literal `true` habilita |
| `BFF_CIDADAO_REMOTE_ORIGIN` | Origem HTTPS explícita e canônica (sem caminho, credenciais, query, fragmento, curinga, maiúsculas ou porta padrão) |
| `BFF_CIDADAO_PROXY_PROOF` | Segredo de 32 a 256 caracteres (`A-Za-z0-9._~+/=-`), alta entropia, fornecido na execução; independente de qualquer outro segredo |

Habilitado com configuração incompleta ou inválida, os dois `POST` cidadãos (registro e sugestão de endereço) respondem `503` `SERVICO_NAO_CONFIGURADO`. Contrato para a DEPLOY-03.3: o proxy deve enviar `X-BFF-Ingresso-Remoto: 1` e `X-BFF-Proxy-Proof: remoto:<segredo>` no ingresso remoto, e **omitir** o marcador e enviar `X-BFF-Proxy-Proof: local:<segredo>` no ingresso local. A prova é comparada por digestos SHA-256 com `timingSafeEqual` (sem exceção para comprimentos diferentes); cabeçalhos vazios, duplicados, combinados ou incoerentes falham fechados. No ingresso remoto exige-se `Origin` **exatamente** igual à origem configurada (ausente, vazio, `null`, divergente ou duplicado são recusados) antes de ler o corpo, ocupar vaga ou acessar serviços; `Host`, `Forwarded` e `X-Forwarded-*` não são considerados. Com o modo desabilitado, as chamadas locais comuns são preservadas e os cabeçalhos reservados são recusados. A prova **não** substitui autenticação, não aparece em respostas nem logs, e `BFF_LOCALIZACAO_ALLOWED_ORIGINS` continua valendo somente para a sugestão local. A injeção desses cabeçalhos pelo Caddy foi **configurada** na DEPLOY-03.3-A (`infra/demo/Caddyfile` e `infra/demo/ingresso-cidadao-launcher.sh`) e validada somente em laboratório descartável com *upstream* sintético; o ingresso remoto permanece **desabilitado por padrão** e **não está apto para exposição** (inventário dos *assets*, validação com a imagem real e túnel pendentes; veja [docs/implantacao-demo.md](docs/implantacao-demo.md), seção 25).

**Limites.**

| Controle | Registro | Sugestão de endereço |
| --- | --- | --- |
| Corpo recebido (bytes efetivamente lidos do stream; `Content-Length` não é a única barreira) | 64 KiB | 1 KiB |
| Prazo de leitura do corpo | 3 s (remoto e local) | 3 s |
| Comunicação com o Java | 10 s | não se aplica |
| Prazo total do handler | 13 s | não se aplica |
| Resposta do Java | 64 KiB | 4 KiB |
| Admissão (por processo, sem fila, relógio monotônico, sem identificação por IP) | 4 simultâneas e 12 em 60 s, **somente no ingresso remoto** | 4 simultâneas e 30 em 60 s (instância própria) |

No ingresso remoto, `Content-Type` deve ser `application/json` com `charset` UTF-8 opcional e a codificação de conteúdo, se presente, `identity` (política idêntica no registro e na sugestão de endereço, aplicada antes de ler o corpo e de ocupar vaga); UTF-8 malformado é recusado com `400` (sem substituição silenciosa). No registro remoto, o `Content-Length`, quando presente, também precisa coincidir com os bytes efetivamente recebidos (divergência é recusada com `400` antes de encaminhar ao Java); a ausência do cabeçalho continua aceita. Essa comparação não detecta ambiguidades que o parser HTTP do Node já normalizou antes do handler. A admissão conta a requisição mesmo que falhe depois; as vagas são liberadas em sucesso, falha, timeout e cancelamento, sem aguardar a drenagem de streams. Os limites são voláteis, locais ao processo e **não** substituem limites de proxy. **Cabeçalhos duplicados:** pelo HTTP real (`next start`), `Origin`, `Idempotency-Key`, `X-BFF-Ingresso-Remoto` e `X-BFF-Proxy-Proof` duplicados chegam mesclados ao handler e são recusados; já o parser do Node mantém apenas o primeiro `Content-Type` duplicado antes de o handler vê-lo (verificado), portanto a borda **deve obrigatoriamente** rejeitar `Content-Type` duplicado, antes da normalização feita pelo Node (condição obrigatória da DEPLOY-03.3, configurada no listener cidadão do Caddy na DEPLOY-03.3-A e validada somente em laboratório com *upstream* sintético; falta validá-la com a imagem real e através do túnel).

**Limite do cancelamento no backend (observado em PostgreSQL descartável).** O prazo do BFF limita a espera do Node, **não** cancela a transação Java nem a espera por lock no PostgreSQL. Em um ensaio com a reserva de uma chave mantida por uma transação não confirmada: (1) as requisições ao BFF responderam `504` `TEMPO_ESGOTADO` em 10,0 s; (2) os backends do Java **continuaram** aguardando (`wait_event_type = Lock`, `transactionid`) depois do `504`, ao menos 75 s, sem qualquer timeout (o backend não define `lock_timeout`, timeout transacional nem pool próprio); (3) com 9 requisições admitidas em cerca de 34 s, 9 dos 10 backends do pool padrão do Hikari ficaram bloqueados (uma sonda com outra chave ainda foi atendida; por inferência, um décimo bloqueio esgotaria o pool, que a cota de 12 admissões por minuto do BFF permite alcançar em menos de um minuto, e esse esgotamento **não** foi medido); (4) ao liberar o lock, o Java concluiu a gravação **depois** de o BFF ter respondido `504`; (5) o reenvio com a mesma chave devolveu o comprovante original (`201`), o conteúdo divergente devolveu `409`, e o banco manteve **uma** ocorrência e **uma** reserva. A precondição é uma transação presa na mesma chave (por exemplo, lentidão do banco); o cliente HTTP não consegue produzi-la sozinho, pois o corpo é lido antes da transação. Ainda assim, em tal degradação o pool compartilhado com a área profissional pode se esgotar. **Mitigação obrigatória antes da abertura do túnel:** limitar a espera por lock no backend. A DEPLOY-03.2-C implementou `lock_timeout` de três segundos, local à transação do registro com chave, e o validou em PostgreSQL descartável (veja [Limite de espera por locks](#limite-de-espera-por-locks-no-registro-idempotente-deploy-032-c)); a mitigação só será considerada concluída após a auditoria independente. O parágrafo acima descreve o comportamento observado **antes** dela. Aceitar e registrar o risco **não** é alternativa admitida: sem essa mitigação concluída e validada, a exposição pública não está autorizada.

**Validação desta etapa.** Executados: testes unitários e de componente (jsdom, `fetch` simulado), testes HTTP contra `next start` com *upstream* simulado (cabeçalhos duplicados, *streams* sem `Content-Length`, upload lento, desconexão, admissão, cota) e uma integração focal em infraestrutura descartável (projeto Compose exclusivo, PostgreSQL 17.11 em `tmpfs`, porta dinâmica em loopback, API Spring compilada do `HEAD`, IA real desabilitada, Firefox headless com perfil temporário): o registro pela PWA passou por BFF, Java e PostgreSQL com **a mesma chave e o mesmo JSON** (comparados byte a byte) nos dois envios, a perda do primeiro resultado foi **simulada para a interface** (o `fetch` do navegador descartou o resultado depois de o BFF respondê-lo, **não** é uma falha real de transporte após o `commit`), o reenvio manual devolveu o mesmo comprovante (`id`, `status`, `registradaEm`) e o banco registrou uma ocorrência e uma reserva. O ingresso remoto foi exercitado de ponta a ponta (BFF, Java e PostgreSQL) por requisições HTTP diretas, **não** pelo navegador, sem Caddy e sem ngrok. A autenticação profissional (MFA incluída) não foi exercitada nem alterada.

**Condições obrigatórias da DEPLOY-03.3 (não implementadas aqui):** (1) listener dedicado do Caddy restrito ao loopback; (2) lista positiva de métodos e caminhos cidadãos; (3) bloqueio da área profissional, da identidade e da transcrição; (4) remoção e reinjeção confiável dos cabeçalhos internos; (5) exclusão de `Authorization`, cookies e provas das fronteiras indevidas; (6) ocultação de `Idempotency-Key` e da prova interna nos logs; (7) configuração explícita da origem do ngrok; (8) configuração da origem local da sugestão de endereço no Compose; (9) verificação de continuidade da área profissional; (10) mitigação da espera prolongada por locks no backend, implementada e validada antes da abertura do túnel (aceitar o risco não é permitido): implementada e validada focalmente na DEPLOY-03.2-C, com auditoria independente pendente; (11) rejeição, na borda, de `Content-Type` duplicado antes da normalização pelo Node. A nova imagem não deve ser implantada em ambiente com logs ativos antes de concluir as proteções de logs.

## Imagens Docker da API e do frontend (DEPLOY-01)

A DEPLOY-01 entrega duas imagens Docker independentes, construídas a partir das fontes, que dispensam Java, Maven e Node.js no host de execução: `backend/Dockerfile` (API Spring Boot) e `frontend/Dockerfile` (Next.js com o BFF). **A composição integrada e persistente da stack (Docker Compose, proxy reverso, provisionamento do Keycloak) é entregue pela DEPLOY-02 e está descrita em [Stack integrada de demonstração (DEPLOY-02)](#stack-integrada-de-demonstração-deploy-02).** Esta etapa foi validada em um laboratório descartável (PostgreSQL 17.11 e Keycloak 26.8.1 em `tmpfs`, TLS por CA temporária, loopback) e **não autoriza exposição pública**.

### Pré-requisitos e construção

- Docker com BuildKit (`docker buildx`), acesso à Internet para o Maven Central, o registro npm e o repositório de pacotes Ubuntu (usado no estágio de build) e plataforma `linux/amd64`.
- O estágio de build da API instala `unzip` por `apt-get` (HTTPS), de modo que o Maven Wrapper use a distribuição `.zip` no builder. A instalação não é necessária à integridade: sem `unzip`, o Wrapper baixa o `.tar.gz`, que é validado por checksum próprio (ver [Maven Wrapper e verificação de integridade](#maven-wrapper-e-verificação-de-integridade)).
- O contexto de cada imagem é a própria pasta (`backend/` ou `frontend/`). Os `.dockerignore` usam **lista de permissão**: apenas `pom.xml`, `mvnw`, `.mvn/wrapper/maven-wrapper.properties` e `src/main` (API) e `package*.json`, `next.config.ts`, `tsconfig.json`, `public` e `src` (frontend) são enviados ao builder. Depois da lista de permissão, as mesmas exclusões **por nome**, em qualquer profundidade, valem para os dois contextos: `.env` e variantes (`.env.*`, `*.env`), `.npmrc`, `settings.xml` e `settings-security.xml`, chaves e certificados (`*.pem`, `*.key`, `*.p12`, `*.pfx`, `*.jks`, `*.keystore`, `*.truststore`, `*.crt`, `*.cer`, `*.der`, `*.p8`, `*.ppk`, `id_rsa`, `id_dsa`, `id_ecdsa` e `id_ed25519`), `.git`, `.idea`, `.vscode`, diretórios `evidencias` e `evidences`, `*.log` e `logs`, `target`, `.next`, `node_modules`, `coverage`, `*.tsbuildinfo`, `.cache`, `.m2`, `.npm` e `.eslintcache`. Essas regras **reduzem o risco de envio acidental, mas não garantem a ausência de segredos**: um segredo com outro nome, ou escrito dentro de um arquivo permitido (por exemplo, em `src`), não é detectado por padrões de nome. Não use padrões amplos, como `*log*`, que removeriam diretórios legítimos (`login`, `logout`).
- A resolução de DNS do Docker Desktop falhou de forma intermitente durante a validação (`apt`, Maven Central e npm). Quando ocorrer, repita o build; como contingência pontual, `--add-host <host>:<IPv4>` no próprio comando `docker buildx build` (por exemplo, para `archive.ubuntu.com`, `security.ubuntu.com` e `repo.maven.apache.org`) mantém o HTTPS e a validação TLS pelo nome do host, sem alterar a configuração global do Docker.

### Maven Wrapper e verificação de integridade

`backend/.mvn/wrapper/maven-wrapper.properties` fixa o Maven 3.10.0 e dois checksums SHA-256, um por formato da distribuição (o SHA-512 publicado em Maven Central e em archive.apache.org foi conferido para ambos os arquivos):

| Formato | Propriedade | Quando é usado |
| --- | --- | --- |
| `.zip` | `distributionSha256Sum` | `unzip` disponível (padrão do Linux/macOS com `unzip`) e sempre no Windows (`mvnw.cmd`) |
| `.tar.gz` | `distributionTarGzSha256Sum` | `unzip` ausente (`mvnw` POSIX; exige `tar` e `gzip`) |

- Em POSIX, o `mvnw` verifica o checksum **do formato efetivamente baixado**, inclusive quando a origem é substituída por `MVNW_REPOURL`. O primeiro download exige `wget`, `curl` ou JDK (`javac`, para o downloader embutido) e `sha256sum` ou `shasum`; sem ferramenta de verificação, o script falha de forma explícita.
- Checksum divergente, propriedade ausente para o formato usado ou propriedade malformada (fora de 64 caracteres hexadecimais minúsculos) interrompem o script com saída diferente de zero **antes** da extração e da execução do Maven. Não há tentativa automática com outro formato nem variável de ambiente que ignore a verificação.
- A verificação ocorre **somente no caminho de download**. Uma distribuição já instalada em `~/.m2/wrapper/dists` (ou em `MAVEN_USER_HOME`) é reutilizada sem nova verificação: uma execução bem-sucedida com cache preenchido não prova a integridade da distribuição instalada. Para validar de novo, use um `MAVEN_USER_HOME` vazio.
- O Windows (`mvnw.cmd`) permanece inalterado: usa apenas o `.zip` e `distributionSha256Sum`, e a propriedade adicional é ignorada. Essa compatibilidade foi confirmada por inspeção do script, **não** por execução em Windows.
- Se nenhuma das duas propriedades existir, o Wrapper não verifica a distribuição (comportamento do projeto Maven Wrapper). Mantenha as duas ao atualizar o Maven: recalcule os dois SHA-256 e confira-os com os checksums oficiais.

```bash
docker buildx build --platform linux/amd64 --load -t pre-hospitalar/api:deploy01 backend

BUILD_REVISION="<identificador rastreável da revisão e das fontes>"
docker buildx build --platform linux/amd64 --load \
  --build-arg BUILD_REVISION="$BUILD_REVISION" \
  -t pre-hospitalar/web:deploy01 frontend
```

`BUILD_REVISION` é obrigatório na imagem web (o build falha se estiver vazio) e passa a ser o `BUILD_ID` do Next.js (`generateBuildId` em `frontend/next.config.ts`). Sem a variável, as execuções locais (`npm run build`) mantêm o identificador aleatório padrão do Next.js. Ao construir a partir de uma árvore modificada, **não** use apenas o hash do commit: inclua um resumo das fontes (por exemplo, `<hash curto>-src<12 hex do SHA-256 do manifesto do contexto>`), para que o identificador não afirme uma correspondência exata com o commit. Os identificadores efetivos da validação constam no relatório de evidências.

### Bases oficiais (fixadas por tag e digest do índice multiplataforma)

| Uso | Referência | Versão efetiva |
| --- | --- | --- |
| Build da API | `eclipse-temurin:25.0.5.1_2-jdk-noble@sha256:92587adbac1fd834b99eec8f7730ea84cd31e950f298655c43097f156a5583ca` | Temurin 25.0.5.1+2 |
| Runtime da API | `eclipse-temurin:25.0.5.1_2-jre-noble@sha256:e7c82c0971967388515e64f063e4dd5a162c5250991ba514a3f33d2146037185` | Temurin 25.0.5.1+2 (JRE) |
| Build e runtime do frontend | `node:22.23.5-bookworm-slim@sha256:be979e5523c76fa4d5ca4ebd3099078f220aa47ec39c48ad5b5df9314debd6eb` | Node.js 22.23.5, npm 10.9.9 |

Essas versões corretivas substituem Temurin 25.0.5+8 e Node.js 22.23.1 **somente nas imagens**; `pom.xml`, `package.json` e o lockfile não foram alterados. Corrigir as bases não garante ausência de outras vulnerabilidades. O Maven Wrapper continua em 3.3.4 com Maven 3.10.0 e valida a distribuição no download por `distributionSha256Sum` (`.zip`) e `distributionTarGzSha256Sum` (`.tar.gz`), calculados depois de conferir o SHA-512 publicado no Maven Central e no archive.apache.org (detalhes em [Maven Wrapper e verificação de integridade](#maven-wrapper-e-verificação-de-integridade)).

### Imagem da API

- Build multi-stage: `./mvnw -B -ntp -Dmaven.test.skip=true package` (empacota o artefato; **não** substitui a execução dos testes). O runtime usa somente o JRE e o JAR em `/app/app.jar`.
- Usuário `app` (UID/GID 10001), diretório `/app`, porta interna `8080`, `SERVER_ADDRESS=0.0.0.0`, `TZ=UTC`. O sistema de arquivos da aplicação é somente leitura para o processo; a gravação é necessária apenas em `/tmp` (a imagem funciona com `--read-only --tmpfs /tmp`).
- **Exceção aprovada de execução:** dentro da imagem de runtime a API inicia por `java -jar` (`ENTRYPOINT ["java"]`, `CMD ["-jar", "/app/app.jar"]`, formato exec, o JVM é o PID 1 e recebe `SIGTERM`, com *graceful shutdown* do Spring). A regra de executar o backend pelo Maven Wrapper continua valendo para o desenvolvimento local e para o build.
- Configuração somente por variáveis de ambiente em runtime, sem valores padrão para o que é obrigatório: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `OIDC_ISSUER_URI`, `OIDC_JWK_SET_URI`, `OIDC_AUDIENCES`, `OIDC_AUTHORIZED_PARTY`, `OIDC_MINIMUM_ACR` (`>= 2`) e as opcionais já descritas em [Executar a API](#executar-a-api). Flyway (`V1` a `V3`) e `ddl-auto=validate` permanecem ativos. Integrações externas ficam desabilitadas por padrão (`GROQ_TRANSCRICAO_ENABLED`, `TRANSCRICAO_HTTP_ENABLED`, `GEMINI_ESTRUTURACAO_ENABLED` = `false`). Não há Actuator nem endpoint de saúde nesta etapa.
- **Banco de dados:** nunca aponte `DB_URL` para um banco de desenvolvimento ou persistente. O Flyway migra o banco apontado assim que a API inicia. Use apenas um banco descartável e valide a identidade dele antes de iniciar a API (barreiras da [INT-01](docs/validacao-integrada-int-01.md#9-barreiras-antes-de-iniciar-a-api-e-o-flyway)).
- **Confiança TLS (JVM):** a validação do JWKS exige que a JVM confie na CA do issuer. Monte um truststore somente leitura e informe-o nos argumentos do comando, por exemplo `-Djavax.net.ssl.trustStore=/run/tls/truststore.p12 -Djavax.net.ssl.trustStoreType=PKCS12 -Djavax.net.ssl.trustStorePassword=<senha do truststore> -jar /app/app.jar`. A validação de TLS nunca deve ser desabilitada.

### Imagem do frontend

- Build multi-stage com quatro estágios sobre a mesma base: `deps` (dependências completas por `npm ci`), `prod-deps` (dependências de produção por `npm ci --omit=dev`), `build` (`npm run build`) e `runtime`, usando o lockfile existente e preservando as dependências opcionais nativas (por exemplo, a otimização de imagens). Preserva `next start`; não usa `output: "standalone"` nem exportação estática.
- Runtime: usuário `node` (UID/GID 1000), diretório `/app`, `NODE_ENV=production`, `NEXT_TELEMETRY_DISABLED=1`, porta interna `3000`, um único processo Node (`node_modules/.bin/next start --hostname 0.0.0.0 --port 3000`, formato exec; sem PM2, cluster ou réplicas). Contém apenas `.next` (sem cache de build), `public`, `package.json`, `next.config.ts` e as dependências de produção. Escrita necessária em `/tmp` e `/app/.next/cache` (cache de otimização de imagens): a imagem funciona com `--read-only --tmpfs /tmp --tmpfs /app/.next/cache:uid=1000,gid=1000`.
- Variáveis lidas em runtime, somente no servidor (nenhuma é incorporada ao build nem usa `NEXT_PUBLIC_`): `BACKEND_API_ORIGIN`, `BFF_PUBLIC_ORIGIN`, `BFF_OIDC_ISSUER`, `BFF_OIDC_CLIENT_ID`, `BFF_OIDC_CLIENT_SECRET`, `BFF_OIDC_MINIMUM_ACR`, `BFF_TRANSCRICAO_ENABLED` (padrão desabilitado), `BFF_TRANSCRICAO_ALLOWED_ORIGINS`, `BFF_LOCALIZACAO_ALLOWED_ORIGINS`, `BFF_CIDADAO_REMOTE_ENABLED` (padrão desabilitado), `BFF_CIDADAO_REMOTE_ORIGIN`, `BFF_CIDADAO_PROXY_PROOF` e `NODE_EXTRA_CA_CERTS` (CA do issuer, arquivo montado somente leitura). A origem pública e o issuer exigem HTTPS; a origem pública usa um hostname dedicado.
- **Processo único e sessões em memória:** as sessões profissionais, a autoridade da geração vigente de cada perfil e as transações de login vivem na memória do processo Node. Reiniciar ou recriar o contêiner descarta todas elas e exige nova autenticação (senha e TOTP). Não execute mais de uma instância.

### Segredos

Nenhuma credencial é incorporada ao contexto, às imagens ou aos bundles, nem declarada como `ARG`/`ENV` nos Dockerfiles; ela é fornecida somente em runtime (variáveis do contêiner, arquivos montados ou, na DEPLOY-02, o mecanismo da composição). Não registre segredos em logs nem em evidências.

### Verificações de funcionamento

Distinga: (1) processo em execução, (2) servidor HTTP disponível, (3) banco disponível, (4) Flyway concluído, (5) Keycloak disponível e (6) autenticação funcional. Uma resposta `401` da API a uma consulta anônima prova somente que o servidor HTTP e a segurança responderam, **não** prova prontidão completa. Verificações usadas na validação: `GET /` e `/manifest.webmanifest` no frontend; `GET /api/v1/ocorrencias` anônimo na API (`401` esperado); consulta SQL ao banco descartável e `flyway_schema_history` com as versões 1 a 3; e um login profissional completo (senha e TOTP) seguido de listagem, detalhe e avaliação.

### Limitações da DEPLOY-01 e próximas etapas

- Sem TLS de produção, Actuator, CI/CD e exposição externa (a composição, o proxy reverso e o provisionador do Keycloak vieram na DEPLOY-02; a proteção pré-login e o acesso remoto pertencem à DEPLOY-03, e a validação multiplataforma, à DEPLOY-04). Plataforma validada: `linux/amd64`.
- Pendências para qualquer exposição pública: proteção pré-login contra acionamento *cross-site*, controle proporcional de admissão, revisão de segurança das bases e dos demais componentes, TLS confiável, validação dos navegadores suportados e proteção das superfícies administrativas.
- O empacotamento sem testes (`-Dmaven.test.skip=true`) só constrói o artefato; os testes continuam sendo executados como descrito em [Testes e build](#testes-e-build).
- A reprodutibilidade foi avaliada apenas para o JAR da API e para o `BUILD_ID` do Next.js. O JAR teve o mesmo SHA-256 em dois builds da DEPLOY-01 e na reconstrução da correção DEPLOY-01-R1. O `BUILD_ID` é determinístico para a mesma `BUILD_REVISION`, mas a saída do Next.js é **apenas parcialmente reprodutível**: em dois builds locais com a mesma revisão, arquivos como `prerender-manifest.json`, `server/preview-props.json`, `server/server-reference-manifest.*` e os rastros `trace` e `trace-build` divergiram, e o segundo build Docker do frontend não foi concluído por falha de DNS. As imagens não são afirmadas como idênticas byte a byte.

## Stack integrada de demonstração (DEPLOY-02)

A DEPLOY-02 entrega uma composição **local, persistente e integrada** com seis serviços permanentes (`proxy` Caddy, `web` Next.js/BFF, `api` Spring Boot, `app-postgres`, `keycloak` e `identity-postgres`), HTTPS local, Keycloak 26.8.1 em modo `start`, bancos independentes em volumes nomeados, segredos fora do repositório e das imagens, backup lógico e restauração. Arquivos: [`infra/compose.demo.yaml`](infra/compose.demo.yaml), [`infra/demo/`](infra/demo/) (Caddyfile, `.env.example`, guard dos clusters PostgreSQL, launcher do Keycloak e provisionador de identidade) e o guia completo [`docs/implantacao-demo.md`](docs/implantacao-demo.md).

> **Não é uma composição de produção** nem foi homologada para uso clínico ou operacional. Usa dados e identidades **sintéticas**, publica somente `127.0.0.1:8443` e **não deve ser exposta**. A exposição pública, a proteção pré-login e o acesso remoto pertencem a etapas posteriores.

**Pré-requisitos.** Docker e Docker Compose v2 (`linux/amd64`), `bash`, `openssl`, `jq` e `flock` (util-linux) no host; **sem** Java, Maven ou Node.js. Imagens já preparadas localmente (a stack nunca baixa nem constrói), conforme o conjunto escolhido: `anterior` (`pre-hospitalar/api:deploy01-r1`, `pre-hospitalar/web:deploy01`, `postgres:17.11`, `quay.io/keycloak/keycloak:26.8.1` e `caddy:2.11.9-alpine`), `nova` (dupla `deploy03.3-b-4d3b0c5` com os mesmos auxiliares) ou `definitiva` (dupla `deploy03.3-b-4d3b0c5`, `postgres:17.12-trixie`, `quay.io/keycloak/keycloak:26.8.2-3` e o mesmo Caddy), com as imagens oficiais fixadas por digest. O daemon precisa usar o armazenamento de imagens **containerd** (metadados `Descriptor`) com API Docker 1.49 ou superior em `linux/amd64`; sem isso a verificação das imagens recusa. A preparação inicial (estado externo, certificados descartáveis, segredos, inicialização e registro da identidade física dos clusters, barreira JDBC, bootstrap e importação do realm, provisionamento e ativação do TOTP) é feita **uma vez por projeto**, conforme o guia.

**Comando cotidiano** (um único comando, após a preparação inicial), a partir da raiz do repositório:

```bash
export DEMO_RUNTIME_DIR="$HOME/.local/state/pre-hospitalar/demo"   # diretório de estado desta stack, fora do repositório
PROJETO=pre-hospitalar-demo
subir_stack -d --wait --no-build --pull never   # função do guia (blocos "bash funcoes"): confere o diretório da prova e as portas e executa o "docker compose … up"
```

`subir_stack` é o `docker compose --env-file "$DEMO_RUNTIME_DIR/.env" -p pre-hospitalar-demo -f infra/compose.demo.yaml up …` precedido de uma checagem somente leitura: o `proxy` e o `web` montam `<DEMO_STATE_DIR>/secrets/ingresso-cidadao` (`create_host_path: false`, pode estar vazio), e um `up` sem esse diretório recria o `proxy`, falha e derruba o HTTPS local. Estados anteriores à DEPLOY-03.3-A devem criá-lo antes (`install -d -m 0750 "$DEMO_RUNTIME_DIR/secrets/ingresso-cidadao"`; guia, seções 14 e 25.4).

Portal: `https://portal.prehospitalar.test:8443/` (os nomes `*.prehospitalar.test` são resolvidos localmente; veja o guia para um navegador descartável com a CA da demonstração). Use sempre o **mesmo** projeto, arquivo e `.env`; outro nome de projeto seleciona outros volumes, vazios. Não use `down -v` como rotina. Reiniciar o `web` perde as sessões profissionais em memória; o registro público continua independente da identidade.

**Cadeia de suprimentos.** Dois advisories atuais (`cross-spawn@7.0.6` e `minimatch@10.2.6`) afetam apenas a cadeia de desenvolvimento do ESLint e foram avaliados como não aplicáveis ao build e ao runtime das imagens, avaliação limitada à plataforma Linux, aos caminhos inspecionados e ao instantâneo arquivado (não é uma afirmação de ausência de vulnerabilidades); nenhuma dependência foi alterada, a automação de builds e a publicação de imagens estão **bloqueadas**. Condições para novos builds e a decisão completa estão no guia.

### Imagens definitivas e validação integrada descartável (DEPLOY-03.3-B1)

Construídas localmente a partir da revisão `4d3b0c55c4ad2e522fad4549ff793366d3d07eeb` (cópia descartável de `git archive`, plataforma `linux/amd64`, `--no-cache`, **não publicadas**), sem sobrescrever as imagens anteriores:

| Serviço | Referência | ID completo |
|---|---|---|
| `api` | `pre-hospitalar/api:deploy03.3-b-4d3b0c5` | `sha256:28b20bf7ed8157d019dfbc97e95771ede2aa93de649f780b06c0b85da937ff69` |
| `web` | `pre-hospitalar/web:deploy03.3-b-4d3b0c5` | `sha256:ebfbc8912db7e5f691b45755f5aedf323353afaade98f3f2184067b4717e42be` |

As tags e os IDs `deploy01-r1`/`deploy01` (e `api:deploy01`) permanecem intactos. A lista positiva do `infra/demo/Caddyfile` foi completada com os 12 recursos estáticos literais do portal cidadão, associados ao ID da imagem web (sem `/_next/*` genérico); outro *build* gera outros nomes e exige novo inventário. A validação ocorreu em laboratório descartável (PostgreSQL próprio, portas `127.0.0.1:28443`/`28081`, CA e segredos sintéticos, modo remoto sintético, Keycloak parado): portal completo em navegador de perfil limpo, registro idempotente (`201`, reenvio com o mesmo comprovante, `409` divergente) e isolamento das rotas profissionais. Os resultados valem para os casos exercitados: 118 verificações, 22 respostas examinadas (nenhuma `103` nem *trailer* do Next.js real, o que **não** comprova bloqueio universal pelo Caddy) e *logs* de `proxy`, `web`, `api` e PostgreSQL examinados com canários (controle positivo só no Caddy).

`verificar_imagens` exige, em cada modo (`anterior`, `nova` ou `definitiva`), as referências literais da dupla (alias, ID ou outra referência que resolva para o mesmo ID é recusado), confirma os auxiliares do modo (PostgreSQL 17.11 e Keycloak 26.8.1 nos modos históricos; PostgreSQL 17.12 e Keycloak 26.8.2-3 no `definitiva`; Caddy 2.11.9 em todos) por digest do índice e do manifesto `linux/amd64`, recusa misturas entre os conjuntos e confere o **modelo efetivo** do Docker Compose (imagens dos seis serviços e plataforma `linux/amd64`; variáveis exportadas no shell vencem o `.env` e são recusadas; `DOCKER_DEFAULT_PLATFORM` é obtida pela interpolação nativa do próprio Compose, como valor JSON delimitado e sem ler o ambiente integral, de modo que um valor incompatível no shell **ou** no `.env` é recusado e uma linha parecida dentro do valor de outra variável não é confundida com ela). A aprovação é um marcador com o modo, **invalidado** a cada nova verificação, antes mesmo da conferência da sessão (uma sessão recusada não preserva a aprovação anterior), somente quando o diretório de estado é identificável com segurança (`DEMO_RUNTIME_DIR` igual ao caminho físico, sem links simbólicos no diretório, em ancestrais ou internos; caso contrário recusa sem remover nada, e uma remoção que falhe interrompe a operação), e `subir_stack` (e as demais operações que iniciam ou recriam serviços, inclusive a recuperação administrativa e a redefinição da senha operacional, pelo ponto de entrada `recuperar_autoridade_admin`) **refaz a verificação completa** antes de agir; `demo start`/`restart` e `up`/`run` diretos **não** são procedimentos do guia. Exige o armazenamento de imagens containerd (metadados `Descriptor`) e API Docker 1.49 ou superior; sem eles, recusa. A recriação focal de `api`, `web` e `proxy` da atualização futura usa `atualizar_aplicacao` (`--force-recreate --no-deps`, com backup pareado, identidade dos clusters e dependências saudáveis como pré-condições; o aceite inclui a imagem efetivamente executada pelo `proxy`); **não** foi executada.

**Decisões consolidadas de segurança** (configuração auditada, IA desabilitada; não significam ausência de vulnerabilidades): MANTER Tomcat 11.0.24, Jackson, Guava, `cross-spawn` e `minimatch` do *lockfile*, `cross-spawn` vendorizado do Next.js, bases Temurin, Node.js e Alpine do Caddy, e Caddy 2.11.9; **ATUALIZAR** PostgreSQL 17.11 → 17.12 e Keycloak 26.8.1 → 26.8.2-3 na implantação definitiva (adoção concluída na DEPLOY-03.3-B2.1, abaixo). A recuperação escolhe as imagens conforme o estado do backup (antes ou depois da `V4` e da atualização do Keycloak), sem presumir compatibilidade de *downgrade*: o backup passa a levar um registro vinculado e protegido por manifesto próprio (imagens dos contêineres com referência, ID do índice e **manifesto `linux/amd64` efetivamente executado**, versão efetiva do Keycloak e histórico Flyway) e só gera os dumps depois de confirmar a **inatividade** de `api` e `keycloak`, inclusive execuções avulsas; a compatibilidade do modo é **comprovada** antes de criar o estado de destino, de novo antes do primeiro `pg_restore` e antes de parar a origem; a restauração registra a identidade do backup efetivamente restaurado (hashes dos manifestos do par), e a troca recusa, antes de parar a origem, outro backup mesmo com metadados resumidos iguais. Backups sem esse registro não são declarados perdidos: com a origem disponível, faz-se um novo backup; sem ela, o backup é preservado e a recuperação fica suspensa. Os fluxos de recuperação e troca foram validados **somente por simulação**.

**A stack persistente não foi alterada; a origem do ambiente persistente não foi localizada** (existência e localização atuais não determinadas). A atualização persistente (Bloco 2, que deve recriar também a `api`, responsável pela migration `V4`), a implantação definitiva e a exposição pública **não estão autorizadas**. Há advisories atuais de dependências do backend (Tomcat, Jackson, Guava) e de componentes das imagens-base e do Caddy registrados, com a análise de aplicabilidade e as limitações, no guia (seções 2.1.1 e 25.14); manter as versões não comprova ausência de vulnerabilidades, e a análise depende da configuração auditada (IA desabilitada, sem autenticadores do Tomcat).

### Adoção do PostgreSQL 17.12 e do Keycloak 26.8.2-3 (DEPLOY-03.3-B2.1)

As duas imagens corretivas foram obtidas somente por digest (`linux/amd64`), com ID local, digest do índice, `RepoDigests` e manifesto conferidos, e validadas por sondas efêmeras sem rede, sem volumes e sem credenciais (versões das ferramentas do PostgreSQL, `gosu`, `pg_controldata`, *entrypoints* usados pelo guard; `kc.sh` e Java do Keycloak, sintaxe de `bootstrap-admin` e `import`). O guia ganhou o modo **`definitiva`** (dupla `deploy03.3-b-4d3b0c5`, PostgreSQL 17.12, Keycloak 26.8.2-3 e Caddy 2.11.9), com as mesmas guardas dos modos históricos, que foram preservados; `preparar_estado` passa a gravar as cinco referências de imagem e o `BUILD_REVISION` do modo, e o `.env.example` traz o conjunto definitivo. Backups do conjunto definitivo são recusados nos modos históricos e, enquanto a versão de schema gravada pelo Keycloak 26.8.2-3 em `migration_model` não for observada na implantação, também no próprio modo `definitiva`. Nenhum ambiente persistente foi criado: o provisionamento definitivo novo (projeto `pre-hospitalar-demo-definitivo`, estado `~/.local/state/pre-hospitalar/demo-definitiva`, portas `127.0.0.1:8443`/`8081`, ingresso remoto e IA desabilitados) pertence à etapa seguinte e depende de autorização. Detalhes, limitações e evidências no guia, seção 25.15.

## Testes e build

Com o JDK 25 e o Docker disponíveis, execute a partir da raiz do repositório:

```bash
JAVA_HOME=/usr/lib/jvm/java-25-openjdk \
./backend/mvnw -f backend/pom.xml clean verify
```

O caminho de `JAVA_HOME` acima é um exemplo e varia conforme o sistema; se a variável já aponta para o JDK 25, o prefixo é dispensável. O Docker é pré-requisito, porque os testes de integração usam Testcontainers. Não é necessário iniciar o Compose nem fornecer as credenciais do banco de desenvolvimento. A primeira execução pode baixar as imagens do PostgreSQL de teste, **mas não as de identidade**: os testes com Keycloak real (veja abaixo) exigem que `postgres:17.11` e `quay.io/keycloak/keycloak:26.8.1` já existam no daemon utilizado e falham com mensagem explícita se estiverem ausentes.

**Seleção do daemon Docker (ambiente local usado).** O ambiente local possui Docker Desktop e um daemon Docker nativo, e as imagens necessárias estavam no Docker Desktop. A execução completa dos testes de integração usou:

```bash
DOCKER_HOST="unix://${HOME}/.docker/desktop/docker.sock" \
    ./backend/mvnw -f backend/pom.xml clean verify
```

`DOCKER_HOST` apenas seleciona o daemon utilizado pelo Testcontainers. O caminho do socket do Docker Desktop é específico desse ambiente e **não** é requisito do projeto: basta um daemon acessível com as imagens necessárias. Nenhuma alteração global de Docker ou de Testcontainers foi necessária, e os recursos de identidade criados pelos testes são descartáveis.

Resultado mais recente, das etapas A4.1 e A4.2 (consultas protegidas): `./backend/mvnw clean verify` terminou com `BUILD SUCCESS`, **1.638 testes, 0 falhas, 0 erros e 0 ignorados**. Os relatórios Surefire presentes em `backend/target` somam 63 suítes e os mesmos 1.638 testes, sem falhas, erros ou ignorados. Esse total é validação acadêmica, não homologação institucional.

Resultados **informados** nos marcos das etapas anteriores, **não reexecutados** na atualização desta documentação (nenhum Maven, Docker ou teste foi executado para escrevê-la): 1.394 testes ao final da Etapa 5B, 1.445 ao final da Etapa 5C, 1.454 ao final da correção 5C-R1 (commit `746a099`, `BUILD SUCCESS`), 1.461 ao final da Etapa 5D-A1 (commit `284c3c5`) e 1.471 ao final da Etapa 5D-A2 (commit `b7514b0`). Detalhes em [`docs/seguranca/oidc-api.md`](docs/seguranca/oidc-api.md).

Verificação posterior (auditoria AF-01, sobre o commit `b7514b0`): os relatórios Surefire existentes no diretório `target` somam **59 suítes e 1.471 testes, com 0 falhas, 0 erros e 0 ignorados**. Esses relatórios comprovam apenas a execução dos testes; o `clean verify` completo foi reportado como `BUILD SUCCESS` em execução anterior e **não foi reexecutado** na auditoria, e os relatórios, isoladamente, não comprovam as demais fases do Maven.

### Tipos de teste

**Testes unitários puros**, sem contexto Spring e sem banco de dados:

- Domínio: `Ocorrencia`, `OcorrenciaId` e `Localizacao`, incluindo a rejeição de `U+0000` na descrição e no endereço.
- Aplicação: `RegistrarOcorrenciaService`, com dependências simuladas, incluindo a propagação da rejeição de `U+0000` sem chamada ao repositório.
- Mapper JPA: `OcorrenciaJpaMapper`, testado isoladamente.
- Relato estruturado: `InformacaoRelatadaTest`, `RelatoEstruturadoTest`, `RelatoEstruturadoResultTest` e `RelatoEstruturadoJsonMapperTest`. Cobrem os estados e suas combinações, a normalização, os limites, a precisão de microssegundos, o contrato JSON V1 (serialização, desserialização e _round trip_) e a ausência do conteúdo rejeitado nas mensagens de erro. Não usam Spring, Docker nem banco.

**Testes de slice MVC**, com contexto Spring limitado à camada web, sem servidor HTTP real e sem persistência PostgreSQL real:

- Adapter HTTP (`OcorrenciaControllerTest`): `@WebMvcTest` com MockMvc e caso de uso simulado, sem JPA nem PostgreSQL. Cobre o sucesso, a leitura estrita, a tradução dos erros (`400`, `422`, `500`, `406`, `415`), a negação de métodos não permitidos (`401`), a ausência de vazamento de dados e a preservação do mapper global. A cadeia de segurança real está ativa; somente o `JwtDecoder` é simulado.
- Política de segurança HTTP (`SegurancaHttpPoliticaTest`): `@WebMvcTest` com as cadeias reais e `JwtDecoder` simulado. **Não é validação criptográfica**: verifica apenas a política HTTP (`401`, `403`, rota pública, ausência de sessão, formulário, Basic, metadados OAuth e CORS).
- RBAC HTTP (`SegurancaRbacHttpTest`): `@WebMvcTest` com as cadeias reais e `JwtDecoder` simulado, mais um endpoint **exclusivo de teste** (`POST /__test__/acesso-profissional`, `204`, sem dados nem banco), definido em `src/test` com cadeia própria que aplica `acessoConsultaOcorrencias`. Ele valida a integração autenticação → authorities → política e não existe em produção. A autorização dos `GET` reais de ocorrências é coberta pelos testes das consultas protegidas, listados abaixo.
- Consultas protegidas (A4.1): `OcorrenciaConsultaControllerTest` (`@WebMvcTest` do contrato dos dois `GET`) e `SegurancaConsultaOcorrenciasHttpTest` (`@WebMvcTest` com o `NimbusJwtDecoder` de produção, JWTs RS256 sintéticos e JWKS controlado). Veja o [contrato HTTP](docs/contratos/consulta-ocorrencias-http.md).
- Validadores de claims e conversor de papéis: testes unitários por validador, composição com relógio fixo e verificação de que o `JwtDecoder` usa a composição.
- Validação criptográfica (`SegurancaJwtCriptograficoHttpTest`, `SegurancaJwksRotacaoHttpTest` e `SegurancaJwksIndisponibilidadeHttpTest`): `@WebMvcTest` com as cadeias reais, o `NimbusJwtDecoder` de produção (sem simulação), os validadores e o conversor reais, JWTs `RS256` assinados com chaves RSA sintéticas geradas em memória e um servidor JWKS local controlado (`com.sun.net.httpserver.HttpServer` em `127.0.0.1`, porta dinâmica, somente chaves públicas, sem Keycloak). Cobrem seleção de chave por `kid`, assinatura adulterada, payload alterado, chave não confiável, `HS256`, `none`, algoritmos RSA não permitidos, claims incompatíveis, `403` por falta de papel, headers de identidade falsificados, rotação de chaves, comportamento do cache, falhas do JWKS e timeouts. Cada teste de rotação e de indisponibilidade usa um contexto novo, porque o cache de chaves vive dentro do decoder.

**Testes com Keycloak real descartável** (Testcontainers; veja [Integração com tokens reais do Keycloak](#integração-com-tokens-reais-do-keycloak)):

- Infraestrutura de identidade (`KeycloakRealmImportacaoRealTest`, Etapa 5A, 17 testes): Keycloak 26.8.1 e PostgreSQL 17.11 em containers descartáveis, importação do realm versionado, consulta somente leitura da configuração resultante, Discovery, JWKS e remoção dos recursos ao final.
- Tokens reais e API (`SegurancaTokensReaisKeycloakHttpTest`, Etapa 5B, 20 testes): Authorization Code com PKCE `S256`, usuários sintéticos, validação do access token pelo `NimbusJwtDecoder` e pelos validadores de produção, e `204`/`403`/`401` no endpoint exclusivo de teste, com MockMvc.
- MFA e TOTP (`SegurancaMfaTotpKeycloakHttpTest`, `TotpDeTeste` e as verificações do realm em `KeycloakRealmImportacaoRealTest`, Etapa 5C): fluxo `browser-mfa`, `acr=2` após senha e TOTP, rejeição dos cenários de TOTP inválido, ausente, expirado ou reutilizado, sessões SSO e `acr_values`, com códigos TOTP sintéticos gerados apenas nos testes.
- Piso operacional de `OIDC_MINIMUM_ACR` (`SegurancaJwtConfigurationTest`, correção 5C-R1): falha de inicialização para valores abaixo de `2`.
- Provisionamento profissional (`SegurancaProvisionamentoProfissionalKeycloakHttpTest`, Etapa 5D-A1, 7 testes): conta sintética com `acr=2` sem papel profissional (`403`), concessão administrativa **simulada** de `CENTRAL` e novo token com o papel (`204`), no endpoint exclusivo de teste.
- Ativação inicial de conta (`SegurancaAtivacaoInicialKeycloakHttpTest`, Etapa 5D-A2, 9 testes): senha temporária, ações obrigatórias do Keycloak, configuração inicial de TOTP e `acr=2` sem papel profissional (`403`), pelos formulários reais do Keycloak.
- Consultas protegidas com tokens reais (`ConsultaOcorrenciasKeycloakRealIntegrationTest`, A4.2, 16 casos): servidor real em porta aleatória, PostgreSQL descartável e tokens obtidos por Authorization Code com PKCE, senha e TOTP sintético. Cobre `CENTRAL` e `REGULADOR` com `acr=2` nos dois `GET` (`200`), conta com MFA sem papel (`403`), token real com `acr=1` (`401`), token ausente e com assinatura adulterada (`401`), bloqueio dos demais métodos e rotas e preservação do `POST` público.

**Testes de integração com Spring e PostgreSQL descartável**, com contexto completo da aplicação (`@SpringBootTest`) e banco real criado pelo Testcontainers:

- Conexão e validação do Flyway no contexto da aplicação.
- Schema: colunas, tipos, nulabilidade, constraints, aplicação da V1 e validação do mapeamento pelo Hibernate. Também caracteriza a recusa de `U+0000` diretamente pelo PostgreSQL, separadamente para `descricao` e `endereco_informado` (`SQLSTATE 22021`, rollback e ausência do registro em conexão independente).
- Adapter JPA: gravação, preservação dos campos, UUID duplicado, participação em transação externa e erros de persistência.
- Composição Spring: beans, proxy transacional com propagação `REQUIRED` e vínculo com o adapter real.
- Registro completo pelo caso de uso: commit, rollback, transação externa e erros de domínio, incluindo `U+0000` na descrição e no endereço. A falha tardia de persistência na transação própria do serviço deixou de ser exercitada (veja [Transações](#transações)).
- Consultas internas: adapter JPA de consulta (ordenação, desempate por `id`, paginação, projeção mínima e SQL enviado ao banco), composição Spring dos casos de uso de consulta e transações somente leitura efetivas no PostgreSQL. Veja o [contrato interno](docs/contratos/consulta-ocorrencias-interna.md).
- Consultas HTTP protegidas (`ConsultaOcorrenciasProtegidaIntegrationTest`, 16 casos): Tomcat real, JPA, PostgreSQL descartável e JWT RS256 sintético, cobrindo ordenação, paginação, localização parcial, `404`, `400`, `500` por linha inconsistente, bloqueio de métodos e registro público seguido de consulta.
- Segurança da inicialização: a estratégia do Flyway rejeita um banco que não seja o container descartável antes de qualquer migration.

**Testes HTTP reais** (`RegistrarOcorrenciaHttpIntegrationTest`), com `@SpringBootTest` em `RANDOM_PORT`, PostgreSQL 17 descartável via Testcontainers e cliente `java.net.http.HttpClient`:

- `201`, `422` e `400` pelo fluxo completo, e conferência da persistência em conexão JDBC independente. O banco e o servidor são comprovados antes de qualquer `POST`.
- Isolamento HTTP em loopback: o teste verifica que o endereço de escuta configurado é `127.0.0.1` (valor vindo do `application.yaml`) e que o servidor recusa conexões nos endereços IPv4 não loopback da máquina. Se a máquina não tiver endereço IPv4 não loopback, essa verificação é ignorada.

**Registro público independente do JWKS** (`RegistroPublicoIndependenteDoJwksIntegrationTest`), com `@SpringBootTest` em `RANDOM_PORT`, PostgreSQL 17 descartável e o servidor JWKS controlado: o `POST /api/v1/ocorrencias` persiste com qualquer `Bearer` (inválido, de chave não confiável, adulterado, expirado, `none` ou válido com papel profissional), com o JWKS respondendo erro, com JSON inválido, lento ou desligado, e sem registrar nenhuma requisição ao JWKS. No mesmo contexto, uma rota protegida devolve `503` genérico quando o JWKS está indisponível e uma rota não aprovada (por exemplo, `GET /api/v1/ocorrencias/{id}/pre-avaliacao`) devolve `403` mesmo com JWT criptograficamente válido e papel profissional, e o endpoint de teste não existe (`403`).

Os testes de integração escrevem no PostgreSQL descartável e removem apenas os registros que criaram, identificados por UUIDs gerados nos próprios testes, que usam dados sintéticos.

Esses testes **não** comprovam disponibilidade em produção, desempenho, escalabilidade, segurança de uma API pública, integrações externas nem conformidade com a LGPD.

O build gera o JAR executável em:

```text
backend/target/pre-hospitalar-api-0.0.1-SNAPSHOT.jar
```

### Testes do frontend

Executar dentro de `frontend/`, nesta ordem: `npm run test` (unitários e handlers, sem build), `npm run lint`, `npm run typecheck` e `npm run test:http`, que gera o build de produção e executa a suíte HTTP obrigatória contra um `next start` isolado. A suíte HTTP falha quando o build está ausente ou desatualizado e requer `openssl` no `PATH`. Detalhes, resultados da BFF-01.5 e o ensaio em navegador real na [seção 10 do contrato do BFF profissional](docs/contratos/bff-profissional-http.md#10-testes-e-ordem-de-execução).

## Segurança HTTP da API

A API usa Spring Security com OAuth2 Resource Server (JWT). Há três cadeias, avaliadas nesta ordem:

| Ordem | Correspondência | Política |
| --- | --- | --- |
| 0 | `/.well-known/**` (qualquer método) | `denyAll`, sem Resource Server: o filtro de metadados do Spring Security (`/.well-known/oauth-protected-resource`) não é exposto. Resposta `401`. |
| 1 | somente `POST /api/v1/ocorrencias` (caminho exato, sem barra final) | `permitAll`, **sem Resource Server**: o header `Authorization` nem é lido, e o registro não depende do Keycloak. |
| 2 | todo o resto | Resource Server JWT ativo. Somente `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}` recebem a política `acessoConsultaOcorrencias` (papel `CENTRAL` ou `REGULADOR`), e `POST /api/v1/ocorrencias/{id}/avaliacao` recebe `acessoAvaliacaoOcorrencias` (papel `REGULADOR`); o restante é `denyAll`. Sem credencial ou com token inválido: `401`; token válido, porém sem autorização: `403`. |

Em todas: sem sessão HTTP (stateless), sem formulário de login, HTTP Basic, logout local, cache de requisição ou CSRF; token aceito **somente** no header `Authorization: Bearer` (nunca por query string, formulário ou cookie); `Cache-Control: no-store`; CORS sem nenhuma origem autorizada (uma requisição de outra origem, inclusive o `POST` público, é recusada com `403`; chamadas sem `Origin`, como as de um BFF no servidor, não são afetadas); o `StrictHttpFirewall` rejeita `TRACE` com `400`.

**Header `WWW-Authenticate` por tipo de resposta** (cadeia 2, salvo indicação). O comportamento **não é uniforme**:

| Resposta | Tratada por | `WWW-Authenticate` | Evidência |
| --- | --- | --- | --- |
| `401` sem credencial | `BearerEntryPointSemDetalhes` (entry point customizado) | `Bearer` | Testado |
| `401` com token inválido | `BearerEntryPointSemDetalhes` | `Bearer error="invalid_token"`, sem `error_description`, `error_uri` nem `resource_metadata` | Testado. O código `invalid_request` também é tratado pelo entry point, mas não há teste dedicado |
| `401` em `/.well-known/**` (cadeia 0) | `HttpStatusEntryPoint` | Ausente | Testado (HTTP real) |
| `503` por indisponibilidade do JWKS | `BearerEntryPointSemDetalhes` | Ausente (sem corpo) | Testado |
| `403` com token válido e sem `CENTRAL`/`REGULADOR` | `BearerTokenAccessDeniedHandler`, padrão do Spring Security 7.1.1 registrado pelo Resource Server (a API não define `AccessDeniedHandler` próprio) | Segundo o código-fonte inspecionado: `Bearer error="insufficient_scope"` com `error_description` e `error_uri` fixos do Spring, sem dados do token | Status, `Cache-Control: no-store`, ausência de `Set-Cookie` e corpo vazio são testados. **Nenhum teste verifica o valor do header no `403`** |

No `POST` público de ocorrências (cadeia 1), o header também não é emitido (testado). Portanto, não se deve afirmar que todo `403` tenha `WWW-Authenticate` vazio, nem que o header nunca contenha descrição de erro. Nenhuma dessas respostas contém token, URL interna ou mensagem técnica.

O `JwtDecoder` aceita somente `RS256`, é criado sem consultar o JWKS e aplica estes validadores (todos devem passar; a falha devolve `401` sem revelar o motivo; a indisponibilidade do JWKS devolve `503`, veja [Validação criptográfica, cache e indisponibilidade do JWKS](#validação-criptográfica-cache-e-indisponibilidade-do-jwks)):

| Claim | Regra |
| --- | --- |
| `iss` | Igual ao issuer configurado |
| `aud` | Contém ao menos uma audiência configurada |
| `exp` | **Obrigatória** (`JwtTimestampValidator` com `setAllowEmptyExpiryClaim(false)`) e não expirada |
| `nbf` | Opcional; quando presente, não pode ser futura |
| `iat` | Obrigatória, do tipo instante, não posterior ao instante atual e anterior a `exp` |
| `sub` | Obrigatória, texto não vazio |
| `azp` | Obrigatória e igual a `OIDC_AUTHORIZED_PARTY` |
| `typ` | Cabeçalho JOSE `typ` = `JWT` **e** claim de payload `typ` = `Bearer` (verificados separadamente; o ID token tem payload `typ` = `ID` e é recusado) |
| `acr` | Obrigatória, nível numérico em texto `>=` `OIDC_MINIMUM_ACR`, que na configuração operacional deve ser `>= 2` (nomes de nível não numéricos são recusados) |

Tolerância temporal: 60 segundos por padrão (`OIDC_CLOCK_SKEW`), aplicada a `exp`, `nbf` e `iat`. Valores não têm padrão (exceto a tolerância) e são validados na inicialização (veja as variáveis `OIDC_*` em [Executar a API](#executar-a-api)).

### Validação criptográfica, cache e indisponibilidade do JWKS

Comportamento **verificado em testes** com o decoder de produção e um JWKS sintético (fontes do Spring Security 7.1.1 e do Nimbus JOSE 10.9.1 inspecionadas para o cache):

| Situação | Resultado |
| --- | --- |
| Assinatura inválida, payload alterado, chave não confiável (inclusive reutilizando o `kid` confiável), `kid` desconhecido, `HS256`, `none`, `RS384`/`RS512`/`PS256`, claims incompatíveis | `401` com `WWW-Authenticate: Bearer error="invalid_token"` |
| Token válido sem `CENTRAL`/`REGULADOR` | `403` |
| Falha técnica que impede validar a identidade (JWKS com erro HTTP, JSON inválido, conexão recusada, timeout) | `503`, `Cache-Control: no-store`, sem `WWW-Authenticate`, sem corpo e sem URL, token ou mensagem técnica |
| JWKS válido, porém sem a chave (`{"keys":[]}`) | `401` (não é falha técnica) |

Como a falha técnica é distinguida: o `JwtDecoder` lança `BadJwtException` para tokens inválidos (`401`) e uma `JwtException` comum quando não consegue obter ou interpretar o JWKS. O `JwtAuthenticationProvider` converte esta última em `AuthenticationServiceException`, que o filtro do Spring Security **relança** (resultaria em erro `500`). `GerenciadorDeAutenticacaoJwt` traduz somente esse caso, `AuthenticationServiceException` cuja causa é `JwtException`, para `ProvedorDeIdentidadeIndisponivelException`, e o ponto de entrada responde `503`. Qualquer outra exceção (erro de programação, por exemplo) **não** é capturada. Nenhum token é aceito sem a assinatura validada.

**Cache de chaves (limites reais, não revogação):**

- O cache do Spring é desativado, mas o decoder habilita o cache interno do Nimbus (`JWKSourceBuilder`): TTL de **5 minutos**, sem `refreshAhead`, **sem** limitação de taxa e **sem** tolerância a indisponibilidade. O TTL não é configurável neste projeto e não é exercitado por teste (exigiria esperar 5 minutos ou um relógio injetável).
- Uma chave já em cache continua válida mesmo depois de removida do JWKS e mesmo com o JWKS indisponível, até a próxima atualização do cache. Remover a chave no Keycloak **não é revogação imediata** na API.
- Um `kid` **desconhecido** força uma nova consulta ao JWKS **a cada requisição** (verificado por contagem de requisições). Se a consulta for bem-sucedida, o cache é substituído e uma chave retirada deixa de valer; se falhar, a resposta é `503` e a chave que já estava em cache continua válida. Um `kid` conhecido com assinatura inválida **não** provoca nova consulta.
- Consequência: tokens com `kid` aleatório amplificam requisições ao JWKS (uma por requisição), sem limitação de taxa na API. Não há mitigação nesta etapa (veja *Limitações*).
- Falhas técnicas não são memorizadas: o JWKS é consultado de novo na requisição seguinte.

**Timeouts do JWKS.** Antes desta etapa, o decoder usava o padrão do Spring Security (**30 s** de conexão e **30 s** de leitura). Agora o cliente HTTP do JWKS usa `2s`/`3s` por padrão (`OIDC_JWK_SET_CONNECT_TIMEOUT`, `OIDC_JWK_SET_READ_TIMEOUT`), validados na inicialização (de `1ms` a `10s`, nunca infinitos). O timeout de leitura é verificado por teste de comportamento (servidor bloqueado, `503` dentro do limite); o de conexão é verificado apenas pela configuração aplicada à fábrica de requisições. O `POST` público nunca consulta o JWKS e portanto não é afetado por esses timeouts.

**Papéis (RBAC).** O conversor lê **exclusivamente** `resource_access["pre-hospitalar-api"].roles` e converte somente `CENTRAL` e `REGULADOR` para as authorities `ROLE_CENTRAL` e `ROLE_REGULADOR`. São ignorados: papéis de outros clients, `realm_access`, `roles`/`scope`/`groups` fora de `resource_access`, papéis administrativos, `EQUIPE`, `HOSPITAL`, valores desconhecidos e prefixos falsificados (`ROLE_CENTRAL` recebido como papel não é reconhecido). Uma estrutura inesperada (por exemplo, `resource_access` que não seja objeto ou `roles` com elemento que não seja texto) resulta em **nenhuma** authority, nunca em erro `500`. Não há hierarquia de papéis, e headers como `X-Role` e `X-User`, cookies e query strings **não** são fonte de autorização.

**Política `acessoConsultaOcorrencias`** (`PoliticasDeAcesso`): exige identidade autenticada **e** `ROLE_CENTRAL` ou `ROLE_REGULADOR`. Administradores do Keycloak não recebem permissão automática. A política é aplicada **somente** a `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}` (veja [Consultas HTTP protegidas](#consultas-http-protegidas)). **Política `acessoAvaliacaoOcorrencias`**: exige identidade autenticada **e** `ROLE_REGULADOR`, aplicada somente a `POST /api/v1/ocorrencias/{id}/avaliacao` (veja [`docs/contratos/avaliacao-ocorrencia-http.md`](docs/contratos/avaliacao-ocorrencia-http.md)). Nas demais rotas da cadeia 2 permanece `denyAll`, inclusive para `CENTRAL` e `REGULADOR`.

**Limitações desta etapa:**

- **Limite da validação de `acr` na API.** A API apenas compara `acr` a um nível mínimo numérico e **não verifica o TOTP**: quem exige o segundo fator é o fluxo `browser-mfa` do Keycloak (nível 2 = senha e TOTP, comprovado em testes na Etapa 5C). Por isso, desde a correção 5C-R1, a configuração operacional rejeita `OIDC_MINIMUM_ACR` abaixo de `2` na inicialização (`PisoDeAcrOperacionalValidator`). O construtor de `SegurancaJwtProperties` ainda admite `1` para políticas sintéticas de teste, que não representam a política operacional.
- **Perfil do access token do Keycloak:** `typ` JOSE `JWT` e `typ` de payload `Bearer` foram observados em um token real (Etapa 5B); `at+jwt` não é aceito.
- RBAC **não** é isolamento por instituição, central ou unidade.
- **Keycloak real somente em testes.** A assinatura, a seleção por `kid`, a rotação, o cache e as falhas do JWKS são verificados com chaves e um JWKS **sintéticos** (Etapa 4); tokens emitidos por um Keycloak real foram validados nas Etapas 5B, 5C e A4.2 (veja a seção seguinte). Os testes da política HTTP (`SegurancaHttpPoliticaTest`, `SegurancaRbacHttpTest`) continuam usando um `JwtDecoder` simulado.
- Cache do JWKS: TTL de 5 minutos, sem revogação imediata de chave retirada, sem limitação de taxa para `kid` desconhecido e sem tolerância a indisponibilidade após a expiração do cache (veja a seção anterior).
- O cliente HTTP do JWKS segue redirecionamentos e não limita o tamanho da resposta (comportamento padrão do cliente do Spring; o endpoint é configuração confiável).

### Integração com tokens reais do Keycloak

Etapas 5A, 5B e 5C (com a correção 5C-R1), 5D-A1, 5D-A2 e A4.2, **somente em testes**, com Keycloak 26.8.1 e PostgreSQL 17.11 de identidade descartáveis (Testcontainers). Detalhes, claims e limites em [`docs/seguranca/oidc-api.md`](docs/seguranca/oidc-api.md).

- **Etapa 5A (17 testes):** importação real do realm versionado `pre-hospitalar`; clients `pre-hospitalar-api` e `pre-hospitalar-bff`; roles `CENTRAL` e `REGULADOR`; nenhum usuário nem grupo no realm importado; autorregistro desabilitado; OIDC Discovery e JWKS (somente chaves públicas, uma chave de assinatura `RS256`); isolamento e remoção dos containers e da rede. A configuração do realm é consultada somente para leitura.
- **Etapa 5B (20 testes):** Authorization Code com PKCE `S256` e usuários sintéticos produzem access tokens reais, validados pelo `NimbusJwtDecoder` e pelos validadores de produção. Os papéis de `resource_access.pre-hospitalar-api.roles` são convertidos em authorities. No endpoint **exclusivo de teste**: token válido com `CENTRAL` → `204`; token válido sem papel autorizado → `403`; token ausente, adulterado ou malformado → `401`. O Keycloak rejeitou Direct Access Grants e Client Credentials no client BFF e autorizações sem PKCE `S256` válido. Naquela etapa, o login apenas com senha produziu `acr=1`, antes de o realm ter o fluxo `browser-mfa`.
- **Etapa 5C — MFA com TOTP:** o realm versionado define o fluxo Browser `browser-mfa` com os mecanismos nativos de LoA do Keycloak (nível 1 = senha; nível 2 = senha e TOTP) e o client `pre-hospitalar-bff` exige nível mínimo 2 (e continua desabilitado). O `acr` vem do escopo nativo `acr`, sem mapper fixo. Com Keycloak real descartável, o login com senha e TOTP emite `acr=2` (`204` no endpoint de teste para `CENTRAL`; `403` sem papel); o login apenas com senha em um client de teste sem exigência de nível emite `acr=1` e é rejeitado (`401`) pela política de nível 2. TOTP incorreto, ausente, expirado ou reutilizado, falhas repetidas, sessões SSO de nível 1 e `acr_values` inferior ao exigido não produzem token de nível 2 sem o segundo fator. Os códigos TOTP são sintéticos e existem somente nos testes.
- **Correção 5C-R1 — piso operacional de ACR:** `OIDC_MINIMUM_ACR` continua obrigatória e deve ser um inteiro `>= 2`; `1`, `0`, negativos, valores inválidos e ausência impedem a inicialização (`PisoDeAcrOperacionalValidator`, no *binding* das propriedades). Valores `2` e `3` foram aceitos nos testes.
- **Etapa 5D-A1 — provisionamento profissional (7 testes; 1.454 → 1.461):** testes automatizados com contas **sintéticas**. Uma conta autenticada com `acr=2` (senha e TOTP) permanece **sem** autorização profissional enquanto não houver papel: o token não traz `CENTRAL` nem `REGULADOR`, e o endpoint exclusivo de teste responde `403`. Contas novas não recebem papéis profissionais por default, grupos ou composites (o caminho administrativo padrão aplica apenas o papel default do realm). `CENTRAL` só aparece depois de uma **operação administrativa sintética** feita pelo próprio teste (`add-roles`): o token emitido **antes** da concessão continua sem permissão (`403`), e um **novo** token traz somente `CENTRAL` (`204`). Uma conta de controle sem concessão segue em `403`. Nesta etapa, as contas de teste foram criadas com senha definitiva e credencial TOTP importada; a ativação inicial pelos formulários do Keycloak é a Etapa 5D-A2.
- **Etapa 5D-A2 — ativação inicial (9 testes na suíte; 1.461 → 1.471 no total):** testes automatizados com conta **sintética** criada administrativamente com senha temporária e sem papéis, nem TOTP. Pelos formulários reais do Keycloak: senha temporária → troca obrigatória de senha → configuração inicial de TOTP → token com `acr=2`, sem papel profissional (`403`). **No client BFF de nível 2, a configuração de TOTP ocorre antes da troca de senha**, conforme a ordem de ações obrigatórias do realm; a sequência inversa (senha primeiro, TOTP depois) foi demonstrada **somente** com um client descartável de nível 1 (`acr=1` na primeira fase), que não representa a política operacional. A senha temporária deixa de valer depois da troca, ações obrigatórias pendentes não geram authorization code por contornos testados (`prompt=none`, `acr_values=1`, sessão reutilizada), e uma concessão posterior de `CENTRAL` só aparece no token emitido depois dela.

- **Etapa A4.2 — consultas protegidas com tokens reais (16 casos; total de 1.638 testes):** `ConsultaOcorrenciasKeycloakRealIntegrationTest`. Com Keycloak 26.8.1 descartável, tokens reais de `CENTRAL` e `REGULADOR` obtidos por Authorization Code com PKCE, senha e TOTP sintético (`acr=2`, `azp=pre-hospitalar-bff`, papel em `resource_access.pre-hospitalar-api.roles`) acessam `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}` (`200`). Conta com MFA sem papel recebe `403` sem corpo. Token real com papel `CENTRAL` e `acr=1` (client descartável sem exigência de nível) recebe `401` com `invalid_token`. Token ausente ou com assinatura adulterada recebe `401`. Os demais métodos e rotas seguem negados para os dois papéis, as consultas não alteram o banco e o `POST` público continua sem token, com a ocorrência criada consultável por token real. Detalhes em [`docs/seguranca/oidc-api.md`](docs/seguranca/oidc-api.md#etapa-a42--consultas-protegidas-com-tokens-reais-do-keycloak).

Estas etapas são **testes automatizados** com Keycloak descartável. **Não** representam um processo institucional real: não existe aprovação institucional automatizada, a concessão de papel é apenas simulada no teste, e o provisionamento operacional de contas profissionais **não** está concluído.

| Claim ou propriedade | Resultado observado |
| --- | --- |
| Algoritmo | `RS256` |
| Header `typ` | `JWT` |
| Payload `typ` | `Bearer` |
| Audience | `pre-hospitalar-api` |
| Authorized party | `pre-hospitalar-bff` |
| Tempo de vida do token | 300 segundos |
| ACR após senha e TOTP (client BFF) | `"2"` |
| ACR apenas com senha (client de teste sem exigência de nível) | `"1"` |
| Roles | `resource_access.pre-hospitalar-api.roles` |

Valores dinâmicos dos testes (porta, `sub`, usuários e segredos sintéticos) não são configuração permanente. A configuração temporária feita pelas Etapas 5B e 5C (client BFF habilitado, redirect URI de teste, segredo, client de teste sem exigência de nível, usuários e papel) existe **apenas** no Keycloak descartável: o client BFF permanece **desabilitado** no realm versionado.

**Contratos e limites preservados:**

- `POST /api/v1/ocorrencias` permanece **público**, e a indisponibilidade do JWKS não impede o registro.
- Somente `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}` (papel `CENTRAL` ou `REGULADOR`) e `POST /api/v1/ocorrencias/{id}/avaliacao` (papel `REGULADOR`) são autorizados por papel; as demais rotas protegidas permanecem bloqueadas (`denyAll`). O endpoint `POST /__test__/acesso-profissional` existe apenas em `src/test`.
- Não existe ambiente Keycloak de produção implantado. O BFF profissional existe apenas como protótipo validado com provedores OIDC sintéticos, sem login com o Keycloak real e com o client BFF desabilitado no realm. O BFF público de registro de ocorrências existe, mas não usa autenticação. Autenticação tecnicamente validada em testes **não** equivale a autorização operacional concluída.
- A aplicação ainda **não** possui fluxo profissional completo pronto para produção: o login e o BFF profissional são protótipos não homologados, não há frontend profissional, e as consultas não têm isolamento por instituição.

**Pendências de segurança do MFA** (detalhes em [`docs/seguranca/oidc-api.md`](docs/seguranca/oidc-api.md#pendências-de-segurança-da-etapa-5c)):

- **Provisionamento inicial de TOTP:** uma conta sem OTP autenticada apenas com senha pode cadastrar o segundo fator no primeiro acesso. A sequência técnica de ativação foi caracterizada em testes com Keycloak descartável (Etapa 5D-A2), mas o **processo institucional** de ativação das contas profissionais, que deve garantir que esse cadastro seja confiável, **não está definido nem validado**.
- **Recuperação e substituição segura de TOTP:** pendentes (por exemplo, perda do dispositivo); não definidas nem testadas.
- **Sem revogação imediata por usuário:** os JWTs emitidos permanecem válidos até `exp` (300 s no realm); não há revogação imediata por usuário nem lista de revogação na API.
- **Sem aprovação institucional automatizada:** a concessão de `CENTRAL`/`REGULADOR` é uma operação administrativa no Keycloak (simulada nos testes), sem fluxo de aprovação implementado.
- **Estado do protótipo:** o BFF versionado permanece **desabilitado**, as rotas não aprovadas continuam bloqueadas por `denyAll`, o `POST` público de ocorrências segue independente do JWKS, e o protótipo **não** está pronto para operação profissional real.
- **Validade do nível de autenticação:** `loa-max-age=36000` (10 horas) influencia a reutilização do nível na sessão SSO, não a duração do access token (300 s). O prazo deve ser avaliado conforme os requisitos de segurança.
- **Fluxo Browser:** `browser-mfa` não inclui `IdentityProviderRedirector` nem `Organization`; avaliar caso integrações futuras dependam deles.

## Limitações conhecidas

- Os endpoints de negócio são o `POST /api/v1/ocorrencias` público, os dois `GET` protegidos (`/api/v1/ocorrencias` e `/api/v1/ocorrencias/{id}`) e a avaliação manual `POST /api/v1/ocorrencias/{id}/avaliacao` (papel `REGULADOR`, sem BFF nem interface que a consuma); a transcrição de áudio `POST /api/v1/transcricoes` está implementada no backend Spring e no BFF Next.js, ambos desabilitados por padrão, e a PWA já oferece captura e revisão humana do texto (IA-01.5 e IA-01.6); a validação integrada com fornecedor simulado foi executada na IA-01.7 (relatório em [`docs/validacao-ia-01-7.md`](docs/validacao-ia-01-7.md)), enquanto a validação com a Groq real, em navegador real com microfone e em Safari/iPhone **continua pendente**; não há contrato OpenAPI. Não há outro endpoint de atualização nem de exclusão. As consultas exigem token válido, papel `CENTRAL` ou `REGULADOR` e `acr` mínimo 2, e se restringem ao contexto acadêmico com dados sintéticos.
- A idempotência do `POST /api/v1/ocorrencias` no backend é opcional e depende do cabeçalho `Idempotency-Key` (veja [Idempotência opcional](#idempotência-opcional-idempotency-key)); sem ele, repetir o `POST` cria outra ocorrência. A PWA passou a enviar uma chave por tentativa (DEPLOY-03.2-B), mas a tentativa existe somente em memória e se perde ao recarregar ou fechar a página; resultados incertos não provocam reenvio automático. O prazo do BFF não cancela a transação Java (veja [Registro idempotente no BFF e na PWA](#registro-idempotente-no-bff-e-na-pwa-deploy-032-b)). Cada tentativa individual de aquisição de lock no registro com chave é limitada a três segundos (`lock_timeout`), o que não limita a duração total da instrução nem da transação, nem a aquisição de conexão no pool (veja [Limite de espera por locks](#limite-de-espera-por-locks-no-registro-idempotente-deploy-032-c)).
- A PWA-02 está apenas parcialmente homologada e não há Service Worker nem suporte offline (veja [Status](#status) e [Validação integrada A1 e PWA-02](docs/validacao-integrada-a1-e-pwa-02.md)).
- O PostgreSQL persistente de desenvolvimento possui histórico Flyway sem a `V1` aplicada, conforme diagnóstico anterior; aplicá-la depende de etapa autorizada específica.
- A API não possui rate limiting nem HTTPS nativo; o HTTPS local da PWA é fornecido pelo Caddy. O CORS é restritivo: nenhuma origem está autorizada (veja [Segurança HTTP da API](#segurança-http-da-api)).
- O isolamento de rede depende de o endereço de escuta continuar em loopback: um override explícito de `SERVER_ADDRESS` ou `--server.address` para uma interface externa expõe a API (veja [Endereço de escuta HTTP](#endereço-de-escuta-http)).
- O Resource Server JWT, a validação de claims e a conversão de papéis `CENTRAL`/`REGULADOR` estão implementados, a política `acessoConsultaOcorrencias` é aplicada somente aos dois `GET` de ocorrências e a política `acessoAvaliacaoOcorrencias` somente à avaliação manual; nenhuma outra rota exige identidade ou papel de forma operacional. A validação criptográfica foi exercitada com chaves e JWKS sintéticos (Etapa 4) e a integração com tokens de um Keycloak real foi exercitada somente em testes (Etapas 5A, 5B, 5C e A4.2, veja [Integração com tokens reais do Keycloak](#integração-com-tokens-reais-do-keycloak)). O MFA com TOTP e `acr=2` foi validado apenas em testes e **não** está habilitado operacionalmente.
- Não há Row-Level Security (RLS) no PostgreSQL.
- Não há integrações externas (SAMU, Bombeiros, hospitais).
- A consulta individual e a listagem paginada são expostas por `GET` protegido (veja [Consultas HTTP protegidas](#consultas-http-protegidas)), sem filtros, busca ou auditoria de acesso, e sem homologação institucional. Somente a listagem tem consumidor: a interface profissional mínima `/profissional`, por meio do BFF.
- Não há isolamento por instituição: a listagem retorna ocorrências de todas as origens, e `CENTRAL` e `REGULADOR` têm o mesmo alcance sobre todas elas. O uso se restringe a dados sintéticos.
- A listagem paginada usa `OFFSET`; sob escritas concorrentes, conteúdo e total podem divergir, e não há paginação por cursor nem índice para a ordenação por `registrada_em`.
- A única atualização de ocorrência implementada é a avaliação manual (`POST /api/v1/ocorrencias/{id}/avaliacao`, exclusiva de `REGULADOR`); não há outra atualização nem exclusão.
- Os status implementados são `RECEBIDA` e `AVALIADA`; `AVALIADA` indica avaliação manual registrada, não classificação clínica, despacho nem encaminhamento.
- **Relato estruturado:** contrato interno V1, sem endpoint HTTP, sem persistência e sem caso de uso que o produza. Contém apenas `queixaPrincipal`, só aceita as origens `DESCRICAO_OCORRENCIA` (relato) e `ESTRUTURACAO_MANUAL` (informação) e não representa resposta negativa. Nenhum componente de IA, a transcrição de áudio (IA-01, independente deste contrato), classificação Manchester ou decisão clínica automatizada produz este relato. O JSON não autentica identidade ou proveniência nem autoriza acesso (veja [Relato estruturado](#relato-estruturado)).
- A propagação `REQUIRED` implica que, em uma transação externa, o caso de uso não controla o commit (veja [Transações](#transações)).
- **`U+0000`:** o domínio rejeita `U+0000` na descrição e no endereço informado (`FORMATO_INVALIDO`), mas o PostgreSQL continua não suportando esse caractere (`SQLSTATE 22021`). A análise e a correção se limitam a `U+0000`; outras entradas que o PostgreSQL possa não representar não foram investigadas.
- **Cobertura transacional:** o teste de falha tardia de persistência na transação própria do serviço deixou de existir, porque o domínio rejeita a entrada que a provocava (veja [Transações](#transações)). Nenhum outro teste cobre esse caso específico.

## Segurança e dados pessoais

A aplicação poderá processar telefone, localização e descrições de emergências, que podem conter dados pessoais sensíveis.

Proteções existentes:

- Validações de entrada no domínio e restrições de integridade no PostgreSQL, incluindo constraints `CHECK`. Essas verificações não são equivalentes: o domínio rejeita `U+0000` na descrição e no endereço antes da persistência, e o PostgreSQL também o recusa, por incompatibilidade da representação textual, e não por uma constraint `CHECK`.
- Banco de desenvolvimento publicado somente em `127.0.0.1`.
- Endpoint com leitura estrita de JSON, erros sem eco do conteúdo recebido, `Cache-Control: no-store` e sem registro do corpo da requisição em log.
- Credenciais fora do código: `infra/.env` é ignorado pelo Git, e `infra/.env.example` contém apenas nomes de variáveis e valores locais de exemplo, com `POSTGRES_PASSWORD` vazia.
- Testes de integração isolados em um banco descartável, com verificações de identidade antes do Flyway.

O que **não** existe: autorização por perfil nas demais rotas (somente os dois `GET` de consulta, para `CENTRAL` ou `REGULADOR`, e o `POST` de avaliação, exclusivo de `REGULADOR`, a possuem), isolamento por instituição, RLS, rate limiting, HTTPS e auditoria de acesso aos dados. O endpoint de registro é público (sem credencial) e deve ser usado apenas localmente, em loopback.

Sobre as consultas: `GET /api/v1/ocorrencias` e `GET /api/v1/ocorrencias/{id}` exigem token válido, `acr` mínimo 2 e papel `CENTRAL` ou `REGULADOR`, mas **não** há isolamento por instituição: os dois papéis consultam todas as ocorrências do ambiente. Nenhum dado de saúde real deve ser exposto por essa API. O Resource Server JWT, a validação de claims e o conversor de papéis estão implementados (veja [Segurança HTTP da API](#segurança-http-da-api)). A validação com um Keycloak real, incluindo o MFA com TOTP e as consultas protegidas (A4.2), existe somente em testes (veja [Integração com tokens reais do Keycloak](#integração-com-tokens-reais-do-keycloak)); o MFA não está habilitado operacionalmente, o BFF profissional com cookies seguros e a interface mínima `/profissional` existem apenas como protótipo não homologado com o Keycloak real, e o painel profissional **não existe**. O frontend público e o BFF público de registro de ocorrências existem, sem autenticação, e estão em desenvolvimento.

Esta versão não está pronta para processar informações reais de forma pública e não afirma conformidade integral com a LGPD. Use somente dados fictícios ou anonimizados, e não versione segredos nem dados de pacientes.
