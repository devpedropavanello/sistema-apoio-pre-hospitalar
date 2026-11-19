package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.google.genai.types.Schema;
import com.google.genai.types.Type;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;

final class EsquemaCandidatoGemini {

    static final String QUEIXA_PRINCIPAL = "queixaPrincipal";
    static final String ACHADOS = "achados";
    static final String AMBIGUIDADES = "ambiguidades";
    static final String ESTADO = "estado";
    static final String CODIGO = "codigo";
    static final String CITACOES = "citacoes";

    private EsquemaCandidatoGemini() {
    }

    static Schema construir() {
        Schema queixa = objeto(
                Map.of(ESTADO, enumeracao(nomes(EstadoQueixaPrincipal.values())), CITACOES, citacoes()),
                List.of(ESTADO, CITACOES));
        Schema achado = objeto(
                Map.of(
                        CODIGO, enumeracao(nomes(CodigoAchado.values())),
                        ESTADO, enumeracao(estadosDeAchadoDeclaraveis()),
                        CITACOES, citacoes()),
                List.of(CODIGO, ESTADO, CITACOES));
        Schema ambiguidade = objeto(
                Map.of(CODIGO, enumeracao(nomes(CodigoAchado.values())), CITACOES, citacoes()),
                List.of(CODIGO, CITACOES));
        return Schema.builder()
                .type(new Type(Type.Known.OBJECT))
                .properties(Map.of(
                        QUEIXA_PRINCIPAL, queixa,
                        ACHADOS, lista(achado, LimitesCandidatoGemini.MAX_ACHADOS),
                        AMBIGUIDADES, lista(ambiguidade, LimitesCandidatoGemini.MAX_AMBIGUIDADES)))
                .required(List.of(QUEIXA_PRINCIPAL, ACHADOS, AMBIGUIDADES))
                .propertyOrdering(List.of(QUEIXA_PRINCIPAL, ACHADOS, AMBIGUIDADES))
                .build();
    }

    static List<String> estadosDeAchadoDeclaraveis() {
        return Arrays.stream(EstadoAchado.values())
                .filter(estado -> estado != EstadoAchado.NAO_INFORMADO)
                .map(Enum::name)
                .toList();
    }

    private static Schema objeto(Map<String, Schema> propriedades, List<String> obrigatorias) {
        return Schema.builder()
                .type(new Type(Type.Known.OBJECT))
                .properties(propriedades)
                .required(obrigatorias)
                .propertyOrdering(obrigatorias)
                .build();
    }

    private static Schema enumeracao(List<String> valores) {
        return Schema.builder().type(new Type(Type.Known.STRING)).enum_(valores).build();
    }

    private static Schema citacoes() {
        return lista(Schema.builder().type(new Type(Type.Known.STRING)).build(), LimitesCandidatoGemini.MAX_CITACOES);
    }

    private static Schema lista(Schema itens, int maximo) {
        return Schema.builder().type(new Type(Type.Known.ARRAY)).items(itens).maxItems((long) maximo).build();
    }

    private static <E extends Enum<E>> List<String> nomes(E[] valores) {
        return Arrays.stream(valores).map(Enum::name).toList();
    }
}
