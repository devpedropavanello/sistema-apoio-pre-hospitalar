package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = EstruturacaoRelatoController.class)
@Import({
        EstruturacaoRelatoHttpExceptionHandler.class,
        EstruturacaoRelatoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class,
        EstruturacaoRelatoDesabilitadaHttpTest.RelogioDeTeste.class
})
class EstruturacaoRelatoDesabilitadaHttpTest {

    private static final String TOKEN = "token-sintetico";
    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");

    @TestConfiguration(proxyBeanMethods = false)
    static class RelogioDeTeste {

        @Bean
        Clock relogio() {
            return Clock.systemUTC();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext contexto;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void autenticarComoRegulador() {
        when(jwtDecoder.decode(TOKEN)).thenReturn(Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject("sujeito-sintetico")
                .claim("resource_access", Map.of("pre-hospitalar-api", Map.of("roles", List.of("REGULADOR"))))
                .issuedAt(Instant.parse("2026-10-20T15:00:00Z"))
                .expiresAt(Instant.parse("2026-10-20T15:05:00Z"))
                .build());
    }

    @Test
    void semCasoDeUsoDeEstruturacaoNaoHaNenhumBeanDeEstruturacao() {
        assertEquals(0, contexto.getBeansOfType(EstruturarRelatoUseCase.class).size());
    }

    @Test
    void requisicaoAutorizadaEValidaRecebe503SanitizadoSemConsultarAOcorrencia() throws Exception {
        MvcResult resultado = mockMvc.perform(MockMvcRequestBuilders
                        .post("/api/v1/ocorrencias/" + ID + "/estruturacao-relato")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("ESTRUTURACAO_INDISPONIVEL"))
                .andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.toLowerCase().contains("gemini"));
        assertFalse(corpo.toLowerCase().contains("enabled"));
        verify(consultarUseCase, never()).consultar(any());
    }

    @Test
    void naoConsomeQuotaMesmoAposMuitasRequisicoesEJamaisResponde429() throws Exception {
        for (int i = 0; i < 30; i++) {
            mockMvc.perform(MockMvcRequestBuilders
                            .post("/api/v1/ocorrencias/" + ID + "/estruturacao-relato")
                            .header("Authorization", "Bearer " + TOKEN))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.codigo").value("ESTRUTURACAO_INDISPONIVEL"));
        }

        verify(consultarUseCase, never()).consultar(any());
    }

    @Test
    void identificadorInvalidoAindaRecebe400AntesDaVerificacaoDeDisponibilidade() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders
                        .post("/api/v1/ocorrencias/abc/estruturacao-relato")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("PARAMETRO_INVALIDO"));
    }

    @Test
    void requisicaoSemTokenContinuaProtegidaCom401() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/ocorrencias/" + ID + "/estruturacao-relato"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"));

        verify(consultarUseCase, never()).consultar(any());
    }
}
