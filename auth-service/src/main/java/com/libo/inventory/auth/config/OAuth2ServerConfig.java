package com.libo.inventory.auth.config;

import com.libo.inventory.auth.repository.EmployeeAccountRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.jackson.SecurityJacksonModules;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.settings.*;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;

import java.util.ArrayList;
import java.util.List;

@Configuration
@Profile("dev | test")
public class OAuth2ServerConfig {
    @Bean
    UserDetailsService userDetailsService(EmployeeAccountRepository accounts) {
        return username -> accounts.findByUsername(username)
                .map(account -> User.withUsername(account.getUsername())
                        .password(account.getPasswordHash()).roles(account.getRole().name()).build())
                .orElseThrow(() -> new UsernameNotFoundException("账号或密码错误"));
    }

    @Bean
    OAuth2AuthorizationService authorizationService(JdbcTemplate jdbc, RegisteredClientRepository clients) {
        var service = new JdbcOAuth2AuthorizationService(jdbc, clients);
        // Store IDs are BIGINT. Allow Long only in the JDBC authorization reader.
        var types = BasicPolymorphicTypeValidator.builder().allowIfSubType(Long.class);
        var mapper = JsonMapper.builder()
                .addModules(SecurityJacksonModules.getModules(getClass().getClassLoader(), types)).build();
        service.setAuthorizationRowMapper(
                new JdbcOAuth2AuthorizationService.JsonMapperOAuth2AuthorizationRowMapper(clients, mapper));
        return service;
    }

    @Bean
    OAuth2AuthorizationConsentService consentService(JdbcTemplate jdbc, RegisteredClientRepository clients) {
        return new JdbcOAuth2AuthorizationConsentService(jdbc, clients);
    }

    @Bean
    AuthorizationServerSettings authorizationServerSettings(JwtProperties properties) {
        return AuthorizationServerSettings.builder().issuer(properties.issuer()).build();
    }

    @Bean
    OAuth2TokenCustomizer<JwtEncodingContext> employeeClaims(EmployeeAccountRepository accounts,
                                                          JwtProperties properties) {
        return context -> {
            if (AuthorizationGrantType.CLIENT_CREDENTIALS.equals(context.getAuthorizationGrantType())) {
                String client = context.getRegisteredClient().getClientId();
                boolean kafka = KafkaClients.SCOPES.containsKey(client);
                if (kafka && !((org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                        instanceof org.springframework.web.context.request.ServletRequestAttributes attrs)
                        && attrs.getRequest().isSecure())) {
                    throw new OAuth2AuthenticationException("invalid_request");
                }
                String scope = switch (client) {
                    case KafkaClients.PRODUCER, KafkaClients.CONSUMER, KafkaClients.DLT, KafkaClients.AGGREGATE ->
                            KafkaClients.SCOPES.get(client);
                    case "approval-service" -> "submission.operations.read";
                    case "approval-admin" -> "approval.operations.invalidate";
                    case "approval-invalidator" -> "submission.operations.invalidate";
                    default -> throw new OAuth2AuthenticationException("unauthorized_client");
                };
                if (!java.util.Set.of(scope).equals(context.getAuthorizedScopes())) {
                    throw new OAuth2AuthenticationException("invalid_scope");
                }
                String audience = kafka ? "kafka" : client.equals("approval-admin") ? "approval-service" : properties.audience();
                context.getClaims().subject(client).claim("client_id", client)
                        .claim("grant_type", "client_credentials").audience(new ArrayList<>(List.of(audience)));
                return;
            }
            var account = accounts.findByUsername(context.getPrincipal().getName())
                    .orElseThrow(() -> new OAuth2AuthenticationException("invalid_grant"));
            context.getClaims().subject(account.getEmployeeId().toString());
            if (OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
                // Use JDBC-compatible collection types for the authorization metadata.
                context.getClaims().claim("roles", new ArrayList<>(List.of(account.getRole().name())))
                        .claim("storeIds", new ArrayList<>(List.of(account.getStoreId())));
            }
            if (AuthorizationGrantType.TOKEN_EXCHANGE.equals(context.getAuthorizationGrantType())) {
                UserDelegation.customize(context, account, properties.audience());
                return;
            }
            if (OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
                String audience = context.getAuthorizedScopes().contains("approval.access")
                        ? "approval-service" : properties.audience();
                context.getClaims().audience(new ArrayList<>(List.of(audience)));
            }
        };
    }
}
