package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import tools.jackson.databind.json.JsonMapper;

final class RejeicaoDeCorpoDeRequisicaoFilter extends OncePerRequestFilter {

    private static final String PREFIXO_MULTIPART = "multipart/";
    private static final String CODIGO = "CORPO_NAO_PERMITIDO";
    private static final String TITULO = "Corpo não permitido";
    private static final String DETALHE = "Esta operação não aceita corpo na requisição.";
    private static final JsonMapper MAPEADOR = JsonMapper.builder().build();

    private final RequestMatcher rota;

    RejeicaoDeCorpoDeRequisicaoFilter(RequestMatcher rota) {
        this.rota = Objects.requireNonNull(rota, "Rota abrangida não pode ser nula");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !rota.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (possuiCorpo(request)) {
            rejeitar(request, response);
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean possuiCorpo(HttpServletRequest request) {
        if (StringUtils.startsWithIgnoreCase(request.getContentType(), PREFIXO_MULTIPART)) {
            return true;
        }
        long tamanhoDeclarado = request.getContentLengthLong();
        if (tamanhoDeclarado > 0) {
            return true;
        }
        if (tamanhoDeclarado == 0) {
            return false;
        }
        try {
            return request.getInputStream().read() != -1;
        } catch (IOException erro) {
            return true;
        }
    }

    private static void rejeitar(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> problema = new LinkedHashMap<>();
        problema.put("detail", DETALHE);
        problema.put("instance", request.getRequestURI());
        problema.put("status", HttpStatus.BAD_REQUEST.value());
        problema.put("title", TITULO);
        problema.put("codigo", CODIGO);
        byte[] corpo = MAPEADOR.writeValueAsBytes(problema);

        response.setStatus(HttpStatus.BAD_REQUEST.value());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(corpo.length);
        response.getOutputStream().write(corpo);
        response.flushBuffer();
    }
}
