package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.configuration.cache.CacheNames;
import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.entity.infrastructure.Cantilever;
import com.alejandro.mtoconfiguration.entity.infrastructure.Disconnector;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.SectionInsulator;
import com.alejandro.mtoconfiguration.entity.infrastructure.SectionInsulatorSwitch;
import com.alejandro.mtoconfiguration.entity.infrastructure.Station;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.entity.infrastructure.TrackAccessPoint;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO.CantileverArm;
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
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

/**
 * El esquema de una via: la proyeccion que devuelve {@code GET /tracks/{id}/schematic}
 * (README_API.md §6), servida desde Redis.
 *
 * <p>Es la unica lectura de infraestructura que se cachea con sus hijos, y va contra la regla que
 * documenta {@code BaseService.isCacheable()} a proposito. Aquella regla existe porque la
 * invalidacion es por servicio y un DTO con hijos se vaciaria con cualquier escritura del sistema;
 * aqui eso se asume: la clave es por via ({@code TrackSchematicService:getSchematic:<id>}, en
 * {@code normal:item}) y {@code RedisCacheEvictService.evictTrackSchematics()} la barre entera tras
 * cualquier escritura de infraestructura o de catalogo ({@code CacheEvictionListener},
 * {@code LovCacheEvictionListener}, siempre {@code AFTER_COMMIT}), porque el evento solo trae el
 * nombre del servicio que escribio, no la via. Lo que se gana es que abrir el esquema de la misma
 * via dos veces seguidas, lo normal al consultarlo, no vuelva a montar 600 perfiles con sus
 * ménsulas.
 *
 * <p>No es un {@code CRUDService}: no extiende {@code BaseService}, no publica eventos y no hereda
 * {@code condition = "#root.target.cacheable"}. Va en su propio bean, y no dentro de
 * {@code TrackService}, para que la clave lleve su propio nombre: el patron de invalidacion de
 * {@code TrackService} esta anclado con {@code :} y no lo alcanza (ni debe: lo vacian los ocho).
 *
 * <p>Siete consultas por via, todas por {@code track_id} y sin N+1: la cabecera, los perfiles en
 * su orden fisico con lo a-uno, las ménsulas de toda la via, los codigos de seccionamiento, los
 * aisladores, y, para situar cada estacion ({@link StationZone}), los seccionadores sin poste y los
 * accesos a via que dicen su estacion. Las tres colecciones se agrupan aqui por id de perfil. Una estacion se situa a
 * lo largo de la via, con lo suyo que cae en su kilometracion ({@code stationZones}).
 */
@Service
@RequiredArgsConstructor
public class TrackSchematicService {

    private static final Logger log = LoggerFactory.getLogger(TrackSchematicService.class);

    private final TrackRepository trackRepository;
    private final ProfileRepository profileRepository;
    private final CantileverRepository cantileverRepository;
    private final SectionInsulatorRepository sectionInsulatorRepository;
    private final DisconnectorRepository disconnectorRepository;
    private final TrackAccessPointRepository trackAccessPointRepository;

    /**
     * @throws NotFoundException si la via no existe o esta borrada (404 {@code NOT-001}); no se
     *                           cachea nada en ese caso.
     */
    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = CacheNames.NORMAL_ITEM,
            keyGenerator = "redisCacheKeyGenerator",
            unless = "#result == null"
    )
    public TrackSchematicDTO getSchematic(Long trackId) {
        Track track = trackRepository.findForSchematic(trackId)
                .orElseThrow(() -> new NotFoundException("Track not found with id " + trackId));

        Map<Long, List<CantileverArm>> arms = new HashMap<>();
        for (Cantilever cantilever : cantileverRepository.findForSchematic(trackId)) {
            arms.computeIfAbsent(cantilever.getProfile().getId(), id -> new ArrayList<>())
                    .add(CantileverArm.of(cantilever));
        }

        Map<Long, List<String>> sectionings = new HashMap<>();
        for (ProfileSectioningCode sectioning : profileRepository.findSectioningCodesForSchematic(trackId)) {
            sectionings.computeIfAbsent(sectioning.getProfileId(), id -> new ArrayList<>())
                    .add(sectioning.getCode());
        }

        List<Profile> poles = profileRepository.findForSchematic(trackId);
        List<ProfileNode> profiles = poles.stream()
                .map(profile -> ProfileNode.of(profile,
                        arms.getOrDefault(profile.getId(), new ArrayList<>()),
                        sectionings.getOrDefault(profile.getId(), new ArrayList<>())))
                .collect(Collectors.toCollection(ArrayList::new));

        List<SectionInsulator> sectionInsulators = sectionInsulatorRepository.findForSchematic(trackId);
        List<InsulatorMark> insulators = sectionInsulators.stream()
                .map(InsulatorMark::of)
                .collect(Collectors.toCollection(ArrayList::new));

        List<StationZone> zones = stationZones(track, poles, sectionInsulators,
                disconnectorRepository.findWithoutPoleForSchematic(trackId),
                trackAccessPointRepository.findWithStationForSchematic(trackId));

        log.debug("Esquema de la via {}: {} perfiles, {} aisladores, {} estaciones", trackId, profiles.size(),
                insulators.size(), zones.size());
        return TrackSchematicDTO.of(track, profiles, insulators, zones);
    }

    /**
     * Un tramo entre dos postes seguidos de mas de esto no es un vano: es un cambio de kilometracion (la TRACK 1 del
     * EP11A salta del 17+967 al -0+077.96). No contiene nada, y no suma a lo largo de la via.
     */
    static final BigDecimal JUMP = new BigDecimal("1000");

    /** Lo que se cuenta como de la via antes de su primer poste o despues del ultimo: mas alla, no es de ella. */
    static final BigDecimal NEAR_END = new BigDecimal("500");

    /**
     * Lo que se aleja como mucho un aislador de su aguja en una via: mas lejos, su KP es de otra kilometracion (la de
     * su via, en una via de estacion con la suya propia) y en esta via no dice donde esta.
     */
    static final BigDecimal SWITCH_REACH = new BigDecimal("300");

    /**
     * Las estaciones de la via y las de lo que esta en ella, cada una con el tramo de lo que se sabe suyo en esta via:
     * sus seccionadores (el KP de su poste, o el suyo si no tiene poste), sus aisladores con sus agujas en esta via, y
     * sus accesos a via. Todo se pone a lo largo de la via ({@link TrackLine}), y lo que no cae en su kilometracion no
     * cuenta: en una via de estacion con la suya propia, un aislador con el KP de la via principal la estiraba kilometros.
     * {@code fromKp} es el KP de lo primero en el orden de la via y {@code toKp} el de lo ultimo, que en una via que
     * decrece es menor, y en una con dos kilometraciones puede ser de la otra. Las que se pueden situar van por donde
     * empiezan; detras, por su nombre, las que no.
     */
    static List<StationZone> stationZones(Track track, List<Profile> poles, List<SectionInsulator> insulators,
                                          List<Disconnector> disconnectorsWithoutPole, List<TrackAccessPoint> accessPoints) {
        TrackLine line = new TrackLine(poles);
        Map<Long, Zone> zones = new LinkedHashMap<>();
        if (track.getStations() != null) {
            track.getStations().forEach(station -> zone(zones, station));
        }
        for (Profile pole : poles) {
            for (Disconnector disconnector : pole.getDisconnectors()) {
                if (pole.getKp() != null) {
                    zone(zones, disconnector.getStation()).add(line.ofPole(pole), pole.getKp());
                } else {
                    zone(zones, disconnector.getStation()).add(line.position(disconnector.getKp()), disconnector.getKp());
                }
            }
        }
        for (SectionInsulator insulator : insulators) {
            Zone zone = zone(zones, insulator.getStation());
            List<BigDecimal> ownSwitches = insulator.getSwitches() == null ? List.of() : insulator.getSwitches().stream()
                    .filter(aguja -> aguja.getTrack() != null && Objects.equals(aguja.getTrack().getId(), track.getId()))
                    .map(SectionInsulatorSwitch::getKp)
                    .filter(kp -> line.position(kp).isPresent())
                    .toList();
            BigDecimal kp = insulator.getKp();
            if (kp != null && (ownSwitches.isEmpty()
                    || ownSwitches.stream().anyMatch(aguja -> aguja.subtract(kp).abs().compareTo(SWITCH_REACH) <= 0))) {
                zone.add(line.position(kp), kp);
            }
            ownSwitches.forEach(aguja -> zone.add(line.position(aguja), aguja));
        }
        disconnectorsWithoutPole.forEach(disconnector ->
                zone(zones, disconnector.getStation()).add(line.position(disconnector.getKp()), disconnector.getKp()));
        accessPoints.forEach(accessPoint ->
                zone(zones, accessPoint.getStation()).add(line.position(accessPoint.getKp()), accessPoint.getKp()));
        return zones.values().stream()
                .filter(zone -> zone.station != null && zone.station.getName() != null)
                .map(Zone::extent)
                .sorted(Comparator.comparing(Extent::start, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(extent -> extent.zone().name()))
                .map(Extent::zone)
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private static Zone zone(Map<Long, Zone> zones, Station station) {
        if (station == null || station.getId() == null) {
            return Zone.NOWHERE;
        }
        return zones.computeIfAbsent(station.getId(), id -> new Zone(station));
    }

    /**
     * La via a lo largo, para ordenar lo que esta en ella: cada poste con KP a la distancia que lleva recorrida desde el
     * primero, sumando sus vanos y no los saltos de kilometracion ({@link TrackSchematicService#JUMP}). Un KP cae en el
     * vano mas corto que lo contiene (en una via con dos kilometraciones, el de la suya), o a
     * {@link TrackSchematicService#NEAR_END} como mucho antes del primer
     * poste o despues del ultimo; si no, no es de esta via. Una via sin postes no descarta nada: lo pone en su KP.
     * Las mismas cuentas que {@code insulatorSlot} de mto-frontend y {@code SchematicDrawing.slot} de mto-backoffice.
     */
    static final class TrackLine {

        private final List<BigDecimal> kps = new ArrayList<>();
        private final List<Double> along = new ArrayList<>();
        private final Map<Long, Double> poles = new HashMap<>();

        TrackLine(List<Profile> profiles) {
            double distance = 0;
            BigDecimal previous = null;
            for (Profile profile : profiles) {
                BigDecimal kp = profile.getKp();
                if (kp == null) {
                    continue;
                }
                if (previous != null && kp.subtract(previous).abs().compareTo(JUMP) <= 0) {
                    distance += kp.subtract(previous).abs().doubleValue();
                }
                kps.add(kp);
                along.add(distance);
                if (profile.getId() != null) {
                    poles.put(profile.getId(), distance);
                }
                previous = kp;
            }
        }

        /** Donde esta un poste de la via: el suyo, no el de su KP, que podria caer tambien en otra kilometracion. */
        OptionalDouble ofPole(Profile pole) {
            Double distance = pole.getId() == null ? null : poles.get(pole.getId());
            return distance == null ? position(pole.getKp()) : OptionalDouble.of(distance);
        }

        /** Donde cae un KP a lo largo de la via, o nada si no es de ella. */
        OptionalDouble position(BigDecimal kp) {
            if (kp == null) {
                return OptionalDouble.empty();
            }
            if (kps.isEmpty()) {
                return OptionalDouble.of(kp.doubleValue());
            }
            int best = -1;
            BigDecimal bestLength = null;
            for (int i = 0; i + 1 < kps.size(); i++) {
                BigDecimal from = kps.get(i);
                BigDecimal to = kps.get(i + 1);
                BigDecimal length = to.subtract(from).abs();
                if (length.compareTo(JUMP) <= 0 && kp.compareTo(from.min(to)) >= 0 && kp.compareTo(from.max(to)) <= 0
                        && (bestLength == null || length.compareTo(bestLength) < 0)) {
                    best = i;
                    bestLength = length;
                }
            }
            if (best >= 0) {
                double from = kps.get(best).doubleValue();
                double to = kps.get(best + 1).doubleValue();
                double fraction = from == to ? 0.5 : (kp.doubleValue() - from) / (to - from);
                return OptionalDouble.of(along.get(best) + fraction * (along.get(best + 1) - along.get(best)));
            }
            BigDecimal toFirst = kp.subtract(kps.getFirst()).abs();
            BigDecimal toLast = kp.subtract(kps.getLast()).abs();
            if (toFirst.compareTo(toLast) <= 0 && toFirst.compareTo(NEAR_END) <= 0) {
                return OptionalDouble.of(along.getFirst() - toFirst.doubleValue());
            }
            if (toLast.compareTo(NEAR_END) <= 0) {
                return OptionalDouble.of(along.getLast() + toLast.doubleValue());
            }
            return OptionalDouble.empty();
        }
    }

    /** Lo de una estacion puesto en la via: donde esta, a lo largo de ella, y su KP. */
    private record Placed(double position, BigDecimal kp) {
    }

    /** La estacion ya situada, con donde empieza a lo largo de la via (null si no se situa) para ordenarlas. */
    private record Extent(Double start, StationZone zone) {
    }

    /** Lo que se va sabiendo de una estacion en la via. */
    private static final class Zone {

        /** Lo que no tiene estacion: se cuenta y no va a ninguna. */
        private static final Zone NOWHERE = new Zone(null);

        private final Station station;
        private final List<Placed> placed = new ArrayList<>();

        private Zone(Station station) {
            this.station = station;
        }

        private void add(OptionalDouble position, BigDecimal kp) {
            if (station != null && kp != null && position.isPresent()) {
                placed.add(new Placed(position.getAsDouble(), kp));
            }
        }

        /** De lo primero a lo ultimo de lo suyo, en el orden de la via. */
        private Extent extent() {
            if (placed.isEmpty()) {
                return new Extent(null, new StationZone(station.getName(), station.getFullName(), null, null));
            }
            List<Placed> sorted = placed.stream().sorted(Comparator.comparingDouble(Placed::position)).toList();
            return new Extent(sorted.getFirst().position(), new StationZone(station.getName(), station.getFullName(),
                    sorted.getFirst().kp().toPlainString(), sorted.getLast().kp().toPlainString()));
        }
    }
}
