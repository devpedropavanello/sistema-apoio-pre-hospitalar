package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConsultarOcorrenciaServiceTest {

    private static final OcorrenciaId ID = new OcorrenciaId(UUID.fromString("11111111-2222-3333-4444-555555555555"));
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final String DESCRICAO = "Queda de moto";
    private static final String TELEFONE = "+5511999999999";

    @Mock
    private OcorrenciaConsultaRepository consultaRepository;

    private ConsultarOcorrenciaService service;

    @BeforeEach
    void setUp() {
        service = new ConsultarOcorrenciaService(consultaRepository);
    }

    private static Localizacao coordenadas() {
        return Localizacao.create(-23.55, -46.63, null);
    }

    private static OcorrenciaDetalheResult detalhe(String descricao, Localizacao localizacao) {
        return new OcorrenciaDetalheResult(
                ID, descricao, TELEFONE, localizacao, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);
    }

    private OcorrenciaDetalheResult consultarPersistido(OcorrenciaDetalheResult persistido) {
        when(consultaRepository.buscarPorId(ID)).thenReturn(Optional.of(persistido));
        return service.consultar(ID);
    }

    @Test
    void retornaOsDadosPersistidosQuandoAOcorrenciaExiste() {
        OcorrenciaDetalheResult persistido = detalhe(DESCRICAO, coordenadas());

        OcorrenciaDetalheResult result = consultarPersistido(persistido);

        assertSame(persistido, result);
        verify(consultaRepository).buscarPorId(ID);
        verifyNoMoreInteractions(consultaRepository);
    }

    @Test
    void lancaExcecaoEspecificaQuandoAOcorrenciaNaoExiste() {
        when(consultaRepository.buscarPorId(ID)).thenReturn(Optional.empty());

        OcorrenciaNaoEncontradaException e =
                assertThrows(OcorrenciaNaoEncontradaException.class, () -> service.consultar(ID));

        assertAll(
                () -> assertEquals(ID, e.getOcorrenciaId()),
                () -> assertTrue(e.getMessage().contains(ID.value().toString())));
        verify(consultaRepository).buscarPorId(ID);
        verifyNoMoreInteractions(consultaRepository);
    }

    @Test
    void rejeitaIdentificadorNuloSemConsultarAPorta() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> service.consultar(null));

        assertEquals("Identificador da ocorrência não pode ser nulo", e.getMessage());
        verifyNoInteractions(consultaRepository);
    }

    @Test
    void naoNormalizaNovamenteADescricaoPersistida() {
        String descricao = "  Queda de moto\ncom  espaços internos  ";

        OcorrenciaDetalheResult result = consultarPersistido(detalhe(descricao, coordenadas()));

        assertEquals(descricao, result.descricao());
    }

    @Test
    void preservaOTelefoneDeContato() {
        OcorrenciaDetalheResult result = consultarPersistido(detalhe(DESCRICAO, coordenadas()));

        assertEquals(TELEFONE, result.telefoneContato());
    }

    @Test
    void preservaLocalizacaoComCoordenadasEEndereco() {
        Localizacao localizacao = Localizacao.create(-23.55, -46.63, "Rua A, 10");

        Localizacao result = consultarPersistido(detalhe(DESCRICAO, localizacao)).localizacao();

        assertAll(
                () -> assertSame(localizacao, result),
                () -> assertEquals(-23.55, result.latitude().orElseThrow()),
                () -> assertEquals(-46.63, result.longitude().orElseThrow()),
                () -> assertEquals("Rua A, 10", result.enderecoInformado().orElseThrow()));
    }

    @Test
    void preservaLocalizacaoSomenteComEndereco() {
        Localizacao localizacao = Localizacao.create(null, null, "Rua A, 10");

        Localizacao result = consultarPersistido(detalhe(DESCRICAO, localizacao)).localizacao();

        assertAll(
                () -> assertTrue(result.latitude().isEmpty()),
                () -> assertTrue(result.longitude().isEmpty()),
                () -> assertEquals("Rua A, 10", result.enderecoInformado().orElseThrow()));
    }

    @Test
    void preservaLocalizacaoSomenteComCoordenadas() {
        Localizacao result = consultarPersistido(detalhe(DESCRICAO, coordenadas())).localizacao();

        assertAll(
                () -> assertEquals(-23.55, result.latitude().orElseThrow()),
                () -> assertEquals(-46.63, result.longitude().orElseThrow()),
                () -> assertTrue(result.enderecoInformado().isEmpty()));
    }

    @Test
    void preservaCoordenadasZeroQuandoInformadas() {
        Localizacao localizacao = Localizacao.create(0.0, 0.0, null);

        Localizacao result = consultarPersistido(detalhe(DESCRICAO, localizacao)).localizacao();

        assertAll(
                () -> assertEquals(Optional.of(0.0), result.latitude()),
                () -> assertEquals(Optional.of(0.0), result.longitude()));
    }

    @Test
    void naoConverteAusenciaDeCoordenadasEmZero() {
        Localizacao localizacao = Localizacao.create(null, null, "Rua A, 10");

        Localizacao result = consultarPersistido(detalhe(DESCRICAO, localizacao)).localizacao();

        assertAll(
                () -> assertFalse(result.latitude().isPresent()),
                () -> assertFalse(result.longitude().isPresent()),
                () -> assertNull(result.latitude().orElse(null)),
                () -> assertNull(result.longitude().orElse(null)));
    }

    @Test
    void preservaOStatusPersistido() {
        for (StatusOcorrencia status : StatusOcorrencia.values()) {
            OcorrenciaDetalheResult persistido =
                    new OcorrenciaDetalheResult(ID, DESCRICAO, TELEFONE, coordenadas(), status, REGISTRADA_EM);

            assertEquals(status, consultarPersistido(persistido).status());
        }
    }

    @Test
    void preservaOInstanteDeRegistroComPrecisaoDeMicrossegundos() {
        OcorrenciaDetalheResult result = consultarPersistido(detalhe(DESCRICAO, coordenadas()));

        assertAll(
                () -> assertEquals(REGISTRADA_EM, result.registradaEm()),
                () -> assertEquals(123_456_000, result.registradaEm().getNano()));
    }

    @Test
    void propagaFalhaTecnicaDaPortaSemConverterEmAusencia() {
        IllegalStateException falha = new IllegalStateException("falha técnica simulada");
        when(consultaRepository.buscarPorId(ID)).thenThrow(falha);

        RuntimeException propagada = assertThrows(RuntimeException.class, () -> service.consultar(ID));

        assertAll(
                () -> assertSame(falha, propagada),
                () -> assertFalse(propagada instanceof OcorrenciaNaoEncontradaException));
    }

    @Test
    void naoDependeDePortaDeEscritaNemDeIaNemDePreAvaliacao() {
        Class<?>[] parametrosDoConstrutor = ConsultarOcorrenciaService.class.getConstructors()[0].getParameterTypes();
        Set<Class<?>> tiposDosCampos = Arrays.stream(ConsultarOcorrenciaService.class.getDeclaredFields())
                .map(Field::getType)
                .collect(Collectors.toSet());

        assertAll(
                () -> assertEquals(1, ConsultarOcorrenciaService.class.getConstructors().length),
                () -> assertArrayEquals(new Class<?>[] {OcorrenciaConsultaRepository.class}, parametrosDoConstrutor),
                () -> assertEquals(Set.of(OcorrenciaConsultaRepository.class), tiposDosCampos),
                () -> assertFalse(OcorrenciaRepository.class.isAssignableFrom(OcorrenciaConsultaRepository.class)),
                () -> assertInstanceOf(ConsultarOcorrenciaUseCase.class, service));
    }

    @Test
    void portaDeConsultaExpoeSomenteBuscaPorIdEListagem() {
        Set<String> operacoes = Arrays.stream(OcorrenciaConsultaRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());

        assertEquals(Set.of("buscarPorId", "listar"), operacoes);
    }

    @Test
    void resultadoExpoeSomenteOsDadosDeLeituraPersistidos() {
        Set<String> componentes = Arrays.stream(OcorrenciaDetalheResult.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());
        boolean expoeInfraestrutura = Arrays.stream(OcorrenciaDetalheResult.class.getRecordComponents())
                .anyMatch(c -> c.getType().getPackageName().contains(".infrastructure."));

        assertAll(
                () -> assertEquals(
                        Set.of("id", "descricao", "telefoneContato", "localizacao", "status", "registradaEm",
                                "avaliacao"),
                        componentes),
                () -> assertFalse(expoeInfraestrutura));
    }

    @Test
    void resultadoRejeitaValoresObrigatoriosNulosSemSubstituirPorPadrao() {
        assertAll(
                () -> assertThrows(NullPointerException.class, () -> new OcorrenciaDetalheResult(
                        null, DESCRICAO, TELEFONE, coordenadas(), StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                () -> assertThrows(NullPointerException.class, () -> new OcorrenciaDetalheResult(
                        ID, null, TELEFONE, coordenadas(), StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                () -> assertThrows(NullPointerException.class, () -> new OcorrenciaDetalheResult(
                        ID, DESCRICAO, null, coordenadas(), StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                () -> assertThrows(NullPointerException.class, () -> new OcorrenciaDetalheResult(
                        ID, DESCRICAO, TELEFONE, null, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                () -> assertThrows(NullPointerException.class, () -> new OcorrenciaDetalheResult(
                        ID, DESCRICAO, TELEFONE, coordenadas(), null, REGISTRADA_EM)),
                () -> assertThrows(NullPointerException.class, () -> new OcorrenciaDetalheResult(
                        ID, DESCRICAO, TELEFONE, coordenadas(), StatusOcorrencia.RECEBIDA, null)));
    }

    @Test
    void preservaAAvaliacaoPersistidaQuandoProjetada() {
        Instant avaliadaEm = Instant.parse("2026-01-01T13:00:00.654321Z");
        String observacoes = "Observações\ncom acentuação: ação";
        OcorrenciaDetalheResult persistido = new OcorrenciaDetalheResult(
                ID, DESCRICAO, TELEFONE, coordenadas(), StatusOcorrencia.AVALIADA, REGISTRADA_EM,
                new OcorrenciaDetalheResult.Avaliacao(observacoes, avaliadaEm));

        OcorrenciaDetalheResult result = consultarPersistido(persistido);

        assertAll(
                () -> assertSame(persistido, result),
                () -> assertEquals(observacoes, result.avaliacao().observacoes()),
                () -> assertEquals(avaliadaEm, result.avaliacao().avaliadaEm()));
    }

    @Test
    void construtorDeSeisCamposMantemAAvaliacaoAusente() {
        assertNull(detalhe(DESCRICAO, coordenadas()).avaliacao());
    }

    @Test
    void avaliacaoDoResultadoExpoeSomenteObservacoesEInstante() {
        Set<String> componentes = Arrays.stream(OcorrenciaDetalheResult.Avaliacao.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());

        assertAll(
                () -> assertEquals(Set.of("observacoes", "avaliadaEm"), componentes),
                () -> assertThrows(NullPointerException.class,
                        () -> new OcorrenciaDetalheResult.Avaliacao(null, REGISTRADA_EM)),
                () -> assertThrows(NullPointerException.class,
                        () -> new OcorrenciaDetalheResult.Avaliacao("Observações", null)));
    }

    @Test
    void consultaEhExecutadaEmTransacaoSomenteLeitura() throws NoSuchMethodException {
        Transactional transacional = ConsultarOcorrenciaService.class
                .getMethod("consultar", OcorrenciaId.class)
                .getAnnotation(Transactional.class);

        assertNotNull(transacional);
        assertTrue(transacional.readOnly());
    }

    @Test
    void rejeitaPortaDeConsultaNula() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> new ConsultarOcorrenciaService(null));

        assertEquals("Repositório de consulta de ocorrências não pode ser nulo", e.getMessage());
    }

    @Test
    void mensagemDaExcecaoNaoContemDadosDaOcorrencia() {
        OcorrenciaNaoEncontradaException e = new OcorrenciaNaoEncontradaException(ID);

        assertEquals("Ocorrência não encontrada: " + ID.value(), e.getMessage());
    }
}
