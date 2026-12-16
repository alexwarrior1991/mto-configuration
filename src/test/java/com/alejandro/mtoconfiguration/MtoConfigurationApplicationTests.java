package com.alejandro.mtoconfiguration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MtoConfigurationApplicationTests.TestConfiguration.class)
class MtoConfigurationApplicationTests {

    @Autowired
    private Environment environment;

    @Test
    void contextLoads() {
    }

    /**
     * Ni el broker ni Redis se esperan con los plazos por defecto de sus clientes (60 s para abrir la
     * conexion con RabbitMQ; 10 s para conectar y 60 s por comando en Lettuce): application.yaml fija
     * los tres, con las claves que lee Spring Boot.
     */
    @Test
    void niElBrokerNiRedisSeEsperanSinPlazo() {
        assertThat(environment.getProperty("spring.rabbitmq.connection-timeout", Duration.class))
                .isEqualTo(Duration.ofSeconds(5));
        assertThat(environment.getProperty("spring.data.redis.connect-timeout", Duration.class))
                .isEqualTo(Duration.ofSeconds(1));
        assertThat(environment.getProperty("spring.data.redis.timeout", Duration.class))
                .isEqualTo(Duration.ofSeconds(1));
    }

    @Configuration
    static class TestConfiguration {
    }

}
