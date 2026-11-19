package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.EstruturarRelatoCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AchadoExtraido;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AlvoPendencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.LimitesEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PendenciaExtracao;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.QueixaPrincipalExtraida;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TrechoEvidencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.AchadoCandidato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.AmbiguidadeCandidata;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.QueixaPrincipalCandidata;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;

public class EstruturarRelatoService implements EstruturarRelatoUseCase {

    private static final String CAMPO_EXTRACAO = "extracao";
    private static final String CAMPO_QUEIXA_PRINCIPAL = "queixaPrincipal";
    private static final String CAMPO_ACHADOS = "achados";
    private static final String CAMPO_AMBIGUIDADES = "ambiguidades";
    private static final String SUFIXO_CODIGO = ".codigo";
    private static final String SUFIXO_ESTADO = ".estado";
    private static final String SUFIXO_CITACOES = ".citacoes";

    private static final Comparator<PendenciaExtracao> ORDEM_DAS_PENDENCIAS = Comparator
            .comparing(PendenciaExtracao::alvo, AlvoPendencia.ORDEM_CANONICA)
            .thenComparing(PendenciaExtracao::motivo);

    private final ServicoEstruturacaoRelato servicoEstruturacaoRelato;
    private final Clock clock;

    public EstruturarRelatoService(ServicoEstruturacaoRelato servicoEstruturacaoRelato, Clock clock) {
        this.servicoEstruturacaoRelato = Objects.requireNonNull(
                servicoEstruturacaoRelato,
                "Serviço de estruturação de relato não pode ser nulo");
        this.clock = Objects.requireNonNull(clock, "Relógio não pode ser nulo");
    }

    @Override
    public EstruturarRelatoResult estruturar(EstruturarRelatoCommand command) {
        Objects.requireNonNull(command, "Comando de estruturação de relato não pode ser nulo");

        String descricao = command.descricao();
        ExtracaoRelato extracao = servicoEstruturacaoRelato.extrair(descricao);
        if (extracao == null) {
            throw invalida(CAMPO_EXTRACAO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }

        LocalizadorDeCitacoes localizador = new LocalizadorDeCitacoes(descricao);
        QueixaPrincipalExtraida queixa = resolverQueixa(extracao.queixaPrincipal(), localizador);
        List<AchadoExtraido> achados = new ArrayList<>();
        Map<CodigoAchado, List<AchadoExtraido>> porCodigo = resolverAchados(extracao.achados(), localizador);
        for (CodigoAchado codigo : CodigoAchado.values()) {
            achados.addAll(porCodigo.getOrDefault(codigo, List.of(naoInformado(codigo))));
        }
        List<PendenciaExtracao> pendencias = new ArrayList<>();
        if (queixa.estado() == EstadoQueixaPrincipal.AMBIGUO) {
            pendencias.add(new PendenciaExtracao(
                    AlvoPendencia.queixaPrincipal(), MotivoPendencia.AMBIGUIDADE, queixa.evidencias()));
        }
        pendencias.addAll(resolverAmbiguidades(extracao.ambiguidades(), localizador));
        pendencias.addAll(detectarConflitos(porCodigo));
        pendencias.sort(ORDEM_DAS_PENDENCIAS);

        Instant processadoEm = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return new EstruturarRelatoResult(processadoEm, queixa, achados, pendencias);
    }

    private static QueixaPrincipalExtraida resolverQueixa(
            QueixaPrincipalCandidata candidata, LocalizadorDeCitacoes localizador) {
        if (candidata == null) {
            throw invalida(CAMPO_QUEIXA_PRINCIPAL, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        if (candidata.estado() == null) {
            throw invalida(CAMPO_QUEIXA_PRINCIPAL + SUFIXO_ESTADO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        String campoCitacoes = CAMPO_QUEIXA_PRINCIPAL + SUFIXO_CITACOES;
        boolean exigeEvidencia = candidata.estado() != EstadoQueixaPrincipal.NAO_INFORMADO;
        List<TrechoEvidencia> evidencias = resolverCitacoes(
                campoCitacoes, candidata.citacoes(), exigeEvidencia, localizador);
        String valor = candidata.estado() == EstadoQueixaPrincipal.INFORMADO
                ? QueixaPrincipalExtraida.derivarValor(evidencias)
                : null;
        return new QueixaPrincipalExtraida(candidata.estado(), valor, evidencias);
    }

    private static Map<CodigoAchado, List<AchadoExtraido>> resolverAchados(
            List<AchadoCandidato> candidatos, LocalizadorDeCitacoes localizador) {
        if (candidatos == null) {
            throw invalida(CAMPO_ACHADOS, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        Map<CodigoAchado, List<AchadoExtraido>> porCodigo = new EnumMap<>(CodigoAchado.class);
        Set<List<Object>> pares = new HashSet<>();
        for (int i = 0; i < candidatos.size(); i++) {
            String campo = CAMPO_ACHADOS + "[" + i + "]";
            AchadoCandidato candidato = candidatos.get(i);
            if (candidato == null) {
                throw invalida(campo, ExtracaoRelatoInvalidaException.OBRIGATORIO);
            }
            if (candidato.codigo() == null) {
                throw invalida(campo + SUFIXO_CODIGO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
            }
            if (candidato.estado() == null) {
                throw invalida(campo + SUFIXO_ESTADO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
            }
            if (candidato.estado() == EstadoAchado.NAO_INFORMADO) {
                throw invalida(campo + SUFIXO_ESTADO, ExtracaoRelatoInvalidaException.ESTADO_NAO_PERMITIDO);
            }
            if (!pares.add(List.of(candidato.codigo(), candidato.estado()))) {
                throw invalida(campo, ExtracaoRelatoInvalidaException.DUPLICADO);
            }
            List<TrechoEvidencia> evidencias = resolverCitacoes(
                    campo + SUFIXO_CITACOES, candidato.citacoes(), true, localizador);
            porCodigo.computeIfAbsent(candidato.codigo(), codigo -> new ArrayList<>())
                    .add(new AchadoExtraido(candidato.codigo(), candidato.estado(), evidencias));
        }
        porCodigo.values().forEach(lista -> lista.sort(Comparator.comparing(AchadoExtraido::estado)));
        return porCodigo;
    }

    private static List<PendenciaExtracao> resolverAmbiguidades(
            List<AmbiguidadeCandidata> candidatas, LocalizadorDeCitacoes localizador) {
        if (candidatas == null) {
            throw invalida(CAMPO_AMBIGUIDADES, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        List<PendenciaExtracao> pendencias = new ArrayList<>();
        Set<CodigoAchado> codigos = new HashSet<>();
        for (int i = 0; i < candidatas.size(); i++) {
            String campo = CAMPO_AMBIGUIDADES + "[" + i + "]";
            AmbiguidadeCandidata candidata = candidatas.get(i);
            if (candidata == null) {
                throw invalida(campo, ExtracaoRelatoInvalidaException.OBRIGATORIO);
            }
            if (candidata.codigo() == null) {
                throw invalida(campo + SUFIXO_CODIGO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
            }
            if (!codigos.add(candidata.codigo())) {
                throw invalida(campo, ExtracaoRelatoInvalidaException.DUPLICADO);
            }
            List<TrechoEvidencia> evidencias = resolverCitacoes(
                    campo + SUFIXO_CITACOES, candidata.citacoes(), true, localizador);
            pendencias.add(new PendenciaExtracao(
                    AlvoPendencia.achado(candidata.codigo()), MotivoPendencia.AMBIGUIDADE, evidencias));
        }
        return pendencias;
    }

    private static List<PendenciaExtracao> detectarConflitos(Map<CodigoAchado, List<AchadoExtraido>> porCodigo) {
        List<PendenciaExtracao> conflitos = new ArrayList<>();
        porCodigo.forEach((codigo, achados) -> {
            List<TrechoEvidencia> afirmadas = evidenciasDe(achados, EstadoAchado.AFIRMADO);
            List<TrechoEvidencia> negadas = evidenciasDe(achados, EstadoAchado.NEGADO_EXPLICITAMENTE);
            if (!afirmadas.isEmpty() && !negadas.isEmpty()) {
                List<TrechoEvidencia> todas = new ArrayList<>(afirmadas);
                todas.addAll(negadas);
                conflitos.add(new PendenciaExtracao(AlvoPendencia.achado(codigo), MotivoPendencia.CONFLITO,
                        TrechoEvidencia.ordenadasSemRepeticao(todas)));
            }
        });
        return conflitos;
    }

    private static List<TrechoEvidencia> evidenciasDe(List<AchadoExtraido> achados, EstadoAchado estado) {
        return achados.stream()
                .filter(achado -> achado.estado() == estado)
                .flatMap(achado -> achado.evidencias().stream())
                .toList();
    }

    private static List<TrechoEvidencia> resolverCitacoes(
            String campo, List<String> citacoes, boolean exigeEvidencia, LocalizadorDeCitacoes localizador) {
        if (citacoes == null) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        if (citacoes.size() > LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO);
        }
        if (citacoes.isEmpty() && exigeEvidencia) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.EVIDENCIA_OBRIGATORIA);
        }
        if (!citacoes.isEmpty() && !exigeEvidencia) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.EVIDENCIA_NAO_PERMITIDA);
        }
        List<TrechoEvidencia> evidencias = new ArrayList<>();
        for (int i = 0; i < citacoes.size(); i++) {
            evidencias.add(localizador.localizar(campo + "[" + i + "]", citacoes.get(i)));
        }
        return TrechoEvidencia.ordenadasSemRepeticao(evidencias);
    }

    private static AchadoExtraido naoInformado(CodigoAchado codigo) {
        return new AchadoExtraido(codigo, EstadoAchado.NAO_INFORMADO, List.of());
    }

    private static ExtracaoRelatoInvalidaException invalida(String campo, String codigo) {
        return new ExtracaoRelatoInvalidaException(campo, codigo);
    }
}
