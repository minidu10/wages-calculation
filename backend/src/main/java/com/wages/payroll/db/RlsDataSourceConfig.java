package com.wages.payroll.db;

import javax.sql.DataSource;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wraps the application DataSource (runtime role {@code payroll_app}) with
 * {@link RlsContextDataSource}. Flyway uses its own owner-credential DataSource
 * ({@code spring.flyway.user}), which is not a bean and is therefore not wrapped.
 */
@Configuration(proxyBeanMethods = false)
public class RlsDataSourceConfig {

    @Bean
    static BeanPostProcessor rlsContextDataSourcePostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof DataSource dataSource && !(bean instanceof RlsContextDataSource)) {
                    return new RlsContextDataSource(dataSource);
                }
                return bean;
            }
        };
    }
}
