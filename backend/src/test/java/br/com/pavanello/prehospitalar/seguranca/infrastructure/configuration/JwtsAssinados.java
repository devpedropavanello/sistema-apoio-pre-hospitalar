package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;

final class JwtsAssinados {

    private static final String ALFABETO_BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private JwtsAssinados() {
    }

    static JWTClaimsSet.Builder claimsValidas() {
        Instant agora = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(JwtsSinteticos.ISSUER)
                .subject("sujeito-sintetico")
                .audience(JwtsSinteticos.AUDIENCIA)
                .claim("azp", JwtsSinteticos.AZP)
                .claim("typ", "Bearer")
                .claim("acr", "1")
                .issueTime(Date.from(agora.minusSeconds(10)))
                .expirationTime(Date.from(agora.plusSeconds(290)));
    }

    static JWTClaimsSet.Builder claimsValidasComPapeis(String... papeis) {
        return claimsValidas().claim("resource_access",
                Map.of(JwtsSinteticos.CLIENT_DA_API, Map.of("roles", List.of(papeis))));
    }

    static String rs256(ChaveRsaSintetica chave, JWTClaimsSet.Builder claims) {
        return assinar(JWSAlgorithm.RS256, chave, chave.kid(), JOSEObjectType.JWT, claims);
    }

    static String rs256ComKid(ChaveRsaSintetica chave, String kid, JWTClaimsSet.Builder claims) {
        return assinar(JWSAlgorithm.RS256, chave, kid, JOSEObjectType.JWT, claims);
    }

    static String rs256ComTipoJose(ChaveRsaSintetica chave, JOSEObjectType tipo, JWTClaimsSet.Builder claims) {
        return assinar(JWSAlgorithm.RS256, chave, chave.kid(), tipo, claims);
    }

    static String comAlgoritmoRsa(JWSAlgorithm algoritmo, ChaveRsaSintetica chave, JWTClaimsSet.Builder claims) {
        return assinar(algoritmo, chave, chave.kid(), JOSEObjectType.JWT, claims);
    }

    static String hs256ComChavePublicaComoSegredo(ChaveRsaSintetica chave, JWTClaimsSet.Builder claims) {
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(chave.kid()).type(JOSEObjectType.JWT).build(),
                    claims.build());
            jwt.sign(new MACSigner(chave.bytesDaChavePublica()));
            return jwt.serialize();
        } catch (JOSEException erro) {
            throw new IllegalStateException("Falha ao assinar JWT HS256 sintético", erro);
        }
    }

    static String semAssinaturaAlgNone(JWTClaimsSet.Builder claims) {
        return new PlainJWT(claims.build()).serialize();
    }

    static String algNoneComKidEAssinaturaVazia(String kid, JWTClaimsSet.Builder claims) {
        String cabecalho = Base64URL.encode("{\"alg\":\"none\",\"typ\":\"JWT\",\"kid\":\"" + kid + "\"}").toString();
        return cabecalho + "." + Base64URL.encode(claims.build().toString()) + ".";
    }

    static String comAssinaturaAdulterada(String token) {
        String[] partes = token.split("\\.", -1);
        char[] assinatura = partes[2].toCharArray();
        int posicao = assinatura.length / 2;
        assinatura[posicao] = ALFABETO_BASE64URL.charAt((ALFABETO_BASE64URL.indexOf(assinatura[posicao]) + 1)
                % ALFABETO_BASE64URL.length());
        return partes[0] + "." + partes[1] + "." + new String(assinatura);
    }

    static String comPayloadSubstituidoMantendoAssinatura(String tokenOriginal, JWTClaimsSet.Builder novasClaims) {
        String[] partes = tokenOriginal.split("\\.", -1);
        return partes[0] + "." + Base64URL.encode(novasClaims.build().toString()) + "." + partes[2];
    }

    private static String assinar(
            JWSAlgorithm algoritmo, ChaveRsaSintetica chave, String kid, JOSEObjectType tipo,
            JWTClaimsSet.Builder claims) {
        try {
            JWSHeader.Builder cabecalho = new JWSHeader.Builder(algoritmo).type(tipo);
            if (kid != null) {
                cabecalho.keyID(kid);
            }
            SignedJWT jwt = new SignedJWT(cabecalho.build(), claims.build());
            jwt.sign(new RSASSASigner(chave.completa()));
            return jwt.serialize();
        } catch (JOSEException erro) {
            throw new IllegalStateException("Falha ao assinar JWT sintético", erro);
        }
    }
}
