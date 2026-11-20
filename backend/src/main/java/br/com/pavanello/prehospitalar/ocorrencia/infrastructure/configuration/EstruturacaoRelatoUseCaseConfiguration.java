package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.EstruturarRelatoService;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini.GeminiEstruturacaoProperties;

@Configuration(proxyBeanMethods = false)
public class EstruturacaoRelatoUseCaseConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = GeminiEstruturacaoProperties.PREFIXO, name = "enabled", havingValue = "true")
    EstruturarRelatoUseCase estruturarRelatoUseCase(ServicoEstruturacaoRelato servicoEstruturacaoRelato, Clock clock) {
        return new EstruturarRelatoService(servicoEstruturacaoRelato, clock);
    }
}
