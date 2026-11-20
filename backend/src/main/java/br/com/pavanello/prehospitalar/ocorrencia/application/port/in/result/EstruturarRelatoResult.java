package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;

public record EstruturarRelatoResult(
        Instant processadoEm,
        QueixaPrincipalExtraida queixaPrincipal,
        List<AchadoExtraido> achados,
        List<PendenciaExtracao> pendencias) {

    public static final String TIPO_CONTRATO = "ESTRUTURACAO_RELATO";
    public static final int VERSAO_CONTRATO = 1;

    public static final String CAMPO_PROCESSADO_EM = "processadoEm";
    public static final String CAMPO_QUEIXA_PRINCIPAL = "queixaPrincipal";
    public static final String CAMPO_ACHADOS = "achados";
    public static final String CAMPO_PENDENCIAS = "pendencias";
    public static final String CAMPO_EVIDENCIAS = "evidencias";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";

    private static final int NANOS_POR_MICROSSEGUNDO = 1_000;

    public EstruturarRelatoResult {
        if (processadoEm == null) {
            throw new OcorrenciaInvalidaException(CAMPO_PROCESSADO_EM, OBRIGATORIO);
        }
        if (processadoEm.getNano() % NANOS_POR_MICROSSEGUNDO != 0) {
            throw new OcorrenciaInvalidaException(CAMPO_PROCESSADO_EM, FORMATO_INVALIDO);
        }
        if (queixaPrincipal == null) {
            throw new OcorrenciaInvalidaException(CAMPO_QUEIXA_PRINCIPAL, OBRIGATORIO);
        }
        achados = copiarSemNulos(CAMPO_ACHADOS, achados);
        pendencias = copiarSemNulos(CAMPO_PENDENCIAS, pendencias);
        validarAchados(achados);
        validarPendencias(queixaPrincipal, achados, pendencias);
        validarCoerenciaEntreEvidencias(queixaPrincipal, achados, pendencias);
    }

    public String tipoContrato() {
        return TIPO_CONTRATO;
    }

    public int versaoContrato() {
        return VERSAO_CONTRATO;
    }

    private static <T> List<T> copiarSemNulos(String campo, List<T> itens) {
        if (itens == null || itens.stream().anyMatch(Objects::isNull)) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
        return List.copyOf(itens);
    }

    private static void validarAchados(List<AchadoExtraido> achados) {
        Set<CodigoAchado> codigos = EnumSet.noneOf(CodigoAchado.class);
        Set<List<Object>> pares = new HashSet<>();
        for (AchadoExtraido achado : achados) {
            codigos.add(achado.codigo());
            if (!pares.add(List.of(achado.codigo(), achado.estado()))) {
                throw achadosInconsistentes();
            }
        }
        if (codigos.size() != CodigoAchado.values().length) {
            throw achadosInconsistentes();
        }
        for (AchadoExtraido achado : achados) {
            if (achado.estado() == EstadoAchado.NAO_INFORMADO && estadosDe(achados, achado.codigo()).size() > 1) {
                throw achadosInconsistentes();
            }
        }
    }

    private static void validarPendencias(
            QueixaPrincipalExtraida queixa, List<AchadoExtraido> achados, List<PendenciaExtracao> pendencias) {
        Set<List<Object>> chaves = new HashSet<>();
        for (PendenciaExtracao pendencia : pendencias) {
            if (!chaves.add(List.of(pendencia.alvo(), pendencia.motivo()))) {
                throw pendenciasInconsistentes();
            }
        }
        validarAmbiguidadeDaQueixa(queixa, pendencias);
        for (CodigoAchado codigo : CodigoAchado.values()) {
            validarConflito(codigo, achados, pendencias);
        }
    }

    private static void validarAmbiguidadeDaQueixa(
            QueixaPrincipalExtraida queixa, List<PendenciaExtracao> pendencias) {
        PendenciaExtracao ambiguidade = buscar(pendencias, AlvoPendencia.queixaPrincipal(), MotivoPendencia.AMBIGUIDADE);
        boolean queixaAmbigua = queixa.estado() == EstadoQueixaPrincipal.AMBIGUO;
        if (queixaAmbigua != (ambiguidade != null)
                || (queixaAmbigua && !ambiguidade.evidencias().equals(queixa.evidencias()))) {
            throw pendenciasInconsistentes();
        }
    }

    private static void validarConflito(
            CodigoAchado codigo, List<AchadoExtraido> achados, List<PendenciaExtracao> pendencias) {
        List<EstadoAchado> estados = estadosDe(achados, codigo);
        boolean incompativeis = estados.contains(EstadoAchado.AFIRMADO)
                && estados.contains(EstadoAchado.NEGADO_EXPLICITAMENTE);
        PendenciaExtracao conflito = buscar(pendencias, AlvoPendencia.achado(codigo), MotivoPendencia.CONFLITO);
        if (incompativeis != (conflito != null)) {
            throw pendenciasInconsistentes();
        }
        if (conflito != null && !conflito.evidencias().equals(evidenciasConflitantes(achados, codigo))) {
            throw pendenciasInconsistentes();
        }
    }

    private static List<TrechoEvidencia> evidenciasConflitantes(List<AchadoExtraido> achados, CodigoAchado codigo) {
        List<TrechoEvidencia> evidencias = new ArrayList<>();
        for (AchadoExtraido achado : achados) {
            if (achado.codigo() == codigo
                    && (achado.estado() == EstadoAchado.AFIRMADO
                            || achado.estado() == EstadoAchado.NEGADO_EXPLICITAMENTE)) {
                evidencias.addAll(achado.evidencias());
            }
        }
        return TrechoEvidencia.ordenadasSemRepeticao(evidencias);
    }

    private static void validarCoerenciaEntreEvidencias(
            QueixaPrincipalExtraida queixa, List<AchadoExtraido> achados, List<PendenciaExtracao> pendencias) {
        Map<Integer, Integer> pontoDeCodigoPorPosicao = new HashMap<>();
        registrar(queixa.evidencias(), pontoDeCodigoPorPosicao);
        achados.forEach(achado -> registrar(achado.evidencias(), pontoDeCodigoPorPosicao));
        pendencias.forEach(pendencia -> registrar(pendencia.evidencias(), pontoDeCodigoPorPosicao));
    }

    private static void registrar(List<TrechoEvidencia> evidencias, Map<Integer, Integer> pontoDeCodigoPorPosicao) {
        for (TrechoEvidencia evidencia : evidencias) {
            int[] pontosDeCodigo = evidencia.trecho().codePoints().toArray();
            for (int i = 0; i < pontosDeCodigo.length; i++) {
                Integer existente = pontoDeCodigoPorPosicao.putIfAbsent(evidencia.inicio() + i, pontosDeCodigo[i]);
                if (existente != null && existente != pontosDeCodigo[i]) {
                    throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, COMBINACAO_INVALIDA);
                }
            }
        }
    }

    private static List<EstadoAchado> estadosDe(List<AchadoExtraido> achados, CodigoAchado codigo) {
        return achados.stream().filter(a -> a.codigo() == codigo).map(AchadoExtraido::estado).toList();
    }

    private static PendenciaExtracao buscar(
            List<PendenciaExtracao> pendencias, AlvoPendencia alvo, MotivoPendencia motivo) {
        return pendencias.stream()
                .filter(p -> p.alvo().equals(alvo) && p.motivo() == motivo)
                .findFirst()
                .orElse(null);
    }

    private static OcorrenciaInvalidaException achadosInconsistentes() {
        return new OcorrenciaInvalidaException(CAMPO_ACHADOS, COMBINACAO_INVALIDA);
    }

    private static OcorrenciaInvalidaException pendenciasInconsistentes() {
        return new OcorrenciaInvalidaException(CAMPO_PENDENCIAS, COMBINACAO_INVALIDA);
    }
}
