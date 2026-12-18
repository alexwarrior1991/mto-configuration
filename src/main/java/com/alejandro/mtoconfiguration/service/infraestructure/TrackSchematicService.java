package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.configuration.cache.CacheNames;
import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.entity.infrastructure.Cantilever;
import com.alejandro.mtoconfiguration.entity.infrastructure.Disconnector;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.SectionInsulator;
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
 * accesos a via que dicen su estacion. Las tres colecciones se agrupan aqui por id de perfil.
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
     * Las estaciones de la via y las de lo que esta en ella, cada una con el menor y el mayor KP de lo que se
     * sabe suyo en esta via: sus seccionadores (el KP de su poste, o el suyo si no tiene poste), sus aisladores
     * y sus accesos a via. Las que se pueden situar van por su primer KP; detras, por su nombre, las que no.
     */
    static List<StationZone> stationZones(Track track, List<Profile> poles, List<SectionInsulator> insulators,
                                          List<Disconnector> disconnectorsWithoutPole, List<TrackAccessPoint> accessPoints) {
        Map<Long, Zone> zones = new LinkedHashMap<>();
        if (track.getStations() != null) {
            track.getStations().forEach(station -> zone(zones, station));
        }
        for (Profile pole : poles) {
            for (Disconnector disconnector : pole.getDisconnectors()) {
                zone(zones, disconnector.getStation()).add(pole.getKp() != null ? pole.getKp() : disconnector.getKp());
            }
        }
        insulators.forEach(insulator -> zone(zones, insulator.getStation()).add(insulator.getKp()));
        disconnectorsWithoutPole.forEach(disconnector -> zone(zones, disconnector.getStation()).add(disconnector.getKp()));
        accessPoints.forEach(accessPoint -> zone(zones, accessPoint.getStation()).add(accessPoint.getKp()));
        return zones.values().stream()
                .filter(zone -> zone.station != null && zone.station.getName() != null)
                .sorted(Comparator.comparing((Zone zone) -> zone.from, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(zone -> zone.station.getName()))
                .map(Zone::toMark)
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private static Zone zone(Map<Long, Zone> zones, Station station) {
        if (station == null || station.getId() == null) {
            return Zone.NOWHERE;
        }
        return zones.computeIfAbsent(station.getId(), id -> new Zone(station));
    }

    /** El tramo de KP que se va sabiendo de una estacion. */
    private static final class Zone {

        /** Lo que no tiene estacion: se cuenta y no va a ninguna. */
        private static final Zone NOWHERE = new Zone(null);

        private final Station station;
        private BigDecimal from;
        private BigDecimal to;

        private Zone(Station station) {
            this.station = station;
        }

        private void add(BigDecimal kp) {
            if (station == null || kp == null) {
                return;
            }
            from = from == null || kp.compareTo(from) < 0 ? kp : from;
            to = to == null || kp.compareTo(to) > 0 ? kp : to;
        }

        private StationZone toMark() {
            return new StationZone(station.getName(), station.getFullName(),
                    from == null ? null : from.toPlainString(), to == null ? null : to.toPlainString());
        }
    }
}
