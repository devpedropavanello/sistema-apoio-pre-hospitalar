package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.util.Locale;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoInutilizavelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;

public class TranscreverAudioService implements TranscreverAudioUseCase {

    private static final char SEPARADOR_DE_PARAMETROS_MIME = ';';

    private final ServicoTranscricao servicoTranscricao;

    public TranscreverAudioService(ServicoTranscricao servicoTranscricao) {
        this.servicoTranscricao = Objects.requireNonNull(
                servicoTranscricao,
                "Serviço de transcrição não pode ser nulo");
    }

    @Override
    public TranscricaoResult transcrever(TranscreverAudioCommand command) {
        Objects.requireNonNull(command, "Comando de transcrição de áudio não pode ser nulo");

        byte[] conteudo = validarConteudo(command.conteudo());
        String formatoMidia = validarFormato(command.formatoMidia());

        String texto = servicoTranscricao.transcrever(conteudo, formatoMidia);

        if (!possuiConteudoUtilizavel(texto)) {
            throw new TranscricaoInutilizavelException();
        }
        return new TranscricaoResult(texto);
    }

    private static byte[] validarConteudo(byte[] conteudo) {
        if (conteudo == null) {
            throw new AudioInvalidoException(AudioInvalidoException.CAMPO_CONTEUDO, AudioInvalidoException.AUSENTE);
        }
        if (conteudo.length == 0) {
            throw new AudioInvalidoException(AudioInvalidoException.CAMPO_CONTEUDO, AudioInvalidoException.VAZIO);
        }
        return conteudo;
    }

    private static String validarFormato(String formatoDeclarado) {
        String formato = normalizarFormato(formatoDeclarado);
        if (!TranscreverAudioCommand.FORMATOS_ACEITOS.contains(formato)) {
            throw new AudioInvalidoException(
                    AudioInvalidoException.CAMPO_FORMATO_MIDIA,
                    AudioInvalidoException.FORMATO_NAO_ACEITO);
        }
        return formato;
    }

    private static String normalizarFormato(String formatoDeclarado) {
        if (formatoDeclarado == null) {
            return "";
        }
        int fimDoTipo = formatoDeclarado.indexOf(SEPARADOR_DE_PARAMETROS_MIME);
        String tipo = fimDoTipo < 0 ? formatoDeclarado : formatoDeclarado.substring(0, fimDoTipo);
        return tipo.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean possuiConteudoUtilizavel(String texto) {
        return texto != null && texto.codePoints().anyMatch(Character::isLetterOrDigit);
    }
}
