package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiEstruturacaoConfigurationTest {

    private static final String PREFIXO = "app.estruturacao.gemini.";
    private static final String CHAVE = "chave-ficticia-gemini-0001";
    private static final String MODELO = "modelo-ficticio-1";

    private final ApplicationContextRunner contexto = new ApplicationContextRunner()
            .withUserConfiguration(GeminiEstruturacaoConfiguration.class);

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
                () -> assertEquals(0, aplicacao.getBeansOfType(ServicoEstruturacaoRelato.class).size()),
                () -> assertEquals(0, aplicacao.getBeansOfType(GeminiEstruturacaoAdapter.class).size()));
    }

    @Test
    void iniciaSemNenhumaPropriedadeENaoCriaOAdaptador() {
        contexto.run(GeminiEstruturacaoConfigurationTest::assertNaoCriaServico);
    }

    @Test
    void iniciaDesabilitadaSemChaveNemModeloENaoCriaOAdaptador() {
        contexto.withPropertyValues(PREFIXO + "enabled=false")
                .run(aplicacao -> {
                    assertNaoCriaServico(aplicacao);
                    assertFalse(aplicacao.getBean(GeminiEstruturacaoProperties.class).enabled());
                });
    }

    @Test
    void iniciaDesabilitadaMesmoComChaveEModeloConfigurados() {
        contexto.withPropertyValues(PREFIXO + "enabled=false", PREFIXO + "api-key=" + CHAVE, PREFIXO + "model=" + MODELO)
                .run(GeminiEstruturacaoConfigurationTest::assertNaoCriaServico);
    }

    @Test
    void iniciaDesabilitadaComChaveEModeloVazios() {
        contexto.withPropertyValues(PREFIXO + "enabled=false", PREFIXO + "api-key=", PREFIXO + "model=")
                .run(GeminiEstruturacaoConfigurationTest::assertNaoCriaServico);
    }

    @Test
    void valorVazioParaHabilitacaoImpedeAInicializacaoEmVezDeHabilitarSilenciosamente() {
        contexto.withPropertyValues(PREFIXO + "enabled=", PREFIXO + "api-key=" + CHAVE, PREFIXO + "model=" + MODELO)
                .run(aplicacao -> {
                    assertNotNull(aplicacao.getStartupFailure());
                    assertFalse(mensagemCompleta(aplicacao.getStartupFailure()).contains(CHAVE));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE"})
    void valoresDiferentesDeTrueNaoCriamOAdaptador(String valor) {
        contexto.withPropertyValues(PREFIXO + "enabled=" + valor, PREFIXO + "api-key=" + CHAVE, PREFIXO + "model=" + MODELO)
                .run(GeminiEstruturacaoConfigurationTest::assertNaoCriaServico);
    }

    @Test
    void criaOAdaptadorComoPortaDeEstruturacaoSomenteQuandoHabilitadaExplicitamente() {
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "api-key=" + CHAVE, PREFIXO + "model=" + MODELO)
                .run(aplicacao -> {
                    assertNull(aplicacao.getStartupFailure());
                    assertInstanceOf(GeminiEstruturacaoAdapter.class, aplicacao.getBean(ServicoEstruturacaoRelato.class));
                    assertEquals(1, aplicacao.getBeansOfType(ServicoEstruturacaoRelato.class).size());
                });
    }

    @Test
    void habilitadaSemChaveFalhaDeFormaControladaSemRevelarSegredos() {
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "model=" + MODELO)
                .run(aplicacao -> {
                    Throwable falha = aplicacao.getStartupFailure();
                    assertNotNull(falha);
                    assertTrue(mensagemCompleta(falha).contains(PREFIXO + "api-key"));
                });
    }

    @Test
    void habilitadaComChaveVaziaFalhaNaInicializacao() {
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "api-key=", PREFIXO + "model=" + MODELO)
                .run(aplicacao -> assertNotNull(aplicacao.getStartupFailure()));
    }

    @Test
    void habilitadaSemModeloFalhaDeFormaControlada() {
        contexto.withPropertyValues(PREFIXO + "enabled=true", PREFIXO + "api-key=" + CHAVE)
                .run(aplicacao -> {
                    Throwable falha = aplicacao.getStartupFailure();
                    assertNotNull(falha);
                    String mensagem = mensagemCompleta(falha);
                    assertAll(
                            () -> assertTrue(mensagem.contains(PREFIXO + "model")),
                            () -> assertFalse(mensagem.contains(CHAVE)));
                });
    }

    @Test
    void habilitadaComConfiguracaoInvalidaFalhaSemRevelarAChave() {
        contexto.withPropertyValues(
                        PREFIXO + "enabled=true",
                        PREFIXO + "api-key=" + CHAVE,
                        PREFIXO + "model=" + MODELO,
                        PREFIXO + "endpoint=http://exemplo.invalid")
                .run(aplicacao -> {
                    Throwable falha = aplicacao.getStartupFailure();
                    assertNotNull(falha);
                    String mensagem = mensagemCompleta(falha);
                    assertAll(
                            () -> assertTrue(mensagem.contains(PREFIXO + "endpoint")),
                            () -> assertFalse(mensagem.contains(CHAVE)));
                });
    }

    @Test
    void modeloEPrazoVemDaConfiguracao() {
        contexto.withPropertyValues(
                        PREFIXO + "enabled=true",
                        PREFIXO + "api-key=" + CHAVE,
                        PREFIXO + "model=outro-modelo-ficticio",
                        PREFIXO + "timeout=7s",
                        PREFIXO + "max-output-tokens=512",
                        PREFIXO + "api-version=v1beta")
                .run(aplicacao -> {
                    GeminiEstruturacaoProperties propriedades = aplicacao.getBean(GeminiEstruturacaoProperties.class);
                    assertAll(
                            () -> assertEquals("outro-modelo-ficticio", propriedades.model()),
                            () -> assertEquals(Duration.ofSeconds(7), propriedades.timeout()),
                            () -> assertEquals(512, propriedades.maxOutputTokens()),
                            () -> assertEquals("v1beta", propriedades.apiVersion()));
                });
    }

    @Test
    void inicializacaoHabilitadaNaoAbreConexoesNemFazRequisicoes() {
        try (GeminiServidorDeTeste servidor = new GeminiServidorDeTeste()) {
            contexto.withPropertyValues(
                            PREFIXO + "enabled=true",
                            PREFIXO + "api-key=" + CHAVE,
                            PREFIXO + "model=" + MODELO,
                            PREFIXO + "endpoint=" + servidor.endpoint())
                    .run(aplicacao -> {
                        assertNull(aplicacao.getStartupFailure());
                        assertEquals(0, servidor.quantidadeDeRequisicoes());
                    });
            assertEquals(0, servidor.quantidadeDeRequisicoes());
        }
    }
}
