package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.EstruturarRelatoService;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini.GeminiEstruturacaoConfiguration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class EstruturacaoRelatoUseCaseConfigurationTest {

    private static final String PREFIXO = "app.estruturacao.gemini.";

    private final ApplicationContextRunner contexto = new ApplicationContextRunner()
            .withUserConfiguration(
                    OcorrenciaApplicationConfiguration.class,
                    GeminiEstruturacaoConfiguration.class,
                    EstruturacaoRelatoUseCaseConfiguration.class);

    @Test
    void semConfiguracaoNaoCriaCasoDeUsoNemFornecedorEAAplicacaoInicia() {
        contexto.run(aplicacao -> {
            assertNull(aplicacao.getStartupFailure());
            assertEquals(0, aplicacao.getBeansOfType(EstruturarRelatoUseCase.class).size());
            assertEquals(0, aplicacao.getBeansOfType(ServicoEstruturacaoRelato.class).size());
        });
    }

    @Test
    void desabilitadaNaoExigeCredencialNemCriaCasoDeUso() {
        contexto.withPropertyValues(PREFIXO + "enabled=false", PREFIXO + "api-key=", PREFIXO + "model=")
                .run(aplicacao -> {
                    assertNull(aplicacao.getStartupFailure());
                    assertEquals(0, aplicacao.getBeansOfType(EstruturarRelatoUseCase.class).size());
                });
    }

    @Test
    void habilitadaComponhaOCasoDeUsoComOAdaptadorExistenteSemExecutarRequisicaoNaInicializacao() throws Exception {
        AtomicInteger requisicoes = new AtomicInteger();
        HttpServer servidor = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        servidor.createContext("/", troca -> {
            requisicoes.incrementAndGet();
            troca.sendResponseHeaders(500, -1);
            troca.close();
        });
        servidor.start();
        try {
            contexto.withPropertyValues(
                            PREFIXO + "enabled=true",
                            PREFIXO + "api-key=chave-ficticia-gemini-0001",
                            PREFIXO + "model=modelo-ficticio-1",
                            PREFIXO + "endpoint=http://127.0.0.1:" + servidor.getAddress().getPort())
                    .run(aplicacao -> {
                        assertNull(aplicacao.getStartupFailure());
                        assertInstanceOf(EstruturarRelatoService.class, aplicacao.getBean(EstruturarRelatoUseCase.class));
                        assertEquals(1, aplicacao.getBeansOfType(EstruturarRelatoUseCase.class).size());
                        assertSame(aplicacao.getBean(ServicoEstruturacaoRelato.class),
                                aplicacao.getBean(ServicoEstruturacaoRelato.class));
                    });
        } finally {
            servidor.stop(0);
        }

        assertEquals(0, requisicoes.get());
    }
}
