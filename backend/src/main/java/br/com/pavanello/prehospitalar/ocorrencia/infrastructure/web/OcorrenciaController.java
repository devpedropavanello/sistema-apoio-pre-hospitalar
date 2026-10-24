package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import java.util.Objects;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.RegistrarOcorrenciaRequest;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.RegistrarOcorrenciaResponse;

@RestController
@RequestMapping("/api/v1/ocorrencias")
public class OcorrenciaController {

    private final RegistrarOcorrenciaUseCase registrarOcorrenciaUseCase;

    public OcorrenciaController(RegistrarOcorrenciaUseCase registrarOcorrenciaUseCase) {
        this.registrarOcorrenciaUseCase = Objects.requireNonNull(
                registrarOcorrenciaUseCase,
                "Caso de uso de registro de ocorrência não pode ser nulo");
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RegistrarOcorrenciaResponse> registrar(@RequestBody RegistrarOcorrenciaRequest request) {
        RegistrarOcorrenciaResult resultado = registrarOcorrenciaUseCase.registrar(request.toCommand());

        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(RegistrarOcorrenciaResponse.fromResult(resultado));
    }
}
