package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.configuration.cache.CacheNames;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheConfig;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheEvictService;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheKeyGenerator;
import com.alejandro.mtoconfiguration.enums.infrastructure.TrackAccessPointKind;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.AccessPointMark;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.Pole;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.TrackLine;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository.ProfileOnMap;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackAccessPointRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackAccessPointRepository.AccessPointOnMap;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository.TrackOnMap;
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
import org.springframework.cache.annotation.Cacheable;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Lo que el mapa de la catenaria saca de sus tres consultas, y como se cachea.
 *
 * <p>Los perfiles llegan del repositorio via a via y en el orden fisico; el servicio no los reordena:
 * cuenta el puesto de cada uno entre TODOS los de su via, se queda con los que tienen coordenadas y
 * decide si la linea une cada uno al anterior. Las consultas de verdad, con su orden y su filtro,
 * estan en {@code TrackMapQueriesIT}.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TrackMapServiceTest {

    /** Un grado de latitud, en metros, sobre la esfera del haversine. */
    private static final double METRES_PER_DEGREE = 111_195.08;

    @Mock
    private TrackRepository trackRepository;
    @Mock
    private ProfileRepository profileRepository;
    @Mock
    private TrackAccessPointRepository trackAccessPointRepository;

    private TrackMapService service;

    private final List<TrackOnMap> tracks = new ArrayList<>();
    private final List<ProfileOnMap> profiles = new ArrayList<>();
    private final List<AccessPointOnMap> accessPoints = new ArrayList<>();
    private long nextProfileId = 100;

    @BeforeEach
    void setUp() {
        service = new TrackMapService(trackRepository, profileRepository, trackAccessPointRepository);
        when(trackRepository.findForMap(any(), anyBoolean(), any())).thenReturn(tracks);
        when(profileRepository.findForMap(any(), anyBoolean(), any())).thenReturn(profiles);
        when(trackAccessPointRepository.findForMap(any(), anyBoolean(), any())).thenReturn(accessPoints);
    }

    private void track(long id, String name, Long packageId, String packageName) {
        tracks.add(new TrackOnMap(id, name, true, packageId, packageName));
    }

    /** Un perfil de la via, en el orden en que se añade; con {@code null}, sin situar. */
    private long profile(long trackId, String code, String kp, String latitude, String longitude) {
        long id = nextProfileId++;
        profiles.add(new ProfileOnMap(id, trackId, code, new BigDecimal(kp),
                latitude == null ? null : new BigDecimal(latitude),
                longitude == null ? null : new BigDecimal(longitude), "C860-A"));
        return id;
    }

    /** Una latitud a tantos metros al norte de 41°, sobre el mismo meridiano. */
    private static String north(double metres) {
        return BigDecimal.valueOf(41 + metres / METRES_PER_DEGREE).setScale(6, java.math.RoundingMode.HALF_UP)
                .toPlainString();
    }

    private TrackLine line(TrackMapDTO map, long trackId) {
        return map.tracks().stream().filter(track -> track.id() == trackId).findFirst().orElseThrow();
    }

    @Nested
    @DisplayName("Lo que lleva el mapa")
    class Contenido {

        @Test
        @DisplayName("cada poste situado, con su codigo, su KP en texto, sus coordenadas como numero y su tipo")
        void unPoste() {
            track(7, "TRACK 1", 4L, "RUBI");
            long id = profile(7, "3503CCA35", "197.860", "41.158144", "-8.629245");

            TrackMapDTO map = service.getMap(null, null);

            TrackLine via = line(map, 7);
            assertThat(via.name()).isEqualTo("TRACK 1");
            assertThat(via.enabled()).isTrue();
            assertThat(via.executionPackageId()).isEqualTo(4L);
            assertThat(via.executionPackageName()).isEqualTo("RUBI");
            assertThat(via.poles()).containsExactly(new Pole(id, "3503CCA35", "197.860", 41.158144, -8.629245,
                    "C860-A", true, 0, false));
        }

        @Test
        @DisplayName("el KP sale en texto plano, tambien el negativo y el que no cabe sin exponente")
        void kpPlano() {
            track(7, "TRACK 1", null, null);
            profiles.add(new ProfileOnMap(1L, 7L, "A", new BigDecimal("-77.960"), new BigDecimal("41"),
                    new BigDecimal("-8"), null));
            profiles.add(new ProfileOnMap(2L, 7L, "B", new BigDecimal("1E+3"), new BigDecimal("41"),
                    new BigDecimal("-8"), null));

            assertThat(line(service.getMap(null, null), 7).poles()).extracting(Pole::kp)
                    .containsExactly("-77.960", "1000");
        }

        @Test
        @DisplayName("el estado de un poste es el de su via: el perfil no tiene uno propio")
        void elEstadoEsElDeLaVia() {
            tracks.add(new TrackOnMap(7L, "TRACK 1", false, null, null));
            profile(7, "A", "1", "41", "-8");

            TrackLine via = line(service.getMap(null, null), 7);

            assertThat(via.enabled()).isFalse();
            assertThat(via.poles().getFirst().enabled()).isFalse();
        }

        @Test
        @DisplayName("el puesto se cuenta entre TODOS los perfiles de la via, tambien los que no tienen coordenadas")
        void elPuesto() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", null, null);
            profile(7, "B", "2", "41.000000", "-8");
            profile(7, "C", "3", null, null);
            profile(7, "D", "4", null, null);
            profile(7, "E", "5", "41.000100", "-8");

            TrackMapDTO map = service.getMap(null, null);
            TrackLine via = line(map, 7);

            assertThat(via.profiles()).isEqualTo(5);
            assertThat(via.located()).isEqualTo(2);
            assertThat(via.poles()).extracting(Pole::code).containsExactly("B", "E");
            assertThat(via.poles()).extracting(Pole::index).containsExactly(1, 4);
        }

        @Test
        @DisplayName("los postes salen en el orden en que llegan, que es el fisico: aqui no se reordenan")
        void elOrdenEsElDelRepositorio() {
            track(7, "TRACK 1", null, null);
            profile(7, "KP-ALTO", "900", "41.000000", "-8");
            profile(7, "KP-BAJO", "-77", "41.000100", "-8");

            assertThat(line(service.getMap(null, null), 7).poles()).extracting(Pole::code)
                    .containsExactly("KP-ALTO", "KP-BAJO");
        }

        @Test
        @DisplayName("una via con perfiles y ninguno situado sale, con sus recuentos y sin postes")
        void viaSinSituados() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", null, null);
            profile(7, "B", "2", null, null);

            TrackLine via = line(service.getMap(null, null), 7);

            assertThat(via.profiles()).isEqualTo(2);
            assertThat(via.located()).isZero();
            assertThat(via.poles()).isEmpty();
        }

        @Test
        @DisplayName("una via sin ningun perfil vivo no es una via del mapa")
        void viaSinPerfiles() {
            track(7, "TRACK 1", null, null);
            track(8, "TRACK 2", null, null);
            profile(8, "A", "1", "41", "-8");

            assertThat(service.getMap(null, null).tracks()).extracting(TrackLine::id).containsExactly(8L);
        }

        @Test
        @DisplayName("los totales son la suma de los de las vias")
        void totales() {
            track(7, "TRACK 1", null, null);
            track(8, "TRACK 2", null, null);
            profile(7, "A", "1", "41", "-8");
            profile(7, "B", "2", null, null);
            profile(8, "C", "1", "41", "-8");
            profile(8, "D", "2", "41", "-8");
            profile(8, "E", "3", null, null);

            TrackMapDTO map = service.getMap(null, null);

            assertThat(map.profiles()).isEqualTo(5);
            assertThat(map.located()).isEqualTo(3);
        }

        @Test
        @DisplayName("sin nada que casar con el filtro, un mapa vacio: ceros y listas vacias, no nulos")
        void vacio() {
            TrackMapDTO map = service.getMap(99L, null);

            assertThat(map.profiles()).isZero();
            assertThat(map.located()).isZero();
            assertThat(map.tracks()).isEmpty();
            assertThat(map.accessPoints()).isEmpty();
        }

        @Test
        @DisplayName("todas las listas son ArrayList: van a Redis")
        void listasMutables() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", "41", "-8");

            TrackMapDTO map = service.getMap(null, null);

            assertThat(map.tracks()).isExactlyInstanceOf(ArrayList.class);
            assertThat(map.accessPoints()).isExactlyInstanceOf(ArrayList.class);
            assertThat(map.tracks().getFirst().poles()).isExactlyInstanceOf(ArrayList.class);
        }
    }

    @Nested
    @DisplayName("La linea de la catenaria (joinsPrevious)")
    class Linea {

        @Test
        @DisplayName("el primer poste situado de una via no se une a nada, y cada via empieza de nuevo")
        void elPrimero() {
            track(7, "TRACK 1", null, null);
            track(8, "TRACK 2", null, null);
            profile(7, "A", "1", north(0), "-8");
            profile(7, "B", "2", north(50), "-8");
            profile(8, "C", "1", north(60), "-8");
            profile(8, "D", "2", north(110), "-8");

            TrackMapDTO map = service.getMap(null, null);

            assertThat(line(map, 7).poles()).extracting(Pole::joinsPrevious).containsExactly(false, true);
            assertThat(line(map, 8).poles()).extracting(Pole::joinsPrevious).containsExactly(false, true);
        }

        @Test
        @DisplayName("a mas de 1.500 m en linea recta la linea se corta, y sigue despues del salto")
        void elSalto() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", north(0), "-8");
            profile(7, "B", "2", north(60), "-8");
            profile(7, "C", "3", north(60 + 1600), "-8");      // un salto de kilometracion
            profile(7, "D", "4", north(60 + 1600 + 55), "-8");

            assertThat(line(service.getMap(null, null), 7).poles()).extracting(Pole::joinsPrevious)
                    .containsExactly(false, true, false, true);
        }

        @Test
        @DisplayName("el corte es a MAS de 1.500 m: justo por debajo une y justo por encima no")
        void elLimite() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", north(0), "-8");
            profile(7, "B", "2", north(1490), "-8");
            profile(7, "C", "3", north(1490 + 1510), "-8");

            assertThat(TrackMapService.JOIN_LIMIT_METRES).isEqualTo(1500);
            assertThat(line(service.getMap(null, null), 7).poles()).extracting(Pole::joinsPrevious)
                    .containsExactly(false, true, false);
        }

        @Test
        @DisplayName("un poste sin situar por medio no corta la linea: se mide entre los dos situados que lo rodean")
        void unoSinSituarPorMedio() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", north(0), "-8");
            profile(7, "SIN", "2", null, null);
            profile(7, "B", "3", north(110), "-8");

            List<Pole> poles = line(service.getMap(null, null), 7).poles();

            assertThat(poles).extracting(Pole::code).containsExactly("A", "B");
            assertThat(poles).extracting(Pole::index).containsExactly(0, 2);
            assertThat(poles).extracting(Pole::joinsPrevious).containsExactly(false, true);
        }

        @Test
        @DisplayName("una tirada larga de postes sin situar si la corta: los dos que quedan estan a mas de 1.500 m")
        void unaTiradaSinSituar() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", north(0), "-8");
            for (int i = 0; i < 40; i++) {
                profile(7, "SIN-" + i, String.valueOf(2 + i), null, null);
            }
            profile(7, "B", "50", north(2000), "-8");

            List<Pole> poles = line(service.getMap(null, null), 7).poles();

            assertThat(poles).extracting(Pole::index).containsExactly(0, 41);
            assertThat(poles).extracting(Pole::joinsPrevious).containsExactly(false, false);
        }

        @Test
        @DisplayName("la distancia es la del haversine: de Casa da Música a Santo Ovídio, unos 5,3 km")
        void haversine() {
            assertThat(TrackMapService.metresBetween(41.1608, -8.6285, 41.1157, -8.6063))
                    .isCloseTo(5350, within(30.0));
            assertThat(TrackMapService.metresBetween(41, -8, 42, -8)).isCloseTo(METRES_PER_DEGREE, within(1.0));
            assertThat(TrackMapService.metresBetween(41.158144, -8.629245, 41.158144, -8.629245)).isZero();
            // Sobre un paralelo el grado encoge con el coseno de la latitud.
            assertThat(TrackMapService.metresBetween(60, 0, 60, 1)).isCloseTo(METRES_PER_DEGREE / 2, within(10.0));
        }
    }

    @Nested
    @DisplayName("El orden de las vias")
    class Orden {

        @Test
        @DisplayName("por paquete y por nombre, los dos en orden natural: la TRACK 2 delante de la TRACK 10")
        void natural() {
            track(1, "TRACK 10", 2L, "EP11A");
            track(2, "TRACK 2", 2L, "EP11A");
            track(3, "track 1", 2L, "EP11A");
            track(4, "TRACK 1", 1L, "EP4");
            track(5, "BRETELLE 6+225 TRACK 1", 3L, "RUBI");
            track(6, "SUELTA", null, null);
            tracks.forEach(track -> profile(track.id(), "P", "1", "41", "-8"));

            assertThat(service.getMap(null, null).tracks()).extracting(TrackLine::id)
                    .containsExactly(4L, 3L, 2L, 1L, 5L, 6L);
        }

        @Test
        @DisplayName("dos vias con el mismo nombre en el mismo paquete, por su id: el orden no baila")
        void desempate() {
            track(9, "TRACK 1", 1L, "EP4");
            track(3, "TRACK 1", 1L, "EP4");
            tracks.forEach(track -> profile(track.id(), "P", "1", "41", "-8"));

            assertThat(service.getMap(null, null).tracks()).extracting(TrackLine::id).containsExactly(3L, 9L);
        }

        @Test
        @DisplayName("las cifras se comparan como numeros, con ceros delante o sin ellos")
        void cifras() {
            assertThat(TrackMapService.naturally("TRACK 2", "TRACK 10")).isNegative();
            assertThat(TrackMapService.naturally("EP4", "EP11A")).isNegative();
            assertThat(TrackMapService.naturally("EP9A", "EP9B")).isNegative();
            assertThat(TrackMapService.naturally("TRACK 02", "TRACK 3")).isNegative();
            assertThat(TrackMapService.naturally("TRACK 1", "TRACK 1 BIS")).isNegative();
            // Solo las cifras ASCII son un numero: con otras (\u0663, arabiga) el orden dejaba de ser total
            // (A < \u0663 < 109 < A) y ordenar muchas vias podia fallar.
            assertThat(TrackMapService.naturally("109", "A")).isNegative();
            assertThat(TrackMapService.naturally("A", "\u0663")).isNegative();
            assertThat(TrackMapService.naturally("109", "\u0663")).isNegative();
            assertThat(TrackMapService.naturally("TRACK 1", "TRACK 1")).isZero();
            assertThat(TrackMapService.naturally("12345678901234567890123", "2")).isPositive();
        }
    }

    @Nested
    @DisplayName("Los puntos de acceso")
    class Accesos {

        @Test
        @DisplayName("cada uno con su via, su clase, su KP en texto y sus coordenadas como numero")
        void unAcceso() {
            track(7, "TRACK 1", null, null);
            profile(7, "A", "1", "41", "-8");
            accessPoints.add(new AccessPointOnMap(30L, "PN 110+176", TrackAccessPointKind.LEVEL_CROSSING, 7L,
                    "TRACK 1", new BigDecimal("110176.000"), new BigDecimal("32.123456"),
                    new BigDecimal("34.654321"), true));
            accessPoints.add(new AccessPointOnMap(31L, "Cochera", TrackAccessPointKind.DEPOT, 7L, "TRACK 1", null,
                    new BigDecimal("32.2"), new BigDecimal("34.7"), false));

            assertThat(service.getMap(null, null).accessPoints()).containsExactly(
                    new AccessPointMark(30L, "PN 110+176", "LEVEL_CROSSING", 7L, "TRACK 1", "110176.000", 32.123456,
                            34.654321, true),
                    new AccessPointMark(31L, "Cochera", "DEPOT", 7L, "TRACK 1", null, 32.2, 34.7, false));
        }

        @Test
        @DisplayName("salen en el orden de las vias de la respuesta, y el de una via sin perfiles, al final")
        void enElOrdenDeLasVias() {
            track(1, "TRACK 10", null, null);
            track(2, "TRACK 2", null, null);
            track(3, "SIN PERFILES", null, null);
            profile(1, "A", "1", "41", "-8");
            profile(2, "B", "1", "41", "-8");
            for (long trackId : new long[] {3, 1, 2}) {
                accessPoints.add(new AccessPointOnMap(30 + trackId, "Acceso " + trackId,
                        TrackAccessPointKind.PREPARED_ACCESS, trackId, "x", null, BigDecimal.ONE, BigDecimal.ONE,
                        true));
            }

            assertThat(service.getMap(null, null).accessPoints()).extracting(AccessPointMark::trackId)
                    .containsExactly(2L, 1L, 3L);
        }
    }

    @Nested
    @DisplayName("El filtro")
    class Filtro {

        @Test
        @DisplayName("sin parametros se pide todo: tres consultas, las tres sin filtro")
        void todo() {
            service.getMap(null, null);

            verify(trackRepository).findForMap(eq(null), eq(true), any());
            verify(profileRepository).findForMap(eq(null), eq(true), any());
            verify(trackAccessPointRepository).findForMap(eq(null), eq(true), any());
        }

        @Test
        @DisplayName("sin vias, la lista del IN no va vacia: lleva un id que no existe y no se mira")
        void elInNuncaVaVacio() {
            service.getMap(4L, null);

            ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.captor();
            verify(profileRepository).findForMap(eq(4L), eq(true), ids.capture());
            assertThat(ids.getValue()).isNotEmpty();
        }

        @Test
        @DisplayName("con paquete y vias, las tres consultas llevan las dos cosas")
        void paqueteYVias() {
            service.getMap(4L, List.of(7L, 8L));

            verify(trackRepository).findForMap(4L, false, List.of(7L, 8L));
            verify(profileRepository).findForMap(4L, false, List.of(7L, 8L));
            verify(trackAccessPointRepository).findForMap(4L, false, List.of(7L, 8L));
        }

        @Test
        @DisplayName("la seleccion va sin repetir y en orden; sin ninguna via es no filtrar")
        void seleccion() {
            assertThat(TrackMapService.selection(Arrays.asList(8L, 7L, null, 8L))).containsExactly(7L, 8L)
                    .isExactlyInstanceOf(ArrayList.class);
            assertThat(TrackMapService.selection(null)).isNull();
            assertThat(TrackMapService.selection(List.of())).isNull();
            assertThat(TrackMapService.selection(Arrays.asList((Long) null))).isNull();
        }
    }

    @Nested
    @DisplayName("Cache")
    class Cache {

        private final RedisCacheKeyGenerator generador =
                new RedisCacheKeyGenerator(new RedisCacheConfig().redisCacheKeyObjectMapper());

        @Test
        @DisplayName("se cachea como elemento normal por el generador de claves, y lee en transaccion")
        void anotaciones() throws NoSuchMethodException {
            Method metodo = TrackMapService.class.getMethod("getMap", Long.class, List.class);

            Cacheable cacheable = metodo.getAnnotation(Cacheable.class);
            assertThat(cacheable.cacheNames()).containsExactly(CacheNames.NORMAL_ITEM);
            assertThat(cacheable.keyGenerator()).isEqualTo("redisCacheKeyGenerator");
            assertThat(cacheable.condition()).as("sin #root.target.cacheable: aqui siempre").isEmpty();

            Transactional transactional = metodo.getAnnotation(Transactional.class);
            assertThat(transactional.readOnly()).isTrue();
        }

        @Test
        @DisplayName("la clave que genera es la que barre la invalidacion, con el filtro que sea")
        void laClaveCasaConLaInvalidacion() {
            assertThat(RedisCacheEvictService.TRACK_MAP_KEY_PREFIX).isEqualTo("TrackMapService:");
            assertThat(generador.buildKey(service, "getMap", null, null))
                    .isEqualTo(RedisCacheEvictService.TRACK_MAP_KEY_PREFIX + "getMap:null:null");
            assertThat(generador.buildKey(service, "getMap", 4L, null))
                    .isEqualTo(RedisCacheEvictService.TRACK_MAP_KEY_PREFIX + "getMap:4:null");
            assertThat(generador.buildKey(service, "getMap", 4L, TrackMapService.selection(List.of(8L, 7L))))
                    .startsWith(RedisCacheEvictService.TRACK_MAP_KEY_PREFIX + "getMap:4:");
        }

        @Test
        @DisplayName("la misma seleccion en otro orden es la misma clave, y otra seleccion, otra clave")
        void laClaveNoDependeDelOrden() {
            String unas = generador.buildKey(service, "getMap", null, TrackMapService.selection(List.of(8L, 7L)));
            String lasMismas = generador.buildKey(service, "getMap", null,
                    TrackMapService.selection(List.of(7L, 8L, 7L)));
            String otras = generador.buildKey(service, "getMap", null, TrackMapService.selection(List.of(7L, 9L)));

            assertThat(lasMismas).isEqualTo(unas);
            assertThat(otras).isNotEqualTo(unas);
        }
    }
}
