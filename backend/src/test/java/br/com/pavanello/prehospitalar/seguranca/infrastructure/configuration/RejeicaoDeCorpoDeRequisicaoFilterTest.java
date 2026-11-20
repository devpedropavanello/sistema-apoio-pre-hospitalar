package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.Part;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RejeicaoDeCorpoDeRequisicaoFilterTest {

    private static final String ROTA = "/api/v1/ocorrencias/9c634733-8067-4ad6-9ddc-a792a1b95b0f/estruturacao-relato";
    private static final String PADRAO = "/api/v1/ocorrencias/{id}/estruturacao-relato";

    private final RejeicaoDeCorpoDeRequisicaoFilter filtro = new RejeicaoDeCorpoDeRequisicaoFilter(
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, PADRAO));

    static final class RequisicaoObservada extends HttpServletRequestWrapper {

        private final long tamanhoDeclarado;
        private final byte[] conteudo;
        private final boolean falhaNaLeitura;
        final AtomicInteger bytesLidos = new AtomicInteger();
        final AtomicInteger acessosAoCorpo = new AtomicInteger();

        RequisicaoObservada(String metodo, String caminho, long tamanhoDeclarado, byte[] conteudo, boolean falhaNaLeitura) {
            super(new MockHttpServletRequest(metodo, caminho));
            this.tamanhoDeclarado = tamanhoDeclarado;
            this.conteudo = conteudo;
            this.falhaNaLeitura = falhaNaLeitura;
        }

        void definirTipo(String contentType) {
            ((MockHttpServletRequest) getRequest()).setContentType(contentType);
        }

        @Override
        public long getContentLengthLong() {
            return tamanhoDeclarado;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            acessosAoCorpo.incrementAndGet();
            if (falhaNaLeitura) {
                throw new IOException("falha sintética de leitura");
            }
            ByteArrayInputStream origem = new ByteArrayInputStream(conteudo);
            return new ServletInputStream() {
                @Override
                public int read() {
                    int lido = origem.read();
                    if (lido != -1) {
                        bytesLidos.incrementAndGet();
                    }
                    return lido;
                }

                @Override
                public boolean isFinished() {
                    return origem.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                }
            };
        }

        @Override
        public java.io.BufferedReader getReader() {
            acessosAoCorpo.incrementAndGet();
            throw new AssertionError("o leitor de caracteres não deve ser aberto");
        }

        @Override
        public Collection<Part> getParts() throws IOException, ServletException {
            acessosAoCorpo.incrementAndGet();
            throw new AssertionError("as partes multipart não devem ser processadas");
        }

        @Override
        public Part getPart(String nome) throws IOException, ServletException {
            acessosAoCorpo.incrementAndGet();
            throw new AssertionError("as partes multipart não devem ser processadas");
        }

        @Override
        public String getParameter(String nome) {
            acessosAoCorpo.incrementAndGet();
            throw new AssertionError("os parâmetros não devem ser lidos");
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            acessosAoCorpo.incrementAndGet();
            throw new AssertionError("os parâmetros não devem ser lidos");
        }
    }

    private static RequisicaoObservada post(String contentType, long tamanhoDeclarado, byte[] conteudo) {
        RequisicaoObservada requisicao = new RequisicaoObservada("POST", ROTA, tamanhoDeclarado, conteudo, false);
        if (contentType != null) {
            requisicao.definirTipo(contentType);
        }
        return requisicao;
    }

    private MockHttpServletResponse executar(RequisicaoObservada requisicao, MockFilterChain cadeia) throws Exception {
        MockHttpServletResponse resposta = new MockHttpServletResponse();
        filtro.doFilter(requisicao, resposta, cadeia);
        return resposta;
    }

    private static void assertRejeitada(MockHttpServletResponse resposta, MockFilterChain cadeia) throws Exception {
        assertEquals(400, resposta.getStatus());
        assertNull(cadeia.getRequest());
        assertTrue(resposta.getContentType().startsWith("application/problem+json"));
        assertEquals(java.util.List.of("no-store"), resposta.getHeaders("Cache-Control"));
        String corpo = resposta.getContentAsString(StandardCharsets.UTF_8);
        assertEquals("CORPO_NAO_PERMITIDO", JsonPath.<String>read(corpo, "$.codigo"));
        assertEquals("Corpo não permitido", JsonPath.<String>read(corpo, "$.title"));
        assertEquals("Esta operação não aceita corpo na requisição.", JsonPath.<String>read(corpo, "$.detail"));
        assertEquals(400, JsonPath.<Integer>read(corpo, "$.status"));
        assertEquals(ROTA, JsonPath.<String>read(corpo, "$.instance"));
        assertEquals(Set.of("detail", "instance", "status", "title", "codigo"),
                JsonPath.<Map<String, Object>>read(corpo, "$").keySet());
        assertEquals(resposta.getContentAsByteArray().length, resposta.getContentLength());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "multipart/form-data; boundary=x", "Multipart/Form-Data; boundary=x", "MULTIPART/MIXED; boundary=x",
            "multipart/form-data", "multipart/related"})
    void rejeitaMultipartPeloTipoDeclaradoSemLerCorpoNemPartes(String tipo) throws Exception {
        for (long tamanho : new long[] {-1, 0, 1, 4096}) {
            RequisicaoObservada requisicao = post(tipo, tamanho, "--x\r\nconteudo\r\n--x--".getBytes(StandardCharsets.UTF_8));
            MockFilterChain cadeia = new MockFilterChain();

            MockHttpServletResponse resposta = executar(requisicao, cadeia);

            assertRejeitada(resposta, cadeia);
            assertEquals(0, requisicao.acessosAoCorpo.get(), tipo + " " + tamanho);
            assertEquals(0, requisicao.bytesLidos.get());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json", "application/octet-stream", "application/x-www-form-urlencoded", "text/plain"})
    void rejeitaCorpoComTamanhoDeclaradoSemLerOFluxo(String tipo) throws Exception {
        RequisicaoObservada requisicao = post(tipo, 10, "0123456789".getBytes(StandardCharsets.UTF_8));
        MockFilterChain cadeia = new MockFilterChain();

        MockHttpServletResponse resposta = executar(requisicao, cadeia);

        assertRejeitada(resposta, cadeia);
        assertEquals(0, requisicao.acessosAoCorpo.get());
    }

    @Test
    void rejeitaCorpoSemTamanhoDeclaradoLendoNoMaximoUmByte() throws Exception {
        RequisicaoObservada requisicao = post("application/octet-stream", -1, new byte[1024 * 1024]);
        MockFilterChain cadeia = new MockFilterChain();

        MockHttpServletResponse resposta = executar(requisicao, cadeia);

        assertRejeitada(resposta, cadeia);
        assertEquals(1, requisicao.bytesLidos.get());
    }

    @Test
    void aceitaCorpoSemTamanhoDeclaradoQueEstaVazio() throws Exception {
        RequisicaoObservada requisicao = post(null, -1, new byte[0]);
        MockFilterChain cadeia = new MockFilterChain();

        MockHttpServletResponse resposta = executar(requisicao, cadeia);

        assertEquals(200, resposta.getStatus());
        assertNotNull(cadeia.getRequest());
        assertEquals(0, requisicao.bytesLidos.get());
    }

    @Test
    void aceitaTamanhoDeclaradoZeroSemAbrirOFluxo() throws Exception {
        RequisicaoObservada requisicao = post("application/json", 0, new byte[0]);
        MockFilterChain cadeia = new MockFilterChain();

        MockHttpServletResponse resposta = executar(requisicao, cadeia);

        assertEquals(200, resposta.getStatus());
        assertNotNull(cadeia.getRequest());
        assertEquals(0, requisicao.acessosAoCorpo.get());
    }

    @Test
    void rejeitaQuandoOFluxoNaoPodeSerLido() throws Exception {
        RequisicaoObservada requisicao = new RequisicaoObservada("POST", ROTA, -1, new byte[0], true);
        MockFilterChain cadeia = new MockFilterChain();

        MockHttpServletResponse resposta = executar(requisicao, cadeia);

        assertRejeitada(resposta, cadeia);
    }

    @Test
    void naoAbrangeOutrosMetodosNemCaminhosSemOlharOCorpo() throws Exception {
        String[][] casos = {
                {"GET", ROTA}, {"PUT", ROTA}, {"POST", ROTA + "/"}, {"POST", ROTA + "/x"},
                {"POST", "/api/v1/ocorrencias"}, {"POST", "/api/v1/ocorrencias/9c634733-8067-4ad6-9ddc-a792a1b95b0f/avaliacao"},
                {"POST", "/api/v1/transcricoes"}};
        for (String[] caso : casos) {
            RequisicaoObservada requisicao = new RequisicaoObservada(caso[0], caso[1], 10, new byte[10], false);
            requisicao.definirTipo("multipart/form-data; boundary=x");
            MockFilterChain cadeia = new MockFilterChain();

            MockHttpServletResponse resposta = new MockHttpServletResponse();
            filtro.doFilter(requisicao, resposta, cadeia);

            assertEquals(200, resposta.getStatus(), caso[0] + " " + caso[1]);
            assertNotNull(cadeia.getRequest(), caso[0] + " " + caso[1]);
            assertEquals(0, requisicao.acessosAoCorpo.get());
        }
    }

    @Test
    void exigeRotaAbrangida() {
        assertThrows(NullPointerException.class, () -> new RejeicaoDeCorpoDeRequisicaoFilter(null));
    }
}
