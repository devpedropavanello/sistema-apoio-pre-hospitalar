package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

public class PapeisClientKeycloakConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private static final Map<String, GrantedAuthority> AUTHORITIES_POR_PAPEL = Map.of(
            "CENTRAL", new SimpleGrantedAuthority("ROLE_CENTRAL"),
            "REGULADOR", new SimpleGrantedAuthority("ROLE_REGULADOR"));

    private final String clientId;

    public PapeisClientKeycloakConverter(String clientId) {
        this.clientId = clientId;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        if (!(jwt.getClaims().get("resource_access") instanceof Map<?, ?> recursos)
                || !(recursos.get(clientId) instanceof Map<?, ?> client)
                || !(client.get("roles") instanceof Collection<?> papeis)) {
            return List.of();
        }

        Set<GrantedAuthority> autoridades = new LinkedHashSet<>();
        for (Object papel : papeis) {
            if (!(papel instanceof String nome)) {
                return List.of();
            }
            GrantedAuthority autoridade = AUTHORITIES_POR_PAPEL.get(nome);
            if (autoridade != null) {
                autoridades.add(autoridade);
            }
        }
        return List.copyOf(autoridades);
    }
}
