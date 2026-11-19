package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.io.IOException;
import java.net.URI;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import okhttp3.Authenticator;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnicaRequisicaoPorChamadaTest {

    private static final MediaType JSON = MediaType.get("application/json");

    private GeminiServidorDeTeste servidor;

    @BeforeEach
    void iniciarServidor() {
        servidor = new GeminiServidorDeTeste();
    }

    @AfterEach
    void encerrar() {
        servidor.close();
    }

    private Request requisicao() {
        return new Request.Builder()
                .url(servidor.endpoint().toString() + "/recurso")
                .post(RequestBody.create("{}", JSON))
                .build();
    }

    private static OkHttpClient.Builder clienteBase() {
        return new OkHttpClient.Builder().retryOnConnectionFailure(false);
    }

    private static OkHttpClient comBloqueio(OkHttpClient.Builder construtor) {
        return construtor.addNetworkInterceptor(new UnicaRequisicaoPorChamada()).build();
    }

    @Test
    void controleSemBloqueioOkHttpRepeteOPostAposHttp503ComRetryAfterZero() throws Exception {
        servidor.comportar(GeminiServidorDeTeste.responderJsonComCabecalho(503, "{}", "Retry-After", "0"));
        OkHttpClient cliente = clienteBase().build();

        try (Response resposta = cliente.newCall(requisicao()).execute()) {
            assertEquals(503, resposta.code());
        }

        assertEquals(2, servidor.quantidadeDeRequisicoes());
    }

    @Test
    void bloqueiaORepeticaoAutomaticaAposHttp503ComRetryAfterZeroPreservandoOStatus() {
        servidor.comportar(GeminiServidorDeTeste.responderJsonComCabecalho(503, "{}", "Retry-After", "0"));
        OkHttpClient cliente = comBloqueio(clienteBase());

        UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException erro = assertThrows(
                UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException.class,
                () -> cliente.newCall(requisicao()).execute());

        assertAll(
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()),
                () -> assertTrue(erro.possuiStatus()),
                () -> assertEquals(503, erro.statusDaPrimeiraResposta()));
    }

    @Test
    void bloqueiaORepeticaoPorAutenticadorMesmoSemRetryAfter() {
        servidor.comportar(GeminiServidorDeTeste.responderJson(401, "{}"));
        Authenticator autenticador = (rota, resposta) -> resposta.request().newBuilder()
                .header("Authorization", "Bearer ficticio")
                .build();
        OkHttpClient cliente = comBloqueio(clienteBase().authenticator(autenticador));

        UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException erro = assertThrows(
                UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException.class,
                () -> cliente.newCall(requisicao()).execute());

        assertAll(
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()),
                () -> assertEquals(401, erro.statusDaPrimeiraResposta()));
    }

    @Test
    void controleSemBloqueioAutenticadorRepeteOPost() throws Exception {
        servidor.comportar(GeminiServidorDeTeste.responderJson(401, "{}"));
        Authenticator autenticador = (rota, resposta) -> resposta.request().header("Authorization") == null
                ? resposta.request().newBuilder().header("Authorization", "Bearer ficticio").build()
                : null;
        OkHttpClient cliente = clienteBase().authenticator(autenticador).build();

        try (Response resposta = cliente.newCall(requisicao()).execute()) {
            assertEquals(401, resposta.code());
        }

        assertEquals(2, servidor.quantidadeDeRequisicoes());
    }

    @Test
    void bloqueiaSeguimentoDeRedirecionamentoQuandoHabilitadoNoCliente() {
        servidor.comportar(troca -> {
            troca.getResponseHeaders().set("Location", servidor.endpoint() + "/outro");
            troca.sendResponseHeaders(307, -1);
            troca.close();
        });
        OkHttpClient cliente = comBloqueio(clienteBase().followRedirects(true));

        UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException erro = assertThrows(
                UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException.class,
                () -> cliente.newCall(requisicao()).execute());

        assertAll(
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()),
                () -> assertEquals(307, erro.statusDaPrimeiraResposta()));
    }

    @Test
    void respostaUnicaBemSucedidaPassaSemInterferenciaEChamadasIndependentesSaoPermitidas() throws Exception {
        servidor.comportar(GeminiServidorDeTeste.responderJson(200, "{\"ok\":true}"));
        OkHttpClient cliente = comBloqueio(clienteBase());

        for (int i = 0; i < 3; i++) {
            try (Response resposta = cliente.newCall(requisicao()).execute()) {
                assertAll(
                        () -> assertEquals(200, resposta.code()),
                        () -> assertEquals("{\"ok\":true}", resposta.body().string()));
            }
        }

        assertEquals(3, servidor.quantidadeDeRequisicoes());
    }

    @Test
    void respostaDeErroSemFollowUpNaoEBloqueadaEChegaIntegralAoChamador() throws Exception {
        servidor.comportar(GeminiServidorDeTeste.responderJsonComCabecalho(503, "{\"e\":1}", "Retry-After", "30"));
        OkHttpClient cliente = comBloqueio(clienteBase());

        try (Response resposta = cliente.newCall(requisicao()).execute()) {
            assertAll(
                    () -> assertEquals(503, resposta.code()),
                    () -> assertEquals("30", resposta.header("Retry-After")),
                    () -> assertEquals("{\"e\":1}", resposta.body().string()));
        }

        assertEquals(1, servidor.quantidadeDeRequisicoes());
    }

    @Test
    void falhaDeConexaoNaPrimeiraRequisicaoEPropagadaSemSerConfundidaComOBloqueio() throws Exception {
        URI fechado = servidor.endpoint();
        servidor.close();
        OkHttpClient cliente = comBloqueio(clienteBase());
        Request pedido = new Request.Builder().url(fechado + "/x").post(RequestBody.create("{}", JSON)).build();

        IOException erro = assertThrows(IOException.class, () -> cliente.newCall(pedido).execute());

        assertFalse(erro instanceof UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException);
    }
}
