package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;

final class ChaveRsaSintetica {

    private static final int TAMANHO_EM_BITS = 2048;

    private final RSAKey completa;

    private ChaveRsaSintetica(RSAKey completa) {
        this.completa = completa;
    }

    static ChaveRsaSintetica gerar(String kid) {
        try {
            return new ChaveRsaSintetica(new RSAKeyGenerator(TAMANHO_EM_BITS)
                    .keyID(kid)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .generate());
        } catch (JOSEException erro) {
            throw new IllegalStateException("Falha ao gerar chave RSA sintética", erro);
        }
    }

    String kid() {
        return completa.getKeyID();
    }

    RSAKey completa() {
        return completa;
    }

    JWK publica() {
        return completa.toPublicJWK();
    }

    JWK publicaSemAlgoritmo() {
        return new RSAKey.Builder(completa.toPublicJWK().toRSAKey())
                .algorithm(null)
                .build();
    }

    byte[] bytesDaChavePublica() {
        try {
            return completa.toRSAPublicKey().getEncoded();
        } catch (JOSEException erro) {
            throw new IllegalStateException("Falha ao exportar chave pública sintética", erro);
        }
    }
}
