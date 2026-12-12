package com.alejandro.mtoconfiguration.core.exception;

import com.alejandro.mtoconfiguration.core.exception.web.ApiErrorConfiguration;
import com.alejandro.mtoconfiguration.core.exception.web.ErrorCatalog;
import com.alejandro.mtoconfiguration.core.exception.web.ProblemDetailFactory;
import com.alejandro.mtoconfiguration.model.commons.Alert;
import com.alejandro.mtoconfiguration.validator.commons.ErrorCodes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import com.alejandro.mtoconfiguration.configuration.security.KeycloakJwtAuthenticationConverter;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import com.alejandro.mtoconfiguration.repository.feign.config.ServiceAccountTokenException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Verifica el JSON que sale de verdad por HTTP, no solo las piezas por separado: el contrato de
 * error es lo que ve el cliente, y es lo que hay que fijar.
 */
// El slice solo debe montar la traducción de errores. Se excluye el convertidor de JWT porque
// arrastra la configuración de seguridad, que no interviene en el contrato de error.
@WebMvcTest(controllers = RestExceptionHandlerTest.ProbeController.class,
        excludeAutoConfiguration = {
                SecurityAutoConfiguration.class,
                ServletWebSecurityAutoConfiguration.class,
                SecurityFilterAutoConfiguration.class,
                OAuth2ResourceServerAutoConfiguration.class,
                OAuth2ResourceServerWebSecurityAutoConfiguration.class,
                // El cliente OAuth2 (llamadas salientes a otros servicios) trae su propia cadena de
                // filtros bajo @ConditionalOnDefaultWebSecurity. En la aplicación cede ante la
                // nuestra, pero este slice excluye la seguridad a propósito y ahí sí se activaría,
                // pidiendo un HttpSecurity que aquí no existe.
                OAuth2ClientAutoConfiguration.class,
                OAuth2ClientWebSecurityAutoConfiguration.class
        },
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = KeycloakJwtAuthenticationConverter.class))
@AutoConfigureMockMvc(addFilters = false)
@Import({RestExceptionHandlerTest.ProbeController.class, RestExceptionHandler.class,
        ProblemDetailFactory.class, ErrorCatalog.class, ApiErrorConfiguration.class})
class RestExceptionHandlerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("una validación fallida devuelve 400 con el detalle campo a campo")
    void validacionDevuelve400ConDetallePorCampo() throws Exception {
        mockMvc.perform(get("/probe/validation"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value(ErrorCodes.VALIDATION_FAILED))
                .andExpect(jsonPath("$.title").value("Petición inválida"))
                .andExpect(jsonPath("$.instance").value("/probe/validation"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.retryable").value(false))
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[0].field").value("tracks[0].name"))
                .andExpect(jsonPath("$.errors[0].code").value(ErrorCodes.VALIDATION_REQUIRED_FIELD))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("tracks[0].name")))
                .andExpect(jsonPath("$.errors[1].field").value("kp"))
                .andExpect(jsonPath("$.errors[1].code").value(ErrorCodes.VALIDATION_OUT_OF_RANGE));
    }

    @Test
    @DisplayName("el mensaje de rango se formatea con el mínimo y el máximo")
    void elMensajeDeRangoLlevaSusArgumentos() throws Exception {
        mockMvc.perform(get("/probe/validation"))
                .andExpect(jsonPath("$.errors[1].message").value(allOf(
                        containsString("kp"), containsString("1"), containsString("200"))));
    }

    @Test
    @DisplayName("dos campos que incumplen la misma regla son dos errores, no uno")
    void noColapsaErroresDelMismoCodigo() throws Exception {
        mockMvc.perform(get("/probe/same-code"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[*].field", containsInAnyOrder("name", "enabled")));
    }

    @Test
    @DisplayName("un codigo repetido (restriccion de integridad) es un 409, no un 500")
    void integridadDevuelve409() throws Exception {
        mockMvc.perform(get("/probe/duplicate"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(ErrorCodes.DUPLICATED_RESOURCE))
                .andExpect(jsonPath("$.detail").value(containsString("conflicto")))
                .andExpect(jsonPath("$.detail").value(not(containsString("ux_pole_type_code"))))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    /**
     * El pool no da una conexión dentro de {@code spring.datasource.hikari.connection-timeout} (10 s,
     * por debajo de los 15 s del gateway): Spring lo dice con {@code CannotCreateTransactionException},
     * y es transitorio. Antes era el 500 {@code TEC-999} del cajón de sastre.
     */
    @Test
    @DisplayName("sin conexion del pool a tiempo es un 503 con Retry-After, no un 500")
    void sinConexionDelPoolDevuelve503ConRetryAfter() throws Exception {
        mockMvc.perform(get("/probe/no-connection"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value(ErrorCodes.DATABASE_UNAVAILABLE))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.detail").value(not(containsString("HikariPool"))));
    }

    @Test
    @DisplayName("la base que no responde es el mismo 503, sin contar el detalle tecnico")
    void laBaseQueNoRespondeDevuelve503() throws Exception {
        mockMvc.perform(get("/probe/database-down"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value(ErrorCodes.DATABASE_UNAVAILABLE))
                .andExpect(jsonPath("$.detail").value(not(containsString("Connection refused"))));
    }

    @Test
    @DisplayName("no poder pedir el token de la cuenta de servicio es un 502, no un 500")
    void sinTokenDeLaCuentaDeServicioDevuelve502() throws Exception {
        mockMvc.perform(get("/probe/no-service-token"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value(ErrorCodes.INTEGRATION_ERROR))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.detail").value(containsString("Keycloak")))
                .andExpect(jsonPath("$.detail").value(not(containsString("mto-services"))));
    }

    @Test
    @DisplayName("un argumento invalido de un servicio es un 400 con su mensaje")
    void argumentoInvalidoDevuelve400() throws Exception {
        mockMvc.perform(get("/probe/illegal-argument"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCodes.VALIDATION_FAILED))
                .andExpect(jsonPath("$.detail").value("PoleType code is required"));
    }

    @Test
    void recursoNoEncontradoDevuelve404() throws Exception {
        mockMvc.perform(get("/probe/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCodes.RESOURCE_NOT_FOUND))
                .andExpect(jsonPath("$.title").value("Recurso no encontrado"));
    }

    @Test
    @DisplayName("un conflicto de concurrencia es 409 y se marca como reintentable")
    void concurrenciaDevuelve409Reintentable() throws Exception {
        mockMvc.perform(get("/probe/concurrency"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(ErrorCodes.CONCURRENCY_CONFLICT))
                .andExpect(jsonPath("$.retryable").value(true));
    }

    @Test
    @DisplayName("un error inesperado no filtra el mensaje interno, solo el traceId")
    void errorInesperadoNoFiltraDetalleInterno() throws Exception {
        mockMvc.perform(get("/probe/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(ErrorCodes.UNEXPECTED_ERROR))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.detail").value(not(containsString("SELECT"))))
                .andExpect(jsonPath("$.detail").value(not(containsString("PASSWORD"))))
                .andExpect(jsonPath("$.exception").doesNotExist());
    }

    @Test
    @DisplayName("todas las respuestas de error comparten la misma forma")
    void todasLasRespuestasCompartenForma() throws Exception {
        for (String path : List.of("/probe/validation", "/probe/not-found", "/probe/concurrency", "/probe/boom")) {
            mockMvc.perform(get(path))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type").isNotEmpty())
                    .andExpect(jsonPath("$.title").isNotEmpty())
                    .andExpect(jsonPath("$.status").isNotEmpty())
                    .andExpect(jsonPath("$.code").isNotEmpty())
                    .andExpect(jsonPath("$.traceId").isNotEmpty())
                    .andExpect(jsonPath("$.timestamp").isNotEmpty())
                    .andExpect(jsonPath("$.instance").value(path));
        }
    }

    @Test
    @DisplayName("una excepción con código del catálogo usa su estado y rellena la plantilla")
    void excepcionConCodigoDelCatalogo() throws Exception {
        mockMvc.perform(get("/probe/business"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(ErrorCodes.BUSINESS_RULE_VIOLATION))
                .andExpect(jsonPath("$.detail").value("Regla de negocio violada: El paquete ya está cerrado"));
    }

    @Test
    @DisplayName("un valor repetido que detecta un servicio es el mismo 409 BUS-002 que el de un índice único, con su campo en el detalle")
    void valorRepetidoDetectadoPorUnServicio() throws Exception {
        mockMvc.perform(get("/probe/duplicate-name"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(ErrorCodes.DUPLICATED_RESOURCE))
                .andExpect(jsonPath("$.detail").value("El valor del campo 'name' está repetido"));
    }

    @Test
    @DisplayName("borrar algo de lo que cuelgan cosas vivas es un 409 BUS-002 que dice qué cuelga y cuánto, en el detalle y en dependents")
    void borrarConAlgoColgando() throws Exception {
        mockMvc.perform(get("/probe/in-use"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(ErrorCodes.DUPLICATED_RESOURCE))
                .andExpect(jsonPath("$.detail").value("No se puede borrar la vía: tiene 412 perfiles y 3 seccionadores."))
                .andExpect(jsonPath("$.dependents", hasSize(2)))
                .andExpect(jsonPath("$.dependents[0].type").value("profiles"))
                .andExpect(jsonPath("$.dependents[0].count").value(412))
                .andExpect(jsonPath("$.dependents[1].type").value("disconnectors"))
                .andExpect(jsonPath("$.dependents[1].count").value(3));
    }

    @Test
    @DisplayName("si lo que no se puede borrar se quitó del PUT de su padre, errors[] dice de qué colección")
    void quitarDelPutConAlgoColgando() throws Exception {
        mockMvc.perform(get("/probe/in-use-removed"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(ErrorCodes.DUPLICATED_RESOURCE))
                .andExpect(jsonPath("$.detail").value("No se puede quitar la vía 3: tiene 2 perfiles."))
                .andExpect(jsonPath("$.dependents[0].type").value("profiles"))
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value("tracks"))
                .andExpect(jsonPath("$.errors[0].code").value(ErrorCodes.DUPLICATED_RESOURCE))
                .andExpect(jsonPath("$.errors[0].message").value("No se puede quitar la vía 3: tiene 2 perfiles."));
    }

    @Test
    @DisplayName("ningún marcador de plantilla llega al cliente")
    void ningunMarcadorLlegaAlCliente() throws Exception {
        for (String path : List.of("/probe/validation", "/probe/business", "/probe/not-found",
                "/probe/concurrency", "/probe/boom")) {
            mockMvc.perform(get(path))
                    .andExpect(jsonPath("$.detail").value(not(containsString("%s"))))
                    .andExpect(jsonPath("$.detail").value(not(containsString("%d"))));
        }
    }

    @Test
    @DisplayName("una excepción de servicio sin código del catálogo es un fallo interno")
    void excepcionDeServicioSinCodigoEsInterna() throws Exception {
        mockMvc.perform(get("/probe/plain-base"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(ErrorCodes.UNEXPECTED_ERROR))
                .andExpect(jsonPath("$.detail").value(not(containsString("CriteriaSearchRepository"))));
    }

    @Test
    @DisplayName("los mensajes en castellano viajan en UTF-8, no mutilados")
    void losMensajesViajanEnUtf8() throws Exception {
        var response = mockMvc.perform(get("/probe/validation")).andReturn().getResponse();

        assertThat(response.getCharacterEncoding()).isEqualToIgnoringCase("UTF-8");
        assertThat(new String(response.getContentAsByteArray(), StandardCharsets.UTF_8))
                .contains("Petición inválida")
                .contains("está fuera del rango");
    }

    @Test
    @DisplayName("el traceId de la respuesta es el que permite localizar el fallo en el log")
    void cadaRespuestaLlevaSuPropioTraceId() throws Exception {
        String first = traceIdOf("/probe/boom");
        String second = traceIdOf("/probe/boom");

        assertThat(first).isNotBlank().isNotEqualTo(second);
    }

    private String traceIdOf(String path) throws Exception {
        return com.jayway.jsonpath.JsonPath.read(
                mockMvc.perform(get(path)).andReturn().getResponse().getContentAsString(), "$.traceId");
    }

    @RestController
    static class ProbeController {

        @GetMapping("/probe/validation")
        String validation() {
            throw new ValidationException(List.of(
                    Alert.ofDanger(ErrorCodes.VALIDATION_REQUIRED_FIELD, "tracks[0].name"),
                    Alert.ofDanger(ErrorCodes.VALIDATION_OUT_OF_RANGE, "kp", "1", "200")));
        }

        @GetMapping("/probe/same-code")
        String sameCode() {
            throw new ValidationException(List.of(
                    Alert.ofDanger(ErrorCodes.VALIDATION_REQUIRED_FIELD, "name"),
                    Alert.ofDanger(ErrorCodes.VALIDATION_REQUIRED_FIELD, "enabled")));
        }

        @GetMapping("/probe/business")
        String business() {
            throw new BaseException(Alert.ofDanger(
                    ErrorCodes.BUSINESS_RULE_VIOLATION, "El paquete ya está cerrado"));
        }

        /** Lo que lanza {@code DeletionGuard}: el borrado de un maestro con algo vivo colgando. */
        @GetMapping("/probe/in-use")
        String inUse() {
            throw new EntityInUseException("No se puede borrar la vía: tiene 412 perfiles y 3 seccionadores.",
                    List.of(new EntityInUseException.Dependent("profiles", 412),
                            new EntityInUseException.Dependent("disconnectors", 3)));
        }

        /** Lo mismo, cuando el hijo se quitó del {@code PUT} de su padre. */
        @GetMapping("/probe/in-use-removed")
        String inUseRemoved() {
            throw new EntityInUseException("No se puede quitar la vía 3: tiene 2 perfiles.",
                    List.of(new EntityInUseException.Dependent("profiles", 2)), "tracks");
        }

        /** Lo que lanza {@code DisconnectorNaturalKeyGuard}: la clave natural que no es un índice. */
        @GetMapping("/probe/duplicate-name")
        String duplicateName() {
            throw new BaseException(Alert.ofDanger(ErrorCodes.DUPLICATED_RESOURCE, "name"));
        }

        @GetMapping("/probe/plain-base")
        String plainBase() {
            throw new BaseException("Search method not implemented (CriteriaSearchRepository is null)");
        }

        @GetMapping("/probe/not-found")
        String notFound() {
            throw new NotFoundException("No existe la vía 42");
        }

        @GetMapping("/probe/duplicate")
        void duplicate() {
            throw new DataIntegrityViolationException("could not execute statement",
                    new RuntimeException("duplicate key value violates unique constraint \"ux_pole_type_code\""));
        }

        /** Lo que lanza Spring cuando Hikari no da una conexión a tiempo. */
        @GetMapping("/probe/no-connection")
        void noConnection() {
            throw new CannotCreateTransactionException("Could not open JPA EntityManager for transaction",
                    new java.sql.SQLTransientConnectionException(
                            "HikariPool-1 - Connection is not available, request timed out after 10000ms"));
        }

        @GetMapping("/probe/database-down")
        void databaseDown() {
            throw new DataAccessResourceFailureException("Unable to acquire JDBC Connection",
                    new java.net.ConnectException("Connection refused"));
        }

        @GetMapping("/probe/no-service-token")
        void noServiceToken() {
            throw new ServiceAccountTokenException("mto-services",
                    new OAuth2AuthorizationException(new OAuth2Error("invalid_token_response")));
        }

        @GetMapping("/probe/illegal-argument")
        void illegalArgument() {
            throw new IllegalArgumentException("PoleType code is required");
        }

        @GetMapping("/probe/concurrency")
        String concurrency() {
            throw new ConcurrencyException("validation.lock.notLastVersion");
        }

        @GetMapping("/probe/boom")
        String boom() {
            throw new IllegalStateException("SELECT * FROM USERS WHERE PASSWORD='hunter2'");
        }
    }
}
