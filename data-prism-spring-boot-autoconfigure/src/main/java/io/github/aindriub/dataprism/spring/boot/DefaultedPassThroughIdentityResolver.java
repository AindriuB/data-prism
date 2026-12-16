package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;

import java.util.List;

/**
 * The pass-through resolver the starter supplies when {@code dataprism.identity.resolver} is not set. Nothing decides by its
 * type ({@link IdentityResolverGuard} decides by origin). An explicit {@code pass-through} is a plain
 * {@link PassThroughIdentityResolver} and is never refused, because the operator stated it.
 */
final class DefaultedPassThroughIdentityResolver implements IdentityResolver {
    private final IdentityResolver delegate = new PassThroughIdentityResolver();

    @Override
    public CanonicalId resolve(SourceRef ref) {
        return delegate.resolve(ref);
    }

    @Override
    public List<SourceRef> expand(CanonicalId id, List<String> sourceNames) {
        return delegate.expand(id, sourceNames);
    }
}
