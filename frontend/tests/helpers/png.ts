import { readFileSync } from "node:fs";
import { inflateSync } from "node:zlib";

const ASSINATURA_PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const TIPO_DE_COR_RGB = 2;
const TIPO_DE_COR_RGBA = 6;

export type Pixel = readonly [vermelho: number, verde: number, azul: number, alfa: number];

export type ImagemPng = {
  readonly largura: number;
  readonly altura: number;
  readonly tipoDeCor: number;
  readonly possuiAlfa: boolean;
  pixel(x: number, y: number): Pixel;
};

function paeth(esquerda: number, acima: number, diagonal: number) {
  const estimativa = esquerda + acima - diagonal;
  const distanciaEsquerda = Math.abs(estimativa - esquerda);
  const distanciaAcima = Math.abs(estimativa - acima);
  const distanciaDiagonal = Math.abs(estimativa - diagonal);
  if (distanciaEsquerda <= distanciaAcima && distanciaEsquerda <= distanciaDiagonal) {
    return esquerda;
  }
  return distanciaAcima <= distanciaDiagonal ? acima : diagonal;
}

function desfazerFiltros(brutos: Buffer, largura: number, altura: number, canais: number) {
  const passo = largura * canais;
  const pixels = Buffer.alloc(altura * passo);
  for (let linha = 0; linha < altura; linha++) {
    const filtro = brutos.readUInt8(linha * (passo + 1));
    const origem = linha * (passo + 1) + 1;
    const destino = linha * passo;
    for (let i = 0; i < passo; i++) {
      const valor = brutos.readUInt8(origem + i);
      const esquerda = i >= canais ? pixels.readUInt8(destino + i - canais) : 0;
      const acima = linha > 0 ? pixels.readUInt8(destino - passo + i) : 0;
      const diagonal = linha > 0 && i >= canais ? pixels.readUInt8(destino - passo + i - canais) : 0;
      let reconstruido: number;
      switch (filtro) {
        case 0:
          reconstruido = valor;
          break;
        case 1:
          reconstruido = valor + esquerda;
          break;
        case 2:
          reconstruido = valor + acima;
          break;
        case 3:
          reconstruido = valor + Math.floor((esquerda + acima) / 2);
          break;
        case 4:
          reconstruido = valor + paeth(esquerda, acima, diagonal);
          break;
        default:
          throw new Error(`Filtro PNG não suportado: ${filtro}`);
      }
      pixels[destino + i] = reconstruido & 0xff;
    }
  }
  return pixels;
}

export function lerPng(caminho: string): ImagemPng {
  const bytes = readFileSync(caminho);
  if (!bytes.subarray(0, 8).equals(ASSINATURA_PNG)) {
    throw new Error(`Assinatura PNG ausente: ${caminho}`);
  }

  let largura = 0;
  let altura = 0;
  let profundidade = 0;
  let tipoDeCor = 0;
  let entrelacamento = 0;
  const blocosDeDados: Buffer[] = [];
  for (let deslocamento = 8; deslocamento < bytes.length; ) {
    const tamanho = bytes.readUInt32BE(deslocamento);
    const tipo = bytes.toString("ascii", deslocamento + 4, deslocamento + 8);
    const dados = bytes.subarray(deslocamento + 8, deslocamento + 8 + tamanho);
    if (tipo === "IHDR") {
      largura = dados.readUInt32BE(0);
      altura = dados.readUInt32BE(4);
      profundidade = dados.readUInt8(8);
      tipoDeCor = dados.readUInt8(9);
      entrelacamento = dados.readUInt8(12);
    } else if (tipo === "IDAT") {
      blocosDeDados.push(dados);
    } else if (tipo === "IEND") {
      break;
    }
    deslocamento += tamanho + 12;
  }

  if (profundidade !== 8 || entrelacamento !== 0 || (tipoDeCor !== TIPO_DE_COR_RGB && tipoDeCor !== TIPO_DE_COR_RGBA)) {
    throw new Error(`Formato PNG fora do escopo dos testes: ${caminho}`);
  }

  const possuiAlfa = tipoDeCor === TIPO_DE_COR_RGBA;
  const canais = possuiAlfa ? 4 : 3;
  const pixels = desfazerFiltros(inflateSync(Buffer.concat(blocosDeDados)), largura, altura, canais);

  return {
    largura,
    altura,
    tipoDeCor,
    possuiAlfa,
    pixel(x, y) {
      const indice = (y * largura + x) * canais;
      return [
        pixels.readUInt8(indice),
        pixels.readUInt8(indice + 1),
        pixels.readUInt8(indice + 2),
        possuiAlfa ? pixels.readUInt8(indice + 3) : 255,
      ];
    },
  };
}
