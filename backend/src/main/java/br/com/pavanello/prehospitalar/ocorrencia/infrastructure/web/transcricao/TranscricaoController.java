package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;

@RestController
@RequestMapping("/api/v1/transcricoes")
@ConditionalOnProperty(prefix = TranscricaoHttpProperties.PREFIXO, name = "enabled", havingValue = "true")
public class TranscricaoController {

    private final TranscreverAudioUseCase transcreverAudioUseCase;
    private final AdmissaoTranscricao admissao;

    TranscricaoController(TranscreverAudioUseCase transcreverAudioUseCase, AdmissaoTranscricao admissao) {
        this.transcreverAudioUseCase = Objects.requireNonNull(
                transcreverAudioUseCase,
                "Caso de uso de transcrição de áudio não pode ser nulo");
        this.admissao = Objects.requireNonNull(admissao, "Controle de admissão não pode ser nulo");
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<TranscricaoResponse> transcrever(HttpServletRequest request) {
        String formatoMidia = FormatoDeAudio.normalizar(request.getContentType());
        LeitorDeCorpoLimitado.verificarTamanhoDeclarado(request.getContentLengthLong());

        try (AdmissaoTranscricao.Vaga vaga = admissao.admitir()) {
            byte[] conteudo = LeitorDeCorpoLimitado.ler(abrirCorpo(request));
            FormatoDeAudio.exigirAssinatura(formatoMidia, conteudo);

            TranscricaoResult resultado =
                    transcreverAudioUseCase.transcrever(new TranscreverAudioCommand(conteudo, formatoMidia));

            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(TranscricaoResponse.fromResult(resultado));
        }
    }

    private static InputStream abrirCorpo(HttpServletRequest request) {
        try {
            return request.getInputStream();
        } catch (IOException erro) {
            throw AudioRejeitadoException.corpoIlegivel();
        }
    }
}
