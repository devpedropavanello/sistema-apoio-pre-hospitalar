package br.com.pavanello.prehospitalar.ocorrencia.application.port.in;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.EstruturarRelatoCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;

public interface EstruturarRelatoUseCase {

    EstruturarRelatoResult estruturar(EstruturarRelatoCommand command);
}
