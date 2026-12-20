package dev.challenge.portability;

import dev.challenge.portability.adapter.central.CentralProperties;
import dev.challenge.portability.application.ProcessingProperties;
import org.springframework.context.annotation.Configuration;

/** Fails startup if a claim could expire while its Central call is still running. */
@Configuration(proxyBeanMethods = false)
class ProcessingSettingsCheck {

    ProcessingSettingsCheck(ProcessingProperties processing, CentralProperties central) {
        if (processing.claimDuration().compareTo(central.connectTimeout().plus(central.readTimeout())) <= 0) {
            throw new IllegalStateException("operations.processing.claim-duration must exceed central.connect-timeout"
                    + " plus central.read-timeout, or a slow call could be processed twice.");
        }
    }
}
