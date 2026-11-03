package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.validation.Errors;
import org.springframework.validation.Validator;

final class PisoDeAcrOperacionalValidator implements Validator {

    static final int NIVEL_MINIMO_OPERACIONAL = 2;

    @Override
    public boolean supports(Class<?> tipo) {
        return SegurancaJwtProperties.class.isAssignableFrom(tipo);
    }

    @Override
    public void validate(Object alvo, Errors erros) {
        SegurancaJwtProperties propriedades = (SegurancaJwtProperties) alvo;
        if (propriedades.minimumAcr() < NIVEL_MINIMO_OPERACIONAL) {
            erros.reject("minimum-acr.abaixo-do-piso",
                    "Propriedade app.security.jwt.minimum-acr deve ser um nível numérico maior ou igual a "
                            + NIVEL_MINIMO_OPERACIONAL);
        }
    }
}
