package com.payengine.workspace;

import java.time.Clock;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Separates the workspaces in a service whose tables have a {@code workspace_id} and row-level
 * security. The service creates both with its own migration.
 */
@AutoConfiguration(afterName = "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration")
public class WorkspaceAutoConfiguration {

    /** Static, because it has to exist before the data source does. */
    @Bean
    static BeanPostProcessor workspaceDataSourcePostProcessor() {
        return new BeanPostProcessor() {

            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof DataSource pool && !(bean instanceof WorkspaceDataSource)
                        ? new WorkspaceDataSource(pool) : bean;
            }
        };
    }

    @Bean
    Workspaces workspaces(JdbcClient jdbc, PlatformTransactionManager transactionManager,
            ObjectProvider<WorkspaceInitializer> initializers, ObjectProvider<Clock> clock) {
        return new Workspaces(jdbc, transactionManager, initializers.orderedStream().toList(),
                clock.getIfAvailable(Clock::systemUTC));
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = Type.SERVLET)
    static class Web {

        @Bean
        WorkspaceFilter workspaceFilter() {
            return new WorkspaceFilter();
        }
    }
}
