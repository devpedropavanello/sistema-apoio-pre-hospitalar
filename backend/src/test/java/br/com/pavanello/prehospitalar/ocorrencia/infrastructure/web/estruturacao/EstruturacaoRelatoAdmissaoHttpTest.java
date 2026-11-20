package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.QueixaPrincipalExtraida;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AchadoExtraido;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao.TranscricaoController;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao.TranscricaoHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao.TranscricaoHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {EstruturacaoRelatoController.class, TranscricaoController.class},
        properties = {
                "app.estruturacao.http.max-concurrent=1",
                "app.estruturacao.http.max-per-minute=2",
                "app.estruturacao.http.max-per-day=100",
                "app.transcricao.http.enabled=true",
                "app.transcricao.http.max-concurrent=2",
                "app.transcricao.http.max-per-minute=1",
                "app.transcricao.http.max-per-day=100"
        })
@Import({
        EstruturacaoRelatoHttpExceptionHandler.class,
        EstruturacaoRelatoHttpConfiguration.class,
        TranscricaoHttpExceptionHandler.class,
        TranscricaoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class,
        EstruturacaoRelatoAdmissaoHttpTest.RelogioDeTeste.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class EstruturacaoRelatoAdmissaoHttpTest {

    private static final String TOKEN = "token-sintetico";
    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final UUID INEXISTENTE = UUID.fromString("0f4d9a52-52b7-4a58-8d3e-0d2a9e4c8a11");
    private static final String DESCRICAO = "Homem caiu da moto.";
    private static final Instant INSTANTE = Instant.parse("2026-11-18T12:00:00Z");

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
    private RelogioMutavel relogio;

    @MockitoBean
    private EstruturarRelatoUseCase estruturarUseCase;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private TranscreverAudioUseCase transcreverUseCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private void prepararCenarioFeliz() {
        when(jwtDecoder.decode(TOKEN)).thenReturn(Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject("sujeito-sintetico")
                .claim("resource_access", Map.of("pre-hospitalar-api", Map.of("roles", List.of("REGULADOR"))))
                .issuedAt(Instant.parse("2026-10-20T15:00:00Z"))
                .expiresAt(Instant.parse("2026-10-20T15:05:00Z"))
                .build());
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), DESCRICAO, "+5500000000000", Localizacao.create(null, null, "Local"),
                StatusOcorrencia.RECEBIDA, INSTANTE));
        when(consultarUseCase.consultar(new OcorrenciaId(INEXISTENTE)))
                .thenThrow(new OcorrenciaNaoEncontradaException(new OcorrenciaId(INEXISTENTE)));
        when(estruturarUseCase.estruturar(any())).thenReturn(resultado());
        when(transcreverUseCase.transcrever(any())).thenReturn(new TranscricaoResult("Paciente consciente."));
    }

    private static EstruturarRelatoResult resultado() {
        return new EstruturarRelatoResult(
                INSTANTE,
                new QueixaPrincipalExtraida(EstadoQueixaPrincipal.NAO_INFORMADO, null, List.of()),
                List.of(CodigoAchado.values()).stream()
                        .map(codigo -> new AchadoExtraido(codigo, EstadoAchado.NAO_INFORMADO, List.of()))
                        .toList(),
                List.of());
    }

    private static MockHttpServletRequestBuilder estruturar(UUID id) {
        return MockMvcRequestBuilders.post("/api/v1/ocorrencias/" + id + "/estruturacao-relato")
                .header("Authorization", "Bearer " + TOKEN);
    }

    private static MockHttpServletRequestBuilder transcrever() {
        return MockMvcRequestBuilders.post("/api/v1/transcricoes")
                .header("Content-Type", "audio/webm")
                .content(new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 1, 2, 3, 4});
    }

    @Test
    void rejeitaASegundaRequisicaoSimultaneaComTooManyRequestsSemAcionarOFornecedorEReadmiteDepois() throws Exception {
        prepararCenarioFeliz();
        CountDownLatch emExecucao = new CountDownLatch(1);
        CountDownLatch liberar = new CountDownLatch(1);
        when(estruturarUseCase.estruturar(any())).thenAnswer(invocacao -> {
            emExecucao.countDown();
            liberar.await(10, TimeUnit.SECONDS);
            return resultado();
        });

        CompletableFuture<Integer> primeira = CompletableFuture.supplyAsync(() -> {
            try {
                return mockMvc.perform(estruturar(ID)).andReturn().getResponse().getStatus();
            } catch (Exception falha) {
                throw new IllegalStateException(falha);
            }
        });
        assertTrue(emExecucao.await(10, TimeUnit.SECONDS));

        mockMvc.perform(estruturar(ID))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(jsonPath("$.codigo").value("CONCORRENCIA_EXCEDIDA"));

        verify(estruturarUseCase, times(1)).estruturar(any());
        liberar.countDown();
        assertEquals(200, primeira.get(10, TimeUnit.SECONDS));

        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
    }

    @Test
    void rejeitaAQuotaPorMinutoComRetryAfterEReadmiteQuandoAJanelaExpira() throws Exception {
        prepararCenarioFeliz();

        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.codigo").value("QUOTA_EXCEDIDA"));

        verify(estruturarUseCase, times(2)).estruturar(any());

        relogio.avancar(Duration.ofSeconds(60));
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        verify(estruturarUseCase, times(3)).estruturar(any());
    }

    @Test
    void liberaAVagaEContabilizaATentativaQuandoOFornecedorFalhaOuExpira() throws Exception {
        prepararCenarioFeliz();
        when(estruturarUseCase.estruturar(any()))
                .thenThrow(new EstruturacaoRelatoIndisponivelException(new IllegalStateException("tempo esgotado")))
                .thenThrow(new IllegalStateException("falha inesperada sintética"));

        mockMvc.perform(estruturar(ID)).andExpect(status().isServiceUnavailable());
        mockMvc.perform(estruturar(ID)).andExpect(status().isInternalServerError());
        mockMvc.perform(estruturar(ID))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.codigo").value("QUOTA_EXCEDIDA"));

        verify(estruturarUseCase, times(2)).estruturar(any());
    }

    @Test
    void rejeicoesAnterioresAAdmissaoNaoConsomemQuota() throws Exception {
        prepararCenarioFeliz();

        for (int i = 0; i < 6; i++) {
            mockMvc.perform(estruturar(INEXISTENTE)).andExpect(status().isNotFound());
            mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/ocorrencias/abc/estruturacao-relato")
                            .header("Authorization", "Bearer " + TOKEN))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(estruturar(ID).content("{}".getBytes()).contentType("application/json"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/ocorrencias/" + ID + "/estruturacao-relato"))
                    .andExpect(status().isUnauthorized());
        }
        verify(estruturarUseCase, never()).estruturar(any());

        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isTooManyRequests());
    }

    @Test
    void descricaoInvalidaRecebe422SemConsumirQuota() throws Exception {
        prepararCenarioFeliz();
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), "invalida \u0000", "+5500000000000", Localizacao.create(null, null, "Local"),
                StatusOcorrencia.RECEBIDA, INSTANTE));

        for (int i = 0; i < 6; i++) {
            mockMvc.perform(estruturar(ID)).andExpect(status().isUnprocessableContent());
        }
        verify(estruturarUseCase, never()).estruturar(any());

        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), DESCRICAO, "+5500000000000", Localizacao.create(null, null, "Local"),
                StatusOcorrencia.RECEBIDA, INSTANTE));
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isTooManyRequests());
    }

    @Test
    void aAdmissaoEIndependenteDaAdmissaoDaTranscricao() throws Exception {
        prepararCenarioFeliz();

        mockMvc.perform(transcrever()).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());

        mockMvc.perform(transcrever())
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.codigo").value("QUOTA_EXCEDIDA"));
        mockMvc.perform(estruturar(ID))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.codigo").value("QUOTA_EXCEDIDA"));

        relogio.avancar(Duration.ofSeconds(60));
        mockMvc.perform(transcrever()).andExpect(status().isOk());
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());
    }
}
