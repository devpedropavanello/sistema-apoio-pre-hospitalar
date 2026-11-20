package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroqTranscricaoConfigurationTest {

    private static final String PREFIXO = "app.transcricao.groq.";
    private static final String CHAVE = "chave-ficticia-de-teste-0001";
    private static final String TEXTO = "Paciente consciente e orientado.";

    private final ApplicationContextRunner contexto = new ApplicationContextRunner()
            .withUserConfiguration(GroqTranscricaoConfiguration.class);

    private static String mensagemCompleta(Throwable falha) {
        StringBuilder mensagens = new StringBuilder();
        for (Throwable atual = falha; atual != null; atual = atual.getCause()) {
            mensagens.append(atual.getMessage()).append('\n');
        }
        return mensagens.toString();
    }

    private static void assertNaoCriaServico(AssertableApplicationContext aplicacao) {
        assertAll(
                () -> assertNull(aplicacao.getStartupFailure()),
                () -> assertEquals(0, aplicacao.getBeansOfType(ServicoTranscricao.class).size()),
                () -> assertEquals(0, aplicacao.getBeansOfType(GroqTranscricaoAdapter.class).size()));
    }

    @Test
    void iniciaSemNenhumaPropriedadeENaoCriaOAdaptador() {
        contexto.run(aplicacao -> assertNaoCriaServico(aplicacao));
    }

    @Test
    void iniciaDesabilitadaSemChaveENaoCriaOAdaptador() {
        contexto.withPropertyValues(PREFIXO + "enabled=false")
                .run(aplicacao -> {
                    assertNaoCriaServico(aplicacao);
                    assertFalse(aplicacao.getBean(GroqTranscricaoProperties.class).enabled());
                });
    }

    @Test
    void iniciaDesabilitadaMesmoComChaveConfiguradaENaoCriaOAdaptador() {
        contexto.withPropertyValues(PREFIXO + "enabled=false", PREFIXO + "api-key=" + CHAVE)
                .run(aplicacao -> assertNaoCriaServico(aplicacao));
    }

    @Test
    void iniciaComChaveVaziaQuandoDesabilitada() {
        contexto.withPropertyValues(PREFIXO + "enabled=false", PREFIXO + "api-key=")
                .run(aplicacao -> assertNaoCriaServico(aplicacao));
    }

    @Test
    void criaOAdaptadorComoPortaDeTranscricaoSomenteQuandoHabilitadaExplicitamente() {
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "api-key=" + CHAVE)
                .run(aplicacao -> {
                    assertNull(aplicacao.getStartupFailure());
                    assertInstanceOf(GroqTranscricaoAdapter.class, aplicacao.getBean(ServicoTranscricao.class));
                    assertEquals(1, aplicacao.getBeansOfType(ServicoTranscricao.class).size());
                });
    }

    @Test
    void naoRealizaChamadaExternaNaInicializacaoEUsaOEndpointConfigurado() {
        try (GroqServidorDeTeste servidor = GroqServidorDeTeste.iniciar()) {
            servidor.responder(GroqServidorDeTeste.Resposta.json(200, "{\"text\":\"" + TEXTO + "\"}"));
            contexto.withPropertyValues(
                            PREFIXO + "enabled=true",
                            PREFIXO + "api-key=" + CHAVE,
                            PREFIXO + "endpoint=" + servidor.endpoint())
                    .run(aplicacao -> {
                        assertTrue(servidor.requisicoes().isEmpty());

                        String texto = aplicacao.getBean(ServicoTranscricao.class)
                                .transcrever(new byte[] {1, 2, 3}, "audio/webm");

                        assertEquals(TEXTO, texto);
                        assertEquals(
                                "Bearer " + CHAVE,
                                servidor.requisicoes().get(0).cabecalho("Authorization"));
                    });
        }
    }

    @Test
    void aplicaModeloETimeoutsConfigurados() {
        contexto.withPropertyValues(
                        PREFIXO + "enabled=true",
                        PREFIXO + "api-key=" + CHAVE,
                        PREFIXO + "model=whisper-large-v3",
                        PREFIXO + "connect-timeout=3s",
                        PREFIXO + "timeout=15s")
                .run(aplicacao -> {
                    GroqTranscricaoProperties propriedades = aplicacao.getBean(GroqTranscricaoProperties.class);
                    assertAll(
                            () -> assertEquals("whisper-large-v3", propriedades.model()),
                            () -> assertEquals(Duration.ofSeconds(3), propriedades.connectTimeout()),
                            () -> assertEquals(Duration.ofSeconds(15), propriedades.timeout()));
                });
    }

    @Test
    void falhaDeFormaSeguraQuandoHabilitadaSemChave() {
        contexto.withPropertyValues(PREFIXO + "enabled=true")
                .run(aplicacao -> {
                    assertNotNull(aplicacao.getStartupFailure());
                    assertTrue(mensagemCompleta(aplicacao.getStartupFailure()).contains(PREFIXO + "api-key"));
                });
    }

    @Test
    void falhaDeFormaSeguraQuandoHabilitadaComChaveEmBranco() {
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "api-key=   ")
                .run(aplicacao -> assertNotNull(aplicacao.getStartupFailure()));
    }

    @Test
    void falhaSemRevelarAChaveQuandoOFormatoDaChaveEInvalido() {
        String chaveInvalida = "segredo-com espaco-0001";
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "api-key=" + chaveInvalida)
                .run(aplicacao -> {
                    assertNotNull(aplicacao.getStartupFailure());
                    assertFalse(mensagemCompleta(aplicacao.getStartupFailure()).contains("segredo-com"));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "endpoint=http://api.groq.com/openai/v1/audio/transcriptions",
            "endpoint=ftp://api.groq.com/x",
            "model=modelo invalido",
            "connect-timeout=0s",
            "connect-timeout=11s",
            "timeout=0s",
            "timeout=61s"
    })
    void falhaDeFormaSeguraQuandoHabilitadaComPropriedadeInvalida(String propriedade) {
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "api-key=" + CHAVE, PREFIXO + propriedade)
                .run(aplicacao -> {
                    assertNotNull(aplicacao.getStartupFailure());
                    assertFalse(mensagemCompleta(aplicacao.getStartupFailure()).contains(CHAVE));
                });
    }

    @Test
    void applicationYamlMantemAIntegracaoDesabilitadaPorPadraoSemChave() {
        contexto.withInitializer(new ConfigDataApplicationContextInitializer())
                .run(aplicacao -> {
                    assertNaoCriaServico(aplicacao);
                    GroqTranscricaoProperties propriedades = aplicacao.getBean(GroqTranscricaoProperties.class);
                    assertAll(
                            () -> assertFalse(propriedades.enabled()),
                            () -> assertEquals("whisper-large-v3-turbo", propriedades.model()),
                            () -> assertEquals(
                                    "https://api.groq.com/openai/v1/audio/transcriptions",
                                    propriedades.endpoint().toString()));
                });
    }
}
