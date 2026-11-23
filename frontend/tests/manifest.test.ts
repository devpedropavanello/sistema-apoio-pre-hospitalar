import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

import { describe, expect, it } from "vitest";

import manifest from "../src/app/manifest";
import { lerPng, type ImagemPng, type Pixel } from "./helpers/png";

const DIRETORIO_PUBLIC = fileURLToPath(new URL("../public", import.meta.url));
const DIRETORIO_APP = fileURLToPath(new URL("../src/app", import.meta.url));
const ASSINATURA_PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const TIPOS_DE_COR_PNG_VALIDOS = [0, 2, 3, 4, 6];
const PROFUNDIDADES_PNG_VALIDAS = [1, 2, 4, 8, 16];

const ICONES_ESPERADOS = [
  { src: "/icons/icon-192.png", sizes: "192x192", type: "image/png", purpose: "any", lado: 192 },
  { src: "/icons/icon-512.png", sizes: "512x512", type: "image/png", purpose: "any", lado: 512 },
  { src: "/icons/icon-maskable-512.png", sizes: "512x512", type: "image/png", purpose: "maskable", lado: 512 },
] as const;

const definicao = manifest();

function lerCabecalhoPng(src: string) {
  const bytes = readFileSync(join(DIRETORIO_PUBLIC, src));
  return {
    bytes,
    assinatura: bytes.subarray(0, 8),
    tipoPrimeiroBloco: bytes.subarray(12, 16).toString("ascii"),
    largura: bytes.readUInt32BE(16),
    altura: bytes.readUInt32BE(20),
    profundidadeDeBits: bytes.readUInt8(24),
    tipoDeCor: bytes.readUInt8(25),
    tipoUltimoBloco: bytes.subarray(bytes.length - 8, bytes.length - 4).toString("ascii"),
  };
}

describe("manifesto da PWA", () => {
  describe("identificação", () => {
    it("declara nome e nome curto aprovados", () => {
      expect(definicao.name).toBe("Apoio Pré-Hospitalar — Protótipo Acadêmico");
      expect(definicao.short_name).toBe("APH Acad.");
    });

    it("identifica a natureza acadêmica no nome e na descrição", () => {
      expect(definicao.name).toMatch(/protótipo acadêmico/i);
      expect(definicao.description).toMatch(/acadêmico/i);
    });

    it("informa que é necessária conexão com o servidor para registrar uma ocorrência", () => {
      expect(definicao.description).toMatch(/conexão com o servidor/i);
      expect(definicao.description).toMatch(/registrar uma ocorrência/i);
    });

    it("não promete funcionamento offline", () => {
      expect(definicao.description).not.toMatch(/offline|sem internet|sem conexão/i);
    });

    it("não sugere integração operacional real", () => {
      expect(definicao.description).toMatch(/sem integração operacional com o samu/i);
    });
  });

  describe("escopo de instalação", () => {
    it("usa a raiz como id, start_url e scope", () => {
      expect(definicao.id).toBe("/");
      expect(definicao.start_url).toBe("/");
      expect(definicao.scope).toBe("/");
    });

    it("declara idioma pt-BR e exibição standalone", () => {
      expect(definicao.lang).toBe("pt-BR");
      expect(definicao.display).toBe("standalone");
    });

    it("não prefere aplicativos relacionados", () => {
      expect(definicao.prefer_related_applications).toBe(false);
    });

    it("declara as cores do tema e do fundo", () => {
      expect(definicao.theme_color).toBe("#B91C1C");
      expect(definicao.background_color).toBe("#ffffff");
    });
  });

  describe("ícones", () => {
    it("declara exatamente os três ícones aprovados", () => {
      expect(definicao.icons).toHaveLength(ICONES_ESPERADOS.length);
    });

    it.each(ICONES_ESPERADOS)("declara $src com tamanho, tipo e purpose corretos", (esperado) => {
      const icone = definicao.icons?.find((candidato) => candidato.src === esperado.src);

      expect(icone).toEqual({
        src: esperado.src,
        sizes: esperado.sizes,
        type: esperado.type,
        purpose: esperado.purpose,
      });
    });

    it("usa somente caminhos locais absolutos na origem", () => {
      const caminhos = [
        definicao.id,
        definicao.start_url,
        definicao.scope,
        ...(definicao.icons ?? []).map((icone) => icone.src),
      ];

      for (const caminho of caminhos) {
        expect(caminho).toMatch(/^\/(?!\/)/);
        expect(caminho).not.toMatch(/^[a-z][a-z0-9+.-]*:/i);
      }
    });

    it("não referencia backend nem URLs externas em nenhum valor", () => {
      const serializado = JSON.stringify(definicao);

      expect(serializado).not.toMatch(/https?:\/\//i);
      expect(serializado).not.toMatch(/localhost|127\.0\.0\.1|8080|\/api\//i);
    });
  });

  describe("ausência de Service Worker", () => {
    it("não declara chaves de Service Worker nem de recursos offline no manifesto", () => {
      const chaves = Object.keys(definicao).map((chave) => chave.toLowerCase());

      expect(chaves.filter((chave) => /service.?worker|serviceworker|offline|sync|share_target|protocol_handlers|file_handlers/.test(chave))).toEqual([]);
    });

    it("não publica arquivo de Service Worker em public", () => {
      for (const nome of ["sw.js", "service-worker.js", "serviceworker.js", "workbox-sw.js"]) {
        expect(existsSync(join(DIRETORIO_PUBLIC, nome))).toBe(false);
      }
    });
  });
});

describe("recursos PNG declarados no manifesto", () => {
  it.each(ICONES_ESPERADOS)("$src existe e possui assinatura PNG", ({ src }) => {
    expect(existsSync(join(DIRETORIO_PUBLIC, src))).toBe(true);
    expect(lerCabecalhoPng(src).assinatura.equals(ASSINATURA_PNG)).toBe(true);
  });

  it.each(ICONES_ESPERADOS)("$src possui dimensões iguais às declaradas", ({ src, sizes, lado }) => {
    const { largura, altura } = lerCabecalhoPng(src);

    expect(`${largura}x${altura}`).toBe(sizes);
    expect(largura).toBe(lado);
    expect(altura).toBe(lado);
  });

  it.each(ICONES_ESPERADOS)("$src possui estrutura PNG válida", ({ src }) => {
    const cabecalho = lerCabecalhoPng(src);

    expect(cabecalho.tipoPrimeiroBloco).toBe("IHDR");
    expect(PROFUNDIDADES_PNG_VALIDAS).toContain(cabecalho.profundidadeDeBits);
    expect(TIPOS_DE_COR_PNG_VALIDOS).toContain(cabecalho.tipoDeCor);
    expect(cabecalho.tipoUltimoBloco).toBe("IEND");
  });

  it("os ícones declarados no manifesto correspondem aos arquivos verificados", () => {
    const declarados = (definicao.icons ?? []).map((icone) => icone.src).sort();

    expect(declarados).toEqual(ICONES_ESPERADOS.map(({ src }) => src).sort());
  });
});

type IconeDeIdentidade = {
  readonly nome: string;
  readonly caminho: string;
  readonly lado: number;
  readonly opaco: boolean;
  readonly detalhado: boolean;
  readonly regiaoDaCarroceria: readonly [esquerda: number, topo: number, direita: number, base: number];
};

const REGIAO_DA_CARROCERIA_NO_QUADRADO = [0.259, 0.325, 0.474, 0.525] as const;
const REGIAO_DA_CARROCERIA_NO_MASKABLE = [0.319, 0.368, 0.48, 0.519] as const;
const RAIO_DA_ZONA_SEGURA = 0.4;

const ICONES_DE_IDENTIDADE: readonly IconeDeIdentidade[] = [
  {
    nome: "icon-192",
    caminho: join(DIRETORIO_PUBLIC, "icons/icon-192.png"),
    lado: 192,
    opaco: false,
    detalhado: true,
    regiaoDaCarroceria: REGIAO_DA_CARROCERIA_NO_QUADRADO,
  },
  {
    nome: "icon-512",
    caminho: join(DIRETORIO_PUBLIC, "icons/icon-512.png"),
    lado: 512,
    opaco: false,
    detalhado: true,
    regiaoDaCarroceria: REGIAO_DA_CARROCERIA_NO_QUADRADO,
  },
  {
    nome: "icon-maskable-512",
    caminho: join(DIRETORIO_PUBLIC, "icons/icon-maskable-512.png"),
    lado: 512,
    opaco: true,
    detalhado: true,
    regiaoDaCarroceria: REGIAO_DA_CARROCERIA_NO_MASKABLE,
  },
  {
    nome: "apple-icon",
    caminho: join(DIRETORIO_APP, "apple-icon.png"),
    lado: 180,
    opaco: true,
    detalhado: true,
    regiaoDaCarroceria: REGIAO_DA_CARROCERIA_NO_QUADRADO,
  },
  {
    nome: "favicon icon.png",
    caminho: join(DIRETORIO_APP, "icon.png"),
    lado: 64,
    opaco: false,
    detalhado: false,
    regiaoDaCarroceria: REGIAO_DA_CARROCERIA_NO_QUADRADO,
  },
];

const ICONES_OPACOS = ICONES_DE_IDENTIDADE.filter((icone) => icone.opaco);
const ICONES_TRANSPARENTES = ICONES_DE_IDENTIDADE.filter((icone) => !icone.opaco);
const ICONES_DETALHADOS = ICONES_DE_IDENTIDADE.filter((icone) => icone.detalhado);

function claro([vermelho, verde, azul, alfa]: Pixel) {
  return alfa === 255 && vermelho > 150 && verde > 150 && azul > 150;
}

function vermelhoDaIdentidade([vermelho, verde, , alfa]: Pixel) {
  return alfa === 255 && vermelho - verde > 100;
}

function azulado([vermelho, , azul, alfa]: Pixel) {
  return alfa > 0 && azul > vermelho + 30;
}

function coordenadas(imagem: ImagemPng) {
  const lista: { x: number; y: number; pixel: Pixel }[] = [];
  for (let y = 0; y < imagem.altura; y++) {
    for (let x = 0; x < imagem.largura; x++) {
      lista.push({ x, y, pixel: imagem.pixel(x, y) });
    }
  }
  return lista;
}

function limitesDoConteudoClaro(imagem: ImagemPng) {
  const claros = coordenadas(imagem).filter(({ pixel }) => claro(pixel));
  return {
    claros,
    esquerda: Math.min(...claros.map(({ x }) => x)),
    direita: Math.max(...claros.map(({ x }) => x)),
    topo: Math.min(...claros.map(({ y }) => y)),
    base: Math.max(...claros.map(({ y }) => y)),
  };
}

function borda(imagem: ImagemPng) {
  return coordenadas(imagem).filter(
    ({ x, y }) => x === 0 || y === 0 || x === imagem.largura - 1 || y === imagem.altura - 1,
  );
}

describe("identidade visual instalável", () => {
  it("não publica mais o monograma azul em SVG como favicon", () => {
    expect(existsSync(join(DIRETORIO_APP, "icon.svg"))).toBe(false);
  });

  it.each(ICONES_DE_IDENTIDADE)("$nome é um PNG quadrado com as dimensões esperadas", ({ caminho, lado }) => {
    const imagem = lerPng(caminho);

    expect(imagem.largura).toBe(lado);
    expect(imagem.altura).toBe(lado);
  });

  it.each(ICONES_DE_IDENTIDADE)("$nome não contém o azul da identidade anterior", ({ caminho }) => {
    expect(coordenadas(lerPng(caminho)).filter(({ pixel }) => azulado(pixel))).toEqual([]);
  });

  it.each(ICONES_OPACOS)("$nome é opaco, sem canal alfa", ({ caminho }) => {
    const imagem = lerPng(caminho);

    expect(imagem.possuiAlfa).toBe(false);
  });

  it.each(ICONES_OPACOS)("$nome estende o vermelho até todas as bordas, sem moldura clara", ({ caminho }) => {
    const pixelsForaDoVermelho = borda(lerPng(caminho)).filter(({ pixel }) => !vermelhoDaIdentidade(pixel));

    expect(pixelsForaDoVermelho).toEqual([]);
  });

  it.each(ICONES_TRANSPARENTES)("$nome tem cantos transparentes e centro opaco", ({ caminho }) => {
    const imagem = lerPng(caminho);
    const ultimo = imagem.largura - 1;

    expect(imagem.possuiAlfa).toBe(true);
    const cantos: readonly (readonly [number, number])[] = [[0, 0], [ultimo, 0], [0, ultimo], [ultimo, ultimo]];
    for (const [x, y] of cantos) {
      expect(imagem.pixel(x, y)[3]).toBe(0);
    }
    expect(imagem.pixel(imagem.largura / 2, imagem.altura / 2)[3]).toBe(255);
  });

  it.each(ICONES_TRANSPARENTES)("$nome não forma halo claro nas bordas semitransparentes", ({ caminho }) => {
    const halo = coordenadas(lerPng(caminho)).filter(
      ({ pixel: [, verde, , alfa] }) => alfa > 0 && alfa < 255 && verde > 120,
    );

    expect(halo).toEqual([]);
  });

  it("o maskable mantém ambulância, sinalizador e ECG dentro da zona segura de 40%", () => {
    const imagem = lerPng(join(DIRETORIO_PUBLIC, "icons/icon-maskable-512.png"));
    const centro = imagem.largura / 2;
    const { claros } = limitesDoConteudoClaro(imagem);
    const raioMaximo = Math.max(...claros.map(({ x, y }) => Math.hypot(x + 0.5 - centro, y + 0.5 - centro)));

    expect(claros.length).toBeGreaterThan(0);
    expect(raioMaximo / imagem.largura).toBeLessThanOrEqual(RAIO_DA_ZONA_SEGURA);
  });

  it.each(ICONES_DETALHADOS)("$nome preserva o sinalizador acima da ambulância", ({ caminho }) => {
    const imagem = lerPng(caminho);
    const { claros, esquerda, direita, topo, base } = limitesDoConteudoClaro(imagem);
    const faixaSuperior = claros.filter(({ y }) => y < topo + 0.1 * (base - topo));

    expect((direita - esquerda) / imagem.largura).toBeGreaterThan(0.5);
    expect(Math.min(...faixaSuperior.map(({ x }) => x)) / imagem.largura).toBeGreaterThan(0.4);
    expect(Math.max(...faixaSuperior.map(({ x }) => x)) / imagem.largura).toBeLessThan(0.75);
  });

  it.each(ICONES_DETALHADOS)("$nome preserva a linha ECG sob a ambulância", ({ caminho }) => {
    const imagem = lerPng(caminho);
    const { esquerda, direita, topo, base } = limitesDoConteudoClaro(imagem);
    let maiorSequenciaClara = 0;
    for (let y = Math.floor(base - 0.25 * (base - topo)); y <= base; y++) {
      let sequencia = 0;
      for (let x = 0; x < imagem.largura; x++) {
        sequencia = claro(imagem.pixel(x, y)) ? sequencia + 1 : 0;
        maiorSequenciaClara = Math.max(maiorSequenciaClara, sequencia);
      }
    }

    expect(maiorSequenciaClara / (direita - esquerda)).toBeGreaterThan(0.2);
  });

  it.each(ICONES_DETALHADOS)("$nome neutraliza a cruz vermelha da carroceria", ({ caminho, regiaoDaCarroceria }) => {
    const imagem = lerPng(caminho);
    const emPixels = (fracao: number) => Math.round(fracao * imagem.largura);
    const [esquerda, topo, direita, base] = [
      emPixels(regiaoDaCarroceria[0]),
      emPixels(regiaoDaCarroceria[1]),
      emPixels(regiaoDaCarroceria[2]),
      emPixels(regiaoDaCarroceria[3]),
    ] as const;
    let vermelhos = 0;
    for (let y = topo; y < base; y++) {
      for (let x = esquerda; x < direita; x++) {
        vermelhos += vermelhoDaIdentidade(imagem.pixel(x, y)) ? 1 : 0;
      }
    }

    expect(vermelhos / ((direita - esquerda) * (base - topo))).toBeLessThan(0.25);
  });
});
