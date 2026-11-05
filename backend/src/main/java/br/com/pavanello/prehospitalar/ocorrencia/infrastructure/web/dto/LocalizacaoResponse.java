package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;

public record LocalizacaoResponse(
        Double latitude,
        Double longitude,
        String enderecoInformado) {

    public static LocalizacaoResponse fromDomain(Localizacao localizacao) {
        return new LocalizacaoResponse(
                localizacao.latitude().orElse(null),
                localizacao.longitude().orElse(null),
                localizacao.enderecoInformado().orElse(null));
    }
}
