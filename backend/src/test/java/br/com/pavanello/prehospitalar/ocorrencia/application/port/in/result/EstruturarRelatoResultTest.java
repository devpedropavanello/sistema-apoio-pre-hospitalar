package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.EstruturarRelatoCommand;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EstruturarRelatoResultTest {

    private static final Instant INSTANTE = Instant.parse("2026-01-15T12:00:00.123456Z");

    private static final TrechoEvidencia TRECHO_A = new TrechoEvidencia(6, 18, "caiu da moto");
    private static final TrechoEvidencia TRECHO_B = new TrechoEvidencia(25, 34, "sangrando");
    private static final TrechoEvidencia TRECHO_C = new TrechoEvidencia(36, 47, "Respira bem");
    private static final TrechoEvidencia TRECHO_D = new TrechoEvidencia(57, 67, "Não sei se");

    private static OcorrenciaInvalidaException invalido(Runnable construcao) {
        return assertThrows(OcorrenciaInvalidaException.class, construcao::run);
    }

    private static void assertInvalido(String campo, String codigo, Runnable construcao) {
        OcorrenciaInvalidaException erro = invalido(construcao);
        assertAll(
                () -> assertEquals(campo, erro.getCampo()),
                () -> assertEquals(codigo, erro.getCodigo()));
    }

    private static QueixaPrincipalExtraida queixaNaoInformada() {
        return new QueixaPrincipalExtraida(EstadoQueixaPrincipal.NAO_INFORMADO, null, List.of());
    }

    private static List<AchadoExtraido> achadosNaoInformados() {
        return Arrays.stream(CodigoAchado.values())
                .map(codigo -> new AchadoExtraido(codigo, EstadoAchado.NAO_INFORMADO, List.of()))
                .toList();
    }

    private static List<AchadoExtraido> achadosCom(AchadoExtraido... substitutos) {
        List<AchadoExtraido> achados = new ArrayList<>();
        for (CodigoAchado codigo : CodigoAchado.values()) {
            boolean substituido = Arrays.stream(substitutos).anyMatch(a -> a.codigo() == codigo);
            if (!substituido) {
                achados.add(new AchadoExtraido(codigo, EstadoAchado.NAO_INFORMADO, List.of()));
            }
        }
        achados.addAll(Arrays.asList(substitutos));
        return achados;
    }

    private static EstruturarRelatoResult resultado(
            QueixaPrincipalExtraida queixa, List<AchadoExtraido> achados, List<PendenciaExtracao> pendencias) {
        return new EstruturarRelatoResult(INSTANTE, queixa, achados, pendencias);
    }

    @Test
    void limitesDoContratoEstaoCentralizadosEmConstantes() {
        assertAll(
                () -> assertEquals(4000, LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO),
                () -> assertEquals(EstruturarRelatoCommand.TAMANHO_MAXIMO_DESCRICAO,
                        LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO),
                () -> assertEquals(3, LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM),
                () -> assertEquals(400, LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_CITACAO),
                () -> assertEquals(65_536, LimitesEstruturacaoRelato.LIMITE_JSON_CANDIDATO_BYTES),
                () -> assertEquals(6, LimitesEstruturacaoRelato.MAX_EVIDENCIAS_CONFLITO));
    }

    @Nested
    class TrechoEvidenciaTest {

        @Test
        void guardaIntervaloComInicioInclusivoEFimExclusivoEmPontosDeCodigo() {
            TrechoEvidencia trecho = new TrechoEvidencia(6, 18, "caiu da moto");

            assertAll(
                    () -> assertEquals(6, trecho.inicio()),
                    () -> assertEquals(18, trecho.fim()),
                    () -> assertEquals("caiu da moto", trecho.trecho()));
        }

        @Test
        void aceitaTrechoComEmojiContandoPontosDeCodigo() {
            TrechoEvidencia trecho = new TrechoEvidencia(3, 6, "a🚑b");

            assertEquals(3, trecho.fim() - trecho.inicio());
        }

        @Test
        void rejeitaIntervaloIncoerenteComOTamanhoDoTrechoEmPontosDeCodigo() {
            assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.FORMATO_INVALIDO,
                    () -> new TrechoEvidencia(3, 7, "a🚑b"));
        }

        @Test
        void rejeitaInicioNegativo() {
            assertInvalido(TrechoEvidencia.CAMPO_INICIO, TrechoEvidencia.FORMATO_INVALIDO,
                    () -> new TrechoEvidencia(-1, 2, "ab"));
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"", "   ", "\n"})
        void rejeitaTrechoAusenteOuEmBranco(String trecho) {
            assertInvalido(TrechoEvidencia.CAMPO_TRECHO, TrechoEvidencia.OBRIGATORIO,
                    () -> new TrechoEvidencia(0, 1, trecho));
        }

        @ParameterizedTest
        @ValueSource(strings = {" ab", "ab ", "a\0b"})
        void rejeitaTrechoComEspacosNasExtremidadesOuCaractereNulo(String trecho) {
            assertInvalido(TrechoEvidencia.CAMPO_TRECHO, TrechoEvidencia.FORMATO_INVALIDO,
                    () -> new TrechoEvidencia(0, trecho.length(), trecho));
        }

        @Test
        void aceitaTrechoComExatamenteQuatrocentosPontosDeCodigo() {
            String trecho = "a".repeat(400);

            assertEquals(400, new TrechoEvidencia(0, 400, trecho).fim());
        }

        @Test
        void rejeitaTrechoComQuatrocentosEUmPontosDeCodigo() {
            String trecho = "a".repeat(401);

            assertInvalido(TrechoEvidencia.CAMPO_TRECHO, TrechoEvidencia.TAMANHO_EXCEDIDO,
                    () -> new TrechoEvidencia(0, 401, trecho));
        }

        @Test
        void rejeitaIntervaloCujaSubtracaoSofreOverflowEParecerCoerenteComUmCaractere() {
            assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.FORMATO_INVALIDO,
                    () -> new TrechoEvidencia(Integer.MAX_VALUE, Integer.MIN_VALUE, "x"));
        }

        @Test
        void rejeitaInicioNegativoMesmoQuandoASubtracaoParecerCoerente() {
            assertAll(
                    () -> assertInvalido(TrechoEvidencia.CAMPO_INICIO, TrechoEvidencia.FORMATO_INVALIDO,
                            () -> new TrechoEvidencia(Integer.MIN_VALUE, Integer.MIN_VALUE + 1, "x")),
                    () -> assertInvalido(TrechoEvidencia.CAMPO_INICIO, TrechoEvidencia.FORMATO_INVALIDO,
                            () -> new TrechoEvidencia(-5, -4, "x")));
        }

        @Test
        void rejeitaFimMenorOuIgualAoInicio() {
            assertAll(
                    () -> assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.FORMATO_INVALIDO,
                            () -> new TrechoEvidencia(5, 5, "x")),
                    () -> assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.FORMATO_INVALIDO,
                            () -> new TrechoEvidencia(5, 4, "x")),
                    () -> assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.FORMATO_INVALIDO,
                            () -> new TrechoEvidencia(0, 0, "x")));
        }

        @Test
        void rejeitaIntervaloQueUltrapassaOLimiteDaDescricao() {
            int limite = LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO;

            assertAll(
                    () -> assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.TAMANHO_EXCEDIDO,
                            () -> new TrechoEvidencia(limite, limite + 1, "x")),
                    () -> assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.TAMANHO_EXCEDIDO,
                            () -> new TrechoEvidencia(limite - 1, limite + 1, "xy")),
                    () -> assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.TAMANHO_EXCEDIDO,
                            () -> new TrechoEvidencia(Integer.MAX_VALUE - 1, Integer.MAX_VALUE, "x")));
        }

        @Test
        void aceitaIntervaloQueTerminaExatamenteNoLimiteDaDescricao() {
            int limite = LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO;

            TrechoEvidencia ultimoCaractere = new TrechoEvidencia(limite - 1, limite, "x");
            TrechoEvidencia ultimaCitacaoCompleta = new TrechoEvidencia(limite - 400, limite, "a".repeat(400));

            assertAll(
                    () -> assertEquals(limite, ultimoCaractere.fim()),
                    () -> assertEquals(limite, ultimaCitacaoCompleta.fim()));
        }

        @ParameterizedTest
        @ValueSource(strings = {"a\uD83D", "\uDE80b", "a\uD83Db", "\uD83D\uD83D", "\uDE80\uD83D"})
        void rejeitaTrechoComUnidadeSubstitutaIsolada(String trecho) {
            int pontosDeCodigo = trecho.codePointCount(0, trecho.length());

            assertInvalido(TrechoEvidencia.CAMPO_TRECHO, TrechoEvidencia.FORMATO_INVALIDO,
                    () -> new TrechoEvidencia(0, pontosDeCodigo, trecho));
        }

        @Test
        void aceitaCaracteresSuplementaresBemFormados() {
            TrechoEvidencia emoji = new TrechoEvidencia(10, 11, "🚑");
            TrechoEvidencia misto = new TrechoEvidencia(0, 4, "a🚑🚑b");

            assertAll(
                    () -> assertEquals("🚑", emoji.trecho()),
                    () -> assertEquals(11, emoji.fim()),
                    () -> assertEquals("a🚑🚑b", misto.trecho()));
        }

        @Test
        void contaPontosDeCodigoEmVezDeUnidadesUtf16() {
            String trecho = "🚑🚑🚑";

            assertAll(
                    () -> assertEquals(6, trecho.length()),
                    () -> assertEquals(3, new TrechoEvidencia(7, 10, trecho).fim() - 7),
                    () -> assertInvalido(TrechoEvidencia.CAMPO_FIM, TrechoEvidencia.FORMATO_INVALIDO,
                            () -> new TrechoEvidencia(7, 13, trecho)));
        }
    }

    @Nested
    class QueixaPrincipalExtraidaTest {

        @Test
        void queixaInformadaDerivaOValorDoTrechoValidado() {
            QueixaPrincipalExtraida queixa = new QueixaPrincipalExtraida(
                    EstadoQueixaPrincipal.INFORMADO, "caiu da moto", List.of(TRECHO_A));

            assertAll(
                    () -> assertEquals("caiu da moto", queixa.valor()),
                    () -> assertEquals(List.of(TRECHO_A), queixa.evidencias()));
        }

        @Test
        void queixaInformadaComVariosTrechosJuntaOsValoresNaOrdemDoTexto() {
            QueixaPrincipalExtraida queixa = new QueixaPrincipalExtraida(
                    EstadoQueixaPrincipal.INFORMADO, "caiu da moto [...] sangrando", List.of(TRECHO_A, TRECHO_B));

            assertEquals("caiu da moto [...] sangrando", queixa.valor());
        }

        @Test
        void derivaOValorPeloMesmoCriterioDaConstrucao() {
            assertEquals("caiu da moto [...] sangrando",
                    QueixaPrincipalExtraida.derivarValor(List.of(TRECHO_A, TRECHO_B)));
        }

        @Test
        void rejeitaValorQueNaoSejaODerivadoDosTrechos() {
            assertInvalido(QueixaPrincipalExtraida.CAMPO_VALOR, QueixaPrincipalExtraida.COMBINACAO_INVALIDA,
                    () -> new QueixaPrincipalExtraida(
                            EstadoQueixaPrincipal.INFORMADO, "queda de moto", List.of(TRECHO_A)));
        }

        @Test
        void rejeitaQueixaInformadaSemValor() {
            assertInvalido(QueixaPrincipalExtraida.CAMPO_VALOR, QueixaPrincipalExtraida.OBRIGATORIO,
                    () -> new QueixaPrincipalExtraida(EstadoQueixaPrincipal.INFORMADO, null, List.of(TRECHO_A)));
        }

        @ParameterizedTest
        @EnumSource(value = EstadoQueixaPrincipal.class, names = {"DESCONHECIDO", "AMBIGUO", "NAO_INFORMADO"})
        void rejeitaValorForaDoEstadoInformado(EstadoQueixaPrincipal estado) {
            List<TrechoEvidencia> evidencias = estado == EstadoQueixaPrincipal.NAO_INFORMADO
                    ? List.of() : List.of(TRECHO_A);

            assertInvalido(QueixaPrincipalExtraida.CAMPO_VALOR, QueixaPrincipalExtraida.COMBINACAO_INVALIDA,
                    () -> new QueixaPrincipalExtraida(estado, "caiu da moto", evidencias));
        }

        @ParameterizedTest
        @EnumSource(value = EstadoQueixaPrincipal.class, names = {"INFORMADO", "DESCONHECIDO", "AMBIGUO"})
        void exigeEvidenciaQuandoHaDeclaracao(EstadoQueixaPrincipal estado) {
            String valor = estado == EstadoQueixaPrincipal.INFORMADO ? "caiu da moto" : null;

            assertInvalido(QueixaPrincipalExtraida.CAMPO_EVIDENCIAS, QueixaPrincipalExtraida.OBRIGATORIO,
                    () -> new QueixaPrincipalExtraida(estado, valor, List.of()));
        }

        @Test
        void rejeitaEvidenciaQuandoNaoInformada() {
            assertInvalido(QueixaPrincipalExtraida.CAMPO_EVIDENCIAS, QueixaPrincipalExtraida.COMBINACAO_INVALIDA,
                    () -> new QueixaPrincipalExtraida(
                            EstadoQueixaPrincipal.NAO_INFORMADO, null, List.of(TRECHO_A)));
        }

        @Test
        void rejeitaMaisDeTresEvidencias() {
            List<TrechoEvidencia> quatro = List.of(TRECHO_A, TRECHO_B, TRECHO_C, TRECHO_D);

            assertInvalido(QueixaPrincipalExtraida.CAMPO_EVIDENCIAS, QueixaPrincipalExtraida.TAMANHO_EXCEDIDO,
                    () -> new QueixaPrincipalExtraida(EstadoQueixaPrincipal.DESCONHECIDO, null, quatro));
        }

        @Test
        void rejeitaEvidenciasForaDeOrdemOuRepetidas() {
            assertAll(
                    () -> assertInvalido(QueixaPrincipalExtraida.CAMPO_EVIDENCIAS,
                            QueixaPrincipalExtraida.FORMATO_INVALIDO,
                            () -> new QueixaPrincipalExtraida(
                                    EstadoQueixaPrincipal.AMBIGUO, null, List.of(TRECHO_B, TRECHO_A))),
                    () -> assertInvalido(QueixaPrincipalExtraida.CAMPO_EVIDENCIAS,
                            QueixaPrincipalExtraida.FORMATO_INVALIDO,
                            () -> new QueixaPrincipalExtraida(
                                    EstadoQueixaPrincipal.AMBIGUO, null, List.of(TRECHO_A, TRECHO_A))));
        }

        @Test
        void rejeitaEstadoEEvidenciasNulos() {
            assertAll(
                    () -> assertInvalido(QueixaPrincipalExtraida.CAMPO_ESTADO, QueixaPrincipalExtraida.OBRIGATORIO,
                            () -> new QueixaPrincipalExtraida(null, null, List.of())),
                    () -> assertInvalido(QueixaPrincipalExtraida.CAMPO_EVIDENCIAS,
                            QueixaPrincipalExtraida.OBRIGATORIO,
                            () -> new QueixaPrincipalExtraida(EstadoQueixaPrincipal.NAO_INFORMADO, null, null)));
        }

        @Test
        void naoSofreAlteracaoQuandoAListaOriginalEModificada() {
            List<TrechoEvidencia> origem = new ArrayList<>(List.of(TRECHO_A));
            QueixaPrincipalExtraida queixa = new QueixaPrincipalExtraida(
                    EstadoQueixaPrincipal.DESCONHECIDO, null, origem);

            origem.add(TRECHO_B);

            assertAll(
                    () -> assertEquals(List.of(TRECHO_A), queixa.evidencias()),
                    () -> assertThrows(UnsupportedOperationException.class,
                            () -> queixa.evidencias().add(TRECHO_B)));
        }
    }

    @Nested
    class AchadoExtraidoTest {

        @ParameterizedTest
        @EnumSource(value = EstadoAchado.class, names = {"AFIRMADO", "NEGADO_EXPLICITAMENTE", "DESCONHECIDO"})
        void exigeEvidenciaParaDeclaracoes(EstadoAchado estado) {
            assertInvalido(AchadoExtraido.CAMPO_EVIDENCIAS, AchadoExtraido.OBRIGATORIO,
                    () -> new AchadoExtraido(CodigoAchado.SANGRAMENTO, estado, List.of()));
        }

        @Test
        void rejeitaEvidenciaQuandoNaoInformado() {
            assertInvalido(AchadoExtraido.CAMPO_EVIDENCIAS, AchadoExtraido.COMBINACAO_INVALIDA,
                    () -> new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO, List.of(TRECHO_B)));
        }

        @Test
        void rejeitaMaisDeTresEvidenciasEEvidenciasForaDeOrdem() {
            assertAll(
                    () -> assertInvalido(AchadoExtraido.CAMPO_EVIDENCIAS, AchadoExtraido.TAMANHO_EXCEDIDO,
                            () -> new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO,
                                    List.of(TRECHO_A, TRECHO_B, TRECHO_C, TRECHO_D))),
                    () -> assertInvalido(AchadoExtraido.CAMPO_EVIDENCIAS, AchadoExtraido.FORMATO_INVALIDO,
                            () -> new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO,
                                    List.of(TRECHO_B, TRECHO_A))));
        }

        @Test
        void rejeitaCodigoEEstadoNulos() {
            assertAll(
                    () -> assertInvalido(AchadoExtraido.CAMPO_CODIGO, AchadoExtraido.OBRIGATORIO,
                            () -> new AchadoExtraido(null, EstadoAchado.NAO_INFORMADO, List.of())),
                    () -> assertInvalido(AchadoExtraido.CAMPO_ESTADO, AchadoExtraido.OBRIGATORIO,
                            () -> new AchadoExtraido(CodigoAchado.SANGRAMENTO, null, List.of())));
        }
    }

    @Nested
    class PendenciaExtracaoTest {

        @Test
        void aceitaAmbiguidadeDeQueixaEDeAchadoEConflitoDeAchado() {
            assertAll(
                    () -> assertEquals(MotivoPendencia.AMBIGUIDADE, new PendenciaExtracao(
                            AlvoPendencia.queixaPrincipal(), MotivoPendencia.AMBIGUIDADE, List.of(TRECHO_A)).motivo()),
                    () -> assertEquals(MotivoPendencia.AMBIGUIDADE, new PendenciaExtracao(
                            AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.AMBIGUIDADE,
                            List.of(TRECHO_A)).motivo()),
                    () -> assertEquals(MotivoPendencia.CONFLITO, new PendenciaExtracao(
                            AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.CONFLITO,
                            List.of(TRECHO_A, TRECHO_B)).motivo()));
        }

        @Test
        void rejeitaMotivoForaDoContrato() {
            assertInvalido(PendenciaExtracao.CAMPO_MOTIVO, PendenciaExtracao.COMBINACAO_INVALIDA,
                    () -> new PendenciaExtracao(AlvoPendencia.queixaPrincipal(),
                            MotivoPendencia.CONTEUDO_NAO_REPRESENTAVEL, List.of(TRECHO_A)));
        }

        @Test
        void rejeitaConflitoNaQueixaPrincipal() {
            assertInvalido(PendenciaExtracao.CAMPO_ALVO, PendenciaExtracao.COMBINACAO_INVALIDA,
                    () -> new PendenciaExtracao(AlvoPendencia.queixaPrincipal(),
                            MotivoPendencia.CONFLITO, List.of(TRECHO_A, TRECHO_B)));
        }

        @Test
        void exigeEvidenciasEmAmbiguidadeEConflito() {
            assertAll(
                    () -> assertInvalido(PendenciaExtracao.CAMPO_EVIDENCIAS, PendenciaExtracao.OBRIGATORIO,
                            () -> new PendenciaExtracao(AlvoPendencia.queixaPrincipal(),
                                    MotivoPendencia.AMBIGUIDADE, List.of())),
                    () -> assertInvalido(PendenciaExtracao.CAMPO_EVIDENCIAS, PendenciaExtracao.OBRIGATORIO,
                            () -> new PendenciaExtracao(AlvoPendencia.achado(CodigoAchado.SANGRAMENTO),
                                    MotivoPendencia.CONFLITO, List.of())));
        }

        @Test
        void aplicaLimitesDeEvidenciasPorMotivo() {
            List<TrechoEvidencia> quatro = List.of(TRECHO_A, TRECHO_B, TRECHO_C, TRECHO_D);

            assertAll(
                    () -> assertInvalido(PendenciaExtracao.CAMPO_EVIDENCIAS, PendenciaExtracao.TAMANHO_EXCEDIDO,
                            () -> new PendenciaExtracao(AlvoPendencia.queixaPrincipal(),
                                    MotivoPendencia.AMBIGUIDADE, quatro)),
                    () -> assertEquals(4, new PendenciaExtracao(AlvoPendencia.achado(CodigoAchado.SANGRAMENTO),
                            MotivoPendencia.CONFLITO, quatro).evidencias().size()));
        }

        @Test
        void alvoDeAchadoExigeCodigoEAlvoDeQueixaNaoPodeTerCodigo() {
            assertAll(
                    () -> assertInvalido(AlvoPendencia.CAMPO_CODIGO, AlvoPendencia.OBRIGATORIO,
                            () -> new AlvoPendencia(AlvoPendencia.TipoAlvo.ACHADO, null)),
                    () -> assertInvalido(AlvoPendencia.CAMPO_CODIGO, AlvoPendencia.COMBINACAO_INVALIDA,
                            () -> new AlvoPendencia(AlvoPendencia.TipoAlvo.QUEIXA_PRINCIPAL,
                                    CodigoAchado.SANGRAMENTO)),
                    () -> assertInvalido(AlvoPendencia.CAMPO_TIPO, AlvoPendencia.OBRIGATORIO,
                            () -> new AlvoPendencia(null, null)));
        }
    }

    @Nested
    class ResultadoCanonicoTest {

        @Test
        void identificaOContratoPelaAplicacaoComTipoEVersao() {
            EstruturarRelatoResult result = resultado(queixaNaoInformada(), achadosNaoInformados(), List.of());

            assertAll(
                    () -> assertEquals("ESTRUTURACAO_RELATO", result.tipoContrato()),
                    () -> assertEquals(1, result.versaoContrato()),
                    () -> assertEquals(INSTANTE, result.processadoEm()));
        }

        @Test
        void aceitaResultadoSemNenhumaInformacaoExtraidaDesdeQueTodosOsCodigosEstejamPresentes() {
            EstruturarRelatoResult result = resultado(queixaNaoInformada(), achadosNaoInformados(), List.of());

            assertEquals(CodigoAchado.values().length, result.achados().size());
        }

        @Test
        void rejeitaCatalogoIncompletoDeAchados() {
            List<AchadoExtraido> faltandoUm = achadosNaoInformados().subList(1, CodigoAchado.values().length);

            assertInvalido(EstruturarRelatoResult.CAMPO_ACHADOS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), faltandoUm, List.of()));
        }

        @Test
        void rejeitaParCodigoEstadoDuplicado() {
            AchadoExtraido afirmado = new AchadoExtraido(
                    CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(TRECHO_B));
            List<AchadoExtraido> duplicado = achadosCom(afirmado, afirmado);

            assertInvalido(EstruturarRelatoResult.CAMPO_ACHADOS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), duplicado, List.of()));
        }

        @Test
        void rejeitaNaoInformadoJuntoDeOutraDeclaracaoDoMesmoCodigo() {
            AchadoExtraido afirmado = new AchadoExtraido(
                    CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(TRECHO_B));
            List<AchadoExtraido> misturado = new ArrayList<>(achadosNaoInformados());
            misturado.add(afirmado);

            assertInvalido(EstruturarRelatoResult.CAMPO_ACHADOS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), misturado, List.of()));
        }

        @Test
        void rejeitaPendenciaDuplicadaParaOMesmoAlvoEMotivo() {
            PendenciaExtracao pendencia = new PendenciaExtracao(
                    AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.AMBIGUIDADE, List.of(TRECHO_B));

            assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), achadosNaoInformados(), List.of(pendencia, pendencia)));
        }

        @Test
        void exigeConflitoQuandoHaAfirmacaoENegativaDoMesmoAchado() {
            List<AchadoExtraido> contraditorios = achadosCom(
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(TRECHO_A)),
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE,
                            List.of(TRECHO_B)));

            assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), contraditorios, List.of()));
        }

        @Test
        void rejeitaConflitoSemOsEstadosIncompativeis() {
            PendenciaExtracao conflito = new PendenciaExtracao(
                    AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.CONFLITO,
                    List.of(TRECHO_A, TRECHO_B));
            List<AchadoExtraido> soAfirmado = achadosCom(
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(TRECHO_A)));

            assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), soAfirmado, List.of(conflito)));
        }

        @Test
        void aceitaConflitoComAsEvidenciasDeAfirmacaoENegativaEmOrdemNoTexto() {
            List<AchadoExtraido> contraditorios = achadosCom(
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(TRECHO_B)),
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE,
                            List.of(TRECHO_A, TRECHO_C)));
            PendenciaExtracao conflito = new PendenciaExtracao(
                    AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.CONFLITO,
                    List.of(TRECHO_A, TRECHO_B, TRECHO_C));

            assertEquals(List.of(conflito),
                    resultado(queixaNaoInformada(), contraditorios, List.of(conflito)).pendencias());
        }

        @Test
        void rejeitaConflitoCujasEvidenciasNaoSaoAsDasDeclaracoesContraditorias() {
            List<AchadoExtraido> contraditorios = achadosCom(
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(TRECHO_A)),
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE,
                            List.of(TRECHO_B)));
            PendenciaExtracao conflitoComOutraEvidencia = new PendenciaExtracao(
                    AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.CONFLITO,
                    List.of(TRECHO_A, TRECHO_C));

            assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), contraditorios, List.of(conflitoComOutraEvidencia)));
        }

        @Test
        void exigeAmbiguidadeDaQueixaQuandoEstadoAmbiguoERejeitaSemEsseEstado() {
            QueixaPrincipalExtraida ambigua = new QueixaPrincipalExtraida(
                    EstadoQueixaPrincipal.AMBIGUO, null, List.of(TRECHO_A));
            PendenciaExtracao pendencia = new PendenciaExtracao(
                    AlvoPendencia.queixaPrincipal(), MotivoPendencia.AMBIGUIDADE, List.of(TRECHO_A));

            assertAll(
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS,
                            EstruturarRelatoResult.COMBINACAO_INVALIDA,
                            () -> resultado(ambigua, achadosNaoInformados(), List.of())),
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS,
                            EstruturarRelatoResult.COMBINACAO_INVALIDA,
                            () -> resultado(queixaNaoInformada(), achadosNaoInformados(), List.of(pendencia))),
                    () -> assertEquals(List.of(pendencia),
                            resultado(ambigua, achadosNaoInformados(), List.of(pendencia)).pendencias()));
        }

        @Test
        void rejeitaInstanteComPrecisaoSuperiorAMicrossegundos() {
            Instant comNanos = Instant.parse("2026-01-15T12:00:00.123456789Z");

            assertInvalido(EstruturarRelatoResult.CAMPO_PROCESSADO_EM, EstruturarRelatoResult.FORMATO_INVALIDO,
                    () -> new EstruturarRelatoResult(comNanos, queixaNaoInformada(), achadosNaoInformados(),
                            List.of()));
        }

        @Test
        void rejeitaCamposObrigatoriosNulos() {
            assertAll(
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_PROCESSADO_EM,
                            EstruturarRelatoResult.OBRIGATORIO,
                            () -> new EstruturarRelatoResult(null, queixaNaoInformada(), achadosNaoInformados(),
                                    List.of())),
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_QUEIXA_PRINCIPAL,
                            EstruturarRelatoResult.OBRIGATORIO,
                            () -> resultado(null, achadosNaoInformados(), List.of())),
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_ACHADOS, EstruturarRelatoResult.OBRIGATORIO,
                            () -> resultado(queixaNaoInformada(), null, List.of())),
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS,
                            EstruturarRelatoResult.OBRIGATORIO,
                            () -> resultado(queixaNaoInformada(), achadosNaoInformados(), null)));
        }

        @Test
        void colecoesSaoImutaveisEIndependentesDasListasOriginais() {
            List<AchadoExtraido> achados = new ArrayList<>(achadosNaoInformados());
            List<PendenciaExtracao> pendencias = new ArrayList<>();
            EstruturarRelatoResult result = resultado(queixaNaoInformada(), achados, pendencias);

            achados.clear();
            pendencias.add(new PendenciaExtracao(
                    AlvoPendencia.queixaPrincipal(), MotivoPendencia.AMBIGUIDADE, List.of(TRECHO_A)));

            assertAll(
                    () -> assertEquals(CodigoAchado.values().length, result.achados().size()),
                    () -> assertEquals(0, result.pendencias().size()),
                    () -> assertThrows(UnsupportedOperationException.class, () -> result.achados().clear()),
                    () -> assertThrows(UnsupportedOperationException.class, () -> result.pendencias().clear()));
        }
    }

    @Nested
    class CoerenciaEntreEvidenciasTest {

        private static final TrechoEvidencia CAIU_DA_MOTO = new TrechoEvidencia(6, 18, "caiu da moto");
        private static final TrechoEvidencia MESMO_INTERVALO_OUTRO_TEXTO = new TrechoEvidencia(6, 18, "CAIU DA MOTO");
        private static final TrechoEvidencia SOBREPOSTO_COERENTE = new TrechoEvidencia(12, 20, "a moto e");
        private static final TrechoEvidencia SOBREPOSTO_INCOMPATIVEL = new TrechoEvidencia(12, 20, "a carro!");
        private static final TrechoEvidencia ADJACENTE = new TrechoEvidencia(18, 20, "xy");
        private static final TrechoEvidencia DISTANTE = new TrechoEvidencia(100, 104, "zzzz");

        private AchadoExtraido afirmado(CodigoAchado codigo, TrechoEvidencia... evidencias) {
            return new AchadoExtraido(codigo, EstadoAchado.AFIRMADO, List.of(evidencias));
        }

        private EstruturarRelatoResult comAfirmacoes(AchadoExtraido... achados) {
            return resultado(queixaNaoInformada(), achadosCom(achados), List.of());
        }

        @Test
        void rejeitaDoisTextosDistintosNoMesmoIntervaloEmItensDiferentes() {
            assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> comAfirmacoes(
                            afirmado(CodigoAchado.SANGRAMENTO, CAIU_DA_MOTO),
                            afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, MESMO_INTERVALO_OUTRO_TEXTO)));
        }

        @Test
        void rejeitaEvidenciasIncompativeisDentroDoMesmoItem() {
            assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> comAfirmacoes(afirmado(CodigoAchado.SANGRAMENTO,
                            CAIU_DA_MOTO, SOBREPOSTO_INCOMPATIVEL)));
        }

        @Test
        void aceitaEvidenciasIdenticasReutilizadasEmItensDiferentes() {
            EstruturarRelatoResult result = comAfirmacoes(
                    afirmado(CodigoAchado.SANGRAMENTO, CAIU_DA_MOTO),
                    afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, CAIU_DA_MOTO),
                    afirmado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, CAIU_DA_MOTO));

            assertEquals(3, result.achados().stream().filter(a -> a.evidencias().contains(CAIU_DA_MOTO)).count());
        }

        @Test
        void rejeitaEvidenciasParcialmenteSobrepostasEIncompativeis() {
            assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> comAfirmacoes(
                            afirmado(CodigoAchado.SANGRAMENTO, CAIU_DA_MOTO),
                            afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, SOBREPOSTO_INCOMPATIVEL)));
        }

        @Test
        void rejeitaSobreposicaoIncompativelDeUmUnicoPontoDeCodigoCompartilhado() {
            TrechoEvidencia terminaNoPrimeiro = new TrechoEvidencia(0, 7, "abcdefg");
            TrechoEvidencia comecaNoUltimo = new TrechoEvidencia(6, 10, "Xhij");

            assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> comAfirmacoes(
                            afirmado(CodigoAchado.SANGRAMENTO, terminaNoPrimeiro),
                            afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, comecaNoUltimo)));
        }

        @Test
        void aceitaEvidenciasParcialmenteSobrepostasEHarmonicas() {
            EstruturarRelatoResult result = comAfirmacoes(
                    afirmado(CodigoAchado.SANGRAMENTO, CAIU_DA_MOTO),
                    afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, SOBREPOSTO_COERENTE));

            assertEquals(CodigoAchado.values().length, result.achados().size());
        }

        @Test
        void aceitaEvidenciaContidaEmOutraQuandoOTextoCoincide() {
            TrechoEvidencia contida = new TrechoEvidencia(8, 12, "iu d");

            EstruturarRelatoResult result = comAfirmacoes(
                    afirmado(CodigoAchado.SANGRAMENTO, CAIU_DA_MOTO),
                    afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, contida));

            assertEquals(CodigoAchado.values().length, result.achados().size());
        }

        @Test
        void rejeitaEvidenciaContidaEmOutraQuandoOTextoDivergeEmUmaPosicao() {
            TrechoEvidencia contidaDivergente = new TrechoEvidencia(8, 12, "iu D");

            assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> comAfirmacoes(
                            afirmado(CodigoAchado.SANGRAMENTO, CAIU_DA_MOTO),
                            afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, contidaDivergente)));
        }

        @Test
        void naoRejeitaTrechosAdjacentesNemDistantesComTextosQuaisquer() {
            EstruturarRelatoResult result = comAfirmacoes(
                    afirmado(CodigoAchado.SANGRAMENTO, CAIU_DA_MOTO, ADJACENTE),
                    afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, DISTANTE));

            assertEquals(CodigoAchado.values().length, result.achados().size());
        }

        @Test
        void aComparacaoEPorPontosDeCodigoSemNormalizacaoUnicode() {
            TrechoEvidencia composto = new TrechoEvidencia(0, 1, "é");
            TrechoEvidencia decomposto = new TrechoEvidencia(0, 2, "é");
            TrechoEvidencia emojiNoMesmoLugar = new TrechoEvidencia(0, 1, "🚑");

            assertAll(
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                            () -> comAfirmacoes(
                                    afirmado(CodigoAchado.SANGRAMENTO, composto),
                                    afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, decomposto))),
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                            () -> comAfirmacoes(
                                    afirmado(CodigoAchado.SANGRAMENTO, composto),
                                    afirmado(CodigoAchado.DIFICULDADE_RESPIRATORIA, emojiNoMesmoLugar))));
        }

        @Test
        void aCoerenciaValeEntreQueixaAchadosEPendencias() {
            QueixaPrincipalExtraida queixa = new QueixaPrincipalExtraida(
                    EstadoQueixaPrincipal.INFORMADO, "caiu da moto", List.of(CAIU_DA_MOTO));
            PendenciaExtracao ambiguidadeContraditoria = new PendenciaExtracao(
                    AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.AMBIGUIDADE,
                    List.of(MESMO_INTERVALO_OUTRO_TEXTO));

            assertInvalido(EstruturarRelatoResult.CAMPO_EVIDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixa, achadosNaoInformados(), List.of(ambiguidadeContraditoria)));
        }

        @Test
        void preservaConflitoEntreAfirmadoENegadoComEvidenciasSobrepostasEHarmonicas() {
            List<AchadoExtraido> contraditorios = achadosCom(
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(CAIU_DA_MOTO)),
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE,
                            List.of(SOBREPOSTO_COERENTE)));
            PendenciaExtracao conflito = new PendenciaExtracao(
                    AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.CONFLITO,
                    List.of(CAIU_DA_MOTO, SOBREPOSTO_COERENTE));

            EstruturarRelatoResult result = resultado(queixaNaoInformada(), contraditorios, List.of(conflito));

            assertEquals(List.of(conflito), result.pendencias());
        }

        @Test
        void conflitoEntreAfirmadoENegadoContinuaExigindoAPendenciaMesmoComEvidenciasHarmonicas() {
            List<AchadoExtraido> contraditorios = achadosCom(
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(CAIU_DA_MOTO)),
                    new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE,
                            List.of(SOBREPOSTO_COERENTE)));

            assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS, EstruturarRelatoResult.COMBINACAO_INVALIDA,
                    () -> resultado(queixaNaoInformada(), contraditorios, List.of()));
        }

        @Test
        void aceitaAEstruturaMaximaDeNoveAchadosESetePendenciasERejeitaQualquerExcesso() {
            int[] proximo = {0};
            Supplier<TrechoEvidencia> novoTrecho = () -> {
                int inicio = proximo[0] * 20;
                proximo[0]++;
                String texto = "t" + inicio;
                return new TrechoEvidencia(inicio, inicio + texto.length(), texto);
            };
            TrechoEvidencia queixaAmbigua = novoTrecho.get();
            List<AchadoExtraido> achados = new ArrayList<>();
            List<PendenciaExtracao> pendencias = new ArrayList<>();
            pendencias.add(new PendenciaExtracao(
                    AlvoPendencia.queixaPrincipal(), MotivoPendencia.AMBIGUIDADE, List.of(queixaAmbigua)));
            for (CodigoAchado codigo : CodigoAchado.values()) {
                TrechoEvidencia afirmacao = novoTrecho.get();
                TrechoEvidencia negativa = novoTrecho.get();
                TrechoEvidencia desconhecimento = novoTrecho.get();
                TrechoEvidencia ambiguidade = novoTrecho.get();
                achados.add(new AchadoExtraido(codigo, EstadoAchado.AFIRMADO, List.of(afirmacao)));
                achados.add(new AchadoExtraido(codigo, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(negativa)));
                achados.add(new AchadoExtraido(codigo, EstadoAchado.DESCONHECIDO, List.of(desconhecimento)));
                pendencias.add(new PendenciaExtracao(
                        AlvoPendencia.achado(codigo), MotivoPendencia.AMBIGUIDADE, List.of(ambiguidade)));
                pendencias.add(new PendenciaExtracao(
                        AlvoPendencia.achado(codigo), MotivoPendencia.CONFLITO, List.of(afirmacao, negativa)));
            }
            QueixaPrincipalExtraida queixa = new QueixaPrincipalExtraida(
                    EstadoQueixaPrincipal.AMBIGUO, null, List.of(queixaAmbigua));

            EstruturarRelatoResult maximo = resultado(queixa, achados, pendencias);

            List<AchadoExtraido> comDecimoAchado = new ArrayList<>(achados);
            comDecimoAchado.add(new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO, List.of()));
            List<PendenciaExtracao> comOitavaPendencia = new ArrayList<>(pendencias);
            comOitavaPendencia.add(pendencias.get(1));

            assertAll(
                    () -> assertEquals(9, maximo.achados().size()),
                    () -> assertEquals(7, maximo.pendencias().size()),
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_ACHADOS,
                            EstruturarRelatoResult.COMBINACAO_INVALIDA,
                            () -> resultado(queixa, comDecimoAchado, pendencias)),
                    () -> assertInvalido(EstruturarRelatoResult.CAMPO_PENDENCIAS,
                            EstruturarRelatoResult.COMBINACAO_INVALIDA,
                            () -> resultado(queixa, achados, comOitavaPendencia)));
        }
    }
}
