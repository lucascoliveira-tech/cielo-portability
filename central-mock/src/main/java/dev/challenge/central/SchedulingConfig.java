package dev.challenge.central;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Disabled in tests so that decisions are triggered explicitly and deterministically. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "central.simulation.scheduler-enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {
}
