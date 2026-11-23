import type { ReactNode } from "react";

export type NomeDoIcone =
  | "descricao"
  | "telefone"
  | "localizacao"
  | "microfone"
  | "mira"
  | "confirmacao"
  | "envio"
  | "ambulancia";

const TRACOS: Record<NomeDoIcone, ReactNode> = {
  descricao: (
    <>
      <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z" />
      <path d="M14 3v5h5M9 13h6M9 17h6" />
    </>
  ),
  telefone: (
    <path d="M6.5 3.5h2.8l1.6 4.4-2.2 1.5a11.5 11.5 0 0 0 5.9 5.9l1.5-2.2 4.4 1.6v2.8a2 2 0 0 1-2.2 2A16.5 16.5 0 0 1 4.5 5.7a2 2 0 0 1 2-2.2z" />
  ),
  localizacao: (
    <>
      <path d="M12 21s-6.5-5.8-6.5-11a6.5 6.5 0 0 1 13 0c0 5.2-6.5 11-6.5 11z" />
      <circle cx="12" cy="10" r="2.4" />
    </>
  ),
  microfone: (
    <>
      <rect x="9" y="3" width="6" height="11" rx="3" />
      <path d="M5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21M9 21h6" />
    </>
  ),
  mira: (
    <>
      <circle cx="12" cy="12" r="6.5" />
      <circle cx="12" cy="12" r="1.5" />
      <path d="M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3" />
    </>
  ),
  confirmacao: <path d="M5 12.5l4.5 4.5L19 7.5" />,
  envio: <path d="M21 3L3 10.4l7 3.1L13.6 21zM21 3L10 13.5" />,
  ambulancia: (
    <>
      <path d="M5.7 18H4a1 1 0 0 1-1-1V9.5A1.5 1.5 0 0 1 4.5 8H14v10M9.3 18h5.4M14 10.5h3.4l3.6 4V17a1 1 0 0 1-1 1h-1.7" />
      <path d="M10.5 8V7a2 2 0 0 1 4 0v1M12.5 2v1.2M8.6 3.1l.9.9M16.4 3.1l-.9.9M3 13.5h17.5" />
      <circle cx="7.5" cy="18" r="1.8" />
      <circle cx="16.5" cy="18" r="1.8" />
    </>
  ),
};

type Props = {
  readonly nome: NomeDoIcone;
  readonly className?: string;
};

export function IconePublico({ nome, className }: Props) {
  return (
    <svg
      className={className}
      viewBox="0 0 24 24"
      width="24"
      height="24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      {TRACOS[nome]}
    </svg>
  );
}
