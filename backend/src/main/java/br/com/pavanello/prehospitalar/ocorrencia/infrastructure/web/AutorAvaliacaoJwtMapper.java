package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.IdentidadeAvaliacaoInvalidaException;

public final class AutorAvaliacaoJwtMapper {

    private AutorAvaliacaoJwtMapper() {
    }

    public static AutorAvaliacao autorDe(Jwt jwt) {
        if (jwt == null
                || !(jwt.getClaims().get(JwtClaimNames.ISS) instanceof String issuer)
                || !(jwt.getClaims().get(JwtClaimNames.SUB) instanceof String subject)) {
            throw new IdentidadeAvaliacaoInvalidaException();
        }
        try {
            return AutorAvaliacao.create(issuer, subject);
        } catch (OcorrenciaInvalidaException erro) {
            throw new IdentidadeAvaliacaoInvalidaException(erro);
        }
    }
}
