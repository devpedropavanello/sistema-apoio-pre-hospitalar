package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;

public record ExtracaoRelato(
        QueixaPrincipalCandidata queixaPrincipal,
        List<AchadoCandidato> achados,
        List<AmbiguidadeCandidata> ambiguidades) {

    public ExtracaoRelato {
        achados = copiar(achados);
        ambiguidades = copiar(ambiguidades);
    }

    public record QueixaPrincipalCandidata(EstadoQueixaPrincipal estado, List<String> citacoes) {

        public QueixaPrincipalCandidata {
            citacoes = copiar(citacoes);
        }
    }

    public record AchadoCandidato(CodigoAchado codigo, EstadoAchado estado, List<String> citacoes) {

        public AchadoCandidato {
            citacoes = copiar(citacoes);
        }
    }

    public record AmbiguidadeCandidata(CodigoAchado codigo, List<String> citacoes) {

        public AmbiguidadeCandidata {
            citacoes = copiar(citacoes);
        }
    }

    private static <T> List<T> copiar(List<T> itens) {
        return itens == null ? null : Collections.unmodifiableList(new ArrayList<>(itens));
    }
}
