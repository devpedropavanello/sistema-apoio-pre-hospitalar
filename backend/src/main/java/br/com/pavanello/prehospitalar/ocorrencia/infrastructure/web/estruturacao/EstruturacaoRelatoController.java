package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.EstruturarRelatoCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.IdentificadorInvalidoException;

@RestController
public class EstruturacaoRelatoController {

    private static final Pattern UUID_CANONICO = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final ConsultarOcorrenciaUseCase consultarOcorrenciaUseCase;
    private final ObjectProvider<EstruturarRelatoUseCase> estruturarRelatoUseCase;
    private final AdmissaoEstruturacaoRelato admissao;

    EstruturacaoRelatoController(
            ConsultarOcorrenciaUseCase consultarOcorrenciaUseCase,
            ObjectProvider<EstruturarRelatoUseCase> estruturarRelatoUseCase,
            AdmissaoEstruturacaoRelato admissao) {
        this.consultarOcorrenciaUseCase = Objects.requireNonNull(
                consultarOcorrenciaUseCase,
                "Caso de uso de consulta de ocorrência não pode ser nulo");
        this.estruturarRelatoUseCase = Objects.requireNonNull(
                estruturarRelatoUseCase,
                "Provedor do caso de uso de estruturação de relato não pode ser nulo");
        this.admissao = Objects.requireNonNull(admissao, "Controle de admissão não pode ser nulo");
    }

    @PostMapping(path = "/api/v1/ocorrencias/{id}/estruturacao-relato", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EstruturacaoRelatoResponse> estruturar(
            @PathVariable("id") String id, HttpServletRequest request) {
        OcorrenciaId ocorrenciaId = new OcorrenciaId(identificadorDe(id));
        exigirRequisicaoSemCorpo(request);
        EstruturarRelatoUseCase estruturar = estruturarRelatoUseCase.getIfAvailable();
        if (estruturar == null) {
            throw new EstruturacaoRelatoIndisponivelException(null);
        }

        OcorrenciaDetalheResult ocorrencia = consultarOcorrenciaUseCase.consultar(ocorrenciaId);
        EstruturarRelatoCommand comando = new EstruturarRelatoCommand(ocorrencia.descricao());

        EstruturarRelatoResult resultado;
        try (AdmissaoEstruturacaoRelato.Vaga vaga = admissao.admitir()) {
            resultado = estruturar.estruturar(comando);
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(EstruturacaoRelatoResponse.fromResult(resultado));
    }

    private static void exigirRequisicaoSemCorpo(HttpServletRequest request) {
        long tamanhoDeclarado = request.getContentLengthLong();
        if (tamanhoDeclarado > 0) {
            throw new CorpoNaoPermitidoException();
        }
        if (tamanhoDeclarado == 0) {
            return;
        }
        try {
            if (request.getInputStream().read() != -1) {
                throw new CorpoNaoPermitidoException();
            }
        } catch (IOException erro) {
            throw new CorpoNaoPermitidoException();
        }
    }

    private static UUID identificadorDe(String texto) {
        if (!UUID_CANONICO.matcher(texto).matches()) {
            throw new IdentificadorInvalidoException();
        }
        return UUID.fromString(texto);
    }
}
