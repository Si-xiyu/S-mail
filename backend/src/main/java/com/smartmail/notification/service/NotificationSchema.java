package com.smartmail.notification.service;

import javax.sql.DataSource;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name = "spring.sql.init.mode", havingValue = "always")
class NotificationSchema {
    NotificationSchema(DataSource dataSource) {
        new ResourceDatabasePopulator(new ClassPathResource("db/mysql/11_notification_state.sql"))
                .execute(dataSource);
    }
}
