package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FormatoDeAudioTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            audio/webm|audio/webm
            audio/webm;codecs=opus|audio/webm
            audio/webm; codecs=opus|audio/webm
            AUDIO/WEBM;CODECS=OPUS|audio/webm
            audio/webm;codecs="opus"|audio/webm
            audio/mp4|audio/mp4
            audio/mp4;codecs=mp4a.40.2|audio/mp4
            audio/mp4; codecs="mp4a.40.2"|audio/mp4
            audio/ogg|audio/ogg
            audio/ogg;codecs=opus|audio/ogg
            """)
    void normalizaOsFormatosAceitosEIgnoraOsParametrosPrevistos(String contentType, String esperado) {
        assertEquals(esperado, FormatoDeAudio.normalizar(contentType));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ",
            "audio/wav",
            "audio/mpeg",
            "audio/x-wav",
            "audio/*",
            "*/*",
            "application/octet-stream",
            "application/json",
            "text/plain",
            "multipart/form-data; boundary=abc",
            "video/webm",
            "audio/webm;charset=utf-8",
            "audio/webm;codecs=opus;foo=bar",
            "audio/webm;codecs=",
            "audio/webm;codecs=op us<script>",
            "audio/webm,audio/mp4",
            "audio",
            "audio/webm/extra"
    })
    void rejeitaFormatosEParametrosNaoPrevistos(String contentType) {
        AudioInvalidoException falha =
                assertThrows(AudioInvalidoException.class, () -> FormatoDeAudio.normalizar(contentType));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_FORMATO_MIDIA, falha.getCampo()),
                () -> assertEquals(AudioInvalidoException.FORMATO_NAO_ACEITO, falha.getCodigo()));
    }

    @Test
    void rejeitaCodecsComMaisDeSessentaEQuatroCaracteres() {
        String longo = "audio/webm;codecs=" + "a".repeat(65);

        assertThrows(AudioInvalidoException.class, () -> FormatoDeAudio.normalizar(longo));
        assertDoesNotThrow(() -> FormatoDeAudio.normalizar("audio/webm;codecs=" + "a".repeat(64)));
    }

    @Test
    void aceitaAAssinaturaDeCadaContainerCompativelComOFormatoDeclarado() {
        assertDoesNotThrow(() -> FormatoDeAudio.exigirAssinatura("audio/webm", AudiosSinteticos.webm(64)));
        assertDoesNotThrow(() -> FormatoDeAudio.exigirAssinatura("audio/ogg", AudiosSinteticos.ogg(64)));
        assertDoesNotThrow(() -> FormatoDeAudio.exigirAssinatura("audio/mp4", AudiosSinteticos.mp4(64)));
    }

    @ParameterizedTest
    @CsvSource({
            "audio/webm,OGG",
            "audio/webm,MP4",
            "audio/webm,ALEATORIO",
            "audio/ogg,WEBM",
            "audio/ogg,MP4",
            "audio/ogg,ALEATORIO",
            "audio/mp4,WEBM",
            "audio/mp4,OGG",
            "audio/mp4,ALEATORIO"
    })
    void rejeitaConteudoQueNaoCorrespondeAoFormatoDeclarado(String formato, String conteudoReal) {
        byte[] conteudo = switch (conteudoReal) {
            case "WEBM" -> AudiosSinteticos.webm(64);
            case "OGG" -> AudiosSinteticos.ogg(64);
            case "MP4" -> AudiosSinteticos.mp4(64);
            default -> AudiosSinteticos.aleatorio(64);
        };

        AudioRejeitadoException falha =
                assertThrows(AudioRejeitadoException.class, () -> FormatoDeAudio.exigirAssinatura(formato, conteudo));

        assertAll(
                () -> assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, falha.status()),
                () -> assertEquals("conteudo", falha.campo()),
                () -> assertEquals(AudioRejeitadoException.CODIGO_CONTEUDO_INCOMPATIVEL, falha.codigo()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"audio/webm", "audio/ogg", "audio/mp4"})
    void rejeitaConteudoCurtoDemaisParaConterAAssinatura(String formato) {
        assertThrows(AudioRejeitadoException.class, () -> FormatoDeAudio.exigirAssinatura(formato, new byte[] {0x1A}));
        assertThrows(AudioRejeitadoException.class, () -> FormatoDeAudio.exigirAssinatura(formato, new byte[0]));
    }
}
