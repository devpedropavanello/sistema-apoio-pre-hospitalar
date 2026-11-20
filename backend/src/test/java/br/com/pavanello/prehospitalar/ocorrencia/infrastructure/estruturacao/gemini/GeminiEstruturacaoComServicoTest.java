package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.EstruturarRelatoCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AchadoExtraido;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AlvoPendencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PendenciaExtracao;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TrechoEvidencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.EstruturarRelatoService;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiEstruturacaoComServicoTest {

    private static final String CHAVE = "chave-ficticia-gemini-0001";
    private static final String RELATO = "Homem caiu da moto 🚑 e está sangrando muito da perna. "
            + "Disse que não tem falta de ar. Depois falou que está sem ar. Não sei se desmaiou.";
    private static final Instant INSTANTE = Instant.parse("2026-02-10T15:30:00.123456789Z");

    private static final String CANDIDATOS_DO_CONTRATO = """
            {"queixaPrincipal":{"estado":"INFORMADO","citacoes":["caiu da moto"]},
             "achados":[
              {"codigo":"DIFICULDADE_RESPIRATORIA","estado":"NEGADO_EXPLICITAMENTE","citacoes":["não tem falta de ar"]},
              {"codigo":"DIFICULDADE_RESPIRATORIA","estado":"AFIRMADO","citacoes":["está sem ar"]},
              {"codigo":"SANGRAMENTO","estado":"AFIRMADO","citacoes":["sangrando muito da perna"]},
              {"codigo":"ALTERACAO_RESPONSIVIDADE","estado":"DESCONHECIDO","citacoes":["Não sei se desmaiou"]}],
             "ambiguidades":[]}""";

    private GeminiServidorDeTeste servidor;
    private GeminiEstruturacaoAdapter adaptador;
    private EstruturarRelatoService servico;

    @BeforeEach
    void preparar() {
        servidor = new GeminiServidorDeTeste();
        adaptador = new GeminiEstruturacaoAdapter(new GeminiEstruturacaoProperties(
                true, CHAVE, GeminiServidorDeTeste.MODELO_FICTICIO, servidor.endpoint(), "v1",
                Duration.ofSeconds(5), 1024));
        servico = new EstruturarRelatoService(adaptador, Clock.fixed(INSTANTE, ZoneOffset.UTC));
    }

    @AfterEach
    void encerrar() {
        adaptador.close();
        servidor.close();
    }

    private static AchadoExtraido achado(EstruturarRelatoResult resultado, CodigoAchado codigo, EstadoAchado estado) {
        return resultado.achados().stream()
                .filter(item -> item.codigo() == codigo && item.estado() == estado)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void produzOResultadoCanonicoDoContratoComPosicoesEmPontosDeCodigoAtribuidasPelaAplicacao() {
        servidor.responderCandidato(CANDIDATOS_DO_CONTRATO);

        EstruturarRelatoResult resultado = servico.estruturar(new EstruturarRelatoCommand(RELATO));

        assertAll(
                () -> assertEquals(Instant.parse("2026-02-10T15:30:00.123456Z"), resultado.processadoEm()),
                () -> assertEquals(EstadoQueixaPrincipal.INFORMADO, resultado.queixaPrincipal().estado()),
                () -> assertEquals("caiu da moto", resultado.queixaPrincipal().valor()),
                () -> assertEquals(new TrechoEvidencia(6, 18, "caiu da moto"),
                        resultado.queixaPrincipal().evidencias().get(0)),
                () -> assertEquals(new TrechoEvidencia(28, 52, "sangrando muito da perna"),
                        achado(resultado, CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO).evidencias().get(0)),
                () -> assertEquals(new TrechoEvidencia(102, 113, "está sem ar"),
                        achado(resultado, CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.AFIRMADO).evidencias().get(0)),
                () -> assertEquals(new TrechoEvidencia(64, 83, "não tem falta de ar"),
                        achado(resultado, CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE).evidencias().get(0)),
                () -> assertEquals(new TrechoEvidencia(115, 134, "Não sei se desmaiou"),
                        achado(resultado, CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.DESCONHECIDO).evidencias().get(0)));
    }

    @Test
    void conflitoEntreAfirmacaoENegativaEResolvidoPeloCasoDeUsoSemEscolherLado() {
        servidor.responderCandidato(CANDIDATOS_DO_CONTRATO);

        EstruturarRelatoResult resultado = servico.estruturar(new EstruturarRelatoCommand(RELATO));

        List<PendenciaExtracao> pendencias = resultado.pendencias();
        assertAll(
                () -> assertEquals(1, pendencias.size()),
                () -> assertEquals(AlvoPendencia.achado(CodigoAchado.DIFICULDADE_RESPIRATORIA), pendencias.get(0).alvo()),
                () -> assertEquals(MotivoPendencia.CONFLITO, pendencias.get(0).motivo()),
                () -> assertEquals(2, pendencias.get(0).evidencias().size()),
                () -> assertEquals(2, resultado.achados().stream()
                        .filter(item -> item.codigo() == CodigoAchado.DIFICULDADE_RESPIRATORIA)
                        .count()));
    }

    @Test
    void relatoSemAchadosProduzCodigosNaoInformadosPelaAplicacaoSemEvidencias() {
        servidor.responderCandidato(
                "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[]}");

        EstruturarRelatoResult resultado = servico.estruturar(new EstruturarRelatoCommand("Sem informacao relevante."));

        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.NAO_INFORMADO, resultado.queixaPrincipal().estado()),
                () -> assertEquals(3, resultado.achados().size()),
                () -> assertTrue(resultado.achados().stream().allMatch(
                        item -> item.estado() == EstadoAchado.NAO_INFORMADO && item.evidencias().isEmpty())),
                () -> assertTrue(resultado.pendencias().isEmpty()));
    }

    @Test
    void enviaAoFornecedorSomenteOTextoProcessadoEAsPosicoesSeReferemAEle() {
        servidor.responderCandidato(
                "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"caiu da moto\"]},\"achados\":[],\"ambiguidades\":[]}");

        EstruturarRelatoResult resultado = servico.estruturar(new EstruturarRelatoCommand("  \n Homem caiu da moto.  \n"));

        String enviado = JsonMapper.builder().build().readTree(servidor.requisicoes().get(0).corpo())
                .get("contents").get(0).get("parts").get(1).get("text").stringValue();
        assertAll(
                () -> assertEquals("Homem caiu da moto.", enviado),
                () -> assertEquals(new TrechoEvidencia(6, 18, "caiu da moto"),
                        resultado.queixaPrincipal().evidencias().get(0)));
    }

    @Test
    void citacaoInexistenteVindaDoFornecedorEPropagadaComoExtracaoInvalida() {
        servidor.responderCandidato("""
                {"queixaPrincipal":{"estado":"NAO_INFORMADO","citacoes":[]},
                 "achados":[{"codigo":"SANGRAMENTO","estado":"AFIRMADO","citacoes":["texto que nao esta no relato"]}],
                 "ambiguidades":[]}""");

        ExtracaoRelatoInvalidaException erro = assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand(RELATO)));

        assertAll(
                () -> assertEquals("achados[0].citacoes[0]", erro.getCampo()),
                () -> assertEquals(ExtracaoRelatoInvalidaException.CITACAO_INEXISTENTE, erro.getCodigo()));
    }

    @Test
    void citacaoRepetidaNoRelatoExigeTrechoMaiorEEPropagadaComoAmbigua() {
        servidor.responderCandidato("""
                {"queixaPrincipal":{"estado":"NAO_INFORMADO","citacoes":[]},
                 "achados":[{"codigo":"SANGRAMENTO","estado":"AFIRMADO","citacoes":["Sangra"]}],
                 "ambiguidades":[]}""");

        ExtracaoRelatoInvalidaException erro = assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand("Sangra pouco. Sangra mais agora.")));

        assertEquals(ExtracaoRelatoInvalidaException.CITACAO_AMBIGUA, erro.getCodigo());
    }

    @Test
    void estadoInaceitavelDeAchadoEBarradoAntesDoCasoDeUso() {
        servidor.responderCandidato("""
                {"queixaPrincipal":{"estado":"NAO_INFORMADO","citacoes":[]},
                 "achados":[{"codigo":"SANGRAMENTO","estado":"NAO_INFORMADO","citacoes":[]}],
                 "ambiguidades":[]}""");

        ExtracaoRelatoInvalidaException erro = assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand(RELATO)));

        assertEquals(ExtracaoRelatoInvalidaException.ESTADO_NAO_PERMITIDO, erro.getCodigo());
    }

    @Test
    void declaracaoSemEvidenciaEPropagadaPeloCasoDeUsoComoExtracaoInvalida() {
        servidor.responderCandidato("""
                {"queixaPrincipal":{"estado":"NAO_INFORMADO","citacoes":[]},
                 "achados":[{"codigo":"SANGRAMENTO","estado":"AFIRMADO","citacoes":[]}],
                 "ambiguidades":[]}""");

        ExtracaoRelatoInvalidaException erro = assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand(RELATO)));

        assertEquals(ExtracaoRelatoInvalidaException.EVIDENCIA_OBRIGATORIA, erro.getCodigo());
    }

    @Test
    void jsonInvalidoDoFornecedorNaoViraResultadoComTudoNaoInformado() {
        servidor.responderCandidato("nao e json");

        ExtracaoRelatoInvalidaException erro = assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand(RELATO)));

        assertEquals(ExtracaoRelatoInvalidaException.FORMATO_INVALIDO, erro.getCodigo());
    }

    @Test
    void indisponibilidadeDoFornecedorEPropagadaSemAlteracaoENuncaViraResultado() {
        servidor.comportar(GeminiServidorDeTeste.responderJson(503, "{\"error\":{\"message\":\"indisponivel\"}}"));

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand(RELATO)));

        assertAll(
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()),
                () -> assertEquals(FalhaEstruturacaoGemini.Categoria.FORNECEDOR_INDISPONIVEL,
                        ((FalhaEstruturacaoGemini) erro.getCause()).categoria()));
    }

    @Test
    void unicodeInvalidoDoFornecedorNaoViraInterrogacaoNemEvidenciaArtificialNoCasoDeUso() {
        String envelope = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":"
                + "\"{\\\"queixaPrincipal\\\":{\\\"estado\\\":\\\"INFORMADO\\\",\\\"citacoes\\\":[\\\"dor\\ud800 forte\\\"]},"
                + "\\\"achados\\\":[],\\\"ambiguidades\\\":[]}\"}]},\"finishReason\":\"STOP\",\"index\":0}]}";
        servidor.comportar(GeminiServidorDeTeste.responderJson(200, envelope));

        ExtracaoRelatoInvalidaException erro = assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand("Paciente com dor? forte.")));

        assertAll(
                () -> assertEquals(GeminiEstruturacaoAdapter.CAMPO_CANDIDATO, erro.getCampo()),
                () -> assertEquals(ExtracaoRelatoInvalidaException.FORMATO_INVALIDO, erro.getCodigo()),
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()));
    }

    private static byte[] envelopeComCitacaoEBytes(byte[] bytes) {
        String marcador = "@@BYTES-BRUTOS@@";
        String candidato = "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"dor" + marcador
                + " forte\"]},\"achados\":[],\"ambiguidades\":[]}";
        return GeminiServidorDeTeste.comBytesBrutos(GeminiServidorDeTeste.envelope("STOP", candidato), marcador, bytes);
    }

    @Test
    void utf8MalformadoNoEnvelopeNaoViraEvidenciaComU_FFFDExistenteNoRelato() {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, "application/json; charset=UTF-8",
                envelopeComCitacaoEBytes(new byte[] {(byte) 0x80})));

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand("Paciente com dor� forte.")));

        assertAll(
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()),
                () -> assertEquals(FalhaEstruturacaoGemini.Categoria.RESPOSTA_INVALIDA,
                        ((FalhaEstruturacaoGemini) erro.getCause()).categoria()));
    }

    @Test
    void u_FFFDLegitimoNoEnvelopeContinuaGerandoEvidenciaLiteralComPosicoesDaAplicacao() {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, "application/json; charset=UTF-8",
                envelopeComCitacaoEBytes(new byte[] {(byte) 0xEF, (byte) 0xBF, (byte) 0xBD})));

        EstruturarRelatoResult resultado = servico.estruturar(
                new EstruturarRelatoCommand("Paciente com dor� forte."));

        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.INFORMADO, resultado.queixaPrincipal().estado()),
                () -> assertEquals(new TrechoEvidencia(13, 23, "dor� forte"),
                        resultado.queixaPrincipal().evidencias().get(0)));
    }

    @Test
    void indisponibilidadeComRetryAfterZeroEnviaUmUnicoPostEPropagaOStatusAoCasoDeUso() throws Exception {
        servidor.comportar(GeminiServidorDeTeste.responderJsonComCabecalho(503, "{}", "Retry-After", "0"));

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> servico.estruturar(new EstruturarRelatoCommand(RELATO)));
        Thread.sleep(500);

        assertAll(
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()),
                () -> assertEquals(FalhaEstruturacaoGemini.Categoria.FORNECEDOR_INDISPONIVEL,
                        ((FalhaEstruturacaoGemini) erro.getCause()).categoria()));
    }

    @Test
    void entradaInvalidaFalhaAntesDeQualquerChamadaAoFornecedor() {
        assertThrows(RuntimeException.class, () -> servico.estruturar(new EstruturarRelatoCommand("   ")));

        assertEquals(0, servidor.quantidadeDeRequisicoes());
    }
}
