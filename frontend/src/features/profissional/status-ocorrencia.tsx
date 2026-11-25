import type { StatusOcorrenciaProfissional } from "../../lib/ocorrencias/tipos";
import { IconePublico } from "../ocorrencias/icone-publico";
import estilos from "./area-profissional.module.css";

const ROTULOS: Record<StatusOcorrenciaProfissional, string> = {
  RECEBIDA: "Recebida",
  AVALIADA: "Avaliada",
};

type Props = {
  readonly status: StatusOcorrenciaProfissional;
};

export function StatusOcorrencia({ status }: Props) {
  return (
    <span className={`${estilos.status} ${status === "AVALIADA" ? estilos.statusAvaliada : estilos.statusRecebida}`}>
      {status === "AVALIADA" ? (
        <IconePublico nome="confirmacao" className={estilos.statusIcone} />
      ) : (
        <span className={estilos.statusPonto} aria-hidden="true" />
      )}
      {ROTULOS[status]}
    </span>
  );
}
