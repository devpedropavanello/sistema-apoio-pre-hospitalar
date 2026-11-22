package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;

public record LocalizacaoInput(
        Double latitude,
        Double longitude,
        String enderecoInformado,
        Double precisaoMetros,
        OrigemCoordenadas origemCoordenadas,
        OrigemEndereco origemEndereco,
        Boolean enderecoConfirmado,
        Boolean dispositivoNoLocal) {

    public LocalizacaoInput(Double latitude, Double longitude, String enderecoInformado) {
        this(latitude, longitude, enderecoInformado, null, null, null, null, null);
    }
}
