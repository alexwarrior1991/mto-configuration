package com.alejandro.mtoconfiguration.controller;

import com.alejandro.mtoconfiguration.configuration.security.KeycloakJwtAuthenticationConverter;
import com.alejandro.mtoconfiguration.controller.commons.ConfigurationApiPaths;
import com.alejandro.mtoconfiguration.controller.synchronous.infraestructure.TrackController;
import com.alejandro.mtoconfiguration.core.exception.EntityInUseException;
import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.core.exception.RestExceptionHandler;
import com.alejandro.mtoconfiguration.core.exception.web.ApiErrorConfiguration;
import com.alejandro.mtoconfiguration.core.exception.web.ErrorCatalog;
import com.alejandro.mtoconfiguration.core.exception.web.ProblemDetailFactory;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.TrackDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackMapKmlService;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackMapService;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackSchematicService;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackService;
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
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP del esquema de via ({@code GET /tracks/{id}/schematic}): la forma del JSON que lee
 * el backoffice, que lo que va a null no viaja y que una via inexistente es un 404 con codigo.
 * El CRUD de vias es el mismo de {@code ProfileControllerTest}, que sirve de plantilla; aqui solo
 * lo propio de este controlador.
 *
 * <p>La seguridad se apaga en el slice a proposito: el {@code GET} lo cubre la regla general de
 * {@code CONFIG_READ} que prueba {@code ApiAuthorizationRulesTest}.</p>
 */
@WebMvcTest(controllers = TrackController.class,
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
class TrackControllerTest {

    private static final String TRACKS = ConfigurationApiPaths.BASE_PATH + "/tracks";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TrackService trackService;
    @MockitoBean
    private TrackSchematicService trackSchematicService;
    @MockitoBean
    private TrackMapService trackMapService;
    @MockitoBean
    private TrackMapKmlService trackMapKmlService;

    private static TrackMapDTO mapa() {
        var primero = new TrackMapDTO.Pole(100L, "3503CCA35", "197.860", 41.158144, -8.629245, "C860-A", true, 0,
                false);
        var segundo = new TrackMapDTO.Pole(102L, "3503CCA37", "215.300", 41.158001, -8.629123, null, true, 2, true);
        var via = new TrackMapDTO.TrackLine(7L, "TRACK 1", true, 4L, "RUBI", 476, 2,
                new ArrayList<>(List.of(primero, segundo)));
        var sinSituar = new TrackMapDTO.TrackLine(9L, "TRACK 1", true, null, null, 12, 0, new ArrayList<>());
        var acceso = new TrackMapDTO.AccessPointMark(30L, "PN 110+176", "LEVEL_CROSSING", 7L, "TRACK 1",
                "110176.000", 32.123456, 34.654321, true);
        var sinKp = new TrackMapDTO.AccessPointMark(31L, "Cochera", "DEPOT", 7L, "TRACK 1", null, 32.2, 34.7, false);
        return new TrackMapDTO(488, 2, new ArrayList<>(List.of(via, sinSituar)),
                new ArrayList<>(List.of(acceso, sinKp)));
    }

    private static TrackSchematicDTO esquema() {
        var brazo = new TrackSchematicDTO.CantileverArm(21L, "PT1", "-200", "5.300", "1.400", "SA1", 1200L);
        var seccionador = new TrackSchematicDTO.DisconnectorMark(40L, "SEC-40", true, "Disc/PP", "ATOCHA", "VIA 4", "VIA 2");
        var otro = new TrackSchematicDTO.DisconnectorMark(41L, "SEC-41", false, "Disc/IO", "ATOCHA", null, null);
        var p1 = new TrackSchematicDTO.ProfileNode(1L, "P-001", "10.000", 1, "55.000", "HEB", null, "OK",
                "-2500", new ArrayList<>(List.of("S1")), new ArrayList<>(List.of(brazo)), null, new ArrayList<>());
        var p2 = new TrackSchematicDTO.ProfileNode(2L, "P-002", "20.000", 2, null, null, null, null,
                null, new ArrayList<>(), new ArrayList<>(), seccionador, new ArrayList<>(List.of(seccionador, otro)));
        var aguja = new TrackSchematicDTO.SwitchMark(60L, "W31", "15.500", 9, "VIA 1");
        var aislador = new TrackSchematicDTO.InsulatorMark(50L, "AIS-50", "15.000", "TRACK_CONNECTION", true,
                "ATOCHA", "VIA 1", "VIA 2", new ArrayList<>(List.of(aguja)));
        var atocha = new TrackSchematicDTO.StationZone("ATOCHA", "Madrid Puerta de Atocha", "15.000", "20.000");
        var chamartin = new TrackSchematicDTO.StationZone("CHAMARTIN", null, null, null);
        return new TrackSchematicDTO(3L, "VIA 1", true, "EP4", new ArrayList<>(List.of("ATOCHA", "CHAMARTIN")),
                new ArrayList<>(List.of(p1, p2)), new ArrayList<>(List.of(aislador)),
                new ArrayList<>(List.of(atocha, chamartin)));
    }

    @Nested
    @DisplayName("El esquema de la via")
    class Esquema {

        @Test
        @DisplayName("responde 200 con la via, sus perfiles en el orden recibido y sus aisladores")
        void esquemaCompleto() throws Exception {
            when(trackSchematicService.getSchematic(3L)).thenReturn(esquema());

            mockMvc.perform(get(TRACKS + "/3/schematic"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.trackId").value(3))
                    .andExpect(jsonPath("$.trackName").value("VIA 1"))
                    .andExpect(jsonPath("$.executionPackageName").value("EP4"))
                    .andExpect(jsonPath("$.stations[1]").value("CHAMARTIN"))
                    .andExpect(jsonPath("$.profiles[0].code").value("P-001"))
                    .andExpect(jsonPath("$.profiles[0].kp").value("10.000"))
                    .andExpect(jsonPath("$.profiles[0].railPoleDistance").value("-2500"))
                    .andExpect(jsonPath("$.profiles[0].sectionings[0]").value("S1"))
                    .andExpect(jsonPath("$.profiles[0].cantilevers[0].type").value("PT1"))
                    .andExpect(jsonPath("$.profiles[0].cantilevers[0].steadyArmLength").value(1200))
                    .andExpect(jsonPath("$.profiles[1].code").value("P-002"))
                    .andExpect(jsonPath("$.profiles[1].disconnector.name").value("SEC-40"))
                    .andExpect(jsonPath("$.profiles[1].disconnector.station").value("ATOCHA"))
                    .andExpect(jsonPath("$.profiles[1].disconnector.track").value("VIA 4"))
                    .andExpect(jsonPath("$.profiles[1].disconnector.connectedTrack").value("VIA 2"))
                    .andExpect(jsonPath("$.profiles[1].disconnectors.length()").value(2))
                    .andExpect(jsonPath("$.profiles[1].disconnectors[0].name").value("SEC-40"))
                    .andExpect(jsonPath("$.profiles[1].disconnectors[1].name").value("SEC-41"))
                    .andExpect(jsonPath("$.profiles[1].disconnectors[1].function").value("Disc/IO"))
                    .andExpect(jsonPath("$.sectionInsulators[0].name").value("AIS-50"))
                    .andExpect(jsonPath("$.sectionInsulators[0].installationType").value("TRACK_CONNECTION"))
                    .andExpect(jsonPath("$.sectionInsulators[0].connectedTrack").value("VIA 2"))
                    .andExpect(jsonPath("$.sectionInsulators[0].switches[0].code").value("W31"))
                    .andExpect(jsonPath("$.stationZones[0].name").value("ATOCHA"))
                    .andExpect(jsonPath("$.stationZones[0].fullName").value("Madrid Puerta de Atocha"))
                    .andExpect(jsonPath("$.stationZones[0].fromKp").value("15.000"))
                    .andExpect(jsonPath("$.stationZones[0].toKp").value("20.000"))
                    .andExpect(jsonPath("$.stationZones[1].name").value("CHAMARTIN"));
        }

        @Test
        @DisplayName("lo que va a null no viaja; las listas vacias si")
        void nulosFuera() throws Exception {
            when(trackSchematicService.getSchematic(3L)).thenReturn(esquema());

            mockMvc.perform(get(TRACKS + "/3/schematic"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.profiles[0].disconnector").doesNotExist())
                    .andExpect(jsonPath("$.profiles[0].disconnectors").isEmpty())
                    .andExpect(jsonPath("$.profiles[0].supportType").doesNotExist())
                    .andExpect(jsonPath("$.profiles[1].span").doesNotExist())
                    .andExpect(jsonPath("$.profiles[1].cantilevers").isArray())
                    .andExpect(jsonPath("$.profiles[1].cantilevers").isEmpty())
                    .andExpect(jsonPath("$.stationZones[1].fullName").doesNotExist())
                    .andExpect(jsonPath("$.stationZones[1].fromKp").doesNotExist())
                    .andExpect(jsonPath("$.stationZones[1].toKp").doesNotExist());
        }

        @Test
        @DisplayName("una via inexistente responde 404 NOT-001")
        void viaInexistente() throws Exception {
            when(trackSchematicService.getSchematic(404L)).thenThrow(new NotFoundException("Track not found with id 404"));

            mockMvc.perform(get(TRACKS + "/404/schematic"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT-001"));
        }
    }

    @Nested
    @DisplayName("El mapa de la catenaria")
    class Mapa {

        @Test
        @DisplayName("responde 200 con las vias, sus postes situados y los accesos: coordenadas en numero, KP en texto")
        void mapaCompleto() throws Exception {
            when(trackMapService.getMap(null, null)).thenReturn(mapa());

            mockMvc.perform(get(TRACKS + "/map"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.profiles").value(488))
                    .andExpect(jsonPath("$.located").value(2))
                    .andExpect(jsonPath("$.tracks.length()").value(2))
                    .andExpect(jsonPath("$.tracks[0].id").value(7))
                    .andExpect(jsonPath("$.tracks[0].name").value("TRACK 1"))
                    .andExpect(jsonPath("$.tracks[0].enabled").value(true))
                    .andExpect(jsonPath("$.tracks[0].executionPackageId").value(4))
                    .andExpect(jsonPath("$.tracks[0].executionPackageName").value("RUBI"))
                    .andExpect(jsonPath("$.tracks[0].profiles").value(476))
                    .andExpect(jsonPath("$.tracks[0].located").value(2))
                    .andExpect(jsonPath("$.tracks[0].poles[0].id").value(100))
                    .andExpect(jsonPath("$.tracks[0].poles[0].code").value("3503CCA35"))
                    .andExpect(jsonPath("$.tracks[0].poles[0].kp").value("197.860"))
                    .andExpect(jsonPath("$.tracks[0].poles[0].latitude").value(41.158144))
                    .andExpect(jsonPath("$.tracks[0].poles[0].longitude").value(-8.629245))
                    .andExpect(jsonPath("$.tracks[0].poles[0].poleType").value("C860-A"))
                    .andExpect(jsonPath("$.tracks[0].poles[0].enabled").value(true))
                    .andExpect(jsonPath("$.tracks[0].poles[0].index").value(0))
                    .andExpect(jsonPath("$.tracks[0].poles[0].joinsPrevious").value(false))
                    .andExpect(jsonPath("$.tracks[0].poles[1].index").value(2))
                    .andExpect(jsonPath("$.tracks[0].poles[1].joinsPrevious").value(true))
                    .andExpect(jsonPath("$.accessPoints[0].id").value(30))
                    .andExpect(jsonPath("$.accessPoints[0].name").value("PN 110+176"))
                    .andExpect(jsonPath("$.accessPoints[0].kind").value("LEVEL_CROSSING"))
                    .andExpect(jsonPath("$.accessPoints[0].trackId").value(7))
                    .andExpect(jsonPath("$.accessPoints[0].trackName").value("TRACK 1"))
                    .andExpect(jsonPath("$.accessPoints[0].kp").value("110176.000"))
                    .andExpect(jsonPath("$.accessPoints[0].latitude").value(32.123456))
                    .andExpect(jsonPath("$.accessPoints[0].longitude").value(34.654321))
                    .andExpect(jsonPath("$.accessPoints[0].enabled").value(true));
        }

        @Test
        @DisplayName("lo que va a null no viaja; las listas vacias si")
        void nulosFuera() throws Exception {
            when(trackMapService.getMap(null, null)).thenReturn(mapa());

            mockMvc.perform(get(TRACKS + "/map"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tracks[0].poles[1].poleType").doesNotExist())
                    .andExpect(jsonPath("$.tracks[1].executionPackageId").doesNotExist())
                    .andExpect(jsonPath("$.tracks[1].executionPackageName").doesNotExist())
                    .andExpect(jsonPath("$.tracks[1].poles").isArray())
                    .andExpect(jsonPath("$.tracks[1].poles").isEmpty())
                    .andExpect(jsonPath("$.accessPoints[1].kp").doesNotExist());
        }

        @Test
        @DisplayName("/tracks/map es el mapa, no la via de id «map»: la ruta literal gana a /tracks/{id}")
        void laRutaLiteralGana() throws Exception {
            when(trackMapService.getMap(null, null)).thenReturn(mapa());

            mockMvc.perform(get(TRACKS + "/map")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.tracks").isArray());

            verify(trackMapService).getMap(null, null);
            verify(trackService, never()).getById(any());
        }

        @Test
        @DisplayName("el paquete y las vias llegan al servicio; trackId se repite, y las vias van sin repetir y en orden")
        void losParametros() throws Exception {
            when(trackMapService.getMap(any(), any())).thenReturn(new TrackMapDTO(0, 0, new ArrayList<>(),
                    new ArrayList<>()));

            mockMvc.perform(get(TRACKS + "/map").param("executionPackageId", "4"))
                    .andExpect(status().isOk());
            verify(trackMapService).getMap(4L, null);

            mockMvc.perform(get(TRACKS + "/map").param("trackId", "8").param("trackId", "7").param("trackId", "8"))
                    .andExpect(status().isOk());
            verify(trackMapService).getMap(null, List.of(7L, 8L));

            mockMvc.perform(get(TRACKS + "/map").param("executionPackageId", "4").param("trackId", "7"))
                    .andExpect(status().isOk());
            verify(trackMapService).getMap(4L, List.of(7L));
        }

        @Test
        @DisplayName("un filtro que no casa con nada es un 200 con el mapa vacio, no un 404")
        void vacio() throws Exception {
            when(trackMapService.getMap(99L, null)).thenReturn(new TrackMapDTO(0, 0, new ArrayList<>(),
                    new ArrayList<>()));

            mockMvc.perform(get(TRACKS + "/map").param("executionPackageId", "99"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.profiles").value(0))
                    .andExpect(jsonPath("$.located").value(0))
                    .andExpect(jsonPath("$.tracks").isEmpty())
                    .andExpect(jsonPath("$.accessPoints").isEmpty());
        }

        @Test
        @DisplayName("un parametro que no es un numero es un 400, no un 500")
        void parametroIlegible() throws Exception {
            mockMvc.perform(get(TRACKS + "/map").param("trackId", "siete"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get(TRACKS + "/map").param("executionPackageId", "EP4"))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("El mapa como fichero KML")
    class MapaKml {

        @Test
        @DisplayName("responde 200 con el fichero, su tipo y el nombre con el que se guarda")
        void elFichero() throws Exception {
            byte[] kml = "<kml/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            when(trackMapKmlService.export(4L, List.of(7L, 8L)))
                    .thenReturn(new TrackMapKmlService.KmlFile("catenaria-ep-rubi.kml", kml));

            // trackId se repite, y las vias llegan al servicio sin repetir y en orden, como al mapa.
            mockMvc.perform(get(TRACKS + "/map/kml").param("executionPackageId", "4")
                            .param("trackId", "8").param("trackId", "7").param("trackId", "8"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "application/vnd.google-earth.kml+xml"))
                    .andExpect(header().string("Content-Disposition", "attachment; filename=\"catenaria-ep-rubi.kml\""))
                    .andExpect(content().bytes(kml));
        }

        @Test
        @DisplayName("sin parametros es toda la obra; no es la via de id «map» ni su esquema")
        void todo() throws Exception {
            when(trackMapKmlService.export(null, null))
                    .thenReturn(new TrackMapKmlService.KmlFile("catenaria.kml", new byte[]{1}));

            mockMvc.perform(get(TRACKS + "/map/kml")).andExpect(status().isOk());

            verify(trackMapKmlService).export(null, null);
            verifyNoInteractions(trackService, trackSchematicService, trackMapService);
        }

        @Test
        @DisplayName("un parametro que no es un numero es un 400, no un 500")
        void parametroIlegible() throws Exception {
            mockMvc.perform(get(TRACKS + "/map/kml").param("executionPackageId", "rubi"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(trackMapKmlService);
        }
    }

    @Test
    @DisplayName("el detalle de la via sigue en su ruta: /{id}/schematic no la pisa")
    void elDetalleSigueAhi() throws Exception {
        TrackDTO via = new TrackDTO();
        via.setId(3L);
        via.setName("VIA 1");
        when(trackService.getById(3L)).thenReturn(via);

        mockMvc.perform(get(TRACKS + "/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("VIA 1"));
    }

    @Test
    @DisplayName("el filtro de la lista lee el paquete y la estacion por su id, y si tienen perfiles")
    void elFiltroLeeLosCamposNuevos() throws Exception {
        when(trackService.getTracks(any(), any())).thenReturn(Page.empty());

        mockMvc.perform(post(TRACKS + "/filter").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"executionPackageId\": 6, \"stationId\": 12, \"enabled\": true, \"hasProfiles\": false}"))
                .andExpect(status().isOk());

        verify(trackService).getTracks(any(), argThat(filter -> Long.valueOf(6L).equals(filter.executionPackageId())
                && Long.valueOf(12L).equals(filter.stationId())
                && Boolean.TRUE.equals(filter.enabled())
                && Boolean.FALSE.equals(filter.hasProfiles())));
    }

    @Nested
    @DisplayName("Borrar una via")
    class Borrado {

        @Test
        @DisplayName("a secas borra solo la via, y responde 204")
        void aSecas() throws Exception {
            mockMvc.perform(delete(TRACKS + "/3"))
                    .andExpect(status().isNoContent());

            verify(trackService).delete(argThat(dto -> dto.getId().equals(3L)));
            verify(trackService, never()).deleteWithEverything(any());
        }

        @Test
        @DisplayName("con cascade=true borra la via entera, y responde 204")
        void entera() throws Exception {
            mockMvc.perform(delete(TRACKS + "/3").param("cascade", "true"))
                    .andExpect(status().isNoContent());

            verify(trackService).deleteWithEverything(3L);
            verify(trackService, never()).delete(any());
        }

        @Test
        @DisplayName("con algo vivo colgando es un 409 BUS-002 con lo que cuelga")
        void conAlgoColgando() throws Exception {
            doThrow(new EntityInUseException("No se puede borrar la vía: tiene 2 perfiles.",
                    List.of(new EntityInUseException.Dependent("profiles", 2))))
                    .when(trackService).delete(any());

            mockMvc.perform(delete(TRACKS + "/3"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("BUS-002"))
                    .andExpect(jsonPath("$.detail").value("No se puede borrar la vía: tiene 2 perfiles."))
                    .andExpect(jsonPath("$.dependents[0].type").value("profiles"))
                    .andExpect(jsonPath("$.dependents[0].count").value(2));
        }
    }
}
