package com.agentpay;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import javax.sql.DataSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Starts the app with a temporary PostgreSQL. All data disappears when you stop it. */
public class LocalRun {
    public static void main(String[] args) {
        SpringApplication.from(AgentPayApplication::main).with(TemporaryDatabase.class).run(args);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TemporaryDatabase {
        @Bean(destroyMethod = "close")
        EmbeddedPostgres postgres() throws IOException {
            return EmbeddedPostgres.start();
        }

        @Bean
        DataSource dataSource(EmbeddedPostgres postgres) {
            return postgres.getPostgresDatabase();
        }
    }
}
