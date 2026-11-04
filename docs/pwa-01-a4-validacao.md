# PWA-01-A4 — Validação da integração do registro de ocorrência

Este documento registra a validação da integração **formulário Next.js → BFF → API Spring Boot → PostgreSQL** para o registro de ocorrência pelo cidadão. Distingue o que foi **observado**, o que foi apenas **reportado** sem evidência bruta disponível e o que permanece **não validado**.

> **Escopo.** É um protótipo acadêmico. A validação HTTP e da persistência usou **somente dados sintéticos**, em ambiente local descartável. Não há integração operacional com SAMU, SUS, hospitais ou qualquer outra instituição, e este documento **não** declara o sistema pronto para produção.

## Sumário

1. [Objetivo](#1-objetivo)
2. [Ambiente](#2-ambiente)
3. [A4.1 — Baseline](#3-a41--baseline)
4. [A4.2 e A4.3 — Inicialização](#4-a42-e-a43--inicialização)
5. [A4.4.1 — Sucesso e validação HTTP](#5-a441--sucesso-e-validação-http)
6. [A4.4.2 — Falhas de comunicação](#6-a442--falhas-de-comunicação)
7. [Disponibilidade das evidências](#7-disponibilidade-das-evidências)
8. [Limitações](#8-limitações)
9. [Próximas melhorias](#9-próximas-melhorias)
10. [Reprodutibilidade](#10-reprodutibilidade)

## 1. Objetivo

Verificar, de ponta a ponta e em ambiente isolado, que:

- o BFF do Next.js encaminha o registro à API Spring Boot usando uma origem configurada **somente no servidor**;
- a API valida a entrada e persiste a ocorrência no PostgreSQL;
- falhas de comunicação entre o BFF e a API resultam em resposta de **registro incerto**, sem retry automático e sem duplicação de registros.

## 2. Ambiente

| Componente | Versão / configuração |
| --- | --- |
| Java | 25 |
| Spring Boot | 4.1.1 |
| Maven Wrapper | 3.10.0 |
| Next.js | 16.4.5 |
| React | 19.3.1 |
| PostgreSQL | 17.11 (imagem `postgres:17`, resolvida para 17.11 na execução) |
| Node.js / npm | 22.23.1 / 10.9.8 |
| Docker / Docker Compose | 29.9.3 / v5.3.1 |

Isolamento da execução A4.4.2 (a que possui evidências persistentes):

- **Loopback:** PostgreSQL, API (porta 8080) e Next.js (porta 3000) publicados apenas em `127.0.0.1`; a porta do PostgreSQL foi dinâmica.
- **Projeto Compose exclusivo**, com `infra/compose.yaml` e um arquivo de sobreposição temporário, sem reutilizar containers, redes ou volumes de outros projetos.
- **Banco em `tmpfs`:** nenhum volume persistente; os dados deixam de existir quando o container é removido. Limites de memória, CPU e processos aplicados, com `no-new-privileges`.
- **OIDC sintético:** variáveis locais fictícias (`OIDC_MINIMUM_ACR=2`); Keycloak **não** foi iniciado. O registro público de ocorrência não depende de token.
- **Credenciais:** a senha do banco é sintética, vive apenas em arquivo temporário fora do repositório e não consta nas evidências nem neste documento.

## 3. A4.1 — Baseline

Resultado **reportado** para a execução de baseline do frontend:

| Verificação | Resultado reportado |
| --- | --- |
| Testes do frontend | 282 aprovados |
| Typecheck | Passou |
| ESLint | Passou |
| Build Next.js | Passou |

Esses resultados pertencem à execução da A4.1. **Não foram reexecutados** nas etapas seguintes nem na A4.5, pois nenhum código foi alterado depois. Não há arquivo bruto desta execução entre as evidências persistentes atuais.

## 4. A4.2 e A4.3 — Inicialização

Registrado na criação do ambiente da execução A4.4.2:

- banco descartável iniciado e saudável (*healthy*), com zero ocorrências;
- migration Flyway **V1** (criação da tabela `ocorrencias`) aplicada com sucesso;
- Hibernate validando o schema na inicialização da API;
- API Spring Boot escutando apenas em loopback (8080);
- Next.js (build de produção) escutando apenas em loopback (3000);
- BFF configurado com `BACKEND_API_ORIGIN` apontando para a API, lido **no servidor**;
- `GET /` retornou 200 (formulário e opção de geolocalização presentes) e `GET /api/v1/ocorrencias` retornou 405, e nenhum POST foi executado nessa etapa.

Esses `GET` mostram apenas que as aplicações responderam. **Não são prova de persistência**; a persistência foi verificada por SQL (seções 5 e 6).

## 5. A4.4.1 — Sucesso e validação HTTP

Resultados **registrados no relatório da etapa** (ver a seção 7 sobre as evidências brutas):

| Caso | Resultado |
| --- | --- |
| Registro somente com endereço | HTTP 201 |
| Registro somente com coordenadas | HTTP 201 |
| Registro com endereço e coordenadas | HTTP 201 |
| Registro com coordenadas zero | HTTP 201 |
| Verificações HTTP negativas | 7 casos, sem inserção indevida |

- As quatro ocorrências válidas tiveram UUIDs e timestamps conferidos com o banco.
- Nenhuma das sete requisições inválidas gerou inserção.

**Importante:** a primeira execução desta etapa foi interrompida por reinicialização do computador e seus arquivos temporários (incluindo os resultados SQL) deixaram de existir. Os dados acima vêm do relatório produzido na época, **não** de arquivos hoje disponíveis. O banco daquela execução também foi descartado; as ocorrências da A4.4.1 não existem mais.

## 6. A4.4.2 — Falhas de comunicação

### Método

Um proxy local temporário foi inserido entre o BFF e a API, e um Next.js temporário foi apontado para ele (timeout do BFF: 10 000 ms). Cada cenário enviou **um único POST** com marcador exclusivo, e o banco foi consultado em transação *READ ONLY* antes e depois. As falhas foram **injetadas por esse intermediário local**; não são falhas reais de uma rede institucional.

### Resultados observados

| Cenário | Comportamento injetado | HTTP no BFF | `codigo` | `registroIncerto` | Encaminhada à API | Linhas persistidas |
| --- | --- | --- | --- | --- | --- | --- |
| F01 | Fecha a conexão sem encaminhar | 502 | `FALHA_DE_COMUNICACAO` | `true` | Não | 0 |
| F02 | Não responde e não encaminha | 504 | `TEMPO_ESGOTADO` | `true` | Não | 0 |
| F03 | Encaminha (API respondeu 201) e suprime a confirmação | 504 | `TEMPO_ESGOTADO` | `true` | Sim | 1 |
| F04 | Encaminha (API respondeu 201) e fecha a conexão | 502 | `FALHA_DE_COMUNICACAO` | `true` | Sim | 1 |

Interpretação:

- **F01 e F02:** a requisição nunca chegou à API. O resultado incerto era, de fato, uma não persistência.
- **F03 e F04:** a API persistiu a ocorrência (status `RECEBIDA`), mas o cliente **não recebeu** a confirmação. É o caso de registro real com confirmação perdida, em que a resposta de incerteza do BFF é necessária.
- A mensagem do BFF informa que a ocorrência pode ter sido registrada e orienta a verificar antes de tentar novamente.

### Verificações complementares

- **Um POST por cenário:** o proxy recebeu exatamente uma requisição por marcador.
- **Sem retry:** nenhum evento de repetição, bloqueio de repetição ou erro de upstream no registro do proxy.
- **Persistência por marcador:** uma linha para F03 e uma para F04; zero para F01 e F02.
- **Sem duplicação:** total final de 2 linhas e 2 identificadores distintos.
- **Consulta final (A4.5):** nova consulta *READ ONLY* confirmou, antes do encerramento, a migration V1 aplicada com sucesso, 2 ocorrências e os contadores por marcador acima, e nenhum POST foi repetido.

## 7. Disponibilidade das evidências

| Etapa | Situação das evidências brutas |
| --- | --- |
| A4.1 | Resultados reportados; **sem arquivo bruto** disponível |
| A4.2 e A4.3 | Registro do ambiente da execução A4.4.2 disponível |
| A4.4.1 | Resultados do relatório; **arquivos brutos perdidos** (reinício do computador); não verificáveis novamente |
| A4.4.2 | Disponíveis: relatório por cenário (F01–F04), eventos sanitizados do proxy, resumo e contagem de duplicidade |
| A4.5 | Auditoria final pré-encerramento, com consulta SQL e verificação de credenciais |

As evidências persistentes ficam em um diretório local de estado do usuário, fora do repositório e com permissões restritas. Não são versionadas.

## 8. Limitações

1. A interação React em **navegador real** não foi validada; os testes cobriram o BFF por HTTP e os testes de componentes existentes.
2. A **geolocalização física** não foi exercitada nesta integração; foram enviadas coordenadas sintéticas diretamente.
3. **Não há consulta pública** de status da ocorrência.
4. **Não há chave de idempotência** no contrato.
5. O **reenvio manual** após resultado incerto pode duplicar registros.
6. O protótipo **não realiza acionamento real do SAMU**.
7. **Não houve avaliação clínica ou operacional** do protocolo de triagem nesta etapa.
8. As falhas de comunicação foram injetadas localmente; não representam o comportamento de redes móveis ou institucionais.
9. Os resultados de A4.1 e A4.4.1 dependem de relatórios, sem arquivos brutos disponíveis (seção 7).

Nada neste documento comprova adequação à LGPD, a requisitos de segurança operacional ou a uso em produção.

## 9. Próximas melhorias

Trabalho futuro, **não implementado** nesta etapa:

- validação E2E em navegador real;
- estratégia de idempotência no backend;
- fluxo seguro de consulta ou reconciliação de registro incerto;
- testes de UX e acessibilidade em navegador;
- avaliação adicional de privacidade e segurança antes de qualquer uso operacional.

## 10. Reprodutibilidade

Princípios para repetir a validação:

- usar um **banco descartável**, sem volumes persistentes, em projeto Compose de nome exclusivo;
- usar imagens locais ou **versões controladas**;
- usar **variáveis exclusivamente sintéticas**, mantidas fora do repositório;
- manter a origem da API do BFF **somente no servidor** (`BACKEND_API_ORIGIN`);
- verificar a persistência por **SQL em transação somente leitura**, e não por respostas HTTP;
- usar **marcadores exclusivos** por cenário nos dados enviados;
- **não reenviar** requisições automaticamente e executar um POST por cenário;
- publicar portas apenas em loopback e escolher portas livres no momento da execução;
- encerrar **apenas** os recursos do projeto Compose criado, sem `prune` nem comandos globais.

Identificadores de processo e portas dinâmicas variam a cada execução e devem ser descobertos no momento do uso.
