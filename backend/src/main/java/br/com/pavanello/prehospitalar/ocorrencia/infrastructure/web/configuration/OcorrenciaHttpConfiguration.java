package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration;

import java.util.List;

import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.AvaliarOcorrenciaRequest;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.RegistrarOcorrenciaRequest;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

@Configuration(proxyBeanMethods = false)
public class OcorrenciaHttpConfiguration {

    private static final MediaType APPLICATION_QUALQUER_JSON = new MediaType("application", "*+json");

    @Bean
    ServerHttpMessageConvertersCustomizer ocorrenciaLeituraEstritaDeJson() {
        return builder -> builder.configureMessageConverters(conversor -> {
            if (conversor instanceof JacksonJsonHttpMessageConverter conversorJson) {
                JsonMapper leitorEstrito = leitorEstritoDe(conversorJson.getMapper());
                for (Class<?> tipo : List.of(RegistrarOcorrenciaRequest.class, AvaliarOcorrenciaRequest.class)) {
                    conversorJson.registerMappersForType(tipo, mapeadores -> {
                        mapeadores.put(MediaType.APPLICATION_JSON, leitorEstrito);
                        mapeadores.put(APPLICATION_QUALQUER_JSON, leitorEstrito);
                    });
                }
            }
        });
    }

    private static JsonMapper leitorEstritoDe(JsonMapper base) {
        SimpleModule numerosEstritos = new SimpleModule()
                .addDeserializer(Double.class, new DoubleSomenteComoNumeroJson());

        return base.rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .withCoercionConfig(LogicalType.Textual, configuracao -> configuracao
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .addModule(numerosEstritos)
                .build();
    }

    private static final class DoubleSomenteComoNumeroJson extends StdDeserializer<Double> {

        DoubleSomenteComoNumeroJson() {
            super(Double.class);
        }

        @Override
        public Double deserialize(JsonParser parser, DeserializationContext contexto) {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT) || parser.hasToken(JsonToken.VALUE_NUMBER_FLOAT)) {
                return parser.getDoubleValue();
            }
            return (Double) contexto.handleUnexpectedToken(Double.class, parser);
        }
    }
}
