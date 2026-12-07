package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class DeletionConfiguration {

    /**
     * Time as a dependency, so a test can state what "after the grace period" means
     * instead of waiting for it.
     */
    @Bean
    @ConditionalOnMissingBean
    Clock deletionClock() {
        return Clock.systemUTC();
    }
}
