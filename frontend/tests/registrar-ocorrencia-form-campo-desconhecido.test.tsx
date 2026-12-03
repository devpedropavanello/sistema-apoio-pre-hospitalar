import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RegistrarOcorrenciaForm } from "../src/features/ocorrencias/registrar-ocorrencia-form";

const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";

const enviarMock = vi.hoisted(() => vi.fn());

vi.mock("../src/features/ocorrencias/cliente-registro", async (importarOriginal) => {
  const original = await importarOriginal<typeof import("../src/features/ocorrencias/cliente-registro")>();
  return { ...original, enviarTentativaRegistro: enviarMock };
});

function regiaoStatus(): HTMLElement {
  return screen.getByRole("status");
}

beforeEach(() => {
  enviarMock.mockReset();
});

afterEach(() => {
  cleanup();
});

async function preencherEEnviar(usuario: ReturnType<typeof userEvent.setup>): Promise<void> {
  await usuario.type(screen.getByLabelText(/o que aconteceu/i), "Ocorrência sintética para demonstração.");
  await usuario.type(screen.getByLabelText(/telefone/i), "+5500000000000");
  await usuario.type(screen.getByLabelText(/^endereço/i), "Rua Fictícia, 100, Cidade Exemplo");
  await usuario.click(screen.getByRole("button", { name: "Confirmar endereço" }));
  await usuario.click(screen.getByRole("button", { name: /enviar ocorrência/i }));
}

describe("RegistrarOcorrenciaForm — resultado de campo fora do contrato (DEPLOY-03.2-B-R1)", () => {
  it("trata defensivamente um campo desconhecido recebido do cliente como incerto, preservando a tentativa", async () => {
    const usuario = userEvent.setup();
    enviarMock.mockResolvedValueOnce({ tipo: "campo", campo: "campoInexistente", codigo: "FORMATO_INVALIDO" });
    render(<RegistrarOcorrenciaForm />);

    await preencherEEnviar(usuario);

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
    expect(document.body.textContent).not.toContain("campoInexistente");
    expect(screen.getByRole("button", { name: "Reenviar mesma tentativa" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Iniciar nova tentativa" })).toBeTruthy();
    const primeira = enviarMock.mock.calls[0]?.[0] as { chave: string; corpo: string };

    enviarMock.mockResolvedValueOnce({
      tipo: "confirmado",
      comprovante: { id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00Z" },
    });
    await usuario.click(screen.getByRole("button", { name: "Reenviar mesma tentativa" }));

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/registro recebido/i));
    const segunda = enviarMock.mock.calls[1]?.[0] as { chave: string; corpo: string };
    expect(segunda).toBe(primeira);
  });
});
