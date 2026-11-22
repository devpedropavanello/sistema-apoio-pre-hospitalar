package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.springframework.transaction.annotation.Transactional;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public class RegistrarOcorrenciaService implements RegistrarOcorrenciaUseCase {

    private final OcorrenciaRepository ocorrenciaRepository;
    private final Clock clock;

    public RegistrarOcorrenciaService(OcorrenciaRepository ocorrenciaRepository, Clock clock) {
        this.ocorrenciaRepository = Objects.requireNonNull(
                ocorrenciaRepository,
                "Repositório de ocorrências não pode ser nulo");
        this.clock = Objects.requireNonNull(clock, "Relógio não pode ser nulo");
    }

    @Override
    @Transactional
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

        ocorrenciaRepository.save(ocorrencia);

        return RegistrarOcorrenciaResult.from(ocorrencia);
    }
}
