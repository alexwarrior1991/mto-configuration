package com.alejandro.mtoconfiguration.cache;

import com.alejandro.mtoconfiguration.configuration.cache.CacheGeneration;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheAvailability;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheEvictService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Patrones de invalidacion que se mandan a Redis.
 *
 * <p>Es la otra mitad del circuito de caché: {@code BaseService} y {@code AbstractLovCrudService}
 * publican el evento, los listeners lo reciben y esta clase construye el patron {@code SCAN} que
 * borra las claves. Todo el patron se arma concatenando cadenas, asi que un fallo aqui no da
 * error: simplemente no se borra lo que habia que borrar y el servicio sigue devolviendo datos
 * viejos hasta que expire el TTL.
 *
 * <p>Lo mas delicado son los patrones de un LOV concreto. Estan anclados a los sufijos reales
 * ({@code By*}, {@code List}, {@code Service:find*}) precisamente para que invalidar
 * {@code Anchorage} no arrastre {@code AnchorageFoundation}, ni {@code Portal} a
 * {@code PortalType}, ni {@code Foundation} a {@code FoundationType}. Sin ese anclaje se borraria
 * de mas —lo que solo cuesta rendimiento— pero sobre todo se pierde la garantia de que la
 * invalidacion granular es granular.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RedisCacheEvictServiceTest {

    private static final String APP = "mto-configuration";

    @Mock
    private RedisConnectionFactory connectionFactory;
    @Mock
    private RedisConnection connection;
    @Mock
    private RedisKeyCommands keyCommands;
    @Mock
    private Cursor<byte[]> cursor;
    @Mock
    private RedisCacheAvailability availability;
    @Mock
    private CacheGeneration generation;

    private RedisCacheEvictService service;

    @BeforeEach
    void setUp() {
        when(connectionFactory.getConnection()).thenReturn(connection);
        when(connection.keyCommands()).thenReturn(keyCommands);
        doReturn(cursor).when(keyCommands).scan(any(ScanOptions.class));
        when(cursor.hasNext()).thenReturn(false);
        when(availability.isAvailable()).thenReturn(true);

        service = new RedisCacheEvictService(connectionFactory, APP, availability, generation);
    }

    /** Los patrones enviados a SCAN, en orden. */
    private List<String> patronesUsados() {
        ArgumentCaptor<ScanOptions> captor = ArgumentCaptor.forClass(ScanOptions.class);
        verify(keyCommands, org.mockito.Mockito.atLeastOnce()).scan(captor.capture());
        return captor.getAllValues().stream().map(ScanOptions::getPattern).toList();
    }

    @Nested
    @DisplayName("Entidades normales")
    class Normales {

        @Test
        @DisplayName("se barren las cuatro cachés del servicio, y solo las suyas")
        void cuatroCaches() {
            service.evictNormalServiceCaches("ProfileService");

            assertThat(patronesUsados()).containsExactly(
                    APP + "::normal:item::ProfileService:*",
                    APP + "::normal:list::ProfileService:*",
                    APP + "::normal:page::ProfileService:*",
                    APP + "::normal:search::ProfileService:*");
        }

        @Test
        @DisplayName("el nombre del servicio ancla el patron: no arrastra a otro servicio")
        void noArrastraOtrosServicios() {
            service.evictNormalServiceCaches("TrackService");

            assertThat(patronesUsados()).allSatisfy(patron ->
                    assertThat(patron).contains("TrackService:").doesNotContain("ProfileService"));
        }
    }

    @Nested
    @DisplayName("Listas de valores")
    class Lov {

        @Test
        @DisplayName("sin nombre de LOV se barren las dos caches enteras")
        void todasLasLov() {
            service.evictLovCaches();

            assertThat(patronesUsados()).containsExactly(
                    APP + "::lov:item::*",
                    APP + "::lov:list::*");
        }

        @Test
        @DisplayName("un nombre en blanco degrada a barrer las dos caches enteras")
        void nombreEnBlanco() {
            // Vale mas pasarse borrando que dejar datos obsoletos sirviendose.
            service.evictLovCaches("   ");

            assertThat(patronesUsados()).containsExactly(
                    APP + "::lov:item::*",
                    APP + "::lov:list::*");
        }

        @Test
        @DisplayName("un LOV concreto barre sus cinco familias de claves")
        void lovConcreto() {
            service.evictLovCaches("Anchorage");

            assertThat(patronesUsados()).containsExactly(
                    // MasterDataService: getXBy... y getXList
                    APP + "::lov:item::MasterDataService:getAnchorageBy*",
                    APP + "::lov:list::MasterDataService:getAnchorageList",
                    // LovReferenceResolver: codigo -> id
                    APP + "::lov:item::lovIdByCode:Anchorage:*",
                    // AbstractLovCrudService: findById / findByCode / findAll
                    APP + "::lov:item::AnchorageService:find*",
                    APP + "::lov:list::AnchorageService:find*");
        }
    }

    @Nested
    @DisplayName("Lo que embebe un catalogo")
    class EmbebenCatalogo {

        @Test
        @DisplayName("una escritura de catalogo barre su LOV, las cuatro caches de cada servicio que lo embebe, el esquema y el mapa")
        void catalogoMasServiciosMasEsquema() {
            service.evictAfterLovWrite("DisconnectorFunction", List.of("DisconnectorService", "SteadyArmService"));

            assertThat(patronesUsados())
                    .contains(
                            APP + "::normal:item::DisconnectorService:*",
                            APP + "::normal:list::DisconnectorService:*",
                            APP + "::normal:page::DisconnectorService:*",
                            APP + "::normal:search::DisconnectorService:*",
                            APP + "::normal:item::SteadyArmService:*",
                            APP + "::normal:list::SteadyArmService:*",
                            APP + "::normal:page::SteadyArmService:*",
                            APP + "::normal:search::SteadyArmService:*",
                            APP + "::normal:item::TrackSchematicService:*",
                            APP + "::normal:item::TrackMapService:*")
                    // Las siete de siempre (cinco del LOV, el esquema y el mapa) mas cuatro por servicio.
                    .hasSize(15);
        }

        @Test
        @DisplayName("sin servicios que lo embeban barre lo de siempre")
        void sinServicios() {
            service.evictAfterLovWrite("PoleType", List.of());
            List<String> conLista = patronesUsados();

            assertThat(conLista).hasSize(7).endsWith(APP + "::normal:item::TrackSchematicService:*",
                    APP + "::normal:item::TrackMapService:*");
        }
    }

    @Nested
    @DisplayName("Prefijos comunes")
    class Prefijos {

        /**
         * Comprueba que el patron generado para {@code lov} NO casaria con una clave real de
         * {@code otroLov}. Es la propiedad que hace granular a la invalidacion granular.
         */
        private void noSeArrastran(String lov, String claveDelOtro) {
            service.evictLovCaches(lov);

            assertThat(patronesUsados())
                    .as("ningun patron de %s debe casar con %s", lov, claveDelOtro)
                    .noneSatisfy(patron -> assertThat(claveDelOtro).matches(comoRegex(patron)));
        }

        /** Traduce un patron glob de Redis a una expresion regular equivalente. */
        private String comoRegex(String patron) {
            return java.util.Arrays.stream(patron.split("\\*", -1))
                    .map(java.util.regex.Pattern::quote)
                    .collect(java.util.stream.Collectors.joining(".*"));
        }

        @Test
        @DisplayName("invalidar Anchorage no arrastra AnchorageFoundation")
        void anchorageNoArrastraAnchorageFoundation() {
            noSeArrastran("Anchorage",
                    APP + "::lov:item::MasterDataService:getAnchorageFoundationByIdAndMapToDTO(1)");
        }

        @Test
        @DisplayName("invalidar Portal no arrastra PortalType")
        void portalNoArrastraPortalType() {
            noSeArrastran("Portal",
                    APP + "::lov:item::MasterDataService:getPortalTypeByCodeAndMapToDTO(A)");
        }

        @Test
        @DisplayName("invalidar Foundation no arrastra FoundationType")
        void foundationNoArrastraFoundationType() {
            noSeArrastran("Foundation",
                    APP + "::lov:list::MasterDataService:getFoundationTypeList");
        }

        @Test
        @DisplayName("tampoco se arrastran las claves del servicio ni las del resolver")
        void tampocoServicioNiResolver() {
            noSeArrastran("Anchorage", APP + "::lov:item::AnchorageFoundationService:findById(1)");
            noSeArrastran("Anchorage", APP + "::lov:item::lovIdByCode:AnchorageFoundation:A");
        }

        @Test
        @DisplayName("pero si casa con las claves propias del LOV invalidado")
        void siCasaConLasPropias() {
            // La contraparte: si el anclaje fuese tan estricto que no casara ni con las suyas,
            // los tests anteriores pasarian sin que se borrase nada.
            service.evictLovCaches("Anchorage");

            assertThat(patronesUsados())
                    .anySatisfy(patron -> assertThat(APP + "::lov:item::MasterDataService:getAnchorageByCodeAndMapToDTO(A)")
                            .matches(comoRegex(patron)))
                    .anySatisfy(patron -> assertThat(APP + "::lov:item::AnchorageService:findById(1)")
                            .matches(comoRegex(patron)))
                    .anySatisfy(patron -> assertThat(APP + "::lov:item::lovIdByCode:Anchorage:A")
                            .matches(comoRegex(patron)));
        }
    }

    @Nested
    @DisplayName("Borrado y fallos")
    class BorradoYFallos {

        @Test
        @DisplayName("las claves encontradas se borran en una sola llamada")
        void borraLoEncontrado() {
            byte[] primera = "k1".getBytes(StandardCharsets.UTF_8);
            byte[] segunda = "k2".getBytes(StandardCharsets.UTF_8);
            when(cursor.hasNext()).thenReturn(true, true, false);
            when(cursor.next()).thenReturn(primera, segunda);

            service.evictLovCaches();

            verify(keyCommands, org.mockito.Mockito.atLeastOnce()).del(primera, segunda);
        }

        @Test
        @DisplayName("sin claves que casen no se llama a del")
        void sinClavesNoBorra() {
            service.evictLovCaches();

            verify(keyCommands, never()).del(any(byte[][].class));
        }

        @Test
        @DisplayName("si Redis falla no se propaga la excepcion")
        void redisCaidoNoRompe() {
            // La invalidacion ocurre despues de confirmar la transaccion: si aqui se propagara el
            // fallo, una caida de Redis convertiria un guardado ya escrito en un error para el
            // cliente. Se prefiere servir datos obsoletos hasta que expire el TTL.
            when(connectionFactory.getConnection()).thenThrow(new IllegalStateException("Redis caido"));

            assertThatCode(() -> service.evictNormalServiceCaches("ProfileService"))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("Esquema de via")
    class Esquema {

        private static final String CLAVE_DE_UNA_VIA = APP + "::normal:item::TrackSchematicService:getSchematic:3";

        /** Un patron glob de SCAN como expresion regular: lo que hace Redis con el {@code *}. */
        private static boolean casa(String patron, String clave) {
            String regex = Arrays.stream(patron.split("\\*", -1)).map(Pattern::quote).collect(Collectors.joining(".*"));
            return clave.matches(regex);
        }

        @Test
        @DisplayName("se barre el esquema de todas las vias, y solo en normal:item")
        void todasLasVias() {
            service.evictTrackSchematics();

            assertThat(patronesUsados()).containsExactly(APP + "::normal:item::TrackSchematicService:*");
            assertThat(casa(patronesUsados().getFirst(), CLAVE_DE_UNA_VIA)).isTrue();
        }

        @Test
        @DisplayName("invalidar TrackService no arrastra el esquema: el ':' ancla el patron")
        void trackServiceNoArrastraElEsquema() {
            // Por eso el esquema vive en su propio servicio y los listeners lo vacian aparte.
            service.evictNormalServiceCaches("TrackService");

            assertThat(patronesUsados()).allSatisfy(patron -> assertThat(casa(patron, CLAVE_DE_UNA_VIA)).isFalse());
        }
    }

    @Nested
    @DisplayName("La generacion de la cache")
    class Generacion {

        @Test
        @DisplayName("cada tanda sube la generacion por su conexion antes de borrar nada")
        void subeAntesDeBorrar() {
            service.evictAfterLovWrite("PoleType");

            // Una lectura que cargo mientras tanto lo ve al guardar y deshace su put
            // (ResilientCache): si se subiera despues, su put podria colarse entre medias.
            var orden = inOrder(generation, keyCommands);
            orden.verify(generation).advance(connection);
            orden.verify(keyCommands, times(7)).scan(any(ScanOptions.class));
        }

        @Test
        @DisplayName("la sube aunque no haya ninguna clave que borrar")
        void subeSinClaves() {
            // Justo el caso de la carrera: la clave aun no existe y la guardara una lectura lenta.
            service.evictNormalServiceCaches("ProfileService");

            verify(generation, times(1)).advance(connection);
            verify(keyCommands, never()).del(any(byte[][].class));
        }

        @Test
        @DisplayName("con el cortocircuito abierto no la sube: lo hara la tanda que vacie lo pendiente")
        void conElCortocircuitoNoLaSube() {
            when(availability.isAvailable()).thenReturn(false, true);

            service.evictAfterLovWrite("PoleType");
            verify(generation, never()).advance(any());

            service.evictAfterLovWrite("PortalType");
            verify(generation, times(1)).advance(connection);
        }

        @Test
        @DisplayName("si subirla falla, la tanda entera queda pendiente y no se borra nada")
        void siFallaQuedaTodoPendiente() {
            doThrow(new RedisConnectionFailureException("Connection reset"))
                    .doNothing()
                    .when(generation).advance(connection);

            service.evictNormalServiceCaches("ProfileService");
            verify(keyCommands, never()).scan(any(ScanOptions.class));
            verify(availability, times(1)).markDegraded(eq("eviction"), any());

            service.evictNormalServiceCaches("TrackService");
            assertThat(patronesUsados()).containsExactlyInAnyOrder(
                    APP + "::normal:item::ProfileService:*",
                    APP + "::normal:list::ProfileService:*",
                    APP + "::normal:page::ProfileService:*",
                    APP + "::normal:search::ProfileService:*",
                    APP + "::normal:item::TrackService:*",
                    APP + "::normal:list::TrackService:*",
                    APP + "::normal:page::TrackService:*",
                    APP + "::normal:search::TrackService:*");
        }
    }

    @Nested
    @DisplayName("Una conexion por escritura, el cortocircuito y lo pendiente")
    class UnaConexionPorEscritura {

        @Test
        @DisplayName("una escritura de infraestructura barre los suyos, los dependientes, el esquema y el mapa en UNA conexion")
        void unaEscrituraDeInfraestructura() {
            service.evictAfterInfrastructureWrite(List.of("ProfileService", "DisconnectorService"));

            assertThat(patronesUsados()).containsExactly(
                    APP + "::normal:item::ProfileService:*",
                    APP + "::normal:list::ProfileService:*",
                    APP + "::normal:page::ProfileService:*",
                    APP + "::normal:search::ProfileService:*",
                    APP + "::normal:item::DisconnectorService:*",
                    APP + "::normal:list::DisconnectorService:*",
                    APP + "::normal:page::DisconnectorService:*",
                    APP + "::normal:search::DisconnectorService:*",
                    APP + "::normal:item::TrackSchematicService:*",
                    APP + "::normal:item::TrackMapService:*");
            // Diez patrones, una conexion: con una por patron y Redis caido, cada escritura
            // pagaba diez intentos fallidos y diez trazas, y la importacion del CI no acababa.
            verify(connectionFactory, times(1)).getConnection();
        }

        @Test
        @DisplayName("una escritura de catalogo barre sus cinco familias, el esquema y el mapa en UNA conexion")
        void unaEscrituraDeCatalogo() {
            service.evictAfterLovWrite("PoleType");

            assertThat(patronesUsados()).hasSize(7)
                    .endsWith(APP + "::normal:item::TrackSchematicService:*",
                            APP + "::normal:item::TrackMapService:*");
            verify(connectionFactory, times(1)).getConnection();
        }

        @Test
        @DisplayName("con el cortocircuito abierto no se abre ninguna conexion")
        void conElCortocircuitoAbiertoNoSeIntenta() {
            when(availability.isAvailable()).thenReturn(false);

            service.evictAfterInfrastructureWrite(List.of("ProfileService"));

            verify(connectionFactory, never()).getConnection();
        }

        @Test
        @DisplayName("un fallo de conexion degrada la cache una vez y no se propaga")
        void unFalloDeConexionDegradaYNoRevienta() {
            when(connectionFactory.getConnection())
                    .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));

            assertThatCode(() -> service.evictAfterInfrastructureWrite(List.of("ProfileService")))
                    .doesNotThrowAnyException();

            verify(availability, times(1)).markDegraded(eq("eviction"), any());
            verify(connectionFactory, times(1)).getConnection();
        }

        @Test
        @DisplayName("lo que se salto con el cortocircuito abierto se vacia en la siguiente tanda, una sola vez")
        void loSaltadoSeVaciaEnLaSiguiente() {
            when(availability.isAvailable()).thenReturn(false, true);
            service.evictAfterInfrastructureWrite(List.of("ProfileService"));
            verify(connectionFactory, never()).getConnection();

            // Redis vuelve: la siguiente escritura, de otro servicio, arrastra lo pendiente.
            service.evictAfterInfrastructureWrite(List.of("SectionInsulatorService"));

            assertThat(patronesUsados()).containsExactlyInAnyOrder(
                    APP + "::normal:item::ProfileService:*",
                    APP + "::normal:list::ProfileService:*",
                    APP + "::normal:page::ProfileService:*",
                    APP + "::normal:search::ProfileService:*",
                    APP + "::normal:item::SectionInsulatorService:*",
                    APP + "::normal:list::SectionInsulatorService:*",
                    APP + "::normal:page::SectionInsulatorService:*",
                    APP + "::normal:search::SectionInsulatorService:*",
                    APP + "::normal:item::TrackSchematicService:*",
                    APP + "::normal:item::TrackMapService:*");

            // Y ya no queda nada pendiente: la tercera solo barre lo suyo.
            service.evictNormalServiceCaches("TrackService");
            assertThat(patronesUsados()).hasSize(10 + 4)
                    .endsWith(APP + "::normal:item::TrackService:*",
                            APP + "::normal:list::TrackService:*",
                            APP + "::normal:page::TrackService:*",
                            APP + "::normal:search::TrackService:*");
        }

        @Test
        @DisplayName("un fallo a mitad de tanda deja pendiente solo lo que faltaba")
        void unFalloAMitadDejaPendienteLoQueFaltaba() {
            doReturn(cursor)
                    .doThrow(new RedisConnectionFailureException("Connection reset"))
                    .doReturn(cursor)
                    .when(keyCommands).scan(any(ScanOptions.class));

            // Seis patrones: el primero se vacia, el segundo falla, quedan pendientes cinco.
            service.evictAfterInfrastructureWrite(List.of("ProfileService"));
            verify(availability, times(1)).markDegraded(eq("eviction"), any());

            service.evictNormalServiceCaches("TrackService");

            List<String> patrones = patronesUsados();
            assertThat(patrones.subList(2, patrones.size())).containsExactlyInAnyOrder(
                    // los cinco que faltaban de la primera tanda...
                    APP + "::normal:list::ProfileService:*",
                    APP + "::normal:page::ProfileService:*",
                    APP + "::normal:search::ProfileService:*",
                    APP + "::normal:item::TrackSchematicService:*",
                    APP + "::normal:item::TrackMapService:*",
                    // ...y los de la segunda; el primero de la primera no se repite
                    APP + "::normal:item::TrackService:*",
                    APP + "::normal:list::TrackService:*",
                    APP + "::normal:page::TrackService:*",
                    APP + "::normal:search::TrackService:*");
        }
    }
}
