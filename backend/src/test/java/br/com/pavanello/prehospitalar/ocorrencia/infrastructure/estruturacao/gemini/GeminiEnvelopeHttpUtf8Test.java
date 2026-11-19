package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini.FalhaEstruturacaoGemini.Categoria;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GeminiEnvelopeHttpUtf8Test {

    private static final String CHAVE = "chave-ficticia-gemini-0001";
    private static final String RELATO = "Paciente com dor forte e sangramento no braço.";
    private static final String MARCADOR = "@@BYTES-BRUTOS@@";
    private static final String MARCADOR_DE_PREENCHIMENTO = "@@PREENCHIMENTO@@";
    private static final String TIPO_UTF8 = "application/json; charset=UTF-8";
    private static final JsonMapper MAPEADOR = JsonMapper.builder().build();

    private static final byte[] U_FFFD_VALIDO = {(byte) 0xEF, (byte) 0xBF, (byte) 0xBD};

    private GeminiServidorDeTeste servidor;
    private final List<GeminiEstruturacaoAdapter> adaptadores = new ArrayList<>();

    @BeforeEach
    void iniciarServidor() {
        servidor = new GeminiServidorDeTeste();
    }

    @AfterEach
    void encerrar() {
        adaptadores.forEach(GeminiEstruturacaoAdapter::close);
        servidor.close();
    }

    private GeminiEstruturacaoAdapter adaptador() {
        GeminiEstruturacaoAdapter adaptador = new GeminiEstruturacaoAdapter(new GeminiEstruturacaoProperties(
                true, CHAVE, GeminiServidorDeTeste.MODELO_FICTICIO, servidor.endpoint(), "v1",
                Duration.ofSeconds(5), 1024));
        adaptadores.add(adaptador);
        return adaptador;
    }

    private static String candidatoComCitacao(String citacao) {
        return "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"" + citacao
                + "\"]},\"achados\":[],\"ambiguidades\":[]}";
    }

    private static String envelopeComCitacaoMarcada() {
        return GeminiServidorDeTeste.envelope("STOP", candidatoComCitacao("dor" + MARCADOR + " forte"));
    }

    private static byte[] envelopeComBytesNaCitacao(byte[] bytes) {
        return GeminiServidorDeTeste.comBytesBrutos(envelopeComCitacaoMarcada(), MARCADOR, bytes);
    }

    private static byte[] envelopeComBytesEmCampoIgnorado(byte[] bytes) {
        String envelope = GeminiServidorDeTeste.envelope("STOP", candidatoComCitacao("dor forte"))
                .replace("\"" + GeminiServidorDeTeste.MODELO_FICTICIO + "\"", "\"v" + MARCADOR + "\"");
        return GeminiServidorDeTeste.comBytesBrutos(envelope, MARCADOR, bytes);
    }

    private static byte[] envelopeValido() {
        return GeminiServidorDeTeste.envelope("STOP", candidatoComCitacao("dor forte"))
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concatenar(byte[]... partes) {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        for (byte[] parte : partes) {
            saida.writeBytes(parte);
        }
        return saida.toByteArray();
    }

    private static byte[] bytes(int... valores) {
        byte[] resultado = new byte[valores.length];
        for (int i = 0; i < valores.length; i++) {
            resultado[i] = (byte) valores[i];
        }
        return resultado;
    }

    private static Categoria categoria(EstruturacaoRelatoIndisponivelException erro) {
        return assertInstanceOf(FalhaEstruturacaoGemini.class, erro.getCause()).categoria();
    }

    private static String mensagens(Throwable falha) {
        StringBuilder texto = new StringBuilder();
        for (Throwable atual = falha; atual != null; atual = atual.getCause()) {
            texto.append(atual).append('\n');
        }
        return texto.toString();
    }

    private void assertRejeitadoComoRespostaInvalida() {
        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> adaptador().extrair(RELATO));
        String texto = mensagens(erro);
        assertAll(
                () -> assertEquals(Categoria.RESPOSTA_INVALIDA, categoria(erro)),
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()),
                () -> assertFalse(texto.contains("forte")),
                () -> assertFalse(texto.contains("sangramento")),
                () -> assertFalse(texto.contains(CHAVE)));
    }

    static Stream<Arguments> sequenciasMalformadas() {
        return Stream.of(
                Arguments.of("byte de continuação isolado", bytes(0x80)),
                Arguments.of("byte 0xFF", bytes(0xFF)),
                Arguments.of("sequência de três bytes truncada", bytes(0xE2, 0x82)),
                Arguments.of("sequência de quatro bytes truncada", bytes(0xF0, 0x9F, 0x9A)),
                Arguments.of("overlong de dois bytes", bytes(0xC0, 0xAF)),
                Arguments.of("overlong de três bytes", bytes(0xE0, 0x80, 0xAF)),
                Arguments.of("overlong de quatro bytes", bytes(0xF0, 0x80, 0x80, 0xAF)),
                Arguments.of("surrogate codificado", bytes(0xED, 0xA0, 0x80)),
                Arguments.of("acima de U+10FFFF", bytes(0xF4, 0x90, 0x80, 0x80)),
                Arguments.of("cabeçalho 0xF5", bytes(0xF5, 0x80, 0x80, 0x80)));
    }

    @Test
    void byteInvalidoNaCitacaoNaoViraU_FFFDQueCasariaComORelatoDoCidadao() {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, envelopeComBytesNaCitacao(bytes(0x80))));

        assertRejeitadoComoRespostaInvalida();
    }

    @Test
    void u_FFFDLegitimoCodificadoEmUtf8ContinuaAceitoEIntegro() {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, envelopeComBytesNaCitacao(U_FFFD_VALIDO)));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor� forte"), extracao.queixaPrincipal().citacoes());
    }

    @ParameterizedTest(name = "{0} na citação")
    @MethodSource("sequenciasMalformadas")
    void sequenciaMalformadaDentroDaCitacaoRejeitaARespostaInteira(String descricao, byte[] malformada) {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, envelopeComBytesNaCitacao(malformada)));

        assertRejeitadoComoRespostaInvalida();
    }

    @ParameterizedTest(name = "{0} em campo que o SDK ignora")
    @MethodSource("sequenciasMalformadas")
    void sequenciaMalformadaForaDoCandidatoTambemRejeitaARespostaInteira(String descricao, byte[] malformada) {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, envelopeComBytesEmCampoIgnorado(malformada)));

        assertRejeitadoComoRespostaInvalida();
    }

    @Test
    void sequenciaTruncadaNoFimDoCorpoRejeitaARespostaInteira() {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8,
                concatenar(envelopeValido(), bytes(0xE2, 0x82))));

        assertRejeitadoComoRespostaInvalida();
    }

    @Test
    void sequenciaMalformadaEmRespostaSemContentLengthRejeitaARespostaInteira() {
        servidor.comportar(GeminiServidorDeTeste.responderBytesEmBlocos(TIPO_UTF8,
                envelopeComBytesNaCitacao(bytes(0x80)), 7));

        assertRejeitadoComoRespostaInvalida();
    }

    @Test
    void sequenciaTruncadaNoFimDeRespostaSemContentLengthRejeitaARespostaInteira() {
        servidor.comportar(GeminiServidorDeTeste.responderBytesEmBlocos(TIPO_UTF8,
                concatenar(envelopeValido(), bytes(0xF0, 0x9F)), 5));

        assertRejeitadoComoRespostaInvalida();
    }

    @Test
    void u_FFFDLegitimoEmRespostaSemContentLengthContinuaAceito() {
        servidor.comportar(GeminiServidorDeTeste.responderBytesEmBlocos(TIPO_UTF8,
                envelopeComBytesNaCitacao(U_FFFD_VALIDO), 1));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor� forte"), extracao.queixaPrincipal().citacoes());
    }

    @Test
    void unicodeValidoEmBlocosQueQuebramSequenciasMultibyteEPreservadoSemSubstituicao() {
        String composto = "café";
        String decomposto = "café";
        String candidato = "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"dor 🚑 "
                + composto + " " + decomposto + "\"]},\"achados\":[],\"ambiguidades\":[]}";
        servidor.comportar(GeminiServidorDeTeste.responderBytesEmBlocos(TIPO_UTF8,
                GeminiServidorDeTeste.envelope("STOP", candidato).getBytes(StandardCharsets.UTF_8), 1));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor 🚑 " + composto + " " + decomposto), extracao.queixaPrincipal().citacoes());
    }

    @Test
    void unicodeValidoComContentLengthEPreservadoSemSubstituicao() {
        String candidato = "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"dor 🚑 ação\"]},"
                + "\"achados\":[],\"ambiguidades\":[]}";
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8,
                GeminiServidorDeTeste.envelope("STOP", candidato).getBytes(StandardCharsets.UTF_8)));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor 🚑 ação"), extracao.queixaPrincipal().citacoes());
    }

    @Test
    void respostaComprimidaComUtf8ValidoEAceitaInclusiveU_FFFDLegitimo() {
        servidor.comportar(GeminiServidorDeTeste.responderBytesComprimidos(TIPO_UTF8,
                envelopeComBytesNaCitacao(U_FFFD_VALIDO)));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor� forte"), extracao.queixaPrincipal().citacoes());
    }

    @Test
    void respostaComprimidaCujoConteudoDescomprimidoTemUtf8MalformadoERejeitada() {
        servidor.comportar(GeminiServidorDeTeste.responderBytesComprimidos(TIPO_UTF8,
                envelopeComBytesNaCitacao(bytes(0x80))));

        assertRejeitadoComoRespostaInvalida();
    }

    @Test
    void respostaComprimidaPequenaQueDescomprimeAcimaDoLimiteContinuaBarrada() {
        byte[] enorme = new byte[LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP + 1];
        Arrays.fill(enorme, (byte) ' ');
        servidor.comportar(GeminiServidorDeTeste.responderBytesComprimidos(TIPO_UTF8, enorme));

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> adaptador().extrair(RELATO));

        assertEquals(Categoria.RESPOSTA_EXCESSIVA, categoria(erro));
    }

    @Test
    void respostaComprimidaQueDescomprimeExatamenteNoLimiteEAceita() {
        byte[] exato = envelopeDeTamanhoExato(LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP, "é");
        servidor.comportar(GeminiServidorDeTeste.responderBytesComprimidos(TIPO_UTF8, exato));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP, exato.length);
        assertEquals(List.of("dor forte"), extracao.queixaPrincipal().citacoes());
    }

    private static byte[] envelopeDeTamanhoExato(int tamanho, String unidadeDePreenchimento) {
        String envelope = GeminiServidorDeTeste.envelope("STOP", candidatoComCitacao("dor forte"))
                .replace("\"" + GeminiServidorDeTeste.MODELO_FICTICIO + "\"", "\"" + MARCADOR_DE_PREENCHIMENTO + "\"");
        int semPreenchimento = envelope.getBytes(StandardCharsets.UTF_8).length - MARCADOR_DE_PREENCHIMENTO.length();
        int faltante = tamanho - semPreenchimento;
        int bytesPorUnidade = unidadeDePreenchimento.getBytes(StandardCharsets.UTF_8).length;
        StringBuilder preenchimento = new StringBuilder(unidadeDePreenchimento.repeat(faltante / bytesPorUnidade));
        preenchimento.append("a".repeat(faltante % bytesPorUnidade));
        byte[] resultado = envelope.replace(MARCADOR_DE_PREENCHIMENTO, preenchimento).getBytes(StandardCharsets.UTF_8);
        if (resultado.length != tamanho) {
            throw new IllegalStateException("Envelope de teste com tamanho inesperado: " + resultado.length);
        }
        return resultado;
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a", "é", "🚑"})
    void envelopeDeExatamente256KiBEAceitoComContentLength(String unidade) {
        byte[] exato = envelopeDeTamanhoExato(LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP, unidade);
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, exato));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor forte"), extracao.queixaPrincipal().citacoes());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a", "é", "🚑"})
    void envelopeDeExatamente256KiBEAceitoSemContentLength(String unidade) {
        byte[] exato = envelopeDeTamanhoExato(LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP, unidade);
        servidor.comportar(GeminiServidorDeTeste.responderBytesEmBlocos(TIPO_UTF8, exato, 8192));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor forte"), extracao.queixaPrincipal().citacoes());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a", "é", "🚑"})
    void envelopeComUmByteAcimaDe256KiBERejeitadoComContentLength(String unidade) {
        byte[] excedente = envelopeDeTamanhoExato(LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP + 1, unidade);
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, excedente));

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> adaptador().extrair(RELATO));

        assertEquals(Categoria.RESPOSTA_EXCESSIVA, categoria(erro));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a", "é", "🚑"})
    void envelopeComUmByteAcimaDe256KiBERejeitadoSemContentLength(String unidade) {
        byte[] excedente = envelopeDeTamanhoExato(LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP + 1, unidade);
        servidor.comportar(GeminiServidorDeTeste.responderBytesEmBlocos(TIPO_UTF8, excedente, 8192));

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> adaptador().extrair(RELATO));

        assertEquals(Categoria.RESPOSTA_EXCESSIVA, categoria(erro));
    }

    @Test
    void corpoMalformadoEmRespostaDeErroNaoSubstituiAClassificacaoPeloStatusHttp() {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(503, TIPO_UTF8,
                concatenar("{\"error\":\"".getBytes(StandardCharsets.UTF_8), bytes(0x80, 0xFF), "\"}".getBytes(StandardCharsets.UTF_8))));

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> adaptador().extrair(RELATO));

        assertAll(
                () -> assertEquals(Categoria.FORNECEDOR_INDISPONIVEL, categoria(erro)),
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()));
    }

    @Test
    void marcaDeOrdemDeBytesUtf8NoInicioEAceitaEDescartadaPeloSdk() {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8,
                concatenar(bytes(0xEF, 0xBB, 0xBF), envelopeComBytesNaCitacao(U_FFFD_VALIDO))));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor� forte"), extracao.queixaPrincipal().citacoes());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"application/json; charset=utf-8", "application/json;charset=\"UTF-8\"", "application/json"})
    void declaracaoDeCharsetUtf8OuAusenteEAceita(String tipoDeConteudo) {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, tipoDeConteudo, envelopeComBytesNaCitacao(U_FFFD_VALIDO)));

        ExtracaoRelato extracao = adaptador().extrair(RELATO);

        assertEquals(List.of("dor� forte"), extracao.queixaPrincipal().citacoes());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "application/json; charset=ISO-8859-1",
        "application/json; charset=UTF-16",
        "application/json; charset=windows-1252",
        "application/json; charset=nome-inexistente"})
    void charsetDiferenteDeUtf8EmUmaRespostaDeSucessoERejeitadoSemReinterpretarOsBytes(String tipoDeConteudo) {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, tipoDeConteudo, envelopeValido()));

        assertRejeitadoComoRespostaInvalida();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("marcasDeOrdemDeBytesNaoUtf8")
    void marcaDeOrdemDeBytesDeUtf16OuUtf32ERejeitada(String descricao, byte[] marca) {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, "application/json", concatenar(marca, envelopeValido())));

        assertRejeitadoComoRespostaInvalida();
    }

    static Stream<Arguments> marcasDeOrdemDeBytesNaoUtf8() {
        return Stream.of(
                Arguments.of("UTF-16 BE", bytes(0xFE, 0xFF)),
                Arguments.of("UTF-16 LE", bytes(0xFF, 0xFE)),
                Arguments.of("UTF-32 BE", bytes(0x00, 0x00, 0xFE, 0xFF)),
                Arguments.of("UTF-32 LE", bytes(0xFF, 0xFE, 0x00, 0x00)));
    }

    @Test
    void rejeicaoPorUtf8MalformadoNaoRegistraBytesCorpoCitacaoNemChaveEmLogs() {
        CapturaDeLogs captura = new CapturaDeLogs();
        Logger raiz = Logger.getLogger("");
        Level nivelAnterior = raiz.getLevel();
        raiz.setLevel(Level.ALL);
        raiz.addHandler(captura);
        try {
            servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, envelopeComBytesNaCitacao(bytes(0x80))));
            assertThrows(EstruturacaoRelatoIndisponivelException.class, () -> adaptador().extrair(RELATO));
        } finally {
            raiz.removeHandler(captura);
            raiz.setLevel(nivelAnterior);
        }

        String registrado = captura.texto();
        assertAll(
                () -> assertFalse(registrado.contains("forte")),
                () -> assertFalse(registrado.contains("queixaPrincipal")),
                () -> assertFalse(registrado.contains("candidates")),
                () -> assertFalse(registrado.contains(CHAVE)));
    }

    @Test
    void respostaMalformadaGeraExatamenteUmPostEChamadaPosteriorContinuaIndependente() {
        GeminiEstruturacaoAdapter adaptador = adaptador();
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, envelopeComBytesNaCitacao(bytes(0x80))));
        assertThrows(EstruturacaoRelatoIndisponivelException.class, () -> adaptador.extrair(RELATO));

        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, TIPO_UTF8, envelopeComBytesNaCitacao(U_FFFD_VALIDO)));
        ExtracaoRelato extracao = adaptador.extrair(RELATO);

        assertAll(
                () -> assertEquals(2, servidor.quantidadeDeRequisicoes()),
                () -> assertEquals(List.of("dor� forte"), extracao.queixaPrincipal().citacoes()));
    }

    private static final class CapturaDeLogs extends Handler {

        private final StringBuilder texto = new StringBuilder();

        @Override
        public synchronized void publish(LogRecord registro) {
            texto.append(registro.getLevel()).append(' ').append(registro.getMessage()).append('\n');
            if (registro.getParameters() != null) {
                for (Object parametro : registro.getParameters()) {
                    texto.append(parametro).append('\n');
                }
            }
            if (registro.getThrown() != null) {
                for (Throwable atual = registro.getThrown(); atual != null; atual = atual.getCause()) {
                    texto.append(atual).append('\n');
                }
            }
        }

        synchronized String texto() {
            return texto.toString();
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
