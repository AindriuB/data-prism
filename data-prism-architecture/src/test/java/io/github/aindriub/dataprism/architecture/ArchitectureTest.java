package io.github.aindriub.dataprism.architecture;

import io.modelcontextprotocol.json.McpJsonMapper;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.TSFBuilder;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.cfg.MapperBuilder;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.EvaluationResult;
import io.github.aindriub.dataprism.audit.fixture.AuditDependsOnMcpFixture;
import io.github.aindriub.dataprism.mapper.fixture.BuildOnlyMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.BuilderMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.ConstructorMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.ContextLookupObtainedMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.InjectedObtainedMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.JsonFactoryFixture;
import io.github.aindriub.dataprism.mapper.fixture.YamlReaderWritesFixture;
import io.github.aindriub.dataprism.mapper.fixture.ProviderInjectedObtainedMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.PublicMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.SharedObtainedMapperFixture;
import io.github.aindriub.dataprism.mapper.fixture.RebuildMapperFixture;
import io.github.aindriub.dataprism.hazelcast.ScopeIdentityIndex;
import io.github.aindriub.dataprism.oversight.ApprovalStore;
import io.github.aindriub.dataprism.oversight.fixture.OversightDependsOnMcpFixture;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtCallerContextExtractor;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * The boundaries, enforced rather than described.
 *
 * <p>This module carries no production code of its own. It exists so these
 * rules have somewhere to see the whole graph from: {@link #CLASSES} is
 * built from every other module named in the root {@code pom.xml} that has
 * main code — including {@code data-prism-connectors-rest}, {@code
 * data-prism-hazelcast}, {@code data-prism-spring-boot-autoconfigure} and
 * {@code data-prism-server}, none of which were on the classpath of the
 * module these rules used to live in. {@link ArchitectureCoverageTest}
 * checks that this stays true; see {@link ModuleGraph}'s javadoc for why the
 * import reads each module's {@code target/classes} directly rather than
 * relying on a classpath assembled from Maven dependencies.
 */
class ArchitectureTest {

    private static JavaClasses CLASSES;

    @BeforeAll
    static void importWholeGraph() throws IOException {
        Path repositoryRoot = ModuleGraph.repositoryRoot();
        List<String> modules = ModuleGraph.declaredModules(repositoryRoot.resolve("pom.xml"));
        CLASSES = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPaths(ModuleGraph.mainClassesDirectories(repositoryRoot, modules));
    }

    /**
     * Two mappers write output and no more: {@code SourceTree} reads source
     * objects on the trusted side and never serialises, {@code
     * DataPrismObjectMapper} writes everything a model sees. A third would be
     * a route from source data to the transport that never passes through the
     * privacy engine, and it would look completely normal in review.
     *
     * <p>The allowlist also names {@code RestSources}, which builds a YAML
     * mapper ({@code YAMLMapper.builder()}) to read the source-definitions file
     * once at startup. It never sees a source record: it reads a file the
     * operator wrote before the process started, and none of its output reaches
     * a transport. The other configuration readers ({@code SecurityPolicy},
     * {@code PrivacyProfiles}, {@code ModelDescriptors}, {@code
     * VocabularyRegistry}) parse through {@code core.model.StrictYaml} and
     * build no mapper, so they are deliberately not listed.
     *
     * <p>Jackson 3 mappers are immutable and built from a builder, so a rule
     * that matched only {@code ObjectMapper} constructors would no longer see
     * most of them. This rule matches every way a mapper comes into being: a
     * constructor of {@code ObjectMapper} or a subtype, a static {@code
     * builder(..)} on one, {@code build()} on a {@code MapperBuilder} or a
     * subtype, and {@code ObjectMapper#rebuild()}, which derives a new mapper
     * from an existing one. The last matters because a reconfigured copy of
     * data-prism's own mapper is exactly as much a second mapper as a fresh one.
     * It is checked against negative fixtures below, so it cannot quietly go
     * blind to one of the four.
     */
    private static final ArchRule ONLY_DESIGNATED_CLASSES_CREATE_MAPPERS = noClasses()
            .that().resideInAPackage("io.github.aindriub.dataprism..")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.mcp.DataPrismObjectMapper")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.core.engine.SourceTree")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.connectors.rest.RestSources")
            // Rebuilds a client's mapper to read numbers exactly; designatedYamlReadersDoNotWrite holds it to reading.
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.connectors.rest.ExactJsonBodies")
            .should().callConstructorWhere(constructsAMapper())
            .orShould().callMethodWhere(callsAMapperBuilderFactory())
            .orShould().callMethodWhere(buildsAMapper())
            .orShould().callMethodWhere(rebuildsAMapper())
            .orShould().callMethodWhere(obtainsAStaticMapper())
            .because("output is serialised by one mapper, which is what makes the engine unbypassable");

    @Test
    void onlyDesignatedClassesCreateMappers() {
        ONLY_DESIGNATED_CLASSES_CREATE_MAPPERS.check(CLASSES);
    }

    /** A class outside the allowlist that builds a mapper is reported, whichever way it does it. */
    @Test
    void mapperRuleCatchesAConstructor() {
        assertMapperViolation(ConstructorMapperFixture.class, "ObjectMapper.<init>");
    }

    @Test
    void mapperRuleCatchesABuilder() {
        assertMapperViolation(BuilderMapperFixture.class, "JsonMapper.builder");
    }

    @Test
    void mapperRuleCatchesBuildOnAPassedInBuilder() {
        assertMapperViolation(BuildOnlyMapperFixture.class, "MapperBuilder.build");
    }

    @Test
    void mapperRuleCatchesARebuiltMapper() {
        assertMapperViolation(RebuildMapperFixture.class, "ObjectMapper.rebuild");
    }

    private static void assertMapperViolation(Class<?> fixtureClass, String call) {
        EvaluationResult result = ONLY_DESIGNATED_CLASSES_CREATE_MAPPERS
                .evaluate(new ClassFileImporter().importClasses(fixtureClass));
        org.assertj.core.api.Assertions.assertThat(result.hasViolation()).isTrue();
        org.assertj.core.api.Assertions.assertThat(String.join("\n", result.getFailureReport().getDetails()))
                .contains(fixtureClass.getName())
                .contains(call);
    }

    private static DescribedPredicate<JavaConstructorCall> constructsAMapper() {
        return DescribedPredicate.describe("call a constructor of ObjectMapper or a subtype",
                call -> call.getTargetOwner().isAssignableTo(ObjectMapper.class));
    }

    private static DescribedPredicate<JavaMethodCall> callsAMapperBuilderFactory() {
        return DescribedPredicate.describe("call a static builder(..) on ObjectMapper or a subtype", call ->
                call.getTarget().getName().equals("builder")
                        && call.getTargetOwner().isAssignableTo(ObjectMapper.class));
    }

    private static DescribedPredicate<JavaMethodCall> buildsAMapper() {
        return DescribedPredicate.describe("call build() on a MapperBuilder or a subtype", call ->
                call.getTarget().getName().equals("build")
                        && call.getTargetOwner().isAssignableTo(MapperBuilder.class));
    }

    private static DescribedPredicate<JavaMethodCall> rebuildsAMapper() {
        return DescribedPredicate.describe("call ObjectMapper#rebuild()", call ->
                call.getTarget().getName().equals("rebuild")
                        && call.getTargetOwner().isAssignableTo(ObjectMapper.class));
    }

    /**
     * A mapper that is obtained rather than constructed is as much a second mapper as a built one.
     * {@code JsonMapper.shared()} hands out a process-wide instance with Jackson's defaults, and
     * any similar static accessor does the same. This matches every static method on an {@code
     * ObjectMapper} subtype that returns an {@code ObjectMapper} subtype ({@code shared()} is the
     * one that exists today; {@code builder(..)} returns a builder and is matched separately).
     */
    private static DescribedPredicate<JavaMethodCall> obtainsAStaticMapper() {
        return DescribedPredicate.describe("call a static accessor that returns an ObjectMapper", call ->
                call.getTargetOwner().isAssignableTo(ObjectMapper.class)
                        && call.getTarget().resolveMember()
                        .map(method -> method.getModifiers().contains(JavaModifier.STATIC)
                                && method.getRawReturnType().isAssignableTo(ObjectMapper.class))
                        .orElse(false));
    }

    @Test
    void mapperRuleCatchesASharedMapper() {
        assertMapperViolation(SharedObtainedMapperFixture.class, "JsonMapper.shared");
    }

    /**
     * A data-prism class managed by Spring must not take Spring Boot's auto-configured mapper:
     * that bean is configured by the application and the Boot properties, not by the engine, so
     * using it would write output the engine does not govern. "Managed by Spring" is deliberately
     * broad: any class that depends on {@code org.springframework..}, by annotation, interface,
     * {@code ApplicationContext}, {@code BeanFactory} or {@code ObjectProvider}. An unannotated
     * initializer or post-processor registered through {@code spring.factories} can look the
     * mapper up with {@code getBean(JsonMapper.class)}, so annotations alone are not enough.
     * Any dependency on an {@code ObjectMapper} subtype counts, including a type
     * argument such as {@code ObjectProvider<JsonMapper>}.
     */
    private static final ArchRule SPRING_MANAGED_CLASSES_DO_NOT_INJECT_A_MAPPER = noClasses()
            .that().resideInAPackage("io.github.aindriub.dataprism..")
            .and(isManagedBySpring())
            // OD-379-6: the exact reader copies the reading settings of the client's own mapper and writes nothing.
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.connectors.rest.ExactJsonBodies")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.connectors.rest.ExactJsonBodies$Reader")
            .should().dependOnClassesThat(JavaClass.Predicates.assignableTo(ObjectMapper.class))
            .because("the auto-configured mapper is not the engine's mapper");

    @Test
    void springManagedClassesDoNotInjectAMapper() {
        SPRING_MANAGED_CLASSES_DO_NOT_INJECT_A_MAPPER.check(CLASSES);
    }

    @Test
    void injectionRuleCatchesAnInjectedMapper() {
        assertInjectionViolation(InjectedObtainedMapperFixture.class, "JsonMapper");
    }

    @Test
    void injectionRuleCatchesAnUnannotatedContextLookup() {
        assertInjectionViolation(ContextLookupObtainedMapperFixture.class, "JsonMapper");
    }

    @Test
    void injectionRuleCatchesAMapperProvider() {
        assertInjectionViolation(ProviderInjectedObtainedMapperFixture.class, "ObjectMapper");
    }

    private static void assertInjectionViolation(Class<?> fixtureClass, String type) {
        EvaluationResult result = SPRING_MANAGED_CLASSES_DO_NOT_INJECT_A_MAPPER
                .evaluate(new ClassFileImporter().importClasses(fixtureClass));
        org.assertj.core.api.Assertions.assertThat(result.hasViolation()).isTrue();
        org.assertj.core.api.Assertions.assertThat(String.join("\n", result.getFailureReport().getDetails()))
                .contains(fixtureClass.getName())
                .contains(type);
    }

    private static DescribedPredicate<JavaClass> isManagedBySpring() {
        return DescribedPredicate.describe("depends on Spring", javaClass ->
                javaClass.getDirectDependenciesFromSelf().stream()
                        .anyMatch(dependency -> dependency.getTargetClass().getPackageName()
                                .startsWith("org.springframework")));
    }

    /**
     * No public or protected member of a public data-prism class may expose a mapper, a mapper
     * builder or an object writer in its signature or type. An adapter author can bring a mapper
     * of their own but must never be able to obtain or substitute data-prism's. Generic type
     * arguments count ({@code Supplier<ObjectMapper>} exposes one), and the check is by
     * assignability, so a {@code JsonMapper} is caught as an {@code ObjectMapper}. The MCP SDK's
     * {@code McpJsonMapper} is included because {@code JacksonMcpJsonMapper#getJsonMapper()}
     * hands the wrapped mapper back.
     */
    private static final ArchRule NO_PUBLIC_API_EXPOSES_AN_OBJECT_MAPPER = classes()
            .that().resideInAPackage("io.github.aindriub.dataprism..")
            .and().arePublic()
            .should(notExposeAMapper())
            .because("data-prism's mapper must not be reachable from, or replaceable through, public API");

    @Test
    void noPublicApiExposesAnObjectMapper() {
        NO_PUBLIC_API_EXPOSES_AN_OBJECT_MAPPER.check(CLASSES);
    }

    @Test
    void publicApiRuleCatchesAPublicMapper() {
        EvaluationResult result = NO_PUBLIC_API_EXPOSES_AN_OBJECT_MAPPER
                .evaluate(new ClassFileImporter().importClasses(PublicMapperFixture.class));
        org.assertj.core.api.Assertions.assertThat(result.hasViolation()).isTrue();
        org.assertj.core.api.Assertions.assertThat(String.join("\n", result.getFailureReport().getDetails()))
                .contains(PublicMapperFixture.class.getName())
                .contains("exposedMapper")
                .contains("exposedProvider")
                .contains("exposedParameter")
                .contains("exposedBuilder")
                .contains("exposedWriter")
                .contains("exposedMcpMapper")
                .contains("exposedField")
                .contains("PublicMapperFixture.<init>")
                .doesNotContain("hiddenMapper");
    }

    private static ArchCondition<JavaClass> notExposeAMapper() {
        return new ArchCondition<>("not expose an ObjectMapper, MapperBuilder, ObjectWriter or McpJsonMapper") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                javaClass.getMethods().forEach(method -> {
                    if (isExposed(method) && (involvesAMapper(method.getReturnType().getAllInvolvedRawTypes())
                            || method.getParameterTypes().stream()
                            .anyMatch(type -> involvesAMapper(type.getAllInvolvedRawTypes())))) {
                        events.add(SimpleConditionEvent.violated(method,
                                method.getFullName() + " exposes a mapper type in its signature"));
                    }
                });
                javaClass.getConstructors().forEach(constructor -> {
                    if (isExposed(constructor) && constructor.getParameterTypes().stream()
                            .anyMatch(type -> involvesAMapper(type.getAllInvolvedRawTypes()))) {
                        events.add(SimpleConditionEvent.violated(constructor,
                                constructor.getFullName() + " accepts a mapper type"));
                    }
                });
                javaClass.getFields().forEach(field -> {
                    if (isExposed(field) && involvesAMapper(field.getType().getAllInvolvedRawTypes())) {
                        events.add(SimpleConditionEvent.violated(field,
                                field.getFullName() + " is a field of a mapper type"));
                    }
                });
            }
        };
    }

    private static boolean isExposed(JavaMember member) {
        return member.getModifiers().contains(JavaModifier.PUBLIC)
                || member.getModifiers().contains(JavaModifier.PROTECTED);
    }

    private static boolean involvesAMapper(Set<JavaClass> rawTypes) {
        return rawTypes.stream().anyMatch(type -> type.isAssignableTo(ObjectMapper.class)
                || type.isAssignableTo(MapperBuilder.class) || type.isAssignableTo(ObjectWriter.class)
                || type.isAssignableTo(McpJsonMapper.class));
    }

    /**
     * Streaming JSON factories and generators are how JSON bytes come into being below the
     * mapper. Five classes may build one: the mapper class itself, the audit renderer, the
     * checkpoint writer, the JWT discovery-metadata reader and {@code core.model.StrictYaml}
     * (the last two build a factory to parse and write nothing; {@code
     * designatedYamlReadersDoNotWrite} holds {@code StrictYaml} to that). Anywhere else, a factory or generator is a way
     * to produce JSON that no audited writer governs. Matches constructing a factory or generator
     * subtype, the static {@code builder(..)} factories, {@code build()} on a {@code TSFBuilder},
     * {@code rebuild()} and {@code copy()} of a factory, and {@code createGenerator*} on a factory,
     * mapper or writer. Merely obtaining a mapper's factory ({@code ObjectMapper#tokenStreamFactory()},
     * which {@code OutboundCorrelationHeader} uses to read) is not matched: everything useful done
     * with it is, and that call is already limited to mappers that passed the creation rule.
     */
    private static final ArchRule ONLY_DESIGNATED_CLASSES_CONSTRUCT_JSON_FACTORIES = noClasses()
            .that().resideInAPackage("io.github.aindriub.dataprism..")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.mcp.DataPrismObjectMapper")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.audit.format.AuditJsonRenderer")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.audit.AuditCheckpoint")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport")
            .and().doNotHaveFullyQualifiedName("io.github.aindriub.dataprism.core.model.StrictYaml")
            .should().callConstructorWhere(constructsAFactoryOrGenerator())
            .orShould().callMethodWhere(obtainsAFactoryOrGenerator())
            .because("JSON bytes are produced only in audited places");

    @Test
    void onlyDesignatedClassesConstructJsonFactories() {
        ONLY_DESIGNATED_CLASSES_CONSTRUCT_JSON_FACTORIES.check(CLASSES);
    }

    @Test
    void jsonFactoryRuleCatchesFactoryConstructionAndGeneration() {
        EvaluationResult result = ONLY_DESIGNATED_CLASSES_CONSTRUCT_JSON_FACTORIES
                .evaluate(new ClassFileImporter().importClasses(JsonFactoryFixture.class));
        org.assertj.core.api.Assertions.assertThat(result.hasViolation()).isTrue();
        org.assertj.core.api.Assertions.assertThat(String.join("\n", result.getFailureReport().getDetails()))
                .contains(JsonFactoryFixture.class.getName())
                .contains("JsonFactory.<init>")
                .contains("JsonFactory.builder")
                .contains("JsonFactoryBuilder.build")
                .contains("JsonFactory.createGenerator")
                .contains("JsonFactory.rebuild")
                .contains("JsonMapper.createGenerator")
                .contains("ObjectWriter.createGenerator");
    }

    private static DescribedPredicate<JavaConstructorCall> constructsAFactoryOrGenerator() {
        return DescribedPredicate.describe("call a constructor of a TokenStreamFactory or JsonGenerator subtype",
                call -> call.getTargetOwner().isAssignableTo(TokenStreamFactory.class)
                        || call.getTargetOwner().isAssignableTo(JsonGenerator.class));
    }

    private static DescribedPredicate<JavaMethodCall> obtainsAFactoryOrGenerator() {
        return DescribedPredicate.describe("create or derive a streaming JSON factory or generator", call -> {
            String name = call.getTarget().getName();
            var owner = call.getTargetOwner();
            return (owner.isAssignableTo(TokenStreamFactory.class)
                    && (name.startsWith("builder") || name.equals("rebuild") || name.equals("copy")
                    || name.startsWith("createGenerator")))
                    || (owner.isAssignableTo(TSFBuilder.class) && name.equals("build"))
                    || ((owner.isAssignableTo(ObjectMapper.class) || owner.isAssignableTo(ObjectWriter.class))
                    && name.startsWith("createGenerator"));
        });
    }

    /**
     * The allowlists above only hold "a YAML configuration reader is not a
     * route from source data to transport" for as long as these two classes
     * actually only read: {@code RestSources}, which owns a YAML mapper, and
     * {@code StrictYaml}, which owns a YAML factory. Nothing else stops a later
     * edit from also calling {@code mapper.writeValue(...)} or {@code
     * factory.createGenerator(...)}: the creation rules stay silent, because
     * they are not about what the instance is used for once built. This rule
     * is: neither class may call any {@code ObjectMapper#write*} or {@code
     * ObjectMapper#writer*} method, nor create or derive a generator
     * ({@code createGenerator*} on a factory, mapper or writer), nor
     * construct a {@code JsonGenerator}.
     */
    private static final Set<String> DESIGNATED_YAML_READERS = Set.of(
            // The exact reader of configured JSON bodies, and the converter it makes: both only read.
            "io.github.aindriub.dataprism.connectors.rest.ExactJsonBodies",
            "io.github.aindriub.dataprism.connectors.rest.ExactJsonBodies$Reader",
            "io.github.aindriub.dataprism.connectors.rest.RestSources",
            "io.github.aindriub.dataprism.core.model.StrictYaml");

    private static ArchRule yamlReadersDoNotWrite(Set<String> readers) {
        return noClasses()
                .that(DescribedPredicate.describe("is one of the designated YAML readers",
                        (JavaClass javaClass) -> readers.contains(javaClass.getFullName())))
                .should().callMethodWhere(callsAMapperWriteMethod())
                .orShould().callMethodWhere(callsAGeneratorFactoryMethod())
                .orShould().callConstructorWhere(constructsAGenerator());
    }

    @Test
    void designatedYamlReadersDoNotWrite() {
        yamlReadersDoNotWrite(DESIGNATED_YAML_READERS).check(CLASSES);
    }

    /** A parse-only class that starts writing, by mapper or by generator, is reported. */
    @Test
    void yamlReaderRuleCatchesAParseOnlyClassThatStartsWriting() {
        EvaluationResult result = yamlReadersDoNotWrite(Set.of(YamlReaderWritesFixture.class.getName()))
                .evaluate(new ClassFileImporter().importClasses(YamlReaderWritesFixture.class));
        org.assertj.core.api.Assertions.assertThat(result.hasViolation()).isTrue();
        org.assertj.core.api.Assertions.assertThat(String.join("\n", result.getFailureReport().getDetails()))
                .contains("ObjectMapper.writeValueAsString")
                .contains("ObjectMapper.writer")
                .contains("YAMLFactory.createGenerator")
                .contains("ObjectWriter.createGenerator");
    }

    private static DescribedPredicate<JavaMethodCall> callsAMapperWriteMethod() {
        return DescribedPredicate.describe("call ObjectMapper#write* or ObjectMapper#writer*", call ->
                call.getTargetOwner().isAssignableTo(ObjectMapper.class)
                        && (call.getTarget().getName().startsWith("write")
                        || call.getTarget().getName().startsWith("writer")));
    }

    private static DescribedPredicate<JavaMethodCall> callsAGeneratorFactoryMethod() {
        return DescribedPredicate.describe("call createGenerator* on a factory, mapper or writer", call ->
                call.getTarget().getName().startsWith("createGenerator")
                        && (call.getTargetOwner().isAssignableTo(TokenStreamFactory.class)
                        || call.getTargetOwner().isAssignableTo(ObjectMapper.class)
                        || call.getTargetOwner().isAssignableTo(ObjectWriter.class)));
    }

    private static DescribedPredicate<JavaConstructorCall> constructsAGenerator() {
        return DescribedPredicate.describe("call a constructor of a JsonGenerator subtype",
                call -> call.getTargetOwner().isAssignableTo(JsonGenerator.class));
    }

    /**
     * Dependencies point inward. Core must not know what is built on top of it.
     * {@code audit} and {@code oversight} live in {@code data-prism-core} but
     * sit outside the {@code ..core..} package, so they are named as subjects
     * explicitly and held to the same direction. No allow-list: a scan of the
     * bytecode at the base commit found no violations.
     */
    private static final ArchRule CORE_DOES_NOT_DEPEND_ON_OUTER_LAYERS = noClasses()
            .that().resideInAnyPackage("..dataprism.core..", "..dataprism.audit..", "..dataprism.oversight..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..dataprism.mcp..", "..dataprism.orchestration..",
                    "..dataprism.example..", "..dataprism.pseudonymisation..");

    @Test
    void coreDoesNotDependOnOuterLayers() {
        CORE_DOES_NOT_DEPEND_ON_OUTER_LAYERS.check(CLASSES);
    }

    @Test
    void outerLayerRuleCatchesAuditDependingOnMcp() {
        assertViolationNaming(AuditDependsOnMcpFixture.class);
    }

    @Test
    void outerLayerRuleCatchesOversightDependingOnMcp() {
        assertViolationNaming(OversightDependsOnMcpFixture.class);
    }

    /**
     * Asserts on the violation itself, not on {@code check} throwing: a rule
     * that matched no subject also fails {@code check}, which would pass these
     * tests even with the package dropped from the subjects.
     */
    private static void assertViolationNaming(Class<?> fixtureClass) {
        EvaluationResult result = CORE_DOES_NOT_DEPEND_ON_OUTER_LAYERS
                .evaluate(new ClassFileImporter().importClasses(fixtureClass));
        org.assertj.core.api.Assertions.assertThat(result.hasViolation()).isTrue();
        org.assertj.core.api.Assertions.assertThat(String.join("\n", result.getFailureReport().getDetails()))
                .contains(fixtureClass.getName())
                .contains("dataprism.mcp.CorrelationRequirement");
    }

    /** The annotation library is what applications take on. It stays standalone. */
    private static final ArchRule ANNOTATIONS_DEPEND_ON_NOTHING = noClasses()
            .that().resideInAPackage("..dataprism.annotations..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..dataprism.core..", "..dataprism.mcp..",
                    "..dataprism.orchestration..", "..dataprism.validation..",
                    "..dataprism.audit..", "..dataprism.pseudonymisation..");

    @Test
    void annotationsDependOnNothing() {
        ANNOTATIONS_DEPEND_ON_NOTHING.check(CLASSES);
    }

    /**
     * MCP talks to the orchestrator, never to a source. The connector modules are
     * leaves that nothing imports, which is what makes it impossible for the tool
     * layer to reach a source system directly rather than merely impolite.
     */
    private static final ArchRule MCP_DOES_NOT_REACH_SOURCES = noClasses()
            .that().resideInAPackage("..dataprism.mcp..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..dataprism.connectors..", "..dataprism.example..")
            .allowEmptyShould(true);

    @Test
    void mcpDoesNotReachSources() {
        MCP_DOES_NOT_REACH_SOURCES.check(CLASSES);
    }

    /**
     * The orchestrator decides which sources to call and knows none of them. It
     * sees {@code DataSourceAdapter} from core; the implementations are wired in
     * at assembly. Without this the fan-out would slowly acquire knowledge of
     * HTTP, and the next transport would have to be threaded through it.
     */
    private static final ArchRule ORCHESTRATION_DOES_NOT_REACH_CONNECTORS = noClasses()
            .that().resideInAPackage("..dataprism.orchestration..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..dataprism.connectors..", "..dataprism.example..");

    @Test
    void orchestrationDoesNotReachConnectors() {
        ORCHESTRATION_DOES_NOT_REACH_CONNECTORS.check(CLASSES);
    }

    /** Nothing in the platform depends on a connector; the example wires them. */
    private static final ArchRule CONNECTORS_ARE_LEAVES = noClasses()
            .that().resideInAPackage("io.github.aindriub.dataprism..")
            .and().resideOutsideOfPackages("..dataprism.connectors..", "..dataprism.example..")
            .should().dependOnClassesThat().resideInAPackage("..dataprism.connectors..");

    @Test
    void connectorsAreLeaves() {
        CONNECTORS_ARE_LEAVES.check(CLASSES);
    }

    /** Nothing depends on the example, including the example's own libraries. */
    private static final ArchRule NOTHING_DEPENDS_ON_THE_EXAMPLE = noClasses()
            .that().resideOutsideOfPackage("..dataprism.example..")
            .should().dependOnClassesThat().resideInAPackage("..dataprism.example..")
            .allowEmptyShould(true);

    @Test
    void nothingDependsOnTheExample() {
        NOTHING_DEPENDS_ON_THE_EXAMPLE.check(CLASSES);
    }

    /**
     * Determinism without the cache is a hard requirement: the same subject must
     * resolve identically on a cold JVM with Hazelcast down. Anything random or
     * clock-dependent in this package would break that silently, and only under
     * the conditions nobody tests.
     */
    private static final ArchRule PSEUDONYMISATION_IS_DETERMINISTIC = noClasses()
            .that().resideInAPackage("..dataprism.pseudonymisation..")
            .should().accessClassesThat()
            .haveFullyQualifiedName("java.util.Random")
            .orShould().accessClassesThat().haveFullyQualifiedName("java.security.SecureRandom")
            .orShould().callMethod(java.util.UUID.class, "randomUUID")
            .orShould().callMethod(java.lang.System.class, "currentTimeMillis")
            .orShould().callMethod(java.time.Instant.class, "now")
            .allowEmptyShould(false);

    @Test
    void pseudonymisationIsDeterministic() {
        PSEUDONYMISATION_IS_DETERMINISTIC.check(CLASSES);
    }

    /**
     * Scrubbing works on a Jackson data tree. Mutating source objects would both
     * bypass record invariants and make the boundary depend on their shape.
     */
    private static final ArchRule PRIVACY_MODULES_DO_NOT_MUTATE_OBJECT_GRAPHS_REFLECTIVELY = noClasses()
            .that().resideInAnyPackage("..dataprism.core..", "..dataprism.pseudonymisation..",
                    "..dataprism.validation..", "..dataprism.orchestration..")
            .should().accessClassesThat().haveFullyQualifiedName("sun.misc.Unsafe")
            .orShould().callMethodWhere(reflectiveFieldMutation())
            .orShould().callMethodWhere(methodHandleFieldAccess())
            .allowEmptyShould(false);

    @Test
    void privacyModulesDoNotMutateObjectGraphsReflectively() {
        PRIVACY_MODULES_DO_NOT_MUTATE_OBJECT_GRAPHS_REFLECTIVELY.check(CLASSES);
    }

    private static DescribedPredicate<JavaMethodCall> reflectiveFieldMutation() {
        return DescribedPredicate.describe("call Field#set* or setAccessible", call -> {
            String owner = call.getTarget().getOwner().getFullName();
            String name = call.getTarget().getName();
            return (owner.equals("java.lang.reflect.Field") && name.startsWith("set"))
                    || (owner.startsWith("java.lang.reflect.") && name.equals("setAccessible"));
        });
    }

    private static DescribedPredicate<JavaMethodCall> methodHandleFieldAccess() {
        return methodHandleFieldAccess(SOURCE_RECORD_WALKER);
    }

    /** Whether {@code type} is {@code outer} or declared inside it; a top-level class merely named with a $ is not. */
    private static boolean isOrNestedIn(JavaClass type, String outer) {
        for (JavaClass c = type; c != null; c = c.getEnclosingClass().orElse(null)) {
            if (c.getFullName().equals(outer)) {
                return true;
            }
        }
        return false;
    }

    static final String SOURCE_RECORD_WALKER = "io.github.aindriub.dataprism.core.engine.SourceRecordWalker";

    /** As above; {@code reader} alone may call the read-only {@code unreflectGetter} (task 288 reads record fields). */
    static DescribedPredicate<JavaMethodCall> methodHandleFieldAccess(String reader) {
        return DescribedPredicate.describe("use MethodHandles or VarHandle field access", call -> {
            String owner = call.getTarget().getOwner().getFullName();
            String name = call.getTarget().getName();
            return owner.equals("java.lang.invoke.VarHandle")
                    || (owner.equals("java.lang.invoke.MethodHandles$Lookup")
                    && (name.equals("findGetter") || name.equals("findSetter")
                    || name.equals("findStaticGetter") || name.equals("findStaticSetter")
                    || name.equals("findVarHandle") || name.equals("findStaticVarHandle")
                    || (name.equals("unreflectGetter") && !isOrNestedIn(call.getOriginOwner(), reader))
                    || name.equals("unreflectSetter")
                    || name.equals("unreflectVarHandle")));
        });
    }

    /**
     * {@code data-prism-security} is authorisation and scope resolution, usable
     * from any transport — it must work identically whether stdio or the HTTP
     * resource server calls it. Depending on MCP, the orchestrator, a connector
     * or the example would make it impossible to reuse from a transport that
     * is not this one.
     */
    private static final ArchRule SECURITY_DOES_NOT_DEPEND_ON_OUTER_LAYERS = noClasses()
            .that().resideInAPackage("..dataprism.security..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..dataprism.mcp..", "..dataprism.orchestration..",
                    "..dataprism.connectors..", "..dataprism.example..");

    @Test
    void securityDoesNotDependOnOuterLayers() {
        SECURITY_DOES_NOT_DEPEND_ON_OUTER_LAYERS.check(CLASSES);
    }

    /**
     * Spring Security is for turning a verified JWT into an {@code
     * AuthenticatedCaller} at an HTTP resource server's edge. Nothing else —
     * least of all {@code data-prism-security}, which is meant to work the
     * same way regardless of which web framework, or none, sits in front of
     * it — may depend on it.
     *
     * <p>Two packages are exempt because there are two such edges: {@code
     * ..dataprism.example..} is the embedded-starter demonstration, and
     * {@code ..dataprism.server..} gained its own OAuth2 resource server in
     * task 17. Both terminate an HTTP request into the rest of the system;
     * neither is a place source data or transport output passes through, so
     * neither can turn Spring Security into a route around the privacy
     * engine. That data-prism-server's exemption stays no wider than the
     * edge itself is not this rule's job to police — {@code
     * ServerArchitectureTest} in that module already enforces that nothing
     * else inside {@code data-prism-server} depends on Spring Security, so
     * the narrower guarantee this rule relies on is enforced right next to
     * the code it constrains.
     *
     * <p>{@link JwtDecoderSupport} and {@link JwtCallerContextExtractor} are
     * exempt by class: task 26 collapsed the two edges' byte-for-byte duplicated
     * decoder construction and caller extraction into these two classes, and
     * task 159 moved them into {@code ..dataprism.spring.boot.jwt..}. They are
     * still named rather than exempted by package, so a future class added to
     * that package cannot depend on Spring Security unnoticed.
     *
     * <p>{@code McpSecurityWiring} is the third such edge (task 276): it declares the MCP and catch-all filter
     * chains for an application that writes none, which is the same HTTP resource-server edge the example and the
     * server build by hand. It is package-private, so it is named by its class name, with its nested classes, and
     * never by package. Its Spring Security use stays in that one class.
     */
    private static final ArchRule ONLY_THE_EXAMPLE_DEPENDS_ON_SPRING_SECURITY = noClasses()
            .that(DescribedPredicate.not(JavaClass.Predicates.belongToAnyOf(
                    JwtDecoderSupport.class, JwtCallerContextExtractor.class)))
            .and(DescribedPredicate.not(HasName.Predicates.nameMatching(
                    "io\\.github\\.aindriub\\.dataprism\\.spring\\.boot\\.McpSecurityWiring(\\$.*)?")))
            .and().resideOutsideOfPackages("..dataprism.example..", "..dataprism.server..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework.security..")
            .allowEmptyShould(true);

    @Test
    void onlyTheExampleDependsOnSpringSecurity() {
        ONLY_THE_EXAMPLE_DEPENDS_ON_SPRING_SECURITY.check(CLASSES);
    }

    /**
     * Re-identification is never an MCP tool (docs/design-review.md section
     * B1). Nothing on the tool, orchestration or connector side may depend on
     * the module that undoes a pseudonym.
     */
    private static final ArchRule NO_TOOL_SIDE_DEPENDS_ON_REIDENTIFICATION = noClasses()
            .that().resideInAnyPackage("..mcp..", "..orchestration..", "..connectors..")
            .should().dependOnClassesThat().resideInAPackage("..reidentification..")
            .allowEmptyShould(true);

    @Test
    void noToolSideClassDependsOnReidentification() {
        NO_TOOL_SIDE_DEPENDS_ON_REIDENTIFICATION.check(CLASSES);
    }

    /** The reverse lookup has exactly one caller: the audited re-identification service. */
    private static final ArchRule ONLY_REIDENTIFICATION_CALLS_SUBJECT_FOR = noClasses()
            .that().resideOutsideOfPackage("..reidentification..")
            .should().accessTargetWhere(new DescribedPredicate<JavaAccess<?>>(
                    "is ScopeIdentityIndex.subjectFor (call or method reference)") {
                @Override
                public boolean test(JavaAccess<?> access) {
                    return access.getTarget().getOwner().isEquivalentTo(ScopeIdentityIndex.class)
                            && access.getTarget().getName().equals("subjectFor");
                }
            })
            .allowEmptyShould(true);

    @Test
    void onlyReidentificationCallsSubjectFor() {
        ONLY_REIDENTIFICATION_CALLS_SUBJECT_FOR.check(CLASSES);
    }

    @Test
    void subjectForRuleCatchesMethodReferences() {
        JavaClasses fixture = new ClassFileImporter().importClasses(SubjectForMethodReferenceFixture.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ONLY_REIDENTIFICATION_CALLS_SUBJECT_FOR.check(fixture))
                .isInstanceOf(AssertionError.class);
    }

    /**
     * T14: the cluster sealing code (envelope, keyed names) is reachable only from the cluster stores. A tool-side
     * class (mcp, orchestration, connectors) that touched it could read or forge a sealed entry without the
     * privacy engine in between.
     */
    private static ArchRule noSealDependencyFrom(String... subjectPackages) {
        return noClasses()
                .that().resideInAnyPackage(subjectPackages)
                .should().dependOnClassesThat().resideInAPackage("io.github.aindriub.dataprism.hazelcast.seal..")
                .allowEmptyShould(true);
    }

    private static final ArchRule NO_TOOL_SIDE_DEPENDS_ON_SEAL =
            noSealDependencyFrom("..mcp..", "..orchestration..", "..connectors..");

    @Test
    void noToolSideClassDependsOnTheSealPackage() {
        NO_TOOL_SIDE_DEPENDS_ON_SEAL.check(CLASSES);
    }

    /** The fixture lives in this package, so the rule is pointed at it; the dependency test is the same. */
    @Test
    void sealRuleCatchesADependencyOnTheSealPackage() {
        JavaClasses fixture = new ClassFileImporter().importClasses(SealDependentFixture.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> noSealDependencyFrom("io.github.aindriub.dataprism.architecture").check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("SealDependentFixture");
    }

    /**
     * T14, second rule: an envelope read from the re-identification map is opened in one place, {@code
     * ScopeIdentityIndex.subjectFor}, through {@code IdentityMaps.subjectOf}. Nothing else calls that helper, and
     * outside the seal package only the two identity classes call {@code Sealer.open} at all, so no other class can
     * open an index entry and return a subject. The two classes of task 227 open the member-card map (the sentinel
     * and the cards) and no other, and return no subject: they are the only other openers.
     */
    private static final String IDENTITY_MAPS = "io.github.aindriub.dataprism.hazelcast.IdentityMaps";
    private static final String SEALER = "io.github.aindriub.dataprism.hazelcast.seal.Sealer";
    private static final String INDEX = ScopeIdentityIndex.class.getName();
    private static final String IDENTITY_CACHE = "io.github.aindriub.dataprism.hazelcast.CachingSyntheticValueSource";
    private static final String MEMBER_CARDS = "io.github.aindriub.dataprism.hazelcast.MemberCards";
    private static final String CLUSTER_SENTINEL = "io.github.aindriub.dataprism.hazelcast.ClusterSentinel";
    private static final String PAUSE_DOCUMENT = "io.github.aindriub.dataprism.hazelcast.PauseDocument";

    private static final String SEAL_PACKAGE = "io.github.aindriub.dataprism.hazelcast.seal";

    private static final String SUBJECT_OF = "subjectOf";
    private static final String[] SUBJECT_OF_CALLERS = {INDEX};
    private static final String OPEN = "open";
    private static final String[] OPENERS = {
            INDEX, IDENTITY_CACHE, IDENTITY_MAPS, MEMBER_CARDS, CLUSTER_SENTINEL, PAUSE_DOCUMENT};

    /** The seal package and its sub-packages only: a sibling such as {@code ...hazelcast.sealedstore} is outside. */
    static boolean isSealPackage(String packageName) {
        return packageName.equals(SEAL_PACKAGE) || packageName.startsWith(SEAL_PACKAGE + ".");
    }

    @Test
    void theSealPackageExemptionDoesNotCoverSiblingPackages() {
        org.assertj.core.api.Assertions.assertThat(isSealPackage(SEAL_PACKAGE)).isTrue();
        org.assertj.core.api.Assertions.assertThat(isSealPackage(SEAL_PACKAGE + ".inner")).isTrue();
        org.assertj.core.api.Assertions.assertThat(isSealPackage(SEAL_PACKAGE + "dstore")).isFalse();
        org.assertj.core.api.Assertions.assertThat(isSealPackage("io.github.aindriub.dataprism.hazelcast")).isFalse();
    }

    private static DescribedPredicate<JavaAccess<?>> callsOrReferences(String ownerName, String method) {
        return new DescribedPredicate<>("is a call to " + ownerName + "." + method) {
            @Override
            public boolean test(JavaAccess<?> access) {
                return access.getTarget().getOwner().getName().equals(ownerName)
                        && access.getTarget().getName().equals(method);
            }
        };
    }

    private static ArchRule onlyTheseOpen(String ownerName, String method, String... allowedOrigins) {
        return noClasses()
                .that(new DescribedPredicate<JavaClass>("are not " + String.join("/", allowedOrigins)) {
                    @Override
                    public boolean test(JavaClass origin) {
                        String top = origin.getName().split("\\$")[0];
                        return !List.of(allowedOrigins).contains(top)
                                && !isSealPackage(origin.getPackageName());
                    }
                })
                .should().accessTargetWhere(callsOrReferences(ownerName, method))
                .allowEmptyShould(true);
    }

    @Test
    void onlyScopeIdentityIndexOpensTheReidentificationMap() {
        onlyTheseOpen(IDENTITY_MAPS, SUBJECT_OF, SUBJECT_OF_CALLERS).check(CLASSES);
        onlyTheseOpen(SEALER, OPEN, OPENERS).check(CLASSES);
    }

    /** The two rules above pass when nothing matches, so a renamed method must fail here instead. */
    @Test
    void theSubjectOfRuleNamesAMethodThatIsDeclaredAndCalled() {
        assertDeclares(IDENTITY_MAPS, SUBJECT_OF);
        assertCalledByOneOf(IDENTITY_MAPS, SUBJECT_OF, SUBJECT_OF_CALLERS);
    }

    @Test
    void theSealerOpenRuleNamesAMethodThatIsDeclaredAndCalled() {
        assertDeclares(SEALER, OPEN);
        assertCalledByOneOf(SEALER, OPEN, OPENERS);
    }

    private static void assertDeclares(String ownerName, String method) {
        org.assertj.core.api.Assertions.assertThat(CLASSES.get(ownerName).getMethods())
                .as("methods of %s", ownerName)
                .extracting(member -> member.getName())
                .contains(method);
    }

    private static void assertCalledByOneOf(String ownerName, String method, String... callers) {
        org.assertj.core.api.Assertions.assertThat(CLASSES.stream()
                        .flatMap(type -> type.getAccessesFromSelf().stream())
                        .filter(callsOrReferences(ownerName, method))
                        .map(access -> access.getOriginOwner().getName().split("\\$")[0]))
                .as("callers of %s.%s", ownerName, method)
                .containsAnyOf(callers);
    }

    @Test
    void reidentificationOpenRuleCatchesAnotherOpener() {
        JavaClasses fixture = new ClassFileImporter().importClasses(IndexOpenerFixture.class,
                FakeSealerForOpen.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> onlyTheseOpen(FakeSealerForOpen.class.getName(), "open", INDEX).check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("IndexOpenerFixture");
    }

    @Test
    void reidentificationOpenRuleCatchesAMethodReference() {
        JavaClasses fixture = new ClassFileImporter().importClasses(IndexOpenerReferenceFixture.class,
                FakeSealerForOpen.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> onlyTheseOpen(FakeSealerForOpen.class.getName(), "open", INDEX).check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("IndexOpenerReferenceFixture");
    }

    /**
     * T14, third rule: {@code SealedWrites.computing} opens a stored value with the member's sealer and hands the
     * plaintext to the caller's step, so it is a second way to read a sealed entry. Outside the seal package no class
     * may call or method-reference it. The allow-list is empty: tasks 224 and 226 add their own store class here
     * when they need it, in the same change that adds the call. Owner decision OD-225-1 (a), owner 2026-10-27.
     */
    private static final String SEALED_WRITES = "io.github.aindriub.dataprism.hazelcast.seal.SealedWrites";

    @Test
    void noClassOutsideTheSealPackageUsesSealedWritesComputing() {
        onlyTheseOpen(SEALED_WRITES, "computing").check(CLASSES);
    }

    @Test
    void computingRuleCatchesACall() {
        JavaClasses fixture = new ClassFileImporter().importClasses(ComputingCallerFixture.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> onlyTheseOpen(SEALED_WRITES, "computing").check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("ComputingCallerFixture");
    }

    @Test
    void computingRuleCatchesAMethodReference() {
        JavaClasses fixture = new ClassFileImporter().importClasses(ComputingReferenceFixture.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> onlyTheseOpen(SEALED_WRITES, "computing").check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("ComputingReferenceFixture");
    }

    /** Reads a sealed entry through a step, as the rule above exists to stop. */
    static final class ComputingCallerFixture {
        Object call() {
            return io.github.aindriub.dataprism.hazelcast.seal.SealedWrites.computing("m",
                    current -> io.github.aindriub.dataprism.hazelcast.seal.SealedWrites.Plan.unchanged(null));
        }
    }

    static final class ComputingReferenceFixture {
        java.util.function.BiFunction<String, io.github.aindriub.dataprism.hazelcast.seal.SealedWrites.Step, Object>
                reference() {
            return io.github.aindriub.dataprism.hazelcast.seal.SealedWrites::computing;
        }
    }

    interface Opener {
        Object apply(String map, String key, String stored);
    }

    /** Opens through a method reference, which is an access but not a call. */
    static final class IndexOpenerReferenceFixture {
        Opener reference(FakeSealerForOpen sealer) {
            return sealer::open;
        }
    }

    static final class FakeSealerForOpen {
        Object open(String map, String key, String stored) { return stored; }
    }

    /** A class that opens an index entry itself, as the rule above exists to stop. */
    static final class IndexOpenerFixture {
        Object read(FakeSealerForOpen sealer) {
            return sealer.open("dataprism.reidentification.s1", "key", "dps1.x");
        }
    }

    /**
     * The Sealer test seams fix the salt and the nonce counter. A production class that called them could
     * reuse a (subkey, nonce) pair, so no class may call them except tests (this rule imports main classes only).
     */
    private static final String SEALER_BUILDER = "io.github.aindriub.dataprism.hazelcast.seal.Sealer$Builder";

    private static final String[] SEALER_SEAMS = {"salt", "initialCounter"};

    private static ArchRule noCallsToBuilder(String ownerName, String... methods) {
        return noClasses()
                .should().accessTargetWhere(new DescribedPredicate<JavaAccess<?>>(
                        "is a call to Sealer.Builder " + String.join("/", methods)) {
                    @Override
                    public boolean test(JavaAccess<?> access) {
                        return access instanceof JavaMethodCall
                                && access.getTarget().getOwner().getName().equals(ownerName)
                                && List.of(methods).contains(access.getTarget().getName());
                    }
                })
                .allowEmptyShould(true);
    }

    @Test
    void productionCodeDoesNotCallTheSealerSeams() {
        noCallsToBuilder(SEALER_BUILDER, SEALER_SEAMS).check(CLASSES);
    }

    /** The rule above passes when nothing matches, so a renamed seam must fail here instead. */
    @Test
    void theSealerSeamRuleNamesMethodsThatAreDeclared() {
        for (String seam : SEALER_SEAMS) {
            assertDeclares(SEALER_BUILDER, seam);
        }
    }

    /**
     * The real seams are package-private and cannot be called from this module, so the fixture calls a stand-in
     * with the same method names; the rule's predicate is the same, only the owner name differs.
     */
    @Test
    void sealerSeamRuleCatchesACaller() {
        JavaClasses fixture = new ClassFileImporter().importClasses(SealerSeamCallerFixture.class);
        String owner = FakeSealerBuilder.class.getName();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> noCallsToBuilder(owner, "salt", "initialCounter").check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("SealerSeamCallerFixture")
                .hasMessageContaining("salt")
                .hasMessageContaining("initialCounter");
    }

    static final class FakeSealerBuilder {
        FakeSealerBuilder salt(byte[] salt) { return this; }
        FakeSealerBuilder initialCounter(long first) { return this; }
    }

    /** Calls the seams by name, as a production class that fixed a salt or counter would. */
    static final class SealerSeamCallerFixture {
        Object call(FakeSealerBuilder b) {
            return b.salt(new byte[16]).initialCounter(1);
        }
    }

    /** What the rule above exists to stop: a class outside the cluster stores reaching for the sealer. */
    static final class SealDependentFixture {
        Object reachForTheSealer() {
            return io.github.aindriub.dataprism.hazelcast.seal.Sealer.class;
        }
    }

    /**
     * An approval becomes usable only through {@code ApprovalStore.approve}, and its two production callers audit the
     * decision before they call it. Nothing else may call it, so an approved value with no {@code ALLOW:APPROVED}
     * before it cannot be made.
     */
    private static final ArchRule ONLY_THE_AUDITING_APPROVERS_CALL_APPROVE = noClasses()
            .that(new DescribedPredicate<JavaClass>("are not an auditing approver or an ApprovalStore") {
                @Override
                public boolean test(JavaClass origin) {
                    return !origin.getName().equals(
                                    "io.github.aindriub.dataprism.reidentification.ReidentificationService")
                            && !origin.getName().equals(
                                    "io.github.aindriub.dataprism.server.operator.OversightOperatorController")
                            && !origin.isAssignableTo(ApprovalStore.class);
                }
            })
            .should().accessTargetWhere(new DescribedPredicate<JavaAccess<?>>(
                    "is ApprovalStore.approve (call or method reference)") {
                @Override
                public boolean test(JavaAccess<?> access) {
                    return access.getTarget().getOwner().isAssignableTo(ApprovalStore.class)
                            && access.getTarget().getName().equals("approve");
                }
            })
            .allowEmptyShould(true);

    @Test
    void onlyTheAuditingApproversCallApprove() {
        ONLY_THE_AUDITING_APPROVERS_CALL_APPROVE.check(CLASSES);
    }

    @Test
    void approveRuleCatchesACallFromAnotherClass() {
        JavaClasses fixture = new ClassFileImporter().importClasses(ApproveCallerFixture.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ONLY_THE_AUDITING_APPROVERS_CALL_APPROVE.check(fixture))
                .isInstanceOf(AssertionError.class);
    }

    /** What the rule above exists to stop: a class that is neither auditing approver nor store approves. */
    static final class ApproveCallerFixture {
        void approveWithoutAuditing(ApprovalStore store) {
            store.approve("id", "approver", java.time.Instant.EPOCH);
        }
    }

    /**
     * The {@code core} root package is empty. Every type lives in a named
     * subpackage ({@code spi}, {@code model}, {@code engine}, {@code refusal},
     * {@code limits}, {@code metrics}, or the pre-existing {@code policy},
     * {@code correlation} and {@code descriptor}). The package is matched
     * exactly, not as {@code ..core..}, so the subpackages are not flagged.
     */
    private static final ArchRule CORE_ROOT_PACKAGE_IS_EMPTY = noClasses()
            .should().resideInAPackage("io.github.aindriub.dataprism.core");

    @Test
    void coreRootPackageIsEmpty() {
        CORE_ROOT_PACKAGE_IS_EMPTY.check(CLASSES);
    }

    /** The extension SPI is a contract, not an implementation: it never reaches into the engine. */
    private static final ArchRule SPI_DOES_NOT_DEPEND_ON_ENGINE = noClasses()
            .that().resideInAPackage("io.github.aindriub.dataprism.core.spi..")
            .should().dependOnClassesThat().resideInAPackage("io.github.aindriub.dataprism.core.engine..");

    @Test
    void spiDoesNotDependOnEngine() {
        SPI_DOES_NOT_DEPEND_ON_ENGINE.check(CLASSES);
    }

    /** The {@code core} subpackages form a directed acyclic graph. */
    private static final ArchRule CORE_SUBPACKAGES_ARE_FREE_OF_CYCLES = slices()
            .matching("..dataprism.core.(*)..")
            .should().beFreeOfCycles();

    @Test
    void coreSubpackagesAreFreeOfCycles() {
        CORE_SUBPACKAGES_ARE_FREE_OF_CYCLES.check(CLASSES);
    }

    private static final String AUDIT = "io.github.aindriub.dataprism.audit";
    private static final String[] AUDIT_SUBPACKAGES = {
        AUDIT + ".format..", AUDIT + ".sink..", AUDIT + ".checkpoint..", AUDIT + ".retention..", AUDIT + ".verify.."};

    /** The {@code audit} contract package (exactly, not {@code ..audit..}) never reaches into its subpackages. */
    private static final ArchRule AUDIT_CONTRACT_DOES_NOT_DEPEND_ON_SUBPACKAGES = noClasses()
            .that().resideInAPackage(AUDIT)
            .should().dependOnClassesThat().resideInAnyPackage(AUDIT_SUBPACKAGES);

    @Test
    void auditContractDoesNotDependOnItsSubpackages() {
        AUDIT_CONTRACT_DOES_NOT_DEPEND_ON_SUBPACKAGES.check(CLASSES);
    }

    /** Writers of the record never depend on the offline verifier. */
    private static final ArchRule AUDIT_WRITERS_DO_NOT_DEPEND_ON_VERIFY = noClasses()
            .that().resideInAnyPackage(AUDIT + ".format..", AUDIT + ".sink..", AUDIT + ".checkpoint..")
            .should().dependOnClassesThat().resideInAPackage(AUDIT + ".verify..");

    @Test
    void auditWritersDoNotDependOnVerify() {
        AUDIT_WRITERS_DO_NOT_DEPEND_ON_VERIFY.check(CLASSES);
    }

    /**
     * Retention replays the chain with the verifier before it deletes a segment, so that one
     * edge cannot be removed by placement. It is allow-listed at class level: only
     * {@code AuditRetention} (and its nested types), only {@code AuditChainVerifier} (and its
     * nested types) -- not the CLI, and not any other retention class.
     */
    private static final DescribedPredicate<JavaClass> AUDIT_RETENTION_CORE = DescribedPredicate.describe(
            "AuditRetention or a type nested in it",
            c -> c.getName().equals(AUDIT + ".retention.AuditRetention")
                    || c.getName().startsWith(AUDIT + ".retention.AuditRetention$"));

    private static final DescribedPredicate<JavaClass> AUDIT_CHAIN_VERIFIER_CORE = DescribedPredicate.describe(
            "AuditChainVerifier or a type nested in it",
            c -> c.getName().equals(AUDIT + ".verify.AuditChainVerifier")
                    || c.getName().startsWith(AUDIT + ".verify.AuditChainVerifier$"));

    private static final ArchRule AUDIT_RETENTION_VERIFY_EDGE_IS_ALLOW_LISTED = noClasses()
            .that().resideInAPackage(AUDIT + ".retention..").and(DescribedPredicate.not(AUDIT_RETENTION_CORE))
            .should().dependOnClassesThat().resideInAPackage(AUDIT + ".verify..");

    private static final ArchRule AUDIT_RETENTION_USES_ONLY_THE_VERIFIER = noClasses()
            .that(AUDIT_RETENTION_CORE)
            .should().dependOnClassesThat(
                    DescribedPredicate.and(JavaClass.Predicates.resideInAPackage(AUDIT + ".verify.."),
                            DescribedPredicate.not(AUDIT_CHAIN_VERIFIER_CORE)));

    @Test
    void auditRetentionDependsOnVerifyOnlyThroughTheAllowList() {
        AUDIT_RETENTION_VERIFY_EDGE_IS_ALLOW_LISTED.check(CLASSES);
        AUDIT_RETENTION_USES_ONLY_THE_VERIFIER.check(CLASSES);
    }

    /** The {@code audit} subpackages form a directed acyclic graph. */
    private static final ArchRule AUDIT_SUBPACKAGES_ARE_FREE_OF_CYCLES = slices()
            .matching("..dataprism.audit.(*)..")
            .should().beFreeOfCycles();

    @Test
    void auditSubpackagesAreFreeOfCycles() {
        AUDIT_SUBPACKAGES_ARE_FREE_OF_CYCLES.check(CLASSES);
    }

    /** The cross-property validation package stays free of the JWT code. */
    private static final ArchRule VALIDATION_DOES_NOT_DEPEND_ON_JWT = noClasses()
            .that().resideInAPackage("..spring.boot.validation..")
            .should().dependOnClassesThat().resideInAPackage("..spring.boot.jwt..");

    /** ... and the JWT code stays free of the validation package. */
    private static final ArchRule JWT_DOES_NOT_DEPEND_ON_VALIDATION = noClasses()
            .that().resideInAPackage("..spring.boot.jwt..")
            .should().dependOnClassesThat().resideInAPackage("..spring.boot.validation..");

    /** Only the Spring Boot auto-configuration itself reaches into its validation package. */
    private static final ArchRule VALIDATION_IS_INTERNAL_TO_SPRING_BOOT = noClasses()
            .that().resideOutsideOfPackage("..spring.boot..")
            .should().dependOnClassesThat().resideInAPackage("..spring.boot.validation..");

    @Test
    void springBootValidationIsInternalAndIndependentOfJwt() {
        VALIDATION_DOES_NOT_DEPEND_ON_JWT.check(CLASSES);
        JWT_DOES_NOT_DEPEND_ON_VALIDATION.check(CLASSES);
        VALIDATION_IS_INTERNAL_TO_SPRING_BOOT.check(CLASSES);
    }
}
