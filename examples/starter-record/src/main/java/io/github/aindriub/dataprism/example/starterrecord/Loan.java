package io.github.aindriub.dataprism.example.starterrecord;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;

/** The whole source: Data Prism generates {@code GET <base-url>/loans/<subject>}. */
@DataPrismSource(name = "loans", path = "/loans/{subject}")
@LlmExposedModel
public record Loan(
        @InternalIdentifier String loanId,
        @SensitiveData(classifications = DataClassification.PII,
                namespace = PrivacyNamespace.PERSON_NAME,
                suggestedAction = PrivacyAction.SYNTHESIZE) String borrower,
        @NonSensitive(reason = "enumerated loan state") String status) {
}
