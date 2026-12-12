package com.alejandro.mtoconfiguration.repository.feign;

import com.alejandro.mtoconfiguration.configuration.security.KeycloakHttpProperties;
import com.alejandro.mtoconfiguration.repository.feign.config.FeignSecurityConfiguration;
import com.alejandro.mtoconfiguration.repository.feign.config.ServiceAccountTokenException;
import com.alejandro.mtoconfiguration.repository.feign.config.ServiceAccountTokenInterceptor;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import feign.Feign;
import feign.Param;
import feign.RequestLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Ejercita la cadena entera de una llamada saliente —cliente Feign, interceptor, gestor de clientes
 * autorizados y endpoint de token— contra un servidor simulado, sin depender de que el servicio
 * destino exista todavía.
 *
 * <p>Es lo que sustituye al mecanismo anterior, que pedía un token por invocación mediante el
 * <i>grant</i> {@code password} con usuario y contraseña de servicio guardados en configuración.</p>
 */
class ServiceAccountTokenInterceptorTest {

    private static final String REGISTRATION_ID = "mto-services";

    private HttpServer servidor;
    private String urlBase;

    /** Cuántas veces se ha pedido un token: es lo que demuestra que hay caché. */
    private final AtomicInteger tokensEmitidos = new AtomicInteger();

    /** Cabecera Authorization que ha recibido el servicio destino. */
    private volatile String autorizacionRecibida;

    interface ServicioRemoto {
        @RequestLine("GET /recursos/{id}")
        String obtener(@Param("id") long id);
    }

    @BeforeEach
    void levantarServidor() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        servidor.createContext("/token", intercambio -> {
            tokensEmitidos.incrementAndGet();
            responder(intercambio, 200, """
                    {"access_token":"token-de-servicio","token_type":"Bearer","expires_in":300}""");
        });

        servidor.createContext("/recursos/", intercambio -> {
            autorizacionRecibida = intercambio.getRequestHeaders().getFirst("Authorization");
            responder(intercambio, 200, "ok");
        });

        servidor.start();
        urlBase = "http://127.0.0.1:" + servidor.getAddress().getPort();
    }

    @AfterEach
    void pararServidor() {
        servidor.stop(0);
    }

    @Test
    @DisplayName("la llamada saliente viaja con el token de la cuenta de servicio")
    void laLlamadaVaConElTokenDeLaCuentaDeServicio() {
        ServicioRemoto cliente = clienteCon(gestorDeTokens());

        assertThat(cliente.obtener(1)).isEqualTo("ok");
        assertThat(autorizacionRecibida).isEqualTo("Bearer token-de-servicio");
    }

    /**
     * La regresión que motivaba el cambio: el interceptor anterior pedía un token nuevo al endpoint
     * de Keycloak en cada invocación, sin caché ni control de expiración.
     */
    @Test
    @DisplayName("varias llamadas reutilizan el mismo token: no se pide uno por invocación")
    void variasLlamadasReutilizanElMismoToken() {
        ServicioRemoto cliente = clienteCon(gestorDeTokens());

        cliente.obtener(1);
        cliente.obtener(2);
        cliente.obtener(3);

        assertThat(tokensEmitidos).hasValue(1);
    }

    @Test
    @DisplayName("una cabecera Authorization ya puesta se respeta")
    void unaCabeceraYaPuestaSeRespeta() {
        ServicioRemoto cliente = Feign.builder()
                .requestInterceptor(template -> template.header("Authorization", "Bearer token-propagado"))
                .requestInterceptor(new ServiceAccountTokenInterceptor(gestorDeTokens(), REGISTRATION_ID))
                .target(ServicioRemoto.class, urlBase);

        cliente.obtener(1);

        assertThat(autorizacionRecibida).isEqualTo("Bearer token-propagado");
        assertThat(tokensEmitidos).hasValue(0);
    }

    /**
     * Antes, un fallo al obtener el token dejaba la cabecera literal {@code "null null"} y el error
     * se manifestaba como un 401 del servicio remoto, lejos de su causa.
     */
    @Test
    @DisplayName("si no hay token la llamada falla aquí, no como un 401 del servicio remoto")
    void siNoHayTokenLaLlamadaFallaAqui() {
        // El endpoint de token apunta a un puerto donde no escucha nadie.
        ServicioRemoto cliente = clienteCon(gestorDeTokensCon("http://127.0.0.1:1/token"));

        assertThatThrownBy(() -> cliente.obtener(1))
                .isInstanceOfAny(ServiceAccountTokenException.class, RuntimeException.class)
                .hasMessageNotContainingAny("null null");

        assertThat(autorizacionRecibida).isNull();
    }

    /**
     * Un Keycloak que acepta la conexión y no contesta al pedir el token. El cliente de token por
     * defecto de Spring Security no tiene plazo: la llamada saliente, y quien la hacía, esperaba para
     * siempre. Con {@code app.keycloak.http.token-read-timeout} falla dentro de su plazo, y como lo
     * que es: no se pudo pedir el token.
     */
    @Test
    @DisplayName("un endpoint de token que no contesta falla dentro de su plazo, sin colgar la llamada")
    void unEndpointDeTokenQueNoContestaFallaDentroDeSuPlazo() throws Exception {
        try (ServerSocket mudo = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            ServicioRemoto cliente = clienteCon(gestorDeTokensCon(
                    "http://127.0.0.1:" + mudo.getLocalPort() + "/token", Duration.ofMillis(300)));

            assertTimeoutPreemptively(Duration.ofSeconds(5),
                    () -> assertThatThrownBy(() -> cliente.obtener(1))
                            .isInstanceOf(ServiceAccountTokenException.class)
                            .hasCauseInstanceOf(OAuth2AuthorizationException.class),
                    "La petición de token sigue sin plazo");

            assertThat(autorizacionRecibida).isNull();
        }
    }

    /**
     * {@code setRestClient} sustituye el cliente de token entero. Sin el manejador de errores de
     * OAuth2 y sus conversores, el rechazo de Keycloak dejaría de decir por qué.
     */
    @Test
    @DisplayName("el cliente de token con plazo sigue leyendo el error de OAuth2 de Keycloak")
    void elClienteDeTokenConPlazoSigueLeyendoElErrorDeOAuth2() {
        servidor.createContext("/token-deshabilitado", intercambio -> responder(intercambio, 400, """
                {"error":"unauthorized_client","error_description":"Client not enabled to retrieve service account"}"""));
        servidor.createContext("/token-rechazado", intercambio -> responder(intercambio, 401, """
                {"error":"invalid_client","error_description":"Invalid client or Invalid client credentials"}"""));

        // Un 400 con el error de OAuth2 lo lee OAuth2ErrorResponseErrorHandler: llega su código.
        assertThatThrownBy(() -> clienteCon(gestorDeTokensCon(urlBase + "/token-deshabilitado")).obtener(1))
                .isInstanceOf(ServiceAccountTokenException.class)
                .cause()
                .isInstanceOfSatisfying(OAuth2AuthorizationException.class,
                        e -> assertThat(e.getError().getErrorCode()).isEqualTo("unauthorized_client"));

        // Un 401 llega con su cuerpo (con HttpURLConnection se perdía): el motivo sigue a la vista.
        assertThatThrownBy(() -> clienteCon(gestorDeTokensCon(urlBase + "/token-rechazado")).obtener(1))
                .isInstanceOf(ServiceAccountTokenException.class)
                .cause()
                .isInstanceOfSatisfying(OAuth2AuthorizationException.class,
                        e -> assertThat(e.getError().getDescription()).contains("401").contains("invalid_client"));
    }

    private ServicioRemoto clienteCon(OAuth2AuthorizedClientManager gestor) {
        return Feign.builder()
                .requestInterceptor(new ServiceAccountTokenInterceptor(gestor, REGISTRATION_ID))
                .target(ServicioRemoto.class, urlBase);
    }

    private OAuth2AuthorizedClientManager gestorDeTokens() {
        return gestorDeTokensCon(urlBase + "/token");
    }

    private OAuth2AuthorizedClientManager gestorDeTokensCon(String tokenUri) {
        return gestorDeTokensCon(tokenUri, Duration.ofSeconds(5));
    }

    /** El gestor tal como lo monta la aplicación ({@link FeignSecurityConfiguration}), con estos plazos. */
    private OAuth2AuthorizedClientManager gestorDeTokensCon(String tokenUri, Duration plazo) {
        ClientRegistration registro = ClientRegistration.withRegistrationId(REGISTRATION_ID)
                .tokenUri(tokenUri)
                .clientId("mto-configuration-svc")
                .clientSecret("secreto-de-prueba")
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .build();

        ClientRegistrationRepository registros = new InMemoryClientRegistrationRepository(registro);

        return new FeignSecurityConfiguration().authorizedClientManager(
                registros, new InMemoryOAuth2AuthorizedClientService(registros),
                new KeycloakHttpProperties(plazo, plazo, plazo, plazo));
    }

    private static void responder(HttpExchange intercambio, int estado, String cuerpo) throws IOException {
        byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
        intercambio.getResponseHeaders().add("Content-Type", "application/json");
        intercambio.sendResponseHeaders(estado, bytes.length);

        try (OutputStream salida = intercambio.getResponseBody()) {
            salida.write(bytes);
        }
    }
}
