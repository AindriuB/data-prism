package io.github.aindriub.dataprism.spring.boot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SecurityProperties {
    /**
     * Retired: the JWT settings are Spring's {@code spring.security.oauth2.resourceserver.jwt.*}. Bound only so
     * that any key under {@code dataprism.security.jwt} is refused with {@code JWT_SETTINGS_MOVED}.
     */
    private Map<String, String> jwt = new LinkedHashMap<>();
    private final Jwt effectiveJwt = new Jwt();
    private CallerClaims callerClaims = new CallerClaims();

    public Map<String, String> getJwt() {
        return jwt;
    }

    public void setJwt(Map<String, String> v) {
        jwt = v == null ? new LinkedHashMap<>() : new LinkedHashMap<>(v);
    }

    /**
     * The effective JWT settings, derived from Spring's keys. Not a bound property: its name has no bean-property
     * form, so nothing under {@code dataprism} binds into it.
     */
    public Jwt effectiveJwt() {
        return effectiveJwt;
    }

    public CallerClaims getCallerClaims() {
        return callerClaims;
    }

    public void setCallerClaims(CallerClaims v) {
        callerClaims = v == null ? new CallerClaims() : v;
    }

    /** The effective values of {@code spring.security.oauth2.resourceserver.jwt.*} as this starter reads them. */
    public static class Jwt {
        private String issuer;
        private List<String> audiences = new ArrayList<>();
        private String jwkSetUri;
        private String issuerDiscoveryUri;
        private String unsupportedKey;

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String v) {
            issuer = v;
        }

        public List<String> getAudiences() {
            return audiences;
        }

        public void setAudiences(List<String> v) {
            audiences = v == null ? new ArrayList<>() : new ArrayList<>(v);
        }

        public String getJwkSetUri() {
            return jwkSetUri;
        }

        public void setJwkSetUri(String v) {
            jwkSetUri = v;
        }

        /** Derived from the issuer when no JWKS location is given. */
        public String getIssuerDiscoveryUri() {
            return issuerDiscoveryUri;
        }

        public void setIssuerDiscoveryUri(String v) {
            issuerDiscoveryUri = v;
        }

        /** Name of a Spring JWT key that is set and that the decoder does not read, or null. Never a value. */
        public String getUnsupportedKey() {
            return unsupportedKey;
        }

        public void setUnsupportedKey(String v) {
            unsupportedKey = v;
        }
    }

    public static class CallerClaims {
        /** Name of the claim carrying the caller principal. */
        private String principal;
        /** Name of the claim carrying the caller roles. */
        private String roles;
        /** Name of the trusted claim carrying the investigation or case attribute. */
        private String investigation;

        public String getPrincipal() {
            return principal;
        }

        public void setPrincipal(String v) {
            principal = v;
        }

        public String getRoles() {
            return roles;
        }

        public void setRoles(String v) {
            roles = v;
        }

        public String getInvestigation() {
            return investigation;
        }

        public void setInvestigation(String v) {
            investigation = v;
        }
    }
}
