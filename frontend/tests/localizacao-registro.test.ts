import { describe, expect, it } from "vitest";

import {
  ENDERECO_VAZIO,
  aplicarSugestao,
  confirmarEndereco,
  declararDispositivo,
  editarEndereco,
  enderecoDeCapturaAnterior,
  informarOutroEndereco,
  localizacaoInformada,
  origemDoEndereco,
  precisaoValida,
  projetarLocalizacao,
  revisarAposNovaCaptura,
  type EnderecoDoRascunho,
  type RascunhoLocalizacao,
} from "../src/features/ocorrencias/localizacao-registro";
import { montarPayloadRegistro, validarRegistro } from "../src/lib/ocorrencias/validacao";

const ENDERECO_MANUAL = "Rua de Teste, 8";
const ALFA = "Rua Sintética Alfa, 10";
const BETA = "Avenida Sintética Beta, 20";

function manualConfirmado(texto = ENDERECO_MANUAL): EnderecoDoRascunho {
  const resultado = confirmarEndereco(editarEndereco(ENDERECO_VAZIO, texto));
  if (!resultado.ok) throw new Error("confirmação inesperadamente recusada");
  return resultado.endereco;
}

function confirmado(endereco: EnderecoDoRascunho): EnderecoDoRascunho {
  const resultado = confirmarEndereco(endereco);
  if (!resultado.ok) throw new Error("confirmação inesperadamente recusada");
  return resultado.endereco;
}

function rascunho(parcial: Partial<RascunhoLocalizacao>): RascunhoLocalizacao {
  return { dispositivoNoLocal: undefined, captura: undefined, endereco: ENDERECO_VAZIO, ...parcial };
}

function projetada(entrada: RascunhoLocalizacao) {
  const projecao = projetarLocalizacao(entrada);
  if (!projecao.ok) throw new Error(`pendências inesperadas: ${projecao.pendencias.join(", ")}`);
  return projecao.localizacao;
}

describe("projetarLocalizacao — cenários A–F", () => {
  it("A: dispositivo no local somente com GPS, preservando zero", () => {
    const localizacao = projetada(
      rascunho({ dispositivoNoLocal: true, captura: { latitude: 0, longitude: 0, precisaoMetros: 0 } }),
    );

    expect(localizacao).toStrictEqual({
      latitude: 0,
      longitude: 0,
      precisaoMetros: 0,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
    });
  });

  it("B: dispositivo fora do local, somente endereço manual confirmado", () => {
    const localizacao = projetada(rascunho({ dispositivoNoLocal: false, endereco: manualConfirmado() }));

    expect(localizacao).toStrictEqual({
      dispositivoNoLocal: false,
      enderecoInformado: ENDERECO_MANUAL,
      origemEndereco: "MANUAL",
      enderecoConfirmado: true,
    });
  });

  it("C: endereço manual sem GPS e sem declaração não inventa dispositivoNoLocal", () => {
    const localizacao = projetada(rascunho({ endereco: manualConfirmado() }));

    expect(localizacao).toStrictEqual({
      enderecoInformado: ENDERECO_MANUAL,
      origemEndereco: "MANUAL",
      enderecoConfirmado: true,
    });
    expect("dispositivoNoLocal" in localizacao).toBe(false);
  });

  it("D: declaração positiva com GPS indisponível não inventa coordenadas nem precisão", () => {
    const localizacao = projetada(rascunho({ dispositivoNoLocal: true, endereco: manualConfirmado() }));

    expect(localizacao).toStrictEqual({
      dispositivoNoLocal: true,
      enderecoInformado: ENDERECO_MANUAL,
      origemEndereco: "MANUAL",
      enderecoConfirmado: true,
    });
  });

  it("E: sugestão aceita sem alteração e confirmada", () => {
    const endereco = confirmado(aplicarSugestao(ALFA));
    const localizacao = projetada(
      rascunho({ dispositivoNoLocal: true, captura: { latitude: 0, longitude: 0 }, endereco }),
    );

    expect(localizacao).toStrictEqual({
      latitude: 0,
      longitude: 0,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
      enderecoInformado: ALFA,
      origemEndereco: "SUGESTAO",
      enderecoConfirmado: true,
    });
  });

  it("E: inclui a precisão somente quando válida", () => {
    const endereco = confirmado(aplicarSugestao(ALFA));
    const localizacao = projetada(
      rascunho({ dispositivoNoLocal: true, captura: { latitude: 0, longitude: 0, precisaoMetros: 12.75 }, endereco }),
    );

    expect(localizacao.precisaoMetros).toBe(12.75);
  });

  it("F: sugestão corrigida e confirmada", () => {
    const aplicada = aplicarSugestao(BETA);
    const endereco = confirmado(editarEndereco(aplicada, "Avenida Sintética Beta, 22"));
    const localizacao = projetada(
      rascunho({ dispositivoNoLocal: true, captura: { latitude: 12.5, longitude: -45.25 }, endereco }),
    );

    expect(localizacao).toStrictEqual({
      latitude: 12.5,
      longitude: -45.25,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
      enderecoInformado: "Avenida Sintética Beta, 22",
      origemEndereco: "SUGESTAO_CORRIGIDA",
      enderecoConfirmado: true,
    });
  });

  it("GPS e endereço manual confirmado juntos", () => {
    const localizacao = projetada(
      rascunho({
        dispositivoNoLocal: true,
        captura: { latitude: -22.123456789, longitude: -44.987654321, precisaoMetros: 25 },
        endereco: manualConfirmado(),
      }),
    );

    expect(localizacao).toStrictEqual({
      latitude: -22.123456789,
      longitude: -44.987654321,
      precisaoMetros: 25,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
      enderecoInformado: ENDERECO_MANUAL,
      origemEndereco: "MANUAL",
      enderecoConfirmado: true,
    });
  });
});

describe("projetarLocalizacao — combinações incompatíveis bloqueadas", () => {
  it("bloqueia coordenadas sem declaração positiva", () => {
    expect(projetarLocalizacao(rascunho({ captura: { latitude: 1, longitude: 2 } }))).toEqual({
      ok: false,
      pendencias: ["DECLARACAO_NECESSARIA"],
    });
  });

  it("bloqueia coordenadas com declaração false, mesmo com endereço confirmado", () => {
    const projecao = projetarLocalizacao(
      rascunho({ dispositivoNoLocal: false, captura: { latitude: 1, longitude: 2 }, endereco: manualConfirmado() }),
    );

    expect(projecao).toEqual({ ok: false, pendencias: ["DECLARACAO_NECESSARIA"] });
  });

  it("bloqueia endereço não confirmado em vez de enviá-lo silenciosamente", () => {
    const projecao = projetarLocalizacao(
      rascunho({
        dispositivoNoLocal: true,
        captura: { latitude: 1, longitude: 2 },
        endereco: editarEndereco(ENDERECO_VAZIO, ENDERECO_MANUAL),
      }),
    );

    expect(projecao).toEqual({ ok: false, pendencias: ["ENDERECO_NAO_CONFIRMADO"] });
  });

  it("bloqueia sugestão aplicada e ainda não confirmada", () => {
    const projecao = projetarLocalizacao(rascunho({ endereco: aplicarSugestao(ALFA) }));

    expect(projecao).toEqual({ ok: false, pendencias: ["ENDERECO_NAO_CONFIRMADO"] });
  });

  it("exige endereço quando não há coordenadas, inclusive com declaração false", () => {
    expect(projetarLocalizacao(rascunho({}))).toEqual({ ok: false, pendencias: ["LOCALIZACAO_INSUFICIENTE"] });
    expect(projetarLocalizacao(rascunho({ dispositivoNoLocal: false }))).toEqual({
      ok: false,
      pendencias: ["LOCALIZACAO_INSUFICIENTE"],
    });
    expect(projetarLocalizacao(rascunho({ dispositivoNoLocal: true }))).toEqual({
      ok: false,
      pendencias: ["LOCALIZACAO_INSUFICIENTE"],
    });
  });

  it("acumula as pendências independentes", () => {
    const projecao = projetarLocalizacao(
      rascunho({ captura: { latitude: 1, longitude: 2 }, endereco: editarEndereco(ENDERECO_VAZIO, "Rua X") }),
    );

    expect(projecao).toEqual({ ok: false, pendencias: ["DECLARACAO_NECESSARIA", "ENDERECO_NAO_CONFIRMADO"] });
  });

  it("omite endereço em branco quando há coordenadas elegíveis", () => {
    const localizacao = projetada(
      rascunho({
        dispositivoNoLocal: true,
        captura: { latitude: 1, longitude: 2 },
        endereco: editarEndereco(ENDERECO_VAZIO, "   "),
      }),
    );

    expect(localizacao).toStrictEqual({
      latitude: 1,
      longitude: 2,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
    });
  });

  it.each([
    ["undefined", undefined],
    ["NaN", Number.NaN],
    ["Infinity", Number.POSITIVE_INFINITY],
    ["negativa", -1],
  ])("omite precisão inválida (%s) sem descartar o par", (_nome, precisaoMetros) => {
    const localizacao = projetada(
      rascunho({
        dispositivoNoLocal: true,
        captura: { latitude: 1, longitude: 2, precisaoMetros: precisaoMetros as number | undefined },
      }),
    );

    expect("precisaoMetros" in localizacao).toBe(false);
    expect(localizacao.latitude).toBe(1);
    expect(localizacao.longitude).toBe(2);
  });

  it("nunca produz combinações que violem as invariantes da REG-01-A", () => {
    const declaracoes = [undefined, true, false];
    const capturas = [undefined, { latitude: 0, longitude: 0, precisaoMetros: 0 }, { latitude: 3, longitude: 4 }];
    const enderecos = [
      ENDERECO_VAZIO,
      editarEndereco(ENDERECO_VAZIO, ENDERECO_MANUAL),
      manualConfirmado(),
      aplicarSugestao(ALFA),
      confirmado(aplicarSugestao(ALFA)),
    ];

    for (const dispositivoNoLocal of declaracoes) {
      for (const captura of capturas) {
        for (const endereco of enderecos) {
          const projecao = projetarLocalizacao({ dispositivoNoLocal, captura, endereco });
          if (!projecao.ok) continue;
          const l = projecao.localizacao;
          const temPar = l.latitude !== undefined && l.longitude !== undefined;
          expect(l.latitude === undefined).toBe(l.longitude === undefined);
          if (l.dispositivoNoLocal === false) {
            expect(temPar || l.precisaoMetros !== undefined || l.origemCoordenadas !== undefined).toBe(false);
            expect(l.enderecoInformado).toBeDefined();
          }
          if (l.origemCoordenadas !== undefined) {
            expect(temPar && l.dispositivoNoLocal === true).toBe(true);
          }
          if (temPar) expect(l.origemCoordenadas).toBe("DISPOSITIVO");
          if (l.precisaoMetros !== undefined) expect(l.origemCoordenadas).toBe("DISPOSITIVO");
          if (l.origemEndereco !== undefined || l.enderecoConfirmado !== undefined) {
            expect(l.enderecoInformado).toBeDefined();
          }
          if (l.enderecoInformado !== undefined) expect(l.enderecoConfirmado).toBe(true);
        }
      }
    }
  });

  it("produz localizações aceitas pelo contrato e pela validação existentes do BFF", () => {
    const localizacao = projetada(
      rascunho({ dispositivoNoLocal: true, captura: { latitude: 0, longitude: 0, precisaoMetros: 0 } }),
    );
    const payload = { descricao: "Ocorrência sintética.", telefoneContato: "+5500000000000", localizacao };

    expect(montarPayloadRegistro(payload)).toEqual({ ok: true, payload });
    expect(validarRegistro(payload)).toEqual([]);
  });

  it("os contratos legados continuam aceitos pela validação existente do BFF", () => {
    const legados = [{ enderecoInformado: "Rua" }, { latitude: 1, longitude: 2 }, { enderecoInformado: "Rua", latitude: 1, longitude: 2 }];
    for (const localizacao of legados) {
      const payload = { descricao: "Ocorrência sintética.", telefoneContato: "+5500000000000", localizacao };
      expect(montarPayloadRegistro(payload).ok).toBe(true);
      expect(validarRegistro(payload)).toEqual([]);
    }
  });
});

describe("Proveniência do endereço", () => {
  it("texto digitado é MANUAL, mesmo quando igual a uma fixture", () => {
    expect(origemDoEndereco(editarEndereco(ENDERECO_VAZIO, ALFA))).toBe("MANUAL");
  });

  it("sugestão aplicada sem alteração é SUGESTAO", () => {
    expect(origemDoEndereco(aplicarSugestao(ALFA))).toBe("SUGESTAO");
  });

  it("sugestão editada é SUGESTAO_CORRIGIDA e volta a SUGESTAO ao retornar ao texto-base", () => {
    const corrigida = editarEndereco(aplicarSugestao(ALFA), "Rua Sintética Alfa, 12");
    expect(origemDoEndereco(corrigida)).toBe("SUGESTAO_CORRIGIDA");

    expect(origemDoEndereco(editarEndereco(corrigida, ALFA))).toBe("SUGESTAO");
  });

  it("aplicar a sugestão substitui o texto manual anterior", () => {
    const aplicada = aplicarSugestao(BETA);

    expect(aplicada.texto).toBe(BETA);
    expect(origemDoEndereco(aplicada)).toBe("SUGESTAO");
    expect(aplicada.confirmacao).toBe("pendente");
  });

  it("informar outro endereço abandona a sugestão, limpa o texto e exige nova confirmação", () => {
    const outro = informarOutroEndereco();
    expect(outro.texto).toBe("");
    expect(outro.proveniencia).toEqual({ tipo: "manual" });
    expect(outro.confirmacao).toBe("pendente");

    expect(origemDoEndereco(editarEndereco(outro, ALFA))).toBe("MANUAL");
  });

  it("endereço em branco não tem origem, mas só a ação explícita abandona a proveniência da sugestão", () => {
    const apagado = editarEndereco(aplicarSugestao(ALFA), "");

    expect(origemDoEndereco(apagado)).toBeUndefined();
    expect(origemDoEndereco(editarEndereco(apagado, "Rua Nova, 1"))).toBe("SUGESTAO_CORRIGIDA");
    expect(origemDoEndereco(editarEndereco(informarOutroEndereco(), "Rua Nova, 1"))).toBe("MANUAL");
  });
});

describe("Confirmação humana", () => {
  it("digitar não confirma", () => {
    expect(editarEndereco(ENDERECO_VAZIO, ENDERECO_MANUAL).confirmacao).toBe("pendente");
  });

  it("aplicar sugestão não confirma", () => {
    expect(aplicarSugestao(ALFA).confirmacao).toBe("pendente");
  });

  it("confirmação explícita marca o texto vigente como confirmado", () => {
    expect(manualConfirmado().confirmacao).toBe("confirmado");
  });

  it("editar após confirmar invalida, e voltar ao texto anterior não restaura a confirmação", () => {
    const alterado = editarEndereco(manualConfirmado(), `${ENDERECO_MANUAL}0`);
    expect(alterado.confirmacao).toBe("invalidada");

    const revertido = editarEndereco(alterado, ENDERECO_MANUAL);
    expect(revertido.confirmacao).toBe("invalidada");
    expect(projetarLocalizacao(rascunho({ endereco: revertido }))).toEqual({
      ok: false,
      pendencias: ["ENDERECO_NAO_CONFIRMADO"],
    });
  });

  it("sugestão corrigida que retorna ao texto-base não recupera a confirmação", () => {
    const aceita = confirmado(aplicarSugestao(ALFA));
    const revertida = editarEndereco(editarEndereco(aceita, "Rua"), ALFA);

    expect(origemDoEndereco(revertida)).toBe("SUGESTAO");
    expect(revertida.confirmacao).toBe("invalidada");
  });

  it("apagar o endereço remove a confirmação", () => {
    expect(editarEndereco(manualConfirmado(), "").confirmacao).toBe("pendente");
  });

  it.each([
    ["vazio", "", "SEM_TEXTO"],
    ["em branco", " \t ", "SEM_TEXTO"],
    ["com U+0000", "Rua\u0000X", "FORMATO_INVALIDO"],
    ["acima de 500 pontos de código", "😀".repeat(501), "TAMANHO_EXCEDIDO"],
  ])("recusa confirmar texto %s", (_nome, texto, problema) => {
    const resultado = confirmarEndereco(editarEndereco(ENDERECO_VAZIO, texto));

    expect(resultado).toEqual({ ok: false, problema });
  });

  it("aceita confirmar texto com exatamente 500 pontos de código", () => {
    expect(confirmarEndereco(editarEndereco(ENDERECO_VAZIO, "😀".repeat(500))).ok).toBe(true);
  });
});

describe("Mudança de declaração e nova captura", () => {
  it("declarar fora do local descarta captura e pede nova conferência do endereço preservado", () => {
    const proximo = declararDispositivo(
      rascunho({
        dispositivoNoLocal: true,
        captura: { latitude: 1, longitude: 2, precisaoMetros: 5 },
        endereco: manualConfirmado(),
      }),
      false,
    );

    expect(proximo.dispositivoNoLocal).toBe(false);
    expect(proximo.captura).toBeUndefined();
    expect(proximo.endereco.texto).toBe(ENDERECO_MANUAL);
    expect(proximo.endereco.confirmacao).toBe("invalidada");
  });

  it("declarar no local preserva o endereço e a confirmação, sem inventar captura", () => {
    const proximo = declararDispositivo(rascunho({ dispositivoNoLocal: false, endereco: manualConfirmado() }), true);

    expect(proximo.dispositivoNoLocal).toBe(true);
    expect(proximo.captura).toBeUndefined();
    expect(proximo.endereco.confirmacao).toBe("confirmado");
  });

  it("declarar no local mantém a captura já obtida sem declaração", () => {
    const captura = { latitude: 1, longitude: 2 };
    const proximo = declararDispositivo(rascunho({ captura }), true);

    expect(proximo.captura).toBe(captura);
  });

  it("nova captura invalida a confirmação de um endereço vindo de sugestão", () => {
    const revisado = revisarAposNovaCaptura(confirmado(aplicarSugestao(ALFA)));

    expect(revisado.texto).toBe(ALFA);
    expect(origemDoEndereco(revisado)).toBe("SUGESTAO");
    expect(revisado.confirmacao).toBe("invalidada");
  });

  it("nova captura preserva a confirmação de um endereço manual", () => {
    const manual = manualConfirmado();

    expect(revisarAposNovaCaptura(manual)).toBe(manual);
  });
});

describe("Projeção bruta para a validação existente", () => {
  it("inclui somente o endereço não vazio e as coordenadas, sem metadados", () => {
    expect(
      localizacaoInformada(
        rascunho({ dispositivoNoLocal: true, captura: { latitude: 0, longitude: 0, precisaoMetros: 3 }, endereco: editarEndereco(ENDERECO_VAZIO, "   ") }),
      ),
    ).toStrictEqual({ latitude: 0, longitude: 0 });
    expect(localizacaoInformada(rascunho({ endereco: editarEndereco(ENDERECO_VAZIO, "Rua") }))).toStrictEqual({
      enderecoInformado: "Rua",
    });
  });
});

describe("precisaoValida", () => {
  it.each([
    [0, true],
    [12.5, true],
    [-0.1, false],
    [Number.NaN, false],
    [Number.POSITIVE_INFINITY, false],
    ["10", false],
    [null, false],
    [undefined, false],
  ])("%s → %s", (valor, esperado) => {
    expect(precisaoValida(valor)).toBe(esperado);
  });
});

describe("Endereço vindo de sugestão de captura anterior", () => {
  it("nova captura marca a sugestão pendente como de captura anterior, preservando texto, base e origem", () => {
    const aplicada = aplicarSugestao(ALFA);
    expect(enderecoDeCapturaAnterior(aplicada)).toBe(false);

    const revisado = revisarAposNovaCaptura(aplicada);

    expect(enderecoDeCapturaAnterior(revisado)).toBe(true);
    expect(revisado.texto).toBe(ALFA);
    expect(revisado.proveniencia).toMatchObject({ tipo: "sugestao", base: ALFA });
    expect(origemDoEndereco(revisado)).toBe("SUGESTAO");
    expect(revisado.confirmacao).toBe("pendente");
  });

  it("nova captura marca a sugestão confirmada e invalida a confirmação", () => {
    const revisado = revisarAposNovaCaptura(confirmado(aplicarSugestao(ALFA)));

    expect(enderecoDeCapturaAnterior(revisado)).toBe(true);
    expect(revisado.confirmacao).toBe("invalidada");
    expect(projetarLocalizacao(rascunho({ endereco: revisado }))).toEqual({
      ok: false,
      pendencias: ["ENDERECO_NAO_CONFIRMADO"],
    });
  });

  it("a correção do texto preserva a indicação até a confirmação", () => {
    const corrigido = editarEndereco(revisarAposNovaCaptura(aplicarSugestao(ALFA)), "Rua Sintética Alfa, 12");

    expect(enderecoDeCapturaAnterior(corrigido)).toBe(true);
    expect(origemDoEndereco(corrigido)).toBe("SUGESTAO_CORRIGIDA");
  });

  it("confirmar o endereço conferido remove a indicação e preserva a proveniência", () => {
    const conferido = confirmado(revisarAposNovaCaptura(confirmado(aplicarSugestao(ALFA))));

    expect(enderecoDeCapturaAnterior(conferido)).toBe(false);
    expect(conferido.confirmacao).toBe("confirmado");
    expect(projetada(rascunho({ endereco: conferido }))).toStrictEqual({
      enderecoInformado: ALFA,
      origemEndereco: "SUGESTAO",
      enderecoConfirmado: true,
    });
  });

  it("aplicar nova sugestão e informar outro endereço removem a associação antiga", () => {
    const anterior = revisarAposNovaCaptura(aplicarSugestao(ALFA));

    expect(enderecoDeCapturaAnterior(aplicarSugestao(BETA))).toBe(false);
    expect(enderecoDeCapturaAnterior(editarEndereco(informarOutroEndereco(), ALFA))).toBe(false);
    expect(enderecoDeCapturaAnterior(anterior)).toBe(true);
  });

  it("endereço manual e endereço em branco nunca são indicados como de captura anterior", () => {
    expect(enderecoDeCapturaAnterior(revisarAposNovaCaptura(manualConfirmado()))).toBe(false);
    expect(enderecoDeCapturaAnterior(editarEndereco(revisarAposNovaCaptura(aplicarSugestao(ALFA)), ""))).toBe(false);
  });
});
