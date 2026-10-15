package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

public record RegistrarOcorrenciaCommand(
        String descricao,
        String telefoneContato,
        LocalizacaoInput localizacao) {
}
