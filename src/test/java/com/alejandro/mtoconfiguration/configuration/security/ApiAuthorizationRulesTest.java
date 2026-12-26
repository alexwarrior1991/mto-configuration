package com.alejandro.mtoconfiguration.configuration.security;

import com.alejandro.mtoconfiguration.controller.commons.ConfigurationApiPaths;
import com.alejandro.mtoconfiguration.core.exception.web.ApiErrorConfiguration;
import com.alejandro.mtoconfiguration.core.exception.web.ErrorCatalog;
import com.alejandro.mtoconfiguration.core.exception.web.ProblemDetailFactory;
import com.alejandro.mtoconfiguration.controller.synchronous.lov.LovImportJobController;
import com.alejandro.mtoconfiguration.controller.synchronous.lov.commons.AbstractLovController;
import com.alejandro.mtoconfiguration.entity.jobs.AsyncJob;
import com.alejandro.mtoconfiguration.enums.jobs.JobStatus;
import com.alejandro.mtoconfiguration.enums.jobs.JobType;
import com.alejandro.mtoconfiguration.model.audit.EntityRevisionDTO;
import com.alejandro.mtoconfiguration.model.commons.LovDTO;
import com.alejandro.mtoconfiguration.service.infraestructure.jobs.LovImportJobResponseMapper;
import com.alejandro.mtoconfiguration.service.infraestructure.jobs.LovImportJobService;
import com.alejandro.mtoconfiguration.service.infraestructure.jobs.LovImportJobSubmission;
import com.alejandro.mtoconfiguration.service.lov.imports.LovMasterTemplate;
import com.alejandro.mtoconfiguration.service.lov.commons.LovCrudService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Antes de estas reglas, cualquier token válido del realm podía borrar cualquier dato maestro: la
 * cadena solo exigía estar autenticado. Lo que se fija aquí es que cada verbo pida su permiso, y
 * sobre todo que los permisos no se impliquen entre sí — poder escribir no debe bastar para borrar
 * ni para cargar en masa.
 * <p>
 * Se prueba contra controladores sonda montados en rutas con la misma forma que las reales, no
 * contra los controladores de negocio: lo que se está verificando son los patrones de la cadena de
 * filtros, y arrastrar la capa de servicio solo añadiría ruido y fragilidad.
 * <p>
 * La única excepción es la importación del catálogo de LOV: su {@code lov-manage} es un
 * {@code @PreAuthorize} del propio {@link LovImportJobController}, que no hereda de nada que una
 * sonda pueda copiar. Por eso se monta el controlador real, con su servicio y su mapper dobles: una
 * sonda llevaría su propia copia de la anotación y seguiría pasando aunque se borrara la del
 * controlador.
 */
@WebMvcTest(controllers = ApiAuthorizationRulesTest.ProbeController.class)
@AutoConfigureMockMvc
@Import({SecurityConfiguration.class, KeycloakJwtAuthenticationConverter.class,
        RestAuthenticationEntryPoint.class, RestAccessDeniedHandler.class,
        // El slice de MVC recoge el @ControllerAdvice de errores, que necesita sus colaboradores.
        // Tenerlo delante es además lo fiel: es quien traduce el 403 de @PreAuthorize.
        ProblemDetailFactory.class, ErrorCatalog.class, ApiErrorConfiguration.class,
        ApiAuthorizationRulesTest.ProbeController.class,
        ApiAuthorizationRulesTest.ProbeAsyncController.class,
        ApiAuthorizationRulesTest.ProbeLovController.class,
        ApiAuthorizationRulesTest.ProbeRepublishController.class,
        LovImportJobController.class})
@TestPropertySource(properties = {
        "app.security.client-id=mto-configuration-api",
        "app.security.principal-claim=preferred_username",
        "app.security.audience-validation-enabled=false",
        "app.security.expose-api-docs=false",
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:8082/realms/mto"
})
class ApiAuthorizationRulesTest {

    private static final String PROBES = ConfigurationApiPaths.BASE_PATH + "/probes";
    private static final String ASYNC_PROBES = ConfigurationApiPaths.ASYNC_BASE_PATH + "/probes";
    private static final String LOVS = ConfigurationApiPaths.BASE_PATH + "/probe-lovs";

    // Ruta literal y no una sonda con la forma de la real: /* no cruza el segundo segmento, asi
    // que el patron de seguridad esta escrito entero y solo se puede comprobar sobre el mismo.
    private static final String REPUBLISH = ConfigurationApiPaths.BASE_PATH + "/master-data/republish";

    // La ruta real de la importación del catálogo: se monta su controlador, no una sonda.
    private static final String LOV_IMPORT = LovImportJobResponseMapper.JOBS_PATH + "/import";

    /**
     * Se deja el {@code JwtDecoder} real, sin sustituir por un doble: así el contexto ejercita el
     * cableado del bean —que depende de {@code OAuth2ResourceServerProperties}— y no solo las
     * reglas. No toca la red porque el JWK Set se descarga de forma perezosa, y {@code jwt()}
     * inyecta la autenticación ya resuelta, de modo que nunca llega a decodificar nada.
     */
    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LovImportJobService lovImportJobService;

    @MockitoBean
    private LovImportJobResponseMapper lovImportJobResponseMapper;

    @MockitoBean
    private LovMasterTemplate lovMasterTemplate;

    @Test
    @DisplayName("el contexto publica el decodificador construido por la configuración")
    void elContextoPublicaElDecodificador() {
        assertThat(jwtDecoder).isNotNull();
    }

    @Nested
    @DisplayName("sin token")
    class SinToken {

        @Test
        @DisplayName("una lectura devuelve 401, no 403")
        void unaLecturaDevuelve401() throws Exception {
            mockMvc.perform(get(PROBES + "/1")).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("un borrado devuelve 401")
        void unBorradoDevuelve401() throws Exception {
            mockMvc.perform(delete(PROBES + "/1")).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("el health de Actuator sigue abierto")
        void elHealthSigueAbierto() throws Exception {
            // 404 y no 401: la ruta está permitida, simplemente este slice no monta Actuator.
            mockMvc.perform(get("/actuator/health")).andExpect(status().isNotFound());
        }

        /**
         * El CORS es de mto-gateway, que quita {@code Origin} antes de llamar. Aquí un preflight no
         * se aprueba: pide token como cualquier otra petición y no vuelve con
         * {@code Access-Control-Allow-Origin}.
         */
        @Test
        @DisplayName("el CORS queda en el gateway: un preflight pide token y no se aprueba")
        void elCorsQuedaEnElGateway() throws Exception {
            mockMvc.perform(options(PROBES)
                            .header("Origin", "http://localhost:4200")
                            .header("Access-Control-Request-Method", "POST"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        }

        @Test
        @DisplayName("el resto de Actuator queda cerrado")
        void elRestoDeActuatorQuedaCerrado() throws Exception {
            mockMvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("el outbox de Actuator no es negocio: exige el rol de explotación")
        void elOutboxExigeRolDeExplotacion() throws Exception {
            mockMvc.perform(get("/actuator/outbox")).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("con expose-api-docs a false la documentación exige autenticación")
        void laDocumentacionExigeAutenticacion() throws Exception {
            mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
            mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("lecturas")
    class Lecturas {

        @Test
        @DisplayName("config-read abre los GET")
        void configReadAbreLosGet() throws Exception {
            mockMvc.perform(get(PROBES + "/1").with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
            mockMvc.perform(get(PROBES + "/paged").with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("leer datos maestros no abre los endpoints de explotación")
        void leerDatosMaestrosNoAbreExplotacion() throws Exception {
            mockMvc.perform(get("/actuator/outbox").with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/actuator/prometheus").with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isForbidden());
            // Con el rol correcto pasa la autorización; el 404 es que este slice no monta Actuator.
            mockMvc.perform(get("/actuator/outbox").with(con(SecurityRoles.OPS_METRICS)))
                    .andExpect(status().isNotFound());
        }

        /**
         * El outbox publica su estado por {@code @ReadOperation} y el redrive de los mensajes
         * FAILED por {@code @WriteOperation}. Republicar mensajes cambia el estado del sistema, así
         * que no puede bastar con el permiso de leer métricas.
         */
        @Test
        @DisplayName("leer Actuator no habilita sus operaciones de escritura")
        void leerActuatorNoHabilitaEscribir() throws Exception {
            mockMvc.perform(json(post("/actuator/outbox")).with(con(SecurityRoles.OPS_METRICS)))
                    .andExpect(status().isForbidden());

            // Con el permiso de escritura pasa la autorización; el 404 es que este slice no monta
            // Actuator.
            mockMvc.perform(json(post("/actuator/outbox")).with(con(SecurityRoles.OPS_WRITE)))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("escribir en Actuator no habilita leerlo")
        void escribirEnActuatorNoHabilitaLeerlo() throws Exception {
            mockMvc.perform(get("/actuator/outbox").with(con(SecurityRoles.OPS_WRITE)))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/actuator/outbox").with(con(SecurityRoles.OPS_METRICS)))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("HEAD cuenta como lectura y no se cuela por el authenticated() final")
        void headCuentaComoLectura() throws Exception {
            mockMvc.perform(head(PROBES + "/1").with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
            mockMvc.perform(head(PROBES + "/1").with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("escribir no da derecho a leer")
        void escribirNoDaDerechoALeer() throws Exception {
            mockMvc.perform(get(PROBES + "/1").with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
        }

        /**
         * El mapa de la catenaria es un {@code GET} más de la API: lo abre {@code config-read} y nada
         * más. Se pide por su ruta de verdad, con sus parámetros; este slice no monta
         * {@code TrackController}, así que pasar la autorización es llegar al 404.
         */
        @Test
        @DisplayName("el mapa de la catenaria (GET /tracks/map) se lee con config-read, y con ningún otro permiso")
        void elMapaDeLaCatenariaEsUnaLectura() throws Exception {
            String map = ConfigurationApiPaths.BASE_PATH + "/tracks/map?executionPackageId=4&trackId=7&trackId=8";

            mockMvc.perform(get(map)).andExpect(status().isUnauthorized());
            mockMvc.perform(get(map).with(con(SecurityRoles.CONFIG_READ))).andExpect(status().isNotFound());
            for (String other : List.of(SecurityRoles.CONFIG_WRITE, SecurityRoles.CONFIG_DELETE,
                    SecurityRoles.CONFIG_IMPORT, SecurityRoles.CONFIG_AUDIT, SecurityRoles.LOV_MANAGE,
                    SecurityRoles.OPS_METRICS)) {
                mockMvc.perform(get(map).with(con(other))).andExpect(status().isForbidden());
            }
        }

        @Test
        @DisplayName("las búsquedas por POST cuentan como lectura, no como escritura")
        void lasBusquedasPorPostCuentanComoLectura() throws Exception {
            mockMvc.perform(json(post(PROBES + "/search")).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
            mockMvc.perform(json(post(PROBES + "/filter")).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
        }
    }

    /**
     * El historial de una fila pide {@code config-audit} <b>y</b> {@code config-read}: enseña la
     * fila en cada revisión, que es leer datos maestros, y además quién la cambió. Su regla va antes
     * que la general de {@code GET}; sin ella bastaría {@code config-read}, y {@code config-audit}
     * no serviría para nada.
     */
    @Nested
    @DisplayName("historial de cambios")
    class Historial {

        private static final String REVISIONS = PROBES + "/1/revisions";
        private static final String LOV_REVISIONS = LOVS + "/1/revisions";

        @Test
        @DisplayName("con config-read y config-audit se lee el historial de un maestro y el de un catálogo")
        void leerYAuditarAbrenElHistorial() throws Exception {
            mockMvc.perform(get(REVISIONS).with(con(SecurityRoles.CONFIG_READ, SecurityRoles.CONFIG_AUDIT)))
                    .andExpect(status().isOk());
            mockMvc.perform(get(LOV_REVISIONS).with(con(SecurityRoles.CONFIG_READ, SecurityRoles.CONFIG_AUDIT)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("leer datos maestros no da derecho a ver quién los cambió")
        void leerNoAbreElHistorial() throws Exception {
            mockMvc.perform(get(REVISIONS).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(LOV_REVISIONS).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("config-audit solo no basta: el historial enseña la fila, y eso es leer")
        void auditarSinLeerNoAbreElHistorial() throws Exception {
            mockMvc.perform(get(REVISIONS).with(con(SecurityRoles.CONFIG_AUDIT)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(LOV_REVISIONS).with(con(SecurityRoles.CONFIG_AUDIT)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("config-audit no abre ninguna otra lectura")
        void auditarNoDaDerechoALeer() throws Exception {
            mockMvc.perform(get(PROBES + "/1").with(con(SecurityRoles.CONFIG_AUDIT)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("ni escribir, ni borrar, ni mantener catálogos abren el historial")
        void losDemasPermisosNoAbrenElHistorial() throws Exception {
            mockMvc.perform(get(REVISIONS).with(con(SecurityRoles.CONFIG_READ, SecurityRoles.CONFIG_WRITE,
                            SecurityRoles.CONFIG_DELETE, SecurityRoles.CONFIG_IMPORT, SecurityRoles.LOV_MANAGE)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("HEAD sobre el historial pide lo mismo que GET")
        void headPideLoMismo() throws Exception {
            mockMvc.perform(head(REVISIONS).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(head(REVISIONS).with(con(SecurityRoles.CONFIG_READ, SecurityRoles.CONFIG_AUDIT)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("sin token, 401")
        void sinToken() throws Exception {
            mockMvc.perform(get(REVISIONS)).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("escrituras")
    class Escrituras {

        @Test
        @DisplayName("config-write permite crear y actualizar")
        void configWritePermiteCrearYActualizar() throws Exception {
            mockMvc.perform(json(post(PROBES)).with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isOk());
            mockMvc.perform(json(put(PROBES + "/1")).with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("leer no da derecho a escribir")
        void leerNoDaDerechoAEscribir() throws Exception {
            mockMvc.perform(json(post(PROBES)).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("cargas masivas")
    class CargasMasivas {

        @Test
        @DisplayName("config-import permite el alta y la actualización masivas")
        void configImportPermiteLasCargasMasivas() throws Exception {
            mockMvc.perform(json(post(PROBES + "/bulk")).with(con(SecurityRoles.CONFIG_IMPORT)))
                    .andExpect(status().isOk());
            mockMvc.perform(json(put(PROBES + "/bulk")).with(con(SecurityRoles.CONFIG_IMPORT)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("escribir registro a registro no habilita la carga masiva")
        void escribirNoHabilitaLaCargaMasiva() throws Exception {
            mockMvc.perform(json(post(PROBES + "/bulk")).with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(json(put(PROBES + "/bulk")).with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("el republicado de datos maestros exige config-import")
        void elRepublicadoExigeConfigImport() throws Exception {
            mockMvc.perform(post(REPUBLISH).param("entity", "profile")
                            .with(con(SecurityRoles.CONFIG_IMPORT)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("escribir no habilita el republicado: le cambia el dato maestro a todo el dominio")
        void escribirNoHabilitaElRepublicado() throws Exception {
            // Sin su entrada en BULK caeria en la regla general de POST y bastaria config-write,
            // que es justo la distincion que BULK existe para mantener.
            mockMvc.perform(post(REPUBLISH).param("entity", "profile")
                            .with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("consultar el estado de un republicado es una lectura")
        void elEstadoDelRepublicadoEsUnaLectura() throws Exception {
            mockMvc.perform(get(REPUBLISH + "/11111111-2222-3333-4444-555555555555")
                            .with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("borrados")
    class Borrados {

        @Test
        @DisplayName("config-delete permite borrar")
        void configDeletePermiteBorrar() throws Exception {
            mockMvc.perform(delete(PROBES + "/1").with(con(SecurityRoles.CONFIG_DELETE)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("escribir no da derecho a borrar")
        void escribirNoDaDerechoABorrar() throws Exception {
            mockMvc.perform(delete(PROBES + "/1").with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
        }
    }

    /**
     * La rama asíncrona cuelga de otro prefijo, y los patrones de {@code PathPattern} no admiten
     * {@code /**} en mitad de la ruta: si alguien añade una regla nueva olvidándose de la variante
     * {@code /async}, esa ruta se queda sin la restricción específica.
     */
    @Nested
    @DisplayName("rama asíncrona")
    class RamaAsincrona {

        @Test
        @DisplayName("las reglas son las mismas que en la rama síncrona")
        void lasReglasSonLasMismas() throws Exception {
            mockMvc.perform(get(ASYNC_PROBES + "/1").with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
            mockMvc.perform(get(ASYNC_PROBES + "/1").with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(delete(ASYNC_PROBES + "/1").with(con(SecurityRoles.CONFIG_DELETE)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("las búsquedas y las cargas masivas conservan su permiso propio")
        void lasBusquedasYLasCargasMasivasConservanSuPermiso() throws Exception {
            mockMvc.perform(json(post(ASYNC_PROBES + "/search")).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
            mockMvc.perform(json(post(ASYNC_PROBES + "/bulk")).with(con(SecurityRoles.CONFIG_IMPORT)))
                    .andExpect(status().isOk());
            mockMvc.perform(json(post(ASYNC_PROBES + "/bulk")).with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("listas de valores")
    class ListasDeValores {

        @Test
        @DisplayName("leer una LOV solo exige config-read")
        void leerUnaLovSoloExigeConfigRead() throws Exception {
            mockMvc.perform(get(LOVS).with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("escribir en una LOV exige además lov-manage")
        void escribirEnUnaLovExigeLovManage() throws Exception {
            mockMvc.perform(json(post(LOVS)).with(con(SecurityRoles.CONFIG_WRITE)))
                    .andExpect(status().isForbidden());

            mockMvc.perform(json(post(LOVS)).with(con(SecurityRoles.CONFIG_WRITE, SecurityRoles.LOV_MANAGE)))
                    .andExpect(status().isCreated());
        }

        @Test
        @DisplayName("borrar una LOV exige config-delete y lov-manage")
        void borrarUnaLovExigeAmbosPermisos() throws Exception {
            mockMvc.perform(delete(LOVS + "/1").with(con(SecurityRoles.CONFIG_DELETE)))
                    .andExpect(status().isForbidden());

            mockMvc.perform(delete(LOVS + "/1").with(con(SecurityRoles.CONFIG_DELETE, SecurityRoles.LOV_MANAGE)))
                    .andExpect(status().isNoContent());
        }

        @Test
        @DisplayName("lov-manage por sí solo no abre nada: la regla del verbo sigue aplicando")
        void lovManagePorSiSoloNoAbreNada() throws Exception {
            mockMvc.perform(json(post(LOVS)).with(con(SecurityRoles.LOV_MANAGE)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("importar el catálogo exige además lov-manage: config-import solo no basta")
        void importarElCatalogoExigeLovManage() throws Exception {
            mockMvc.perform(multipart(LOV_IMPORT).file(catalogoMaestro()).with(con(SecurityRoles.CONFIG_IMPORT)))
                    .andExpect(status().isForbidden());

            // El @PreAuthorize corta antes del cuerpo del método: no se encola nada.
            verify(lovImportJobService, never()).submit(any(), anyBoolean());
        }

        @Test
        @DisplayName("con config-import y lov-manage la importación del catálogo se acepta")
        void conConfigImportYLovManageSeImportaElCatalogo() throws Exception {
            when(lovImportJobService.submit(any(), anyBoolean()))
                    .thenReturn(LovImportJobSubmission.accepted(trabajoDeLov()));

            mockMvc.perform(multipart(LOV_IMPORT).file(catalogoMaestro())
                            .with(con(SecurityRoles.CONFIG_IMPORT, SecurityRoles.LOV_MANAGE)))
                    .andExpect(status().isAccepted());
        }

        @Test
        @DisplayName("la plantilla del catálogo se descarga con config-read: no pide lov-manage ni config-import")
        void laPlantillaDelCatalogoPideSoloLectura() throws Exception {
            when(lovMasterTemplate.workbook()).thenReturn(new byte[]{1});

            mockMvc.perform(get(LOV_IMPORT + "/template").with(con(SecurityRoles.CONFIG_READ)))
                    .andExpect(status().isOk());
            mockMvc.perform(get(LOV_IMPORT + "/template")
                            .with(con(SecurityRoles.CONFIG_IMPORT, SecurityRoles.LOV_MANAGE)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("lov-manage no salta la regla de la ruta: con config-write no se importa")
        void lovManageNoSaltaLaReglaDeLaImportacion() throws Exception {
            mockMvc.perform(multipart(LOV_IMPORT).file(catalogoMaestro())
                            .with(con(SecurityRoles.CONFIG_WRITE, SecurityRoles.LOV_MANAGE)))
                    .andExpect(status().isForbidden());

            verify(lovImportJobService, never()).submit(any(), anyBoolean());
        }
    }

    private static MockMultipartFile catalogoMaestro() {
        return new MockMultipartFile("file", "lov-master.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "contenido".getBytes());
    }

    private static AsyncJob trabajoDeLov() {
        AsyncJob job = new AsyncJob();
        job.setId(UUID.randomUUID());
        job.setType(JobType.LOV_IMPORT);
        job.setStatus(JobStatus.PENDING);
        return job;
    }

    private static RequestPostProcessor con(String... roles) {
        String[] autoridades = java.util.Arrays.stream(roles).map(rol -> "ROLE_" + rol).toArray(String[]::new);
        return jwt().authorities(AuthorityUtils.createAuthorityList(autoridades));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder json(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder) {
        return builder.contentType(MediaType.APPLICATION_JSON).content("{}");
    }

    @RestController
    @RequestMapping(ConfigurationApiPaths.BASE_PATH + "/probes")
    static class ProbeController {

        @GetMapping("/{id}")
        String getById(@PathVariable Long id) {
            return "ok";
        }

        @GetMapping("/paged")
        String paged() {
            return "ok";
        }

        @PostMapping
        String create(@RequestBody String body) {
            return "ok";
        }

        @PostMapping("/bulk")
        String bulkCreate(@RequestBody String body) {
            return "ok";
        }

        @PutMapping("/{id}")
        String update(@PathVariable Long id, @RequestBody String body) {
            return "ok";
        }

        @PutMapping("/bulk")
        String bulkUpdate(@RequestBody String body) {
            return "ok";
        }

        @PostMapping("/search")
        String search(@RequestBody String body) {
            return "ok";
        }

        @PostMapping("/filter")
        String filter(@RequestBody String body) {
            return "ok";
        }

        @DeleteMapping("/{id}")
        String delete(@PathVariable Long id) {
            return "ok";
        }

        /** Con la constante de la ruta real: es la que hereda cada maestro de {@code CRUDController}. */
        @GetMapping(ConfigurationApiPaths.REVISIONS)
        String revisions(@PathVariable Long id) {
            return "ok";
        }
    }

    @RestController
    @RequestMapping(ConfigurationApiPaths.ASYNC_BASE_PATH + "/probes")
    static class ProbeAsyncController {

        @GetMapping("/{id}")
        String getById(@PathVariable Long id) {
            return "ok";
        }

        @PostMapping("/search")
        String search(@RequestBody String body) {
            return "ok";
        }

        @PostMapping("/bulk")
        String bulkCreate(@RequestBody String body) {
            return "ok";
        }

        @DeleteMapping("/{id}")
        String delete(@PathVariable Long id) {
            return "ok";
        }
    }

    /**
     * Sonda del republicado de datos maestros.
     *
     * <p>Montada en la ruta REAL y no en una con su forma, porque el patron de seguridad se escribe
     * entero: {@code /*} solo cubre un segmento y {@code PathPattern} unicamente admite {@code /**}
     * al final, de modo que una sonda en otra ruta no probaria el patron que se aplica.</p>
     */
    @RestController
    @RequestMapping(ConfigurationApiPaths.BASE_PATH + "/master-data/republish")
    static class ProbeRepublishController {

        @PostMapping
        String republish(@RequestParam(required = false) String entity) {
            return "ok";
        }

        @GetMapping("/{jobId}")
        String status(@PathVariable String jobId) {
            return "ok";
        }
    }

    /** Hereda de {@link AbstractLovController} para ejercitar sus {@code @PreAuthorize} reales. */
    @RestController
    @RequestMapping(ConfigurationApiPaths.BASE_PATH + "/probe-lovs")
    static class ProbeLovController extends AbstractLovController<LovDTO> {

        private final LovCrudService<LovDTO> service = new LovCrudService<>() {
            @Override
            public LovDTO findById(Long id) {
                return new LovDTO();
            }

            @Override
            public LovDTO findByCode(String code) {
                return new LovDTO();
            }

            @Override
            public List<LovDTO> findAll() {
                return List.of();
            }

            @Override
            public LovDTO create(LovDTO dto) {
                return dto;
            }

            @Override
            public LovDTO update(Long id, LovDTO dto) {
                return dto;
            }

            @Override
            public void delete(Long id) {
                // sonda: nada que borrar
            }

            @Override
            public List<LovDTO> bulkCreate(List<LovDTO> dtos) {
                return dtos;
            }

            @Override
            public List<LovDTO> bulkUpdate(List<LovDTO> dtos) {
                return dtos;
            }

            @Override
            public Page<EntityRevisionDTO<LovDTO>> findRevisions(Long id, Pageable pageable) {
                return Page.empty(pageable);
            }
        };

        @Override
        protected LovCrudService<LovDTO> getService() {
            return service;
        }

        @Override
        protected String getResourceName() {
            return "Probe";
        }
    }
}
