import type { Metadata } from "next";

import { AreaProfissional } from "../../features/profissional/area-profissional";

export const metadata: Metadata = {
  title: "Área profissional",
};

export default function PaginaProfissional() {
  return (
    <AreaProfissional
      apresentacao={
        <>
          <h1>Área profissional</h1>
          <p className="aviso" role="note">
            Protótipo acadêmico, sem integração operacional com o SAMU e sem homologação com o provedor de identidade
            institucional. Use somente dados sintéticos; não utilize esta área em atendimentos reais.
          </p>
          <p>Após a autenticação, esta área apresenta a listagem das ocorrências registradas no protótipo.</p>
        </>
      }
    />
  );
}
