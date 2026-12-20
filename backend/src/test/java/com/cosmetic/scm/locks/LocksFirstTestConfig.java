package com.cosmetic.scm.locks;

import org.hibernate.cfg.AvailableSettings;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class LocksFirstTestConfig {
    @Bean
    LocksFirstAspect locksFirstAspect() {
        return new LocksFirstAspect();
    }

    @Bean
    HibernatePropertiesCustomizer locksFirstInspector() {
        return properties -> properties.put(AvailableSettings.STATEMENT_INSPECTOR, new LocksFirstStatementInspector());
    }
}
