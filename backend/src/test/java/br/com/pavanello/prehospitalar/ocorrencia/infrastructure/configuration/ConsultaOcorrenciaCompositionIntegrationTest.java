package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.ConsultarOcorrenciaService;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.ListarOcorrenciasService;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.RegistrarOcorrenciaService;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaConsultaRepositoryJpaAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaRepositoryJpaAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.interceptor.BeanFactoryTransactionAttributeSourceAdvisor;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.interceptor.TransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.lang.reflect.Method;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ConsultaOcorrenciaCompositionIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @Autowired
    private ListarOcorrenciasUseCase listarUseCase;

    @Autowired
    private RegistrarOcorrenciaUseCase registrarUseCase;

    @Autowired
    private OcorrenciaConsultaRepository consultaRepository;

    @Autowired
    private OcorrenciaRepository escritaRepository;

    @Autowired
    private SpringDataOcorrenciaRepository springDataRepository;

    @Autowired
    private OcorrenciaJpaMapper mapper;

    @Autowired
    private PostgreSQLContainer container;

    @Test
    void contextoSobeSomenteSobBancoDescartavelPostgreSql17() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
    }

    @Test
    void expoExatamenteUmBeanParaCadaPortaDeEntradaDeConsulta() {
        Map<String, ConsultarOcorrenciaUseCase> consultar = context.getBeansOfType(ConsultarOcorrenciaUseCase.class);
        Map<String, ListarOcorrenciasUseCase> listar = context.getBeansOfType(ListarOcorrenciasUseCase.class);

        assertEquals(List.of("consultarOcorrenciaUseCase"), List.copyOf(consultar.keySet()));
        assertEquals(List.of("listarOcorrenciasUseCase"), List.copyOf(listar.keySet()));
        assertSame(consultarUseCase, consultar.get("consultarOcorrenciaUseCase"));
        assertSame(listarUseCase, listar.get("listarOcorrenciasUseCase"));
        assertEquals(ConsultarOcorrenciaService.class, AopUtils.getTargetClass(consultarUseCase));
        assertEquals(ListarOcorrenciasService.class, AopUtils.getTargetClass(listarUseCase));
    }

    @Test
    void expoExatamenteUmBeanDePortaDeSaidaDeConsultaImplementadoPeloAdaptadorJpa() {
        Map<String, OcorrenciaConsultaRepository> repositorios =
                context.getBeansOfType(OcorrenciaConsultaRepository.class);

        assertEquals(List.of("ocorrenciaConsultaRepository"), List.copyOf(repositorios.keySet()));
        assertInstanceOf(OcorrenciaConsultaRepositoryJpaAdapter.class, consultaRepository);
        assertSame(springDataRepository, ReflectionTestUtils.getField(consultaRepository, "repository"));
        assertSame(mapper, ReflectionTestUtils.getField(consultaRepository, "mapper"));
    }

    @Test
    void vinculaOsServicosDeConsultaAoMesmoAdaptadorDeConsulta() {
        Object servicoConsultar = AopTestUtils.getTargetObject(consultarUseCase);
        Object servicoListar = AopTestUtils.getTargetObject(listarUseCase);

        assertSame(consultaRepository, ReflectionTestUtils.getField(servicoConsultar, "consultaRepository"));
        assertSame(consultaRepository, ReflectionTestUtils.getField(servicoListar, "consultaRepository"));
    }

    @Test
    void portaDeEscritaPermaneceSeparadaDaPortaDeConsulta() {
        assertEquals(1, context.getBeansOfType(OcorrenciaRepository.class).size());
        assertInstanceOf(OcorrenciaRepositoryJpaAdapter.class, escritaRepository);
        assertFalse(consultaRepository instanceof OcorrenciaRepository);
        assertFalse(escritaRepository instanceof OcorrenciaConsultaRepository);
        Object servicoRegistrar = AopTestUtils.getTargetObject(registrarUseCase);
        assertSame(escritaRepository, ReflectionTestUtils.getField(servicoRegistrar, "ocorrenciaRepository"));
    }

    @Test
    void servicoDeConsultaEAcessadoPorProxyTransacionalSomenteLeitura() throws Exception {
        Method consultar = ConsultarOcorrenciaUseCase.class.getMethod(
                "consultar", OcorrenciaId.class);

        assertTransacaoSomenteLeitura(consultarUseCase, consultar, ConsultarOcorrenciaService.class);
    }

    @Test
    void servicoDeListagemEAcessadoPorProxyTransacionalSomenteLeitura() throws Exception {
        Method listar = ListarOcorrenciasUseCase.class.getMethod(
                "listar", PaginacaoOcorrencias.class);

        assertTransacaoSomenteLeitura(listarUseCase, listar, ListarOcorrenciasService.class);
    }

    @Test
    void casoDeUsoDeRegistroContinuaTransacionalDeEscrita() throws Exception {
        Method registrar = RegistrarOcorrenciaUseCase.class.getMethod(
                "registrar", RegistrarOcorrenciaCommand.class);

        TransactionAttribute atributo = context.getBean(TransactionAttributeSource.class)
                .getTransactionAttribute(registrar, RegistrarOcorrenciaService.class);

        assertNotNull(atributo);
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRED, atributo.getPropagationBehavior());
        assertFalse(atributo.isReadOnly());
        assertEquals(RegistrarOcorrenciaService.class, AopUtils.getTargetClass(registrarUseCase));
    }

    @Test
    void naoDuplicaBeansDeComposicaoNemAlteraORelogio() {
        assertEquals(1, context.getBeanNamesForType(ConsultarOcorrenciaUseCase.class).length);
        assertEquals(1, context.getBeanNamesForType(ListarOcorrenciasUseCase.class).length);
        assertEquals(1, context.getBeanNamesForType(OcorrenciaConsultaRepository.class).length);
        assertEquals(1, context.getBeanNamesForType(RegistrarOcorrenciaUseCase.class).length);
        assertEquals(1, context.getBeanNamesForType(OcorrenciaRepository.class).length);
        assertEquals(1, context.getBeanNamesForType(OcorrenciaJpaMapper.class).length);
        assertEquals(1, context.getBeanNamesForType(SpringDataOcorrenciaRepository.class).length);
        assertEquals(1, context.getBeanNamesForType(TransactionInterceptor.class).length);
        assertEquals(List.of("ocorrenciaClock"), List.copyOf(context.getBeansOfType(Clock.class).keySet()));
    }

    @Test
    void naoExpoeNenhumEndpointHttpAlemDoRegistroDasDuasConsultasDaAvaliacaoEDaEstruturacaoAprovados() {
        RequestMappingHandlerMapping mapeamentos = context.getBean(
                "requestMappingHandlerMapping", RequestMappingHandlerMapping.class);

        List<String> rotas = mapeamentos.getHandlerMethods().keySet().stream()
                .map(ConsultaOcorrenciaCompositionIntegrationTest::descrever)
                .filter(rota -> !rota.contains("/error"))
                .sorted()
                .toList();

        assertEquals(List.of(
                "[GET] [/api/v1/ocorrencias/{id}]",
                "[GET] [/api/v1/ocorrencias]",
                "[POST] [/api/v1/ocorrencias/{id}/avaliacao]",
                "[POST] [/api/v1/ocorrencias/{id}/estruturacao-relato]",
                "[POST] [/api/v1/ocorrencias]"), rotas);
    }

    private static String descrever(RequestMappingInfo info) {
        Set<RequestMethod> metodos = info.getMethodsCondition().getMethods();
        Set<String> padroes = info.getPathPatternsCondition().getPatternValues();
        return metodos + " " + padroes;
    }

    private void assertTransacaoSomenteLeitura(Object useCase, Method metodo, Class<?> classeAlvo) {
        assertTrue(AopUtils.isAopProxy(useCase));
        Advised advised = (Advised) useCase;

        List<BeanFactoryTransactionAttributeSourceAdvisor> advisorsTransacionais = List.of(advised.getAdvisors())
                .stream()
                .filter(BeanFactoryTransactionAttributeSourceAdvisor.class::isInstance)
                .map(BeanFactoryTransactionAttributeSourceAdvisor.class::cast)
                .toList();
        assertEquals(1, advisorsTransacionais.size());
        BeanFactoryTransactionAttributeSourceAdvisor advisor = advisorsTransacionais.getFirst();
        assertSame(context.getBean(TransactionInterceptor.class), advisor.getAdvice());
        assertTrue(AopUtils.canApply(advisor, classeAlvo));
        assertTrue(advisor.getPointcut().getMethodMatcher().matches(metodo, classeAlvo));

        TransactionAttribute atributo = context.getBean(TransactionAttributeSource.class)
                .getTransactionAttribute(metodo, classeAlvo);
        assertNotNull(atributo);
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRED, atributo.getPropagationBehavior());
        assertTrue(atributo.isReadOnly());
    }
}
