package io.github.aindriub.dataprism.spring.boot;

/**
 * Selects the built-in {@code IdentityResolver}. Unset (the default), a pass-through resolver is supplied when
 * the application supplies none, and {@code IdentityResolverGuard} accepts it only while exactly one source is
 * served; {@code pass-through} set explicitly is accepted with any number of sources.
 */
public class IdentityProperties {
    /** Built-in IdentityResolver to select. pass-through is the only accepted value; unset defaults to pass-through for one source only. */
    private String resolver;

    public String getResolver() {
        return resolver;
    }

    public void setResolver(String v) {
        resolver = v;
    }
}
