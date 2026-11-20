package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = TranscricaoController.class,
        properties = {
                "app.transcricao.http.enabled=true",
                "app.transcricao.http.max-concurrent=1",
                "app.transcricao.http.max-per-minute=2",
                "app.transcricao.http.max-per-day=100"
        })
@Import({
        TranscricaoHttpExceptionHandler.class,
        TranscricaoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class,
        TranscricaoAdmissaoHttpTest.RelogioDeTeste.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class TranscricaoAdmissaoHttpTest {

    private static final String ROTA = "/api/v1/transcricoes";
    private static final String TEXTO = "Paciente consciente.";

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
    private TranscreverAudioUseCase useCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private static MockHttpServletRequestBuilder postWebm() {
        return MockMvcRequestBuilders.post(ROTA)
                .header("Content-Type", "audio/webm")
                .content(AudiosSinteticos.webm(128));
    }

    @Test
    void rejeitaASegundaRequisicaoSimultaneaComTooManyRequestsSemChamarAPorta() throws Exception {
        CountDownLatch emExecucao = new CountDownLatch(1);
        CountDownLatch liberar = new CountDownLatch(1);
        when(useCase.transcrever(any())).thenAnswer(invocacao -> {
            emExecucao.countDown();
            liberar.await(10, TimeUnit.SECONDS);
            return new TranscricaoResult(TEXTO);
        });

        CompletableFuture<Integer> primeira = CompletableFuture.supplyAsync(() -> {
            try {
                return mockMvc.perform(postWebm()).andReturn().getResponse().getStatus();
            } catch (Exception falha) {
                throw new IllegalStateException(falha);
            }
        });
        assertTrue(emExecucao.await(10, TimeUnit.SECONDS));

        mockMvc.perform(postWebm())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(jsonPath("$.codigo").value("CONCORRENCIA_EXCEDIDA"));

        verify(useCase, times(1)).transcrever(any());
        liberar.countDown();
        org.junit.jupiter.api.Assertions.assertEquals(200, primeira.get(10, TimeUnit.SECONDS));

        mockMvc.perform(postWebm()).andExpect(status().isOk());
    }

    @Test
    void rejeitaAQuotaPorMinutoComRetryAfterEReadmiteQuandoAJanelaExpira() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        mockMvc.perform(postWebm()).andExpect(status().isOk());
        mockMvc.perform(postWebm()).andExpect(status().isOk());
        mockMvc.perform(postWebm())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.codigo").value("QUOTA_EXCEDIDA"));

        verify(useCase, times(2)).transcrever(any());

        relogio.avancar(Duration.ofSeconds(60));
        mockMvc.perform(postWebm()).andExpect(status().isOk());
        verify(useCase, times(3)).transcrever(any());
    }

    @Test
    void liberaAVagaQuandoOFornecedorFalhaOuExpira() throws Exception {
        when(useCase.transcrever(any()))
                .thenThrow(new TranscricaoIndisponivelException(new java.net.http.HttpTimeoutException("expirou")))
                .thenReturn(new TranscricaoResult(TEXTO));

        mockMvc.perform(postWebm()).andExpect(status().isServiceUnavailable());
        mockMvc.perform(postWebm()).andExpect(status().isOk());
    }

    @Test
    void liberaAVagaQuandoOCasoDeUsoLancaFalhaInesperada() throws Exception {
        when(useCase.transcrever(any()))
                .thenThrow(new IllegalStateException("falha sintética"))
                .thenReturn(new TranscricaoResult(TEXTO));

        mockMvc.perform(postWebm()).andExpect(status().isInternalServerError());
        mockMvc.perform(postWebm()).andExpect(status().isOk());
    }

    @Test
    void aAdmissaoAntecedeALeituraEAValidacaoDoCorpo() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));
        mockMvc.perform(postWebm()).andExpect(status().isOk());
        mockMvc.perform(postWebm()).andExpect(status().isOk());

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .header("Content-Type", "audio/webm")
                        .content(AudiosSinteticos.ogg(128)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.codigo").value("QUOTA_EXCEDIDA"));
    }

    @Test
    void rejeicoesDeCabecalhoNaoConsomemQuota() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                            .header("Content-Type", "audio/wav")
                            .content(AudiosSinteticos.webm(64)))
                    .andExpect(status().isUnsupportedMediaType());
        }

        mockMvc.perform(postWebm()).andExpect(status().isOk());
        mockMvc.perform(postWebm()).andExpect(status().isOk());
    }
}
