package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

import java.util.Optional;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public interface RegistroIdempotenteRepository {

    boolean reservar(ChaveIdempotencia chave, HashComando hash, OcorrenciaId ocorrenciaId);

    Optional<RegistroIdempotente> buscarPorChave(ChaveIdempotencia chave);
}
