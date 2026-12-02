package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.HashComando;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

final class CanonicalizadorRegistroOcorrencia {

    static final int VERSAO = 1;

    private static final String ROTULO = "registro-ocorrencia";
    private static final String ALGORITMO = "SHA-256";
    private static final byte AUSENTE = 0;
    private static final byte PRESENTE = 1;

    private CanonicalizadorRegistroOcorrencia() {
    }

    static HashComando hashDe(Ocorrencia ocorrencia) {
        Localizacao localizacao = ocorrencia.localizacao();
        Escritor escritor = new Escritor();

        escritor.rotulo(ROTULO);
        escritor.inteiro(VERSAO);
        escritor.texto(Ocorrencia.CAMPO_DESCRICAO, ocorrencia.descricao());
        escritor.rotulo(ocorrencia.telefoneContato());
        escritor.decimal(localizacao.latitude().orElse(null));
        escritor.decimal(localizacao.longitude().orElse(null));
        escritor.texto(Localizacao.CAMPO_ENDERECO, localizacao.enderecoInformado().orElse(null));
        escritor.decimal(localizacao.precisaoMetros().orElse(null));
        escritor.rotulo(localizacao.origemCoordenadas().map(Enum::name).orElse(null));
        escritor.rotulo(localizacao.origemEndereco().map(Enum::name).orElse(null));
        escritor.logico(localizacao.enderecoConfirmado().orElse(null));
        escritor.logico(localizacao.dispositivoNoLocal().orElse(null));

        return new HashComando(VERSAO, sha256Hexadecimal(escritor.bytes()));
    }

    private static String sha256Hexadecimal(byte[] conteudo) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(ALGORITMO).digest(conteudo));
        } catch (NoSuchAlgorithmException erro) {
            throw new IllegalStateException("Algoritmo " + ALGORITMO + " indisponível", erro);
        }
    }

    private static final class Escritor {

        private final ByteArrayOutputStream saida = new ByteArrayOutputStream();

        void inteiro(int valor) {
            saida.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(valor).array());
        }

        /** Texto de origem controlada (ASCII), sem risco de UTF-16 malformado. */
        void rotulo(String valor) {
            texto(null, valor);
        }

        /** Texto livre: rejeita UTF-16 malformado em vez de deixar o UTF-8 substituí-lo por '?'. */
        void texto(String campo, String valor) {
            if (valor == null) {
                saida.write(AUSENTE);
                return;
            }
            byte[] codificado = codificarUtf8(campo, valor);
            saida.write(PRESENTE);
            inteiro(codificado.length);
            saida.writeBytes(codificado);
        }

        private static byte[] codificarUtf8(String campo, String valor) {
            if (campo == null) {
                return valor.getBytes(StandardCharsets.UTF_8);
            }
            try {
                ByteBuffer bytes = StandardCharsets.UTF_8.newEncoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .encode(CharBuffer.wrap(valor));
                byte[] resultado = new byte[bytes.remaining()];
                bytes.get(resultado);
                return resultado;
            } catch (CharacterCodingException erro) {
                throw new OcorrenciaInvalidaException(campo, Ocorrencia.FORMATO_INVALIDO);
            }
        }

        void decimal(Double valor) {
            if (valor == null) {
                saida.write(AUSENTE);
                return;
            }
            saida.write(PRESENTE);
            double semZeroNegativo = valor + 0.0;
            saida.writeBytes(ByteBuffer.allocate(Double.BYTES)
                    .putLong(Double.doubleToLongBits(semZeroNegativo)).array());
        }

        void logico(Boolean valor) {
            saida.write(valor == null ? AUSENTE : valor ? 2 : PRESENTE);
        }

        byte[] bytes() {
            return saida.toByteArray();
        }
    }
}
