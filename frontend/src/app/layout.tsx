import type { Metadata, Viewport } from "next";
import type { ReactNode } from "react";

import "./globals.css";

export const metadata: Metadata = {
  title: "Registro de ocorrências",
  description: "Protótipo acadêmico de apoio à triagem pré-hospitalar, sem integração operacional com o SAMU.",
  applicationName: "Apoio Pré-Hospitalar — Protótipo Acadêmico",
};

export const viewport: Viewport = {
  themeColor: "#0b57d0",
};

export default function RootLayout({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <html lang="pt-BR">
      <body>{children}</body>
    </html>
  );
}
