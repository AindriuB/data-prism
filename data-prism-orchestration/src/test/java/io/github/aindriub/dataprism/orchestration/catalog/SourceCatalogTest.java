package io.github.aindriub.dataprism.orchestration.catalog;

import static io.github.aindriub.dataprism.orchestration.catalog.TestAdapters.aliasText;
import static io.github.aindriub.dataprism.orchestration.catalog.TestAdapters.texts;
import static io.github.aindriub.dataprism.orchestration.catalog.TestAdapters.types;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.model.StrictYaml;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.orchestration.catalog.TestAdapters.DescribedAdapter;
import io.github.aindriub.dataprism.orchestration.catalog.TestAdapters.OldStyleAdapter;
import io.github.aindriub.dataprism.orchestration.catalog.TestAdapters.WidgetLedgerAdapter;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class SourceCatalogTest {

    private static final String INVALID = "INVALID_SOURCE_DESCRIPTION: ";
    private static final String LEAKS = "SOURCE_DESCRIPTION_LEAKS_NAME: ";

    private static SourceCatalog build(DataSourceAdapter<?>... adapters) {
        return SourceCatalog.build(List.of(adapters), Map.of());
    }

    private static DataSourceAdapter<?> described(String text) {
        return new DescribedAdapter("alpha", aliasText(text));
    }

    private static void assertRefused(String code, int rule, DataSourceAdapter<?> adapter) {
        assertThatThrownBy(() -> build(adapter))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(code + "source " + adapter.sourceName() + " rule " + rule);
    }

    // ---- compatibility and fallback ----

    @Test
    @DisplayName("an adapter with no description() builds with the fallback, no types and no keys")
    void oldStyleAdapter() {
        SourceCatalog catalog = build(new OldStyleAdapter("alpha"));
        assertThat(catalog.entries()).hasSize(1);
        SourceCatalog.Entry entry = catalog.entry("alpha").orElseThrow();
        assertThat(entry.aliasText()).isEqualTo("A data source.");
        assertThat(entry.textFor(SourceCatalog.LabelKind.REAL)).isEqualTo("A data source.");
        assertThat(entry.description().entityTypes()).isEmpty();
        assertThat(entry.description().inputKeys()).isEmpty();
        assertThat(catalog.generatedDescriptionCount()).isEqualTo(1);
        assertThat(catalog.generatedDescriptionSources()).containsExactly("alpha");
    }

    @Test
    @DisplayName("an adapter returning null from description() is treated as undeclared, not dropped")
    void nullDescription() {
        SourceCatalog catalog = build(new DescribedAdapter("alpha", null));
        assertThat(catalog.entry("alpha")).isPresent();
        assertThat(catalog.entry("alpha").orElseThrow().aliasText()).isEqualTo("A data source.");
    }

    @Test
    @DisplayName("the fallback texts are exact and sorted whatever the declared order")
    void fallbackTexts() {
        assertThat(fallback(types(Set.of("Zeta", "Alpha"), List.of("z-ref", "a-ref"))))
                .isEqualTo("Holds Alpha, Zeta records; accepts a-ref, z-ref keys.");
        assertThat(fallback(types(Set.of("Zeta", "Alpha"), List.of()))).isEqualTo("Holds Alpha, Zeta records.");
        assertThat(fallback(types(Set.of("One"), List.of("k")))).isEqualTo("Holds One records; accepts k keys.");
        assertThat(fallback(types(Set.of(), List.of("k")))).isEqualTo("A data source.");
        assertThat(fallback(SourceDescription.undeclared())).isEqualTo("A data source.");
    }

    private static String fallback(SourceDescription description) {
        return build(new DescribedAdapter("alpha", description)).entry("alpha").orElseThrow().aliasText();
    }

    @Test
    @DisplayName("a declared alias is used, a missing real text falls back to the alias text, a declared one is kept")
    void textSelection() {
        SourceCatalog.Entry onlyAlias = build(described("Neutral text.")).entry("alpha").orElseThrow();
        assertThat(onlyAlias.textFor(SourceCatalog.LabelKind.ALIAS)).isEqualTo("Neutral text.");
        assertThat(onlyAlias.textFor(SourceCatalog.LabelKind.REAL)).isEqualTo("Neutral text.");
        assertThat(onlyAlias.generated()).isFalse();
        SourceCatalog.Entry both = build(new DescribedAdapter("alpha", texts("Neutral text.", "Real text.")))
                .entry("alpha").orElseThrow();
        assertThat(both.textFor(SourceCatalog.LabelKind.ALIAS)).isEqualTo("Neutral text.");
        assertThat(both.textFor(SourceCatalog.LabelKind.REAL)).isEqualTo("Real text.");
    }

    // ---- rules 1 to 3 ----

    @Test
    @DisplayName("rule 1: 240 characters pass, 241, blank and multi-line texts refuse")
    void ruleOne() {
        assertThat(build(described("a".repeat(240))).entries()).hasSize(1);
        assertRefused(INVALID, 1, described("a".repeat(241)));
        assertThat(build(described("\uD835\uDC00".repeat(240))).entries()).hasSize(1);
        assertRefused(INVALID, 1, described("\uD835\uDC00".repeat(241)));
        assertRefused(INVALID, 1, described(""));
        assertRefused(INVALID, 1, described("   "));
        assertRefused(INVALID, 1, described("line one\nline two"));
        assertRefused(INVALID, 1, described("line one\rline two"));
    }

    @Test
    @DisplayName("rule 1 applies to the real description too")
    void ruleOneOnReal() {
        assertRefused(INVALID, 1, new DescribedAdapter("alpha", texts("Fine.", "a".repeat(241))));
        assertThat(build(new DescribedAdapter("alpha", texts("Fine.", "a".repeat(240)))).entries()).hasSize(1);
    }

    @Test
    @DisplayName("rule 2: control characters, markup, @ and brackets refuse; the allowed punctuation passes")
    void ruleTwo() {
        for (String bad : new String[] {"tab\there", "nul\u0000x", "<b>bold</b>", "a {b}", "a [b]", "a `b`", "a\\b",
                "write to me@here", "a & b", "a! b", "a? b", "a | b", "‮flip"}) {
            assertRefused(INVALID, 2, described(bad));
        }
        assertThat(build(described("Records (read-only): a, b; c_d/e's \"f\".")).entries()).hasSize(1);
    }

    @Test
    @DisplayName("rule 3: key-shaped, URL-shaped and host-shaped texts refuse")
    void ruleThree() {
        for (String bad : new String[] {
                "key sk-abcdefghijklmnopqrstuvwx",
                "account GB00WEST12345698765432",
                "id 1234567A",
                "see http://internal-thing",
                "see https://thing/path",
                "see www.thing",
                "runs on db-7.internal.example.org",
                "see thing.example"}) {
            assertRefused(INVALID, 3, described(bad));
        }
    }

    @Test
    @DisplayName("rule 3: IP literals refuse, IPv4 and IPv6, bracketed and with ports")
    void ruleThreeIpLiterals() {
        for (String bad : new String[] {"Reads 10.20.30.40 nightly.", "Reads 10.20.30.40:8080 nightly.",
                "Reads 2001:db8::1 nightly.", "Reads fe80:0:0:0:1:2:3:4 nightly.", "Reads ::1 nightly.",
                "Reads [2001:db8::1]:8080 nightly."}) {
            assertRefusedAnyRule(described(bad));
        }
    }

    @Test
    @DisplayName("rule 3: digit-bearing hosts, host:port and protocol-relative URLs refuse")
    void ruleThreeOtherHostShapes() {
        for (String bad : new String[] {"Reads api.k8s nightly.", "Reads db01.dc2 nightly.",
                "Reads billing-db:5432 nightly.", "Reads //billing/api nightly."}) {
            assertRefused(INVALID, 3, described(bad));
        }
    }

    @Test
    @DisplayName("rules 3 and 5 see through fullwidth and compatibility forms")
    void unicodeNormalisation() {
        assertRefused(INVALID, 3, described("Reads \uFF42\uFF49\uFF4C\uFF4C\uFF49\uFF4E\uFF47.\uFF45\uFF58\uFF41\uFF4D\uFF50\uFF4C\uFF45.\uFF43\uFF4F\uFF4D nightly."));
        assertRefused(LEAKS, 5, new DescribedAdapter("ledger", aliasText("The \uFF2C\uFF25\uFF24\uFF27\uFF25\uFF32 data.")));
    }

    private static void assertRefusedAnyRule(DataSourceAdapter<?> adapter) {
        assertThatThrownBy(() -> build(adapter)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith(INVALID);
    }

    @Test
    @DisplayName("rule 3 also covers the real description")
    void ruleThreeOnReal() {
        assertRefused(INVALID, 3, new DescribedAdapter("alpha", texts("Fine.", "runs on db-7.example.org")));
    }

    @Test
    @DisplayName("rules run in order: a text failing rules 1 and 2 reports rule 1")
    void inOrder() {
        assertRefused(INVALID, 1, described("<b>\n</b>"));
        assertRefused(INVALID, 2, new DescribedAdapter("alpha", texts("<b>", "a".repeat(10))));
        assertRefused(INVALID, 1, new DescribedAdapter("alpha", texts("<b>", "")));
    }

    // ---- rule 4 ----

    @Test
    @DisplayName("rule 4: a description() that throws refuses without its message")
    void ruleFour() {
        DataSourceAdapter<?> throwing = new OldStyleAdapter("alpha") {
            @Override
            public SourceDescription description() {
                throw new IllegalArgumentException("SENTINEL text");
            }
        };
        assertRefused(INVALID, 4, throwing);
        assertThatThrownBy(() -> build(throwing)).hasMessageNotContaining("SENTINEL").hasNoCause();
    }

    @Test
    @DisplayName("a description() that fails for any other reason is reported as a failure, not as rule 4")
    void descriptionFailed() {
        DataSourceAdapter<?> throwing = new OldStyleAdapter("alpha") {
            @Override
            public SourceDescription description() {
                throw new IllegalStateException("SENTINEL text");
            }
        };
        assertThatThrownBy(() -> build(throwing)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage(INVALID + "source alpha description failed").hasNoCause();
    }

    // ---- rule 5 ----

    @Test
    @DisplayName("rule 5: the real name refuses in mixed case with punctuation")
    void ruleFiveRealName() {
        DataSourceAdapter<?> adapter = new DescribedAdapter("parcel-store", aliasText("Look in the PARCEL: Store, please."));
        assertRefused(LEAKS, 5, adapter);
        assertThat(build(new DescribedAdapter("parcel-store", aliasText("Look in the store of parcels, please."))))
                .isNotNull();
    }

    @Test
    @DisplayName("rule 5: whole normalised names only - a half name passes")
    void ruleFiveHalfName() {
        assertThat(build(new DescribedAdapter("parcel-store", aliasText("Holds the parcel list."))).entries()).hasSize(1);
    }

    @Test
    @DisplayName("rule 5: the adapter's simple class name refuses")
    void ruleFiveClassName() {
        assertRefused(LEAKS, 5, new WidgetLedgerAdapter("alpha", aliasText("The WIDGET-ledger-ADAPTER data.")));
    }

    @Test
    @DisplayName("rule 5: a proxy subclass is checked under the user class name")
    void ruleFiveProxyClassName() {
        String text = "The gadget feed adapter data.";
        assertRefused(LEAKS, 5, new TestAdapters.GadgetFeedAdapter("alpha", aliasText(text)));
        assertRefused(LEAKS, 5, new TestAdapters.GadgetFeedAdapter$$SpringCGLIB$$0("alpha", aliasText(text)));
    }

    @Test
    @DisplayName("rule 5: an anonymous subclass is checked under its named superclass, a JDK proxy builds")
    void ruleFiveAnonymousAndJdkProxy() {
        DataSourceAdapter<?> anonymous = new TestAdapters.GadgetFeedAdapter("alpha", aliasText("The gadget feed adapter data.")) {
        };
        assertRefused(LEAKS, 5, anonymous);
        @SuppressWarnings("unchecked")
        DataSourceAdapter<String> proxy = (DataSourceAdapter<String>) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DataSourceAdapter.class}, (p, m, a) -> switch (m.getName()) {
                    case "sourceName" -> "alpha";
                    case "description" -> aliasText("Fine.");
                    case "hashCode" -> 1;
                    default -> null;
                });
        assertThat(build(proxy).entries()).hasSize(1);
    }

    @Test
    @DisplayName("rule 5: the base-url host refuses in mixed case with punctuation")
    void ruleFiveHost() {
        SourceCatalog.build(List.of(new DescribedAdapter("alpha", aliasText("Fine."))), Map.of("alpha", "api.thing.example"));
        assertThatThrownBy(() -> SourceCatalog.build(
                List.of(new DescribedAdapter("alpha", aliasText("Served by API thing example, roughly."))),
                Map.of("alpha", "api.thing.example")))
                .hasMessage(LEAKS + "source alpha rule 5");
    }

    @Test
    @DisplayName("rule 5: another source's real name refuses, and a host of another source does not")
    void ruleFiveOtherSource() {
        DataSourceAdapter<?> a = new DescribedAdapter("alpha", aliasText("Like BETA, but older."));
        DataSourceAdapter<?> b = new OldStyleAdapter("beta");
        assertThatThrownBy(() -> build(a, b)).hasMessage(LEAKS + "source alpha rule 5");
        assertThatThrownBy(() -> build(b, a)).hasMessage(LEAKS + "source alpha rule 5");
        // Another source's host is not forbidden: only its name is.
        assertThat(SourceCatalog.build(
                List.of(new DescribedAdapter("alpha", aliasText("Uses gamma example data.")), b),
                Map.of("beta", "gamma.example")).entries()).hasSize(2);
    }

    @Test
    @DisplayName("rule 5: a real description may name its own source, adapter class and host")
    void ruleFiveRealTextNamesItsOwn() {
        assertThat(build(new DescribedAdapter("alpha", texts("Neutral text.", "This is the alpha system."))).entries())
                .hasSize(1);
        assertThat(build(new WidgetLedgerAdapter("alpha", texts("Neutral text.", "Read by WidgetLedgerAdapter."))))
                .isNotNull();
        assertThat(SourceCatalog.build(
                List.of(new DescribedAdapter("alpha", texts("Neutral text.", "Served by thing gateway."))),
                Map.of("alpha", "thing-gateway")).entries()).hasSize(1);
    }

    // ---- rule 5 on the real description (task 402, after 354 let a role see only some sources) ----

    private static DataSourceAdapter<?> real(String source, String realText) {
        return new DescribedAdapter(source, texts("Neutral text.", realText));
    }

    @Test
    @DisplayName("rule 5: a real description that names another source refuses, in any case and punctuation")
    void realTextNamingAnotherSourceRefuses() {
        DataSourceAdapter<?> other = new OldStyleAdapter("hr-pay");
        for (String text : new String[] {"A nightly copy of hr-pay.", "A nightly copy of HR-PAY.",
                "A nightly copy of hr pay.", "A nightly copy of HR_Pay.", "A nightly copy of (hr) pay.",
                "A nightly copy of \uFF28\uFF32 pay."}) {
            DataSourceAdapter<?> news = real("public-news", text);
            assertThatThrownBy(() -> build(news, other)).as(text)
                    .hasMessage(LEAKS + "source public-news rule 5").hasNoCause();
        }
    }

    @Test
    @DisplayName("rule 5: a real description with no alias beside it is checked too")
    void realTextWithoutAliasIsChecked() {
        assertThatThrownBy(() -> build(real("public-news", "A copy of hr-pay."), new OldStyleAdapter("hr-pay")))
                .hasMessage(LEAKS + "source public-news rule 5");
        assertThatThrownBy(() -> build(new DescribedAdapter("public-news", texts(null, "A copy of hr-pay.")),
                new OldStyleAdapter("hr-pay"))).hasMessage(LEAKS + "source public-news rule 5");
    }

    @Test
    @DisplayName("rule 5: another source's name that is a part of the own name does not refuse")
    void ownNameIsTakenOutFirst() {
        DataSourceAdapter<?> parcel = new OldStyleAdapter("parcel");
        assertThat(build(real("parcel-service", "The parcel service. The Parcel_Service."), parcel).entries())
                .hasSize(2);
        assertRefusedBeside("parcel-service", "The parcel service holds one parcel each.", parcel);
        // At the end of the own name as well as at its start.
        assertThat(build(real("parcel-service", "The parcel service."), new OldStyleAdapter("service")).entries())
                .hasSize(2);
    }

    @Test
    @DisplayName("rule 5: the own adapter class and host excuse nothing (OD-402-2)")
    void ownClassAndHostExcuseNothing() {
        assertThatThrownBy(() -> build(
                new WidgetLedgerAdapter("alpha", texts("Neutral text.", "Read by WidgetLedgerAdapter.")),
                new OldStyleAdapter("ledger"))).hasMessage(LEAKS + "source alpha rule 5");
        assertThatThrownBy(() -> SourceCatalog.build(
                List.of(real("public-news", "A nightly copy of hr-pay."), new OldStyleAdapter("hr-pay")),
                Map.of("public-news", "hr-pay"))).hasMessage(LEAKS + "source public-news rule 5");
    }

    @Test
    @DisplayName("rule 5: a text that names its own class or host and no other source starts")
    void ownClassAndHostWithoutAnotherName() {
        assertThat(build(new WidgetLedgerAdapter("alpha", texts("Neutral text.", "Read by WidgetLedgerAdapter.")),
                new OldStyleAdapter("hr-pay")).entries()).hasSize(2);
        assertThat(SourceCatalog.build(List.of(real("alpha", "Served by thing gateway."),
                new OldStyleAdapter("hr-pay")), Map.of("alpha", "thing-gateway")).entries()).hasSize(2);
    }

    @Test
    @DisplayName("rule 5: taking the own name out does not join what is left on either side")
    void ownNameTakenOutDoesNotJoin() {
        assertThat(build(real("parcel", "An hr parcel pay ledger."), new OldStyleAdapter("hr-pay")).entries())
                .hasSize(2);
    }

    @Test
    @DisplayName("rule 5: another source's name that holds the own name is still found")
    void longerNameAroundTheOwnNameRefuses() {
        assertRefusedBeside("pay", "A nightly copy of hr-pay.", new OldStyleAdapter("hr-pay"));
        assertRefusedBeside("hr", "A nightly copy of hr-pay.", new OldStyleAdapter("hr-pay"));
        assertRefusedBeside("parcel", "Fed by the parcel service.", new OldStyleAdapter("parcel-service"));
    }

    @Test
    @DisplayName("rule 5: a later mention is found after an excused one")
    void everyOccurrenceIsLookedAt() {
        assertRefusedBeside("parcel-service", "The parcel service. Not the parcel depot.",
                new OldStyleAdapter("parcel"));
        // The first find of "aa" lies inside the own name; the next one, overlapping it, does not.
        assertRefusedBeside("xaa", "An xaaa box.", new OldStyleAdapter("aa"));
    }

    @Test
    @DisplayName("rule 5: a name that lies only partly inside the own name is still found (OD-402-2)")
    void partlyInsideTheOwnName() {
        assertRefusedBeside("parcel-service", "The parcel service desk.", new OldStyleAdapter("service-desk"));
        assertRefusedBeside("parcel-service", "Takes each parcel; service-desk owns it.",
                new OldStyleAdapter("service-desk"));
        assertRefusedBeside("ap", "Invoices, matched to a payroll run.", new OldStyleAdapter("payroll"));
        assertRefusedBeside("it", "Fed by the wiki tickets export.", new OldStyleAdapter("tickets"));
    }

    @Test
    @DisplayName("rule 5: a name that stands right against the own name is not part of it")
    void nameBesideTheOwnName() {
        assertRefusedBeside("parcel", "Parcel, hr-pay copy.", new OldStyleAdapter("hr-pay"));
        assertRefusedBeside("parcel", "Copy of hr-pay parcel.", new OldStyleAdapter("hr-pay"));
    }

    @Test
    @DisplayName("rule 5: a find that is all inside the own name is part of it")
    void findInsideTheOwnName() {
        // Two names that compare alike: naming itself is allowed.
        assertThat(build(real("hr-pay", "The hr-pay ledger."), new OldStyleAdapter("hrpay")).entries()).hasSize(2);
        assertThat(build(real("parcel-box-service", "The parcel box service."),
                new OldStyleAdapter("box")).entries()).hasSize(2);
    }

    private static void assertRefusedBeside(String source, String realText, DataSourceAdapter<?> other) {
        assertThatThrownBy(() -> build(real(source, realText), other)).as(realText)
                .hasMessage(LEAKS + "source " + source + " rule 5");
    }

    // ---- rule 6 ----

    @Test
    @DisplayName("rule 6: identical alias and real texts refuse; different ones do not")
    void ruleSix() {
        assertRefused(INVALID, 6, new DescribedAdapter("alpha", texts("Same text.", "Same text.")));
        assertThat(build(new DescribedAdapter("alpha", texts("Same text.", "Same text"))).entries()).hasSize(1);
    }

    // ---- messages and logs ----

    @Test
    @DisplayName("no refusal message and no log line carries the text")
    void sentinelNeverEscapes() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        ch.qos.logback.classic.Level before = root.getLevel();
        root.setLevel(ch.qos.logback.classic.Level.TRACE);
        try {
            for (String bad : new String[] {"SENTINEL <b>", "SENTINEL\nSENTINEL", "SENTINEL " + "x".repeat(300),
                    "SENTINEL alpha", "SENTINEL sk-abcdefghijklmnopqrstuvwx"}) {
                assertThatThrownBy(() -> build(described(bad))).hasMessageNotContaining("SENTINEL");
            }
            assertThatThrownBy(() -> build(new DescribedAdapter("alpha", texts("SENTINEL a", "SENTINEL a"))))
                    .hasMessageNotContaining("SENTINEL");
            build(described("SENTINEL fine text."));
            LoggerFactory.getLogger(SourceCatalog.class).trace("control-line");
        } finally {
            root.detachAppender(appender);
            root.setLevel(before);
        }
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).contains("control-line");
        assertThat(appender.list).noneMatch(event -> event.getFormattedMessage().contains("SENTINEL"));
    }

    // ---- ordering and grammar ----

    @Test
    @DisplayName("entries come in byte order of the real name however adapters were registered")
    void orderIsStable() {
        List<DataSourceAdapter<?>> adapters = List.of(new OldStyleAdapter("delta"), new OldStyleAdapter("alpha"),
                new OldStyleAdapter("charlie"), new OldStyleAdapter("bravo"), new OldStyleAdapter("a-b"),
                new OldStyleAdapter("zulu"));
        List<String> expected = List.of("a-b", "alpha", "bravo", "charlie", "delta", "zulu");
        for (int seed = 0; seed < 20; seed++) {
            List<DataSourceAdapter<?>> shuffled = new ArrayList<>(adapters);
            Collections.shuffle(shuffled, new java.util.Random(seed));
            SourceCatalog catalog = SourceCatalog.build(shuffled, Map.of());
            assertThat(catalog.entries()).extracting(SourceCatalog.Entry::name).containsExactlyElementsOf(expected);
            assertThat(catalog.generatedDescriptionSources()).containsExactlyElementsOf(expected);
        }
    }

    @Test
    @DisplayName("the first failure is the same whatever the registration order")
    void firstFailureIsStable() {
        DataSourceAdapter<?> first = new DescribedAdapter("aaa", aliasText("a".repeat(241)));
        DataSourceAdapter<?> second = new DescribedAdapter("bbb", aliasText("<b>"));
        assertThatThrownBy(() -> build(first, second)).hasMessage(INVALID + "source aaa rule 1");
        assertThatThrownBy(() -> build(second, first)).hasMessage(INVALID + "source aaa rule 1");
    }

    @Test
    @DisplayName("name grammar: 64 characters conform; 65, upper case, a leading digit and an underscore refuse")
    void nameGrammar() {
        assertThat(build(new OldStyleAdapter("a".repeat(64)), new OldStyleAdapter("ok-name"),
                new OldStyleAdapter("x")).entries()).hasSize(3);
        for (String bad : new String[] {"a".repeat(65), "Upper", "1lead", "under_score"}) {
            assertNameRefused(StrictYaml.shown(bad), new OldStyleAdapter(bad));
        }
    }

    @Test
    @DisplayName("the first bad name in byte order is reported, ahead of a duplicate name or a bad description")
    void firstBadNameInByteOrder() {
        DataSourceAdapter<?> upperCaseBad = new OldStyleAdapter("Beta");
        DataSourceAdapter<?> lowerCaseBad = new OldStyleAdapter("a_b");
        DataSourceAdapter<?> lateSortingBad = new OldStyleAdapter("z_b");
        assertNameRefused("Beta", upperCaseBad, lowerCaseBad);
        assertNameRefused("Beta", lowerCaseBad, upperCaseBad);
        assertNameRefused("z_b", new OldStyleAdapter("aaa"), new OldStyleAdapter("aaa"), lateSortingBad);
        assertNameRefused("z_b", new DescribedAdapter("aaa", aliasText("<b>")), lateSortingBad);
    }

    @Test
    @DisplayName("a long name with a control character is shown cut and cleaned, and the rule states the cap")
    void badNameIsShownCut() {
        String name = "A\u0007" + "b".repeat(98);
        String shown = "A?" + "b".repeat(62);
        assertThatThrownBy(() -> build(new OldStyleAdapter(name)))
                .isInstanceOfSatisfying(StartupRefusalException.class,
                        refused -> assertThat(refused.where()).isEqualTo(shown))
                .hasMessageContaining("source " + shown + " ")
                .hasMessageContaining("at most 64 characters")
                .hasMessageNotContaining("b".repeat(63))
                .hasMessageNotContaining("\u0007");
    }

    private static void assertNameRefused(String where, DataSourceAdapter<?>... adapters) {
        assertThatThrownBy(() -> build(adapters))
                .isInstanceOfSatisfying(StartupRefusalException.class, refused -> {
                    assertThat(refused.code()).isEqualTo("INVALID_SOURCE_NAME");
                    assertThat(refused.where()).isEqualTo(where);
                })
                .hasMessageStartingWith("INVALID_SOURCE_NAME: ")
                .hasNoCause();
    }

    @Test
    @DisplayName("an unknown source has no entry, and the lists cannot be modified")
    void lookupAndImmutability() {
        SourceCatalog catalog = build(new OldStyleAdapter("alpha"));
        assertThat(catalog.entry("missing")).isEmpty();
        assertThatThrownBy(() -> catalog.entries().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> catalog.generatedDescriptionSources().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("described sources are not counted as generated")
    void generatedCount() {
        SourceCatalog catalog = build(described("Neutral text."), new OldStyleAdapter("beta"));
        assertThat(catalog.generatedDescriptionCount()).isEqualTo(1);
        assertThat(catalog.generatedDescriptionSources()).containsExactly("beta");
    }

    @Test
    @DisplayName("SourceVisibility.allowAll permits every source to every caller")
    void allowAll() {
        InvestigationContext caller = new InvestigationContext("p", "c", "case", Set.of(), SourceGrant.of(Set.of("*")));
        SourceVisibility visibility = SourceVisibility.allowAll();
        assertThat(visibility.permitted(caller, "alpha")).isTrue();
        assertThat(visibility.permitted(caller, "anything-else")).isTrue();
    }

    // ---- a multi-type source whose input keys are not all typed (task 301) ----

    private static SourceDescription typed(Set<String> entityTypes, List<String> keys, Map<String, String> mapping) {
        Map<KeyNamespace, String> typesByKey = new java.util.HashMap<>();
        mapping.forEach((key, type) -> typesByKey.put(new KeyNamespace(key), type));
        return new SourceDescription(entityTypes, null, null, keys.stream().map(KeyNamespace::new).toList(), null,
                null, typesByKey);
    }

    private static List<String> warningsFrom(SourceDescription... descriptions) {
        Logger logger = (Logger) LoggerFactory.getLogger(SourceCatalog.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            List<DataSourceAdapter<?>> adapters = new ArrayList<>();
            for (int i = 0; i < descriptions.length; i++) {
                adapters.add(new DescribedAdapter("source-" + (char) ('a' + i), descriptions[i]));
            }
            SourceCatalog.build(adapters, Map.of());
            return appender.list.stream().filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .map(ILoggingEvent::getFormattedMessage).toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("several entity types and no mapping, or an incomplete one, log one WARN naming the source")
    void warnsOnceForAnUntypedNamespace() {
        assertThat(warningsFrom(typed(Set.of("DEPOT", "PARCEL"), List.of("parcel-ref"), Map.of())))
                .hasSize(1).allSatisfy(m -> assertThat(m).contains("source-a"));
        assertThat(warningsFrom(typed(Set.of("DEPOT", "PARCEL"), List.of("parcel-ref", "depot-ref"),
                Map.of("parcel-ref", "PARCEL")))).hasSize(1).allSatisfy(m -> assertThat(m).contains("source-a"));
    }

    @Test
    @DisplayName("no type, one type, no input keys or a complete mapping log no WARN")
    void doesNotWarnOtherwise() {
        assertThat(warningsFrom(SourceDescription.undeclared(),
                typed(Set.of(), List.of("parcel-ref"), Map.of()),
                typed(Set.of("PARCEL"), List.of("parcel-ref"), Map.of()),
                typed(Set.of("DEPOT", "PARCEL"), List.of(), Map.of()),
                typed(Set.of("DEPOT", "PARCEL"), List.of("parcel-ref", "depot-ref"),
                        Map.of("parcel-ref", "PARCEL", "depot-ref", "DEPOT")))).isEmpty();
    }

    @Test
    @DisplayName("the WARN never refuses: a source with an untyped namespace still builds")
    void warnNeverRefuses() {
        assertThat(build(new DescribedAdapter("alpha", typed(Set.of("DEPOT", "PARCEL"), List.of("parcel-ref"),
                Map.of()))).entries()).hasSize(1);
    }
}
