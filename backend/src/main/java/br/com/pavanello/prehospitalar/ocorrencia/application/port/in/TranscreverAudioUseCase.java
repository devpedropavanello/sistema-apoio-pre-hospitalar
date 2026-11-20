package br.com.pavanello.prehospitalar.ocorrencia.application.port.in;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;

public interface TranscreverAudioUseCase {

    TranscricaoResult transcrever(TranscreverAudioCommand command);
}
