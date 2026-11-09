import type { Metadata } from "next";
import Link from "next/link";

import { AreaProfissional } from "../../features/profissional/area-profissional";
import estilos from "../../features/profissional/area-profissional.module.css";

export const metadata: Metadata = {
  title: "Área profissional",
};

export default function PaginaProfissional() {
  return (
    <>
      <header className={estilos.cabecalho}>
        <nav aria-label="Área pública">
          <Link href="/" className={estilos.linkRetorno}>
            Voltar ao registro público de ocorrências
          </Link>
        </nav>
      </header>
      <main className={`pagina ${estilos.pagina}`}>
        <h1>Área profissional</h1>
        <p className="aviso" role="note">
          Protótipo acadêmico, sem integração operacional com o SAMU e sem homologação com o provedor de identidade
          institucional. Use somente dados sintéticos; não utilize esta área em atendimentos reais.
        </p>
        <p>Após a autenticação, esta área apresenta a listagem das ocorrências registradas no protótipo.</p>
        <AreaProfissional />
      </main>
    </>
  );
}
