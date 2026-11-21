package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;

@RestController
@RequestMapping("/api/v1/transcricoes")
@ConditionalOnProperty(prefix = TranscricaoHttpProperties.PREFIXO, name = "enabled", havingValue = "true")
public class TranscricaoController {

    private final TranscreverAudioUseCase transcreverAudioUseCase;
    private final AdmissaoTranscricao admissao;
    private final ReceptorDeAudio receptor;

    TranscricaoController(
            TranscreverAudioUseCase transcreverAudioUseCase, AdmissaoTranscricao admissao, ReceptorDeAudio receptor) {
        this.transcreverAudioUseCase = Objects.requireNonNull(
                transcreverAudioUseCase,
                "Caso de uso de transcrição de áudio não pode ser nulo");
        this.admissao = Objects.requireNonNull(admissao, "Controle de admissão não pode ser nulo");
        this.receptor = Objects.requireNonNull(receptor, "Receptor de áudio não pode ser nulo");
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public DeferredResult<ResponseEntity<TranscricaoResponse>> transcrever(HttpServletRequest request) {
        String formatoMidia = FormatoDeAudio.normalizar(request.getContentType());
        LeitorDeCorpoLimitado.verificarTamanhoDeclarado(request.getContentLengthLong());

        if (!request.isAsyncSupported()) {
            throw new IllegalStateException("A recepção do áudio exige processamento assíncrono na requisição");
        }

        AdmissaoTranscricao.Vaga vaga = admissao.admitir();
        return receptor.receber(request, vaga, conteudo -> transcrever(formatoMidia, conteudo));
    }

    private ResponseEntity<TranscricaoResponse> transcrever(String formatoMidia, byte[] conteudo) {
        FormatoDeAudio.exigirAssinatura(formatoMidia, conteudo);

        TranscricaoResult resultado =
                transcreverAudioUseCase.transcrever(new TranscreverAudioCommand(conteudo, formatoMidia));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(TranscricaoResponse.fromResult(resultado));
    }
}
