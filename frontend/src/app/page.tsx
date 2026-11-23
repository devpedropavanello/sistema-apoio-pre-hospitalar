import { RegistrarOcorrenciaForm } from "../features/ocorrencias/registrar-ocorrencia-form";

export default function PaginaInicial() {
  return (
    <div className="publico">
      <header className="publicoCabecalho">
        <div className="publicoCabecalhoConteudo">
          <p className="publicoMarca">Apoio Pré-Hospitalar</p>
          <p className="publicoSubtitulo">Protótipo acadêmico</p>
        </div>
      </header>
      <main className="pagina publicoPagina">
        <h1>Registro de ocorrências</h1>
        <p className="aviso publicoAviso" role="note">
          Este sistema é um protótipo acadêmico e não possui integração operacional com o SAMU. Não o utilize
          em emergências reais: em caso de urgência, ligue 192.
        </p>
        <RegistrarOcorrenciaForm />
      </main>
    </div>
  );
}
