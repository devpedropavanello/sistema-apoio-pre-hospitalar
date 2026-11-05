import type { MetadataRoute } from "next";

export default function manifest(): MetadataRoute.Manifest {
  return {
    id: "/",
    name: "Apoio Pré-Hospitalar — Protótipo Acadêmico",
    short_name: "APH Acad.",
    description:
      "Protótipo acadêmico de apoio à triagem pré-hospitalar, sem integração operacional com o SAMU. É necessária conexão com o servidor para registrar uma ocorrência.",
    start_url: "/",
    scope: "/",
    display: "standalone",
    lang: "pt-BR",
    theme_color: "#0b57d0",
    background_color: "#ffffff",
    prefer_related_applications: false,
    icons: [
      { src: "/icons/icon-192.png", sizes: "192x192", type: "image/png", purpose: "any" },
      { src: "/icons/icon-512.png", sizes: "512x512", type: "image/png", purpose: "any" },
      { src: "/icons/icon-maskable-512.png", sizes: "512x512", type: "image/png", purpose: "maskable" },
    ],
  };
}
