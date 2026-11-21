package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.TranscreverAudioService;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration.TranscricaoUseCaseConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.GroqTranscricaoAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.GroqTranscricaoConfiguration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranscricaoHttpConfigurationTest {

    private static final String HTTP = "app.transcricao.http.";
    private static final String GROQ = "app.transcricao.groq.";
    private static final String CHAVE = "chave-ficticia-de-teste-0001";

    private final ApplicationContextRunner contexto = new ApplicationContextRunner()
            .withBean(Clock.class, Clock::systemUTC)
            .withUserConfiguration(
                    GroqTranscricaoConfiguration.class,
                    TranscricaoUseCaseConfiguration.class,
                    TranscricaoHttpConfiguration.class,
                    TranscricaoController.class,
                    TranscricaoHttpExceptionHandler.class);

    private static String mensagemCompleta(Throwable falha) {
        StringBuilder mensagens = new StringBuilder();
        for (Throwable atual = falha; atual != null; atual = atual.getCause()) {
            mensagens.append(atual.getMessage()).append('\n');
        }
        return mensagens.toString();
    }

    private static void assertSemEndpoint(AssertableApplicationContext aplicacao) {
        assertAll(
                () -> assertNull(aplicacao.getStartupFailure()),
                () -> assertEquals(0, aplicacao.getBeansOfType(TranscricaoController.class).size()),
                () -> assertEquals(0, aplicacao.getBeansOfType(TranscricaoHttpExceptionHandler.class).size()),
                () -> assertEquals(0, aplicacao.getBeansOfType(TranscreverAudioUseCase.class).size()),
                () -> assertEquals(0, aplicacao.getBeansOfType(AdmissaoTranscricao.class).size()));
    }

    @Test
    void iniciaSemNenhumaPropriedadeESemEndpoint() {
        contexto.run(aplicacao -> {
            assertSemEndpoint(aplicacao);
            assertEquals(0, aplicacao.getBeansOfType(ServicoTranscricao.class).size());
        });
    }

    @Test
    void iniciaComTudoDesabilitadoESemChave() {
        contexto.withPropertyValues(HTTP + "enabled=false", GROQ + "enabled=false", GROQ + "api-key=")
                .run(aplicacao -> {
                    assertSemEndpoint(aplicacao);
                    assertEquals(0, aplicacao.getBeansOfType(ServicoTranscricao.class).size());
                });
    }

    @Test
    void httpDesabilitadoComGroqHabilitadaNaoDisponibilizaEndpoint() {
        contexto.withPropertyValues(HTTP + "enabled=false", GROQ + "enabled=true", GROQ + "api-key=" + CHAVE)
                .run(aplicacao -> {
                    assertSemEndpoint(aplicacao);
                    assertInstanceOf(GroqTranscricaoAdapter.class, aplicacao.getBean(ServicoTranscricao.class));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "on", "1"})
    void somenteOLiteralTrueHabilitaOEndpoint(String valor) {
        contexto.withPropertyValues(HTTP + "enabled=" + valor, GROQ + "enabled=true", GROQ + "api-key=" + CHAVE)
                .run(aplicacao -> assertSemEndpoint(aplicacao));
    }

    @Test
    void valorVazioOuInvalidoImpedeAInicializacaoEmVezDeHabilitarOEndpoint() {
        contexto.withPropertyValues(HTTP + "enabled=", GROQ + "enabled=false")
                .run(aplicacao -> assertNotNull(aplicacao.getStartupFailure()));
        contexto.withPropertyValues(HTTP + "enabled=talvez", GROQ + "enabled=false")
                .run(aplicacao -> assertNotNull(aplicacao.getStartupFailure()));
    }

    @Test
    void httpHabilitadoComGroqHabilitadaDisponibilizaOEndpointComAServicoSimples() {
        contexto.withPropertyValues(HTTP + "enabled=true", GROQ + "enabled=true", GROQ + "api-key=" + CHAVE)
                .run(aplicacao -> {
                    assertNull(aplicacao.getStartupFailure());
                    assertEquals(1, aplicacao.getBeansOfType(TranscricaoController.class).size());
                    assertEquals(1, aplicacao.getBeansOfType(TranscricaoHttpExceptionHandler.class).size());
                    assertEquals(1, aplicacao.getBeansOfType(AdmissaoTranscricao.class).size());
                    assertInstanceOf(TranscreverAudioService.class, aplicacao.getBean(TranscreverAudioUseCase.class));
                });
    }

    @Test
    void oCasoDeUsoContinuaUmaClasseSimplesSemAnotacaoDeEstereotipo() {
        assertFalse(TranscreverAudioService.class.isAnnotationPresent(Service.class));
        assertFalse(TranscreverAudioService.class.isAnnotationPresent(Component.class));
    }

    @Test
    void falhaDeFormaExplicitaQuandoHttpHabilitadoSemProvedorDeTranscricao() {
        contexto.withPropertyValues(HTTP + "enabled=true", GROQ + "enabled=false")
                .run(aplicacao -> {
                    assertNotNull(aplicacao.getStartupFailure());
                    String mensagem = mensagemCompleta(aplicacao.getStartupFailure());
                    assertTrue(mensagem.contains(HTTP + "enabled"), mensagem);
                    assertTrue(mensagem.contains(GROQ + "enabled"), mensagem);
                });
    }

    @Test
    void falhaSemRevelarAChaveQuandoHttpHabilitadoEGroqSemChave() {
        contexto.withPropertyValues(HTTP + "enabled=true", GROQ + "enabled=true")
                .run(aplicacao -> {
                    assertNotNull(aplicacao.getStartupFailure());
                    assertTrue(mensagemCompleta(aplicacao.getStartupFailure()).contains(GROQ + "api-key"));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "max-concurrent=0",
            "max-concurrent=11",
            "max-per-minute=0",
            "max-per-minute=601",
            "max-per-day=0",
            "max-per-day=10001",
            "upload-timeout=0s",
            "upload-timeout=31s"
    })
    void falhaDeFormaSeguraQuandoHabilitadoComLimiteInvalido(String propriedade) {
        contexto.withPropertyValues(
                        HTTP + "enabled=true", GROQ + "enabled=true", GROQ + "api-key=" + CHAVE, HTTP + propriedade)
                .run(aplicacao -> {
                    assertNotNull(aplicacao.getStartupFailure());
                    assertFalse(mensagemCompleta(aplicacao.getStartupFailure()).contains(CHAVE));
                });
    }

    @Test
    void aplicaOsLimitesConfigurados() {
        contexto.withPropertyValues(
                        HTTP + "enabled=true",
                        HTTP + "max-concurrent=3",
                        HTTP + "max-per-minute=9",
                        HTTP + "max-per-day=300",
                        HTTP + "upload-timeout=7s",
                        GROQ + "enabled=true",
                        GROQ + "api-key=" + CHAVE)
                .run(aplicacao -> {
                    TranscricaoHttpProperties propriedades = aplicacao.getBean(TranscricaoHttpProperties.class);
                    assertAll(
                            () -> assertEquals(3, propriedades.maxConcurrent()),
                            () -> assertEquals(9, propriedades.maxPerMinute()),
                            () -> assertEquals(300, propriedades.maxPerDay()),
                            () -> assertEquals(Duration.ofSeconds(7), propriedades.uploadTimeout()));
                });
    }

    @Test
    void applicationYamlMantemOEndpointDesabilitadoComOsLimitesConservadores() {
        contexto.withInitializer(new ConfigDataApplicationContextInitializer())
                .run(aplicacao -> {
                    assertSemEndpoint(aplicacao);
                    TranscricaoHttpProperties propriedades = aplicacao.getBean(TranscricaoHttpProperties.class);
                    assertAll(
                            () -> assertFalse(propriedades.enabled()),
                            () -> assertEquals(2, propriedades.maxConcurrent()),
                            () -> assertEquals(6, propriedades.maxPerMinute()),
                            () -> assertEquals(100, propriedades.maxPerDay()),
                            () -> assertEquals(Duration.ofSeconds(5), propriedades.uploadTimeout()));
                });
    }
}
