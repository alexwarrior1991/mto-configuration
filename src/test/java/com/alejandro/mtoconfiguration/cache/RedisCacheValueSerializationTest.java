package com.alejandro.mtoconfiguration.cache;

import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheConfig;
import com.alejandro.mtoconfiguration.configuration.cache.RedisCacheProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.SerializationException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import com.alejandro.mtoconfiguration.enums.infrastructure.DisconnectorDriveType;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.DisconnectorDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.FoundationDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.FoundationTypeDTO;

/**
 * Fija que valores se pueden guardar y volver a leer de la cache.
 * <p>
 * El serializador usa default typing, que solo escribe el marcador @class de las
 * clases NO finales. Las listas inmutables del JDK (List.of, Stream.toList) son
 * finales: se escriben sin marcador y al releerlas Jackson falla. Escribir
 * funciona, leer no, asi que el fallo aparece en el primer acierto de cache y no
 * cuando se guarda. Jackson 3 no ofrece ningun DefaultTyping que cubra las clases
 * finales concretas, de modo que la unica salida es no devolverlas desde un metodo
 * cacheado.
 * <p>
 * Sin este test la restriccion es invisible: un .toList() en cualquier metodo
 * cacheado se convierte en un 500 en produccion la segunda vez que se llama.
 */
class RedisCacheValueSerializationTest {

    private RedisSerializationContext.SerializationPair<Object> pair;

    @BeforeEach
    void setUp() {
        RedisCacheProperties properties = new RedisCacheProperties();
        properties.setAllowedSubtypes(List.of(
                "com.alejandro.mtoconfiguration", "java.util", "java.time",
                "org.springframework.data.domain"));

        // Se toma el serializador REAL de la configuracion: si alguien lo cambia,
        // este test se entera.
        pair = new RedisCacheConfig()
                .redisCacheConfiguration(properties, "mto-configuration")
                .getValueSerializationPair();
    }

    @Test
    void shouldRoundTripAMutableList() {
        List<TestValue> original = new ArrayList<>(List.of(new TestValue("A", "uno")));

        assertThatCode(() -> assertThat(roundTrip(original)).isEqualTo(original))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldFailOnImmutableListsSoNoCachedMethodEverReturnsOne() {
        assertThatThrownBy(() -> roundTrip(List.of(new TestValue("A", "uno"))))
                .isInstanceOf(SerializationException.class);

        assertThatThrownBy(() -> roundTrip(Stream.of(new TestValue("A", "uno")).toList()))
                .isInstanceOf(SerializationException.class);
    }

    /**
     * El esquema de via es el unico DTO con hijos que se cachea: records anidados, listas
     * mutables, Long, Integer, Boolean y texto en vez de BigDecimal. Si alguien le mete un
     * BigDecimal o un List.of(), es aqui donde se ve, no en el primer acierto en produccion.
     */
    @Test
    void shouldRoundTripATrackSchematicWithItsNestedRecords() {
        var arm = new TrackSchematicDTO.CantileverArm(21L, "PT1", "-200", "5.300", "1.400", "SA1", 1200L);
        var disconnector = new TrackSchematicDTO.DisconnectorMark(40L, "SEC-40", true, "FEED", "ATOCHA", "VIA 4", "VIA 2");
        var other = new TrackSchematicDTO.DisconnectorMark(41L, "SEC-41", false, "FEED", null, null, null);
        var profile = new TrackSchematicDTO.ProfileNode(7L, "P-007", "12.345", 1, "55.000", "HEB", null, "OK",
                "-2500", new ArrayList<>(List.of("S1")), new ArrayList<>(List.of(arm)), disconnector,
                new ArrayList<>(List.of(disconnector, other)));
        var bare = new TrackSchematicDTO.ProfileNode(8L, "P-008", "70.000", 2, null, null, null, null,
                null, new ArrayList<>(), new ArrayList<>(), null, null);
        var turnout = new TrackSchematicDTO.SwitchMark(60L, "W31", "15.500", 9, "VIA 1");
        var insulator = new TrackSchematicDTO.InsulatorMark(50L, "AIS-50", "15.000", "TRACK_CONNECTION", true,
                "ATOCHA", "VIA 1", "VIA 2", new ArrayList<>(List.of(turnout)));
        var located = new TrackSchematicDTO.StationZone("ATOCHA", "Madrid Puerta de Atocha", "12.345", "15.000");
        var nowhere = new TrackSchematicDTO.StationZone("CHAMARTIN", null, null, null);
        var original = new TrackSchematicDTO(3L, "VIA 1", true, "EP4", new ArrayList<>(List.of("ATOCHA")),
                new ArrayList<>(List.of(profile, bare)), new ArrayList<>(List.of(insulator)),
                new ArrayList<>(List.of(located, nowhere)));

        assertThat(roundTrip(original)).isEqualTo(original);
        var beforeZones = new TrackSchematicDTO(3L, "VIA 1", true, "EP4", new ArrayList<>(List.of("ATOCHA")),
                new ArrayList<>(List.of(bare)), new ArrayList<>(), null);
        assertThat(roundTrip(beforeZones)).as("una entrada guardada antes de las estaciones situadas se relee sin ellas")
                .isEqualTo(beforeZones);
        assertThat(bare.disconnectors()).as("sin seccionadores: lista mutable vacia, que se puede cachear")
                .isInstanceOf(ArrayList.class).isEmpty();
    }

    /**
     * El mapa de la catenaria, el otro DTO con hijos que se cachea: records anidados, listas
     * mutables, y las coordenadas como {@code Double} (un {@code BigDecimal} no entra en Redis).
     */
    @Test
    void shouldRoundTripATrackMapWithItsNestedRecords() {
        var first = new TrackMapDTO.Pole(100L, "3503CCA35", "197.860", 41.158144, -8.629245, "C860-A", true, 0,
                false);
        var second = new TrackMapDTO.Pole(102L, "3503CCA37", "-77.960", 41.158001, -8.629123, null, false, 2, true);
        var line = new TrackMapDTO.TrackLine(7L, "TRACK 1", true, 4L, "RUBI", 476, 2,
                new ArrayList<>(List.of(first, second)));
        var bare = new TrackMapDTO.TrackLine(9L, "TRACK 1", false, null, null, 12, 0, new ArrayList<>());
        var accessPoint = new TrackMapDTO.AccessPointMark(30L, "PN 110+176", "LEVEL_CROSSING", 7L, "TRACK 1",
                "110176.000", 32.123456, 34.654321, true);
        var withoutKp = new TrackMapDTO.AccessPointMark(31L, "Cochera", "DEPOT", 7L, "TRACK 1", null, 32.2, 34.7,
                false);
        var original = new TrackMapDTO(488, 2, new ArrayList<>(List.of(line, bare)),
                new ArrayList<>(List.of(accessPoint, withoutKp)));
        var empty = new TrackMapDTO(0, 0, new ArrayList<>(), new ArrayList<>());

        assertThat(roundTrip(original)).isEqualTo(original);
        assertThat(roundTrip(empty)).as("un filtro que no casa con nada tambien se cachea").isEqualTo(empty);
    }

    /**
     * Una entrada guardada antes de V29 trae solo {@code disconnector}. Jackson la relee con el
     * constructor canonico del record, que rellena {@code disconnectors} con ese, asi que quien lea
     * la lista no ve el poste vacio mientras la entrada vive (6 h como mucho).
     */
    @Test
    void shouldReadAProfileNodeWrittenBeforeSeveralDisconnectorsPerPole() {
        var disconnector = new TrackSchematicDTO.DisconnectorMark(40L, "SEC-40", true, "FEED", "ATOCHA", null, null);

        var old = new TrackSchematicDTO.ProfileNode(7L, "P-007", "12.345", 1, null, null, null, null,
                null, new ArrayList<>(), new ArrayList<>(), disconnector, null);

        assertThat(old.disconnectors()).isInstanceOf(ArrayList.class).containsExactly(disconnector);
        assertThat(roundTrip(old)).isEqualTo(old);
    }

    /**
     * Un catalogo se cachea entero ({@code findAll}, {@code findById}) y el serializador respeta las
     * anotaciones de Jackson del DTO: lo que la API oculta tampoco se guarda. La version y quien la
     * toco por ultima vez tienen que sobrevivir a la cache, o un acierto devolveria la entrada sin
     * ellas y el bloqueo optimista dejaria de comprobar nada.
     */
    @Test
    void shouldRoundTripACatalogueWithItsVersionAndItsParentType() {
        FoundationTypeDTO type = new FoundationTypeDTO();
        type.setId(4L);
        type.setCode("FT1");
        type.setVersionNumber(2);
        FoundationDTO foundation = new FoundationDTO();
        foundation.setId(9L);
        foundation.setCode("F1");
        foundation.setDescription("Zapata");
        foundation.setEnabled(true);
        foundation.setDrawingNumber(1234L);
        foundation.setFoundationType(type);
        foundation.setVersionNumber(3);
        foundation.setVersionDate(LocalDateTime.of(2026, 9, 30, 8, 15));
        foundation.setVersionUser("ana");

        Object read = roundTrip(new ArrayList<>(List.of(foundation)));

        assertThat(read).asInstanceOf(LIST).singleElement()
                .isInstanceOfSatisfying(FoundationDTO.class, cached -> {
                    assertThat(cached.getVersionNumber()).isEqualTo(3);
                    assertThat(cached.getVersionDate()).isEqualTo(LocalDateTime.of(2026, 9, 30, 8, 15));
                    assertThat(cached.getVersionUser()).isEqualTo("ana");
                    assertThat(cached.getDrawingNumber()).isEqualTo(1234L);
                    assertThat(cached.getFoundationType().getCode()).isEqualTo("FT1");
                    assertThat(cached.getFoundationType().getVersionNumber()).isEqualTo(2);
                });
    }

    /**
     * El seccionador se cachea ({@code DisconnectorService} es uno de los dos servicios
     * cacheables), y desde V25 lleva un enum y un booleano que pueden faltar, igual que su poste.
     * El enum es una clase final, asi que viaja sin marcador: se tiene que poder leer por el tipo
     * declarado del campo.
     */
    @Test
    void shouldRoundTripADisconnectorWithItsNormalStateItsDriveAndNoPole() {
        DisconnectorDTO onPole = new DisconnectorDTO();
        onPole.setId(40L);
        onPole.setName("SEC-40");
        onPole.setOnLoad(true);
        onPole.setNormallyOpen(true);
        onPole.setDriveType(DisconnectorDriveType.MOTOR);
        onPole.setStationId(2L);
        onPole.setProfileId(7L);
        onPole.setProfileCode("P-007");
        onPole.setProfileKp("12345.000");
        DisconnectorDTO withoutPole = new DisconnectorDTO();
        withoutPole.setId(41L);
        withoutPole.setName("SEC-41");
        withoutPole.setOnLoad(false);
        withoutPole.setStationId(2L);
        withoutPole.setKp("98375.500");
        withoutPole.setTrackId(3L);

        Object read = roundTrip(new ArrayList<>(List.of(onPole, withoutPole)));

        assertThat(read).asInstanceOf(LIST).satisfiesExactly(
                first -> assertThat(first).isInstanceOfSatisfying(DisconnectorDTO.class, cached -> {
                    assertThat(cached.getNormallyOpen()).isTrue();
                    assertThat(cached.getDriveType()).isEqualTo(DisconnectorDriveType.MOTOR);
                    assertThat(cached.getProfileId()).isEqualTo(7L);
                }),
                second -> assertThat(second).isInstanceOfSatisfying(DisconnectorDTO.class, cached -> {
                    assertThat(cached.getNormallyOpen()).isNull();
                    assertThat(cached.getDriveType()).isNull();
                    assertThat(cached.getProfileId()).isNull();
                    assertThat(cached.getKp()).isEqualTo("98375.500");
                    assertThat(cached.getTrackId()).isEqualTo(3L);
                }));
    }

    private Object roundTrip(Object value) {
        return pair.read(pair.write(value));
    }

    record TestValue(String code, String name) {
    }
}
