package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

public final class Ocorrencia {

    public static final int TAMANHO_MAXIMO_DESCRICAO = 4000;

    public static final String CAMPO_ID = "id";
    public static final String CAMPO_DESCRICAO = "descricao";
    public static final String CAMPO_TELEFONE = "telefoneContato";
    public static final String CAMPO_LOCALIZACAO = "localizacao";
    public static final String CAMPO_REGISTRADA_EM = "registradaEm";
    public static final String CAMPO_AVALIACAO = "avaliacao";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";
    public static final String ANTERIOR_AO_REGISTRO = "ANTERIOR_AO_REGISTRO";

    private static final Pattern TELEFONE = Pattern.compile("^\\+[1-9][0-9]{1,14}$");

    private final OcorrenciaId id;
    private final String descricao;
    private final String telefoneContato;
    private final Localizacao localizacao;
    private final StatusOcorrencia status;
    private final Instant registradaEm;
    private final AvaliacaoOcorrencia avaliacao;

    private Ocorrencia(OcorrenciaId id, String descricao, String telefoneContato,
            Localizacao localizacao, Instant registradaEm, AvaliacaoOcorrencia avaliacao) {
        this.id = obrigatorio(CAMPO_ID, id);
        this.descricao = normalizarDescricao(descricao);
        this.telefoneContato = normalizarTelefone(telefoneContato);
        this.localizacao = obrigatorio(CAMPO_LOCALIZACAO, localizacao);
        this.registradaEm = obrigatorio(CAMPO_REGISTRADA_EM, registradaEm);
        if (avaliacao != null && avaliacao.avaliadaEm().isBefore(this.registradaEm)) {
            throw new OcorrenciaInvalidaException(AvaliacaoOcorrencia.CAMPO_AVALIADA_EM, ANTERIOR_AO_REGISTRO);
        }
        this.avaliacao = avaliacao;
        this.status = avaliacao == null ? StatusOcorrencia.RECEBIDA : StatusOcorrencia.AVALIADA;
    }

    public static Ocorrencia create(OcorrenciaId id, String descricao, String telefoneContato,
            Localizacao localizacao, Instant registradaEm) {
        return new Ocorrencia(id, descricao, telefoneContato, localizacao, registradaEm, null);
    }

    public Ocorrencia avaliar(AvaliacaoOcorrencia avaliacao) {
        obrigatorio(CAMPO_AVALIACAO, avaliacao);
        if (status != StatusOcorrencia.RECEBIDA) {
            throw new OcorrenciaJaAvaliadaException(id);
        }
        return new Ocorrencia(id, descricao, telefoneContato, localizacao, registradaEm, avaliacao);
    }

    public OcorrenciaId id() {
        return id;
    }

    public String descricao() {
        return descricao;
    }

    public String telefoneContato() {
        return telefoneContato;
    }

    public Localizacao localizacao() {
        return localizacao;
    }

    public StatusOcorrencia status() {
        return status;
    }

    public Instant registradaEm() {
        return registradaEm;
    }

    public Optional<AvaliacaoOcorrencia> avaliacao() {
        return Optional.ofNullable(avaliacao);
    }

    private static <T> T obrigatorio(String campo, T valor) {
        if (valor == null) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
        return valor;
    }

    private static String textoObrigatorio(String campo, String valor) {
        String normalizado = obrigatorio(campo, valor).strip();
        if (normalizado.isEmpty()) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
        return normalizado;
    }

    private static String normalizarDescricao(String valor) {
        String descricao = textoObrigatorio(CAMPO_DESCRICAO, valor);
        if (descricao.codePointCount(0, descricao.length()) > TAMANHO_MAXIMO_DESCRICAO) {
            throw new OcorrenciaInvalidaException(CAMPO_DESCRICAO, TAMANHO_EXCEDIDO);
        }
        if (descricao.indexOf('\0') >= 0) {
            throw new OcorrenciaInvalidaException(CAMPO_DESCRICAO, FORMATO_INVALIDO);
        }
        return descricao;
    }

    private static String normalizarTelefone(String valor) {
        String telefone = textoObrigatorio(CAMPO_TELEFONE, valor);
        if (!TELEFONE.matcher(telefone).matches()) {
            throw new OcorrenciaInvalidaException(CAMPO_TELEFONE, FORMATO_INVALIDO);
        }
        return telefone;
    }
}
