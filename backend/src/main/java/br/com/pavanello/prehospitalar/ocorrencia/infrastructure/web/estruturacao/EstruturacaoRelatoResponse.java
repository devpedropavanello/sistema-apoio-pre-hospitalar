package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.time.Instant;
import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AchadoExtraido;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AlvoPendencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PendenciaExtracao;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.QueixaPrincipalExtraida;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TrechoEvidencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;

public record EstruturacaoRelatoResponse(
        String tipoContrato,
        int versaoContrato,
        Instant processadoEm,
        QueixaPrincipalResponse queixaPrincipal,
        List<AchadoResponse> achados,
        List<PendenciaResponse> pendencias) {

    public record QueixaPrincipalResponse(
            EstadoQueixaPrincipal estado, String valor, List<EvidenciaResponse> evidencias) {
    }

    public record AchadoResponse(CodigoAchado codigo, EstadoAchado estado, List<EvidenciaResponse> evidencias) {
    }

    public record PendenciaResponse(AlvoResponse alvo, MotivoPendencia motivo, List<EvidenciaResponse> evidencias) {
    }

    public record AlvoResponse(AlvoPendencia.TipoAlvo tipo, CodigoAchado codigo) {
    }

    public record EvidenciaResponse(int inicio, int fim, String trecho) {
    }

    static EstruturacaoRelatoResponse fromResult(EstruturarRelatoResult resultado) {
        return new EstruturacaoRelatoResponse(
                resultado.tipoContrato(),
                resultado.versaoContrato(),
                resultado.processadoEm(),
                queixaDe(resultado.queixaPrincipal()),
                resultado.achados().stream().map(EstruturacaoRelatoResponse::achadoDe).toList(),
                resultado.pendencias().stream().map(EstruturacaoRelatoResponse::pendenciaDe).toList());
    }

    private static QueixaPrincipalResponse queixaDe(QueixaPrincipalExtraida queixa) {
        return new QueixaPrincipalResponse(queixa.estado(), queixa.valor(), evidenciasDe(queixa.evidencias()));
    }

    private static AchadoResponse achadoDe(AchadoExtraido achado) {
        return new AchadoResponse(achado.codigo(), achado.estado(), evidenciasDe(achado.evidencias()));
    }

    private static PendenciaResponse pendenciaDe(PendenciaExtracao pendencia) {
        return new PendenciaResponse(
                new AlvoResponse(pendencia.alvo().tipo(), pendencia.alvo().codigo()),
                pendencia.motivo(),
                evidenciasDe(pendencia.evidencias()));
    }

    private static List<EvidenciaResponse> evidenciasDe(List<TrechoEvidencia> evidencias) {
        return evidencias.stream()
                .map(evidencia -> new EvidenciaResponse(evidencia.inicio(), evidencia.fim(), evidencia.trecho()))
                .toList();
    }
}
