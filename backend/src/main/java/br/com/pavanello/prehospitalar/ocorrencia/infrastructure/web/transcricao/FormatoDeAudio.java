package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;

final class FormatoDeAudio {

    private static final String PARAMETRO_CODECS = "codecs";
    private static final Pattern CODECS_VALIDOS = Pattern.compile("[A-Za-z0-9.,+_ -]{1,64}");

    private static final byte[] ASSINATURA_EBML = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};
    private static final byte[] ASSINATURA_OGG = {'O', 'g', 'g', 'S'};
    private static final byte[] ASSINATURA_FTYP = {'f', 't', 'y', 'p'};
    private static final int DESLOCAMENTO_FTYP = 4;

    private FormatoDeAudio() {
    }

    static String normalizar(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw formatoNaoAceito();
        }
        MediaType tipo;
        try {
            tipo = MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException erro) {
            throw formatoNaoAceito();
        }
        String base = tipo.getType().toLowerCase(Locale.ROOT) + "/" + tipo.getSubtype().toLowerCase(Locale.ROOT);
        if (!TranscreverAudioCommand.FORMATOS_ACEITOS.contains(base)) {
            throw formatoNaoAceito();
        }
        tipo.getParameters().forEach((nome, valor) -> {
            if (!PARAMETRO_CODECS.equalsIgnoreCase(nome) || !CODECS_VALIDOS.matcher(semAspas(valor)).matches()) {
                throw formatoNaoAceito();
            }
        });
        return base;
    }

    static void exigirAssinatura(String formato, byte[] conteudo) {
        boolean compativel = switch (formato) {
            case "audio/webm" -> comecaCom(conteudo, 0, ASSINATURA_EBML);
            case "audio/ogg" -> comecaCom(conteudo, 0, ASSINATURA_OGG);
            case "audio/mp4" -> comecaCom(conteudo, DESLOCAMENTO_FTYP, ASSINATURA_FTYP);
            default -> false;
        };
        if (!compativel) {
            throw AudioRejeitadoException.conteudoIncompativel();
        }
    }

    private static boolean comecaCom(byte[] conteudo, int deslocamento, byte[] assinatura) {
        if (conteudo.length < deslocamento + assinatura.length) {
            return false;
        }
        for (int i = 0; i < assinatura.length; i++) {
            if (conteudo[deslocamento + i] != assinatura[i]) {
                return false;
            }
        }
        return true;
    }

    private static String semAspas(String valor) {
        boolean entreAspas = valor.length() >= 2 && valor.startsWith("\"") && valor.endsWith("\"");
        return entreAspas ? valor.substring(1, valor.length() - 1) : valor;
    }

    private static AudioInvalidoException formatoNaoAceito() {
        return new AudioInvalidoException(
                AudioInvalidoException.CAMPO_FORMATO_MIDIA, AudioInvalidoException.FORMATO_NAO_ACEITO);
    }
}
