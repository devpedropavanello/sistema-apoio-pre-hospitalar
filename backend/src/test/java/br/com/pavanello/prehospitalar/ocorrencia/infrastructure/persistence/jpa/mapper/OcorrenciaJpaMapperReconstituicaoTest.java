package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.OcorrenciaResumoProjecao;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OcorrenciaJpaMapperReconstituicaoTest {

    private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000032");
    private static final String DESCRICAO = " \tDescrição histórica 😀 \n";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456789Z");
    private static final Instant AVALIADA_EM = REGISTRADA_EM.plusNanos(1);
    private static final String OBSERVACOES = "Observação sintética 😀\ncom conteúdo interno";
    private static final String ISSUER = " https://Emissor.Teste/Realm/" + "😀".repeat(300) + " ";
    private static final String SUBJECT = " Sujeito-ABC 😀 ";

    private final OcorrenciaJpaMapper mapper = new OcorrenciaJpaMapper();

    @Test
    void reconstituiRecebidaSemModificarValoresPersistidos() {
        OcorrenciaJpaEntity entity = new OcorrenciaJpaEntity(
                ID, DESCRICAO, TELEFONE, -23.55, -46.63, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        Ocorrencia ocorrencia = mapper.toDomain(entity);

        assertAll(
                () -> assertEquals(ID, ocorrencia.id().value()),
                () -> assertEquals(DESCRICAO, ocorrencia.descricao()),
                () -> assertEquals(TELEFONE, ocorrencia.telefoneContato()),
                () -> assertEquals(-23.55, ocorrencia.localizacao().latitude().orElseThrow()),
                () -> assertEquals(-46.63, ocorrencia.localizacao().longitude().orElseThrow()),
                () -> assertEquals(ENDERECO, ocorrencia.localizacao().enderecoInformado().orElseThrow()),
                () -> assertEquals(REGISTRADA_EM, ocorrencia.registradaEm()),
                () -> assertEquals(StatusOcorrencia.RECEBIDA, ocorrencia.status()),
                () -> assertTrue(ocorrencia.avaliacao().isEmpty()));
    }

    @Test
    void reconstituiAvaliadaComAutoriaExataEIssuerLongo() {
        OcorrenciaJpaEntity entity = new OcorrenciaJpaEntity(
                ID, DESCRICAO, TELEFONE, -23.55, -46.63, ENDERECO, StatusOcorrencia.AVALIADA, REGISTRADA_EM,
                OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT, "REGULADOR");

        Ocorrencia ocorrencia = mapper.toDomain(entity);

        assertAll(
                () -> assertEquals(StatusOcorrencia.AVALIADA, ocorrencia.status()),
                () -> assertEquals(DESCRICAO, ocorrencia.descricao()),
                () -> assertEquals(OBSERVACOES, ocorrencia.avaliacao().orElseThrow().observacoes()),
                () -> assertEquals(AVALIADA_EM, ocorrencia.avaliacao().orElseThrow().avaliadaEm()),
                () -> assertEquals(ISSUER, ocorrencia.avaliacao().orElseThrow().autor().issuer()),
                () -> assertEquals(SUBJECT, ocorrencia.avaliacao().orElseThrow().autor().subject()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"observacoes", "instante", "issuer", "subject", "papel"})
    void rejeitaCadaCampoObrigatorioDaAvaliacaoAusente(String campo) {
        OcorrenciaJpaEntity entity = avaliada(
                campo.equals("observacoes") ? null : OBSERVACOES,
                campo.equals("instante") ? null : AVALIADA_EM,
                campo.equals("issuer") ? null : ISSUER,
                campo.equals("subject") ? null : SUBJECT,
                campo.equals("papel") ? null : "REGULADOR");

        assertInconsistente(entity);
    }

    @ParameterizedTest
    @ValueSource(strings = {"observacoes", "instante", "issuer", "subject", "papel", "todos"})
    void rejeitaRecebidaComQualquerCampoDeAvaliacaoPreenchido(String campo) {
        OcorrenciaJpaEntity entity = new OcorrenciaJpaEntity(
                ID, DESCRICAO, TELEFONE, null, null, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM,
                campo.equals("observacoes") || campo.equals("todos") ? OBSERVACOES : null,
                campo.equals("instante") || campo.equals("todos") ? AVALIADA_EM : null,
                campo.equals("issuer") || campo.equals("todos") ? ISSUER : null,
                campo.equals("subject") || campo.equals("todos") ? SUBJECT : null,
                campo.equals("papel") || campo.equals("todos") ? "REGULADOR" : null);

        assertInconsistente(entity);
    }

    @Test
    void rejeitaAvaliadaComAvaliacaoInteiramenteAusente() {
        assertInconsistente(avaliada(null, null, null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"regulador", "Regulador", "MEDICO", "ADMINISTRADOR", "", " REGULADOR", "REGULADOR "})
    void rejeitaPapelOperacionalInvalidoSemNormalizar(String papel) {
        assertInconsistente(avaliada(OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT, papel));
    }

    @ParameterizedTest
    @ValueSource(strings = {" observação", "observação ", "\tobservação", "observação\n", "　observação　",
            "", " \t", "observação\0", "observação\uD83D"})
    void rejeitaObservacoesInvalidasOuNaoCanonicasEmVezDeCorrigir(String observacoes) {
        assertInconsistente(avaliada(observacoes, AVALIADA_EM, ISSUER, SUBJECT, "REGULADOR"));
    }

    @Test
    void rejeitaObservacoesAcimaDoLimiteSemTruncar() {
        assertInconsistente(avaliada("😀".repeat(4001), AVALIADA_EM, ISSUER, SUBJECT, "REGULADOR"));
    }

    @Test
    void preservaObservacoesNoLimiteComCaracteresNaoWhitespaceJava() {
        String observacoes = "\u00a0" + "😀".repeat(3998) + "\u00a0";

        assertEquals(observacoes, mapper.toDomain(avaliada(observacoes, AVALIADA_EM, ISSUER, SUBJECT, "REGULADOR"))
                .avaliacao().orElseThrow().observacoes());
    }

    @Test
    void aceitaSubjectNoLimiteDe255PontosDeCodigoSuplementares() {
        String subject = "😀".repeat(255);

        assertEquals(subject, mapper.toDomain(avaliada(OBSERVACOES, AVALIADA_EM, ISSUER, subject, "REGULADOR"))
                .avaliacao().orElseThrow().autor().subject());
    }

    @Test
    void rejeitaSubjectAcimaDoLimiteSemTruncar() {
        assertInconsistente(avaliada(OBSERVACOES, AVALIADA_EM, ISSUER, "😀".repeat(256), "REGULADOR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " \t\n", "identificador\0", "identificador\uD83D"})
    void rejeitaAutoriaInvalidaPreservandoCausaSemExporValores(String valor) {
        assertInstanceOf(OcorrenciaInvalidaException.class,
                assertInconsistente(avaliada(OBSERVACOES, AVALIADA_EM, valor, SUBJECT, "REGULADOR")).getCause());
        assertInstanceOf(OcorrenciaInvalidaException.class,
                assertInconsistente(avaliada(OBSERVACOES, AVALIADA_EM, ISSUER, valor, "REGULADOR")).getCause());
    }

    @Test
    void preservaDiferencasDeCaixaDaAutoria() {
        var maiuscula = mapper.toDomain(avaliada(OBSERVACOES, AVALIADA_EM, " Emissor 😀 ", " Sujeito 😀 ", "REGULADOR"))
                .avaliacao().orElseThrow().autor();
        var minuscula = mapper.toDomain(avaliada(OBSERVACOES, AVALIADA_EM, " emissor 😀 ", " sujeito 😀 ", "REGULADOR"))
                .avaliacao().orElseThrow().autor();

        assertFalse(maiuscula.equals(minuscula));
        assertEquals(" Emissor 😀 ", maiuscula.issuer());
        assertEquals(" Sujeito 😀 ", maiuscula.subject());
        assertEquals(" emissor 😀 ", minuscula.issuer());
        assertEquals(" sujeito 😀 ", minuscula.subject());
    }

    @Test
    void rejeitaInstanteAnteriorAoRegistroPreservandoCausa() {
        var erro = assertInconsistente(avaliada(OBSERVACOES, REGISTRADA_EM.minusNanos(1), ISSUER, SUBJECT, "REGULADOR"));

        var causa = assertInstanceOf(OcorrenciaInvalidaException.class, erro.getCause());
        assertEquals("avaliadaEm", causa.getCampo());
        assertEquals("ANTERIOR_AO_REGISTRO", causa.getCodigo());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("originaisInvalidos")
    void rejeitaCamposOriginaisInvalidosComoInconsistenciaDePersistencia(String cenario, OcorrenciaJpaEntity entity) {
        assertThrows(DadosPersistidosInconsistentesException.class, () -> mapper.toDomain(entity));
    }

    static Stream<Arguments> originaisInvalidos() {
        return Stream.of(
                Arguments.of("id ausente", recebida(null, DESCRICAO, TELEFONE, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                Arguments.of("descricao ausente", recebida(ID, null, TELEFONE, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                Arguments.of("descricao em branco admitida pela V1", recebida(ID, "\t", TELEFONE, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                Arguments.of("telefone ausente", recebida(ID, DESCRICAO, null, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                Arguments.of("telefone invalido", recebida(ID, DESCRICAO, "telefone-sintetico", ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                Arguments.of("localizacao ausente", recebida(ID, DESCRICAO, TELEFONE, null, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                Arguments.of("endereco nao canonico", recebida(ID, DESCRICAO, TELEFONE, " " + ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM)),
                Arguments.of("status ausente", recebida(ID, DESCRICAO, TELEFONE, ENDERECO, null, REGISTRADA_EM)),
                Arguments.of("registro ausente", recebida(ID, DESCRICAO, TELEFONE, ENDERECO, StatusOcorrencia.RECEBIDA, null)));
    }

    @Test
    void falhaNaoExpoeDadosSensiveisNaMensagemNemNaCadeiaDeCausas() {
        var erro = assertInconsistente(avaliada("observacao-sensivel\0", AVALIADA_EM,
                "issuer-sensivel", "subject-sensivel", "REGULADOR"));

        assertInstanceOf(OcorrenciaInvalidaException.class, erro.getCause());
        for (Throwable causa = erro; causa != null; causa = causa.getCause()) {
            for (String dado : new String[]{"observacao-sensivel", "issuer-sensivel", "subject-sensivel", TELEFONE}) {
                assertFalse(causa.getMessage().contains(dado));
            }
        }
    }

    @Test
    void detalheEResumoPreservamContratosParaAvaliadaSemExigirReconstituicao() {
        OcorrenciaJpaEntity entity = avaliada(null, null, null, null, null);

        var detalhe = mapper.toDetalhe(entity);
        var resumo = mapper.toResumo(new OcorrenciaResumoProjecao(ID, StatusOcorrencia.AVALIADA, REGISTRADA_EM));

        assertEquals(DESCRICAO, detalhe.descricao());
        assertEquals(TELEFONE, detalhe.telefoneContato());
        assertEquals(StatusOcorrencia.AVALIADA, detalhe.status());
        assertEquals(detalhe.id(), resumo.id());
        assertEquals(detalhe.status(), resumo.status());
        assertEquals(detalhe.registradaEm(), resumo.registradaEm());
    }

    @Test
    void detalheMantemTelefoneComBordasSemImporInvariantesDoAgregado() {
        OcorrenciaJpaEntity entity = recebida(ID, DESCRICAO, " " + TELEFONE + " ", ENDERECO,
                StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        assertEquals(" " + TELEFONE + " ", mapper.toDetalhe(entity).telefoneContato());
        assertEquals(DESCRICAO, mapper.toDetalhe(entity).descricao());
        assertInconsistente(entity);
    }

    @Test
    void detalheHistoricoPodeSerLidoMesmoQuandoDescricaoNaoRepresentaAgregadoValido() {
        OcorrenciaJpaEntity entity = recebida(ID, "\t", TELEFONE, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        assertEquals("\t", mapper.toDetalhe(entity).descricao());
        assertInconsistente(entity);
    }

    @Test
    void construtorExistenteContinuaCriandoEntidadeNovaSemAvaliacao() {
        OcorrenciaJpaEntity entity = recebida(ID, DESCRICAO, TELEFONE, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        assertTrue(entity.isNew());
        assertNull(entity.getAvaliacaoObservacoes());
        assertNull(entity.getAvaliadaEm());
        assertNull(entity.getAvaliadorIssuer());
        assertNull(entity.getAvaliadorSubject());
        assertNull(entity.getAvaliadorPapel());
    }

    @Test
    void rejeitaEntidadeNulaComoErroDeProgramacao() {
        assertThrows(NullPointerException.class, () -> mapper.toDomain(null));
    }

    private DadosPersistidosInconsistentesException assertInconsistente(OcorrenciaJpaEntity entity) {
        var erro = assertThrows(DadosPersistidosInconsistentesException.class, () -> mapper.toDomain(entity));
        assertEquals(ID, erro.getOcorrenciaId());
        return erro;
    }

    private static OcorrenciaJpaEntity avaliada(String observacoes, Instant instante, String issuer, String subject,
            String papel) {
        return new OcorrenciaJpaEntity(ID, DESCRICAO, TELEFONE, null, null, ENDERECO, StatusOcorrencia.AVALIADA,
                REGISTRADA_EM, observacoes, instante, issuer, subject, papel);
    }

    private static OcorrenciaJpaEntity recebida(UUID id, String descricao, String telefone, String endereco,
            StatusOcorrencia status, Instant registradaEm) {
        return new OcorrenciaJpaEntity(id, descricao, telefone, null, null, endereco, status, registradaEm);
    }
}
