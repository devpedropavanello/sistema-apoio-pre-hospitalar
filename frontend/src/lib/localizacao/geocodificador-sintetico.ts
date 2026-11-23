type EntradaCatalogo = Readonly<{ latitude: number; longitude: number; endereco: string }>;

const CATALOGO: readonly EntradaCatalogo[] = Object.freeze([
  Object.freeze({ latitude: 0, longitude: 0, endereco: "Rua Sintética Alfa, 10" }),
  Object.freeze({ latitude: 12.5, longitude: -45.25, endereco: "Avenida Sintética Beta, 20" }),
]);

export function sugerirEndereco(latitude: number, longitude: number): string | undefined {
  return CATALOGO.find((entrada) => entrada.latitude === latitude && entrada.longitude === longitude)?.endereco;
}
