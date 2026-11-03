package br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import com.jayway.jsonpath.JsonPath;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public record TotpDeTeste(String algoritmo, int digitos, int periodoEmSegundos, int janelaDeTolerancia) {

    private static final String ALFABETO = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int TAMANHO_DO_SEGREDO = 20;
    private static final SecureRandom ALEATORIO = new SecureRandom();

    public static TotpDeTeste daPoliticaDoRealm(String realmJson) {
        String tipo = JsonPath.read(realmJson, "$.otpPolicyType");
        if (!"totp".equals(tipo)) {
            throw new IllegalArgumentException("A política OTP do realm não é TOTP: " + tipo);
        }
        return new TotpDeTeste(
                JsonPath.read(realmJson, "$.otpPolicyAlgorithm"),
                JsonPath.<Integer>read(realmJson, "$.otpPolicyDigits"),
                JsonPath.<Integer>read(realmJson, "$.otpPolicyPeriod"),
                JsonPath.<Integer>read(realmJson, "$.otpPolicyLookAheadWindow"));
    }

    public String segredoAleatorio() {
        StringBuilder segredo = new StringBuilder(TAMANHO_DO_SEGREDO);
        for (int posicao = 0; posicao < TAMANHO_DO_SEGREDO; posicao++) {
            segredo.append(ALFABETO.charAt(ALEATORIO.nextInt(ALFABETO.length())));
        }
        return segredo.toString();
    }

    public String codigoAtual(String segredo) {
        return codigo(segredo, Instant.now());
    }

    public String codigoExpirado(String segredo) {
        return codigoExpirado(segredo, Instant.now());
    }

    public String codigoExpirado(String segredo, Instant agora) {
        return codigo(segredo, agora.minusSeconds((long) periodoEmSegundos * (janelaDeTolerancia + 2)));
    }

    public String codigoIncorreto(String segredo) {
        Instant agora = Instant.now();
        Set<String> aceitaveis = new HashSet<>();
        for (int janela = -janelaDeTolerancia - 1; janela <= janelaDeTolerancia + 1; janela++) {
            aceitaveis.add(codigo(segredo, agora.plusSeconds((long) janela * periodoEmSegundos)));
        }
        for (int candidato = 0; ; candidato++) {
            String codigo = String.format("%0" + digitos + "d", candidato);
            if (!aceitaveis.contains(codigo)) {
                return codigo;
            }
        }
    }

    public String codigo(String segredo, Instant instante) {
        long contador = instante.getEpochSecond() / periodoEmSegundos;
        try {
            Mac mac = Mac.getInstance(algoritmo);
            mac.init(new SecretKeySpec(segredo.getBytes(StandardCharsets.UTF_8), algoritmo));
            byte[] resumo = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(contador).array());
            int deslocamento = resumo[resumo.length - 1] & 0x0f;
            long binario = ((resumo[deslocamento] & 0x7fL) << 24)
                    | ((resumo[deslocamento + 1] & 0xffL) << 16)
                    | ((resumo[deslocamento + 2] & 0xffL) << 8)
                    | (resumo[deslocamento + 3] & 0xffL);
            long modulo = (long) Math.pow(10, digitos);
            return String.format("%0" + digitos + "d", binario % modulo);
        } catch (GeneralSecurityException erro) {
            throw new IllegalStateException("Algoritmo TOTP indisponível: " + algoritmo, erro);
        }
    }

    public String credencialDeImportacao(String segredo) {
        String dadosSecretos = "{\\\"value\\\":\\\"" + segredo + "\\\"}";
        String dadosPublicos = "{\\\"subType\\\":\\\"totp\\\",\\\"digits\\\":" + digitos
                + ",\\\"period\\\":" + periodoEmSegundos
                + ",\\\"algorithm\\\":\\\"" + algoritmo + "\\\",\\\"counter\\\":0}";
        return "{\"type\":\"otp\",\"secretData\":\"" + dadosSecretos
                + "\",\"credentialData\":\"" + dadosPublicos + "\"}";
    }
}
