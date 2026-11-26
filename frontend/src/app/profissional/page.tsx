import type { Metadata } from "next";

import { AreaProfissional } from "../../features/profissional/area-profissional";
import estilos from "../../features/profissional/entrada-profissional.module.css";

export const metadata: Metadata = {
  title: "Área profissional",
};

export default function PaginaProfissional() {
  return (
    <AreaProfissional
      apresentacao={
        <div className={estilos.institucional}>
          <p className={estilos.avisoAcademico} role="note">
            <svg
              className={estilos.pictogramaAviso}
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth={2}
              strokeLinecap="round"
              aria-hidden="true"
              focusable="false"
            >
              <circle cx="12" cy="12" r="9" />
              <path d="M12 11v5.5M12 7.5h.01" />
            </svg>
            <span>
              Protótipo acadêmico, sem integração operacional com o SAMU e sem homologação com o provedor de identidade
              institucional. Use somente dados sintéticos; não utilize esta área em atendimentos reais.
            </span>
          </p>
          <p className={estilos.restricao}>
            <svg
              className={estilos.pictogramaRestricao}
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth={2}
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
              focusable="false"
            >
              <path d="M12 3 5 6v5.5c0 4.3 2.9 7.8 7 9.5 4.1-1.7 7-5.2 7-9.5V6z" />
              <rect x="9" y="10.5" width="6" height="5" rx="1" />
              <path d="M10.25 10.5V9a1.75 1.75 0 0 1 3.5 0v1.5" />
            </svg>
            Uso restrito a profissionais autorizados.
          </p>
        </div>
      }
    />
  );
}
