import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

import { describe, expect, it } from "vitest";

import manifest from "../src/app/manifest";

const DIRETORIO_PUBLIC = fileURLToPath(new URL("../public", import.meta.url));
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
      expect(definicao.theme_color).toBe("#0b57d0");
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
