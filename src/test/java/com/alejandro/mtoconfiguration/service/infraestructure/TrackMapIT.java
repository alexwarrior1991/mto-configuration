package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.core.exception.ValidationException;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter.ProfileFilter;
import com.alejandro.mtoconfiguration.model.synchronous.lov.ProfileStatusDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.AccessPointMark;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.Pole;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.TrackLine;
import com.alejandro.mtoconfiguration.support.PostgresTestDatabase;
import com.alejandro.mtoconfiguration.support.SqlStatementRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Las coordenadas de un perfil (V36) y el mapa de la catenaria ({@code GET /tracks/map}) de punta a
 * punta: los servicios reales contra PostgreSQL, con el esquema de las migraciones.
 *
 * <p>Lo que no ve {@code TrackMapServiceTest}, que trabaja con repositorios simulados: que las tres
 * consultas filtran por paquete y por via, que no traen lo borrado (ni el perfil, ni el acceso, ni la
 * via entera), que el orden de los postes es el fisico ({@code orderInTrack} antes que el KP, como en
 * una via con la kilometracion reiniciada), y que el mapa cuesta tres sentencias, tenga las vias y los
 * postes que tenga. Y de las coordenadas: que un {@code PUT} las guarda, las cambia y las vacia, que
 * salen en el detalle, en la lista y en la ficha, y que el evento del perfil NO las lleva.
 *
 * <p>Los datos se insertan con SQL, como en {@code SteadyArmFetchIT}; lo que se prueba se lee, y se
 * escribe, por el servicio.
 */
@SpringBootTest
@DisplayName("Las coordenadas de un perfil y el mapa de la catenaria")
class TrackMapIT {

    private static final long PACKAGE = -3601L;
    private static final long OTHER_PACKAGE = -3602L;
    /** Las vias del paquete: la 2 va delante de la 10 (orden natural), y la borrada no sale. */
    private static final long TRACK_10 = -3610L;
    private static final long TRACK_2 = -3611L;
    private static final long TRACK_WITHOUT_COORDINATES = -3612L;
    private static final long TRACK_WITHOUT_PROFILES = -3613L;
    private static final long DELETED_TRACK = -3614L;
    private static final long TRACK_OF_OTHER_PACKAGE = -3615L;
    private static final long POLE_TYPE = -3620L;
    private static final long PROFILE = -3630000L;
    private static final long ACCESS_POINT = -3640L;
    private static final long SECTIONING = -3650L;
    private static final long CANTILEVER_TYPE = -3651L;
    private static final long CANTILEVER = -3660L;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry);
        registry.add("app.lov.seed-on-startup", () -> "false");
        registry.add("spring.jpa.properties.hibernate.session_factory.statement_inspector",
                SqlStatementRecorder.class::getName);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private TrackMapService trackMapService;
    @Autowired
    private TrackMapKmlService trackMapKmlService;
    @Autowired
    private ProfileService profileService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void inserta() {
        limpia();
        paquete(PACKAGE, "IT-MAP-EP");
        paquete(OTHER_PACKAGE, "IT-MAP-OTRO");
        via(TRACK_10, "IT-MAP TRACK 10", PACKAGE, true, false);
        via(TRACK_2, "IT-MAP TRACK 2", PACKAGE, false, false);
        via(TRACK_WITHOUT_COORDINATES, "IT-MAP TRACK 30", PACKAGE, true, false);
        via(TRACK_WITHOUT_PROFILES, "IT-MAP TRACK 40", PACKAGE, true, false);
        via(DELETED_TRACK, "IT-MAP TRACK 50", PACKAGE, true, true);
        via(TRACK_OF_OTHER_PACKAGE, "IT-MAP TRACK 1", OTHER_PACKAGE, true, false);
        jdbcTemplate.update("""
                insert into pole_type (id, code, description, enabled, create_date, create_user,
                        version_date, version_user, version_number)
                values (?, 'IT-MAP-C860', 'poste', true, now(), 'test', now(), 'test', 1)
                """, POLE_TYPE);

        // TRACK 2: el orden fisico no es el del KP (la kilometracion se reinicia), hay uno sin situar
        // por medio, uno borrado, y un salto de mas de 1.500 m antes del ultimo.
        perfil(1, TRACK_2, "P-A", "900.000", 1, "41.158144", "-8.629245", POLE_TYPE, false);
        perfil(2, TRACK_2, "P-SIN", "950.000", 2, null, null, null, false);
        perfil(3, TRACK_2, "P-B", "-77.960", 3, "41.158600", "-8.629245", null, false);
        perfil(4, TRACK_2, "P-BORRADO", "10.000", 4, "41.158700", "-8.629245", null, true);
        perfil(5, TRACK_2, "P-C", "20.000", 5, "41.180000", "-8.629245", null, false);
        // TRACK 10: sin orderInTrack, por KP y por id.
        perfil(6, TRACK_10, "Q-2", "200.000", null, "41.120500", "-8.610000", null, false);
        perfil(7, TRACK_10, "Q-1", "100.000", null, "41.120000", "-8.610000", null, false);
        perfil(8, TRACK_WITHOUT_COORDINATES, "R-1", "1.000", 1, null, null, null, false);
        perfil(9, TRACK_WITHOUT_COORDINATES, "R-2", "2.000", 2, null, null, null, false);
        perfil(10, DELETED_TRACK, "S-1", "1.000", 1, "41.100000", "-8.600000", null, false);
        perfil(11, TRACK_OF_OTHER_PACKAGE, "T-1", "1.000", 1, "32.000000", "34.800000", null, false);

        acceso(1, "IT-MAP PN", TRACK_10, "150.000", "41.120300", "-8.610100", false);
        acceso(2, "IT-MAP SIN COORDENADAS", TRACK_10, "160.000", null, null, false);
        acceso(3, "IT-MAP BORRADO", TRACK_10, "170.000", "41.120400", "-8.610100", true);
        acceso(4, "IT-MAP COCHERA", TRACK_2, null, "41.158000", "-8.629000", false);
        acceso(5, "IT-MAP EN VIA SIN PERFILES", TRACK_WITHOUT_PROFILES, "5.000", "41.130000", "-8.620000", false);
        acceso(6, "IT-MAP DE OTRO PAQUETE", TRACK_OF_OTHER_PACKAGE, "5.000", "32.000100", "34.800100", false);
    }

    @AfterEach
    void limpia() {
        String tracks = "(select id from track where name like 'IT-MAP%')";
        String profiles = "(select id from profile where track_id in " + tracks + ")";
        jdbcTemplate.update("delete from outbox_message where aggregate_type = 'profile' and aggregate_id in "
                + "(select id::text from profile where track_id in " + tracks + ")");
        jdbcTemplate.update("delete from profile_aud where id in " + profiles);
        jdbcTemplate.update("delete from track_access_point where track_id in " + tracks);
        jdbcTemplate.update("delete from cantilever where profile_id in " + profiles);
        jdbcTemplate.update("delete from profile_sectioning where profile_id in " + profiles);
        jdbcTemplate.update("delete from sectioning where id = ?", SECTIONING);
        jdbcTemplate.update("delete from cantilever_type where id = ?", CANTILEVER_TYPE);
        jdbcTemplate.update("delete from profile where track_id in " + tracks);
        jdbcTemplate.update("delete from track where name like 'IT-MAP%'");
        jdbcTemplate.update("delete from pole_type where id = ?", POLE_TYPE);
        jdbcTemplate.update("delete from execution_package where id in (?, ?)", PACKAGE, OTHER_PACKAGE);
    }

    private void paquete(long id, String nombre) {
        jdbcTemplate.update("""
                insert into execution_package (id, name, enabled, deleted, initial_package,
                        length, start_date, end_date, create_date, create_user,
                        version_date, version_user, version_number)
                values (?, ?, true, false, false, 0, date '2020-01-01',
                        date '2020-12-31', now(), 'test', now(), 'test', 1)
                """, id, nombre);
    }

    private void via(long id, String nombre, long paquete, boolean activa, boolean borrada) {
        jdbcTemplate.update("""
                insert into track (id, name, status, deleted, execution_package_id, create_date,
                        create_user, version_date, version_user, version_number)
                values (?, ?, ?, ?, ?, now(), 'test', now(), 'test', 1)
                """, id, nombre, activa, borrada, paquete);
    }

    private void perfil(int n, long via, String codigo, String kp, Integer orden, String latitud, String longitud,
                        Long tipo, boolean borrado) {
        jdbcTemplate.update("""
                insert into profile (id, profile_id, kilometric_point, order_in_track, track_id, latitude, longitude,
                        pole_type_id, deleted, create_date, create_user, version_date, version_user, version_number)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, now(), 'test', now(), 'test', 1)
                """, PROFILE - n, codigo, new BigDecimal(kp), orden, via, decimal(latitud), decimal(longitud), tipo,
                borrado);
    }

    private void acceso(int n, String nombre, long via, String kp, String latitud, String longitud, boolean borrado) {
        jdbcTemplate.update("""
                insert into track_access_point (id, name, kind, side, road_rail_access, status, deleted, track_id,
                        kilometric_point, latitude, longitude, create_date, create_user, version_date, version_user,
                        version_number)
                values (?, ?, 'LEVEL_CROSSING', 'BOTH', true, true, ?, ?, ?, ?, ?, now(), 'test', now(), 'test', 1)
                """, ACCESS_POINT - n, nombre, borrado, via, decimal(kp), decimal(latitud), decimal(longitud));
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private static TrackLine linea(TrackMapDTO mapa, long via) {
        return mapa.tracks().stream().filter(track -> track.id() == via).findFirst().orElseThrow();
    }

    @Nested
    @DisplayName("El mapa")
    class Mapa {

        @Test
        @DisplayName("el de un paquete: sus vias con algun perfil vivo, en orden natural, con sus recuentos")
        void deUnPaquete() {
            TrackMapDTO mapa = trackMapService.getMap(PACKAGE, null);

            // La 2 delante de la 10; la que no tiene perfiles y la borrada no salen; la de otro paquete, tampoco.
            assertThat(mapa.tracks()).extracting(TrackLine::id)
                    .containsExactly(TRACK_2, TRACK_10, TRACK_WITHOUT_COORDINATES);
            assertThat(mapa.tracks()).extracting(TrackLine::executionPackageName).containsOnly("IT-MAP-EP");
            assertThat(mapa.tracks()).extracting(TrackLine::executionPackageId).containsOnly(PACKAGE);
            assertThat(mapa.profiles()).isEqualTo(4 + 2 + 2);
            assertThat(mapa.located()).isEqualTo(3 + 2);

            TrackLine sinCoordenadas = linea(mapa, TRACK_WITHOUT_COORDINATES);
            assertThat(sinCoordenadas.profiles()).isEqualTo(2);
            assertThat(sinCoordenadas.located()).isZero();
            assertThat(sinCoordenadas.poles()).isEmpty();
        }

        @Test
        @DisplayName("los postes, en el orden fisico de su via, con su puesto entre todos y la linea cortada en el salto")
        void losPostesDeUnaVia() {
            TrackLine via = linea(trackMapService.getMap(PACKAGE, null), TRACK_2);

            assertThat(via.name()).isEqualTo("IT-MAP TRACK 2");
            assertThat(via.enabled()).isFalse();
            assertThat(via.profiles()).as("el borrado no cuenta").isEqualTo(4);
            assertThat(via.located()).isEqualTo(3);
            assertThat(via.poles()).containsExactly(
                    new Pole(PROFILE - 1, "P-A", "900.000", 41.158144, -8.629245, "IT-MAP-C860", false, 0, false),
                    // 51 m mas alla, con uno sin situar por medio: se une, y su puesto es el 2.
                    new Pole(PROFILE - 3, "P-B", "-77.960", 41.1586, -8.629245, null, false, 2, true),
                    // A 2,4 km: la linea se corta.
                    new Pole(PROFILE - 5, "P-C", "20.000", 41.18, -8.629245, null, false, 3, false));
        }

        @Test
        @DisplayName("sin orderInTrack, los postes van por KP")
        void porKpSinOrden() {
            TrackLine via = linea(trackMapService.getMap(PACKAGE, null), TRACK_10);

            assertThat(via.poles()).extracting(Pole::code).containsExactly("Q-1", "Q-2");
            assertThat(via.poles()).extracting(Pole::index).containsExactly(0, 1);
            assertThat(via.poles()).extracting(Pole::joinsPrevious).containsExactly(false, true);
            assertThat(via.poles()).extracting(Pole::enabled).containsOnly(true);
        }

        @Test
        @DisplayName("los accesos: los vivos con coordenadas, en el orden de las vias, tambien el de una via sin perfiles")
        void losAccesos() {
            List<AccessPointMark> accesos = trackMapService.getMap(PACKAGE, null).accessPoints();

            assertThat(accesos).containsExactly(
                    new AccessPointMark(ACCESS_POINT - 4, "IT-MAP COCHERA", "LEVEL_CROSSING", TRACK_2,
                            "IT-MAP TRACK 2", null, 41.158, -8.629, true),
                    new AccessPointMark(ACCESS_POINT - 1, "IT-MAP PN", "LEVEL_CROSSING", TRACK_10,
                            "IT-MAP TRACK 10", "150.000", 41.1203, -8.6101, true),
                    new AccessPointMark(ACCESS_POINT - 5, "IT-MAP EN VIA SIN PERFILES", "LEVEL_CROSSING",
                            TRACK_WITHOUT_PROFILES, "IT-MAP TRACK 40", "5.000", 41.13, -8.62, true));
        }

        @Test
        @DisplayName("por vias: las pedidas y ninguna mas, sean del paquete que sean")
        void porVias() {
            TrackMapDTO mapa = trackMapService.getMap(null,
                    TrackMapService.selection(List.of(TRACK_OF_OTHER_PACKAGE, TRACK_10, TRACK_10)));

            // Por paquete (IT-MAP-EP delante de IT-MAP-OTRO) y luego por nombre.
            assertThat(mapa.tracks()).extracting(TrackLine::id).containsExactly(TRACK_10, TRACK_OF_OTHER_PACKAGE);
            assertThat(mapa.profiles()).isEqualTo(3);
            assertThat(mapa.located()).isEqualTo(3);
            assertThat(mapa.accessPoints()).extracting(AccessPointMark::id)
                    .containsExactly(ACCESS_POINT - 1, ACCESS_POINT - 6);
        }

        @Test
        @DisplayName("con paquete y vias, las vias pedidas que son de ese paquete")
        void porPaqueteYVias() {
            TrackMapDTO mapa = trackMapService.getMap(PACKAGE, List.of(TRACK_10, TRACK_OF_OTHER_PACKAGE));

            assertThat(mapa.tracks()).extracting(TrackLine::id).containsExactly(TRACK_10);
            assertThat(mapa.accessPoints()).extracting(AccessPointMark::id).containsExactly(ACCESS_POINT - 1);
        }

        @Test
        @DisplayName("sin filtro salen todas las vias con perfiles, las de aqui entre ellas")
        void todo() {
            TrackMapDTO mapa = trackMapService.getMap(null, null);

            assertThat(mapa.tracks()).extracting(TrackLine::id)
                    .contains(TRACK_2, TRACK_10, TRACK_WITHOUT_COORDINATES, TRACK_OF_OTHER_PACKAGE)
                    .doesNotContain(DELETED_TRACK, TRACK_WITHOUT_PROFILES);
            assertThat(mapa.profiles())
                    .isEqualTo(mapa.tracks().stream().mapToInt(TrackLine::profiles).sum());
            assertThat(mapa.located())
                    .isEqualTo(mapa.tracks().stream().mapToInt(TrackLine::located).sum());
        }

        @Test
        @DisplayName("un paquete o una via que no existen, o una via borrada, dan un mapa vacio: no un 404")
        void loQueNoCasa() {
            for (TrackMapDTO mapa : List.of(trackMapService.getMap(-999999L, null),
                    trackMapService.getMap(null, List.of(-999999L)),
                    trackMapService.getMap(null, List.of(DELETED_TRACK)))) {
                assertThat(mapa.tracks()).isEmpty();
                assertThat(mapa.accessPoints()).isEmpty();
                assertThat(mapa.profiles()).isZero();
                assertThat(mapa.located()).isZero();
            }
        }

        @Test
        @DisplayName("cuesta tres sentencias, tenga las vias y los postes que tenga")
        void tresSentencias() {
            jdbcTemplate.update("""
                    insert into profile (id, profile_id, kilometric_point, order_in_track, track_id, latitude,
                            longitude, pole_type_id, deleted, create_date, create_user, version_date, version_user,
                            version_number)
                    select ? - 1000 - g, 'BULK-' || g, g, 100 + g, ?, 41.2 + g * 0.0001, -8.6, ?, false, now(), 'test',
                           now(), 'test', 1
                    from generate_series(1, 500) g
                    """, PROFILE, TRACK_10, POLE_TYPE);
            SqlStatementRecorder.clear();

            TrackMapDTO mapa = trackMapService.getMap(PACKAGE, null);

            assertThat(linea(mapa, TRACK_10).poles()).hasSize(502);
            // Los que tienen orderInTrack van delante de los dos que no lo tienen.
            assertThat(linea(mapa, TRACK_10).poles().getFirst().poleType()).isEqualTo("IT-MAP-C860");
            assertThat(linea(mapa, TRACK_10).poles()).extracting(Pole::code).endsWith("Q-1", "Q-2");
            List<String> sentencias = SqlStatementRecorder.statements().stream()
                    .filter(sql -> sql.stripLeading().toLowerCase().startsWith("select")).toList();
            assertThat(sentencias).as("las vias, sus perfiles y sus accesos: %s", sentencias).hasSize(3);
        }
    }

    @Nested
    @DisplayName("El mapa como fichero KML")
    class Kml {

        private org.w3c.dom.Document kml(Long paquete, List<Long> vias) throws Exception {
            var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            return factory.newDocumentBuilder().parse(
                    new java.io.ByteArrayInputStream(trackMapKmlService.export(paquete, vias).content()));
        }

        private List<String> textos(org.w3c.dom.Node desde, String ruta) throws Exception {
            var nodos = (org.w3c.dom.NodeList) javax.xml.xpath.XPathFactory.newInstance().newXPath()
                    .evaluate(ruta, desde, javax.xml.xpath.XPathConstants.NODESET);
            List<String> textos = new java.util.ArrayList<>();
            for (int i = 0; i < nodos.getLength(); i++) {
                textos.add(nodos.item(i).getTextContent());
            }
            return textos;
        }

        /** Sin espacio de nombres en la ruta: los elementos se buscan por su nombre local. */
        private static String e(String nombre) {
            return "*[local-name()='" + nombre + "']";
        }

        @Test
        @DisplayName("de un paquete: sus vias situadas, sus postes vivos con coordenadas y lo que la ficha dice de cada uno")
        void deUnPaquete() throws Exception {
            jdbcTemplate.update("""
                    insert into sectioning (id, code, description, enabled, create_date, create_user,
                            version_date, version_user, version_number)
                    values (?, 'IT-MAP-SM', 'seccionamiento', true, now(), 'test', now(), 'test', 1)
                    """, SECTIONING);
            jdbcTemplate.update("insert into profile_sectioning (profile_id, sectioning_id) values (?, ?)",
                    PROFILE - 1, SECTIONING);
            jdbcTemplate.update("""
                    insert into cantilever_type (id, code, description, enabled, create_date, create_user,
                            version_date, version_user, version_number)
                    values (?, 'IT-MAP-CS', 'mensula', true, now(), 'test', now(), 'test', 1)
                    """, CANTILEVER_TYPE);
            cantilever(1, PROFILE - 1, CANTILEVER_TYPE, "5.300", "20", false);
            cantilever(2, PROFILE - 1, null, "5.250", "-20", false);
            cantilever(3, PROFILE - 1, null, "9.000", "0", true);   // borrada: no sale
            cantilever(4, PROFILE - 2, null, "5.000", "0", false);  // de un poste sin situar: no se pide
            jdbcTemplate.update("update profile set span = 52.5 where id = ?", PROFILE - 1);

            var fichero = trackMapKmlService.export(PACKAGE, null);
            assertThat(fichero.fileName()).isEqualTo("catenaria-it-map-ep.kml");
            var documento = kml(PACKAGE, null);
            String carpetas = "/" + e("kml") + "/" + e("Document") + "/" + e("Folder");

            // La TRACK 2 delante de la 10, y ni la que no tiene postes situados, ni la borrada, ni la de otro paquete.
            assertThat(textos(documento, carpetas + "/" + e("name")))
                    .containsExactly("IT-MAP TRACK 2", "IT-MAP TRACK 10", "Accesos a via");
            String postes = carpetas + "[1]/" + e("Folder") + "/" + e("Placemark");
            assertThat(textos(documento, postes + "/" + e("name"))).containsExactly("P-A", "P-B", "P-C");
            // El salto de mas de 1.500 m corta la linea: un solo tramo, de P-A a P-B.
            assertThat(textos(documento, carpetas + "[1]/" + e("Placemark") + "//" + e("coordinates")))
                    .containsExactly("-8.629245,41.158144,0 -8.629245,41.1586,0");
            String dato = postes + "[1]/" + e("ExtendedData") + "/" + e("Data");
            assertThat(textos(documento, dato + "/@name")).containsExactly("KP", "Via", "Paquete", "Tipo de poste",
                    "Vano (m)", "Seccionamientos", "Mensulas", "Altura del hilo (m)", "Descentramiento (cm)", "Estado",
                    "Latitud", "Longitud");
            assertThat(textos(documento, dato + "/" + e("value"))).containsExactly("0+900", "IT-MAP TRACK 2",
                    "IT-MAP-EP", "IT-MAP-C860", "52.5", "IT-MAP-SM", "IT-MAP-CS / -", "5.3 / 5.25", "20 / -20",
                    "Desactivado", "41.158144", "-8.629245");
            // Los accesos situados y vivos del paquete, tambien el de una via sin perfiles.
            assertThat(textos(documento, carpetas + "[3]/" + e("Placemark") + "/" + e("name")))
                    .containsExactlyInAnyOrder("IT-MAP COCHERA", "IT-MAP PN", "IT-MAP EN VIA SIN PERFILES");
        }

        @Test
        @DisplayName("de unas vias: solo ellas; y un paquete sin ningun poste situado da un documento sin vias")
        void porViasYVacio() throws Exception {
            String carpetas = "/" + e("kml") + "/" + e("Document") + "/" + e("Folder");

            assertThat(textos(kml(null, List.of(TRACK_10)), carpetas + "/" + e("name")))
                    .containsExactly("IT-MAP TRACK 10", "Accesos a via");
            assertThat(textos(kml(null, List.of(TRACK_10)),
                    carpetas + "[1]/" + e("Folder") + "/" + e("Placemark") + "/" + e("name")))
                    .containsExactly("Q-1", "Q-2");
            assertThat(textos(kml(null, List.of(TRACK_WITHOUT_COORDINATES)), carpetas)).isEmpty();
        }

        private void cantilever(int n, long perfil, Long tipo, String hilo, String descentramiento, boolean borrada) {
            jdbcTemplate.update("""
                    insert into cantilever (id, profile_id, cantilever_type_id, cw_height, stagger, deleted,
                            create_date, create_user, version_date, version_user, version_number)
                    values (?, ?, ?, ?, ?, ?, now(), 'test', now(), 'test', 1)
                    """, CANTILEVER + n, perfil, tipo, new BigDecimal(hilo), new BigDecimal(descentramiento), borrada);
        }
    }

    @Nested
    @DisplayName("Las coordenadas de un perfil")
    class Coordenadas {

        private ProfileDTO nuevo(String codigo) {
            ProfileDTO dto = new ProfileDTO();
            dto.setProfileId(codigo);
            dto.setKp("5000.000");
            dto.setTrackId(TRACK_WITHOUT_PROFILES);
            ProfileStatusDTO definitivo = new ProfileStatusDTO();
            definitivo.setCode("DEFINITIVE");   // de las migraciones: el catalogo no se siembra aqui
            dto.setProfileStatus(definitivo);
            return dto;
        }

        private List<BigDecimal> enLaBase(Long id) {
            return jdbcTemplate.queryForObject("select latitude, longitude from profile where id = ?",
                    (rs, row) -> java.util.Arrays.asList(rs.getBigDecimal(1), rs.getBigDecimal(2)), id);
        }

        @Test
        @DisplayName("el alta las guarda, y salen en el detalle, en la lista y en la ficha")
        void alta() {
            ProfileDTO dto = nuevo("IT-MAP-P1");
            dto.setLatitude(new BigDecimal("41.158144"));
            dto.setLongitude(new BigDecimal("-8.629245"));

            ProfileDTO creado = profileService.create(dto);

            assertThat(creado.getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(creado.getLongitude()).isEqualByComparingTo("-8.629245");
            assertThat(enLaBase(creado.getId())).usingElementComparator(BigDecimal::compareTo)
                    .containsExactly(new BigDecimal("41.158144"), new BigDecimal("-8.629245"));

            ProfileDTO detalle = profileService.getById(creado.getId());
            assertThat(detalle.getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(detalle.getLongitude()).isEqualByComparingTo("-8.629245");

            ProfileDTO fila = profileService.getProfiles(PageRequest.of(0, 10, Sort.unsorted()),
                    new ProfileFilter(null, null, TRACK_WITHOUT_PROFILES, null, null, null, null, null, null, null,
                            null, null, null, null, null)).getContent().getFirst();
            assertThat(fila.getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(fila.getLongitude()).isEqualByComparingTo("-8.629245");

            ProfileDTO ficha = profileService.getSheet(creado.getId()).profile();
            assertThat(ficha.getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(ficha.getLongitude()).isEqualByComparingTo("-8.629245");

            // Y el poste aparece en el mapa de su via, que hasta ahora no tenia perfiles.
            TrackLine via = linea(trackMapService.getMap(null, List.of(TRACK_WITHOUT_PROFILES)),
                    TRACK_WITHOUT_PROFILES);
            assertThat(via.poles()).extracting(Pole::id).containsExactly(creado.getId());
        }

        @Test
        @DisplayName("un PUT las cambia y, sin ellas, las vacia; el perfil nace sin coordenadas si no las trae")
        void modificar() {
            ProfileDTO creado = profileService.create(nuevo("IT-MAP-P2"));
            assertThat(creado.getLatitude()).isNull();
            assertThat(creado.getLongitude()).isNull();

            ProfileDTO leido = profileService.getById(creado.getId());
            leido.setCantilevers(null);
            leido.setLatitude(new BigDecimal("41.114347"));
            leido.setLongitude(new BigDecimal("-8.606817"));
            ProfileDTO situado = profileService.update(leido);

            assertThat(situado.getLatitude()).isEqualByComparingTo("41.114347");
            assertThat(enLaBase(creado.getId())).usingElementComparator(BigDecimal::compareTo)
                    .containsExactly(new BigDecimal("41.114347"), new BigDecimal("-8.606817"));

            situado.setCantilevers(null);
            situado.setLatitude(new BigDecimal("41.2"));
            situado.setLongitude(new BigDecimal("-8.7"));
            ProfileDTO movido = profileService.update(situado);

            assertThat(enLaBase(creado.getId())).usingElementComparator(BigDecimal::compareTo)
                    .containsExactly(new BigDecimal("41.2"), new BigDecimal("-8.7"));

            movido.setCantilevers(null);
            movido.setLatitude(null);
            movido.setLongitude(null);
            ProfileDTO vaciado = profileService.update(movido);

            assertThat(vaciado.getLatitude()).isNull();
            assertThat(vaciado.getLongitude()).isNull();
            assertThat(enLaBase(creado.getId())).containsExactly(null, null);
        }

        @Test
        @DisplayName("una sola, o fuera de rango, es un 400 con su campo, antes de llegar a la base")
        void rechazos() {
            ProfileDTO sinLongitud = nuevo("IT-MAP-P3");
            sinLongitud.setLatitude(new BigDecimal("41.158144"));
            ProfileDTO fueraDeRango = nuevo("IT-MAP-P3");
            fueraDeRango.setLatitude(new BigDecimal("91"));
            fueraDeRango.setLongitude(new BigDecimal("-8.629245"));

            assertThatThrownBy(() -> profileService.create(sinLongitud))
                    .isInstanceOfSatisfying(ValidationException.class, rejected -> assertThat(
                            rejected.getErrors().stream().map(alert -> alert.getFields().getFirst()))
                            .containsExactly("longitude"));
            assertThatThrownBy(() -> profileService.create(fueraDeRango))
                    .isInstanceOfSatisfying(ValidationException.class, rejected -> assertThat(
                            rejected.getErrors().stream().map(alert -> alert.getFields().getFirst()))
                            .containsExactly("latitude"));
            assertThat(jdbcTemplate.queryForObject("select count(*) from profile where profile_id = 'IT-MAP-P3'",
                    Integer.class)).isZero();
        }

        @Test
        @DisplayName("la base tampoco admite una sola ni una fuera de rango: los CHECK de V36")
        void losCheckDeLaBase() {
            assertThatThrownBy(() -> perfil(50, TRACK_10, "CHK-1", "1.000", null, "41.1", null, null, false))
                    .hasMessageContaining("ck_profile_coordinates");
            assertThatThrownBy(() -> perfil(51, TRACK_10, "CHK-2", "2.000", null, "90.5", "-8.6", null, false))
                    .hasMessageContaining("ck_profile_latitude");
            assertThatThrownBy(() -> perfil(52, TRACK_10, "CHK-3", "3.000", null, "41.1", "180.5", null, false))
                    .hasMessageContaining("ck_profile_longitude");
        }

        @Test
        @DisplayName("el evento del perfil no las lleva: el contrato de datos maestros no cambia")
        void elEventoNoCambia() {
            ProfileDTO dto = nuevo("IT-MAP-P4");
            dto.setLatitude(new BigDecimal("41.158144"));
            dto.setLongitude(new BigDecimal("-8.629245"));
            ProfileDTO creado = profileService.create(dto);

            String payload = jdbcTemplate.queryForObject("""
                    select payload from outbox_message
                     where aggregate_type = 'profile' and aggregate_id = ? order by sequence_number limit 1
                    """, String.class, String.valueOf(creado.getId()));
            JsonNode values = objectMapper.readTree(payload).at("/data/values");

            assertThat(values.get("id").asLong()).isEqualTo(creado.getId());
            assertThat(values.has("latitude")).isFalse();
            assertThat(values.has("longitude")).isFalse();
        }
    }
}
