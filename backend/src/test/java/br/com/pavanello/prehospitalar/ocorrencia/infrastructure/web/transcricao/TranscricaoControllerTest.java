package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoInutilizavelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = TranscricaoController.class,
        properties = "app.transcricao.http.enabled=true")
@Import({
        TranscricaoHttpExceptionHandler.class,
        TranscricaoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class,
        TranscricaoControllerTest.RelogioDeTeste.class,
        CorpoNaoBloqueanteDeTeste.class
})
class TranscricaoControllerTest {

    private static final String ROTA = "/api/v1/transcricoes";
    private static final String TEXTO = "Homem caiu da moto e está consciente.";
    private static final String SEGREDO_DO_FORNECEDOR = "SEGREDO-FORNECEDOR-9917";

    @TestConfiguration(proxyBeanMethods = false)
    static class RelogioDeTeste {

        @Bean
        RelogioMutavel relogioMutavel() {
            return new RelogioMutavel(Instant.parse("2026-11-01T12:00:00Z"));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @Autowired
    private RelogioMutavel relogio;

    @MockitoBean
    private TranscreverAudioUseCase useCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private ResultActions executar(RequestBuilder requisicao) throws Exception {
        return CorpoNaoBloqueanteDeTeste.executar(mockMvc, requisicao);
    }

    @BeforeEach
    void esvaziarJanelasDeQuota() {
        relogio.avancar(Duration.ofHours(25));
    }

    private static MockHttpServletRequestBuilder post(String contentType, byte[] corpo) {
        MockHttpServletRequestBuilder requisicao = MockMvcRequestBuilders.post(ROTA);
        if (contentType != null) {
            requisicao.header("Content-Type", contentType);
        }
        return corpo == null ? requisicao : requisicao.content(corpo);
    }

    private static MockHttpServletRequestBuilder postWebm() {
        return post("audio/webm;codecs=opus", AudiosSinteticos.webm(256));
    }

    @Test
    void transcreveERespondeSomenteOCampoTextoComNoStore() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        MvcResult resultado = executar(postWebm())
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_JSON_VALUE))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(content().string("{\"texto\":\"" + TEXTO + "\"}"))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        assertEquals(List.of("no-store"), resultado.getResponse().getHeaders("Cache-Control"));
        verifyNoInteractions(jwtDecoder);
    }

    @Test
    void entregaAoCasoDeUsoOFormatoNormalizadoEOConteudoExato() throws Exception {
        byte[] audio = AudiosSinteticos.webm(300);
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        executar(post("AUDIO/WEBM; codecs=opus", audio)).andExpect(status().isOk());

        ArgumentCaptor<TranscreverAudioCommand> comando = ArgumentCaptor.forClass(TranscreverAudioCommand.class);
        verify(useCase, times(1)).transcrever(comando.capture());
        assertEquals("audio/webm", comando.getValue().formatoMidia());
        assertArrayEquals(audio, comando.getValue().conteudo());
    }

    @ParameterizedTest
    @CsvSource({
            "audio/webm,WEBM",
            "audio/webm;codecs=opus,WEBM",
            "audio/mp4,MP4",
            "audio/mp4;codecs=mp4a.40.2,MP4",
            "audio/ogg,OGG",
            "audio/ogg;codecs=opus,OGG"
    })
    void aceitaOsTresFormatosComSeusParametrosPrevistos(String contentType, String container) throws Exception {
        byte[] audio = switch (container) {
            case "MP4" -> AudiosSinteticos.mp4(128);
            case "OGG" -> AudiosSinteticos.ogg(128);
            default -> AudiosSinteticos.webm(128);
        };
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        executar(post(contentType, audio)).andExpect(status().isOk());

        ArgumentCaptor<TranscreverAudioCommand> comando = ArgumentCaptor.forClass(TranscreverAudioCommand.class);
        verify(useCase).transcrever(comando.capture());
        assertEquals(contentType.split(";")[0], comando.getValue().formatoMidia());
    }

    @Test
    void aceitaExatamenteDoisMebibytes() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        executar(post("audio/webm", AudiosSinteticos.webm(AudiosSinteticos.LIMITE)))
                .andExpect(status().isOk());

        ArgumentCaptor<TranscreverAudioCommand> comando = ArgumentCaptor.forClass(TranscreverAudioCommand.class);
        verify(useCase).transcrever(comando.capture());
        assertEquals(2_097_152, comando.getValue().conteudo().length);
    }

    @Test
    void rejeitaUmByteAcimaDoLimiteComPayloadTooLarge() throws Exception {
        executar(post("audio/webm", AudiosSinteticos.webm(AudiosSinteticos.LIMITE + 1)))
                .andExpect(status().isContentTooLarge())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("TAMANHO_EXCEDIDO"))
                .andExpect(jsonPath("$.campo").value("conteudo"));

        verifyNoInteractions(useCase);
    }

    @Test
    void rejeitaCorpoVazioComBadRequest() throws Exception {
        executar(post("audio/webm", new byte[0]))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("VAZIO"))
                .andExpect(jsonPath("$.campo").value("conteudo"));

        verifyNoInteractions(useCase);
    }

    @Test
    void rejeitaCorpoAusenteComBadRequest() throws Exception {
        executar(post("audio/webm", null))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("VAZIO"));

        verifyNoInteractions(useCase);
    }

    @Test
    void rejeitaContentTypeAusenteComUnsupportedMediaType() throws Exception {
        executar(post(null, AudiosSinteticos.webm(64)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("FORMATO_NAO_ACEITO"))
                .andExpect(jsonPath("$.campo").value("formatoMidia"));

        verifyNoInteractions(useCase);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "audio/wav",
            "audio/mpeg",
            "application/json",
            "application/octet-stream",
            "multipart/form-data; boundary=abc",
            "text/plain",
            "audio/webm;charset=utf-8",
            "audio/webm;codecs=opus;foo=bar",
            "not a media type"
    })
    void rejeitaFormatoDeMidiaNaoAceitoComUnsupportedMediaType(String contentType) throws Exception {
        executar(post(contentType, AudiosSinteticos.webm(64)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("FORMATO_NAO_ACEITO"));

        verifyNoInteractions(useCase);
    }

    @Test
    void rejeitaConteudoQueNaoCorrespondeAoFormatoDeclaradoSemChamarAPorta() throws Exception {
        executar(post("audio/webm", AudiosSinteticos.ogg(128)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("CONTEUDO_INCOMPATIVEL"))
                .andExpect(jsonPath("$.campo").value("conteudo"));

        verifyNoInteractions(useCase);
    }

    @Test
    void transcricaoInutilizavelDevolve422() throws Exception {
        when(useCase.transcrever(any())).thenThrow(new TranscricaoInutilizavelException());

        executar(postWebm())
                .andExpect(status().isUnprocessableContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("TRANSCRICAO_INUTILIZAVEL"));
    }

    @Test
    void falhaDoFornecedorDevolve503SemRepassarDetalhesEExpoeNoStore() throws Exception {
        when(useCase.transcrever(any())).thenThrow(new TranscricaoIndisponivelException(
                new RuntimeException(SEGREDO_DO_FORNECEDOR + " Bearer chave-xyz Groq")));

        MvcResult resultado = executar(postWebm())
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(jsonPath("$.codigo").value("TRANSCRICAO_INDISPONIVEL"))
                .andReturn();

        assertCorpoSemConteudoSensivel(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void timeoutDoFornecedorNaoClassificavelSemAmpliarOContratoDevolve503() throws Exception {
        when(useCase.transcrever(any())).thenThrow(new TranscricaoIndisponivelException(
                new java.net.http.HttpTimeoutException("request timed out")));

        executar(postWebm())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.codigo").value("TRANSCRICAO_INDISPONIVEL"));
    }

    @Test
    void falhaInesperadaPreservaOErroInternoPadraoSemVazarDados() throws Exception {
        when(useCase.transcrever(any())).thenThrow(new IllegalStateException(SEGREDO_DO_FORNECEDOR));

        MvcResult resultado = executar(postWebm())
                .andExpect(status().isInternalServerError())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertCorpoSemConteudoSensivel(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void errosDeClienteNaoCarregamAudioNemTextoSensivel() throws Exception {
        MvcResult resultado = executar(post("audio/webm", AudiosSinteticos.ogg(128)))
                .andExpect(status().isUnsupportedMediaType())
                .andReturn();

        assertCorpoSemConteudoSensivel(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void naoAceitaMetodosDiferentesDePostNemRotasVizinhas() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get(ROTA)).andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.put(ROTA).content(AudiosSinteticos.webm(64)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.delete(ROTA)).andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA + "/outra").header("Content-Type", "audio/webm")
                        .content(AudiosSinteticos.webm(64)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/transcricao").header("Content-Type", "audio/webm")
                        .content(AudiosSinteticos.webm(64)))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(useCase);
    }

    @Test
    void acessoAnonimoNaoLiberaOutrasRotasProtegidas() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/ocorrencias")).andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/ocorrencias/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/ocorrencias/" + UUID.randomUUID() + "/avaliacao")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"observacoes\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.get("/.well-known/openid-configuration"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ignoraBearerECookieSemProcessarCredenciaisProfissionais() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        executar(postWebm()
                        .header("Authorization", "Bearer token-profissional-invalido")
                        .header("Cookie", "JSESSIONID=abc; sessao=xyz"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(header().doesNotExist("Set-Cookie"));

        verifyNoInteractions(jwtDecoder);
    }

    @Test
    void preservaCorsRestritivoSemAutorizarOrigensExternas() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.options(ROTA)
                        .header("Origin", "https://origem-externa.invalid")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        executar(postWebm().header("Origin", "https://origem-externa.invalid"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void naoExigeTokenCsrfPoisACadeiaEStatelessComoOsDemaisEndpointsPublicos() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        executar(postWebm()).andExpect(status().isOk());
    }

    @Test
    void adicionaApenasUmaCadeiaDeSegurancaAoConjuntoOriginalDeTres() {
        assertEquals(4, filterChainProxy.getFilterChains().size());
    }

    private static void assertCorpoSemConteudoSensivel(String corpo) {
        assertFalse(corpo.contains(SEGREDO_DO_FORNECEDOR), corpo);
        assertFalse(corpo.contains(AudiosSinteticos.SENTINELA), corpo);
        assertFalse(corpo.contains(TEXTO), corpo);
        assertFalse(corpo.toLowerCase().contains("groq"), corpo);
        assertFalse(corpo.contains("Bearer"), corpo);
        assertFalse(corpo.contains("Exception"), corpo);
        assertFalse(corpo.contains("\tat "), corpo);
        assertTrue(corpo.contains("\"codigo\""), corpo);
    }
}
