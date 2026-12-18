package io.github.aindriub.dataprism.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares an HTTP source adapter, so the application writes no adapter class.
 *
 * <p>On an {@link LlmExposedModel} record, {@link #path()} is required and means "GET this path
 * and read this record". On a Spring HTTP interface with one {@code @GetExchange} or
 * {@code @PostExchange} method returning such a record, {@link #path()} must be empty: the
 * interface declares the call. Either way the base URL, timeout and transport settings come from
 * {@code dataprism.sources.<name>}, never from the annotation.
 *
 * <p>The attributes are plain strings so that this module keeps no dependency.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface DataPrismSource {

    /** The source name, the key under {@code dataprism.sources}. */
    String name();

    /** Record route only: a path with exactly one {@code {subject}} segment, for example {@code /loans/{subject}}. */
    String path() default "";
}
