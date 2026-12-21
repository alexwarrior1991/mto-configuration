package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.configuration.cache.CacheNames;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheConfig;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheEvictService;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheKeyGenerator;
import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.entity.infrastructure.Cantilever;
import com.alejandro.mtoconfiguration.entity.infrastructure.Disconnector;
import com.alejandro.mtoconfiguration.entity.infrastructure.ExecutionPackage;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.SectionInsulator;
import com.alejandro.mtoconfiguration.entity.infrastructure.SectionInsulatorSwitch;
import com.alejandro.mtoconfiguration.entity.infrastructure.Station;
import com.alejandro.mtoconfiguration.entity.infrastructure.SteadyArm;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.entity.infrastructure.TrackAccessPoint;
import com.alejandro.mtoconfiguration.entity.lov.CantileverType;
import com.alejandro.mtoconfiguration.entity.lov.DisconnectorFunction;
import com.alejandro.mtoconfiguration.entity.lov.PoleType;
import com.alejandro.mtoconfiguration.entity.lov.ProfileStatus;
import com.alejandro.mtoconfiguration.entity.lov.SteadyArmType;
import com.alejandro.mtoconfiguration.entity.lov.commons.Lov;
import com.alejandro.mtoconfiguration.enums.infrastructure.SectionInsulatorInstallationType;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO.CantileverArm;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO.DisconnectorMark;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO.InsulatorMark;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO.ProfileNode;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO.StationZone;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.DisconnectorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository.ProfileSectioningCode;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackAccessPointRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Lo que el esquema de una via saca de las siete consultas, y como se cachea.
 *
 * <p>El orden de los perfiles es el que da el repositorio (el fisico, {@code orderInTrack}): el
 * servicio no reordena. Las ménsulas y los seccionamientos llegan en consultas aparte y se agrupan
 * aqui por id de perfil; un perfil sin ellos lleva listas vacias, no {@code null}, y todas las listas
 * son {@code ArrayList} porque van a Redis ({@code RedisCacheValueSerializationTest}).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TrackSchematicServiceTest {

    @Mock
    private TrackRepository trackRepository;
    @Mock
    private ProfileRepository profileRepository;
    @Mock
    private CantileverRepository cantileverRepository;
    @Mock
    private SectionInsulatorRepository sectionInsulatorRepository;
    @Mock
    private DisconnectorRepository disconnectorRepository;
    @Mock
    private TrackAccessPointRepository trackAccessPointRepository;

    private TrackSchematicService service;

    private Track via1;
    private Track via2;
    private Station atocha;
    private Profile p1;
    private Profile p2;

    /** La proyeccion de seccionamientos, como la devuelve Spring Data. */
    private record Seccionamiento(Long profileId, String code) implements ProfileSectioningCode {
        @Override
        public Long getProfileId() {
            return profileId;
        }

        @Override
        public String getCode() {
            return code;
        }
    }

    private static <T extends Lov> T lov(T lov, String code) {
        lov.setCode(code);
        lov.setDescription("Descripcion de " + code);
        return lov;
    }

    private static Disconnector seccionadorDe(Station station, Long id) {
        Disconnector disconnector = new Disconnector();
        disconnector.setId(id);
        disconnector.setName("SEC-" + id);
        disconnector.setStation(station);
        return disconnector;
    }

    private static SectionInsulator aisladorDe(Station station, Long id, String kp, Track track, Track connectedTrack) {
        SectionInsulator insulator = new SectionInsulator();
        insulator.setId(id);
        insulator.setName("AIS-" + id);
        insulator.setKp(new BigDecimal(kp));
        insulator.setInstallationType(connectedTrack == null
                ? SectionInsulatorInstallationType.IN_TRACK : SectionInsulatorInstallationType.TRACK_CONNECTION);
        insulator.setEnabled(true);
        insulator.setStation(station);
        insulator.setTrack(track);
        insulator.setConnectedTrack(connectedTrack);
        return insulator;
    }

    private static SectionInsulatorSwitch aguja(Long id, String kp, Track track) {
        SectionInsulatorSwitch aguja = new SectionInsulatorSwitch();
        aguja.setId(id);
        aguja.setCode("W" + id);
        aguja.setKp(new BigDecimal(kp));
        aguja.setTrack(track);
        return aguja;
    }

    private static Station station(Long id, String name) {
        Station station = new Station();
        station.setId(id);
        station.setName(name);
        return station;
    }

    private static Track track(Long id, String name) {
        Track track = new Track();
        track.setId(id);
        track.setName(name);
        track.setEnabled(true);
        return track;
    }

    private static Profile profile(Long id, String code, String kp, Integer orderInTrack, Track track) {
        Profile profile = new Profile();
        profile.setId(id);
        profile.setProfileId(code);
        profile.setKp(new BigDecimal(kp));
        profile.setOrderInTrack(orderInTrack);
        profile.setTrack(track);
        return profile;
    }

    private static Cantilever cantilever(Long id, Profile profile, CantileverType type, String stagger) {
        Cantilever cantilever = new Cantilever();
        cantilever.setId(id);
        cantilever.setProfile(profile);
        cantilever.setCantileverType(type);
        cantilever.setStagger(new BigDecimal(stagger));
        cantilever.setCwHeight(new BigDecimal("5.300"));
        cantilever.setCatenaryHeight(new BigDecimal("1.400"));
        return cantilever;
    }

    @BeforeEach
    void setUp() {
        service = new TrackSchematicService(trackRepository, profileRepository, cantileverRepository,
                sectionInsulatorRepository, disconnectorRepository, trackAccessPointRepository);

        ExecutionPackage paquete = new ExecutionPackage();
        paquete.setId(100L);
        paquete.setName("EP4");
        atocha = station(13L, "ATOCHA");
        via1 = track(3L, "VIA 1");
        via1.setExecutionPackage(paquete);
        via1.setStations(new LinkedHashSet<>(List.of(station(12L, "CHAMARTIN"), atocha)));
        via2 = track(4L, "VIA 2");

        p1 = profile(1L, "P-001", "10.000", 1, via1);
        p1.setPoleType(lov(new PoleType(), "HEB"));
        p1.setProfileStatus(lov(new ProfileStatus(), "OK"));
        p1.setSpan(new BigDecimal("55.000"));
        p1.setRailPoleDistance(new BigDecimal("-2500"));

        p2 = profile(2L, "P-002", "20.000", 2, via1);
        Disconnector seccionador = new Disconnector();
        seccionador.setId(40L);
        seccionador.setName("SEC-40");
        seccionador.setOnLoad(true);
        seccionador.setDisconnectorFunction(lov(new DisconnectorFunction(), "FEED"));
        seccionador.setStation(atocha);
        p2.addDisconnector(seccionador);

        Cantilever c21 = cantilever(21L, p1, lov(new CantileverType(), "PT1"), "-200");
        SteadyArm brazo = new SteadyArm();
        brazo.setId(31L);
        brazo.setLength(1200L);
        brazo.setSteadyArmType(lov(new SteadyArmType(), "SA1"));
        c21.addSteadyArm(brazo);
        Cantilever c22 = cantilever(22L, p1, null, "200");

        SectionInsulator aislador = new SectionInsulator();
        aislador.setId(50L);
        aislador.setName("AIS-50");
        aislador.setKp(new BigDecimal("15.000"));
        aislador.setInstallationType(SectionInsulatorInstallationType.TRACK_CONNECTION);
        aislador.setEnabled(true);
        aislador.setStation(atocha);
        aislador.setTrack(via1);
        aislador.setConnectedTrack(via2);
        SectionInsulatorSwitch aguja = new SectionInsulatorSwitch();
        aguja.setId(60L);
        aguja.setCode("W31");
        aguja.setKp(new BigDecimal("15.500"));
        aguja.setTurnoutDenominator(9);
        aguja.setTrack(via1);
        aislador.addSwitch(aguja);

        when(trackRepository.findForSchematic(3L)).thenReturn(Optional.of(via1));
        when(profileRepository.findForSchematic(3L)).thenReturn(List.of(p1, p2));
        when(cantileverRepository.findForSchematic(3L)).thenReturn(List.of(c21, c22));
        when(profileRepository.findSectioningCodesForSchematic(3L)).thenReturn(List.of(new Seccionamiento(1L, "S1")));
        when(sectionInsulatorRepository.findForSchematic(3L)).thenReturn(List.of(aislador));
        when(disconnectorRepository.findWithoutPoleForSchematic(3L)).thenReturn(List.of());
        when(trackAccessPointRepository.findWithStationForSchematic(3L)).thenReturn(List.of());
    }

    @Nested
    @DisplayName("Lo que lleva el esquema")
    class Contenido {

        @Test
        @DisplayName("la cabecera: la via, su paquete y sus estaciones ordenadas por nombre")
        void cabecera() {
            TrackSchematicDTO esquema = service.getSchematic(3L);

            assertThat(esquema.trackId()).isEqualTo(3L);
            assertThat(esquema.trackName()).isEqualTo("VIA 1");
            assertThat(esquema.enabled()).isTrue();
            assertThat(esquema.executionPackageName()).isEqualTo("EP4");
            assertThat(esquema.stations()).containsExactly("ATOCHA", "CHAMARTIN");
        }

        @Test
        @DisplayName("los perfiles salen en el orden del repositorio, con sus medidas como texto plano")
        void perfilesEnSuOrden() {
            List<ProfileNode> perfiles = service.getSchematic(3L).profiles();

            assertThat(perfiles).extracting(ProfileNode::code).containsExactly("P-001", "P-002");
            ProfileNode primero = perfiles.getFirst();
            assertThat(primero.id()).isEqualTo(1L);
            assertThat(primero.kp()).isEqualTo("10.000");
            assertThat(primero.orderInTrack()).isEqualTo(1);
            assertThat(primero.span()).isEqualTo("55.000");
            assertThat(primero.railPoleDistance()).isEqualTo("-2500");
            assertThat(primero.poleType()).isEqualTo("HEB");
            assertThat(primero.profileStatus()).isEqualTo("OK");
            assertThat(primero.supportType()).as("lo que no hay va a null, no a texto vacio").isNull();
            assertThat(primero.sectionings()).containsExactly("S1");
        }

        @Test
        @DisplayName("las ménsulas se agrupan por perfil, con su tipo y su brazo")
        void mensulasPorPerfil() {
            List<ProfileNode> perfiles = service.getSchematic(3L).profiles();

            assertThat(perfiles.getFirst().cantilevers())
                    .extracting(CantileverArm::id, CantileverArm::type, CantileverArm::stagger,
                            CantileverArm::steadyArmType, CantileverArm::steadyArmLength)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(21L, "PT1", "-200", "SA1", 1200L),
                            org.assertj.core.groups.Tuple.tuple(22L, null, "200", null, null));
            assertThat(perfiles.getFirst().cantilevers().getFirst().cwHeight()).isEqualTo("5.300");
            assertThat(perfiles.get(1).cantilevers()).as("sin ménsulas: lista vacia, no null").isEmpty();
            assertThat(perfiles.get(1).sectionings()).isEmpty();
        }

        @Test
        @DisplayName("el seccionador cuelga de su perfil con su funcion y su estacion")
        void seccionadorSobreSuPerfil() {
            List<ProfileNode> perfiles = service.getSchematic(3L).profiles();

            assertThat(perfiles.getFirst().disconnector()).isNull();
            assertThat(perfiles.getFirst().disconnectors()).as("sin seccionador: lista vacia, no null").isEmpty();
            assertThat(perfiles.get(1).disconnectors()).extracting(DisconnectorMark::id).containsExactly(40L);
            assertThat(perfiles.get(1).disconnector().id()).isEqualTo(40L);
            assertThat(perfiles.get(1).disconnector().name()).isEqualTo("SEC-40");
            assertThat(perfiles.get(1).disconnector().onLoad()).isTrue();
            assertThat(perfiles.get(1).disconnector().function()).isEqualTo("FEED");
            assertThat(perfiles.get(1).disconnector().station()).isEqualTo("ATOCHA");
            assertThat(perfiles.get(1).disconnector().track())
                    .as("sin via propia maniobra la del esquema, y no se repite").isNull();
            assertThat(perfiles.get(1).disconnector().connectedTrack()).isNull();
        }

        /** V29: un poste puede llevar varios; salen todos, por nombre, y el primero en disconnector. */
        @Test
        @DisplayName("dos seccionadores en el mismo poste salen los dos, por nombre")
        void dosSeccionadoresEnElMismoPoste() {
            Disconnector otro = new Disconnector();
            otro.setId(39L);
            otro.setName("SEC-39");
            otro.setOnLoad(false);
            p2.addDisconnector(otro);

            ProfileNode poste = service.getSchematic(3L).profiles().get(1);

            assertThat(poste.disconnectors()).extracting(DisconnectorMark::name).containsExactly("SEC-39", "SEC-40");
            assertThat(poste.disconnectors()).isInstanceOf(ArrayList.class);
            assertThat(poste.disconnector().name()).isEqualTo("SEC-39");
        }

        /**
         * En un haz de vias, un seccionador cuelga del poste de una via y maniobra otra: se dibuja en
         * su poste, en el esquema de la via del poste, y la marca dice cuales maniobra.
         */
        @Test
        @DisplayName("el que cuelga del poste de esta via y maniobra otras lleva sus dos vias por nombre")
        void seccionadorQueManiobraOtraVia() {
            Disconnector seccionador = p2.disconnectorsByName().getFirst();
            seccionador.setTrack(track(5L, "VIA 5"));
            seccionador.setConnectedTrack(via2);

            DisconnectorMark marca = service.getSchematic(3L).profiles().get(1).disconnector();

            assertThat(marca.track()).isEqualTo("VIA 5");
            assertThat(marca.connectedTrack()).isEqualTo("VIA 2");
        }

        @Test
        @DisplayName("los aisladores llevan su KP, sus dos vias por nombre, su estacion y sus agujas")
        void aisladores() {
            List<InsulatorMark> aisladores = service.getSchematic(3L).sectionInsulators();

            assertThat(aisladores).hasSize(1);
            InsulatorMark marca = aisladores.getFirst();
            assertThat(marca.id()).isEqualTo(50L);
            assertThat(marca.name()).isEqualTo("AIS-50");
            assertThat(marca.kp()).isEqualTo("15.000");
            assertThat(marca.installationType()).isEqualTo("TRACK_CONNECTION");
            assertThat(marca.enabled()).isTrue();
            assertThat(marca.station()).isEqualTo("ATOCHA");
            assertThat(marca.track()).isEqualTo("VIA 1");
            assertThat(marca.connectedTrack()).isEqualTo("VIA 2");
            assertThat(marca.switches()).singleElement().satisfies(aguja -> {
                assertThat(aguja.id()).isEqualTo(60L);
                assertThat(aguja.code()).isEqualTo("W31");
                assertThat(aguja.kp()).isEqualTo("15.500");
                assertThat(aguja.turnoutDenominator()).isEqualTo(9);
                assertThat(aguja.track()).isEqualTo("VIA 1");
            });
        }

        @Test
        @DisplayName("todas las listas son ArrayList: van a Redis y las inmutables no se releen")
        void listasMutables() {
            TrackSchematicDTO esquema = service.getSchematic(3L);

            assertThat(esquema.stations()).isInstanceOf(ArrayList.class);
            assertThat(esquema.profiles()).isInstanceOf(ArrayList.class);
            assertThat(esquema.sectionInsulators()).isInstanceOf(ArrayList.class);
            assertThat(esquema.profiles().getFirst().cantilevers()).isInstanceOf(ArrayList.class);
            assertThat(esquema.profiles().getFirst().sectionings()).isInstanceOf(ArrayList.class);
            assertThat(esquema.profiles().get(1).cantilevers()).isInstanceOf(ArrayList.class);
            assertThat(esquema.profiles().get(1).sectionings()).isInstanceOf(ArrayList.class);
            assertThat(esquema.sectionInsulators().getFirst().switches()).isInstanceOf(ArrayList.class);
        }

        @Test
        @DisplayName("una via sin perfiles ni aisladores es un esquema vacio, no un error")
        void viaVacia() {
            when(profileRepository.findForSchematic(3L)).thenReturn(List.of());
            when(cantileverRepository.findForSchematic(3L)).thenReturn(List.of());
            when(profileRepository.findSectioningCodesForSchematic(3L)).thenReturn(List.of());
            when(sectionInsulatorRepository.findForSchematic(3L)).thenReturn(List.of());

            TrackSchematicDTO esquema = service.getSchematic(3L);

            assertThat(esquema.profiles()).isEmpty();
            assertThat(esquema.sectionInsulators()).isEmpty();
        }

        @Test
        @DisplayName("una via inexistente es un 404, y no se consulta nada mas")
        void viaInexistente() {
            when(trackRepository.findForSchematic(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getSchematic(99L))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("99");
            verify(profileRepository, org.mockito.Mockito.never()).findForSchematic(99L);
        }
    }

    /**
     * Donde esta cada estacion en la via: el perfil no tiene estacion, asi que se dice por lo que si la tiene
     * y esta en esta via (seccionadores, aisladores y accesos), del menor al mayor de sus KP.
     */
    @Nested
    @DisplayName("Las estaciones situadas")
    class Estaciones {

        @Test
        @DisplayName("cada estacion lleva su nombre completo y el tramo de KP de sus seccionadores y aisladores")
        void tramoDeCadaEstacion() {
            atocha.setFullName("Madrid Puerta de Atocha");

            List<StationZone> zonas = service.getSchematic(3L).stationZones();

            assertThat(zonas).as("ATOCHA, situada, va delante de CHAMARTIN, que no tiene nada en la via")
                    .containsExactly(
                            new StationZone("ATOCHA", "Madrid Puerta de Atocha", "15.000", "20.000"),
                            new StationZone("CHAMARTIN", null, null, null));
            assertThat(zonas).isInstanceOf(ArrayList.class);
        }

        @Test
        @DisplayName("tambien cuentan un seccionador sin poste y un acceso a via, y una estacion que no es de la via")
        void seccionadorSinPosteYAcceso() {
            Station nuevos = station(14L, "NUEVOS");
            nuevos.setFullName("Nuevos Ministerios");
            Disconnector sinPoste = new Disconnector();
            sinPoste.setId(70L);
            sinPoste.setStation(atocha);
            sinPoste.setKp(new BigDecimal("8.500"));
            TrackAccessPoint acceso = new TrackAccessPoint();
            acceso.setId(80L);
            acceso.setStation(nuevos);
            acceso.setKp(new BigDecimal("30.000"));
            TrackAccessPoint otroAcceso = new TrackAccessPoint();
            otroAcceso.setId(81L);
            otroAcceso.setStation(nuevos);
            otroAcceso.setKp(new BigDecimal("25.000"));
            when(disconnectorRepository.findWithoutPoleForSchematic(3L)).thenReturn(List.of(sinPoste));
            when(trackAccessPointRepository.findWithStationForSchematic(3L)).thenReturn(List.of(acceso, otroAcceso));

            List<StationZone> zonas = service.getSchematic(3L).stationZones();

            assertThat(zonas).containsExactly(
                    new StationZone("ATOCHA", null, "8.500", "20.000"),
                    new StationZone("NUEVOS", "Nuevos Ministerios", "25.000", "30.000"),
                    new StationZone("CHAMARTIN", null, null, null));
        }

        @Test
        @DisplayName("con dos kilometraciones va de lo primero a lo ultimo a lo largo de la via, sin mezclar una con otra")
        void dosKilometraciones() {
            Profile a = profile(91L, "8-1.27", "7900", 1, via1);
            Profile b = profile(92L, "8-1.28", "7950", 2, via1);
            Profile c = profile(93L, "0-1.30", "270", 3, via1);
            Profile d = profile(94L, "0-1.31", "320", 4, via1);
            Profile e = profile(95L, "0-1.32", "370", 5, via1);
            b.addDisconnector(seccionadorDe(atocha, 96L));
            SectionInsulator aislador = aisladorDe(atocha, 97L, "300", via1, via2);
            aislador.addSwitch(aguja(98L, "345", via1));
            when(profileRepository.findForSchematic(3L)).thenReturn(List.of(a, b, c, d, e));
            when(sectionInsulatorRepository.findForSchematic(3L)).thenReturn(List.of(aislador));

            assertThat(service.getSchematic(3L).stationZones()).as("del 7950, antes del salto, al 345, despues de el")
                    .containsExactly(new StationZone("ATOCHA", null, "7950", "345"),
                            new StationZone("CHAMARTIN", null, null, null));
        }

        @Test
        @DisplayName("lo que no cae en la kilometracion de la via no cuenta: un aislador con el KP de la via principal")
        void fueraDeLaKilometracion() {
            Profile a = profile(91L, "0-1M.01", "20", 1, via1);
            Profile b = profile(92L, "0-1M.02", "60", 2, via1);
            Profile c = profile(93L, "0-1M.03", "100", 3, via1);
            a.addDisconnector(seccionadorDe(atocha, 96L));
            SectionInsulator aislador = aisladorDe(atocha, 97L, "7174", via2, via1);
            aislador.addSwitch(aguja(98L, "7221", via1));
            Disconnector sinPoste = seccionadorDe(atocha, 99L);
            sinPoste.setKp(new BigDecimal("90"));
            when(profileRepository.findForSchematic(3L)).thenReturn(List.of(a, b, c));
            when(sectionInsulatorRepository.findForSchematic(3L)).thenReturn(List.of(aislador));
            when(disconnectorRepository.findWithoutPoleForSchematic(3L)).thenReturn(List.of(sinPoste));

            assertThat(service.getSchematic(3L).stationZones().getFirst())
                    .isEqualTo(new StationZone("ATOCHA", null, "20", "90"));
        }

        @Test
        @DisplayName("en la via conectada, un aislador lejos de su aguja en ella cuenta por la aguja, no por su KP")
        void aisladorDeLaViaConectada() {
            SectionInsulator aislador = aisladorDe(atocha, 97L, "400", via2, via1);
            aislador.addSwitch(aguja(98L, "15.5", via1));
            aislador.addSwitch(aguja(99L, "400", via2));
            p2.disconnectorsByName().getFirst().setStation(null);
            when(sectionInsulatorRepository.findForSchematic(3L)).thenReturn(List.of(aislador));

            assertThat(service.getSchematic(3L).stationZones().getFirst())
                    .as("el 400 cae a 380 m del ultimo poste, pero es de la otra via: su aguja aqui esta en el 15.5")
                    .isEqualTo(new StationZone("ATOCHA", null, "15.5", "15.5"));
        }

        @Test
        @DisplayName("una estacion con sus dos cabeceras a mas de un kilometro va de una a otra")
        void dosCabeceras() {
            Profile a = profile(91L, "P-0", "0", 1, via1);
            Profile b = profile(92L, "P-900", "900", 2, via1);
            Profile c = profile(93L, "P-1800", "1800", 3, via1);
            Profile d = profile(94L, "P-2700", "2700", 4, via1);
            a.addDisconnector(seccionadorDe(atocha, 96L));
            TrackAccessPoint acceso = new TrackAccessPoint();
            acceso.setId(80L);
            acceso.setStation(atocha);
            acceso.setKp(new BigDecimal("2700"));
            when(profileRepository.findForSchematic(3L)).thenReturn(List.of(a, b, c, d));
            when(sectionInsulatorRepository.findForSchematic(3L))
                    .thenReturn(List.of(aisladorDe(atocha, 97L, "1850", via1, null)));
            when(trackAccessPointRepository.findWithStationForSchematic(3L)).thenReturn(List.of(acceso));

            assertThat(service.getSchematic(3L).stationZones().getFirst())
                    .isEqualTo(new StationZone("ATOCHA", null, "0", "2700"));
        }

        @Test
        @DisplayName("lo que no dice su estacion no situa ninguna, y una via sin estaciones no lleva ninguna")
        void sinEstaciones() {
            via1.setStations(new LinkedHashSet<>());
            p2.disconnectorsByName().getFirst().setStation(null);
            when(sectionInsulatorRepository.findForSchematic(3L)).thenReturn(List.of());

            assertThat(service.getSchematic(3L).stationZones()).isEmpty();
        }
    }

    @Nested
    @DisplayName("Cache")
    class Cache {

        @Test
        @DisplayName("se cachea como elemento normal por el generador de claves, y lee en transaccion")
        void anotaciones() throws NoSuchMethodException {
            Method metodo = TrackSchematicService.class.getMethod("getSchematic", Long.class);

            Cacheable cacheable = metodo.getAnnotation(Cacheable.class);
            assertThat(cacheable.cacheNames()).containsExactly(CacheNames.NORMAL_ITEM);
            assertThat(cacheable.keyGenerator()).isEqualTo("redisCacheKeyGenerator");
            assertThat(cacheable.condition()).as("sin #root.target.cacheable: aqui siempre").isEmpty();

            Transactional transactional = metodo.getAnnotation(Transactional.class);
            assertThat(transactional.readOnly()).isTrue();
        }

        @Test
        @DisplayName("la clave que genera es la que barre evictTrackSchematics")
        void laClaveCasaConLaInvalidacion() {
            RedisCacheKeyGenerator generador =
                    new RedisCacheKeyGenerator(new RedisCacheConfig().redisCacheKeyObjectMapper());

            assertThat(generador.buildKey(service, "getSchematic", 3L))
                    .isEqualTo(RedisCacheEvictService.TRACK_SCHEMATIC_KEY_PREFIX + "getSchematic:3");
        }
    }
}
