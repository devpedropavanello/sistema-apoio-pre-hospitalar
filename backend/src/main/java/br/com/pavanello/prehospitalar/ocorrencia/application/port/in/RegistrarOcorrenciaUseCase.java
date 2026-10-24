package br.com.pavanello.prehospitalar.ocorrencia.application.port.in;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;

public interface RegistrarOcorrenciaUseCase {

    RegistrarOcorrenciaResult registrar(RegistrarOcorrenciaCommand command);
}
