package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.OcorrenciaDetalheResponse;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.PaginaOcorrenciasResponse;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.RegistrarOcorrenciaRequest;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.RegistrarOcorrenciaResponse;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.IdentificadorInvalidoException;

@RestController
@RequestMapping("/api/v1/ocorrencias")
public class OcorrenciaController {

    private static final String PAGE_PADRAO = "0";
    private static final String SIZE_PADRAO = "20";
    private static final Pattern UUID_CANONICO = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final RegistrarOcorrenciaUseCase registrarOcorrenciaUseCase;
    private final ListarOcorrenciasUseCase listarOcorrenciasUseCase;
    private final ConsultarOcorrenciaUseCase consultarOcorrenciaUseCase;

    public OcorrenciaController(
            RegistrarOcorrenciaUseCase registrarOcorrenciaUseCase,
            ListarOcorrenciasUseCase listarOcorrenciasUseCase,
            ConsultarOcorrenciaUseCase consultarOcorrenciaUseCase) {
        this.registrarOcorrenciaUseCase = Objects.requireNonNull(
                registrarOcorrenciaUseCase,
                "Caso de uso de registro de ocorrência não pode ser nulo");
        this.listarOcorrenciasUseCase = Objects.requireNonNull(
                listarOcorrenciasUseCase,
                "Caso de uso de listagem de ocorrências não pode ser nulo");
        this.consultarOcorrenciaUseCase = Objects.requireNonNull(
                consultarOcorrenciaUseCase,
                "Caso de uso de consulta de ocorrência não pode ser nulo");
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RegistrarOcorrenciaResponse> registrar(@RequestBody RegistrarOcorrenciaRequest request) {
        RegistrarOcorrenciaResult resultado = registrarOcorrenciaUseCase.registrar(request.toCommand());

        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(RegistrarOcorrenciaResponse.fromResult(resultado));
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PaginaOcorrenciasResponse> listar(
            @RequestParam(name = "page", defaultValue = PAGE_PADRAO) int page,
            @RequestParam(name = "size", defaultValue = SIZE_PADRAO) int size) {
        var pagina = listarOcorrenciasUseCase.listar(new PaginacaoOcorrencias(page, size));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(PaginaOcorrenciasResponse.fromResult(pagina));
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<OcorrenciaDetalheResponse> consultar(@PathVariable("id") String id) {
        var detalhe = consultarOcorrenciaUseCase.consultar(new OcorrenciaId(identificadorDe(id)));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(OcorrenciaDetalheResponse.fromResult(detalhe));
    }

    private static UUID identificadorDe(String texto) {
        if (!UUID_CANONICO.matcher(texto).matches()) {
            throw new IdentificadorInvalidoException();
        }
        return UUID.fromString(texto);
    }
}
