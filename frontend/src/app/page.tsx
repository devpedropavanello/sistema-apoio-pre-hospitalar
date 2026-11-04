import { RegistrarOcorrenciaForm } from "../features/ocorrencias/registrar-ocorrencia-form";

export default function PaginaInicial() {
  return (
    <main className="pagina">
      <h1>Registro de ocorrências</h1>
      <p className="aviso" role="note">
        Este sistema é um protótipo acadêmico e não possui integração operacional com o SAMU. Não o utilize
        em emergências reais: em caso de urgência, ligue 192.
      </p>
      <RegistrarOcorrenciaForm />
    </main>
  );
}
