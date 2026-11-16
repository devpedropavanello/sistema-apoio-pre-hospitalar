package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.util.Arrays;
import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoInutilizavelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TranscreverAudioServiceTest {

    private static final String WEBM = "audio/webm";
    private static final String TEXTO = "  Homem caiu da moto,\nestá consciente.  ";

    @Mock
    private ServicoTranscricao servicoTranscricao;

    private TranscreverAudioService service;

    @BeforeEach
    void setUp() {
        service = new TranscreverAudioService(servicoTranscricao);
    }

    private static byte[] audio(int tamanho) {
        byte[] conteudo = new byte[tamanho];
        for (int i = 0; i < tamanho; i++) {
            conteudo[i] = (byte) (i % 251 + 1);
        }
        return conteudo;
    }

    private static TranscreverAudioCommand comando(byte[] conteudo, String formato) {
        return new TranscreverAudioCommand(conteudo, formato);
    }

    private AudioInvalidoException rejeicaoDe(TranscreverAudioCommand command) {
        AudioInvalidoException erro = assertThrows(
                AudioInvalidoException.class,
                () -> service.transcrever(command));
        verifyNoInteractions(servicoTranscricao);
        return erro;
    }

    @Test
    void implementaAPortaDeEntradaDoCasoDeUso() {
        assertInstanceOf(TranscreverAudioUseCase.class, service);
    }

    @Test
    void devolveOTextoDaPortaSemAlterarEspacosQuebrasDeLinhaOuAcentos() {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(TEXTO);

        TranscricaoResult result = service.transcrever(comando(audio(10), WEBM));

        assertEquals(TEXTO, result.texto());
    }

    @Test
    void entregaAPortaOConteudoIntegralEOFormatoDeclaradoUmaUnicaVez() {
        byte[] conteudo = audio(1024);
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(TEXTO);
        ArgumentCaptor<byte[]> conteudoRecebido = ArgumentCaptor.forClass(byte[].class);

        service.transcrever(comando(conteudo, WEBM));

        verify(servicoTranscricao, times(1)).transcrever(conteudoRecebido.capture(), any());
        assertArrayEquals(conteudo, conteudoRecebido.getValue());
        verifyNoMoreInteractions(servicoTranscricao);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "audio/webm", "audio/mp4", "audio/ogg",
            "audio/webm;codecs=opus", "audio/ogg; codecs=opus", "audio/mp4;codecs=mp4a.40.2",
            "AUDIO/WEBM", "  audio/mp4  "})
    void aceitaOsFormatosAprovadosEEntregaAPortaOFormatoNormalizado(String declarado) {
        String esperado = declarado.split(";")[0].trim().toLowerCase(Locale.ROOT);
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(TEXTO);

        service.transcrever(comando(audio(10), declarado));

        verify(servicoTranscricao).transcrever(any(), eq(esperado));
    }

    @Test
    void aceitaAudioComExatamenteOTamanhoMaximo() {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(TEXTO);

        TranscricaoResult result = service.transcrever(
                comando(audio(TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES), WEBM));

        assertEquals(TEXTO, result.texto());
        verify(servicoTranscricao).transcrever(any(), any());
    }

    @Test
    void aceitaAudioComUmUnicoByte() {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(TEXTO);

        service.transcrever(comando(new byte[] {1}, WEBM));

        verify(servicoTranscricao).transcrever(any(), any());
    }

    @Test
    void rejeitaAudioUmByteAcimaDoLimiteNaConstrucaoDoComandoSemChamarAPorta() {
        AudioInvalidoException erro = assertThrows(
                AudioInvalidoException.class,
                () -> comando(audio(TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES + 1), WEBM));

        verifyNoInteractions(servicoTranscricao);
        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, erro.getCampo()),
                () -> assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, erro.getCodigo()));
    }

    @Test
    void rejeitaAudioAusenteSemChamarAPorta() {
        AudioInvalidoException erro = rejeicaoDe(comando(null, WEBM));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, erro.getCampo()),
                () -> assertEquals(AudioInvalidoException.AUSENTE, erro.getCodigo()));
    }

    @Test
    void rejeitaAudioVazioSemChamarAPorta() {
        AudioInvalidoException erro = rejeicaoDe(comando(new byte[0], WEBM));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, erro.getCampo()),
                () -> assertEquals(AudioInvalidoException.VAZIO, erro.getCodigo()));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ", "audio/wav", "audio/mpeg", "audio/flac", "video/webm", "video/mp4",
            "text/plain", "application/octet-stream", "webm", "audio/", "audio/webm2",
            ";codecs=opus", "audio/webm/extra"})
    void rejeitaFormatoAusenteOuNaoAceitoSemChamarAPorta(String declarado) {
        AudioInvalidoException erro = rejeicaoDe(comando(audio(10), declarado));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_FORMATO_MIDIA, erro.getCampo()),
                () -> assertEquals(AudioInvalidoException.FORMATO_NAO_ACEITO, erro.getCodigo()));
    }

    @Test
    void naoReproduzOFormatoDeclaradoNaMensagemDeErro() {
        AudioInvalidoException erro = rejeicaoDe(comando(audio(10), "audio/segredo-do-usuario"));

        assertFalse(erro.getMessage().contains("segredo-do-usuario"));
    }

    @Test
    void rejeitaComandoNuloComoErroDeProgramacaoSemChamarAPorta() {
        assertThrows(NullPointerException.class, () -> service.transcrever(null));

        verifyNoInteractions(servicoTranscricao);
    }

    @Test
    void exigePortaDeTranscricao() {
        assertThrows(NullPointerException.class, () -> new TranscreverAudioService(null));
    }

    @Test
    void rejeitaResultadoNuloDaPorta() {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(null);

        assertThrows(TranscricaoInutilizavelException.class,
                () -> service.transcrever(comando(audio(10), WEBM)));

        verify(servicoTranscricao, times(1)).transcrever(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t  \r\n", "...", " - ", "?!", " "})
    void rejeitaTextoVazioEmBrancoOuSemNenhumaLetraOuDigito(String retornado) {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(retornado);

        assertThrows(TranscricaoInutilizavelException.class,
                () -> service.transcrever(comando(audio(10), WEBM)));

        verify(servicoTranscricao, times(1)).transcrever(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "7", "Dor no peito.", "  ok  ", "Não"})
    void aceitaTextoComPeloMenosUmaLetraOuDigito(String retornado) {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(retornado);

        assertEquals(retornado, service.transcrever(comando(audio(10), WEBM)).texto());
    }

    @Test
    void naoReproduzOTextoRetornadoNaMensagemDaExcecaoDeTranscricaoInutilizavel() {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn("???");

        TranscricaoInutilizavelException erro = assertThrows(TranscricaoInutilizavelException.class,
                () -> service.transcrever(comando(audio(10), WEBM)));

        assertFalse(erro.getMessage().contains("???"));
    }

    @Test
    void propagaAFalhaConhecidaDaPortaSemTraduzirSemEncapsularENemRepetir() {
        TranscricaoIndisponivelException falha = new TranscricaoIndisponivelException(
                new IllegalStateException("detalhe interno do fornecedor"));
        when(servicoTranscricao.transcrever(any(), any())).thenThrow(falha);

        TranscricaoIndisponivelException erro = assertThrows(TranscricaoIndisponivelException.class,
                () -> service.transcrever(comando(audio(10), WEBM)));

        assertSame(falha, erro);
        verify(servicoTranscricao, times(1)).transcrever(any(), any());
        verifyNoMoreInteractions(servicoTranscricao);
    }

    @Test
    void naoExpoeDetalhesDoFornecedorNaMensagemDaIndisponibilidade() {
        TranscricaoIndisponivelException falha = new TranscricaoIndisponivelException(
                new IllegalStateException("chave-secreta-do-fornecedor"));

        assertFalse(falha.getMessage().contains("chave-secreta-do-fornecedor"));
    }

    @Test
    void propagaErroInesperadoDaPortaSemMascaraloComoFalhaDeNegocioENemRepetir() {
        IllegalStateException inesperado = new IllegalStateException("contrato violado");
        when(servicoTranscricao.transcrever(any(), any())).thenThrow(inesperado);

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> service.transcrever(comando(audio(10), WEBM)));

        assertSame(inesperado, erro);
        verify(servicoTranscricao, times(1)).transcrever(any(), any());
        verifyNoMoreInteractions(servicoTranscricao);
    }

    @Test
    void naoRepeteAChamadaQuandoAPortaRetornaResultadoInutilizavel() {
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(" ");

        assertThrows(TranscricaoInutilizavelException.class,
                () -> service.transcrever(comando(audio(10), WEBM)));

        verify(servicoTranscricao, times(1)).transcrever(any(), any());
        verifyNoMoreInteractions(servicoTranscricao);
    }

    @Test
    void alteracaoDoArrayOriginalAposACriacaoDoComandoNaoAfetaOQueAPortaRecebe() {
        byte[] original = audio(16);
        byte[] esperado = Arrays.copyOf(original, original.length);
        TranscreverAudioCommand command = comando(original, WEBM);
        original[0] = 0;
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(TEXTO);
        ArgumentCaptor<byte[]> conteudoRecebido = ArgumentCaptor.forClass(byte[].class);

        service.transcrever(command);

        verify(servicoTranscricao).transcrever(conteudoRecebido.capture(), any());
        assertArrayEquals(esperado, conteudoRecebido.getValue());
    }

    @Test
    void alteracaoDoArrayRecebidoPelaPortaNaoAfetaOComandoNemAInstanciaDoChamador() {
        byte[] original = audio(16);
        byte[] esperado = Arrays.copyOf(original, original.length);
        TranscreverAudioCommand command = comando(original, WEBM);
        when(servicoTranscricao.transcrever(any(), any())).thenAnswer(invocacao -> {
            byte[] recebido = invocacao.getArgument(0);
            Arrays.fill(recebido, (byte) 0);
            return TEXTO;
        });

        service.transcrever(command);

        assertAll(
                () -> assertArrayEquals(esperado, command.conteudo()),
                () -> assertArrayEquals(esperado, original));
    }

    @Test
    void entregaAPortaUmaCopiaEnaoAReferenciaDoArrayDoChamador() {
        byte[] original = audio(16);
        when(servicoTranscricao.transcrever(any(), any())).thenReturn(TEXTO);
        ArgumentCaptor<byte[]> conteudoRecebido = ArgumentCaptor.forClass(byte[].class);

        service.transcrever(comando(original, WEBM));

        verify(servicoTranscricao).transcrever(conteudoRecebido.capture(), any());
        assertNotSame(original, conteudoRecebido.getValue());
    }
}
