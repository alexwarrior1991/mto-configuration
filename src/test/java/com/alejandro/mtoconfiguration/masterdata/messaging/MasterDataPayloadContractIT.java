package com.alejandro.mtoconfiguration.masterdata.messaging;

import com.alejandro.mtoconfiguration.entity.commons.IEntity;
import com.alejandro.mtoconfiguration.entity.configuration.BusinessEntity;
import com.alejandro.mtoconfiguration.entity.infrastructure.*;
import com.alejandro.mtoconfiguration.enums.infrastructure.DisconnectorDriveType;
import com.alejandro.mtoconfiguration.enums.infrastructure.SectionInsulatorInstallationType;
import com.alejandro.mtoconfiguration.enums.infrastructure.TrackAccessPointKind;
import com.alejandro.mtoconfiguration.enums.infrastructure.TrackAccessPointSide;
import com.alejandro.mtoconfiguration.entity.lov.*;
import com.alejandro.mtoconfiguration.entity.lov.commons.Lov;
import com.alejandro.mtoconfiguration.masterdata.messaging.mapper.*;
import com.alejandro.mtoconfiguration.repository.jpa.commons.MessagingEntityGraphRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.*;
import com.alejandro.mtoconfiguration.support.PostgresTestDatabase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

/**
 * Fija el contrato entre el {@code @EntityGraph} de cada {@code findByIdForMessaging}
 * y el {@code MasterDataEntityPayloadMapper} que lo consume: el grafo tiene que cargar
 * TODO lo que el mapper lee.
 * <p>
 * La comprobacion es detachar la entidad ({@code em.clear()}) entre la consulta y el
 * mapeo. Con la entidad desatachada, cualquier ruta que el grafo no haya traido y el
 * mapper si lea revienta con LazyInitializationException, mientras que leer el id de
 * un proxy sigue funcionando (acceso por propiedad), que es justo la distincion que
 * decide que rutas sobran en el grafo.
 * <p>
 * En produccion la entidad nunca se detacha: MasterDataEntityChangedEventListener es
 * un {@code @EventListener} plano y corre dentro de la transaccion de negocio, con la
 * sesion abierta. Por eso una ruta que falte HOY no da error, solo un select extra que
 * nadie ve. Sin este test, anadir un campo al mapper y olvidar el grafo es una
 * regresion de rendimiento invisible; con el, es un test en rojo.
 * <p>
 * {@link MessagingEntityGraphIT} es complementario: aquel valida que las rutas del
 * grafo existen (van en texto y el compilador no las mira), este que son suficientes.
 *
 * @see com.alejandro.mtoconfiguration.repository.MessagingEntityGraphIT
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
        MasterDataPayloadContractIT.AuditingTestConfiguration.class,
        MasterDataEventPayloadExtractor.class,
        CantileverMasterDataPayloadMapper.class,
        DisconnectorMasterDataPayloadMapper.class,
        ExecutionPackageMasterDataPayloadMapper.class,
        ProfileMasterDataPayloadMapper.class,
        SectionInsulatorMasterDataPayloadMapper.class,
        StationMasterDataPayloadMapper.class,
        SteadyArmMasterDataPayloadMapper.class,
        TrackAccessPointMasterDataPayloadMapper.class,
        TrackMasterDataPayloadMapper.class
})
class MasterDataPayloadContractIT {

    @PersistenceContext
    private EntityManager em;

    @Autowired
    private MasterDataEventPayloadExtractor payloadExtractor;

    @Autowired
    private CantileverRepository cantileverRepository;
    @Autowired
    private DisconnectorRepository disconnectorRepository;
    @Autowired
    private ExecutionPackageRepository executionPackageRepository;
    @Autowired
    private ProfileRepository profileRepository;
    @Autowired
    private SectionInsulatorRepository sectionInsulatorRepository;
    @Autowired
    private StationRepository stationRepository;
    @Autowired
    private SteadyArmRepository steadyArmRepository;
    @Autowired
    private TrackAccessPointRepository trackAccessPointRepository;
    @Autowired
    private TrackRepository trackRepository;

    private Ids ids;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry);
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @BeforeEach
    void persistFixture() {
        ids = new Fixture().build();
        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("Cantilever: el grafo basta para construir el payload desatachado")
    void cantilever() {
        Map<String, Object> payload = payloadOfDetached(cantileverRepository, ids.cantilever());

        assertThat(payload).containsKeys("profile", "cantileverType", "steadyArm");
    }

    @Test
    @DisplayName("Disconnector: el grafo basta para construir el payload desatachado")
    void disconnector() {
        Map<String, Object> payload = payloadOfDetached(disconnectorRepository, ids.disconnector());

        assertThat(payload).containsKeys("station", "profile", "disconnectorFunction");
        // El paquete de su estacion, por el id de su proxy: el grafo no lo trae ni hace falta.
        assertThat(asMap(payload, "station")).containsEntry("name", "Estacion principal")
                .containsEntry("executionPackageId", ids.executionPackage());
        // V25: el estado normal y el accionamiento, el enum por su nombre.
        assertThat(payload).containsEntry("normallyOpen", true).containsEntry("driveType", "MOTOR");
        // V26: en un poste, el KP y la via son los del perfil y los suyos van a null.
        assertThat(payload).containsEntry("kp", null).containsEntry("track", null);
        // V27: la via conectada, tambien en uno en un poste: es del seccionador, no del perfil.
        assertThat(asMap(payload, "connectedTrack")).containsKeys("id").containsEntry("name", "Via 2");
    }

    @Test
    @DisplayName("Disconnector sin poste: su KP y su via salen del grafo, con el payload desatachado")
    void disconnectorWithoutAPole() {
        Map<String, Object> payload = payloadOfDetached(disconnectorRepository, ids.poleLessDisconnector());

        assertThat(payload).containsEntry("profile", null);
        assertThat((BigDecimal) payload.get("kp")).isEqualByComparingTo("98375.500");
        assertThat(asMap(payload, "track")).containsEntry("name", "Via 1");
        assertThat(payload).containsEntry("connectedTrack", null);
    }

    /**
     * Uno en plena via, en una zona neutra o en una subestacion no es de ninguna estacion:
     * {@code station} viaja a null, como {@code profile} en uno sin poste, y su via lo situa.
     */
    @Test
    @DisplayName("Disconnector sin estacion: station a null, y su via sale del grafo")
    void disconnectorWithoutAStation() {
        Map<String, Object> payload = payloadOfDetached(disconnectorRepository, ids.stationLessDisconnector());

        assertThat(payload).containsEntry("station", null).containsEntry("profile", null);
        assertThat(asMap(payload, "track")).containsEntry("name", "Via 1");
        assertThat(asMap(payload, "disconnectorFunction")).containsKeys("code");
    }

    @Test
    @DisplayName("ExecutionPackage: el grafo basta para construir el payload desatachado")
    void executionPackage() {
        Map<String, Object> payload = payloadOfDetached(executionPackageRepository, ids.executionPackage());

        assertThat(asList(payload, "tracks")).hasSize(2);
        assertThat(asList(payload, "stations")).hasSize(2);
    }

    @Test
    @DisplayName("Profile: el grafo basta para construir el payload desatachado")
    void profile() {
        Map<String, Object> payload = payloadOfDetached(profileRepository, ids.profile());

        assertThat(asList(payload, "cantilevers"))
                .as("cada mensula una vez, aunque el poste lleve dos seccionadores").hasSize(2);
        assertThat(payload).containsKeys("track", "foundation", "poleType", "disconnector", "disconnectors");
        assertThat(asMap(payload, "disconnector"))
                .containsEntry("normallyOpen", true).containsEntry("driveType", "MOTOR");
        // V29: los dos del poste, por nombre; «disconnector» es el primero.
        assertThat(asList(payload, "disconnectors"))
                .extracting(each -> each.get("name"), each -> each.get("disconnectorFunctionId") != null)
                .containsExactly(tuple("Seccionador 1", true), tuple("Seccionador 4", true));
        // sectioningFeeding entra en el grafo como una LOV mas del perfil: si se cayera de
        // findByIdForMessaging, leer su codigo aqui reventaria con la entidad ya desatachada.
        assertThat(payload).containsKeys("span", "heightCantileverSupport", "poleGaugeLocation",
                "railPoleDistance", "sectioningFeedings", "supportType", "assemblyConfiguration");
        assertThat(asList(payload, "sectioningFeedings")).hasSize(1);
    }

    @Test
    @DisplayName("SectionInsulator: el grafo basta para construir el payload desatachado")
    void sectionInsulator() {
        Map<String, Object> payload = payloadOfDetached(sectionInsulatorRepository, ids.sectionInsulator());

        assertThat(payload).containsKeys("station", "track", "connectedTrack", "kp", "installationType");
        assertThat(payload.get("installationType")).isEqualTo("TRACK_CONNECTION");
        assertThat(asList(payload, "switches"))
                .hasSize(2)
                .extracting(each -> each.get("code"), each -> each.get("turnoutRate"))
                .containsExactly(tuple("W31", "1:9"), tuple("W41", "1:12"));
    }

    @Test
    @DisplayName("Station: el grafo basta para construir el payload desatachado")
    void station() {
        Map<String, Object> payload = payloadOfDetached(stationRepository, ids.station());

        assertThat(asList(payload, "tracks")).hasSize(2);
        assertThat(asList(payload, "disconnectors")).hasSize(2);
        assertThat(asList(payload, "sectionInsulators")).hasSize(2);
        // La copia reducida del seccionador lleva sus escalares de V25 y V26; el segundo no esta en
        // un poste, no tiene ni estado normal ni accionamiento y lleva su propio KP.
        assertThat(asList(payload, "disconnectors"))
                .extracting(each -> each.get("name"), each -> each.get("normallyOpen"),
                        each -> each.get("driveType"), each -> each.get("profileId") != null,
                        each -> each.get("kp") == null ? null : ((BigDecimal) each.get("kp")).toPlainString())
                .containsExactlyInAnyOrder(
                        tuple("Seccionador 1", true, "MOTOR", true, null),
                        tuple("Seccionador 2", null, null, false, "98375.500"));
    }

    @Test
    @DisplayName("SteadyArm: el grafo basta para construir el payload desatachado")
    void steadyArm() {
        Map<String, Object> payload = payloadOfDetached(steadyArmRepository, ids.steadyArm());

        assertThat(payload).containsKeys("steadyArmType", "cantileverId");
        assertThat(payload.get("cantileverId")).isEqualTo(ids.cantilever());
    }

    /**
     * La via del acceso lleva el id de su paquete, que se lee del proxy sin inicializarlo: por eso el
     * paquete no esta en el grafo y el mapeo desatachado no revienta.
     */
    @Test
    @DisplayName("TrackAccessPoint: el grafo basta para construir el payload desatachado")
    void trackAccessPoint() {
        Map<String, Object> payload = payloadOfDetached(trackAccessPointRepository, ids.trackAccessPoint());

        assertThat(payload).containsEntry("name", "Acceso 1").containsEntry("kind", "PREPARED_ACCESS")
                .containsEntry("side", "LEFT").containsEntry("roadRailAccess", true);
        assertThat((BigDecimal) payload.get("kp")).isEqualByComparingTo("110176.000");
        assertThat((BigDecimal) payload.get("maxGrossWeightT")).isEqualByComparingTo("40");
        assertThat((BigDecimal) payload.get("latitude")).isEqualByComparingTo("31.669342");
        assertThat(asMap(payload, "station")).containsEntry("name", "Estacion principal");
        assertThat(asMap(payload, "track")).containsEntry("name", "Via 1")
                .containsEntry("executionPackageId", ids.executionPackage());
    }

    @Test
    @DisplayName("TrackAccessPoint sin estacion: station a null, y la via con su paquete")
    void trackAccessPointWithoutAStation() {
        Map<String, Object> payload = payloadOfDetached(trackAccessPointRepository, ids.stationLessTrackAccessPoint());

        assertThat(payload).containsEntry("station", null).containsEntry("kp", null)
                .containsEntry("latitude", null).containsEntry("longitude", null);
        assertThat(asMap(payload, "track")).containsEntry("executionPackageId", ids.executionPackage());
    }

    @Test
    @DisplayName("Track: el grafo basta para construir el payload desatachado")
    void track() {
        Map<String, Object> payload = payloadOfDetached(trackRepository, ids.track());

        assertThat(asList(payload, "profiles")).as("cada perfil una vez, aunque la via este en dos estaciones")
                .hasSize(2);
        assertThat(payload).containsKeys("executionPackage", "stations");
        // Una coleccion, no un @ManyToOne: si 'stations' se cayera del grafo esto no daria un
        // null discreto, reventaria con LazyInitializationException al publicar el evento.
        assertThat(asList(payload, "stations")).hasSize(2);
    }

    /**
     * Numero de sentencias SQL de cada consulta de mensajeria. Es el contador que
     * detecta lo que el mapeo desatachado NO puede ver: un {@code @OneToOne} del lado
     * inverso nunca es perezoso sin bytecode enhancement, asi que si falta en el grafo
     * Hibernate no lanza LazyInitializationException, lo carga con un select
     * secundario por fila. Un N+1 silencioso.
     * <p>
     * Que leer cada numero:
     * <ul>
     *   <li><b>1</b> es el objetivo: todo el grafo en una sentencia.</li>
     *   <li><b>station 3</b> y <b>executionPackage 2</b> son deliberados: leen tres y
     *       dos colecciones, y unirlas en un solo grafo multiplicaria las filas entre
     *       si. Si alguien las reagrupa, estos numeros bajan a 1 y el test falla.</li>
     *   <li><b>cantilever</b> y <b>track</b> valen 1 sin traer los seccionadores del
     *       perfil. Hasta V29 {@code Profile.disconnector} era el lado inverso de un
     *       {@code @OneToOne}, que Hibernate cargaba con un select por cada Profile
     *       materializado, y habia que traerlo en el grafo; ahora es una coleccion
     *       perezosa que sus mappers no leen. Si alguien vuelve a hacerlo a-uno, estos
     *       numeros suben.</li>
     * </ul>
     */
    @Test
    @DisplayName("cada consulta de mensajeria se resuelve en un numero fijo de sentencias")
    void elNumeroDeSentenciasDeCadaConsultaEstaFijado() {
        assertSoftly(softly -> {
            softly.assertThat(countStatements(() -> cantileverRepository.findByIdForMessaging(ids.cantilever())))
                    .as("cantilever").isEqualTo(1);
            softly.assertThat(countStatements(() -> disconnectorRepository.findByIdForMessaging(ids.poleLessDisconnector())))
                    .as("disconnector sin poste, con su via").isEqualTo(1);
            softly.assertThat(countStatements(() -> disconnectorRepository.findByIdForMessaging(ids.disconnector())))
                    .as("disconnector").isEqualTo(1);
            softly.assertThat(countStatements(
                            () -> disconnectorRepository.findByIdForMessaging(ids.stationLessDisconnector())))
                    .as("disconnector sin estacion").isEqualTo(1);
            softly.assertThat(countStatements(() -> executionPackageRepository.findByIdForMessaging(ids.executionPackage())))
                    .as("executionPackage: una consulta por coleccion, sin cartesiano").isEqualTo(2);
            softly.assertThat(countStatements(() -> profileRepository.findByIdForMessaging(ids.profile())))
                    .as("profile").isEqualTo(1);
            softly.assertThat(countStatements(() -> sectionInsulatorRepository.findByIdForMessaging(ids.sectionInsulator())))
                    .as("sectionInsulator").isEqualTo(1);
            softly.assertThat(countStatements(() -> stationRepository.findByIdForMessaging(ids.station())))
                    .as("station: una consulta por coleccion, sin cartesiano").isEqualTo(3);
            softly.assertThat(countStatements(() -> steadyArmRepository.findByIdForMessaging(ids.steadyArm())))
                    .as("steadyArm").isEqualTo(1);
            softly.assertThat(countStatements(() -> trackRepository.findByIdForMessaging(ids.track())))
                    .as("track: los seccionadores de sus perfiles no se cargan").isEqualTo(1);
            softly.assertThat(countStatements(() -> trackAccessPointRepository.findByIdForMessaging(ids.trackAccessPoint())))
                    .as("trackAccessPoint").isEqualTo(1);
        });
    }

    /**
     * Carga la entidad por su consulta de mensajeria, la DESATACHA y solo entonces la
     * mapea: si al grafo le falta una ruta que el mapper lee, aqui salta
     * LazyInitializationException.
     */
    private <E extends IEntity> Map<String, Object> payloadOfDetached(
            MessagingEntityGraphRepository<E> repository, Long id) {

        E entity = repository.findByIdForMessaging(id).orElseThrow();
        em.clear();

        // Sin assertThat: una LazyInitializationException aqui YA es el fallo, y su
        // mensaje dice exactamente que relacion falta en el grafo.
        return payloadExtractor.extract(entity);
    }

    private long countStatements(Runnable action) {
        em.clear();

        Statistics statistics = em.getEntityManagerFactory()
                .unwrap(SessionFactory.class)
                .getStatistics();
        long before = statistics.getPrepareStatementCount();

        action.run();

        return statistics.getPrepareStatementCount() - before;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> asList(Map<String, Object> payload, String key) {
        return (List<Map<String, Object>>) payload.get(key);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Map<String, Object> payload, String key) {
        return (Map<String, Object>) payload.get(key);
    }

    private record Ids(Long cantilever, Long disconnector, Long poleLessDisconnector,
                       Long stationLessDisconnector, Long executionPackage, Long profile, Long sectionInsulator,
                       Long station, Long steadyArm, Long track, Long trackAccessPoint,
                       Long stationLessTrackAccessPoint) {
    }

    /**
     * Un unico arbol conectado que cubre a la vez a los nueve mappers. Las colecciones
     * llevan dos elementos a proposito: con uno solo, un producto cartesiano pasaria
     * desapercibido.
     */
    private final class Fixture {

        Ids build() {
            BusinessEntity company = company();

            ExecutionPackage executionPackage = new ExecutionPackage();
            executionPackage.setName("Paquete de pruebas");
            executionPackage.setInitialPackage(Boolean.TRUE);
            executionPackage.setLength(1_000L);
            executionPackage.setStartDate(LocalDate.of(2026, 1, 1));
            executionPackage.setEndDate(LocalDate.of(2026, 12, 31));
            executionPackage.setEnabled(true);
            executionPackage.setCompany(company);

            Station station = station("Estacion principal", executionPackage);
            Station secondary = station("Estacion secundaria", executionPackage);

            Track track = track("Via 1", executionPackage, station);
            // En dos estaciones: el grafo de la via une sus perfiles con sus estaciones, y un perfil
            // repetido en el evento se veria aqui.
            secondary.addTrack(track);
            Track otherTrack = track("Via 2", executionPackage, station);

            Profile profile = profile("P-001", "1.5", track);
            profile("P-002", "2.5", track);

            Cantilever cantilever = cantilever(profile, "5.500");
            cantilever(profile, "6.500");

            Disconnector disconnector = disconnector("Seccionador 1", station);
            disconnector.setNormallyOpen(true);
            disconnector.setDriveType(DisconnectorDriveType.MOTOR);
            // V27: pone su via, la de su poste, en paralelo con la otra.
            disconnector.setConnectedTrack(otherTrack);
            profile.addDisconnector(disconnector);
            // V29: el mismo poste lleva otro, sin estacion; por nombre va detras del primero.
            Disconnector sameProfile = new Disconnector();
            sameProfile.setName("Seccionador 4");
            sameProfile.setOnLoad(Boolean.FALSE);
            sameProfile.setDisconnectorFunction(lov(new DisconnectorFunction(), "FUN4"));
            profile.addDisconnector(sameProfile);
            // Sin poste: desde V25 el poste es opcional, y desde V26 lleva su propio KP y su via.
            Disconnector poleLess = disconnector("Seccionador 2", station);
            poleLess.setKp(new BigDecimal("98375.500"));
            poleLess.setTrack(track);

            SectionInsulator sectionInsulator = sectionInsulator("Aislador 1", station, track);
            sectionInsulator("Aislador 2", station, track);

            em.persist(executionPackage);

            // Sin estacion ni poste: no cuelga de nada que lo persista en cascada, y su via lo situa.
            Disconnector stationLess = new Disconnector();
            stationLess.setName("Seccionador 3");
            stationLess.setOnLoad(Boolean.FALSE);
            stationLess.setDisconnectorFunction(lov(new DisconnectorFunction(), "FUN3"));
            stationLess.setKp(new BigDecimal("98500.000"));
            stationLess.setTrack(track);
            em.persist(stationLess);
            em.persist(sameProfile);

            // Los accesos no cuelgan de nada que los persista en cascada: la via y la estacion no los
            // llevan en una coleccion.
            TrackAccessPoint accessPoint = trackAccessPoint("Acceso 1", track, station);
            accessPoint.setKp(new BigDecimal("110176.000"));
            accessPoint.setMaxAxleLoadT(new BigDecimal("12.500"));
            accessPoint.setMaxGrossWeightT(new BigDecimal("40.000"));
            accessPoint.setLatitude(new BigDecimal("31.669342"));
            accessPoint.setLongitude(new BigDecimal("34.574119"));
            em.persist(accessPoint);
            TrackAccessPoint stationLessAccessPoint = trackAccessPoint("Acceso 2", track, null);
            em.persist(stationLessAccessPoint);
            em.flush();

            return new Ids(
                    cantilever.getId(),
                    disconnector.getId(),
                    poleLess.getId(),
                    stationLess.getId(),
                    executionPackage.getId(),
                    profile.getId(),
                    sectionInsulator.getId(),
                    station.getId(),
                    cantilever.getSteadyArm().getId(),
                    track.getId(),
                    accessPoint.getId(),
                    stationLessAccessPoint.getId()
            );
        }

        private BusinessEntity company() {
            BusinessEntity company = new BusinessEntity();
            company.setName("Constructora de pruebas");
            company.setCode("EMP1");
            company.setIdentificationNumber("B00000000");
            company.setComercialEntityType(lov(new ComercialEntityType(), "CET1"));
            em.persist(company);
            return company;
        }

        private Station station(String name, ExecutionPackage executionPackage) {
            Station station = new Station();
            station.setName(name);
            executionPackage.addStation(station);
            return station;
        }

        private Track track(String name, ExecutionPackage executionPackage, Station station) {
            Track track = new Track();
            track.setName(name);
            track.setEnabled(Boolean.TRUE);
            executionPackage.addTrack(track);
            station.addTrack(track);
            return track;
        }

        private Profile profile(String profileId, String kp, Track track) {
            Profile profile = new Profile();
            profile.setProfileId(profileId);
            profile.setKp(new BigDecimal(kp));
            profile.setAnchorages(new java.util.LinkedHashSet<>(java.util.List.of(
                    lov(new Anchorage(), "ANC" + profileId.charAt(4)))));
            profile.setAnchorageFoundation(lov(new AnchorageFoundation(), "ANF" + profileId.charAt(4)));
            profile.setFoundation(lov(new Foundation(), "FUN" + profileId.charAt(4)));
            profile.setPoleType(lov(new PoleType(), "POL" + profileId.charAt(4)));
            profile.setPortal(lov(new Portal(), "POR" + profileId.charAt(4)));
            profile.setProfileStatus(lov(new ProfileStatus(), "EST" + profileId.charAt(4)));
            profile.setReturnSupport(lov(new ReturnSupport(), "RET" + profileId.charAt(4)));
            profile.setSectionings(new java.util.LinkedHashSet<>(java.util.List.of(
                    lov(new Sectioning(), "SEC" + profileId.charAt(4)))));
            profile.setSectioningFeedings(new java.util.LinkedHashSet<>(java.util.List.of(
                    lov(new DisconnectorFunction(), "ALI" + profileId.charAt(4)))));
            track.addProfile(profile);
            return profile;
        }

        private Cantilever cantilever(Profile profile, String cwHeight) {
            Cantilever cantilever = new Cantilever();
            cantilever.setCwHeight(new BigDecimal(cwHeight));
            cantilever.setCantileverType(lov(new CantileverType(), "MEN" + cwHeight.charAt(0)));
            profile.addCantilever(cantilever);

            SteadyArm steadyArm = new SteadyArm();
            steadyArm.setLength(1_200L);
            steadyArm.setSteadyArmType(lov(new SteadyArmType(), "ATI" + cwHeight.charAt(0)));
            cantilever.addSteadyArm(steadyArm);

            return cantilever;
        }

        private Disconnector disconnector(String name, Station station) {
            Disconnector disconnector = new Disconnector();
            disconnector.setName(name);
            disconnector.setOnLoad(Boolean.TRUE);
            disconnector.setDisconnectorFunction(
                    lov(new DisconnectorFunction(), "FUN" + name.charAt(name.length() - 1)));
            station.addDisconnector(disconnector);
            return disconnector;
        }

        /**
         * Dos agujas por aislador, a proposito: con una sola, un producto cartesiano en el grafo de
         * mensajeria pasaria desapercibido, que es justo lo que este IT existe para ver.
         */
        private SectionInsulator sectionInsulator(String name, Station station, Track track) {
            SectionInsulator sectionInsulator = new SectionInsulator();
            sectionInsulator.setName(name);
            sectionInsulator.setEnabled(Boolean.TRUE);
            sectionInsulator.setKp(new BigDecimal("110176.000"));
            sectionInsulator.setInstallationType(SectionInsulatorInstallationType.TRACK_CONNECTION);
            sectionInsulator.setTrack(track);
            sectionInsulator.setConnectedTrack(track);
            station.addSectionInsulator(sectionInsulator);
            sectionInsulator.addSwitch(sectionInsulatorSwitch("W31", 9, track));
            sectionInsulator.addSwitch(sectionInsulatorSwitch("W41", 12, track));
            return sectionInsulator;
        }

        private SectionInsulatorSwitch sectionInsulatorSwitch(String code, int denominator, Track track) {
            SectionInsulatorSwitch sectionInsulatorSwitch = new SectionInsulatorSwitch();
            sectionInsulatorSwitch.setCode(code);
            sectionInsulatorSwitch.setKp(new BigDecimal("110176.000"));
            sectionInsulatorSwitch.setTurnoutDenominator(denominator);
            sectionInsulatorSwitch.setTrack(track);
            sectionInsulatorSwitch.setEnabled(Boolean.TRUE);
            return sectionInsulatorSwitch;
        }

        private TrackAccessPoint trackAccessPoint(String name, Track track, Station station) {
            TrackAccessPoint accessPoint = new TrackAccessPoint();
            accessPoint.setName(name);
            accessPoint.setTrack(track);
            accessPoint.setStation(station);
            accessPoint.setKind(TrackAccessPointKind.PREPARED_ACCESS);
            accessPoint.setSide(TrackAccessPointSide.LEFT);
            accessPoint.setRoadRailAccess(Boolean.TRUE);
            accessPoint.setEnabled(Boolean.TRUE);
            return accessPoint;
        }

        private <L extends Lov> L lov(L lov, String code) {
            lov.setCode(code);
            lov.setDescription("Descripcion de " + code);
            lov.setEnabled(true);
            em.persist(lov);
            return lov;
        }
    }

    @TestConfiguration
    @EnableJpaAuditing(auditorAwareRef = "springSecurityAuditorAware")
    static class AuditingTestConfiguration {

        /**
         * BaseEntity exige createUser y versionUser no nulos, y @DataJpaTest no carga
         * la configuracion de seguridad que los rellena en produccion.
         */
        @Bean
        AuditorAware<String> springSecurityAuditorAware() {
            return () -> Optional.of("test");
        }
    }
}
