package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

public record LocalizacaoInput(
        Double latitude,
        Double longitude,
        String enderecoInformado) {
}
