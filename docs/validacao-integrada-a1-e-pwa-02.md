# Validação integrada A1 e homologação parcial da PWA-02

Este documento consolida as evidências da etapa **A1** (registro de ocorrência de ponta a ponta em banco descartável) e da **homologação parcial da PWA-02** (instalação e uso no iPhone). Complementa a [validação PWA-01-A4](pwa-01-a4-validacao.md), que trata das falhas de comunicação entre o BFF e a API.

> **Escopo.** É um protótipo acadêmico. Toda a validação usou **somente dados sintéticos**, em ambiente local. Não há integração operacional com SAMU, SUS, hospitais ou qualquer outra instituição, e este documento **não** declara o sistema pronto para produção.

## Sumário

1. [Natureza das evidências](#1-natureza-das-evidências)
2. [A1 — Registro de ocorrência de ponta a ponta](#2-a1--registro-de-ocorrência-de-ponta-a-ponta)
3. [PWA-02 — Homologação parcial no iPhone](#3-pwa-02--homologação-parcial-no-iphone)
4. [Pendências](#4-pendências)
5. [Riscos e limitações](#5-riscos-e-limitações)

## 1. Natureza das evidências

| Categoria | Descrição | Onde se aplica |
| --- | --- | --- |
| **Reportada pelo executor** | Resultado informado no relatório da etapa A1. **Não foi reexecutado** na atualização deste documento. | Seção 2 |
| **Manual, informada pelo usuário** | Observação feita pelo usuário no dispositivo ou no navegador. Não é teste automatizado e não há registro bruto versionado. | Seção 3 |
| **Verificada na atualização deste documento** | Conferência de arquivos do repositório. Nenhum Maven, Docker, Node ou teste foi executado para escrevê-lo. | Ausência de Service Worker e manifesto (seção 3) |

## 2. A1 — Registro de ocorrência de ponta a ponta

Resultados **reportados pelo executor** da A1, sobre a integração HTTP BFF Next.js → API Spring Boot → PostgreSQL, por requisições controladas, sem executar o formulário em navegador.

### Ambiente e versões

| Componente | Versão |
| --- | --- |
| Java | 25.0.4.1 |
| Spring Boot | 4.1.1 |
| Maven Wrapper | 3.10.0 |
| PostgreSQL | 17.11 |
| Next.js | 16.4.5 |
| React | 19.3.1 |

### Verificações de código

| Área | Verificação | Resultado reportado |
| --- | --- | --- |
| Backend | Testes executados | 1.383 aprovados, sem falhas, erros ou testes ignorados nas suítes executadas |
| Frontend | ESLint | Aprovado |
| Frontend | TypeScript | Aprovado |
| Frontend | Vitest | 313 testes aprovados |
| Frontend | Build de produção | Aprovada |

**Limite da validação do backend.** Cinco classes de teste relacionadas ao Keycloak real foram **excluídas** da execução, e o `clean verify` completo **não** foi executado. Portanto, os 1.383 testes **não representam a cobertura integral da suíte** e não são comparáveis ao total registrado no [README](../README.md#testes-e-build).

### Integração

1. O banco de homologação era **descartável**, em `tmpfs`.
2. O volume persistente original **não foi modificado**.
3. O Flyway aplicou a migration `V1` no banco isolado.
4. O Hibernate validou o esquema.
5. A comunicação BFF → API foi comprovada.
6. Entradas inválidas produziram respostas `400` e `422`.
7. Um único registro fictício retornou `HTTP 201`.
8. O UUID, o status `RECEBIDA` e o instante de registro foram validados.
9. Uma conexão independente ao banco confirmou **exatamente uma** ocorrência persistida.
10. API, Next.js e PostgreSQL usaram somente interfaces de loopback.

Credenciais, caminhos sensíveis e dados pessoais não constam nestas evidências nem neste documento.

## 3. PWA-02 — Homologação parcial no iPhone

> **A PWA-02 NÃO está integralmente homologada.** Os itens abaixo são **evidências manuais fornecidas pelo usuário**, não testes automatizados. A aplicação **não** oferece suporte offline.

### Evidências manuais

| Item | Resultado informado |
| --- | --- |
| HTTPS local | Configurado com Caddy (reverse proxy Caddy → Next.js funcionando) |
| Certificado | Temporário, validado |
| Autoridade certificadora | CA instalada e reconhecida pelo iPhone |
| Safari | Acessou a aplicação sem aviso de certificado |
| Manifest | Disponível via HTTPS |
| Ícones declarados | Responderam `HTTP 200` |
| Instalação | Aplicação adicionada à Tela de Início do iPhone |
| Modo de aplicativo | Abertura em modo de aplicativo confirmada pelo usuário |
| Sem conexão | A aplicação **não carregou** |
| Retorno da conexão | O carregamento foi restabelecido |

A configuração do Caddy, o certificado e a CA são locais e **não** estão versionados no repositório.

### Verificado nesta atualização

- O manifesto (`frontend/src/app/manifest.ts`) declara `display: standalone`, `start_url` e `scope` `/`, e três ícones em `frontend/public/icons/`.
- **Não existe Service Worker** em `frontend/src`, `frontend/public` ou `frontend/next.config.ts`.

### Interpretação

- Com o servidor inacessível, o carregamento falhou, como esperado para uma aplicação **sem Service Worker, cache ou suporte offline**. É necessária conexão com o servidor para registrar uma ocorrência.
- A restauração do carregamento após o retorno da conexão **não** comprova que o formulário, o envio ou o tratamento de resultado incerto funcionaram no dispositivo.
- A instalação e a abertura em modo de aplicativo foram observadas no iPhone; isso não equivale a validação em outros dispositivos ou navegadores.

## 4. Pendências

| Pendência | Situação |
| --- | --- |
| Service Worker | **Ausente.** Não implementado |
| Bloqueio de IP não autorizado | Validação efetiva **pendente** |
| Reconexão no dispositivo | Testes completos **pendentes** |
| Validação integrada no iPhone com o Spring Boot | **Pendente** |
| Geolocalização real | Testes **pendentes** |
| Experiência visual, ícones e identidade do aplicativo | Avaliação **futura** |

## 5. Riscos e limitações

- O PostgreSQL **persistente** possui histórico Flyway **sem a `V1` aplicada**, conforme diagnóstico anterior. Aplicá-la nesse banco depende de **etapa autorizada específica**; a A1 usou apenas o banco descartável.
- O registro HTTP **não possui idempotência**.
- Resultados incertos **não** provocam reenvio automático.
- Não foi reproduzida, **ao vivo na A1**, a falha de confirmação perdida. Essa situação foi exercitada com falhas injetadas por proxy local na [validação A4.4.2](pwa-01-a4-validacao.md#6-a442--falhas-de-comunicação).
- A autorização com **tokens profissionais reais** depende de validação adicional.
- O protótipo **não possui integração operacional com o SAMU**.

Nada neste documento comprova adequação à LGPD, a requisitos de segurança operacional ou a uso em produção.
