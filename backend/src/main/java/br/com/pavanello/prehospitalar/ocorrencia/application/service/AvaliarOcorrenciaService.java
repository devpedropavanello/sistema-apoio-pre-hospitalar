package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaJaAvaliadaException;

public class AvaliarOcorrenciaService implements AvaliarOcorrenciaUseCase {

    private final OcorrenciaRepository ocorrenciaRepository;
    private final Clock clock;

    public AvaliarOcorrenciaService(OcorrenciaRepository ocorrenciaRepository, Clock clock) {
        this.ocorrenciaRepository = Objects.requireNonNull(
                ocorrenciaRepository,
                "Repositório de ocorrências não pode ser nulo");
        this.clock = Objects.requireNonNull(clock, "Relógio não pode ser nulo");
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AvaliarOcorrenciaResult avaliar(AvaliarOcorrenciaCommand command) {
        Objects.requireNonNull(command, "Comando de avaliação de ocorrência não pode ser nulo");

        OcorrenciaId id = command.id();
        Ocorrencia ocorrencia = ocorrenciaRepository.buscarPorId(id)
                .orElseThrow(() -> new OcorrenciaNaoEncontradaException(id));

        Instant avaliadaEm = clock.instant().truncatedTo(ChronoUnit.MICROS);
        AvaliacaoOcorrencia avaliacao = AvaliacaoOcorrencia.create(
                command.observacoes(),
                command.autor(),
                avaliadaEm);

        Ocorrencia ocorrenciaAvaliada = aplicarAvaliacao(ocorrencia, avaliacao);

        if (!ocorrenciaRepository.atualizarAvaliacaoSeRecebida(ocorrenciaAvaliada)) {
            throw classificarAtualizacaoRecusada(id);
        }

        return AvaliarOcorrenciaResult.from(ocorrenciaAvaliada);
    }

    private static Ocorrencia aplicarAvaliacao(Ocorrencia ocorrencia, AvaliacaoOcorrencia avaliacao) {
        try {
            return ocorrencia.avaliar(avaliacao);
        } catch (OcorrenciaInvalidaException erro) {
            if (AvaliacaoOcorrencia.CAMPO_AVALIADA_EM.equals(erro.getCampo())
                    && Ocorrencia.ANTERIOR_AO_REGISTRO.equals(erro.getCodigo())) {
                throw new IllegalStateException(
                        "Relógio do servidor produziu instante de avaliação anterior ao registro da ocorrência",
                        erro);
            }
            throw erro;
        }
    }

    private RuntimeException classificarAtualizacaoRecusada(OcorrenciaId id) {
        return ocorrenciaRepository.buscarPorId(id)
                .<RuntimeException>map(relida -> switch (relida.status()) {
                    case AVALIADA -> new OcorrenciaJaAvaliadaException(id);
                    case RECEBIDA -> new IllegalStateException(
                            "Atualização condicional da avaliação recusada para ocorrência ainda recebida");
                })
                .orElseGet(() -> new OcorrenciaNaoEncontradaException(id));
    }
}
