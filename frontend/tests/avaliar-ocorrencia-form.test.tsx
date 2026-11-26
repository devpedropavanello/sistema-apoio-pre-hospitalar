import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";

import { AvaliarOcorrenciaForm, type DesfechoEnvio } from "../src/features/profissional/avaliar-ocorrencia-form";

type Props = Parameters<typeof AvaliarOcorrenciaForm>[0];

function propsPadrao(extras: Partial<Props> = {}): Props {
  return {
    idOcorrencia: "8ac13e3e-7f9a-4d1e-8c2a-90f2b6e4c0d1",
    fase: "livre",
    bloqueada: false,
    incertezaAnterior: false,
    aoConfirmar: vi.fn<Props["aoConfirmar"]>(() => Promise.resolve({ tipo: "permanecer" } satisfies DesfechoEnvio)),
    ...extras,
  };
}

function campo(): HTMLTextAreaElement {
  return screen.getByLabelText("Observações") as HTMLTextAreaElement;
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("AvaliarOcorrenciaForm — edição", () => {
  it("associa rótulo e orientação ao campo, sem maxLength e sem autocompletar", () => {
    render(<AvaliarOcorrenciaForm {...propsPadrao()} />);

    const area = campo();
    expect(area.tagName).toBe("TEXTAREA");
    expect(area.hasAttribute("maxlength")).toBe(false);
    expect(area.getAttribute("autocomplete")).toBe("off");
    const orientacao = document.getElementById(area.getAttribute("aria-describedby")?.split(" ")[0] ?? "");
    expect(orientacao?.textContent).toMatch(/exatamente como digitado/i);
    expect(orientacao?.textContent).toMatch(/4\.000/);
    expect(orientacao?.textContent).toMatch(/pontos de código/i);
  });

  it("não envia nada ao revisar e exige texto não vazio sem usar trim", async () => {
    const props = propsPadrao();
    render(<AvaliarOcorrenciaForm {...props} />);

    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));

    expect(campo().getAttribute("aria-invalid")).toBe("true");
    expect(
      document.getElementById(campo().getAttribute("aria-describedby")?.split(" ").at(-1) ?? "")?.textContent,
    ).toBe("As observações são obrigatórias.");
    expect(document.activeElement).toBe(campo());
    expect(props.aoConfirmar).not.toHaveBeenCalled();

    await userEvent.type(campo(), "   ");
    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
    expect(screen.getByRole("heading", { name: "Revisar avaliação" })).toBeTruthy();
  });

  it("limpa o erro local ao editar", async () => {
    render(<AvaliarOcorrenciaForm {...propsPadrao()} />);
    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));

    await userEvent.type(campo(), "a");

    expect(campo().getAttribute("aria-invalid")).toBeNull();
  });
});

describe("AvaliarOcorrenciaForm — revisão e confirmação", () => {
  async function ateRevisao(props: Props, texto = "  Texto <b>literal</b>\nsegunda linha  ") {
    render(<AvaliarOcorrenciaForm {...props} />);
    fireEvent.change(campo(), { target: { value: texto } });
    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
    return texto;
  }

  it("mostra o texto como texto, sem normalização, com aviso de imutabilidade e sem confirmar sozinho", async () => {
    const props = propsPadrao();
    const texto = await ateRevisao(props);

    const revisao = screen.getByTestId("revisao-observacoes");
    expect(revisao.textContent).toBe(texto);
    expect(revisao.querySelector("b")).toBeNull();
    expect(document.body.textContent).toMatch(/não pode ser sobrescrita/i);
    expect(screen.getByRole("button", { name: "Confirmar avaliação" })).toBeTruthy();
    expect(props.aoConfirmar).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Revisar avaliação" }));
  });

  it("volta à edição preservando o texto", async () => {
    const texto = await ateRevisao(propsPadrao());

    await userEvent.click(screen.getByRole("button", { name: "Voltar à edição" }));

    expect(campo().value).toBe(texto);
  });

  it("chama aoConfirmar uma única vez com o texto exato apenas após ação explícita", async () => {
    const props = propsPadrao();
    const texto = await ateRevisao(props);

    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));

    expect(props.aoConfirmar).toHaveBeenCalledTimes(1);
    expect(props.aoConfirmar).toHaveBeenCalledWith(texto);
  });

  it("ignora o segundo clique de um clique duplo no botão de confirmação", async () => {
    const props = propsPadrao();
    await ateRevisao(props);

    await userEvent.dblClick(screen.getByRole("button", { name: "Confirmar avaliação" }));

    expect(props.aoConfirmar).toHaveBeenCalledTimes(1);
  });

  it("exibe erro de campo devolvido pelo envio, volta à edição e foca o campo", async () => {
    const props = propsPadrao({
      aoConfirmar: vi.fn(() => Promise.resolve({ tipo: "campo", codigo: "TAMANHO_EXCEDIDO" } satisfies DesfechoEnvio)),
    });
    const texto = await ateRevisao(props);

    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));

    expect(campo().value).toBe(texto);
    expect(campo().getAttribute("aria-invalid")).toBe("true");
    expect(document.activeElement).toBe(campo());
    const erro = document.getElementById(campo().getAttribute("aria-describedby")?.split(" ").at(-1) ?? "");
    expect(erro?.textContent).toMatch(/4\.000/);
  });

  it("volta à edição quando o envio pede nova revisão", async () => {
    const props = propsPadrao({
      aoConfirmar: vi.fn(() => Promise.resolve({ tipo: "voltar-edicao" } satisfies DesfechoEnvio)),
    });
    const texto = await ateRevisao(props);

    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));

    expect(campo().value).toBe(texto);
    expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
  });
});

describe("AvaliarOcorrenciaForm — estados externos", () => {
  it("durante o envio, bloqueia edição, voltar e confirmação e anuncia o andamento", () => {
    const { rerender } = render(<AvaliarOcorrenciaForm {...propsPadrao()} />);
    fireEvent.change(campo(), { target: { value: "x" } });
    fireEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));

    rerender(<AvaliarOcorrenciaForm {...propsPadrao({ fase: "enviando" })} />);

    expect((screen.getByRole("button", { name: "Confirmar avaliação" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "Voltar à edição" }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByText("Enviando avaliação…")).toBeTruthy();
    expect(screen.getByRole("status").textContent).toContain("Enviando avaliação…");
  });

  it("durante o envio, o campo de edição fica somente leitura", () => {
    render(<AvaliarOcorrenciaForm {...propsPadrao({ fase: "enviando" })} />);

    expect(campo().readOnly).toBe(true);
    expect((screen.getByRole("button", { name: "Revisar avaliação" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("bloqueada pela reconciliação não permite revisar nem confirmar", () => {
    render(<AvaliarOcorrenciaForm {...propsPadrao({ bloqueada: true })} />);

    expect(campo().readOnly).toBe(true);
    expect((screen.getByRole("button", { name: "Revisar avaliação" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("avisa na revisão que o resultado anterior foi incerto", () => {
    const { rerender } = render(<AvaliarOcorrenciaForm {...propsPadrao()} />);
    fireEvent.change(campo(), { target: { value: "x" } });
    fireEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));

    rerender(<AvaliarOcorrenciaForm {...propsPadrao({ incertezaAnterior: true })} />);

    expect(screen.getByTestId("aviso-incerteza").textContent).toMatch(/não foi confirmado/i);
  });

  it("não usa armazenamento do navegador para as observações", async () => {
    const definir = vi.spyOn(Storage.prototype, "setItem");
    render(<AvaliarOcorrenciaForm {...propsPadrao()} />);

    await userEvent.type(campo(), "texto sigiloso");

    expect(definir).not.toHaveBeenCalled();
    expect(document.cookie).toBe("");
  });
});
