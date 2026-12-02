package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

public record RegistrarOcorrenciaCommand(
        String descricao,
        String telefoneContato,
        LocalizacaoInput localizacao,
        ChaveIdempotencia chaveIdempotencia) {

    public RegistrarOcorrenciaCommand(String descricao, String telefoneContato, LocalizacaoInput localizacao) {
        this(descricao, telefoneContato, localizacao, null);
    }
}
