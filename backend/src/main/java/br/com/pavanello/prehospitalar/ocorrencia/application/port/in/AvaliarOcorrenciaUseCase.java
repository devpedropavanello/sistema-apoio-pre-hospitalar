package br.com.pavanello.prehospitalar.ocorrencia.application.port.in;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;

public interface AvaliarOcorrenciaUseCase {

    AvaliarOcorrenciaResult avaliar(AvaliarOcorrenciaCommand command);
}
