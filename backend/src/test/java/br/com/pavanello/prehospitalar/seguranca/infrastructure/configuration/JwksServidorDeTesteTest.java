package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwksServidorDeTesteTest {

    private static final ChaveRsaSintetica CHAVE_A = ChaveRsaSintetica.gerar("chave-a");
    private static final ChaveRsaSintetica CHAVE_B = ChaveRsaSintetica.gerar("chave-b");

    private JwksServidorDeTeste servidor;
    private HttpClient cliente;

    @BeforeEach
    void iniciar() {
        servidor = JwksServidorDeTeste.iniciar();
        cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    @AfterEach
    void encerrar() {
        cliente.close();
        servidor.close();
    }

    @Test
    void escutaSomenteNoLoopbackEmPortaDinamica() {
        assertTrue(servidor.endereco().getAddress().isLoopbackAddress());
        assertTrue(servidor.porta() > 0);
        assertTrue(servidor.jwkSetUri().startsWith("http://127.0.0.1:" + servidor.porta() + "/"));
    }

    @Test
    void publicaSomenteChavesPublicasEPermiteTrocarOConjunto() throws Exception {
        servidor.publicar(CHAVE_A.publica());
        HttpResponse<String> primeira = obter();

        assertEquals(200, primeira.statusCode());
        JWKSet conjunto = JWKSet.parse(primeira.body());
        assertEquals(List.of("chave-a"), conjunto.getKeys().stream().map(JWK::getKeyID).toList());
        assertFalse(conjunto.getKeys().get(0).isPrivate());
        for (String campoPrivado : List.of("\"d\"", "\"p\"", "\"q\"", "\"dp\"", "\"dq\"", "\"qi\"")) {
            assertFalse(primeira.body().contains(campoPrivado), campoPrivado);
        }

        servidor.publicar(CHAVE_B.publica());
        JWKSet trocado = JWKSet.parse(obter().body());
        assertEquals(List.of("chave-b"), trocado.getKeys().stream().map(JWK::getKeyID).toList());
    }

    @Test
    void contaRequisicoesSemExporConteudoRecebido() throws Exception {
        assertEquals(0, servidor.totalDeRequisicoes());

        cliente.send(requisicao().header("Authorization", "Bearer segredo-sintetico").build(),
                HttpResponse.BodyHandlers.ofString());
        obter();

        assertEquals(2, servidor.totalDeRequisicoes());
        servidor.restaurar();
        assertEquals(0, servidor.totalDeRequisicoes());
    }

    @Test
    void simulaFalhaHttpECorpoMalformado() throws Exception {
        servidor.responderComStatus(503);
        assertEquals(503, obter().statusCode());

        servidor.responderComCorpo("{nao-e-json");
        HttpResponse<String> malformada = obter();
        assertEquals(200, malformada.statusCode());
        assertEquals("{nao-e-json", malformada.body());
    }

    @Test
    void simulaLentidaoAteALiberacaoExplicita() {
        servidor.bloquearRespostas();

        assertThrows(HttpTimeoutException.class, () -> cliente.send(
                requisicao().timeout(Duration.ofMillis(300)).build(), HttpResponse.BodyHandlers.ofString()));

        servidor.liberarRespostas();
    }

    @Test
    void derrubaERestauraNaMesmaPorta() throws Exception {
        int porta = servidor.porta();

        servidor.derrubar();
        assertFalse(servidor.ativo());
        assertThrows(ConnectException.class, this::obter);

        servidor.religarSeNecessario();
        assertEquals(porta, servidor.porta());
        assertEquals(200, obter().statusCode());
    }

    @Test
    void encerramentoLiberaAPortaEnaoDeixaThreadsAtivas() throws Exception {
        int porta = servidor.porta();
        obter();
        List<Thread> threads = servidor.threadsDoServidor();
        assertFalse(threads.isEmpty());

        servidor.close();

        for (Thread thread : threads) {
            thread.join(Duration.ofSeconds(5));
            assertFalse(thread.isAlive(), thread.getName());
        }
        try (ServerSocket socket = new ServerSocket(porta, 1, servidor.endereco().getAddress())) {
            assertEquals(porta, socket.getLocalPort());
        }
    }

    private HttpResponse<String> obter() throws IOException, InterruptedException {
        return cliente.send(requisicao().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder requisicao() {
        return HttpRequest.newBuilder(URI.create(servidor.jwkSetUri())).timeout(Duration.ofSeconds(5)).GET();
    }
}
