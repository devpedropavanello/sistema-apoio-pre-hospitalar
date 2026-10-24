package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;

public record LocalizacaoRequest(
        Double latitude,
        Double longitude,
        String enderecoInformado) {

    LocalizacaoInput toInput() {
        return new LocalizacaoInput(latitude, longitude, enderecoInformado);
    }
}
