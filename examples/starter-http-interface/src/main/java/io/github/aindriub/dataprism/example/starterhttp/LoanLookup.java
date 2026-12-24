package io.github.aindriub.dataprism.example.starterhttp;

import io.github.aindriub.dataprism.annotations.DataPrismSource;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** The whole source: Data Prism implements this interface over {@code dataprism.sources.loans.base-url}. */
@DataPrismSource(name = "loans")
public interface LoanLookup {

    @PostExchange("/loans/lookup")
    Loan lookup(@RequestBody LoanQuery query);

    /** Sent as {@code {"loanId":"<subject>"}}. */
    record LoanQuery(String loanId) {
    }
}
