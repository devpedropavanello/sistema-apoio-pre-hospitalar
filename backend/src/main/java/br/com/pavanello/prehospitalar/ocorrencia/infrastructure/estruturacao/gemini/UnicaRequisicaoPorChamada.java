package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import okhttp3.Call;
import okhttp3.Interceptor;
import okhttp3.Response;

final class UnicaRequisicaoPorChamada implements Interceptor {

    private static final int SEM_RESPOSTA = 0;

    static final class SegundaRequisicaoBloqueadaException extends IOException {

        private final int statusDaPrimeiraResposta;

        SegundaRequisicaoBloqueadaException(int statusDaPrimeiraResposta) {
            super("Nova requisição bloqueada: a política permite uma única requisição por chamada");
            this.statusDaPrimeiraResposta = statusDaPrimeiraResposta;
        }

        int statusDaPrimeiraResposta() {
            return statusDaPrimeiraResposta;
        }

        boolean possuiStatus() {
            return statusDaPrimeiraResposta != SEM_RESPOSTA;
        }
    }

    private final Map<Call, Integer> statusPorChamada = Collections.synchronizedMap(new WeakHashMap<>());

    @Override
    public Response intercept(Chain cadeia) throws IOException {
        Call chamada = cadeia.call();
        Integer anterior = statusPorChamada.get(chamada);
        if (anterior != null) {
            throw new SegundaRequisicaoBloqueadaException(anterior);
        }
        statusPorChamada.put(chamada, SEM_RESPOSTA);
        Response resposta = cadeia.proceed(cadeia.request());
        statusPorChamada.put(chamada, resposta.code());
        return resposta;
    }
}
