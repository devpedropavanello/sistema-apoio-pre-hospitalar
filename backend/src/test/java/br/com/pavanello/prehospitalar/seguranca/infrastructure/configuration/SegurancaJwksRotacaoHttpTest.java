package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SegurancaAcessoProfissionalTestConfiguration.AcessoProfissionalDeTesteController.class)
@Import({SegurancaHttpConfiguration.class, SegurancaAcessoProfissionalTestConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class SegurancaJwksRotacaoHttpTest {

    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;

    private static final ChaveRsaSintetica CHAVE_A = ChaveRsaSintetica.gerar("chave-a");
    private static final ChaveRsaSintetica CHAVE_B = ChaveRsaSintetica.gerar("chave-b");
    private static final ChaveRsaSintetica CHAVE_NUNCA_CONHECIDA = ChaveRsaSintetica.gerar("chave-nunca-conhecida");
    private static final ChaveRsaSintetica IMPOSTORA_COM_KID_A = ChaveRsaSintetica.gerar("chave-a");

    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        JWKS.registrarUriEm(registro);
    }

    @AfterAll
    static void encerrarJwks() {
        JWKS.close();
    }

    @BeforeEach
    void iniciarComChaveAPublicada() {
        JWKS.restaurar();
        JWKS.publicar(CHAVE_A.publica());
    }

    @Test
    void chaveInicialConfiavelEAceitaEOJwksEConsultadoUmaSoVezPorCausaDoCache() throws Exception {
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        autenticar(CHAVE_A).andExpect(status().isNoContent());

        assertEquals(1, JWKS.totalDeRequisicoes());
    }

    @Test
    void novaChavePublicadaComNovoKidEAceitaPorqueKidDesconhecidoForcaAtualizacao() throws Exception {
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        assertEquals(1, JWKS.totalDeRequisicoes());

        JWKS.publicar(CHAVE_A.publica(), CHAVE_B.publica());
        autenticar(CHAVE_B).andExpect(status().isNoContent());

        assertEquals(2, JWKS.totalDeRequisicoes());
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        autenticar(CHAVE_B).andExpect(status().isNoContent());
        assertEquals(2, JWKS.totalDeRequisicoes());
    }

    @Test
    void chaveRetiradaDoJwksContinuaAceitaEnquantoPermanecerNoCacheLocal() throws Exception {
        autenticar(CHAVE_A).andExpect(status().isNoContent());

        JWKS.publicar(CHAVE_B.publica());

        autenticar(CHAVE_A).andExpect(status().isNoContent());
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        assertEquals(1, JWKS.totalDeRequisicoes());
    }

    @Test
    void atualizacaoTriggeradaPorNovoKidSubstituiOCacheERejeitaAChaveRetirada() throws Exception {
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        JWKS.publicar(CHAVE_B.publica());

        autenticar(CHAVE_A).andExpect(status().isNoContent());
        autenticar(CHAVE_B).andExpect(status().isNoContent());
        assertEquals(2, JWKS.totalDeRequisicoes());

        autenticar(CHAVE_A).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer error=\"invalid_token\""));
        autenticar(CHAVE_B).andExpect(status().isNoContent());
    }

    @Test
    void chaveNuncaConhecidaERejeitadaEForcaNovaConsultaAoJwksEmCadaRequisicao() throws Exception {
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        assertEquals(1, JWKS.totalDeRequisicoes());

        autenticar(CHAVE_NUNCA_CONHECIDA).andExpect(status().isUnauthorized());
        autenticar(CHAVE_NUNCA_CONHECIDA).andExpect(status().isUnauthorized());
        autenticar(CHAVE_NUNCA_CONHECIDA).andExpect(status().isUnauthorized());

        assertEquals(4, JWKS.totalDeRequisicoes());
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        assertEquals(4, JWKS.totalDeRequisicoes());
    }

    @Test
    void kidConhecidoComAssinaturaInvalidaNaoForcaNovaConsultaAoJwks() throws Exception {
        autenticar(CHAVE_A).andExpect(status().isNoContent());

        autenticar(IMPOSTORA_COM_KID_A).andExpect(status().isUnauthorized());
        autenticar(IMPOSTORA_COM_KID_A).andExpect(status().isUnauthorized());

        assertEquals(1, JWKS.totalDeRequisicoes());
    }

    @Test
    void falhaAoObterNovaChaveDevolve503EPreservaAChaveJaConfiavelEmCache() throws Exception {
        autenticar(CHAVE_A).andExpect(status().isNoContent());
        assertEquals(1, JWKS.totalDeRequisicoes());

        JWKS.responderComStatus(500);
        autenticar(CHAVE_B).andExpect(status().isServiceUnavailable());
        assertEquals(2, JWKS.totalDeRequisicoes());

        autenticar(CHAVE_A).andExpect(status().isNoContent());
        assertEquals(2, JWKS.totalDeRequisicoes());
    }

    private ResultActions autenticar(ChaveRsaSintetica chave) throws Exception {
        String token = JwtsAssinados.rs256(chave, JwtsAssinados.claimsValidasComPapeis("CENTRAL"));
        return mockMvc.perform(MockMvcRequestBuilders.post(ROTA).header("Authorization", "Bearer " + token));
    }
}
