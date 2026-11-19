package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.AchadoCandidato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.AmbiguidadeCandidata;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.QueixaPrincipalCandidata;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class InterpretadorDeCandidatos {

    static final String CAMPO_RESPOSTA = "resposta";

    private static final long MAX_TOKENS_DO_JSON = 1_000;
    private static final int MAX_CARACTERES_DE_NOME = 64;
    private static final int MAX_CARACTERES_DE_NUMERO = 18;
    private static final char CARACTERE_NULO = 0;

    private static final Set<String> CAMPOS_DA_RAIZ = Set.of(
            EsquemaCandidatoGemini.QUEIXA_PRINCIPAL, EsquemaCandidatoGemini.ACHADOS, EsquemaCandidatoGemini.AMBIGUIDADES);
    private static final Set<String> CAMPOS_DA_QUEIXA = Set.of(
            EsquemaCandidatoGemini.ESTADO, EsquemaCandidatoGemini.CITACOES);
    private static final Set<String> CAMPOS_DO_ACHADO = Set.of(
            EsquemaCandidatoGemini.CODIGO, EsquemaCandidatoGemini.ESTADO, EsquemaCandidatoGemini.CITACOES);
    private static final Set<String> CAMPOS_DA_AMBIGUIDADE = Set.of(
            EsquemaCandidatoGemini.CODIGO, EsquemaCandidatoGemini.CITACOES);

    private static final JsonMapper MAPEADOR = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxDocumentLength(LimitesCandidatoGemini.MAX_BYTES_DO_JSON_CANDIDATO)
                            .maxNestingDepth(LimitesCandidatoGemini.PROFUNDIDADE_MAXIMA)
                            .maxTokenCount(MAX_TOKENS_DO_JSON)
                            .maxStringLength(LimitesCandidatoGemini.MAX_CARACTERES_POR_CITACAO_LIDA)
                            .maxNameLength(MAX_CARACTERES_DE_NOME)
                            .maxNumberLength(MAX_CARACTERES_DE_NUMERO)
                            .build())
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private InterpretadorDeCandidatos() {
    }

    static ExtracaoRelato interpretar(byte[] json) {
        if (json == null || json.length == 0) {
            throw invalida(CAMPO_RESPOSTA, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        if (json.length > LimitesCandidatoGemini.MAX_BYTES_DO_JSON_CANDIDATO) {
            throw invalida(CAMPO_RESPOSTA, ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO);
        }
        JsonNode raiz = ler(json);
        if (raiz.isMissingNode() || raiz.isNull()) {
            throw invalida(CAMPO_RESPOSTA, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        exigirObjeto(raiz, CAMPO_RESPOSTA, CAMPOS_DA_RAIZ);

        QueixaPrincipalCandidata queixa = interpretarQueixa(
                obrigatorio(raiz, EsquemaCandidatoGemini.QUEIXA_PRINCIPAL, EsquemaCandidatoGemini.QUEIXA_PRINCIPAL));
        List<AchadoCandidato> achados = interpretarAchados(
                obrigatorio(raiz, EsquemaCandidatoGemini.ACHADOS, EsquemaCandidatoGemini.ACHADOS));
        List<AmbiguidadeCandidata> ambiguidades = interpretarAmbiguidades(
                obrigatorio(raiz, EsquemaCandidatoGemini.AMBIGUIDADES, EsquemaCandidatoGemini.AMBIGUIDADES));
        return new ExtracaoRelato(queixa, achados, ambiguidades);
    }

    private static JsonNode ler(byte[] json) {
        try {
            return MAPEADOR.readTree(json);
        } catch (JacksonException erro) {
            throw invalida(CAMPO_RESPOSTA, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
        }
    }

    private static QueixaPrincipalCandidata interpretarQueixa(JsonNode no) {
        String caminho = EsquemaCandidatoGemini.QUEIXA_PRINCIPAL;
        exigirObjeto(no, caminho, CAMPOS_DA_QUEIXA);
        EstadoQueixaPrincipal estado = enumeracao(
                obrigatorio(no, EsquemaCandidatoGemini.ESTADO, caminho + "." + EsquemaCandidatoGemini.ESTADO),
                caminho + "." + EsquemaCandidatoGemini.ESTADO,
                EstadoQueixaPrincipal.class);
        List<String> citacoes = interpretarCitacoes(
                obrigatorio(no, EsquemaCandidatoGemini.CITACOES, caminho + "." + EsquemaCandidatoGemini.CITACOES),
                caminho + "." + EsquemaCandidatoGemini.CITACOES);
        return new QueixaPrincipalCandidata(estado, citacoes);
    }

    private static List<AchadoCandidato> interpretarAchados(JsonNode no) {
        String caminhoDaLista = EsquemaCandidatoGemini.ACHADOS;
        exigirLista(no, caminhoDaLista, LimitesCandidatoGemini.MAX_ACHADOS);
        List<AchadoCandidato> achados = new ArrayList<>(no.size());
        for (int i = 0; i < no.size(); i++) {
            String caminho = caminhoDaLista + "[" + i + "]";
            JsonNode item = no.get(i);
            exigirObjeto(item, caminho, CAMPOS_DO_ACHADO);
            CodigoAchado codigo = enumeracao(
                    obrigatorio(item, EsquemaCandidatoGemini.CODIGO, caminho + "." + EsquemaCandidatoGemini.CODIGO),
                    caminho + "." + EsquemaCandidatoGemini.CODIGO,
                    CodigoAchado.class);
            EstadoAchado estado = enumeracao(
                    obrigatorio(item, EsquemaCandidatoGemini.ESTADO, caminho + "." + EsquemaCandidatoGemini.ESTADO),
                    caminho + "." + EsquemaCandidatoGemini.ESTADO,
                    EstadoAchado.class);
            if (estado == EstadoAchado.NAO_INFORMADO) {
                throw invalida(caminho + "." + EsquemaCandidatoGemini.ESTADO,
                        ExtracaoRelatoInvalidaException.ESTADO_NAO_PERMITIDO);
            }
            List<String> citacoes = interpretarCitacoes(
                    obrigatorio(item, EsquemaCandidatoGemini.CITACOES, caminho + "." + EsquemaCandidatoGemini.CITACOES),
                    caminho + "." + EsquemaCandidatoGemini.CITACOES);
            achados.add(new AchadoCandidato(codigo, estado, citacoes));
        }
        return achados;
    }

    private static List<AmbiguidadeCandidata> interpretarAmbiguidades(JsonNode no) {
        String caminhoDaLista = EsquemaCandidatoGemini.AMBIGUIDADES;
        exigirLista(no, caminhoDaLista, LimitesCandidatoGemini.MAX_AMBIGUIDADES);
        List<AmbiguidadeCandidata> ambiguidades = new ArrayList<>(no.size());
        for (int i = 0; i < no.size(); i++) {
            String caminho = caminhoDaLista + "[" + i + "]";
            JsonNode item = no.get(i);
            exigirObjeto(item, caminho, CAMPOS_DA_AMBIGUIDADE);
            CodigoAchado codigo = enumeracao(
                    obrigatorio(item, EsquemaCandidatoGemini.CODIGO, caminho + "." + EsquemaCandidatoGemini.CODIGO),
                    caminho + "." + EsquemaCandidatoGemini.CODIGO,
                    CodigoAchado.class);
            List<String> citacoes = interpretarCitacoes(
                    obrigatorio(item, EsquemaCandidatoGemini.CITACOES, caminho + "." + EsquemaCandidatoGemini.CITACOES),
                    caminho + "." + EsquemaCandidatoGemini.CITACOES);
            ambiguidades.add(new AmbiguidadeCandidata(codigo, citacoes));
        }
        return ambiguidades;
    }

    private static List<String> interpretarCitacoes(JsonNode no, String caminho) {
        exigirLista(no, caminho, LimitesCandidatoGemini.MAX_CITACOES);
        List<String> citacoes = new ArrayList<>(no.size());
        for (int i = 0; i < no.size(); i++) {
            String caminhoDaCitacao = caminho + "[" + i + "]";
            JsonNode item = no.get(i);
            if (item.isNull()) {
                throw invalida(caminhoDaCitacao, ExtracaoRelatoInvalidaException.OBRIGATORIO);
            }
            if (!item.isString()) {
                throw invalida(caminhoDaCitacao, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
            }
            String citacao = item.stringValue();
            if (!possuiUnicodeValido(citacao)) {
                throw invalida(caminhoDaCitacao, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
            }
            String aparada = citacao.strip();
            if (aparada.codePointCount(0, aparada.length()) > LimitesCandidatoGemini.MAX_PONTOS_CODIGO_CITACAO) {
                throw invalida(caminhoDaCitacao, ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO);
            }
            citacoes.add(citacao);
        }
        return citacoes;
    }

    private static boolean possuiUnicodeValido(String texto) {
        for (int i = 0; i < texto.length(); i++) {
            char atual = texto.charAt(i);
            if (atual == CARACTERE_NULO) {
                return false;
            }
            if (Character.isHighSurrogate(atual)) {
                boolean parCompleto = i + 1 < texto.length() && Character.isLowSurrogate(texto.charAt(i + 1));
                if (!parCompleto) {
                    return false;
                }
                i++;
            } else if (Character.isLowSurrogate(atual)) {
                return false;
            }
        }
        return true;
    }

    private static JsonNode obrigatorio(JsonNode objeto, String nome, String caminho) {
        JsonNode valor = objeto.get(nome);
        if (valor == null || valor.isNull()) {
            throw invalida(caminho, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        return valor;
    }

    private static void exigirObjeto(JsonNode no, String caminho, Set<String> camposPermitidos) {
        if (no.isNull()) {
            throw invalida(caminho, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        if (!no.isObject()) {
            throw invalida(caminho, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
        }
        for (String nome : no.propertyNames()) {
            if (!camposPermitidos.contains(nome)) {
                throw invalida(caminho, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
            }
        }
    }

    private static void exigirLista(JsonNode no, String caminho, int maximo) {
        if (!no.isArray()) {
            throw invalida(caminho, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
        }
        if (no.size() > maximo) {
            throw invalida(caminho, ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO);
        }
    }

    private static <E extends Enum<E>> E enumeracao(JsonNode no, String caminho, Class<E> tipo) {
        if (!no.isString()) {
            throw invalida(caminho, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
        }
        for (E constante : tipo.getEnumConstants()) {
            if (constante.name().equals(no.stringValue())) {
                return constante;
            }
        }
        throw invalida(caminho, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
    }

    private static ExtracaoRelatoInvalidaException invalida(String campo, String codigo) {
        return new ExtracaoRelatoInvalidaException(campo, codigo);
    }
}
