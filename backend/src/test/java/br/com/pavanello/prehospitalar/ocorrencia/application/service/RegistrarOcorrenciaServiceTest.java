package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RegistrarOcorrenciaServiceTest {

    private static final Instant INSTANTE = Instant.parse("2026-01-01T12:00:00Z");
    private static final String TELEFONE = "+5511999999999";
    private static final String PONTO_SUPLEMENTAR = Character.toString(0x1F600);
    private static final String NUL = Character.toString(0);

    @Mock
    private OcorrenciaRepository ocorrenciaRepository;

    @Mock
    private RegistroIdempotenteRepository registroIdempotenteRepository;

    private RegistrarOcorrenciaService service;

    @BeforeEach
    void setUp() {
        service = servicoComInstante(INSTANTE);
    }

    private RegistrarOcorrenciaService servicoComInstante(Instant instante) {
        return new RegistrarOcorrenciaService(
                ocorrenciaRepository, registroIdempotenteRepository, Clock.fixed(instante, ZoneOffset.UTC));
    }

    private static RegistrarOcorrenciaCommand comando(String descricao, String telefone, LocalizacaoInput localizacao) {
        return new RegistrarOcorrenciaCommand(descricao, telefone, localizacao);
    }

    private static LocalizacaoInput coordenadas() {
        return new LocalizacaoInput(-23.55, -46.63, null);
    }

    private Ocorrencia salva() {
        ArgumentCaptor<Ocorrencia> captor = ArgumentCaptor.forClass(Ocorrencia.class);
        verify(ocorrenciaRepository).save(captor.capture());
        return captor.getValue();
    }

    private void assertInvalido(String campo, String codigo, RegistrarOcorrenciaCommand comando) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, () -> service.registrar(comando));
        assertAll(
                () -> assertEquals(campo, e.getCampo()),
                () -> assertEquals(codigo, e.getCodigo()));
        verifyNoInteractions(ocorrenciaRepository);
    }

    @Test
    void registraOcorrenciaComMetadadosDeLocalizacaoPreservandoFalsoEZero() {
        service.registrar(comando("Queda de moto", TELEFONE, new LocalizacaoInput(0.0, 0.0, "Rua", 0.0,
                OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO, false, true)));

        Localizacao localizacao = salva().localizacao();
        assertAll(
                () -> assertEquals(0.0, localizacao.latitude().orElseThrow()),
                () -> assertEquals(0.0, localizacao.precisaoMetros().orElseThrow()),
                () -> assertEquals(OrigemCoordenadas.DISPOSITIVO, localizacao.origemCoordenadas().orElseThrow()),
                () -> assertEquals(OrigemEndereco.SUGESTAO, localizacao.origemEndereco().orElseThrow()),
                () -> assertEquals(false, localizacao.enderecoConfirmado().orElseThrow()),
                () -> assertEquals(true, localizacao.dispositivoNoLocal().orElseThrow()));
    }

    @Test
    void registraLocalizacaoLegadaSemMetadados() {
        service.registrar(comando("Queda de moto", TELEFONE, new LocalizacaoInput(1.0, 2.0, "Rua")));

        Localizacao localizacao = salva().localizacao();
        assertAll(
                () -> assertEquals(true, localizacao.precisaoMetros().isEmpty()),
                () -> assertEquals(true, localizacao.origemCoordenadas().isEmpty()),
                () -> assertEquals(true, localizacao.origemEndereco().isEmpty()),
                () -> assertEquals(true, localizacao.enderecoConfirmado().isEmpty()),
                () -> assertEquals(true, localizacao.dispositivoNoLocal().isEmpty()));
    }

    @Test
    void naoPersisteMetadadosIncompativeis() {
        assertInvalido("dispositivoNoLocal", "METADADOS_INCOMPATIVEIS",
                comando("Queda de moto", TELEFONE,
                        new LocalizacaoInput(1.0, 2.0, "Rua", null, null, null, null, false)));
        assertInvalido("precisaoMetros", "FORA_DO_INTERVALO",
                comando("Queda de moto", TELEFONE,
                        new LocalizacaoInput(1.0, 2.0, null, -1.0, OrigemCoordenadas.DISPOSITIVO, null, null, true)));
    }

    @Test
    void registraOcorrenciaComCoordenadas() {
        RegistrarOcorrenciaResult result = service.registrar(comando("Queda de moto", TELEFONE, coordenadas()));

        Ocorrencia ocorrencia = salva();
        assertAll(
                () -> assertNotNull(result),
                () -> assertEquals("Queda de moto", ocorrencia.descricao()),
                () -> assertEquals(TELEFONE, ocorrencia.telefoneContato()),
                () -> assertEquals(-23.55, ocorrencia.localizacao().latitude().orElseThrow()),
                () -> assertEquals(-46.63, ocorrencia.localizacao().longitude().orElseThrow()),
                () -> assertEquals(true, ocorrencia.localizacao().enderecoInformado().isEmpty()));
    }

    @Test
    void registraOcorrenciaSomenteComEndereco() {
        service.registrar(comando("Queda de moto", TELEFONE, new LocalizacaoInput(null, null, "Rua A, 10")));

        Localizacao localizacao = salva().localizacao();
        assertAll(
                () -> assertEquals(true, localizacao.latitude().isEmpty()),
                () -> assertEquals(true, localizacao.longitude().isEmpty()),
                () -> assertEquals("Rua A, 10", localizacao.enderecoInformado().orElseThrow()));
    }

    @Test
    void registraOcorrenciaComCoordenadasEEndereco() {
        service.registrar(comando("Queda de moto", TELEFONE, new LocalizacaoInput(-23.55, -46.63, "Rua A, 10")));

        Localizacao localizacao = salva().localizacao();
        assertAll(
                () -> assertEquals(-23.55, localizacao.latitude().orElseThrow()),
                () -> assertEquals(-46.63, localizacao.longitude().orElseThrow()),
                () -> assertEquals("Rua A, 10", localizacao.enderecoInformado().orElseThrow()));
    }

    @Test
    void normalizaDescricaoTelefoneEEndereco() {
        service.registrar(comando("  Queda de moto  ", "  " + TELEFONE + "  ",
                new LocalizacaoInput(null, null, "  Rua A, 10  ")));

        Ocorrencia ocorrencia = salva();
        assertAll(
                () -> assertEquals("Queda de moto", ocorrencia.descricao()),
                () -> assertEquals(TELEFONE, ocorrencia.telefoneContato()),
                () -> assertEquals("Rua A, 10", ocorrencia.localizacao().enderecoInformado().orElseThrow()));
    }

    @Test
    void preservaIdentificadorGeradoNoAgregadoENoResult() {
        RegistrarOcorrenciaResult result = service.registrar(comando("x", TELEFONE, coordenadas()));

        Ocorrencia ocorrencia = salva();
        assertAll(
                () -> assertNotNull(ocorrencia.id()),
                () -> assertSame(ocorrencia.id(), result.id()));
    }

    @Test
    void geraIdentificadoresDistintosEmRegistrosDistintos() {
        RegistrarOcorrenciaResult primeiro = service.registrar(comando("x", TELEFONE, coordenadas()));
        RegistrarOcorrenciaResult segundo = service.registrar(comando("x", TELEFONE, coordenadas()));

        assertEquals(false, primeiro.id().equals(segundo.id()));
    }

    @Test
    void statusInicialERecebidaNoAgregadoENoResult() {
        RegistrarOcorrenciaResult result = service.registrar(comando("x", TELEFONE, coordenadas()));

        assertAll(
                () -> assertEquals(StatusOcorrencia.RECEBIDA, salva().status()),
                () -> assertEquals(StatusOcorrencia.RECEBIDA, result.status()));
    }

    @Test
    void chamaRepositorioUmaUnicaVez() {
        service.registrar(comando("x", TELEFONE, coordenadas()));

        verify(ocorrenciaRepository, times(1)).save(any(Ocorrencia.class));
    }

    @Test
    void usaInstanteDoRelogioInjetado() {
        RegistrarOcorrenciaResult result = service.registrar(comando("x", TELEFONE, coordenadas()));

        assertAll(
                () -> assertEquals(INSTANTE, salva().registradaEm()),
                () -> assertEquals(INSTANTE, result.registradaEm()));
    }

    @Test
    void truncaPrecisaoTemporalParaMicrossegundos() {
        Instant instante = Instant.parse("2026-01-01T12:00:00.123456789Z");
        RegistrarOcorrenciaResult result = servicoComInstante(instante)
                .registrar(comando("x", TELEFONE, coordenadas()));

        Instant esperado = Instant.parse("2026-01-01T12:00:00.123456Z");
        assertAll(
                () -> assertEquals(esperado, salva().registradaEm()),
                () -> assertEquals(esperado, result.registradaEm()));
    }

    @Test
    void preservaInstanteJaAlinhadoEmMicrossegundos() {
        Instant instante = Instant.parse("2026-01-01T12:00:00.123456Z");
        RegistrarOcorrenciaResult result = servicoComInstante(instante)
                .registrar(comando("x", TELEFONE, coordenadas()));

        assertAll(
                () -> assertEquals(instante, salva().registradaEm()),
                () -> assertEquals(instante, result.registradaEm()));
    }

    @Test
    void truncaNanossegundosSemAvancarOSegundo() {
        Instant instante = Instant.parse("2026-01-01T12:00:00.999999999Z");
        RegistrarOcorrenciaResult result = servicoComInstante(instante)
                .registrar(comando("x", TELEFONE, coordenadas()));

        Instant esperado = Instant.parse("2026-01-01T12:00:00.999999Z");
        assertAll(
                () -> assertEquals(esperado, result.registradaEm()),
                () -> assertEquals(0, result.registradaEm().getEpochSecond() - INSTANTE.getEpochSecond()));
    }

    @Test
    void rejeitaRepositorioNulo() {
        assertThrows(NullPointerException.class,
                () -> new RegistrarOcorrenciaService(null, registroIdempotenteRepository, Clock.fixed(INSTANTE, ZoneOffset.UTC)));
    }

    @Test
    void rejeitaClockNulo() {
        assertThrows(NullPointerException.class,
                () -> new RegistrarOcorrenciaService(ocorrenciaRepository, registroIdempotenteRepository, null));
    }

    @Test
    void rejeitaComandoNuloSemChamarRepositorio() {
        assertThrows(NullPointerException.class, () -> service.registrar(null));
        verifyNoInteractions(ocorrenciaRepository);
    }

    @Test
    void rejeitaDescricaoInvalidaSemPersistir() {
        assertInvalido(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.OBRIGATORIO, comando("   ", TELEFONE, coordenadas()));
    }

    @Test
    void rejeitaTelefoneInvalidoSemPersistir() {
        assertInvalido(Ocorrencia.CAMPO_TELEFONE, Ocorrencia.FORMATO_INVALIDO, comando("x", "11999999999", coordenadas()));
    }

    @Test
    void rejeitaLocalizacaoNulaSemPersistir() {
        assertInvalido(Ocorrencia.CAMPO_LOCALIZACAO, Ocorrencia.OBRIGATORIO, comando("x", TELEFONE, null));
    }

    @Test
    void rejeitaLocalizacaoInsuficienteSemPersistir() {
        assertInvalido(Localizacao.CAMPO, Localizacao.LOCALIZACAO_INSUFICIENTE,
                comando("x", TELEFONE, new LocalizacaoInput(null, null, "   ")));
    }

    @Test
    void rejeitaCoordenadasParciaisSemPersistir() {
        assertInvalido(Localizacao.CAMPO, Localizacao.COORDENADAS_INCOMPLETAS,
                comando("x", TELEFONE, new LocalizacaoInput(-23.55, null, "Rua A")));
    }

    @Test
    void rejeitaCoordenadasForaDosLimitesSemPersistir() {
        assertInvalido(Localizacao.CAMPO_LATITUDE, Localizacao.FORA_DO_INTERVALO,
                comando("x", TELEFONE, new LocalizacaoInput(90.1, 0.0, null)));
    }

    @Test
    void rejeitaCoordenadasInvalidasMesmoComEndereco() {
        assertInvalido(Localizacao.CAMPO_LONGITUDE, Localizacao.FORA_DO_INTERVALO,
                comando("x", TELEFONE, new LocalizacaoInput(0.0, 180.1, "Rua A")));
    }

    @Test
    void preservaDescricaoUnicodeNoLimite() {
        String descricaoNoLimite = PONTO_SUPLEMENTAR.repeat(Ocorrencia.TAMANHO_MAXIMO_DESCRICAO);
        service.registrar(comando(descricaoNoLimite, TELEFONE, coordenadas()));
        assertEquals(descricaoNoLimite, salva().descricao());
    }

    @Test
    void rejeitaDescricaoUnicodeAcimaDoLimiteSemPersistir() {
        assertInvalido(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.TAMANHO_EXCEDIDO,
                comando(PONTO_SUPLEMENTAR.repeat(Ocorrencia.TAMANHO_MAXIMO_DESCRICAO + 1), TELEFONE, coordenadas()));
    }

    @Test
    void rejeitaEnderecoUnicodeAcimaDoLimiteSemPersistir() {
        assertInvalido(Localizacao.CAMPO_ENDERECO, Localizacao.TAMANHO_EXCEDIDO,
                comando("x", TELEFONE,
                        new LocalizacaoInput(null, null, PONTO_SUPLEMENTAR.repeat(Localizacao.TAMANHO_MAXIMO_ENDERECO + 1))));
    }

    @Test
    void rejeitaDescricaoComCaractereNulSemPersistir() {
        assertInvalido(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.FORMATO_INVALIDO,
                comando("Queda" + NUL + "de moto", TELEFONE, coordenadas()));
    }

    @Test
    void rejeitaEnderecoComCaractereNulSemPersistir() {
        assertInvalido(Localizacao.CAMPO_ENDERECO, Localizacao.FORMATO_INVALIDO,
                comando("x", TELEFONE, new LocalizacaoInput(null, null, "Rua A," + NUL + " 10")));
    }

    @Test
    void rejeitaEnderecoComCaractereNulMesmoComCoordenadasValidasSemPersistir() {
        assertInvalido(Localizacao.CAMPO_ENDERECO, Localizacao.FORMATO_INVALIDO,
                comando("x", TELEFONE, new LocalizacaoInput(-23.55, -46.63, NUL)));
    }

    @Test
    void propagaErroDeNulSemRetornarResultadoDeSucesso() {
        RegistrarOcorrenciaResult[] resultado = new RegistrarOcorrenciaResult[1];

        assertThrows(OcorrenciaInvalidaException.class,
                () -> resultado[0] = service.registrar(comando(NUL, TELEFONE, coordenadas())));

        assertAll(
                () -> assertNull(resultado[0]),
                () -> verifyNoInteractions(ocorrenciaRepository));
    }

    @Test
    void comandosValidosContinuamSendoRegistradosAposRejeicaoPorNul() {
        assertInvalido(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.FORMATO_INVALIDO,
                comando(NUL, TELEFONE, coordenadas()));

        RegistrarOcorrenciaResult result = service.registrar(
                comando("Queda \\u0000 de moto", TELEFONE, new LocalizacaoInput(null, null, "Rua \\u0000 A")));

        Ocorrencia ocorrencia = salva();
        assertAll(
                () -> assertNotNull(result),
                () -> assertEquals("Queda \\u0000 de moto", ocorrencia.descricao()),
                () -> assertEquals("Rua \\u0000 A", ocorrencia.localizacao().enderecoInformado().orElseThrow()));
    }

    @Test
    void propagaFalhaDeSaveSemRetornarSucesso() {
        RuntimeException falha = new RuntimeException("falha de persistência");
        doThrow(falha).when(ocorrenciaRepository).save(any(Ocorrencia.class));

        RuntimeException propagada = assertThrows(RuntimeException.class,
                () -> service.registrar(comando("x", TELEFONE, coordenadas())));

        assertSame(falha, propagada);
        verify(ocorrenciaRepository, times(1)).save(any(Ocorrencia.class));
    }
}
