package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = TranscricaoController.class)
@Import({
        TranscricaoHttpExceptionHandler.class,
        TranscricaoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class
})
class TranscricaoHttpDesabilitadoTest {

    private static final String ROTA = "/api/v1/transcricoes";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext contexto;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @Autowired
    private RequestMappingHandlerMapping mapeamentos;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void naoCriaControllerCasoDeUsoNemAdmissaoPorPadrao() {
        assertEquals(0, contexto.getBeansOfType(TranscricaoController.class).size());
        assertEquals(0, contexto.getBeansOfType(TranscricaoHttpExceptionHandler.class).size());
        assertEquals(0, contexto.getBeansOfType(AdmissaoTranscricao.class).size());
    }

    @Test
    void naoMapeiaAARotaDeTranscricao() {
        assertTrue(mapeamentos.getHandlerMethods().keySet().stream()
                .noneMatch(info -> info.getPatternValues().stream().anyMatch(p -> p.startsWith(ROTA))));
    }

    @Test
    void mantemAsTresCadeiasOriginaisDeSeguranca() {
        assertEquals(3, filterChainProxy.getFilterChains().size());
    }

    @Test
    void aRotaNaoFicaAnonimaQuandoDesabilitadaECaiNaRegraDeNegacaoPadrao() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .header("Content-Type", "audio/webm")
                        .content(AudiosSinteticos.webm(64)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"));

        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.GET, ROTA)).andExpect(status().isUnauthorized());
    }
}
