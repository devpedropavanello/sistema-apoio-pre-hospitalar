package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ConflitoIdempotenciaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.HashComando;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotente;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public class RegistrarOcorrenciaService implements RegistrarOcorrenciaUseCase {

    private final OcorrenciaRepository ocorrenciaRepository;
    private final RegistroIdempotenteRepository registroIdempotenteRepository;
    private final Clock clock;

    public RegistrarOcorrenciaService(
            OcorrenciaRepository ocorrenciaRepository,
            RegistroIdempotenteRepository registroIdempotenteRepository,
            Clock clock) {
        this.ocorrenciaRepository = Objects.requireNonNull(
                ocorrenciaRepository,
                "Repositório de ocorrências não pode ser nulo");
        this.registroIdempotenteRepository = Objects.requireNonNull(
                registroIdempotenteRepository,
                "Repositório de registros idempotentes não pode ser nulo");
        this.clock = Objects.requireNonNull(clock, "Relógio não pode ser nulo");
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RegistrarOcorrenciaResult registrar(RegistrarOcorrenciaCommand command) {
        Objects.requireNonNull(command, "Comando de registro de ocorrência não pode ser nulo");

        LocalizacaoInput localizacaoInput = command.localizacao();
        Localizacao localizacao = localizacaoInput == null
                ? null
                : Localizacao.create(
                        localizacaoInput.latitude(),
                        localizacaoInput.longitude(),
                        localizacaoInput.enderecoInformado(),
                        localizacaoInput.precisaoMetros(),
                        localizacaoInput.origemCoordenadas(),
                        localizacaoInput.origemEndereco(),
                        localizacaoInput.enderecoConfirmado(),
                        localizacaoInput.dispositivoNoLocal());

        OcorrenciaId id = OcorrenciaId.generate();
        Instant registradaEm = clock.instant().truncatedTo(ChronoUnit.MICROS);

        Ocorrencia ocorrencia = Ocorrencia.create(
                id,
                command.descricao(),
                command.telefoneContato(),
                localizacao,
                registradaEm);

        ChaveIdempotencia chave = command.chaveIdempotencia();
        if (chave == null) {
            ocorrenciaRepository.save(ocorrencia);
            return RegistrarOcorrenciaResult.from(ocorrencia);
        }

        return registrarComChave(chave, ocorrencia);
    }

    private RegistrarOcorrenciaResult registrarComChave(ChaveIdempotencia chave, Ocorrencia ocorrencia) {
        HashComando hash = CanonicalizadorRegistroOcorrencia.hashDe(ocorrencia);

        if (registroIdempotenteRepository.reservar(chave, hash, ocorrencia.id())) {
            ocorrenciaRepository.save(ocorrencia);
            return RegistrarOcorrenciaResult.from(ocorrencia);
        }

        RegistroIdempotente registrado = registroIdempotenteRepository.buscarPorChave(chave)
                .orElseThrow(() -> new IllegalStateException(
                        "Reserva de idempotência existente não foi localizada após o conflito"));
        if (!registrado.hash().equals(hash)) {
            throw new ConflitoIdempotenciaException();
        }

        return new RegistrarOcorrenciaResult(
                registrado.ocorrenciaId(),
                StatusOcorrencia.RECEBIDA,
                registrado.registradaEm());
    }
}
