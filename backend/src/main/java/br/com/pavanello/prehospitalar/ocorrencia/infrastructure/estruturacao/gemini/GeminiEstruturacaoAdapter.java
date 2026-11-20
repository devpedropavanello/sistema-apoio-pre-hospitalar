package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.core.JacksonException;
import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.Candidate;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.Content;
import com.google.genai.types.FinishReason;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GenerateContentResponsePromptFeedback;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.google.genai.types.Part;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.LimitesEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini.FalhaEstruturacaoGemini.Categoria;
import okhttp3.OkHttpClient;

public final class GeminiEstruturacaoAdapter implements ServicoEstruturacaoRelato, AutoCloseable {

    static final int TENTATIVAS = 1;
    static final String CAMPO_CANDIDATO = "resposta.candidato";
    static final String CAMPO_BLOQUEIO = "resposta.bloqueio";
    static final String CAMPO_FINALIZACAO = "resposta.finalizacao";

    private static final String TIPO_JSON = "application/json";
    private static final String PAPEL_USUARIO = "user";
    private static final float TEMPERATURA = 0f;

    private final Client cliente;
    private final String modelo;
    private final GenerateContentConfig configuracao;

    public GeminiEstruturacaoAdapter(GeminiEstruturacaoProperties propriedades) {
        this.modelo = propriedades.model();
        this.configuracao = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(InstrucoesExtracaoGemini.INSTRUCAO_DO_SISTEMA)))
                .temperature(TEMPERATURA)
                .candidateCount(1)
                .maxOutputTokens(propriedades.maxOutputTokens())
                .responseMimeType(TIPO_JSON)
                .responseSchema(EsquemaCandidatoGemini.construir())
                .build();
        this.cliente = criarCliente(propriedades);
    }

    private static Client criarCliente(GeminiEstruturacaoProperties propriedades) {
        long prazoEmMilissegundos = propriedades.timeout().toMillis();
        OkHttpClient http = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(propriedades.timeout())
                .addNetworkInterceptor(new UnicaRequisicaoPorChamada())
                .addInterceptor(new LimitadorDeRespostaHttp(LimitesCandidatoGemini.MAX_BYTES_DA_RESPOSTA_HTTP))
                .build();
        String endpoint = propriedades.endpoint().toString();
        HttpOptions opcoesHttp = HttpOptions.builder()
                .baseUrl(endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint)
                .apiVersion(propriedades.apiVersion())
                .timeout((int) prazoEmMilissegundos)
                .retryOptions(HttpRetryOptions.builder().attempts(TENTATIVAS).build())
                .build();
        return Client.builder()
                .apiKey(propriedades.apiKey())
                .vertexAI(false)
                .httpOptions(opcoesHttp)
                .clientOptions(ClientOptions.builder().customHttpClient(http).build())
                .build();
    }

    @Override
    public ExtracaoRelato extrair(String descricao) {
        validar(descricao);
        Content conteudo = Content.builder()
                .role(PAPEL_USUARIO)
                .parts(List.of(Part.fromText(InstrucoesExtracaoGemini.INTRODUCAO_DO_RELATO), Part.fromText(descricao)))
                .build();
        GenerateContentResponse resposta;
        try {
            resposta = cliente.models.generateContent(modelo, conteudo, configuracao);
        } catch (RuntimeException erro) {
            throw new EstruturacaoRelatoIndisponivelException(traduzir(erro));
        }
        return InterpretadorDeCandidatos.interpretar(extrairJson(resposta));
    }

    @Override
    public void close() {
        cliente.close();
    }

    private static void validar(String descricao) {
        if (descricao == null
                || descricao.isBlank()
                || descricao.codePointCount(0, descricao.length()) > LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO) {
            throw new IllegalArgumentException("Descrição fora dos limites aceitos pelo adaptador");
        }
    }

    private static byte[] extrairJson(GenerateContentResponse resposta) {
        boolean bloqueada = resposta.promptFeedback()
                .flatMap(GenerateContentResponsePromptFeedback::blockReason)
                .isPresent();
        if (bloqueada) {
            throw invalida(CAMPO_BLOQUEIO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        List<Candidate> candidatos = resposta.candidates().orElse(List.of());
        if (candidatos.isEmpty()) {
            throw invalida(CAMPO_CANDIDATO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        if (candidatos.size() > 1) {
            throw invalida(CAMPO_CANDIDATO, ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO);
        }
        Candidate candidato = candidatos.get(0);
        validarFinalizacao(candidato.finishReason());
        String texto = textoDoCandidato(candidato);
        if (texto == null || texto.isBlank()) {
            throw invalida(CAMPO_CANDIDATO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        return codificarUtf8Estrito(texto);
    }

    private static byte[] codificarUtf8Estrito(String texto) {
        try {
            ByteBuffer codificado = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(texto));
            byte[] bytes = new byte[codificado.remaining()];
            codificado.get(bytes);
            return bytes;
        } catch (CharacterCodingException erro) {
            throw invalida(CAMPO_CANDIDATO, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
        }
    }

    private static void validarFinalizacao(Optional<FinishReason> finalizacao) {
        FinishReason.Known motivo = finalizacao.map(FinishReason::knownEnum).orElse(FinishReason.Known.FINISH_REASON_UNSPECIFIED);
        switch (motivo) {
            case STOP -> {
            }
            case MAX_TOKENS, FINISH_REASON_UNSPECIFIED ->
                throw invalida(CAMPO_FINALIZACAO, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
            default -> throw invalida(CAMPO_BLOQUEIO, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
    }

    private static String textoDoCandidato(Candidate candidato) {
        List<Part> partes = candidato.content().flatMap(Content::parts).orElse(List.of());
        StringBuilder texto = new StringBuilder();
        for (Part parte : partes) {
            boolean raciocinio = parte.thought().orElse(false);
            if (!raciocinio) {
                parte.text().ifPresent(texto::append);
            }
        }
        return texto.isEmpty() ? null : texto.toString();
    }

    private static FalhaEstruturacaoGemini traduzir(RuntimeException erro) {
        if (Thread.currentThread().isInterrupted()) {
            return new FalhaEstruturacaoGemini(Categoria.INTERROMPIDA);
        }
        if (erro instanceof ApiException api) {
            return new FalhaEstruturacaoGemini(categoriaDoStatus(api.code()), api.code(), null);
        }
        for (Throwable atual = erro; atual != null; atual = atual.getCause()) {
            if (atual instanceof LimitadorDeRespostaHttp.LimiteExcedidoException) {
                return new FalhaEstruturacaoGemini(Categoria.RESPOSTA_EXCESSIVA);
            }
            if (atual instanceof LimitadorDeRespostaHttp.CorpoNaoUtf8Exception) {
                return new FalhaEstruturacaoGemini(Categoria.RESPOSTA_INVALIDA);
            }
            if (atual instanceof UnicaRequisicaoPorChamada.SegundaRequisicaoBloqueadaException bloqueada) {
                return bloqueada.possuiStatus()
                        ? new FalhaEstruturacaoGemini(
                                categoriaDoStatus(bloqueada.statusDaPrimeiraResposta()),
                                bloqueada.statusDaPrimeiraResposta(),
                                null)
                        : new FalhaEstruturacaoGemini(Categoria.CONEXAO);
            }
            if (atual instanceof InterruptedIOException) {
                return new FalhaEstruturacaoGemini(Categoria.TEMPO_ESGOTADO);
            }
            if (atual instanceof JacksonException) {
                return new FalhaEstruturacaoGemini(Categoria.RESPOSTA_INVALIDA);
            }
        }
        if (erro instanceof GenAiIOException && erro.getCause() instanceof IOException) {
            return new FalhaEstruturacaoGemini(Categoria.CONEXAO);
        }
        return new FalhaEstruturacaoGemini(Categoria.ERRO_INESPERADO, null, erro.getClass().getSimpleName());
    }

    private static Categoria categoriaDoStatus(int status) {
        if (status >= 300 && status < 400) {
            return Categoria.REDIRECIONAMENTO_NAO_AUTORIZADO;
        }
        if (status == 401 || status == 403) {
            return Categoria.CREDENCIAL_REJEITADA;
        }
        if (status == 429) {
            return Categoria.LIMITE_EXCEDIDO;
        }
        if (status >= 400 && status < 500) {
            return Categoria.REQUISICAO_REJEITADA;
        }
        if (status >= 500 && status < 600) {
            return Categoria.FORNECEDOR_INDISPONIVEL;
        }
        return Categoria.RESPOSTA_INVALIDA;
    }

    private static ExtracaoRelatoInvalidaException invalida(String campo, String codigo) {
        return new ExtracaoRelatoInvalidaException(campo, codigo);
    }
}
