package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.serialization;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OrigemRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RelatoEstruturadoResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.EstadoInformacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.InformacaoRelatada;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemInformacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.RelatoEstruturado;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public final class RelatoEstruturadoJsonMapper {

    public static final int VERSAO_CONTRATO = 1;
    public static final int LIMITE_BYTES = 64 * 1024;

    public static final String CAMPO_DOCUMENTO = "documento";
    public static final String CAMPO_VERSAO_CONTRATO = "versaoContrato";

    public static final String ESTRUTURA_INVALIDA = "ESTRUTURA_INVALIDA";
    public static final String TIPO_INVALIDO = "TIPO_INVALIDO";
    public static final String VERSAO_NAO_SUPORTADA = "VERSAO_NAO_SUPORTADA";

    private static final Set<String> CAMPOS_DO_DOCUMENTO = Set.of(
            CAMPO_VERSAO_CONTRATO,
            RelatoEstruturadoResult.CAMPO_OCORRENCIA_ID,
            RelatoEstruturadoResult.CAMPO_ORIGEM_RELATO,
            RelatoEstruturadoResult.CAMPO_PROCESSADO_EM,
            RelatoEstruturadoResult.CAMPO_INFORMACOES);
    private static final Set<String> CAMPOS_DAS_INFORMACOES = Set.of(RelatoEstruturado.CAMPO_QUEIXA_PRINCIPAL);
    private static final Set<String> CAMPOS_DA_INFORMACAO = Set.of(
            InformacaoRelatada.CAMPO_ESTADO,
            InformacaoRelatada.CAMPO_VALOR,
            InformacaoRelatada.CAMPO_ORIGEM);

    private static final String CAMINHO_QUEIXA_PRINCIPAL =
            RelatoEstruturadoResult.CAMPO_INFORMACOES + "." + RelatoEstruturado.CAMPO_QUEIXA_PRINCIPAL;

    private static final Pattern UUID_CANONICO = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private final JsonMapper jsonMapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    private final int limiteBytes;

    public RelatoEstruturadoJsonMapper() {
        this(LIMITE_BYTES);
    }

    RelatoEstruturadoJsonMapper(int limiteBytes) {
        this.limiteBytes = limiteBytes;
    }

    public String serializar(RelatoEstruturadoResult resultado) {
        Objects.requireNonNull(resultado, "Resultado do relato estruturado não pode ser nulo");

        ObjectNode raiz = jsonMapper.createObjectNode();
        raiz.put(CAMPO_VERSAO_CONTRATO, VERSAO_CONTRATO);
        raiz.put(RelatoEstruturadoResult.CAMPO_OCORRENCIA_ID, resultado.ocorrenciaId().value().toString());
        raiz.put(RelatoEstruturadoResult.CAMPO_ORIGEM_RELATO, resultado.origemRelato().name());
        raiz.put(RelatoEstruturadoResult.CAMPO_PROCESSADO_EM, resultado.processadoEm().toString());
        raiz.putObject(RelatoEstruturadoResult.CAMPO_INFORMACOES)
                .set(RelatoEstruturado.CAMPO_QUEIXA_PRINCIPAL,
                        escrever(resultado.informacoes().queixaPrincipal()));

        String documento = jsonMapper.writeValueAsString(raiz);
        exigirTamanhoMaximo(documento);
        return documento;
    }

    public RelatoEstruturadoResult desserializar(String documento) {
        if (documento == null) {
            throw invalido(CAMPO_DOCUMENTO, ESTRUTURA_INVALIDA);
        }
        exigirTamanhoMaximo(documento);

        JsonNode raiz = lerArvore(documento);
        if (!raiz.isObject()) {
            throw invalido(CAMPO_DOCUMENTO, ESTRUTURA_INVALIDA);
        }

        exigirVersaoSuportada(raiz.get(CAMPO_VERSAO_CONTRATO));
        exigirSomentePropriedades(raiz, CAMPOS_DO_DOCUMENTO, CAMPO_DOCUMENTO);

        OcorrenciaId ocorrenciaId = lerOcorrenciaId(raiz.get(RelatoEstruturadoResult.CAMPO_OCORRENCIA_ID));
        OrigemRelato origemRelato = lerEnumerado(
                OrigemRelato.class,
                RelatoEstruturadoResult.CAMPO_ORIGEM_RELATO,
                raiz.get(RelatoEstruturadoResult.CAMPO_ORIGEM_RELATO),
                true);
        Instant processadoEm = lerInstante(raiz.get(RelatoEstruturadoResult.CAMPO_PROCESSADO_EM));
        RelatoEstruturado informacoes = lerInformacoes(raiz.get(RelatoEstruturadoResult.CAMPO_INFORMACOES));

        return new RelatoEstruturadoResult(ocorrenciaId, origemRelato, processadoEm, informacoes);
    }

    private JsonNode lerArvore(String documento) {
        try {
            JsonNode raiz = jsonMapper.readTree(documento);
            return raiz == null ? jsonMapper.missingNode() : raiz;
        } catch (JacksonException e) {
            throw invalido(CAMPO_DOCUMENTO, ESTRUTURA_INVALIDA);
        }
    }

    private void exigirTamanhoMaximo(String documento) {
        if (documento.length() > limiteBytes
                || documento.getBytes(StandardCharsets.UTF_8).length > limiteBytes) {
            throw invalido(CAMPO_DOCUMENTO, InformacaoRelatada.TAMANHO_EXCEDIDO);
        }
    }

    private static void exigirVersaoSuportada(JsonNode versao) {
        exigirPresente(CAMPO_VERSAO_CONTRATO, versao);
        if (!versao.isIntegralNumber()) {
            throw invalido(CAMPO_VERSAO_CONTRATO, TIPO_INVALIDO);
        }
        if (!versao.isInt() || versao.intValue() != VERSAO_CONTRATO) {
            throw invalido(CAMPO_VERSAO_CONTRATO, VERSAO_NAO_SUPORTADA);
        }
    }

    private static OcorrenciaId lerOcorrenciaId(JsonNode no) {
        String texto = lerTexto(RelatoEstruturadoResult.CAMPO_OCORRENCIA_ID, no, true);
        if (!UUID_CANONICO.matcher(texto).matches()) {
            throw invalido(RelatoEstruturadoResult.CAMPO_OCORRENCIA_ID, InformacaoRelatada.FORMATO_INVALIDO);
        }
        return new OcorrenciaId(UUID.fromString(texto));
    }

    private static Instant lerInstante(JsonNode no) {
        String texto = lerTexto(RelatoEstruturadoResult.CAMPO_PROCESSADO_EM, no, true);
        if (!texto.endsWith("Z")) {
            throw invalido(RelatoEstruturadoResult.CAMPO_PROCESSADO_EM, InformacaoRelatada.FORMATO_INVALIDO);
        }
        try {
            return Instant.parse(texto);
        } catch (DateTimeParseException e) {
            throw invalido(RelatoEstruturadoResult.CAMPO_PROCESSADO_EM, InformacaoRelatada.FORMATO_INVALIDO);
        }
    }

    private static RelatoEstruturado lerInformacoes(JsonNode no) {
        exigirPresente(RelatoEstruturadoResult.CAMPO_INFORMACOES, no);
        exigirObjeto(RelatoEstruturadoResult.CAMPO_INFORMACOES, no);
        exigirSomentePropriedades(no, CAMPOS_DAS_INFORMACOES, RelatoEstruturadoResult.CAMPO_INFORMACOES);

        JsonNode queixa = no.get(RelatoEstruturado.CAMPO_QUEIXA_PRINCIPAL);
        if (queixa == null || queixa.isNull()) {
            return RelatoEstruturado.create(InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null));
        }
        return RelatoEstruturado.create(lerInformacao(CAMINHO_QUEIXA_PRINCIPAL, queixa));
    }

    private static InformacaoRelatada lerInformacao(String caminho, JsonNode no) {
        exigirObjeto(caminho, no);
        exigirSomentePropriedades(no, CAMPOS_DA_INFORMACAO, caminho);

        EstadoInformacao estado = lerEnumerado(
                EstadoInformacao.class,
                caminho + "." + InformacaoRelatada.CAMPO_ESTADO,
                no.get(InformacaoRelatada.CAMPO_ESTADO),
                true);
        String valor = lerTexto(caminho + "." + InformacaoRelatada.CAMPO_VALOR,
                no.get(InformacaoRelatada.CAMPO_VALOR), false);
        OrigemInformacao origem = lerEnumerado(
                OrigemInformacao.class,
                caminho + "." + InformacaoRelatada.CAMPO_ORIGEM,
                no.get(InformacaoRelatada.CAMPO_ORIGEM),
                false);

        try {
            return InformacaoRelatada.create(estado, valor, origem);
        } catch (OcorrenciaInvalidaException e) {
            throw invalido(caminho + "." + e.getCampo(), e.getCodigo());
        }
    }

    private JsonNode escrever(InformacaoRelatada informacao) {
        ObjectNode no = jsonMapper.createObjectNode();
        no.put(InformacaoRelatada.CAMPO_ESTADO, informacao.estado().name());
        informacao.valor().ifPresent(valor -> no.put(InformacaoRelatada.CAMPO_VALOR, valor));
        informacao.origem().ifPresent(origem -> no.put(InformacaoRelatada.CAMPO_ORIGEM, origem.name()));
        return no;
    }

    private static <E extends Enum<E>> E lerEnumerado(Class<E> tipo, String caminho, JsonNode no, boolean obrigatorio) {
        String texto = lerTexto(caminho, no, obrigatorio);
        if (texto == null) {
            return null;
        }
        try {
            return Enum.valueOf(tipo, texto);
        } catch (IllegalArgumentException e) {
            throw invalido(caminho, InformacaoRelatada.FORMATO_INVALIDO);
        }
    }

    private static String lerTexto(String caminho, JsonNode no, boolean obrigatorio) {
        if (no == null || no.isNull()) {
            if (obrigatorio) {
                throw invalido(caminho, RelatoEstruturadoResult.OBRIGATORIO);
            }
            return null;
        }
        if (!no.isString()) {
            throw invalido(caminho, TIPO_INVALIDO);
        }
        return no.stringValue();
    }

    private static void exigirPresente(String caminho, JsonNode no) {
        if (no == null || no.isNull()) {
            throw invalido(caminho, RelatoEstruturadoResult.OBRIGATORIO);
        }
    }

    private static void exigirObjeto(String caminho, JsonNode no) {
        if (!no.isObject()) {
            throw invalido(caminho, TIPO_INVALIDO);
        }
    }

    private static void exigirSomentePropriedades(JsonNode objeto, Set<String> permitidas, String caminho) {
        for (String nome : objeto.propertyNames()) {
            if (!permitidas.contains(nome)) {
                throw invalido(caminho, ESTRUTURA_INVALIDA);
            }
        }
    }

    private static OcorrenciaInvalidaException invalido(String campo, String codigo) {
        return new OcorrenciaInvalidaException(campo, codigo);
    }
}
