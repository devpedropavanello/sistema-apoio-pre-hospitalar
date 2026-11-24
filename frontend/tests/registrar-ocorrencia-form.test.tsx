import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RegistrarOcorrenciaForm } from "../src/features/ocorrencias/registrar-ocorrencia-form";
import { TAMANHO_MAXIMO_DESCRICAO, TAMANHO_MAXIMO_ENDERECO } from "../src/lib/ocorrencias/validacao";

const ROTA_BFF = "/api/v1/ocorrencias";
const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const REGISTRADA_EM = "2026-10-20T15:00:00Z";

const DESCRICAO = "Ocorrência sintética para demonstração.";
const TELEFONE = "+5500000000000";
const ENDERECO = "Rua Fictícia, 100, Cidade Exemplo";

const fetchMock = vi.fn<typeof fetch>();

function resposta(status: number, corpo?: unknown): Response {
  return new Response(corpo === undefined ? null : JSON.stringify(corpo), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function confirmada(): Response {
  return resposta(201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
}

function campoDescricao(): HTMLTextAreaElement {
  return screen.getByLabelText(/o que aconteceu/i) as HTMLTextAreaElement;
}
function campoTelefone(): HTMLInputElement {
  return screen.getByLabelText(/telefone/i) as HTMLInputElement;
}
function campoEndereco(): HTMLInputElement {
  return screen.getByLabelText(/^endereço/i) as HTMLInputElement;
}
function textoDoErro(campo: HTMLElement): string {
  const idErro = campo.getAttribute("aria-describedby")?.split(" ").find((id) => id.endsWith("-erro"));
  return document.getElementById(idErro ?? "")?.textContent ?? "";
}
function botaoEnviar(): HTMLButtonElement {
  return screen.getByRole("button", { name: /enviar ocorrência|enviando/i }) as HTMLButtonElement;
}
function regiaoStatus(): HTMLElement {
  return screen.getByRole("status");
}

async function preencher(
  usuario: ReturnType<typeof userEvent.setup>,
  valores: { descricao?: string; telefone?: string; endereco?: string } = {},
): Promise<void> {
  const { descricao = DESCRICAO, telefone = TELEFONE, endereco = ENDERECO } = valores;
  await usuario.type(campoDescricao(), descricao);
  await usuario.type(campoTelefone(), telefone);
  await usuario.type(campoEndereco(), endereco);
  await usuario.click(screen.getByRole("button", { name: "Confirmar endereço" }));
}

async function colar(usuario: ReturnType<typeof userEvent.setup>, campo: HTMLElement, texto: string) {
  await usuario.click(campo);
  await usuario.paste(texto);
}

function corpoEnviado(): unknown {
  const init = fetchMock.mock.calls[0]?.[1];
  return JSON.parse(String(init?.body));
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  window.localStorage.clear();
  window.sessionStorage.clear();
});

describe("RegistrarOcorrenciaForm — renderização", () => {
  it("renderiza os três campos com rótulos associados e o botão de envio", () => {
    render(<RegistrarOcorrenciaForm />);

    expect(campoDescricao().tagName).toBe("TEXTAREA");
    expect(campoTelefone().tagName).toBe("INPUT");
    expect(campoEndereco().tagName).toBe("INPUT");
    expect(botaoEnviar().disabled).toBe(false);
  });

  it("explica o formato E.164 do telefone sem aplicar máscara", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    const dica = document.getElementById(campoTelefone().getAttribute("aria-describedby")?.split(" ")[0] ?? "");
    expect(dica?.textContent).toMatch(/\+/);
    expect(dica?.textContent).toMatch(/código do país/i);

    await usuario.type(campoTelefone(), "+55 (11) 9");
    expect(campoTelefone().value).toBe("+55 (11) 9");
  });

  it("expõe uma região de status vazia no estado inicial", () => {
    render(<RegistrarOcorrenciaForm />);

    expect(regiaoStatus().textContent).toBe("");
  });
});

describe("RegistrarOcorrenciaForm — validação antes do envio", () => {
  it("exige os campos obrigatórios, não envia e marca cada campo como inválido", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    for (const campo of [campoDescricao(), campoTelefone(), campoEndereco()]) {
      expect(campo.getAttribute("aria-invalid")).toBe("true");
      const idErro = campo.getAttribute("aria-describedby")?.split(" ").find((id) => id.endsWith("-erro"));
      expect(idErro).toBeTruthy();
      expect(document.getElementById(idErro ?? "")?.textContent).toMatch(/informe/i);
    }
  });

  it("move o foco para o primeiro campo inválido", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoDescricao(), DESCRICAO);
    await usuario.click(botaoEnviar());

    expect(document.activeElement).toBe(campoTelefone());
  });

  it("rejeita telefone fora do formato E.164 sem transformá-lo", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario, { telefone: "(11) 99999-9999" });
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoTelefone().getAttribute("aria-invalid")).toBe("true");
    expect(campoTelefone().value).toBe("(11) 99999-9999");
    expect(textoDoErro(campoTelefone())).toMatch(/formato internacional/i);
  });

  it("rejeita descrição acima do limite contando pontos de código Unicode", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario, { descricao: "x" });
    await usuario.clear(campoDescricao());
    await colar(usuario, campoDescricao(), "😀".repeat(TAMANHO_MAXIMO_DESCRICAO + 1));
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoDescricao().getAttribute("aria-invalid")).toBe("true");
    expect(campoDescricao().value).toBe("😀".repeat(TAMANHO_MAXIMO_DESCRICAO + 1));
    expect(textoDoErro(campoDescricao())).toMatch(/no máximo 4000/);
  });

  it("aceita descrição exatamente no limite em pontos de código", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario, { descricao: "x" });
    await usuario.clear(campoDescricao());
    await colar(usuario, campoDescricao(), "😀".repeat(TAMANHO_MAXIMO_DESCRICAO));
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  });

  it("rejeita endereço acima do limite sem truncar", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    const longo = "a".repeat(TAMANHO_MAXIMO_ENDERECO + 1);
    await preencher(usuario, { endereco: "x" });
    await usuario.clear(campoEndereco());
    await colar(usuario, campoEndereco(), longo);
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(campoEndereco().value).toBe(longo);
    expect(textoDoErro(campoEndereco())).toMatch(/no máximo 500/);
  });

  it("limpa o estado inválido do campo ao corrigir e reenviar", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());
    expect(campoDescricao().getAttribute("aria-invalid")).toBe("true");

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(campoDescricao().getAttribute("aria-invalid")).not.toBe("true");
  });
});

const AVISO_GERAL = "Corrija os campos destacados antes de enviar.";

function botaoConfirmarEndereco(): HTMLButtonElement {
  return screen.getByRole("button", { name: /confirmar endereço|endereço confirmado/i }) as HTMLButtonElement;
}

function camposSinalizados(): string[] {
  return [campoDescricao(), campoTelefone(), campoEndereco()]
    .filter((campo) => campo.getAttribute("aria-invalid") === "true")
    .map((campo) => campo.name);
}

describe("RegistrarOcorrenciaForm — aviso geral sincronizado com os erros sinalizados", () => {
  it("mantém o aviso geral enquanto ainda existe erro sinalizado", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);

    await usuario.type(campoDescricao(), DESCRICAO);
    await usuario.type(campoTelefone(), TELEFONE);

    expect(camposSinalizados()).toEqual(["enderecoInformado"]);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("remove o aviso geral quando o último erro sinalizado é resolvido, antes de novo envio", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());
    expect(camposSinalizados()).toEqual(["descricao", "telefoneContato", "enderecoInformado"]);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);

    await preencher(usuario);

    expect(camposSinalizados()).toEqual([]);
    expect(regiaoStatus().textContent).not.toContain(AVISO_GERAL);
    expect(regiaoStatus().textContent).toBe("");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("remove o aviso geral independentemente da ordem de correção dos campos", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());

    await usuario.type(campoEndereco(), ENDERECO);
    await usuario.click(botaoConfirmarEndereco());
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);

    await usuario.type(campoTelefone(), TELEFONE);
    expect(camposSinalizados()).toEqual(["descricao"]);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);

    await usuario.type(campoDescricao(), DESCRICAO);

    expect(camposSinalizados()).toEqual([]);
    expect(regiaoStatus().textContent).toBe("");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("remove o aviso geral quando a confirmação do endereço resolve o último erro sinalizado", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoDescricao(), DESCRICAO);
    await usuario.type(campoTelefone(), TELEFONE);
    await usuario.type(campoEndereco(), ENDERECO);
    await usuario.click(botaoEnviar());
    expect(textoDoErro(campoEndereco())).toMatch(/confirme o endereço/i);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);

    await usuario.click(botaoConfirmarEndereco());

    expect(camposSinalizados()).toEqual([]);
    expect(regiaoStatus().textContent).toBe("");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("volta a apresentar o aviso geral em nova tentativa inválida após a resolução dos erros anteriores", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());
    await preencher(usuario);
    expect(regiaoStatus().textContent).toBe("");

    await usuario.clear(campoTelefone());
    await usuario.type(campoTelefone(), "123");
    expect(regiaoStatus().textContent).toBe("");

    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(camposSinalizados()).toEqual(["telefoneContato"]);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
    expect(document.activeElement).toBe(campoTelefone());
  });

  it("mantém o aviso geral e o erro de um 422 do serviço enquanto o campo rejeitado não é corrigido", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toContain(AVISO_GERAL));

    await usuario.type(campoDescricao(), " Complemento.");

    expect(camposSinalizados()).toEqual(["telefoneContato"]);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
  });

  it("preserva o erro geral do serviço ao editar os campos", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(400, { codigo: "CORPO_INVALIDO", mensagem: "x" }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/revise os dados/i));

    await usuario.type(campoDescricao(), " Complemento.");

    expect(regiaoStatus().textContent).toMatch(/revise os dados/i);
  });

  it("preserva o resultado incerto ao editar os campos", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/resultado incerto/i));

    await usuario.type(campoDescricao(), " Complemento.");

    expect(regiaoStatus().textContent).toMatch(/resultado incerto/i);
    expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("preserva a confirmação de sucesso ao iniciar um novo preenchimento", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));

    await usuario.type(campoDescricao(), "Nova");

    expect(regiaoStatus().textContent).toMatch(/sucesso/i);
    expect(regiaoStatus().textContent).toContain(ID);
  });

  it("mantém o anúncio de envio enquanto a requisição está em andamento", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());
    await preencher(usuario);
    await usuario.click(botaoEnviar());

    expect(regiaoStatus().textContent).toMatch(/enviando/i);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});

describe("RegistrarOcorrenciaForm — envio", () => {
  it("envia somente as propriedades do contrato para a rota relativa do BFF", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [url, init] = fetchMock.mock.calls[0] ?? [];
    expect(url).toBe(ROTA_BFF);
    expect(init?.method).toBe("POST");
    expect(corpoEnviado()).toEqual({
      descricao: DESCRICAO,
      telefoneContato: TELEFONE,
      localizacao: { enderecoInformado: ENDERECO, origemEndereco: "MANUAL", enderecoConfirmado: true },
    });
    const cabecalhos = new Headers(init?.headers);
    expect([...cabecalhos.keys()].sort()).toEqual(["accept", "content-type"]);
    expect(cabecalhos.get("content-type")).toBe("application/json");
  });

  it("não chama o backend Spring diretamente nem usa a origem do backend", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));

    for (const [url] of fetchMock.mock.calls) {
      expect(typeof url).toBe("string");
      expect(String(url)).toMatch(/^\/api\/v1\/ocorrencias$/);
    }
    const fonte = readFileSync("src/features/ocorrencias/registrar-ocorrencia-form.tsx", "utf8");
    expect(fonte).not.toMatch(/BACKEND_API_ORIGIN|process\.env|localhost:8080|localStorage|sessionStorage|indexedDB/);
    expect(fonte).not.toMatch(/console\./);
  });

  it("indica carregamento, desabilita o botão e anuncia o envio", async () => {
    const usuario = userEvent.setup();
    let concluir: (r: Response) => void = () => undefined;
    fetchMock.mockReturnValue(new Promise<Response>((resolver) => (concluir = resolver)));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(botaoEnviar().disabled).toBe(true));
    expect(botaoEnviar().textContent).toMatch(/enviando/i);
    expect(regiaoStatus().textContent).toMatch(/enviando/i);

    await act(async () => concluir(confirmada()));
    await waitFor(() => expect(botaoEnviar().disabled).toBe(false));
  });

  it("bloqueia envios concorrentes de forma síncrona (antes do re-render)", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockReturnValue(new Promise<Response>(() => undefined));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    const formulario = botaoEnviar().closest("form") as HTMLFormElement;
    act(() => {
      formulario.requestSubmit();
      formulario.requestSubmit();
      formulario.requestSubmit();
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("libera novo envio manual após falha e não faz retry automático", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockRejectedValueOnce(new TypeError("falha de rede"));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(botaoEnviar().disabled).toBe(false));
    await new Promise((resolver) => setTimeout(resolver, 50));
    expect(fetchMock).toHaveBeenCalledTimes(1);

    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
  });
});

describe("RegistrarOcorrenciaForm — sucesso", () => {
  it("confirma somente após HTTP 201 válido, exibe o identificador e deixa claro que é um protótipo", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));
    expect(regiaoStatus().textContent).toMatch(/protótipo/i);
    expect(regiaoStatus().textContent).toMatch(/não.*(central|SAMU)/i);
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
  });

  it("não confirma quando o 201 tem corpo inválido", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(201, { id: 123, status: "OUTRA" }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(botaoEnviar().disabled).toBe(false));
    expect(regiaoStatus().textContent).not.toMatch(/recebid[ao] pelo protótipo/i);
    expect(regiaoStatus().textContent).toMatch(/não foi possível confirmar/i);
    expect(campoDescricao().value).toBe(DESCRICAO);
  });
});

describe("RegistrarOcorrenciaForm — erros do BFF/backend", () => {
  it("associa o erro 422 ao campo correspondente e preserva o preenchimento", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(campoTelefone().getAttribute("aria-invalid")).toBe("true"));
    expect(document.activeElement).toBe(campoTelefone());
    expect(campoTelefone().getAttribute("aria-describedby")).toMatch(/-erro/);
    expect(campoDescricao().getAttribute("aria-invalid")).not.toBe("true");
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(campoTelefone().value).toBe(TELEFONE);
    expect(campoEndereco().value).toBe(ENDERECO);
  });

  it.each([
    ["descricao", () => campoDescricao()],
    ["localizacao", () => campoEndereco()],
    ["enderecoInformado", () => campoEndereco()],
  ])("mapeia o campo %s do backend para o controle correto", async (campo, obterControle) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(422, { campo, codigo: "OBRIGATORIO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(obterControle().getAttribute("aria-invalid")).toBe("true"));
  });

  it.each([
    ["origemEndereco", "METADADOS_INCOMPATIVEIS"],
    ["enderecoConfirmado", "METADADOS_INCOMPATIVEIS"],
  ])("mapeia o 422 de %s para o endereço, com mensagem específica e foco no campo", async (campo, codigo) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(422, { campo, codigo }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(campoEndereco().getAttribute("aria-invalid")).toBe("true"));
    expect(textoDoErro(campoEndereco())).toMatch(/informações sobre o endereço não foram aceitas/i);
    expect(document.activeElement).toBe(campoEndereco());
    expect(campoEndereco().value).toBe(ENDERECO);
  });

  it.each([
    ["precisaoMetros", "FORA_DO_INTERVALO"],
    ["origemCoordenadas", "METADADOS_INCOMPATIVEIS"],
    ["dispositivoNoLocal", "METADADOS_INCOMPATIVEIS"],
  ])("mapeia o 422 de %s para a pergunta sobre o dispositivo e a foca", async (campo, codigo) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(422, { campo, codigo }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    const grupo = screen.getByRole("radiogroup", { name: "Este aparelho está no local da ocorrência?" });
    await waitFor(() => expect(grupo.getAttribute("aria-invalid")).toBe("true"));
    expect(textoDoErro(grupo)).toMatch(/localização do dispositivo não foram aceitas/i);
    expect(document.activeElement).toBe(within(grupo).getByRole("radio", { name: "Sim" }));
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("false");
  });

  it("trata campo 422 desconhecido com mensagem geral, sem expor o valor retornado", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(422, { campo: "campoInexistente", codigo: "ALGO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/revise/i));
    expect(document.body.textContent).not.toContain("campoInexistente");
  });

  it.each([
    [400, { codigo: "CORPO_INVALIDO", mensagem: "x" }, /revise os dados/i],
    [413, { codigo: "CORPO_MUITO_GRANDE", mensagem: "x" }, /grande demais/i],
    [415, { codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO", mensagem: "x" }, /não foi possível enviar/i],
    [503, { codigo: "SERVICO_NAO_CONFIGURADO", mensagem: "x" }, /indisponível/i],
  ])("HTTP %i: informa que a operação não foi concluída, sem afirmar registro", async (status, corpo, esperado) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(status, corpo));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(esperado));
    expect(regiaoStatus().textContent).not.toMatch(/pode ter sido registrada/i);
    expect(botaoEnviar().disabled).toBe(false);
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(campoTelefone().value).toBe(TELEFONE);
    expect(campoEndereco().value).toBe(ENDERECO);
  });

  it.each([
    [502, "FALHA_DE_COMUNICACAO"],
    [502, "RESPOSTA_INVALIDA"],
    [504, "TEMPO_ESGOTADO"],
  ])("HTTP %i %s com registroIncerto: avisa que pode ter sido registrada, sem novo envio", async (status, codigo) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(status, { codigo, mensagem: "interna", registroIncerto: true }));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
    expect(regiaoStatus().textContent).not.toMatch(/não foi registrada/i);
    await new Promise((resolver) => setTimeout(resolver, 50));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(campoTelefone().value).toBe(TELEFONE);
    expect(campoEndereco().value).toBe(ENDERECO);
    expect(botaoEnviar().disabled).toBe(false);
  });

  it("falha de rede: informa que não foi possível confirmar e preserva os campos", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/não foi possível confirmar/i));
    expect(regiaoStatus().textContent).not.toMatch(/failed to fetch/i);
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("resposta não-JSON (HTML) não vaza conteúdo técnico", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(
      new Response("<html><body>Stack trace http://interno:8080/x</body></html>", {
        status: 502,
        headers: { "Content-Type": "text/html" },
      }),
    );
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/não foi possível/i));
    expect(document.body.textContent).not.toMatch(/stack trace|interno:8080|<html/i);
  });

  it("expira no cliente sem afirmar que nada foi persistido", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    fetchMock.mockImplementation(
      (_url, init) =>
        new Promise<Response>((_resolver, rejeitar) => {
          init?.signal?.addEventListener("abort", () => rejeitar(new DOMException("abortado", "AbortError")));
        }),
    );
    render(<RegistrarOcorrenciaForm />);

    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_000);
    });

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
    expect(botaoEnviar().disabled).toBe(false);
    expect(campoDescricao().value).toBe(DESCRICAO);
  });
});

function respostaHtml(status: number): Response {
  return new Response("<html><body>Bad Gateway http://interno:8080/x</body></html>", {
    status,
    headers: { "Content-Type": "text/html" },
  });
}

async function enviarComDadosPreenchidos(usuario: ReturnType<typeof userEvent.setup>): Promise<void> {
  await preencher(usuario);
  await usuario.click(botaoEnviar());
}

function esperarCamposPreservados(): void {
  expect(campoDescricao().value).toBe(DESCRICAO);
  expect(campoTelefone().value).toBe(TELEFONE);
  expect(campoEndereco().value).toBe(ENDERECO);
  expect(botaoEnviar().disabled).toBe(false);
}

async function esperarResultadoIncerto(): Promise<void> {
  await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
  const texto = regiaoStatus().textContent ?? "";
  expect(texto).toMatch(/resultado incerto/i);
  expect(texto).not.toMatch(/sucesso/i);
  expect(texto).not.toMatch(/recebid[ao] pelo protótipo/i);
  expect(texto).not.toMatch(/não foi (enviado|registrada)/i);
  expect(texto).not.toMatch(/tente novamente/i);
  expect(texto).not.toContain(ID);
  expect(document.body.textContent).not.toMatch(/interno:8080|<html/i);
}

describe("RegistrarOcorrenciaForm — confirmação HTTP 201 (PWA-01-A2-R1)", () => {
  it.each([
    ["sem registradaEm", { id: ID, status: "RECEBIDA" }],
    ["com registradaEm não textual", { id: ID, status: "RECEBIDA", registradaEm: 1760972400 }],
    ["com registradaEm vazio", { id: ID, status: "RECEBIDA", registradaEm: "" }],
    ["com registradaEm que não é um instante", { id: ID, status: "RECEBIDA", registradaEm: "ontem" }],
    ["com UUID inválido", { id: "123", status: "RECEBIDA", registradaEm: REGISTRADA_EM }],
    ["com id não UUID mas não vazio", { id: "registro-1", status: "RECEBIDA", registradaEm: REGISTRADA_EM }],
    ["com status diferente de RECEBIDA", { id: ID, status: "PROCESSADA", registradaEm: REGISTRADA_EM }],
    ["com status em minúsculas", { id: ID, status: "recebida", registradaEm: REGISTRADA_EM }],
    ["com corpo em lista", [{ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }]],
    ["com corpo nulo", null],
  ])("não indica sucesso quando o 201 vem %s e preserva os campos", async (_descricao, corpo) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(201, corpo));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await esperarResultadoIncerto();
    esperarCamposPreservados();
    await new Promise((resolver) => setTimeout(resolver, 50));
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("não indica sucesso quando o 201 vem sem corpo JSON", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(new Response("ok", { status: 201, headers: { "Content-Type": "text/plain" } }));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await esperarResultadoIncerto();
    esperarCamposPreservados();
  });

  it.each([
    ["Z", "2026-10-20T15:00:00Z"],
    ["com frações de segundo", "2026-10-20T15:00:00.123456Z"],
    ["com deslocamento", "2026-10-20T12:00:00-03:00"],
  ])("confirma o 201 completo com registradaEm %s, exibe o identificador e limpa o formulário", async (_nome, instante) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(201, { id: ID, status: "RECEBIDA", registradaEm: instante }));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));
    expect(regiaoStatus().textContent).toMatch(/sucesso/i);
    expect(regiaoStatus().textContent).toMatch(/protótipo/i);
    expect(campoDescricao().value).toBe("");
    expect(campoTelefone().value).toBe("");
    expect(campoEndereco().value).toBe("");
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("exibe o identificador exatamente como recebido, sem transformá-lo", async () => {
    const usuario = userEvent.setup();
    const idMaiusculo = ID.toUpperCase();
    fetchMock.mockResolvedValue(resposta(201, { id: idMaiusculo, status: "RECEBIDA", registradaEm: REGISTRADA_EM }));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await waitFor(() => expect(regiaoStatus().textContent).toContain(idMaiusculo));
  });
});

describe("RegistrarOcorrenciaForm — falhas 5xx e resultado incerto (PWA-01-A2-R1)", () => {
  it("HTTP 503 SERVICO_NAO_CONFIGURADO: informa que a requisição não foi encaminhada, sem sugerir registro", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(503, { codigo: "SERVICO_NAO_CONFIGURADO", mensagem: "x" }));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/não foi enviado/i));
    expect(regiaoStatus().textContent).not.toMatch(/pode ter sido registrada/i);
    esperarCamposPreservados();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([
    ["sem corpo", () => resposta(503)],
    ["com HTML", () => respostaHtml(503)],
    ["com JSON sem código", () => resposta(503, { mensagem: "indisponível" })],
    ["com outro código", () => resposta(503, { codigo: "OUTRO_CODIGO" })],
    ["com código de tipo inesperado", () => resposta(503, { codigo: 503 })],
    ["com SERVICO_NAO_CONFIGURADO em minúsculas", () => resposta(503, { codigo: "servico_nao_configurado" })],
  ])("HTTP 503 genérico %s: trata como resultado incerto", async (_nome, criarResposta) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(criarResposta());
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await esperarResultadoIncerto();
    esperarCamposPreservados();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([
    ["502 com HTML", () => respostaHtml(502)],
    ["502 sem corpo", () => resposta(502)],
    ["502 com JSON sem registroIncerto", () => resposta(502, { codigo: "FALHA_DE_COMUNICACAO" })],
    ["502 com registroIncerto não verdadeiro", () => resposta(502, { codigo: "X", registroIncerto: false })],
    ["504 sem registroIncerto", () => resposta(504, { codigo: "TEMPO_ESGOTADO" })],
    ["504 sem corpo", () => resposta(504)],
    ["504 com HTML", () => respostaHtml(504)],
  ])("HTTP %s: trata conservadoramente como resultado incerto", async (_nome, criarResposta) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(criarResposta());
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await esperarResultadoIncerto();
    esperarCamposPreservados();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([
    ["500 sem corpo", () => resposta(500)],
    ["500 com JSON inesperado", () => resposta(500, { codigo: "ERRO_INTERNO", mensagem: "x" })],
    ["500 com HTML", () => respostaHtml(500)],
    ["501", () => resposta(501, { codigo: "X" })],
    ["599", () => resposta(599)],
  ])("HTTP %s: não afirma ausência de registro nem incentiva repetição imediata", async (_nome, criarResposta) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(criarResposta());
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);

    await esperarResultadoIncerto();
    esperarCamposPreservados();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("preserva as mensagens seguras de 400, 413, 415 e 422 sem sugerir registro", async () => {
    const casos: [Response, RegExp][] = [
      [resposta(400, { codigo: "CORPO_INVALIDO" }), /revise os dados/i],
      [resposta(413, { codigo: "CORPO_MUITO_GRANDE" }), /grande demais/i],
      [resposta(415, { codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO" }), /formato dos dados não é suportado/i],
      [resposta(422, { campo: "campoInexistente", codigo: "ALGO" }), /dados não foram aceitos/i],
    ];
    for (const [resp, esperado] of casos) {
      const usuario = userEvent.setup();
      fetchMock.mockReset();
      fetchMock.mockResolvedValue(resp);
      const { unmount } = render(<RegistrarOcorrenciaForm />);

      await enviarComDadosPreenchidos(usuario);

      await waitFor(() => expect(regiaoStatus().textContent).toMatch(esperado));
      expect(regiaoStatus().textContent).not.toMatch(/pode ter sido registrada/i);
      esperarCamposPreservados();
      unmount();
    }
  });
});

describe("RegistrarOcorrenciaForm — sem novo envio automático em situações incertas (PWA-01-A2-R1)", () => {
  it.each([
    ["201 incompleto", () => resposta(201, { id: ID, status: "RECEBIDA" })],
    ["503 genérico", () => resposta(503)],
    ["502 com HTML", () => respostaHtml(502)],
    ["504 sem registroIncerto", () => resposta(504, {})],
    ["500 inesperado", () => resposta(500)],
  ])("%s: não reenvia sozinho, mesmo após longo intervalo", async (_nome, criarResposta) => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    fetchMock.mockImplementation(() => Promise.resolve(criarResposta()));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);
    await esperarResultadoIncerto();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(120_000);
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    esperarCamposPreservados();
  });

  it("só reenvia por ação explícita do usuário após um resultado incerto", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(503));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);
    await esperarResultadoIncerto();
    expect(fetchMock).toHaveBeenCalledTimes(1);

    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));
  });
});

async function recuperarConectividade(): Promise<void> {
  await act(async () => {
    window.dispatchEvent(new Event("online"));
    await new Promise((resolver) => setTimeout(resolver, 0));
  });
}

describe("RegistrarOcorrenciaForm — recuperação de conectividade (PWA-02-A3)", () => {
  it("R01: após falha de comunicação, o evento online não reenvia nem confirma o registro", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);
    await esperarResultadoIncerto();
    esperarCamposPreservados();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const textoAntes = regiaoStatus().textContent;

    await recuperarConectividade();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    esperarCamposPreservados();
    expect(regiaoStatus().textContent).toBe(textoAntes);
    expect(regiaoStatus().textContent).not.toMatch(/sucesso|recebid[ao] pelo protótipo/i);
    expect(regiaoStatus().textContent).not.toContain(ID);
  });

  it("R02: após HTTP 504 TEMPO_ESGOTADO com registroIncerto, o evento online não reenvia nem confirma o registro", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true }));
    render(<RegistrarOcorrenciaForm />);

    await enviarComDadosPreenchidos(usuario);
    await esperarResultadoIncerto();
    esperarCamposPreservados();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const textoAntes = regiaoStatus().textContent;

    await recuperarConectividade();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    esperarCamposPreservados();
    expect(regiaoStatus().textContent).toBe(textoAntes);
    expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i);
    expect(regiaoStatus().textContent).not.toMatch(/sucesso|recebid[ao] pelo protótipo/i);
    expect(regiaoStatus().textContent).not.toContain(ID);
  });
});

describe("RegistrarOcorrenciaForm — privacidade", () => {
  it("não escreve dados da ocorrência no console nem em armazenamento do navegador", async () => {
    const usuario = userEvent.setup();
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((nivel) =>
      vi.spyOn(console, nivel).mockImplementation(() => undefined),
    );
    fetchMock.mockResolvedValueOnce(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true }));
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoEnviar());
    await preencher(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));

    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
    expect(window.location.search).toBe("");
  });

  it("não usa formulário que submeta por GET com dados na URL", () => {
    render(<RegistrarOcorrenciaForm />);
    const formulario = botaoEnviar().closest("form") as HTMLFormElement;

    expect(formulario.getAttribute("noValidate")).not.toBeNull();
    expect(within(formulario).getAllByRole("textbox").length).toBe(3);
  });
});
