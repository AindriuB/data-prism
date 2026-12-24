package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.connectors.rest.RestDataSourceAdapter;
import io.github.aindriub.dataprism.connectors.rest.RestSource;
import io.github.aindriub.dataprism.connectors.rest.SourceUriFactory;
import io.github.aindriub.dataprism.connectors.rest.declared.OutboundHeaderGuard.Binding;
import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import io.github.aindriub.dataprism.core.model.StrictYaml;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static io.github.aindriub.dataprism.connectors.rest.declared.DeclaredSourceRefusal.INVALID_DECLARED_SOURCE;

/**
 * Finds {@link DataPrismSource} declarations and registers one {@link DataSourceAdapter} bean definition each.
 *
 * <p>It runs as a registry post-processor added by {@link DeclaredSourcesInitializer}, which Spring runs before
 * configuration class processing. That is what lets the {@code @ConditionalOnBean(DataSourceAdapter.class)} of
 * the platform's auto-configuration see these adapters: that condition reads bean definitions, so each
 * definition states its target type, {@code DataSourceAdapter<Record>}, without anything being initialised.
 *
 * <p>Discovery scans the {@code @AutoConfigurationPackage} of the primary sources, which for a
 * {@code @SpringBootApplication} is its package and below.
 */
final class DeclaredSourcesRegistrar implements BeanDefinitionRegistryPostProcessor {

    static final String BEAN_PREFIX = "dataPrismDeclaredSource_";
    private static final String OUTBOUND_HEADER_PROPERTY = "dataprism.correlation.outbound.header";
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,63}");
    private static final String SUBJECT = "{subject}";
    private static final Pattern SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:");

    private final Environment environment;
    private final ResourceLoader resources;
    /** Test seam: when set, these classes are used and nothing is scanned. */
    private final List<Class<?>> explicit;
    /** Test seam: applied to each interface-route call's client, ahead of the guard, never to the probe. */
    private final Consumer<RestClient.Builder> callCustomizer;

    DeclaredSourcesRegistrar(Environment environment, ResourceLoader resources) {
        this(environment, resources, null);
    }

    DeclaredSourcesRegistrar(Environment environment, ResourceLoader resources, List<Class<?>> explicit) {
        this(environment, resources, explicit, null);
    }

    DeclaredSourcesRegistrar(Environment environment, ResourceLoader resources, List<Class<?>> explicit,
            Consumer<RestClient.Builder> callCustomizer) {
        this.environment = environment;
        this.resources = resources;
        this.explicit = explicit;
        this.callCustomizer = callCustomizer;
    }

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
        List<Class<?>> declared = explicit != null ? explicit : discover(registry);
        if (declared.isEmpty()) {
            return;
        }
        Map<String, Class<?>> byName = new TreeMap<>();
        for (Class<?> type : declared.stream().sorted(Comparator.comparing(Class::getName)).toList()) {
            String name = nameOf(type);
            if (byName.putIfAbsent(name, type) != null) {
                throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name), "source " + name
                        + " is declared twice: " + byName.get(name).getName() + " and " + type.getName());
            }
        }
        for (Map.Entry<String, Class<?>> entry : byName.entrySet()) {
            String name = entry.getKey();
            Class<?> type = entry.getValue();
            // Shape checks run now; settings are bound when the singleton is created, after @PropertySource.
            Plan plan = type.isInterface() ? interfaceAdapter(type, name) : recordAdapter(type, name);
            RootBeanDefinition definition = definitionOf(plan.build());
            definition.setTargetType(ResolvableType.forClassWithGenerics(DataSourceAdapter.class, plan.model()));
            registry.registerBeanDefinition(BEAN_PREFIX + name, definition);
        }
        Set<String> names = Set.copyOf(byName.keySet());
        RootBeanDefinition guard = new RootBeanDefinition(NameClashGuard.class, () -> new NameClashGuard(names));
        guard.setRole(BeanDefinition.ROLE_INFRASTRUCTURE);
        registry.registerBeanDefinition("dataPrismDeclaredSourceNameClashGuard", guard);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RootBeanDefinition definitionOf(Supplier<DataSourceAdapter<?>> build) {
        return new RootBeanDefinition((Class) DataSourceAdapter.class, (Supplier) build);
    }

    /** The response record, known at registration, and how to build the adapter once settings are readable. */
    private record Plan(Class<?> model, Supplier<DataSourceAdapter<?>> build) {
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        // Everything happens in the registry phase.
    }

    private String outboundHeader() {
        String header = Binder.get(environment).bind(OUTBOUND_HEADER_PROPERTY, String.class).orElse(null);
        return header == null || header.isBlank() ? null : header;
    }

    // ---- discovery ----

    private List<Class<?>> discover(BeanDefinitionRegistry registry) {
        Set<String> packages = new LinkedHashSet<>();
        for (String beanName : registry.getBeanDefinitionNames()) {
            if (registry.getBeanDefinition(beanName) instanceof AnnotatedBeanDefinition annotated
                    && annotated.getMetadata().isAnnotated(AutoConfigurationPackage.class.getName())) {
                MergedAnnotation<AutoConfigurationPackage> scope =
                        annotated.getMetadata().getAnnotations().get(AutoConfigurationPackage.class);
                String[] explicitPackages = scope.getStringArray("basePackages");
                Class<?>[] anchors = scope.getClassArray("basePackageClasses");
                if (explicitPackages.length == 0 && anchors.length == 0) {
                    packages.add(ClassUtils.getPackageName(annotated.getMetadata().getClassName()));
                }
                packages.addAll(Arrays.asList(explicitPackages));
                Arrays.stream(anchors).map(ClassUtils::getPackageName).forEach(packages::add);
            }
        }
        if (packages.isEmpty()) {
            return List.of();
        }
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false, environment) {
                    @Override
                    protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                        // Interfaces and records are not "concrete components"; the default filter would drop interfaces.
                        return definition.getMetadata().isIndependent();
                    }
                };
        scanner.setResourceLoader(resources);
        scanner.addIncludeFilter(new AnnotationTypeFilter(DataPrismSource.class));
        ClassLoader loader = resources.getClassLoader();
        List<Class<?>> found = new ArrayList<>();
        for (String pkg : packages) {
            for (BeanDefinition candidate : scanner.findCandidateComponents(pkg)) {
                try {
                    found.add(ClassUtils.forName(candidate.getBeanClassName(), loader));
                } catch (ClassNotFoundException | LinkageError e) {
                    throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE,
                            shownEnd(candidate.getBeanClassName()), "the class " + candidate.getBeanClassName() + " declares a source but cannot be loaded");
                }
            }
        }
        return found;
    }

    // ---- validation shared by both routes ----

    private static String nameOf(Class<?> type) {
        DataPrismSource declaration = type.getAnnotation(DataPrismSource.class);
        String name = declaration.name();
        if (!NAME.matcher(name).matches()) {
            // A blank name would leave nothing to say which class to fix.
            String where = name.isBlank() ? shownEnd(type.getName()) : StrictYaml.shown(name);
            throw DeclaredSourceRefusal.of(DeclaredSourceRefusal.INVALID_SOURCE_NAME, where, type.getName()
                    + " has a @DataPrismSource name that is not lower-case letters, digits and '-', starting with a letter");
        }
        return name;
    }

    /** At most 64 characters, keeping the end, which is what tells two classes apart. */
    private static String shownEnd(String className) {
        return className.length() <= 64 ? className : "..." + className.substring(className.length() - 61);
    }

    private static Class<?> requireExposedRecord(Class<?> model, String where, String name) {
        if (!model.isRecord() || !model.isAnnotationPresent(LlmExposedModel.class)) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name),
                    where + " (source " + name + ") must read an @LlmExposedModel record");
        }
        return model;
    }

    private static void requireRelative(String url, String where, String name) {
        if (url != null && (SCHEME.matcher(url).find() || url.startsWith("//"))) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name) + " url", where + " (source " + name
                    + ") names a host in its url; the host comes from dataprism.sources." + name + ".base-url");
        }
    }

    /** For tests of the path rule alone. */
    static void requireSubjectPathForTest(String path) {
        requireSubjectPath(path, DeclaredSourcesRegistrar.class, "test");
    }

    /** A path that is relative to the base URL, with {subject} as exactly one whole segment and nothing else. */
    private static void requireSubjectPath(String path, Class<?> type, String name) {
        boolean ok = path.startsWith("/") && !path.startsWith("//") && !SCHEME.matcher(path).find()
                && path.indexOf('?') < 0 && path.indexOf('#') < 0
                && path.indexOf(SUBJECT) >= 0 && path.indexOf(SUBJECT) == path.lastIndexOf(SUBJECT)
                && path.replace(SUBJECT, "").indexOf('{') < 0 && path.replace(SUBJECT, "").indexOf('}') < 0
                && Arrays.asList(path.split("/", -1)).contains("{subject}");
        if (!ok) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name) + " path", type.getName() + " (source " + name
                    + ") has a path that is not a relative path with exactly one {subject} segment, and no query or fragment");
        }
    }

    /** Adds the source to the {@code where} of a refusal raised by a check that does not know it. */
    private static void aboutSource(String name, Runnable check) {
        try {
            check.run();
        } catch (StartupRefusalException refusal) {
            throw DeclaredSourceRefusal.at(StrictYaml.shown(name), refusal);
        }
    }

    // ---- record route ----

    private Plan recordAdapter(Class<?> type, String name) {
        String where = type.getName();
        requireExposedRecord(type, where, name);
        String path = type.getAnnotation(DataPrismSource.class).path();
        requireSubjectPath(path, type, name);
        return new Plan(type, () -> {
            DeclaredSourceSettings settings = DeclaredSourceSettings.bind(environment, name);
            RestSource source = restSource(name, settings, path, outboundHeader());
            return restAdapter(source,
                    settings.clientBuilder("source " + name, null, source.correlationHeader()).build(), type);
        });
    }

    /** The settings and path are checked before this, which leaves the header name for RestSource to refuse. */
    private static RestSource restSource(String name, DeclaredSourceSettings settings, String path, String header) {
        try {
            return new RestSource(name, settings.baseUrl(), path, settings.timeout(), false, header);
        } catch (IllegalArgumentException e) {
            String prefix = "INVALID_CORRELATION_HEADER: ";
            if (e.getMessage() == null || !e.getMessage().startsWith(prefix)) {
                throw e;
            }
            throw DeclaredSourceRefusal.of("INVALID_CORRELATION_HEADER", OUTBOUND_HEADER_PROPERTY,
                    e.getMessage().substring(prefix.length()));
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static DataSourceAdapter<?> restAdapter(RestSource source, RestClient client, Class<?> type) {
        return new RestDataSourceAdapter(source, client, type);
    }

    // ---- interface route ----

    private Plan interfaceAdapter(Class<?> type, String name) {
        String where = type.getName();
        if (!type.getAnnotation(DataPrismSource.class).path().isEmpty()) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name), where + " (source " + name
                    + ") is an HTTP interface, so @DataPrismSource must not set a path");
        }
        List<Method> methods = Arrays.stream(type.getMethods()).filter(m -> !Modifier.isStatic(m.getModifiers())).toList();
        if (methods.size() != 1 || !Modifier.isAbstract(methods.get(0).getModifiers())) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name), where + " (source " + name
                    + ") must declare exactly one abstract exchange method and no default method");
        }
        Method method = methods.get(0);
        String at = where + "#" + method.getName();
        HttpExchange exchange = AnnotatedElementUtils.findMergedAnnotation(method, HttpExchange.class);
        if (exchange == null || !(exchange.method().equals("GET") || exchange.method().equals("POST"))) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name),
                    at + " (source " + name + ") must be a @GetExchange or @PostExchange method");
        }
        Class<?> model = method.getReturnType();
        if (!method.getGenericReturnType().equals(model)) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name),
                    at + " (source " + name + ") must return the record itself, not a wrapper");
        }
        requireExposedRecord(model, at, name);
        HttpExchange onType = AnnotatedElementUtils.findMergedAnnotation(type, HttpExchange.class);
        requireRelative(exchange.url(), at, name);
        List<String> headers = new ArrayList<>(Arrays.asList(exchange.headers()));
        if (onType != null) {
            requireRelative(onType.url(), where, name);
            headers.addAll(Arrays.asList(onType.headers()));
        }
        aboutSource(name, () -> StaticHeaders.checkStatic(at, headers));
        Argument argument = argumentOf(method, at, name);
        return new Plan(model, () -> interfaceAdapter(type, name, method, at, model, argument));
    }

    private DataSourceAdapter<?> interfaceAdapter(Class<?> type, String name, Method method, String at,
            Class<?> model, Argument argument) {
        String correlationHeader = outboundHeader();
        DeclaredSourceSettings settings = DeclaredSourceSettings.bind(environment, name);
        // Validates the optional correlation header exactly as the record route does.
        String header = restSource(name, settings, "/{subject}", correlationHeader).correlationHeader();
        SourceUriFactory uris = new SourceUriFactory(settings.baseUrl());
        OutboundHeaderGuard guard = settings.guard(at, argument.headerName(), header).within(uris.base())
                .binding(argument.binding());
        RestClient client = RestClient.builder().requestFactory(uris.sending(guard))
                .baseUrl(settings.baseUrl().toString()).build();
        Map<String, List<String>> fixed = probe(type, method, at, name, argument, header, settings.baseUrl());
        // Every call gets its own client whose guard watches that call's subject and correlation values.
        BiFunction<String, ExternalCorrelationId, Object> perCall = (subject, id) -> {
            RestClient.Builder call = client.mutate();
            // One value per call: the same string goes to the interceptor and to the guard (f-m207).
            String sent = id == null || header == null ? null : id.childTraceparent().orElseGet(id::value);
            if (sent != null) {
                call.requestInterceptor(new FixedCorrelationInterceptor(header, sent));
            }
            if (callCustomizer != null) {
                callCustomizer.accept(call);
            }
            return proxyOf(call.requestFactory(uris.sending(guard.forCall(subject, sent, fixed))).build(), type);
        };
        // Run again after a record body fails: if the fixed probe subject still passes, this subject was rejected.
        BooleanSupplier stillWorks = () -> {
            try {
                probe(type, method, at, name, argument, header, settings.baseUrl());
                return true;
            } catch (RuntimeException broken) {
                return false;
            }
        };
        return adapter(name, model, method, argument.fn(), perCall, stillWorks);
    }

    private static final String PROBE_SUBJECT = "probe-subject-3f9a1c";
    private static final String PROBE_CORRELATION = "ab12cd34ef56ab78cd90";

    /**
     * Drives one call through the {@link OutboundHeaderGuard} over a transport that never touches the network,
     * so a declaration whose final headers break the guard refuses at startup. A body record whose constructor
     * rejects the probe subject refuses too (fail closed).
     */
    private static Map<String, List<String>> probe(Class<?> type, Method method, String owner, String name,
            Argument argument, String correlationHeader, URI baseUrl) {
        String at = owner + " (source " + name + ")";
        String where = StrictYaml.shown(name);
        SourceUriFactory uris = new SourceUriFactory(baseUrl);
        Object arg;
        try {
            arg = argument.fn().apply(PROBE_SUBJECT);
        } catch (RuntimeException e) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, where + " @RequestBody constructor", at
                    + " cannot build its request body from a probe subject; its constructor must accept any String");
        }
        OutboundHeaderGuard guard = new OutboundHeaderGuard(at, new ProbeTransport(), argument.headerName(),
                correlationHeader, PROBE_SUBJECT, correlationHeader == null ? null : PROBE_CORRELATION)
                .within(uris.base()).binding(argument.binding()).recording();
        RestClient client = RestClient.builder().baseUrl(baseUrl.toString())
                .requestFactory(uris.sending(guard)).build();
        invokeProbe(probeProxy(client, type, at, where), method, arg, at, where);
        // The call above sent no correlation header, so what it recorded is the fixed value of every other header.
        Map<String, List<String>> fixed = Map.copyOf(guard.recordedHeaders());
        requireSubjectSentAsOneValue(argument.binding(), guard.recordedUri(), fixed, at, where);
        if (correlationHeader != null) {
            invokeProbe(proxyOf(client.mutate().requestInterceptor(
                    new FixedCorrelationInterceptor(correlationHeader, PROBE_CORRELATION)).build(), type),
                    method, arg, at, where);
        }
        return fixed;
    }

    /**
     * Refuses a declaration under which no subject, or a whole document, would reach the source, or under which
     * the request would not be what its {@code Content-Type} says. Any recorded value counts.
     */
    private static void requireSubjectSentAsOneValue(Binding binding, URI sent, Map<String, List<String>> headers,
            String at, String where) {
        if (binding instanceof Binding.Path && !inUrl(sent)) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, where + " @PathVariable", at
                    + " has a @PathVariable that reaches neither the path nor the query of its url");
        }
        if (binding instanceof Binding.StringBody && !isPlainText(headers.get("content-type"))) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, where + " @RequestBody Content-Type", at
                    + " sends a String @RequestBody that is not text/plain, so the subject would be the whole"
                    + " document; use a record body for JSON, or @RequestParam for form data, whose content type"
                    + " takes no charset parameter");
        }
        // Spring puts form parameters in the body only when the content type is exactly the bare form type.
        if (binding instanceof Binding.QueryOrForm && inUrl(sent) && values(headers).anyMatch(
                DeclaredSourcesRegistrar::isForm)) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, where + " @RequestParam Content-Type", at
                    + " declares a form but the subject would go in the URL; declare the content type once, as"
                    + " application/x-www-form-urlencoded with no parameter. Spring sends forms as UTF-8 without it");
        }
        if (binding instanceof Binding.RecordBody) {
            requireOneCharset(values(headers).toList(), at, where + " @RequestBody Content-Type");
        }
    }

    /** Jackson's converters read only the first value, and write US-ASCII as UTF-8 under its own label. */
    private static void requireOneCharset(List<String> contentTypes, String at, String where) {
        Set<Charset> charsets = new HashSet<>();
        boolean unreadable = false;
        for (String contentType : contentTypes) {
            try {
                charsets.add(Objects.requireNonNullElse(
                        MediaType.parseMediaType(contentType).getCharset(), StandardCharsets.UTF_8));
            } catch (InvalidMediaTypeException e) {
                // Not rethrown: its message repeats the value.
                unreadable = true;
            }
        }
        if (charsets.contains(StandardCharsets.US_ASCII)) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, where, at
                    + " labels its record body US-ASCII, but the body is written as UTF-8; remove the charset, and"
                    + " the bytes stay the same");
        }
        if (unreadable || charsets.size() > 1) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, where, at
                    + " has Content-Type values that disagree on the charset of its record body, or one that cannot"
                    + " be read; declare the content type once");
        }
    }

    /** A fragment is never sent, so only the path and the query count. */
    private static boolean inUrl(URI sent) {
        return (sent.getRawPath() + "?" + sent.getRawQuery()).contains(PROBE_SUBJECT);
    }

    private static Stream<String> values(Map<String, List<String>> headers) {
        return headers.getOrDefault("content-type", List.of()).stream();
    }

    private static boolean isForm(String contentType) {
        String type = contentType.split(";", 2)[0].trim();
        return type.equalsIgnoreCase(MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                || type.equalsIgnoreCase(MediaType.MULTIPART_FORM_DATA_VALUE);
    }

    private static boolean isPlainText(List<String> contentType) {
        return contentType != null && contentType.size() == 1
                && MediaType.TEXT_PLAIN.equalsTypeAndSubtype(MediaType.parseMediaType(contentType.get(0)));
    }

    private static void invokeProbe(Object proxy, Method method, Object arg, String at, String where) {
        try {
            method.setAccessible(true);
            method.invoke(proxy, arg);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof StartupRefusalException refusal) {
                // The guard does not know the source; where it names a part, that follows the source.
                String part = refusal.where();
                throw DeclaredSourceRefusal.at(part.isEmpty() ? where : where + " " + part, refusal);
            }
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, duringProbe(where, cause), at
                    + " could not be exercised by the startup probe ("
                    + (cause == null ? "unknown" : cause.getClass().getSimpleName()) + ")");
        } catch (IllegalAccessException e) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, duringProbe(where, e),
                    at + " is not callable by the startup probe");
        }
    }

    /** Building the proxy parses the declared media types, and Spring's refusal repeats the value. */
    private static Object probeProxy(RestClient client, Class<?> type, String at, String where) {
        try {
            return proxyOf(client, type);
        } catch (RuntimeException e) {
            throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, duringProbe(where, e), at
                    + " could not be exercised by the startup probe (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Only the exception's name: its message can repeat a configured value. An anonymous class has none. */
    private static String duringProbe(String where, Throwable failure) {
        String name = failure == null ? "" : failure.getClass().getSimpleName();
        return where + " startup probe" + (name.isEmpty() ? "" : " (" + StrictYaml.shown(name) + ")");
    }

    private static Object proxyOf(RestClient client, Class<?> type) {
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(type);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static DataSourceAdapter<?> adapter(String name, Class<?> model, Method method,
            Function<String, Object> argument, BiFunction<String, ExternalCorrelationId, Object> perCall,
            BooleanSupplier stillWorks) {
        return new HttpInterfaceDataSourceAdapter(name, model, method, argument, perCall, stillWorks);
    }

    /**
     * How the subject id becomes the method's one argument, how it is bound, and the header that carries it,
     * if any.
     */
    private record Argument(Function<String, Object> fn, Binding binding, String headerName) {

        private Argument {
            Objects.requireNonNull(binding, "binding");
        }
    }

    private static final List<Class<? extends Annotation>> BINDINGS = List.of(
            RequestHeader.class, RequestBody.class, PathVariable.class, RequestParam.class,
            RequestPart.class,
            CookieValue.class,
            RequestAttribute.class);

    /** Any other shape is refused. */
    private static Argument argumentOf(Method method, String at, String name) {
        Parameter[] parameters = method.getParameters();
        if (parameters.length != 1) {
            throw refusedShape(at, name, "must take exactly one parameter, the subject id");
        }
        Parameter parameter = parameters[0];
        if (BINDINGS.stream().filter(binding -> AnnotatedElementUtils.hasAnnotation(parameter, binding)).count() > 1) {
            throw refusedShape(at, name, "has a parameter with more than one Spring binding annotation");
        }
        Class<?> type = parameter.getType();
        boolean body = AnnotatedElementUtils.hasAnnotation(parameter, RequestBody.class);
        if (type == String.class) {
            boolean headerParam = AnnotatedElementUtils.hasAnnotation(parameter, RequestHeader.class);
            if (!headerParam && (body || AnnotatedElementUtils.hasAnnotation(parameter, PathVariable.class)
                    || AnnotatedElementUtils.hasAnnotation(parameter, RequestParam.class))) {
                Binding binding = body ? new Binding.StringBody()
                        : AnnotatedElementUtils.hasAnnotation(parameter, PathVariable.class) ? new Binding.Path()
                        : new Binding.QueryOrForm();
                return new Argument(subject -> subject, binding, null);
            }
            if (headerParam) {
                MergedAnnotation<RequestHeader> header =
                        MergedAnnotations.from(parameter).get(RequestHeader.class);
                String headerName = header.getString("name");
                String resolved = headerName.isEmpty() ? parameter.getName() : headerName;
                aboutSource(name, () -> StaticHeaders.checkSubjectHeaderName(at, resolved));
                return new Argument(subject -> subject, new Binding.Header(), resolved);
            }
            throw refusedShape(at, name, "has a String parameter without @PathVariable, @RequestParam,"
                    + " @RequestHeader or @RequestBody");
        }
        if (type.isRecord() && body) {
            var components = type.getRecordComponents();
            if (components.length != 1 || components[0].getType() != String.class) {
                throw refusedShape(at, name, "has a record body that does not have exactly one String component");
            }
            try {
                Constructor<?> canonical = type.getDeclaredConstructor(String.class);
                canonical.setAccessible(true);
                return new Argument(subject -> {
                    try {
                        return canonical.newInstance(subject);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException("could not build the request body for source " + name, e);
                    }
                }, new Binding.RecordBody(), null);
            } catch (NoSuchMethodException e) {
                throw refusedShape(at, name, "has a record body without a canonical constructor");
            }
        }
        throw refusedShape(at, name, "has a parameter of a type that is not allowed for the subject id");
    }

    private static StartupRefusalException refusedShape(String at, String name, String what) {
        return DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name),
                at + " (source " + name + ") " + what);
    }

    /** Refuses a declared name that another adapter, configured or hand-written, also answers to. */
    static final class NameClashGuard implements SmartInitializingSingleton, BeanFactoryAware {

        private final Set<String> declared;
        private BeanFactory beanFactory;

        NameClashGuard(Set<String> declared) {
            this.declared = declared;
        }

        @Override
        public void setBeanFactory(BeanFactory beanFactory) {
            this.beanFactory = beanFactory;
        }

        @Override
        public void afterSingletonsInstantiated() {
            if (!(beanFactory instanceof ListableBeanFactory listable)) {
                return;
            }
            Map<String, Integer> seen = new TreeMap<>();
            for (DataSourceAdapter<?> adapter : listable.getBeansOfType(DataSourceAdapter.class).values()) {
                seen.merge(adapter.sourceName(), 1, Integer::sum);
            }
            for (String name : declared) {
                if (seen.getOrDefault(name, 0) > 1) {
                    throw DeclaredSourceRefusal.of(INVALID_DECLARED_SOURCE, StrictYaml.shown(name), "source " + name
                            + " is declared with @DataPrismSource and also answered by another adapter,"
                            + " a configured JSON source or a hand-written one");
                }
            }
        }
    }
}
