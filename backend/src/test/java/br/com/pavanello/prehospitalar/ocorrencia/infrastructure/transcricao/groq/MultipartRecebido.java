package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

record MultipartRecebido(List<Parte> partes) {

    private static final Pattern BOUNDARY = Pattern.compile("boundary=\"?([^\";]+)\"?");
    private static final Pattern NOME = Pattern.compile("[; ]name=\"([^\"]*)\"");
    private static final Pattern ARQUIVO = Pattern.compile("filename=\"([^\"]*)\"");
    private static final String CRLF = "\r\n";

    record Parte(String nome, String nomeDoArquivo, String contentType, byte[] conteudo) {

        String texto() {
            return new String(conteudo, StandardCharsets.UTF_8);
        }
    }

    static MultipartRecebido ler(String contentType, byte[] corpo) {
        Matcher boundary = BOUNDARY.matcher(contentType);
        if (!contentType.toLowerCase().startsWith("multipart/form-data") || !boundary.find()) {
            throw new IllegalArgumentException("Content-Type não é multipart/form-data com boundary");
        }
        String delimitador = "--" + boundary.group(1);
        String bruto = new String(corpo, StandardCharsets.ISO_8859_1);

        if (!bruto.startsWith(delimitador + CRLF)) {
            throw new IllegalArgumentException("Corpo não começa com o delimitador");
        }
        if (!bruto.endsWith(CRLF + delimitador + "--" + CRLF)) {
            throw new IllegalArgumentException("Corpo não termina com o delimitador final");
        }

        String miolo = bruto.substring(
                delimitador.length() + CRLF.length(),
                bruto.length() - (CRLF + delimitador + "--" + CRLF).length());
        List<Parte> partes = new ArrayList<>();
        for (String bloco : miolo.split(Pattern.quote(CRLF + delimitador + CRLF), -1)) {
            partes.add(lerParte(bloco));
        }
        return new MultipartRecebido(List.copyOf(partes));
    }

    List<String> nomes() {
        return partes.stream().map(Parte::nome).toList();
    }

    Parte parte(String nome) {
        List<Parte> encontradas = partes.stream().filter(parte -> parte.nome().equals(nome)).toList();
        if (encontradas.size() != 1) {
            throw new IllegalStateException("Esperada exatamente uma parte '" + nome + "': " + encontradas.size());
        }
        return encontradas.get(0);
    }

    private static Parte lerParte(String bloco) {
        int fimDosCabecalhos = bloco.indexOf(CRLF + CRLF);
        if (fimDosCabecalhos < 0) {
            throw new IllegalArgumentException("Parte sem cabeçalhos");
        }
        String cabecalhos = bloco.substring(0, fimDosCabecalhos);
        byte[] conteudo = bloco.substring(fimDosCabecalhos + 2 * CRLF.length())
                .getBytes(StandardCharsets.ISO_8859_1);

        String disposicao = null;
        String contentType = null;
        for (String linha : cabecalhos.split(CRLF)) {
            String minuscula = linha.toLowerCase();
            if (minuscula.startsWith("content-disposition:")) {
                disposicao = linha;
            } else if (minuscula.startsWith("content-type:")) {
                contentType = linha.substring("content-type:".length()).trim();
            }
        }
        if (disposicao == null) {
            throw new IllegalArgumentException("Parte sem Content-Disposition");
        }
        Matcher nome = NOME.matcher(disposicao);
        Matcher arquivo = ARQUIVO.matcher(disposicao);
        if (!nome.find()) {
            throw new IllegalArgumentException("Parte sem nome");
        }
        return new Parte(nome.group(1), arquivo.find() ? arquivo.group(1) : null, contentType, conteudo);
    }
}
