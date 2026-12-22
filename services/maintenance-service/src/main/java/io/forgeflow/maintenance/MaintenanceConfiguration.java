package io.forgeflow.maintenance;

import io.forgeflow.maintenance.domain.PriorityPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableResilientMethods
class MaintenanceConfiguration {

    @Bean
    PriorityPolicy priorityPolicy() {
        return PriorityPolicy.BY_CRITICALITY;
    }

    @Bean
    TransactionOperations transactionOperations(PlatformTransactionManager transactionManager) {
        return new TransactionTemplate(transactionManager);
    }
}
