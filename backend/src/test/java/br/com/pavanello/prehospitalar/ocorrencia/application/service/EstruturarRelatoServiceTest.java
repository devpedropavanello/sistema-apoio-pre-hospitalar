package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoEntradaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.EstruturarRelatoCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AchadoExtraido;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AlvoPendencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PendenciaExtracao;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.QueixaPrincipalExtraida;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TrechoEvidencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.AchadoCandidato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.AmbiguidadeCandidata;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.QueixaPrincipalCandidata;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EstruturarRelatoServiceTest {

    private static final Instant AGORA = Instant.parse("2026-02-10T15:30:00.123456789Z");
    private static final Instant AGORA_EM_MICROSSEGUNDOS = Instant.parse("2026-02-10T15:30:00.123456Z");

    private static final String BASE = "Homem caiu da moto. Está sangrando. Não tem falta de ar. "
            + "Não sei se perdeu os sentidos.";
    private static final TrechoEvidencia BASE_QUEIXA = new TrechoEvidencia(6, 18, "caiu da moto");
    private static final TrechoEvidencia BASE_SANGRANDO = new TrechoEvidencia(25, 34, "sangrando");
    private static final TrechoEvidencia BASE_SEM_FALTA_DE_AR = new TrechoEvidencia(36, 55, "Não tem falta de ar");
    private static final TrechoEvidencia BASE_NAO_SEI = new TrechoEvidencia(
            57, 86, "Não sei se perdeu os sentidos");

    private static final String CONFLITO = "Ele sangra muito. Depois disse que não sangra.";
    private static final TrechoEvidencia CONFLITO_SANGRA_MUITO = new TrechoEvidencia(4, 16, "sangra muito");
    private static final TrechoEvidencia CONFLITO_NAO_SANGRA = new TrechoEvidencia(35, 45, "não sangra");

    private static final String REPETIDO = "Vítima sangra. Sangra pouco. Sangra muito.";
    private static final String EMOJI = "🚑🚑 Homem caiu da moto e sangra. Sangra muito.";

    @Mock
    private ServicoEstruturacaoRelato servico;

    private EstruturarRelatoService service;

    @BeforeEach
    void setUp() {
        service = new EstruturarRelatoService(servico, Clock.fixed(AGORA, ZoneOffset.UTC));
    }

    private static QueixaPrincipalCandidata queixa(EstadoQueixaPrincipal estado, String... citacoes) {
        return new QueixaPrincipalCandidata(estado, Arrays.asList(citacoes));
    }

    private static AchadoCandidato achado(CodigoAchado codigo, EstadoAchado estado, String... citacoes) {
        return new AchadoCandidato(codigo, estado, Arrays.asList(citacoes));
    }

    private static AmbiguidadeCandidata ambiguidade(CodigoAchado codigo, String... citacoes) {
        return new AmbiguidadeCandidata(codigo, Arrays.asList(citacoes));
    }

    private static ExtracaoRelato extracao(
            QueixaPrincipalCandidata queixa, List<AchadoCandidato> achados, List<AmbiguidadeCandidata> ambiguidades) {
        return new ExtracaoRelato(queixa, achados, ambiguidades);
    }

    private static ExtracaoRelato soQueixa(QueixaPrincipalCandidata queixa) {
        return extracao(queixa, List.of(), List.of());
    }

    private static ExtracaoRelato soAchados(AchadoCandidato... achados) {
        return extracao(queixa(EstadoQueixaPrincipal.NAO_INFORMADO), Arrays.asList(achados), List.of());
    }

    private EstruturarRelatoResult estruturar(String texto, ExtracaoRelato extracao) {
        when(servico.extrair(any())).thenReturn(extracao);
        return service.estruturar(new EstruturarRelatoCommand(texto));
    }

    private ExtracaoRelatoInvalidaException rejeitada(String texto, ExtracaoRelato extracao) {
        when(servico.extrair(any())).thenReturn(extracao);
        return assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> service.estruturar(new EstruturarRelatoCommand(texto)));
    }

    private void assertRejeitada(String texto, ExtracaoRelato extracao, String campo, String codigo) {
        ExtracaoRelatoInvalidaException erro = rejeitada(texto, extracao);
        assertAll(
                () -> assertEquals(campo, erro.getCampo()),
                () -> assertEquals(codigo, erro.getCodigo()));
    }

    private static List<AchadoExtraido> achadosDe(EstruturarRelatoResult result, CodigoAchado codigo) {
        return result.achados().stream().filter(a -> a.codigo() == codigo).toList();
    }

    private static String textoComPontosDeCodigoDistintos(int quantidade) {
        StringBuilder texto = new StringBuilder();
        for (int i = 0; i < quantidade; i++) {
            texto.appendCodePoint(0x4E00 + i);
        }
        return texto.toString();
    }

    @Test
    void implementaAPortaDeEntradaDoCasoDeUso() {
        assertInstanceOf(EstruturarRelatoUseCase.class, service);
    }

    @Test
    void exigePortaDeEstruturacaoERelogio() {
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> new EstruturarRelatoService(null, Clock.systemUTC())),
                () -> assertThrows(NullPointerException.class,
                        () -> new EstruturarRelatoService(servico, null)));
    }

    @Test
    void rejeitaComandoNuloComoErroDeProgramacaoSemChamarAPorta() {
        assertThrows(NullPointerException.class, () -> service.estruturar(null));

        verifyNoInteractions(servico);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t", "relato\0com nulo", "a🚑\uD83D"})
    void entradaInvalidaEhRejeitadaAntesDeChamarOFornecedor(String descricao) {
        assertThrows(EstruturacaoRelatoEntradaInvalidaException.class,
                () -> service.estruturar(new EstruturarRelatoCommand(descricao)));

        verifyNoInteractions(servico);
    }

    @Test
    void entradaAcimaDoLimiteEhRejeitadaAntesDeChamarOFornecedor() {
        assertThrows(EstruturacaoRelatoEntradaInvalidaException.class,
                () -> service.estruturar(new EstruturarRelatoCommand("a".repeat(4001))));

        verifyNoInteractions(servico);
    }

    @Test
    void aceitaDescricaoComQuatroMilPontosDeCodigoEChamaOFornecedor() {
        String descricao = "🚑".repeat(4000);
        when(servico.extrair(any())).thenReturn(soQueixa(queixa(EstadoQueixaPrincipal.NAO_INFORMADO)));

        EstruturarRelatoResult result = service.estruturar(new EstruturarRelatoCommand(descricao));

        assertEquals(EstadoQueixaPrincipal.NAO_INFORMADO, result.queixaPrincipal().estado());
        verify(servico).extrair(descricao);
    }

    @Test
    void entregaAoFornecedorExatamenteOTextoNormalizadoUmaUnicaVez() {
        when(servico.extrair(any())).thenReturn(soQueixa(queixa(EstadoQueixaPrincipal.NAO_INFORMADO)));

        service.estruturar(new EstruturarRelatoCommand("  \n" + BASE + " \t"));

        verify(servico, times(1)).extrair(BASE);
        verifyNoMoreInteractions(servico);
    }

    @Test
    void identificaOContratoEUsaORelogioInjetadoComPrecisaoDeMicrossegundos() {
        EstruturarRelatoResult result = estruturar(BASE, soQueixa(queixa(EstadoQueixaPrincipal.NAO_INFORMADO)));

        assertAll(
                () -> assertEquals("ESTRUTURACAO_RELATO", result.tipoContrato()),
                () -> assertEquals(1, result.versaoContrato()),
                () -> assertEquals(AGORA_EM_MICROSSEGUNDOS, result.processadoEm()));
    }

    @Test
    void oInstanteDeProcessamentoAcompanhaORelogio() {
        Clock outro = Clock.fixed(Instant.parse("2030-12-31T23:59:59Z"), ZoneOffset.UTC);
        EstruturarRelatoService outroServico = new EstruturarRelatoService(servico, outro);
        when(servico.extrair(any())).thenReturn(soQueixa(queixa(EstadoQueixaPrincipal.NAO_INFORMADO)));

        assertEquals(Instant.parse("2030-12-31T23:59:59Z"),
                outroServico.estruturar(new EstruturarRelatoCommand(BASE)).processadoEm());
    }

    @Test
    void queixaInformadaTemValorDerivadoDaCitacaoValidadaEEvidenciaComPosicoes() {
        EstruturarRelatoResult result = estruturar(BASE,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto")));

        QueixaPrincipalExtraida queixa = result.queixaPrincipal();
        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.INFORMADO, queixa.estado()),
                () -> assertEquals("caiu da moto", queixa.valor()),
                () -> assertEquals(List.of(BASE_QUEIXA), queixa.evidencias()),
                () -> assertTrue(result.pendencias().isEmpty()));
    }

    @Test
    void valorDaQueixaNuncaVemDeParafraseDoFornecedor() {
        when(servico.extrair(any())).thenReturn(soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto")));

        QueixaPrincipalExtraida queixa = service.estruturar(new EstruturarRelatoCommand(BASE)).queixaPrincipal();

        assertTrue(BASE.contains(queixa.valor()));
    }

    @Test
    void queixaComVariasCitacoesOrdenaEvidenciasPelaPosicaoNoTextoEJuntaOsValores() {
        EstruturarRelatoResult result = estruturar(BASE,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "sangrando", "caiu da moto")));

        QueixaPrincipalExtraida queixa = result.queixaPrincipal();
        assertAll(
                () -> assertEquals(List.of(BASE_QUEIXA, BASE_SANGRANDO), queixa.evidencias()),
                () -> assertEquals("caiu da moto [...] sangrando", queixa.valor()));
    }

    @Test
    void citacaoComEspacosNasExtremidadesEhLocalizadaSemElesEOValorNaoOsCarrega() {
        EstruturarRelatoResult result = estruturar(BASE,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "  caiu da moto \n")));

        assertAll(
                () -> assertEquals(List.of(BASE_QUEIXA), result.queixaPrincipal().evidencias()),
                () -> assertEquals("caiu da moto", result.queixaPrincipal().valor()));
    }

    @Test
    void citacoesIdenticasNaMesmaPosicaoGeramUmaUnicaEvidencia() {
        EstruturarRelatoResult result = estruturar(BASE,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto", "caiu da moto")));

        assertEquals(List.of(BASE_QUEIXA), result.queixaPrincipal().evidencias());
    }

    @Test
    void desconhecimentoExplicitoDaQueixaTemEvidenciaESemValor() {
        EstruturarRelatoResult result = estruturar(BASE,
                soQueixa(queixa(EstadoQueixaPrincipal.DESCONHECIDO, "Não sei se perdeu os sentidos")));

        QueixaPrincipalExtraida queixa = result.queixaPrincipal();
        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.DESCONHECIDO, queixa.estado()),
                () -> assertNull(queixa.valor()),
                () -> assertEquals(List.of(BASE_NAO_SEI), queixa.evidencias()),
                () -> assertTrue(result.pendencias().isEmpty()));
    }

    @Test
    void queixaNaoExtraidaEhNaoInformadaSemValorEvidenciaOuPendencia() {
        EstruturarRelatoResult result = estruturar(BASE, soQueixa(queixa(EstadoQueixaPrincipal.NAO_INFORMADO)));

        QueixaPrincipalExtraida queixa = result.queixaPrincipal();
        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.NAO_INFORMADO, queixa.estado()),
                () -> assertNull(queixa.valor()),
                () -> assertTrue(queixa.evidencias().isEmpty()),
                () -> assertTrue(result.pendencias().isEmpty()));
    }

    @Test
    void queixaAmbiguaGeraPendenciaDeAmbiguidadeComAsMesmasEvidencias() {
        EstruturarRelatoResult result = estruturar(BASE,
                soQueixa(queixa(EstadoQueixaPrincipal.AMBIGUO, "sangrando")));

        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.AMBIGUO, result.queixaPrincipal().estado()),
                () -> assertNull(result.queixaPrincipal().valor()),
                () -> assertEquals(List.of(new PendenciaExtracao(AlvoPendencia.queixaPrincipal(),
                        MotivoPendencia.AMBIGUIDADE, List.of(BASE_SANGRANDO))), result.pendencias()));
    }

    @Test
    void achadoAfirmadoTemEvidenciaLocalizada() {
        EstruturarRelatoResult result = estruturar(BASE,
                soAchados(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando")));

        assertEquals(List.of(new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO,
                List.of(BASE_SANGRANDO))), achadosDe(result, CodigoAchado.SANGRAMENTO));
    }

    @Test
    void negativaExplicitaTemEvidenciaELocalizadaSemVirarAfirmacao() {
        EstruturarRelatoResult result = estruturar(BASE, soAchados(achado(
                CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE, "Não tem falta de ar")));

        assertEquals(List.of(new AchadoExtraido(CodigoAchado.DIFICULDADE_RESPIRATORIA,
                EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(BASE_SEM_FALTA_DE_AR))),
                achadosDe(result, CodigoAchado.DIFICULDADE_RESPIRATORIA));
    }

    @Test
    void desconhecimentoExplicitoDeAchadoTemEvidencia() {
        EstruturarRelatoResult result = estruturar(BASE, soAchados(achado(
                CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.DESCONHECIDO, "Não sei se perdeu os sentidos")));

        assertEquals(List.of(new AchadoExtraido(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.DESCONHECIDO,
                List.of(BASE_NAO_SEI))), achadosDe(result, CodigoAchado.ALTERACAO_RESPONSIVIDADE));
    }

    @Test
    void achadosNaoMencionadosFicamNaoInformadosSemEvidenciaENuncaComoNegativaClinica() {
        EstruturarRelatoResult result = estruturar(BASE,
                soAchados(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando")));

        List<AchadoExtraido> ausentes = result.achados().stream()
                .filter(a -> a.codigo() != CodigoAchado.SANGRAMENTO).toList();
        assertAll(
                () -> assertEquals(CodigoAchado.values().length - 1, ausentes.size()),
                () -> assertTrue(ausentes.stream().allMatch(a -> a.estado() == EstadoAchado.NAO_INFORMADO)),
                () -> assertTrue(ausentes.stream().allMatch(a -> a.evidencias().isEmpty())),
                () -> assertTrue(result.achados().stream()
                        .noneMatch(a -> a.estado() == EstadoAchado.NEGADO_EXPLICITAMENTE)));
    }

    @Test
    void semNenhumAchadoExtraidoTodosOsCodigosDoCatalogoSaoNaoInformadosEMantemSeOsCodigosExistentes() {
        EstruturarRelatoResult result = estruturar(BASE, soQueixa(queixa(EstadoQueixaPrincipal.NAO_INFORMADO)));

        assertEquals(
                Arrays.stream(CodigoAchado.values())
                        .map(c -> new AchadoExtraido(c, EstadoAchado.NAO_INFORMADO, List.of())).toList(),
                result.achados());
    }

    @Test
    void afirmacaoENegativaDoMesmoAchadoCoexistemEGeramPendenciaDeConflito() {
        EstruturarRelatoResult result = estruturar(CONFLITO, soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangra muito"),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, "não sangra")));

        assertAll(
                () -> assertEquals(List.of(
                        new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO,
                                List.of(CONFLITO_SANGRA_MUITO)),
                        new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE,
                                List.of(CONFLITO_NAO_SANGRA))),
                        achadosDe(result, CodigoAchado.SANGRAMENTO)),
                () -> assertEquals(List.of(new PendenciaExtracao(AlvoPendencia.achado(CodigoAchado.SANGRAMENTO),
                        MotivoPendencia.CONFLITO, List.of(CONFLITO_SANGRA_MUITO, CONFLITO_NAO_SANGRA))),
                        result.pendencias()));
    }

    @Test
    void conflitoNaoDependeDaOrdemEmQueOFornecedorListaAsDeclaracoes() {
        ExtracaoRelato direta = soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangra muito"),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, "não sangra"));
        ExtracaoRelato invertida = soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, "não sangra"),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangra muito"));
        when(servico.extrair(any())).thenReturn(direta, invertida);

        EstruturarRelatoResult primeiro = service.estruturar(new EstruturarRelatoCommand(CONFLITO));
        EstruturarRelatoResult segundo = service.estruturar(new EstruturarRelatoCommand(CONFLITO));

        assertEquals(primeiro, segundo);
    }

    @Test
    void evidenciaCompartilhadaEntreAfirmacaoENegativaApareceUmaUnicaVezNoConflito() {
        EstruturarRelatoResult result = estruturar(CONFLITO, soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangra muito"),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, "sangra muito", "não sangra")));

        assertEquals(List.of(CONFLITO_SANGRA_MUITO, CONFLITO_NAO_SANGRA), result.pendencias().get(0).evidencias());
    }

    @Test
    void conflitoSoOcorreParaOMesmoCodigo() {
        EstruturarRelatoResult result = estruturar(BASE, soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando"),
                achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE,
                        "Não tem falta de ar")));

        assertTrue(result.pendencias().isEmpty());
    }

    @Test
    void desconhecimentoConvivendoComAfirmacaoNaoGeraConflito() {
        EstruturarRelatoResult result = estruturar(CONFLITO, soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangra muito"),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO, "Depois disse que")));

        assertAll(
                () -> assertEquals(2, achadosDe(result, CodigoAchado.SANGRAMENTO).size()),
                () -> assertTrue(result.pendencias().isEmpty()));
    }

    @Test
    void ambiguidadeDeAchadoGeraPendenciaSemAlterarOEstadoDoAchado() {
        EstruturarRelatoResult result = estruturar(BASE, extracao(
                queixa(EstadoQueixaPrincipal.NAO_INFORMADO), List.of(),
                List.of(ambiguidade(CodigoAchado.SANGRAMENTO, "sangrando"))));

        assertAll(
                () -> assertEquals(List.of(new PendenciaExtracao(AlvoPendencia.achado(CodigoAchado.SANGRAMENTO),
                        MotivoPendencia.AMBIGUIDADE, List.of(BASE_SANGRANDO))), result.pendencias()),
                () -> assertEquals(List.of(new AchadoExtraido(CodigoAchado.SANGRAMENTO,
                        EstadoAchado.NAO_INFORMADO, List.of())), achadosDe(result, CodigoAchado.SANGRAMENTO)));
    }

    @Test
    void pendenciasSaoOrdenadasPorAlvoEMotivoDeFormaDeterministica() {
        EstruturarRelatoResult result = estruturar(CONFLITO, extracao(
                queixa(EstadoQueixaPrincipal.AMBIGUO, "Ele sangra muito"),
                List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangra muito"),
                        achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, "não sangra")),
                List.of(ambiguidade(CodigoAchado.SANGRAMENTO, "Depois disse que"))));

        assertEquals(
                List.of(
                        List.of(AlvoPendencia.queixaPrincipal(), MotivoPendencia.AMBIGUIDADE),
                        List.of(AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.AMBIGUIDADE),
                        List.of(AlvoPendencia.achado(CodigoAchado.SANGRAMENTO), MotivoPendencia.CONFLITO)),
                result.pendencias().stream().map(p -> List.of(p.alvo(), p.motivo())).toList());
    }

    @Test
    void ambiguidadeDuplicadaParaOMesmoAchadoEhRejeitada() {
        assertRejeitada(BASE, extracao(queixa(EstadoQueixaPrincipal.NAO_INFORMADO), List.of(), List.of(
                ambiguidade(CodigoAchado.SANGRAMENTO, "sangrando"),
                ambiguidade(CodigoAchado.SANGRAMENTO, "caiu da moto"))),
                "ambiguidades[1]", ExtracaoRelatoInvalidaException.DUPLICADO);
    }

    @Test
    void citacaoInexistenteNoTextoEhRejeitadaEmVezDeVirarResultado() {
        assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "fratura exposta")),
                "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.CITACAO_INEXISTENTE);
    }

    @Test
    void localizacaoDeCitacaoEhLiteralEDistingueMaiusculasDeMinusculas() {
        assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "CAIU DA MOTO")),
                "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.CITACAO_INEXISTENTE);
    }

    @Test
    void citacaoDeAchadoInexistenteIndicaOItemENaoReproduzOTextoNaMensagem() {
        ExtracaoRelatoInvalidaException erro = rejeitada(BASE, soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando", "segredo-do-paciente")));

        assertAll(
                () -> assertEquals("achados[0].citacoes[1]", erro.getCampo()),
                () -> assertEquals(ExtracaoRelatoInvalidaException.CITACAO_INEXISTENTE, erro.getCodigo()),
                () -> assertFalse(erro.getMessage().contains("segredo-do-paciente")));
    }

    @Test
    void citacaoQueOcorreMaisDeUmaVezNaoPodeSerDesambiguadaEEhRejeitada() {
        assertRejeitada(REPETIDO, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "Sangra")),
                "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.CITACAO_AMBIGUA);
    }

    @Test
    void ocorrenciasSobrepostasTambemTornamACitacaoAmbigua() {
        assertRejeitada("aaa", soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "aa")),
                "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.CITACAO_AMBIGUA);
    }

    @Test
    void contextoLiteralMaiorDesambiguaACitacaoERegistraAPosicaoDaOcorrenciaCerta() {
        EstruturarRelatoResult result = estruturar(REPETIDO,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "Sangra pouco")));

        assertEquals(List.of(new TrechoEvidencia(15, 27, "Sangra pouco")), result.queixaPrincipal().evidencias());
    }

    @Test
    void contextoQueCruzaOutraFraseTambemDesambigua() {
        EstruturarRelatoResult result = estruturar(REPETIDO,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "pouco. Sangra")));

        assertEquals(List.of(new TrechoEvidencia(22, 35, "pouco. Sangra")), result.queixaPrincipal().evidencias());
    }

    @Test
    void indicesSaoPontosDeCodigoUnicodeNaoUnidadesUtf16QuandoHaEmojiAntesDoTrecho() {
        EstruturarRelatoResult result = estruturar(EMOJI,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto")));

        TrechoEvidencia evidencia = result.queixaPrincipal().evidencias().get(0);
        assertAll(
                () -> assertEquals(9, evidencia.inicio()),
                () -> assertEquals(21, evidencia.fim()),
                () -> assertEquals(11, EMOJI.indexOf("caiu da moto")),
                () -> assertEquals("caiu da moto",
                        EMOJI.substring(EMOJI.offsetByCodePoints(0, evidencia.inicio()),
                                EMOJI.offsetByCodePoints(0, evidencia.fim()))));
    }

    @Test
    void montaResultadoQuandoCitacoesDeItensDiferentesSeSobrepoemComOMesmoTexto() {
        EstruturarRelatoResult result = estruturar(BASE, extracao(
                queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto"),
                List.of(
                        achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "Está sangrando"),
                        achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE,
                                "sangrando. Não tem falta de ar")),
                List.of(ambiguidade(CodigoAchado.ALTERACAO_RESPONSIVIDADE, "caiu da moto"))));

        assertAll(
                () -> assertEquals(List.of(new TrechoEvidencia(20, 34, "Está sangrando")),
                        achadosDe(result, CodigoAchado.SANGRAMENTO).get(0).evidencias()),
                () -> assertEquals(List.of(new TrechoEvidencia(25, 55, "sangrando. Não tem falta de ar")),
                        achadosDe(result, CodigoAchado.DIFICULDADE_RESPIRATORIA).get(0).evidencias()),
                () -> assertEquals(List.of(BASE_QUEIXA), result.queixaPrincipal().evidencias()),
                () -> assertEquals(1, result.pendencias().size()));
    }

    @Test
    void montaResultadoComCitacaoContidaEmOutraQuandoHaEmojiAntesDoTrecho() {
        EstruturarRelatoResult result = estruturar(EMOJI, extracao(
                queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto e sangra"),
                List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "caiu da moto")),
                List.of()));

        assertAll(
                () -> assertEquals(List.of(new TrechoEvidencia(9, 30, "caiu da moto e sangra")),
                        result.queixaPrincipal().evidencias()),
                () -> assertEquals(List.of(new TrechoEvidencia(9, 21, "caiu da moto")),
                        achadosDe(result, CodigoAchado.SANGRAMENTO).get(0).evidencias()));
    }

    @Test
    void citacaoQueContemEmojiTemTamanhoMedidoEmPontosDeCodigo() {
        EstruturarRelatoResult result = estruturar(EMOJI,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "🚑🚑 Homem")));

        assertEquals(List.of(new TrechoEvidencia(0, 8, "🚑🚑 Homem")), result.queixaPrincipal().evidencias());
    }

    @Test
    void asPosicoesSeReferemAoTextoNormalizadoENaoAoTextoOriginalComEspacosNasPontas() {
        EstruturarRelatoResult result = estruturar("   \n" + BASE,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto")));

        assertEquals(List.of(BASE_QUEIXA), result.queixaPrincipal().evidencias());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t"})
    void citacaoVaziaOuEmBrancoEhRejeitada(String citacao) {
        assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, citacao)),
                "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.CITACAO_VAZIA);
    }

    @Test
    void citacaoNulaEhRejeitada() {
        assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, (String) null)),
                "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.OBRIGATORIO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"caiu\0", "\uDE91", "caiu \uD83D"})
    void citacaoComCaractereNuloOuUnidadeSubstitutaIsoladaEhRejeitada(String citacao) {
        assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, citacao)),
                "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
    }

    @Test
    void aceitaTresCitacoesPorItem() {
        EstruturarRelatoResult result = estruturar(BASE, soQueixa(queixa(
                EstadoQueixaPrincipal.INFORMADO, "caiu da moto", "sangrando", "Não tem falta de ar")));

        assertEquals(3, result.queixaPrincipal().evidencias().size());
    }

    @Test
    void rejeitaQuatroCitacoesPorItemEmQueixaAchadoEAmbiguidade() {
        String[] quatro = {"caiu da moto", "sangrando", "Não tem falta de ar", "Não sei se perdeu os sentidos"};

        assertAll(
                () -> assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, quatro)),
                        "queixaPrincipal.citacoes", ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO),
                () -> assertRejeitada(BASE, soAchados(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, quatro)),
                        "achados[0].citacoes", ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO),
                () -> assertRejeitada(BASE, extracao(queixa(EstadoQueixaPrincipal.NAO_INFORMADO), List.of(),
                        List.of(ambiguidade(CodigoAchado.SANGRAMENTO, quatro))),
                        "ambiguidades[0].citacoes", ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO));
    }

    @Test
    void aceitaCitacaoComQuatrocentosPontosDeCodigoERejeitaComQuatrocentosEUm() {
        String texto = textoComPontosDeCodigoDistintos(450);
        String quatrocentos = texto.substring(0, texto.offsetByCodePoints(0, 400));
        String quatrocentosEUm = texto.substring(0, texto.offsetByCodePoints(0, 401));
        EstruturarRelatoResult aceita = estruturar(texto,
                soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, quatrocentos)));

        assertAll(
                () -> assertEquals(new TrechoEvidencia(0, 400, quatrocentos),
                        aceita.queixaPrincipal().evidencias().get(0)),
                () -> assertRejeitada(texto, soQueixa(queixa(EstadoQueixaPrincipal.INFORMADO, quatrocentosEUm)),
                        "queixaPrincipal.citacoes[0]", ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO));
    }

    @Test
    void achadoDoFornecedorNaoPodeSerNaoInformadoPoisAAusenciaEPreenchidaPelaAplicacao() {
        assertRejeitada(BASE, soAchados(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO)),
                "achados[0].estado", ExtracaoRelatoInvalidaException.ESTADO_NAO_PERMITIDO);
    }

    @Test
    void queixaNaoInformadaNaoAceitaCitacoes() {
        assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.NAO_INFORMADO, "caiu da moto")),
                "queixaPrincipal.citacoes", ExtracaoRelatoInvalidaException.EVIDENCIA_NAO_PERMITIDA);
    }

    @ParameterizedTest
    @ValueSource(strings = {"INFORMADO", "DESCONHECIDO", "AMBIGUO"})
    void queixaComDeclaracaoExigeCitacao(String estado) {
        assertRejeitada(BASE, soQueixa(queixa(EstadoQueixaPrincipal.valueOf(estado))),
                "queixaPrincipal.citacoes", ExtracaoRelatoInvalidaException.EVIDENCIA_OBRIGATORIA);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AFIRMADO", "NEGADO_EXPLICITAMENTE", "DESCONHECIDO"})
    void achadoComDeclaracaoExigeCitacao(String estado) {
        assertRejeitada(BASE, soAchados(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.valueOf(estado))),
                "achados[0].citacoes", ExtracaoRelatoInvalidaException.EVIDENCIA_OBRIGATORIA);
    }

    @Test
    void ambiguidadeExigeCitacao() {
        assertRejeitada(BASE, extracao(queixa(EstadoQueixaPrincipal.NAO_INFORMADO), List.of(),
                List.of(ambiguidade(CodigoAchado.SANGRAMENTO))),
                "ambiguidades[0].citacoes", ExtracaoRelatoInvalidaException.EVIDENCIA_OBRIGATORIA);
    }

    @Test
    void parCodigoEstadoDuplicadoEhRejeitadoMasEstadosDiferentesDoMesmoCodigoSaoAceitos() {
        assertRejeitada(BASE, soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando"),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "caiu da moto")),
                "achados[1]", ExtracaoRelatoInvalidaException.DUPLICADO);
    }

    static Stream<Arguments> extracoesEstruturalmenteInvalidas() {
        QueixaPrincipalCandidata queixaValida = queixa(EstadoQueixaPrincipal.NAO_INFORMADO);
        AchadoCandidato achadoValido = achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando");
        return Stream.of(
                Arguments.of("extracao", null),
                Arguments.of("queixaPrincipal", new ExtracaoRelato(null, List.of(), List.of())),
                Arguments.of("queixaPrincipal.estado",
                        soQueixa(new QueixaPrincipalCandidata(null, List.of()))),
                Arguments.of("queixaPrincipal.citacoes",
                        soQueixa(new QueixaPrincipalCandidata(EstadoQueixaPrincipal.NAO_INFORMADO, null))),
                Arguments.of("achados", new ExtracaoRelato(queixaValida, null, List.of())),
                Arguments.of("achados[0]", new ExtracaoRelato(queixaValida,
                        Arrays.asList((AchadoCandidato) null), List.of())),
                Arguments.of("achados[0].codigo", new ExtracaoRelato(queixaValida,
                        List.of(new AchadoCandidato(null, EstadoAchado.AFIRMADO, List.of("sangrando"))), List.of())),
                Arguments.of("achados[0].estado", new ExtracaoRelato(queixaValida,
                        List.of(new AchadoCandidato(CodigoAchado.SANGRAMENTO, null, List.of("sangrando"))),
                        List.of())),
                Arguments.of("achados[0].citacoes", new ExtracaoRelato(queixaValida,
                        List.of(new AchadoCandidato(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, null)),
                        List.of())),
                Arguments.of("ambiguidades", new ExtracaoRelato(queixaValida, List.of(achadoValido), null)),
                Arguments.of("ambiguidades[0]", new ExtracaoRelato(queixaValida, List.of(),
                        Arrays.asList((AmbiguidadeCandidata) null))),
                Arguments.of("ambiguidades[0].codigo", new ExtracaoRelato(queixaValida, List.of(),
                        List.of(new AmbiguidadeCandidata(null, List.of("sangrando"))))),
                Arguments.of("ambiguidades[0].citacoes", new ExtracaoRelato(queixaValida, List.of(),
                        List.of(new AmbiguidadeCandidata(CodigoAchado.SANGRAMENTO, null)))));
    }

    @ParameterizedTest
    @MethodSource("extracoesEstruturalmenteInvalidas")
    void respostaIncompletaOuMalFormadaDoFornecedorEhRejeitadaNaIntegraENuncaViraTudoNaoInformado(
            String campo, ExtracaoRelato extracao) {
        assertRejeitada(BASE, extracao, campo, ExtracaoRelatoInvalidaException.OBRIGATORIO);
    }

    @Test
    void umItemInvalidoRejeitaTodaAExtracaoMesmoComItensValidos() {
        assertRejeitada(BASE, soAchados(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando"),
                achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.AFIRMADO, "trecho que nao existe")),
                "achados[1].citacoes[0]", ExtracaoRelatoInvalidaException.CITACAO_INEXISTENTE);
    }

    @Test
    void propagaAFalhaConhecidaDoFornecedorSemTraduzirSemEncapsularENemRepetir() {
        EstruturacaoRelatoIndisponivelException falha = new EstruturacaoRelatoIndisponivelException(
                new IllegalStateException("detalhe interno do fornecedor"));
        when(servico.extrair(any())).thenThrow(falha);

        EstruturacaoRelatoIndisponivelException erro = assertThrows(EstruturacaoRelatoIndisponivelException.class,
                () -> service.estruturar(new EstruturarRelatoCommand(BASE)));

        assertSame(falha, erro);
        verify(servico, times(1)).extrair(any());
        verifyNoMoreInteractions(servico);
    }

    @Test
    void falhaInesperadaDoFornecedorNaoEMascaradaPorResultadoClinicoFicticio() {
        IllegalStateException falha = new IllegalStateException("falha");
        when(servico.extrair(any())).thenThrow(falha);

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> service.estruturar(new EstruturarRelatoCommand(BASE)));

        assertSame(falha, erro);
    }

    @Test
    void resultadoEhImutavel() {
        EstruturarRelatoResult result = estruturar(CONFLITO, extracao(
                queixa(EstadoQueixaPrincipal.INFORMADO, "Ele sangra muito"),
                List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangra muito"),
                        achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, "não sangra")),
                List.of()));

        AchadoExtraido achado = result.achados().get(0);
        PendenciaExtracao pendencia = result.pendencias().get(0);
        assertAll(
                () -> assertThrows(UnsupportedOperationException.class, () -> result.achados().clear()),
                () -> assertThrows(UnsupportedOperationException.class, () -> result.pendencias().clear()),
                () -> assertThrows(UnsupportedOperationException.class, () -> achado.evidencias().clear()),
                () -> assertThrows(UnsupportedOperationException.class, () -> pendencia.evidencias().clear()),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> result.queixaPrincipal().evidencias().clear()));
    }

    @Test
    void resultadoNaoSofreAlteracaoPorMudancasPosterioresNasListasDoFornecedor() {
        List<AchadoCandidato> achados = new ArrayList<>(List.of(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando")));
        ExtracaoRelato extracao = extracao(queixa(EstadoQueixaPrincipal.NAO_INFORMADO), achados, List.of());
        EstruturarRelatoResult result = estruturar(BASE, extracao);

        achados.clear();

        assertEquals(EstadoAchado.AFIRMADO, achadosDe(result, CodigoAchado.SANGRAMENTO).get(0).estado());
    }

    @Test
    void mesmaEntradaProduzResultadosIguaisIndependenteDaOrdemDeItensDoFornecedor() {
        ExtracaoRelato umaOrdem = extracao(queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto"),
                List.of(achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.DESCONHECIDO,
                                "Não sei se perdeu os sentidos"),
                        achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando")),
                List.of());
        ExtracaoRelato outraOrdem = extracao(queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto"),
                List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando"),
                        achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.DESCONHECIDO,
                                "Não sei se perdeu os sentidos")),
                List.of());
        when(servico.extrair(any())).thenReturn(umaOrdem, outraOrdem);

        EstruturarRelatoResult primeiro = service.estruturar(new EstruturarRelatoCommand(BASE));
        EstruturarRelatoResult segundo = service.estruturar(new EstruturarRelatoCommand(BASE));

        assertAll(
                () -> assertEquals(primeiro, segundo),
                () -> assertEquals(
                        List.of(CodigoAchado.SANGRAMENTO, CodigoAchado.DIFICULDADE_RESPIRATORIA,
                                CodigoAchado.ALTERACAO_RESPONSIVIDADE),
                        primeiro.achados().stream().map(AchadoExtraido::codigo).toList()));
    }

    @Test
    void resultadoNaoPossuiNenhumCampoDeClassificacaoClinica() {
        List<Class<?>> tipos = List.of(EstruturarRelatoResult.class, QueixaPrincipalExtraida.class,
                AchadoExtraido.class, PendenciaExtracao.class, AlvoPendencia.class, TrechoEvidencia.class);
        List<String> proibidos = List.of("gravidade", "prioridade", "manchester", "diagnostico", "diagnóstico",
                "conduta", "despacho", "risco", "classificacao", "classificação", "indicacao", "indicação");

        List<String> componentes = tipos.stream()
                .flatMap(tipo -> Arrays.stream(tipo.getRecordComponents()))
                .map(RecordComponent::getName)
                .map(nome -> nome.toLowerCase(Locale.ROOT))
                .toList();

        assertTrue(componentes.stream().noneMatch(
                nome -> proibidos.stream().anyMatch(nome::contains)), componentes::toString);
    }

    @Test
    void exemploDaDocumentacaoProduzOsIntervalosPublicados() {
        String descricao = "Homem caiu da moto 🚑 e está sangrando muito da perna. Disse que não tem falta de ar. "
                + "Depois falou que está sem ar. Não sei se desmaiou.";
        TrechoEvidencia caiuDaMoto = new TrechoEvidencia(6, 18, "caiu da moto");
        TrechoEvidencia sangrando = new TrechoEvidencia(28, 52, "sangrando muito da perna");
        TrechoEvidencia semFaltaDeAr = new TrechoEvidencia(64, 83, "não tem falta de ar");
        TrechoEvidencia semAr = new TrechoEvidencia(102, 113, "está sem ar");
        TrechoEvidencia naoSei = new TrechoEvidencia(115, 134, "Não sei se desmaiou");

        EstruturarRelatoResult result = estruturar(descricao, extracao(
                queixa(EstadoQueixaPrincipal.INFORMADO, "caiu da moto"),
                List.of(achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE,
                                "não tem falta de ar"),
                        achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.AFIRMADO, "está sem ar"),
                        achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, "sangrando muito da perna"),
                        achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.DESCONHECIDO,
                                "Não sei se desmaiou")),
                List.of()));

        assertAll(
                () -> assertEquals(new QueixaPrincipalExtraida(EstadoQueixaPrincipal.INFORMADO, "caiu da moto",
                        List.of(caiuDaMoto)), result.queixaPrincipal()),
                () -> assertEquals(List.of(
                        new AchadoExtraido(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(sangrando)),
                        new AchadoExtraido(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.AFIRMADO,
                                List.of(semAr)),
                        new AchadoExtraido(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE,
                                List.of(semFaltaDeAr)),
                        new AchadoExtraido(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.DESCONHECIDO,
                                List.of(naoSei))), result.achados()),
                () -> assertEquals(List.of(new PendenciaExtracao(
                        AlvoPendencia.achado(CodigoAchado.DIFICULDADE_RESPIRATORIA), MotivoPendencia.CONFLITO,
                        List.of(semFaltaDeAr, semAr))), result.pendencias()));
    }
}
