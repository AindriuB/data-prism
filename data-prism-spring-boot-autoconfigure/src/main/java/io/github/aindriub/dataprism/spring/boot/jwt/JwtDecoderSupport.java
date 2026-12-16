package io.github.aindriub.dataprism.spring.boot.jwt;

import io.github.aindriub.dataprism.spring.boot.DataPrismConfigurationException;
import io.github.aindriub.dataprism.spring.boot.DataPrismProperties;
import io.github.aindriub.dataprism.spring.boot.SecurityProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadConstraints;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureOrder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.Ordered;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.List;

/**
 * Builds the {@link JwtDecoder} both HTTP resource-server edges use: JWKS
 * discovery (with SSRF guards on the discovered URI), the Nimbus decoder
 * itself, and the timestamp, issuer and audience validators layered on top.
 *
 * <p>The factory is static. {@link Configuration} (internal, an auto-configuration of its own) provides
 * {@code dataPrismJwtDecoder} from it when the application defines no {@link JwtDecoder} of its own, so Spring
 * Boot's resource-server decoder, which skips our discovery checks, never applies. It loads last among ours but
 * before Boot's: a decoder from an extension sorting after Boot's class loses, as it does in plain Boot.
 */
public final class JwtDecoderSupport {

    private static final int MAX_DISCOVERY_BYTES = 16 * 1024;
    private static final JsonFactory DISCOVERY_JSON = JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxDocumentLength(MAX_DISCOVERY_BYTES)
                    .maxNestingDepth(8)
                    .maxStringLength(2048)
                    .maxTokenCount(128)
                    .build())
            .build();

    private JwtDecoderSupport() {
    }

    /**
     * Internal: provides the decoder for a servlet application on the HTTP transport. It is public only
     * because the imports file names it from another package. It has the lowest order, so an unordered
     * extension's conditional decoder registers first, and runs before Boot's resource-server configuration.
     */
    @AutoConfiguration(beforeName =
            "org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration")
    @AutoConfigureOrder(Ordered.LOWEST_PRECEDENCE)
    @ConditionalOnClass(JwtDecoder.class)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(prefix = "dataprism.transport", name = "mode", havingValue = "HTTP",
            matchIfMissing = true)
    public static class Configuration {

        @Bean
        @ConditionalOnMissingBean(JwtDecoder.class)
        @DependsOn("dataPrismPropertiesValidated")
        JwtDecoder dataPrismJwtDecoder(DataPrismProperties properties) {
            return buildJwtDecoder(properties);
        }
    }

    /**
     * Resolves the JWKS location — either configured directly or discovered
     * from the issuer ({@code spring.security.oauth2.resourceserver.jwt.issuer-uri}) — and returns a
     * {@link NimbusJwtDecoder} validating signature, timestamp, issuer and
     * audience. Refuses {@code JWT_SETTINGS_UNSUPPORTED} first when a Spring JWT key it does not read is set.
     */
    public static JwtDecoder buildJwtDecoder(DataPrismProperties properties) {
        SecurityProperties.Jwt jwt = properties.getSecurity().effectiveJwt();
        if (jwt.getUnsupportedKey() != null) {
            throw new DataPrismConfigurationException("JWT_SETTINGS_UNSUPPORTED", jwt.getUnsupportedKey()
                    + " is set but the data-prism decoder does not read it. Remove it, or supply your own JwtDecoder "
                    + "bean");
        }
        String jwkSetUri = jwt.getJwkSetUri() == null || jwt.getJwkSetUri().isBlank()
                ? discoverJwkSetUri(jwt)
                : jwt.getJwkSetUri();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(),
                new JwtIssuerValidator(jwt.getIssuer()),
                audienceValidator(jwt.getAudiences())));
        return decoder;
    }

    private static String discoverJwkSetUri(SecurityProperties.Jwt jwt) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(jwt.getIssuerDiscoveryUri()).toURL().openConnection();
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            if (connection.getResponseCode() != 200) {
                throw discoveryFailure("metadata endpoint returned a non-success status");
            }
            try (var body = connection.getInputStream()) {
                long declaredLength = connection.getContentLengthLong();
                if (declaredLength > MAX_DISCOVERY_BYTES) {
                    throw discoveryFailure("metadata document exceeds the response limit");
                }
                byte[] bytes = body.readNBytes(MAX_DISCOVERY_BYTES + 1);
                if (bytes.length > MAX_DISCOVERY_BYTES) {
                    throw discoveryFailure("metadata document exceeds the response limit");
                }
                DiscoveryMetadata metadata = parseDiscoveryMetadata(bytes);
                if (!jwt.getIssuer().equals(metadata.issuer())) {
                    throw discoveryFailure("metadata issuer does not match spring.security.oauth2.resourceserver.jwt.issuer-uri");
                }
                validateDiscoveredJwkSetUri(metadata.jwkSetUri());
                return metadata.jwkSetUri();
            }
        } catch (DataPrismConfigurationException exception) {
            throw exception;
        } catch (IOException | JacksonException | IllegalArgumentException exception) {
            throw discoveryFailure("metadata could not be retrieved or parsed");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static DiscoveryMetadata parseDiscoveryMetadata(byte[] document) {
        String issuer = null;
        String jwkSetUri = null;
        try (var parser = DISCOVERY_JSON.createParser(document)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw discoveryFailure("metadata must be a JSON object");
            }
            JsonToken token;
            while ((token = parser.nextToken()) != JsonToken.END_OBJECT) {
                if (token == null) {
                    throw discoveryFailure("metadata JSON object is incomplete");
                }
                String name = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("issuer".equals(name)) {
                    if (issuer != null || value != JsonToken.VALUE_STRING) {
                        throw discoveryFailure("metadata issuer must be one string");
                    }
                    issuer = parser.getText();
                } else if ("jwks_uri".equals(name)) {
                    if (jwkSetUri != null || value != JsonToken.VALUE_STRING) {
                        throw discoveryFailure("metadata jwks_uri must be one string");
                    }
                    jwkSetUri = parser.getText();
                } else {
                    parser.skipChildren();
                }
            }
            if (parser.nextToken() != null) {
                throw discoveryFailure("metadata contains trailing content");
            }
        }
        if (issuer == null || issuer.isBlank() || jwkSetUri == null || jwkSetUri.isBlank()) {
            throw discoveryFailure("metadata requires issuer and jwks_uri");
        }
        return new DiscoveryMetadata(issuer, jwkSetUri);
    }

    private static void validateDiscoveredJwkSetUri(String raw) {
        try {
            URI uri = URI.create(raw);
            boolean trustedScheme = "https".equalsIgnoreCase(uri.getScheme());
            if (!trustedScheme || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getFragment() != null) {
                throw discoveryFailure("metadata jwks_uri must be an approved HTTPS URI");
            }
        } catch (IllegalArgumentException exception) {
            throw discoveryFailure("metadata jwks_uri must be an approved HTTPS URI");
        }
    }

    private static DataPrismConfigurationException discoveryFailure(String detail) {
        return new DataPrismConfigurationException("JWT_DISCOVERY_FAILED", detail);
    }

    private record DiscoveryMetadata(String issuer, String jwkSetUri) {
    }

    /**
     * Audience is an application contract independent of the decoder's key-discovery mechanism. As in Spring,
     * a token must carry at least one listed audience.
     */
    private static OAuth2TokenValidator<Jwt> audienceValidator(List<String> requiredAudiences) {
        List<String> accepted = List.copyOf(requiredAudiences);
        return token -> {
            List<String> audience = token.getAudience();
            if (audience != null && audience.stream().anyMatch(accepted::contains)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "the token's audience does not include a required value",
                            null));
        };
    }
}
