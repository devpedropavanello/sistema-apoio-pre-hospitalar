package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.Filter;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultHandler;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@TestConfiguration(proxyBeanMethods = false)
class CorpoNaoBloqueanteDeTeste {

    static final String CABECALHO_ENVIO = "X-Teste-Envio";
    static final String ENVIO_PENDENTE = "pendente";
    static final String CABECALHO_FALHA_ASSINCRONA = "X-Teste-Falha-Assincrona";

    @Bean
    Filter corpoNaoBloqueante() {
        return (requisicao, resposta, cadeia) ->
                cadeia.doFilter(new ComCorpoNaoBloqueante((HttpServletRequest) requisicao), resposta);
    }

    static ResultActions executar(MockMvc mockMvc, RequestBuilder requisicao) throws Exception {
        MvcResult resultado = mockMvc.perform(requisicao).andReturn();
        if (!resultado.getRequest().isAsyncStarted()) {
            return concluido(resultado);
        }
        resultado.getAsyncResult(TimeUnit.SECONDS.toMillis(10));
        return mockMvc.perform(MockMvcRequestBuilders.asyncDispatch(resultado));
    }

    private static ResultActions concluido(MvcResult resultado) {
        return new ResultActions() {
            @Override
            public ResultActions andExpect(ResultMatcher verificacao) throws Exception {
                verificacao.match(resultado);
                return this;
            }

            @Override
            public ResultActions andDo(ResultHandler acao) throws Exception {
                acao.handle(resultado);
                return this;
            }

            @Override
            public MvcResult andReturn() {
                return resultado;
            }
        };
    }

    private static final class ComCorpoNaoBloqueante extends HttpServletRequestWrapper {

        private ServletInputStream corpo;

        ComCorpoNaoBloqueante(HttpServletRequest requisicao) {
            super(requisicao);
        }

        @Override
        public AsyncContext startAsync() {
            exigirInicioAssincronoPermitido();
            return super.startAsync();
        }

        @Override
        public AsyncContext startAsync(ServletRequest requisicao, ServletResponse resposta) {
            exigirInicioAssincronoPermitido();
            return super.startAsync(requisicao, resposta);
        }

        private void exigirInicioAssincronoPermitido() {
            if (getHeader(CABECALHO_FALHA_ASSINCRONA) != null) {
                throw new IllegalStateException("Falha sintética ao iniciar o modo assíncrono");
            }
        }

        @Override
        public synchronized ServletInputStream getInputStream() throws IOException {
            if (corpo == null) {
                FluxoQueNotificaAoRegistrar fluxo = new FluxoQueNotificaAoRegistrar();
                if (!ENVIO_PENDENTE.equals(getHeader(CABECALHO_ENVIO))) {
                    fluxo.disponibilizar(super.getInputStream().readAllBytes());
                    fluxo.encerrar();
                }
                corpo = fluxo;
            }
            return corpo;
        }
    }

    private static final class FluxoQueNotificaAoRegistrar extends FluxoDeCorpoControlado {

        @Override
        public void setReadListener(ReadListener ouvinte) {
            super.setReadListener(ouvinte);
            try {
                if (isReady()) {
                    ouvinte.onDataAvailable();
                }
                if (isFinished()) {
                    ouvinte.onAllDataRead();
                }
            } catch (IOException falha) {
                ouvinte.onError(falha);
            }
        }
    }
}
