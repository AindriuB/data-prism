package io.github.aindriub.dataprism.core.engine;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.annotations.SensitiveObject;
import io.github.aindriub.dataprism.annotations.SubjectIdentifier;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.BigIntegerNode;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.DecimalNode;
import tools.jackson.databind.node.DoubleNode;
import tools.jackson.databind.node.FloatNode;
import tools.jackson.databind.node.LongNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** Which values of a record are read for comparison and for the instruction check. */
class ComparableValuesTest {

    private static final DefaultFieldMetadataResolver RESOLVER = new DefaultFieldMetadataResolver();

    @SensitiveObject
    record Address(
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.ADDRESS,
                    suggestedAction = PrivacyAction.REDACT) String street,
            @NonSensitive(reason = "free text") String note) {
    }

    @SensitiveObject
    record Guarantor(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT) String name,
            Address address) {
    }

    /** Names a subject, but not as its own. */
    @SensitiveObject
    record Contact(
            @SubjectIdentifier(role = "contact") String contactId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT) String name) {
    }

    @LlmExposedModel
    record Customer(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT) List<String> names,
            Address address,
            List<Address> addresses,
            Guarantor guarantor,
            Contact contact,
            @NonSensitive(reason = "reviewed") Object extra,
            Map<String, String> tags,
            @NonSensitive(reason = "reviewed") List<List<String>> lines,
            List<List<Address>> grid,
            @NonSensitive(reason = "no namespace") String status) {
    }

    @LlmExposedModel
    record Loan(
            @InternalIdentifier String customerId,
            @SubjectIdentifier(role = "guarantor") String guarantorId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT, subject = "customerId") String holder,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT, subject = "guarantorId") String guarantorName,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT, subject = "nobody") String orphan,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT, subject = "guarantorId") List<Address> guarantorHomes) {
    }

    @LlmExposedModel
    record Anonymous(
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT) String name,
            Guarantor guarantor) {
    }

    @LlmExposedModel
    record Figure(
            @SensitiveData(classifications = DataClassification.FINANCIAL,
                    namespace = PrivacyNamespace.FINANCIAL_VALUE, suggestedAction = PrivacyAction.REDACT)
            Object amount) {
    }

    @LlmExposedModel
    record Household(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT) Guarantor guarantor,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.ADDRESS,
                    suggestedAction = PrivacyAction.REDACT) Address home,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.ADDRESS,
                    suggestedAction = PrivacyAction.REDACT) List<Address> previous,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT) List<String> names) {
    }

    @SensitiveObject
    record Chain(
            @NonSensitive(reason = "reviewed") String note,
            Chain next) {
    }

    private static JsonNode json(String body) {
        return JsonMapper.shared().readTree(body.replace('\'', '"'));
    }

    private static List<ComparableValues.Value> read(Class<?> type, String body) {
        return ComparableValues.of(json(body), type, RESOLVER, Optional.empty(), Optional.empty());
    }

    /** The compared values as {@code path=value}. */
    private static List<String> compared(List<ComparableValues.Value> values) {
        return values.stream().filter(v -> v.compared() != null).map(v -> v.path() + "=" + v.compared()).toList();
    }

    private static List<String> texts(List<ComparableValues.Value> values) {
        return values.stream().filter(v -> v.text() != null).map(v -> v.path() + "=" + v.text()).toList();
    }

    @Test
    void nestedValuesAndValuesInListsAreComparedUnderTheirDeclaredPath() {
        var values = read(Customer.class, """
                {'id':'C-1','names':['Ann','Annie'],'address':{'street':'One Way'},
                 'addresses':[{'street':'Two Way'},{'street':'Three Way'}]}""");

        assertThat(values).filteredOn(v -> v.compared() != null)
                .extracting(ComparableValues.Value::path, ComparableValues.Value::namespace,
                        ComparableValues.Value::compared)
                .containsExactly(
                        tuple("names[]", PrivacyNamespace.PERSON_NAME, "Ann"),
                        tuple("names[]", PrivacyNamespace.PERSON_NAME, "Annie"),
                        tuple("address.street", PrivacyNamespace.ADDRESS, "One Way"),
                        tuple("addresses[].street", PrivacyNamespace.ADDRESS, "Two Way"),
                        tuple("addresses[].street", PrivacyNamespace.ADDRESS, "Three Way"));
    }

    @Test
    void identifiersUnnamespacedAndBlankValuesAreNotCompared() {
        var values = read(Customer.class, "{'id':'C-1','names':['  '],'status':'open'}");

        assertThat(compared(values)).isEmpty();
        // The instruction check still reads the texts.
        assertThat(texts(values)).containsExactly("id=C-1", "status=open");
    }

    @Test
    void aNestedObjectWithAnotherIdentifierIsLeftOutAndOneThatRepeatsTheRecordsIsCompared() {
        var other = read(Customer.class, """
                {'id':'C-1','guarantor':{'id':'G-9','name':'Bea','address':{'street':'Far Road','note':'hello'}}}""");
        var same = read(Customer.class, "{'id':'C-1','guarantor':{'id':'C-1','name':'Ann'}}");
        var absent = read(Customer.class, "{'id':'C-1','guarantor':{'name':'Ann'}}");

        assertThat(compared(other)).isEmpty();
        assertThat(texts(other)).contains("guarantor.name=Bea", "guarantor.address.note=hello");
        assertThat(compared(same)).containsExactly("guarantor.name=Ann");
        assertThat(compared(absent)).containsExactly("guarantor.name=Ann");
    }

    @Test
    void aSubjectIdentifierAloneDoesNotChangeTheSubject() {
        var values = read(Customer.class, "{'id':'C-1','contact':{'contactId':'X-2','name':'Cal'}}");

        assertThat(compared(values)).containsExactly("contact.name=Cal");
    }

    @Test
    void aSubjectFieldDecidesWhoseValueItIs() {
        var values = read(Loan.class, """
                {'customerId':'C-1','guarantorId':'G-9','holder':'Ann','guarantorName':'Bea','orphan':'Cal',
                 'guarantorHomes':[{'street':'Far Road'}]}""");
        var missing = read(Loan.class, "{'customerId':'C-1','guarantorName':'Bea'}");
        var structure = read(Loan.class, "{'customerId':'C-1','guarantorId':{'a':'b'},'guarantorName':'Bea'}");
        var self = read(Loan.class, "{'customerId':'C-1','guarantorId':'C-1','guarantorName':'Ann'}");

        assertThat(compared(values)).containsExactly("holder=Ann");
        assertThat(compared(missing)).isEmpty();
        assertThat(compared(structure)).isEmpty();
        assertThat(compared(self)).containsExactly("guarantorName=Ann");
    }

    @Test
    void aRecordWithNoSubjectComparesOnlyWhatHasNoIdentifierOfItsOwn() {
        var values = read(Anonymous.class, "{'name':'Ann','guarantor':{'id':'G-9','name':'Bea'}}");
        var unnamed = read(Anonymous.class, "{'name':'Ann','guarantor':{'name':'Bea'}}");

        assertThat(compared(values)).containsExactly("name=Ann");
        assertThat(compared(unnamed)).containsExactly("name=Ann", "guarantor.name=Bea");
    }

    @Test
    void theViewsSubjectIsTheRecordsSubject() {
        var values = ComparableValues.of(json("{'guarantor':{'id':'ACC-7','name':'Ann'},'name':'Ann'}"),
                Anonymous.class, RESOLVER, Optional.of("ACC-7"), Optional.empty());

        assertThat(compared(values)).containsExactly("name=Ann", "guarantor.name=Ann");
    }

    @Test
    void nothingIsReadWhereTheScrubberWouldNotDescend() {
        var values = read(Customer.class, """
                {'id':'C-1','extra':{'street':'hidden'},'tags':{'ann@mail.example':'hidden'},
                 'lines':[['deep']],'grid':[[{'street':'hidden'}]],'addresses':[[{'street':'hidden'}]],
                 'ann@mail.example':'hidden','address':{'bea@mail.example':'hidden'},
                 'contact':[[{'name':'hidden'}]]}""");

        assertThat(texts(values)).containsExactly("id=C-1", "lines[][]=deep");
    }

    @Test
    void nothingIsReadBeyondTheEnginesDepth() {
        ObjectNode root = JsonMapper.shared().createObjectNode();
        ObjectNode at = root;
        for (int i = 0; i < 25; i++) {
            at.put("note", "level " + i);
            at = at.putObject("next");
        }
        StringBuilder arrays = new StringBuilder("'deep'");
        for (int i = 0; i < 20; i++) {
            arrays.insert(0, '[').append(']');
        }

        var values = ComparableValues.of(root, Chain.class, RESOLVER, Optional.empty(), Optional.empty());

        // The engine scrubs depth 0 to 16 and refuses the next.
        assertThat(values).hasSize(17);
        assertThat(texts(read(Customer.class, "{'lines':" + arrays + "}"))).isEmpty();
    }

    @Test
    void aTreeOrValueOfTheWrongShapeIsSkippedWithoutAnError() {
        assertThat(ComparableValues.of(StringNode.valueOf("x"), Customer.class, RESOLVER, Optional.empty(), Optional.empty()))
                .isEmpty();
        assertThat(compared(read(Customer.class, "{'id':{'a':1},'address':'flat','names':{'a':'b'},"
                + "'guarantor':{'id':['G'],'name':'Bea'}}"))).isEmpty();
    }

    private static String number(JsonNode value) {
        ObjectNode body = JsonMapper.shared().createObjectNode();
        body.set("amount", value);
        var values = ComparableValues.of(body, Figure.class, RESOLVER, Optional.empty(), Optional.empty());
        return values.isEmpty() ? null : values.get(0).compared();
    }

    private static String decimal(String value) {
        return number(DecimalNode.valueOf(new BigDecimal(value)));
    }

    @Test
    void aNumberIsComparedByItsValueAsPlainDigits() {
        assertThat(List.of(decimal("1200"), decimal("1200.00"), decimal("1.2E+3"), number(LongNode.valueOf(1200)),
                number(DoubleNode.valueOf(1200.0)), number(FloatNode.valueOf(1200f)),
                number(BigIntegerNode.valueOf(BigInteger.valueOf(1200))))).containsOnly("1200");
        assertThat(number(DoubleNode.valueOf(10000000.5))).isEqualTo("10000000.5");
        assertThat(number(FloatNode.valueOf(0.1f))).isEqualTo("0.1");
        assertThat(decimal("-0.000500")).isEqualTo("-0.0005");
        assertThat(decimal("0E-1000000000")).isEqualTo("0");
        assertThat(number(DoubleNode.valueOf(-0.0))).isEqualTo("0");
        assertThat(number(DoubleNode.valueOf(Double.NaN))).isEqualTo("NaN");
    }

    @Test
    void aBooleanIsTrueOrFalseAndATextIsAsWritten() {
        assertThat(number(BooleanNode.TRUE)).isEqualTo("true");
        assertThat(number(BooleanNode.FALSE)).isEqualTo("false");
        assertThat(number(StringNode.valueOf("1200.00"))).isEqualTo("1200.00");
    }

    @Test
    void aNumberLongerThanSixtyFourCharactersKeepsItsShortForm() {
        assertThat(decimal("1E+63")).isEqualTo("1" + "0".repeat(63));
        assertThat(decimal("1E+64")).isEqualTo("1E+64");
        assertThat(decimal("-1E+63")).isEqualTo("-1E+63");
        assertThat(decimal("1E-62")).isEqualTo("0." + "0".repeat(61) + "1");
        assertThat(decimal("1E-63")).isEqualTo("1E-63");
        assertThat(number(BigIntegerNode.valueOf(BigInteger.TEN.pow(100)))).isEqualTo("1E+100");
        assertThat(decimal("1.00E+100")).isEqualTo("1E+100");
        assertThat(number(DoubleNode.valueOf(1e100))).isEqualTo("1E+100");
        assertThat(number(BigIntegerNode.valueOf(BigInteger.TEN.pow(200_000).multiply(BigInteger.valueOf(7)))))
                .isEqualTo("7E+200000");
    }

    @Test
    void anExponentOfABillionDoesNotBuildItsDigits() {
        assertThat(decimal("1E+1000000000")).isEqualTo("1E+1000000000");
        assertThat(decimal("1E-1000000000")).isEqualTo("1E-1000000000");
        assertThat(number(DecimalNode.valueOf(new BigDecimal(BigInteger.valueOf(100), Integer.MIN_VALUE))))
                .isEqualTo("1E2147483650");
    }

    // OD-378-4: the id the source was asked for is the record's own too.
    @Test
    void theRequestedIdIsTheRecordsOwnSubjectForASiblingANestedObjectAndARecordWithNone() {
        var loan = "{'customerId':'APP-7','guarantorId':'C-1','guarantorName':'Ann'}";
        var other = "{'customerId':'APP-7','guarantorId':'G-9','guarantorName':'Bea'}";
        var nested = "{'id':'APP-7','guarantor':{'id':'C-1','name':'Ann'}}";
        var anonymous = "{'guarantor':{'id':'C-1','name':'Ann'}}";

        assertThat(compared(read(Loan.class, loan, "C-1"))).containsExactly("guarantorName=Ann");
        assertThat(compared(read(Loan.class, other, "C-1"))).isEmpty();
        assertThat(compared(read(Customer.class, nested, "C-1"))).containsExactly("guarantor.name=Ann");
        assertThat(compared(read(Anonymous.class, anonymous, "C-1"))).containsExactly("guarantor.name=Ann");
        assertThat(ComparableValues.ownRootFields(() -> json(loan), Loan.class, RESOLVER, Optional.empty(),
                Optional.of("C-1"))).extracting(FieldMetadata::fieldName).contains("guarantorName");
        // A blank id is none, so it matches no blank sibling.
        assertThat(compared(read(Loan.class, "{'guarantorId':' ','guarantorName':'Bea'}", " "))).isEmpty();
    }

    // OD-379-5: a number id matches the requested id, which is a text, by its plain form only.
    @Test
    void aNumberIdMatchesTheRequestedIdByItsPlainFormOnly() {
        JsonNode decimal = DecimalNode.valueOf(new BigDecimal("1200.00").stripTrailingZeros());
        JsonNode floating = DoubleNode.valueOf(1200.0);

        assertThat(ofNumberId(decimal, "1200")).containsExactly("guarantorName=Ann", "guarantor.name=Bea");
        assertThat(ofNumberId(floating, "1200")).containsExactly("guarantorName=Ann", "guarantor.name=Bea");
        assertThat(ofNumberId(floating, "1200.0")).isEmpty();
    }

    /** The values compared as the record's own, in records whose own id is another one. */
    private static List<String> ofNumberId(JsonNode id, String requestedId) {
        ObjectNode loan = (ObjectNode) json("{'customerId':'APP-7','guarantorName':'Ann'}");
        loan.set("guarantorId", id);
        ObjectNode customer = (ObjectNode) json("{'id':'APP-7','guarantor':{'name':'Bea'}}");
        ((ObjectNode) customer.get("guarantor")).set("id", id);
        List<String> out = new java.util.ArrayList<>(compared(ComparableValues.of(loan, Loan.class, RESOLVER,
                Optional.empty(), Optional.of(requestedId))));
        out.addAll(compared(ComparableValues.of(customer, Customer.class, RESOLVER, Optional.empty(),
                Optional.of(requestedId))));
        return out;
    }

    private static List<ComparableValues.Value> read(Class<?> type, String body, String requestedId) {
        return ComparableValues.of(json(body), type, RESOLVER, Optional.empty(), Optional.of(requestedId));
    }

    @Test
    void theRootFieldsOfTheRecordsOwnSubject() {
        var fields = ComparableValues.ownRootFields(
                () -> json("{'customerId':'C-1','guarantorId':'G-9','holder':'Ann','guarantorName':'Bea'}"),
                Loan.class, RESOLVER, Optional.empty(), Optional.empty());

        assertThat(fields).extracting(FieldMetadata::fieldName)
                .containsExactly("customerId", "guarantorId", "holder");
    }

    @Test
    void aRootFieldTheWalkDescendsIntoIsNotOneOfThem() {
        var fields = ComparableValues.ownRootFields(
                () -> json("""
                        {'id':'C-1','guarantor':{'id':'G-9','name':'Bea'},'home':{'street':'One Way'},
                         'previous':[{'street':'Two Way'}],'names':['Ann','Annie']}"""),
                Household.class, RESOLVER, Optional.empty(), Optional.empty());

        assertThat(fields).extracting(FieldMetadata::fieldName).containsExactly("id", "names");
    }

    private static List<String> householdFields(String body) {
        return ComparableValues.ownRootFields(() -> json(body), Household.class, RESOLVER, Optional.empty(), Optional.empty())
                .stream().map(FieldMetadata::fieldName).toList();
    }

    // Another source may hold an object under the name, and identity is looked up by name alone.
    @Test
    void aDescendableRootFieldThatHoldsNoLeafHereIsNotOneOfThem() {
        assertThat(householdFields("{'id':'C-1','guarantor':null,'home':null,'previous':null}"))
                .containsExactly("id", "names");
        assertThat(householdFields("{'id':'C-1'}")).containsExactly("id", "names");
        assertThat(householdFields("{'id':'C-1','previous':[]}")).containsExactly("id", "names");
        assertThat(householdFields("{'id':'C-1','home':' ','previous':[null,[],[[{'street':'Two Way'}]]]}"))
                .containsExactly("id", "names");
        assertThat(householdFields("{'id':'C-1','previous':['Two Way',{'street':'Far Road'}]}"))
                .containsExactly("id", "names");
    }

    @Test
    void aDescendableRootFieldHeldAsALeafIsOneOfThem() {
        assertThat(householdFields("{'id':'C-1','guarantor':'Bea','home':7,'previous':[null,['Two Way']]}"))
                .containsExactly("id", "guarantor", "home", "previous", "names");
    }

    @Test
    void aValueIsNeverPrinted() {
        assertThat(read(Customer.class, "{'names':['Ann Quill']}").toString()).doesNotContain("Quill");
    }
}
