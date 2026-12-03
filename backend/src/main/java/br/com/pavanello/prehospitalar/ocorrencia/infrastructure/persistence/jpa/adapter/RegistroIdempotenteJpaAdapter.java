package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.HashComando;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotente;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaIdempotenciaRepository;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

public final class RegistroIdempotenteJpaAdapter implements RegistroIdempotenteRepository {

    private static final Duration LIMITE_DE_ESPERA_POR_LOCK = Duration.ofSeconds(3);

    private final SpringDataOcorrenciaIdempotenciaRepository repository;

    public RegistroIdempotenteJpaAdapter(SpringDataOcorrenciaIdempotenciaRepository repository) {
        this.repository = Objects.requireNonNull(
                repository,
                "Repositório Spring Data de idempotência não pode ser nulo"
        );
    }

    @Override
    public boolean reservar(ChaveIdempotencia chave, HashComando hash, OcorrenciaId ocorrenciaId) {
        ChaveIdempotencia chaveValidada = Objects.requireNonNull(chave, "Chave de idempotência não pode ser nula");
        HashComando hashValidado = Objects.requireNonNull(hash, "Hash do comando não pode ser nulo");
        OcorrenciaId idValidado = Objects.requireNonNull(
                ocorrenciaId,
                "Identificador da ocorrência não pode ser nulo"
        );

        repository.limitarEsperaPorLockNaTransacao(LIMITE_DE_ESPERA_POR_LOCK.toMillis());

        int linhasAfetadas = repository.reservar(
                chaveValidada.valor(),
                hashValidado.versao(),
                hashValidado.valor(),
                idValidado.value()
        );

        return switch (linhasAfetadas) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IllegalStateException(
                    "Reserva de idempotência afetou quantidade inesperada de linhas: " + linhasAfetadas
            );
        };
    }

    @Override
    public Optional<RegistroIdempotente> buscarPorChave(ChaveIdempotencia chave) {
        ChaveIdempotencia chaveValidada = Objects.requireNonNull(chave, "Chave de idempotência não pode ser nula");

        return repository.buscarRegistro(chaveValidada.valor())
                .map(projecao -> new RegistroIdempotente(
                        new HashComando(projecao.versaoHash(), projecao.hashComando()),
                        new OcorrenciaId(projecao.ocorrenciaId()),
                        projecao.registradaEm()
                ));
    }
}
