package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.time.Instant;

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
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = TranscricaoController.class,
        properties = {
                "app.transcricao.http.enabled=true",
                "app.transcricao.http.max-concurrent=1",
                "app.transcricao.http.max-per-minute=2",
                "app.transcricao.http.max-per-day=100",
                "app.transcricao.http.upload-timeout=30s"
        })
@Import({
        TranscricaoHttpExceptionHandler.class,
        TranscricaoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class,
        TranscricaoInicioAssincronoHttpTest.RelogioDeTeste.class,
        CorpoNaoBloqueanteDeTeste.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class TranscricaoInicioAssincronoHttpTest {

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

    @MockitoBean
    private TranscreverAudioUseCase useCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private ResultActions executar(RequestBuilder requisicao) throws Exception {
        return CorpoNaoBloqueanteDeTeste.executar(mockMvc, requisicao);
    }

    private static MockHttpServletRequestBuilder postWebm() {
        return MockMvcRequestBuilders.post(ROTA)
                .header("Content-Type", "audio/webm")
                .content(AudiosSinteticos.webm(128));
    }

    @Test
    void falhaAoIniciarOModoAssincronoLiberaAVagaImediatamenteSemChamarAPortaEMantemAQuotaConsumida()
            throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        executar(postWebm().header(CorpoNaoBloqueanteDeTeste.CABECALHO_FALHA_ASSINCRONA, "sim"))
                .andExpect(status().isInternalServerError());
        verifyNoInteractions(useCase);

        executar(postWebm()).andExpect(status().isOk());
        verify(useCase, times(1)).transcrever(any());

        executar(postWebm())
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.codigo").value("QUOTA_EXCEDIDA"));
    }

    @Test
    void requisicaoSemSuporteAoModoAssincronoNaoReservaVagaNemConsomeQuota() throws Exception {
        when(useCase.transcrever(any())).thenReturn(new TranscricaoResult(TEXTO));

        for (int i = 0; i < 3; i++) {
            executar(postWebm().with(requisicao -> {
                requisicao.setAsyncSupported(false);
                return requisicao;
            })).andExpect(status().isInternalServerError());
        }
        verifyNoInteractions(useCase);

        executar(postWebm()).andExpect(status().isOk());
        executar(postWebm()).andExpect(status().isOk());
    }
}
