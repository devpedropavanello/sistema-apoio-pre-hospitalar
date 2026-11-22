package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;

public record LocalizacaoRequest(
        Double latitude,
        Double longitude,
        String enderecoInformado,
        Double precisaoMetros,
        OrigemCoordenadas origemCoordenadas,
        OrigemEndereco origemEndereco,
        Boolean enderecoConfirmado,
        Boolean dispositivoNoLocal) {

    LocalizacaoInput toInput() {
        return new LocalizacaoInput(
                latitude,
                longitude,
                enderecoInformado,
                precisaoMetros,
                origemCoordenadas,
                origemEndereco,
                enderecoConfirmado,
                dispositivoNoLocal);
    }
}
