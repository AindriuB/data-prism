package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.Map;
import java.util.Optional;

/** Invented declarations the tests hand to the registrar. */
final class Fixtures {

    private Fixtures() {
    }

    /** The model every interface fixture reads. */
    @LlmExposedModel
    record Loan(
            @InternalIdentifier String loanId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE) String borrower,
            @NonSensitive(reason = "enumerated lifecycle state") String status) {
    }

    @DataPrismSource(name = "loans", path = "/loans/{subject}")
    @LlmExposedModel
    record RecordLoan(
            @InternalIdentifier String loanId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE) String borrower,
            @NonSensitive(reason = "enumerated lifecycle state") String status) {
    }

    record LoanQuery(String loanId) {
    }

    record TwoComponents(String loanId, String other) {
    }

    record LongComponent(Long loanId) {
    }

    // ---- allowed parameter shapes ----

    @DataPrismSource(name = "loans")
    interface PostWithRecordBody {
        @PostExchange(url = "/loans/lookup", headers = "X-Client-Version=1.4.0")
        Loan lookup(@RequestBody LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange(headers = "Accept=application/json")
    interface GetWithQueryParam {
        @HttpExchange(method = "GET", url = "/loans", headers = "X-Client-Version=1.4.0")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface GetWithPathVariable {
        @GetExchange("/loans/{id}")
        Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface GetWithHeader {
        @GetExchange("/loans/by-header")
        Loan lookup(@RequestHeader("X-Loan-Id") String id);
    }

    @DataPrismSource(name = "loans")
    interface PostWithStringBody {
        @PostExchange("/loans/lookup")
        Loan lookup(@RequestBody String id);
    }

    // ---- refused parameter shapes ----

    @DataPrismSource(name = "loans")
    interface IntegerParam {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") Integer id);
    }

    @DataPrismSource(name = "loans")
    interface TwoComponentBody {
        @PostExchange("/loans/lookup")
        Loan lookup(@RequestBody TwoComponents body);
    }

    @DataPrismSource(name = "loans")
    interface LongComponentBody {
        @PostExchange("/loans/lookup")
        Loan lookup(@RequestBody LongComponent body);
    }

    @DataPrismSource(name = "loans")
    interface UnannotatedString {
        @GetExchange("/loans")
        Loan lookup(String id);
    }

    @DataPrismSource(name = "loans")
    interface MapBody {
        @PostExchange("/loans/lookup")
        Loan lookup(@RequestBody Map<String, String> body);
    }

    // ---- other refused shapes ----

    @DataPrismSource(name = "loans")
    interface OptionalReturn {
        @GetExchange("/loans")
        Optional<Loan> lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface TwoMethods {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);

        @GetExchange("/others")
        Loan other(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface DefaultMethod {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);

        default Loan again(String id) {
            return lookup(id);
        }
    }

    @DataPrismSource(name = "loans", path = "/loans/{subject}")
    interface InterfaceWithPath {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface AbsoluteUrl {
        @GetExchange("https://elsewhere.example/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    /** Spring joins "/" and "/evil.example/x" with no slash added: the host must still come from base-url. */
    @DataPrismSource(name = "loans")
    @HttpExchange("/")
    interface JoinedHost {
        @GetExchange("/evil.example/x")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange("/")
    interface JoinedProtocolRelative {
        @GetExchange("//evil.example/x")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface RootPathVariable {
        @GetExchange("/{id}")
        Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface UnexposedReturn {
        @GetExchange("/loans")
        String lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans", path = "/loans/{subject}")
    record NotExposed(String loanId) {
    }

    @DataPrismSource(name = "loans", path = "/loans/{subject}")
    class NotARecord {
    }

    // ---- static headers, on the exchange and on the interface ----

    @DataPrismSource(name = "loans")
    interface MethodHeaderAccepted {
        @HttpExchange(method = "GET", url = "/loans", headers = {"x-client-VERSION=1.4.0", "user-agent=Tokenizer/2"})
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange(headers = {"X-CLIENT-NAME=loan-viewer", "User-Agent=Bearerless/1.0"})
    interface TypeHeaderAccepted {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface MethodHeaderByName {
        @HttpExchange(method = "GET", url = "/loans", headers = "X-Functions-Key=abc")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange(headers = "Ocp-Apim-Subscription-Key=abc")
    interface TypeHeaderByName {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface MethodHeaderByValue {
        @HttpExchange(method = "GET", url = "/loans", headers = "User-Agent=Bearer sentinel-secret-value")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange(headers = "User-Agent=Basic sentinel-secret-value")
    interface TypeHeaderByValue {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface SessionHeaderParam {
        @GetExchange("/loans")
        Loan lookup(@RequestHeader("X-Session-Id") String id);
    }

    @DataPrismSource(name = "loans")
    interface CommaListHeader {
        @HttpExchange(method = "GET", url = "/loans", headers = "User-Agent=agent/1, Bearer sentinel-secret-value")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface MethodHeaderJwtMidElement {
        @HttpExchange(method = "GET", url = "/loans", headers = "User-Agent=client/1.0 eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange(headers = "User-Agent=client/1.0 eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl")
    interface TypeHeaderJwtMidElement {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange(contentType = "application/json;note=\"Bearer sentinel-secret-value\"")
    interface TypeContentTypeCredential {
        @PostExchange("/loans/lookup")
        Loan lookup(@RequestBody LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    @HttpExchange(accept = "application/json;note=\"Bearer sentinel-secret-value\"")
    interface TypeAcceptCredential {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface StackedSessionHeaderParam {
        @GetExchange("/loans/{id}")
        Loan lookup(@PathVariable @RequestHeader("X-Session-Id") String id);
    }

    @DataPrismSource(name = "Loans")
    interface UppercaseName {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loan_api")
    interface UnderscoreName {
        @GetExchange("/loans")
        Loan lookup(@RequestParam("id") String id);
    }

    // ---- the outbound guard and the startup probe ----

    @DataPrismSource(name = "loans")
    interface ContentTypeCredential {
        @PostExchange(url = "/loans/lookup", contentType = "application/json;note=\"Bearer sentinel-secret-value\"")
        Loan lookup(@RequestBody LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface AcceptCredential {
        @GetExchange(url = "/loans", accept = "application/json;note=\"Bearer sentinel-secret-value\"")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface StaticNameAcme {
        @HttpExchange(method = "GET", url = "/loans", headers = "X-Client-Name=acme-42")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface StaticNameCorrelationValue {
        @HttpExchange(method = "GET", url = "/loans", headers = "X-Client-Name=abcdef0123456789abcd")
        Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface RecordBodyAlsoHeader {
        @PostExchange("/loans/lookup")
        Loan lookup(@RequestBody @RequestHeader("Authorization") LoanQuery query);
    }

    /** A record whose constructor rejects any subject that is not a loan id: the probe's sentinel is not one. */
    record StrictQuery(String loanId) {
        StrictQuery {
            if (!loanId.matches("L-\\d+")) {
                throw new IllegalArgumentException("not a loan id");
            }
        }
    }

    @DataPrismSource(name = "loans")
    interface StrictBody {
        @PostExchange("/loans/lookup")
        Loan lookup(@RequestBody StrictQuery query);
    }
}
