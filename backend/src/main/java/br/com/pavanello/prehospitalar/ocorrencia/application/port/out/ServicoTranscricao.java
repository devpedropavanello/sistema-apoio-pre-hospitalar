package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

public interface ServicoTranscricao {

    String transcrever(byte[] conteudo, String formatoMidia);
}
