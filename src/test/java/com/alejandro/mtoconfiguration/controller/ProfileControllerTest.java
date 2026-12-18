package com.alejandro.mtoconfiguration.controller;

import com.alejandro.mtoconfiguration.validator.commons.ErrorCodes;
import com.alejandro.mtoconfiguration.configuration.security.KeycloakJwtAuthenticationConverter;
import com.alejandro.mtoconfiguration.controller.commons.ConfigurationApiPaths;
import com.alejandro.mtoconfiguration.controller.synchronous.infraestructure.ProfileController;
import com.alejandro.mtoconfiguration.core.exception.ConcurrencyException;
import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.core.exception.RestExceptionHandler;
import com.alejandro.mtoconfiguration.core.exception.ValidationException;
import com.alejandro.mtoconfiguration.core.exception.web.ApiErrorConfiguration;
import com.alejandro.mtoconfiguration.core.exception.web.ErrorCatalog;
import com.alejandro.mtoconfiguration.core.exception.web.ProblemDetailFactory;
import com.alejandro.mtoconfiguration.model.audit.EntityRevisionDTO;
import com.alejandro.mtoconfiguration.model.audit.RevisionMetadataDTO;
import com.alejandro.mtoconfiguration.model.audit.RevisionOperation;
import com.alejandro.mtoconfiguration.model.commons.Alert;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileSheetDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter.ProfileFilter;
import com.alejandro.mtoconfiguration.service.infraestructure.ProfileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP del controlador sincrono de perfiles, que es el mas completo del proyecto y sirve
 * de plantilla para el resto de controladores de infraestructura.
 *
 * <p>Lo que se fija aqui es lo que un cliente puede observar y el servicio no decide: el codigo de
 * respuesta de cada verbo, que el id de la ruta mande sobre el del cuerpo en un PUT, la paginacion
 * por defecto y la traduccion de las excepciones de servicio a un cuerpo de error. Nada de esto se
 * ve en un test del servicio.</p>
 *
 * <p>La seguridad se apaga en el slice a proposito: los permisos de estas rutas se prueban aparte,
 * contra la cadena de filtros real, en {@code ApiAuthorizationRulesTest}.</p>
 */
@WebMvcTest(controllers = ProfileController.class,
        excludeAutoConfiguration = {
                SecurityAutoConfiguration.class,
                ServletWebSecurityAutoConfiguration.class,
                SecurityFilterAutoConfiguration.class,
                OAuth2ResourceServerAutoConfiguration.class,
                OAuth2ResourceServerWebSecurityAutoConfiguration.class,
                OAuth2ClientAutoConfiguration.class,
                OAuth2ClientWebSecurityAutoConfiguration.class
        },
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = KeycloakJwtAuthenticationConverter.class))
@AutoConfigureMockMvc(addFilters = false)
@Import({RestExceptionHandler.class, ProblemDetailFactory.class, ErrorCatalog.class,
        ApiErrorConfiguration.class})
class ProfileControllerTest {

    private static final String PROFILES = ConfigurationApiPaths.BASE_PATH + "/profiles";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ProfileService profileService;

    private static ProfileDTO profile(Long id) {
        ProfileDTO dto = new ProfileDTO();
        dto.setId(id);
        dto.setProfileId("P-" + id);
        return dto;
    }

    @BeforeEach
    void setUp() {
        when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));
        when(profileService.update(any())).thenAnswer(i -> i.getArgument(0));
        when(profileService.bulkCreate(anyList())).thenAnswer(i -> i.getArgument(0));
        when(profileService.bulkUpdate(anyList())).thenAnswer(i -> i.getArgument(0));
    }

    @Nested
    @DisplayName("Codigos de respuesta del CRUD")
    class CodigosDeRespuesta {

        @Test
        @DisplayName("consultar por id responde 200 con el perfil")
        void getById() throws Exception {
            when(profileService.getById(5L)).thenReturn(profile(5L));

            mockMvc.perform(get(PROFILES + "/5"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(5))
                    .andExpect(jsonPath("$.profileId").value("P-5"));
        }

        @Test
        @DisplayName("crear responde 201, no 200")
        void create() throws Exception {
            mockMvc.perform(post(PROFILES)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"profileId\":\"P-1\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.profileId").value("P-1"));
        }

        @Test
        @DisplayName("crear en lote responde 201 con el array completo")
        void bulkCreate() throws Exception {
            mockMvc.perform(post(PROFILES + "/bulk")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("[{\"profileId\":\"P-1\"},{\"profileId\":\"P-2\"}]"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.length()").value(2));
        }

        @Test
        @DisplayName("modificar responde 200")
        void update() throws Exception {
            mockMvc.perform(put(PROFILES + "/5")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"profileId\":\"P-5\"}"))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("modificar en lote responde 200")
        void bulkUpdate() throws Exception {
            mockMvc.perform(put(PROFILES + "/bulk")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("[{\"id\":1},{\"id\":2}]"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2));
        }

        @Test
        @DisplayName("borrar responde 204 sin cuerpo")
        void deleteById() throws Exception {
            mockMvc.perform(delete(PROFILES + "/5"))
                    .andExpect(status().isNoContent())
                    .andExpect(content().string(""));
        }
    }

    @Nested
    @DisplayName("Contrato de la ruta")
    class ContratoDeLaRuta {

        @Test
        @DisplayName("en un PUT manda el id de la ruta, no el del cuerpo")
        void idDeRutaManda() throws Exception {
            // El controlador hace dto.setId(id) antes de delegar: si no lo hiciera, un cliente
            // podria modificar el perfil 999 llamando a la ruta del 5.
            mockMvc.perform(put(PROFILES + "/5")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":999,\"profileId\":\"P-5\"}"))
                    .andExpect(status().isOk());

            org.mockito.ArgumentCaptor<ProfileDTO> captor =
                    org.mockito.ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).update(captor.capture());
            assertThat(captor.getValue().getId()).isEqualTo(5L);
        }

        @Test
        @DisplayName("el borrado delega con un DTO que solo lleva el id de la ruta")
        void borradoPorId() throws Exception {
            mockMvc.perform(delete(PROFILES + "/7")).andExpect(status().isNoContent());

            org.mockito.ArgumentCaptor<ProfileDTO> captor =
                    org.mockito.ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).delete(captor.capture());
            assertThat(captor.getValue().getId()).isEqualTo(7L);
        }
    }

    @Nested
    @DisplayName("Paginacion y filtros")
    class PaginacionYFiltros {

        @Test
        @DisplayName("sin parametros la pagina por defecto es de 20 elementos")
        void paginaPorDefecto() throws Exception {
            when(profileService.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(profile(1L))));

            mockMvc.perform(get(PROFILES + "/paged")).andExpect(status().isOk());

            org.mockito.ArgumentCaptor<Pageable> captor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
            verify(profileService).findAll(captor.capture());
            assertThat(captor.getValue().getPageSize()).isEqualTo(20);
            assertThat(captor.getValue().getPageNumber()).isZero();
        }

        /**
         * La forma de la pagina la fija {@code spring.data.web.pageable.serialization-mode: via_dto}
         * en application.yaml y este es el unico sitio que la pina: sin ella Spring Data serializa
         * {@code PageImpl} tal cual (forma plana con {@code pageable}, {@code totalElements}...) y
         * avisa de que no garantiza su estabilidad. Los tres dialectos de consulta (/paged, /search
         * y /filter) comparten {@code processGenericPageRequest}, asi que comparten la forma.
         */
        @Test
        @DisplayName("la pagina se serializa con la forma DTO {content, page}, no con PageImpl tal cual")
        void formaDeLaPagina() throws Exception {
            when(profileService.findAll(any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(profile(1L)), PageRequest.of(0, 20), 1));

            mockMvc.perform(get(PROFILES + "/paged"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(1))
                    .andExpect(jsonPath("$.page.size").value(20))
                    .andExpect(jsonPath("$.page.number").value(0))
                    .andExpect(jsonPath("$.page.totalElements").value(1))
                    .andExpect(jsonPath("$.page.totalPages").value(1))
                    .andExpect(jsonPath("$.pageable").doesNotExist())
                    .andExpect(jsonPath("$.totalElements").doesNotExist());
        }

        @Test
        @DisplayName("los parametros de paginacion y orden llegan al servicio")
        void paginaExplicita() throws Exception {
            when(profileService.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));

            mockMvc.perform(get(PROFILES + "/paged")
                            .param("page", "2").param("size", "5").param("sort", "kp,desc"))
                    .andExpect(status().isOk());

            verify(profileService).findAll(PageRequest.of(2, 5, Sort.by(Sort.Direction.DESC, "kp")));
        }

        @Test
        @DisplayName("el filtro llega al servicio con los campos ausentes normalizados a cadena vacia")
        void filtro() throws Exception {
            when(profileService.getProfiles(any(Pageable.class), any(ProfileFilter.class)))
                    .thenReturn(new PageImpl<>(List.of(profile(1L))));

            mockMvc.perform(post(PROFILES + "/filter")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"trackId\":3,\"profileId\":\"  P-1  \"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page.totalElements").value(1));

            org.mockito.ArgumentCaptor<ProfileFilter> captor =
                    org.mockito.ArgumentCaptor.forClass(ProfileFilter.class);
            verify(profileService).getProfiles(any(Pageable.class), captor.capture());
            assertThat(captor.getValue().trackId()).isEqualTo(3L);
            assertThat(captor.getValue().profileId()).isEqualTo("P-1");
            assertThat(captor.getValue().searchText()).isEmpty();
        }

        @Test
        @DisplayName("la busqueda por criteria devuelve la pagina del servicio")
        void search() throws Exception {
            when(profileService.search(any())).thenReturn(new PageImpl<>(List.of(profile(1L))));

            mockMvc.perform(post(PROFILES + "/search")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"filters\":{},\"pageable\":{\"page\":0,\"size\":10}}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(1))
                    .andExpect(jsonPath("$.page.totalElements").value(1));
        }
    }

    /**
     * El historial de una fila, que {@code ProfileController} hereda de {@code CRUDController} como
     * los demas maestros. Aqui se fija lo que lee un cliente: la ruta, la pagina con la forma DTO y
     * cada revision como {@code {revision: {...}, entity: {...}}}, que es la forma de
     * {@code mto-stock} y {@code mto-maintenance} y la que lee el dialogo de historial de las dos
     * aplicaciones web. El permiso ({@code config-audit}) se prueba en
     * {@code ApiAuthorizationRulesTest}.
     */
    @Nested
    @DisplayName("Historial de cambios")
    class Historial {

        private static EntityRevisionDTO<ProfileDTO> revision(long number, RevisionOperation operation, String method) {
            return new EntityRevisionDTO<>(
                    new RevisionMetadataDTO(number, Instant.parse("2026-07-16T09:50:00.123Z"), operation,
                            "config.responsable", method == null ? "SYSTEM" : "HTTP",
                            method == null ? null : "5f0c2c1e-0000-4000-8000-000000000001",
                            method == null ? null : "0b9d6a51-0000-4000-8000-000000000002",
                            method, method == null ? null : "/api/v1/configuration/profiles/7"),
                    profile(7L));
        }

        @Test
        @DisplayName("GET /{id}/revisions responde la pagina {content, page} con cada revision como {revision, entity}")
        void formaDelHistorial() throws Exception {
            when(profileService.findRevisions(eq(7L), any(Pageable.class))).thenReturn(new PageImpl<>(
                    List.of(revision(42L, RevisionOperation.UPDATED, "PUT"),
                            revision(40L, RevisionOperation.CREATED, null)),
                    PageRequest.of(0, 20), 2));

            mockMvc.perform(get(PROFILES + "/7/revisions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(jsonPath("$.page.size").value(20))
                    .andExpect(jsonPath("$.page.number").value(0))
                    .andExpect(jsonPath("$.page.totalElements").value(2))
                    .andExpect(jsonPath("$.page.totalPages").value(1))
                    .andExpect(jsonPath("$.content[0].revision.revision").value(42))
                    .andExpect(jsonPath("$.content[0].revision.revisionAt").value("2026-07-16T09:50:00.123Z"))
                    .andExpect(jsonPath("$.content[0].revision.operation").value("UPDATED"))
                    .andExpect(jsonPath("$.content[0].revision.author").value("config.responsable"))
                    .andExpect(jsonPath("$.content[0].revision.source").value("HTTP"))
                    .andExpect(jsonPath("$.content[0].revision.correlationId")
                            .value("5f0c2c1e-0000-4000-8000-000000000001"))
                    .andExpect(jsonPath("$.content[0].revision.userId")
                            .value("0b9d6a51-0000-4000-8000-000000000002"))
                    .andExpect(jsonPath("$.content[0].revision.requestMethod").value("PUT"))
                    .andExpect(jsonPath("$.content[0].revision.requestUri")
                            .value("/api/v1/configuration/profiles/7"))
                    .andExpect(jsonPath("$.content[0].revision.ipAddress").doesNotExist())
                    .andExpect(jsonPath("$.content[0].revision.userAgent").doesNotExist())
                    .andExpect(jsonPath("$.content[0].entity.id").value(7))
                    .andExpect(jsonPath("$.content[0].entity.profileId").value("P-7"))
                    .andExpect(jsonPath("$.content[1].revision.operation").value("CREATED"))
                    .andExpect(jsonPath("$.content[1].revision.source").value("SYSTEM"));
        }

        @Test
        @DisplayName("sin parametros pide la primera pagina de 20, y page y size llegan al servicio")
        void paginacion() throws Exception {
            when(profileService.findRevisions(any(), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));

            mockMvc.perform(get(PROFILES + "/7/revisions")).andExpect(status().isOk());
            mockMvc.perform(get(PROFILES + "/7/revisions").param("page", "3").param("size", "5"))
                    .andExpect(status().isOk());

            org.mockito.ArgumentCaptor<Pageable> captor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
            verify(profileService, org.mockito.Mockito.times(2)).findRevisions(eq(7L), captor.capture());
            assertThat(captor.getAllValues().get(0).getPageSize()).isEqualTo(20);
            assertThat(captor.getAllValues().get(0).getPageNumber()).isZero();
            assertThat(captor.getAllValues().get(1).getPageSize()).isEqualTo(5);
            assertThat(captor.getAllValues().get(1).getPageNumber()).isEqualTo(3);
        }

        @Test
        @DisplayName("una fila sin ninguna revision sale como 404 NOT-001, no como una pagina vacia")
        void sinHistorial() throws Exception {
            when(profileService.findRevisions(eq(99L), any(Pageable.class)))
                    .thenThrow(new NotFoundException("Profile revision history not found with id 99"));

            mockMvc.perform(get(PROFILES + "/99/revisions"))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value(ErrorCodes.RESOURCE_NOT_FOUND));
        }
    }

    @Nested
    @DisplayName("Ficha de un perfil")
    class Ficha {

        @Test
        @DisplayName("GET /{id}/sheet responde el perfil con su puesto en la via y sus dos vecinos")
        void ficha() throws Exception {
            when(profileService.getSheet(5L)).thenReturn(new ProfileSheetDTO(profile(5L), 2, 3,
                    new ProfileSheetDTO.Neighbour(4L, "P-4", "17525.000"), null));

            mockMvc.perform(get(PROFILES + "/5/sheet"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.profile.id").value(5))
                    .andExpect(jsonPath("$.profile.profileId").value("P-5"))
                    .andExpect(jsonPath("$.position").value(2))
                    .andExpect(jsonPath("$.count").value(3))
                    .andExpect(jsonPath("$.previous.id").value(4))
                    .andExpect(jsonPath("$.previous.profileId").value("P-4"))
                    .andExpect(jsonPath("$.previous.kp").value("17525.000"))
                    .andExpect(jsonPath("$.next").doesNotExist());
        }

        @Test
        @DisplayName("la ficha de un perfil que no existe es un 404 NOT-001")
        void fichaInexistente() throws Exception {
            when(profileService.getSheet(404L)).thenThrow(new NotFoundException("No existe el perfil 404"));

            mockMvc.perform(get(PROFILES + "/404/sheet"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value(ErrorCodes.RESOURCE_NOT_FOUND));
        }
    }

    @Nested
    @DisplayName("Ventanas por keyset y rango de KP")
    class Keyset {

        @Test
        @DisplayName("sin pageSize la ventana por defecto es de 50 perfiles")
        void keysetPorDefecto() throws Exception {
            when(profileService.getProfilesByKeyset(eq(3L), any(), any(), eq(50)))
                    .thenReturn(List.of(profile(1L)));

            mockMvc.perform(get(PROFILES + "/track/3/keyset"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1));

            verify(profileService).getProfilesByKeyset(3L, null, null, 50);
        }

        @Test
        @DisplayName("el cursor de keyset viaja como parametros de consulta")
        void keysetConCursor() throws Exception {
            when(profileService.getProfilesByKeyset(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(List.of());

            mockMvc.perform(get(PROFILES + "/track/3/keyset")
                            .param("lastKp", "12.5").param("lastId", "99").param("pageSize", "10"))
                    .andExpect(status().isOk());

            verify(profileService).getProfilesByKeyset(3L, new BigDecimal("12.5"), 99L, 10);
        }

        @Test
        @DisplayName("el rango de KP exige los dos extremos")
        void rangoSinExtremos() throws Exception {
            mockMvc.perform(get(PROFILES + "/track/3/range").param("startKp", "1"))
                    .andExpect(status().isBadRequest());

            verify(profileService, never()).getProfilesByKpRange(any(), any(), any());
        }

        @Test
        @DisplayName("el rango de KP delega los dos extremos en el servicio")
        void rangoCompleto() throws Exception {
            when(profileService.getProfilesByKpRange(any(), any(), any())).thenReturn(List.of(profile(1L)));

            mockMvc.perform(get(PROFILES + "/track/3/range")
                            .param("startKp", "1.5").param("endKp", "9.75"))
                    .andExpect(status().isOk());

            verify(profileService).getProfilesByKpRange(3L, new BigDecimal("1.5"), new BigDecimal("9.75"));
        }
    }

    @Nested
    @DisplayName("Exportacion")
    class Exportacion {

        @Test
        @DisplayName("la exportacion antigua por GET ya no existe: se exporta con POST /profiles/jobs/export")
        void laExportacionAntiguaYaNoExiste() throws Exception {
            mockMvc.perform(get(PROFILES + "/track/42/export"))
                    .andExpect(status().isNotFound());

            mockMvc.perform(get(PROFILES + "/track/42/export").param("mapperType", "technical"))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("Errores")
    class Errores {

        @Test
        @DisplayName("un error de validacion del servicio sale como 400 en formato problem+json")
        void validacion() throws Exception {
            when(profileService.create(any())).thenThrow(new ValidationException(
                    List.of(Alert.ofDanger("validation.required.field", "profileId"))));

            mockMvc.perform(post(PROFILES)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }

        @Test
        @DisplayName("una referencia a catalogo que no existe sale como 400 VAL-000 con BUS-001 en su campo, tambien el de un hijo")
        void referenciaACatalogoDesconocida() throws Exception {
            when(profileService.update(any())).thenThrow(new ValidationException(List.of(
                    Alert.ofDanger(ErrorCodes.BUSINESS_RULE_VIOLATION, "poleType"),
                    Alert.ofDanger(ErrorCodes.BUSINESS_RULE_VIOLATION, "cantilevers[1].cantileverType"))));

            mockMvc.perform(put(PROFILES + "/7")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"profileId\":\"P-7\",\"poleType\":{\"id\":1,\"code\":\"NO-EXISTE\"}}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("VAL-000"))
                    .andExpect(jsonPath("$.errors[0].field").value("poleType"))
                    .andExpect(jsonPath("$.errors[0].code").value("BUS-001"))
                    .andExpect(jsonPath("$.errors[1].field").value("cantilevers[1].cantileverType"));
        }

        @Test
        @DisplayName("un recurso inexistente sale como 404")
        void noEncontrado() throws Exception {
            when(profileService.getById(404L)).thenThrow(new NotFoundException("No existe el perfil 404"));

            mockMvc.perform(get(PROFILES + "/404")).andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("modificar o borrar un perfil que no existe sale como 404 NOT-001, no como 500")
        void modificarOBorrarInexistente() throws Exception {
            when(profileService.update(any()))
                    .thenThrow(new NotFoundException("Profile Object not found with id 404"));
            doThrow(new NotFoundException("Profile Object not found with id 404"))
                    .when(profileService).delete(any());

            mockMvc.perform(put(PROFILES + "/404")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"profileId\":\"P-404\"}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT-001"));

            mockMvc.perform(delete(PROFILES + "/404"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT-001"));
        }

        @Test
        @DisplayName("un versionNumber desactualizado sale como 409 CON-001")
        void versionDesactualizada() throws Exception {
            when(profileService.update(any())).thenThrow(new ConcurrencyException(
                    "Profile 7 ha cambiado desde que se leyo: llego la version 2 y va por la 3"));

            mockMvc.perform(put(PROFILES + "/7")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"profileId\":\"P-7\",\"versionNumber\":2}"))
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("CON-001"));
        }

        @Test
        @DisplayName("un cuerpo mal formado sale como 400 sin llegar al servicio")
        void cuerpoMalFormado() throws Exception {
            mockMvc.perform(post(PROFILES)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"profileId\":"))
                    .andExpect(status().isBadRequest());

            verify(profileService, never()).create(any());
        }
    }
}
