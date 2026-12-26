package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.configuration.cache.CacheNames;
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
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * El mapa cartográfico de la catenaria: la proyección que devuelve {@code GET /tracks/map}
 * (README_API.md §6, «El mapa de la catenaria»), servida desde Redis.
 *
 * <p>Como el esquema de una vía ({@link TrackSchematicService}), es una lectura de infraestructura
 * que se cachea con sus hijos, y por lo mismo: se pide varias veces seguidas (al abrir la pantalla,
 * al cambiar de color, al volver de una ficha) y montarla recorre todos los perfiles de la selección.
 * La clave lleva la selección ({@code TrackMapService:getMap:<paquete>:<vías>}, en
 * {@code normal:item}), y {@code RedisCacheEvictService} barre todas tras cualquier escritura de
 * infraestructura o de catálogo, junto al esquema: el mapa depende del paquete, de la vía, del perfil,
 * del punto de acceso y del catálogo de tipos de poste, y el evento de invalidación solo dice qué
 * servicio escribió.
 *
 * <p>No es un {@code CRUDService}, y va en su propio bean para que la clave lleve su nombre.
 *
 * <p>Tres sentencias, se pidan las vías que se pidan: las vías, sus perfiles (todos, también los que
 * no tienen coordenadas, para contar el puesto de cada uno) y sus puntos de acceso situados. Todo
 * escalares: ninguna entidad, ningún catálogo cargado aparte, ninguna consulta por vía.
 */
@Service
@RequiredArgsConstructor
public class TrackMapService {

    private static final Logger log = LoggerFactory.getLogger(TrackMapService.class);

    /**
     * Lo más que se separan dos postes seguidos de {@code poles} para que la línea de la catenaria
     * los una, en metros y en línea recta. Más lejos no es un vano (el mayor del maestro no llega a
     * 70 m): es un salto de kilometración o una tirada de postes sin situar, y ahí la línea se corta
     * en vez de cruzar el mapa. Lo decide el servicio para que las dos aplicaciones dibujen lo mismo.
     */
    public static final double JOIN_LIMIT_METRES = 1500;

    /** Radio medio de la Tierra (IUGG), en metros: el de la fórmula del haversine. */
    private static final double EARTH_RADIUS_METRES = 6_371_008.8;

    /** Lo que se pone en el {@code in (...)} cuando no se filtra por vía: no puede ir vacío. */
    private static final List<Long> NO_TRACK = List.of(-1L);

    private final TrackRepository trackRepository;
    private final ProfileRepository profileRepository;
    private final TrackAccessPointRepository trackAccessPointRepository;

    /**
     * Las vías pedidas tal como entran en la clave de la caché y en la consulta: sin repetir y en
     * orden, para que {@code ?trackId=8&trackId=7} y {@code ?trackId=7&trackId=8} sean la misma
     * entrada; sin ninguna, {@code null} (no se filtra por vía). Lo llama quien pide el mapa, antes
     * de {@link #getMap}: la clave se calcula con los argumentos tal como llegan.
     */
    public static List<Long> selection(Collection<Long> trackIds) {
        if (trackIds == null) {
            return null;
        }
        TreeSet<Long> ordered = new TreeSet<>();
        trackIds.stream().filter(Objects::nonNull).forEach(ordered::add);
        return ordered.isEmpty() ? null : new ArrayList<>(ordered);
    }

    /**
     * @param executionPackageId el paquete, o {@code null} para no filtrar por él.
     * @param trackIds           las vías, ya pasadas por {@link #selection}, o {@code null} para todas.
     *                           Con las dos cosas, las vías pedidas que son de ese paquete.
     * @return el mapa; con un filtro que no casa con nada, uno vacío (no es un 404: el filtro es una
     *         selección, no un recurso).
     */
    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = CacheNames.NORMAL_ITEM,
            keyGenerator = "redisCacheKeyGenerator",
            unless = "#result == null"
    )
    public TrackMapDTO getMap(Long executionPackageId, List<Long> trackIds) {
        List<Long> selected = selection(trackIds);
        boolean allTracks = selected == null;
        Collection<Long> ids = allTracks ? NO_TRACK : selected;

        List<TrackOnMap> tracks = new ArrayList<>(trackRepository.findForMap(executionPackageId, allTracks, ids));
        tracks.sort(TRACK_ORDER);

        // Llegan vía a vía y en el orden físico de cada una: el puesto es el contador de su vía.
        Map<Long, Counted> byTrack = new HashMap<>();
        for (ProfileOnMap profile : profileRepository.findForMap(executionPackageId, allTracks, ids)) {
            byTrack.computeIfAbsent(profile.trackId(), id -> new Counted()).add(profile);
        }

        int profiles = 0;
        int located = 0;
        List<TrackLine> lines = new ArrayList<>();
        Map<Long, Integer> trackOrder = new HashMap<>();
        for (TrackOnMap track : tracks) {
            Counted counted = byTrack.get(track.id());
            if (counted == null) {
                continue; // sin ningún perfil vivo: no es una vía del mapa
            }
            trackOrder.put(track.id(), lines.size());
            List<Pole> poles = poles(counted, track.enabled());
            lines.add(new TrackLine(track.id(), track.name(), track.enabled(), track.executionPackageId(),
                    track.executionPackageName(), counted.profiles, poles.size(), poles));
            profiles += counted.profiles;
            located += poles.size();
        }

        List<AccessPointMark> accessPoints = new ArrayList<>();
        trackAccessPointRepository.findForMap(executionPackageId, allTracks, ids).stream()
                // En el orden de las vías de la respuesta; detrás, los de una vía sin perfiles.
                .sorted(Comparator.comparing((AccessPointOnMap point) ->
                        trackOrder.getOrDefault(point.trackId(), Integer.MAX_VALUE)))
                .map(TrackMapService::mark)
                .forEach(accessPoints::add);

        log.debug("Mapa (paquete {}, vias {}): {} vias, {} perfiles, {} situados, {} accesos", executionPackageId,
                selected, lines.size(), profiles, located, accessPoints.size());
        return new TrackMapDTO(profiles, located, lines, accessPoints);
    }

    /** Los postes situados de una vía, cada uno con su puesto y con si la línea lo une al anterior. */
    private static List<Pole> poles(Counted counted, Boolean trackEnabled) {
        List<Pole> poles = new ArrayList<>();
        Double previousLatitude = null;
        Double previousLongitude = null;
        for (Located pole : counted.located) {
            double latitude = pole.profile.latitude().doubleValue();
            double longitude = pole.profile.longitude().doubleValue();
            boolean joins = previousLatitude != null
                    && metresBetween(previousLatitude, previousLongitude, latitude, longitude) <= JOIN_LIMIT_METRES;
            poles.add(new Pole(pole.profile.id(), pole.profile.profileId(), plain(pole.profile.kp()), latitude,
                    longitude, pole.profile.poleType(), trackEnabled, pole.index, joins));
            previousLatitude = latitude;
            previousLongitude = longitude;
        }
        return poles;
    }

    private static AccessPointMark mark(AccessPointOnMap point) {
        return new AccessPointMark(point.id(), point.name(), point.kind() == null ? null : point.kind().name(),
                point.trackId(), point.trackName(), plain(point.kp()), point.latitude().doubleValue(),
                point.longitude().doubleValue(), point.enabled());
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    /**
     * Distancia en línea recta entre dos puntos dados en grados decimales, en metros, por la fórmula
     * del haversine sobre la esfera de radio medio. Entre dos postes (decenas de metros) y para un
     * corte a 1.500 m, lo que se aparta del elipsoide (menos de un 0,5 %) no decide nada.
     */
    static double metresBetween(double latitude, double longitude, double otherLatitude, double otherLongitude) {
        double phi = Math.toRadians(latitude);
        double otherPhi = Math.toRadians(otherLatitude);
        double halfPhi = Math.sin((otherPhi - phi) / 2);
        double halfLambda = Math.sin(Math.toRadians(otherLongitude - longitude) / 2);
        double a = halfPhi * halfPhi + Math.cos(phi) * Math.cos(otherPhi) * halfLambda * halfLambda;
        return 2 * EARTH_RADIUS_METRES * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /**
     * El orden de las vías: por el nombre de su paquete y por el suyo, los dos en orden natural (la
     * TRACK 2 delante de la TRACK 10, el EP4 delante del EP11) y sin distinguir mayúsculas, con el id
     * para desempatar. Las que no tienen paquete, al final.
     */
    static final Comparator<TrackOnMap> TRACK_ORDER = Comparator
            .comparing(TrackOnMap::executionPackageName, Comparator.nullsLast(TrackMapService::naturally))
            .thenComparing(TrackOnMap::name, Comparator.nullsLast(TrackMapService::naturally))
            .thenComparing(TrackOnMap::id, Comparator.nullsLast(Comparator.naturalOrder()));

    /** Compara dos textos trozo a trozo: las cifras seguidas, como el número que son. */
    static int naturally(String one, String other) {
        String a = one.toUpperCase(Locale.ROOT);
        String b = other.toUpperCase(Locale.ROOT);
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            if (isAsciiDigit(a.charAt(i)) && isAsciiDigit(b.charAt(j))) {
                int endA = digitsEnd(a, i);
                int endB = digitsEnd(b, j);
                String digitsA = withoutLeadingZeros(a.substring(i, endA));
                String digitsB = withoutLeadingZeros(b.substring(j, endB));
                int byNumber = digitsA.length() != digitsB.length()
                        ? Integer.compare(digitsA.length(), digitsB.length())
                        : digitsA.compareTo(digitsB);
                if (byNumber != 0) {
                    return byNumber;
                }
                i = endA;
                j = endB;
            } else {
                int byChar = Character.compare(a.charAt(i), b.charAt(j));
                if (byChar != 0) {
                    return byChar;
                }
                i++;
                j++;
            }
        }
        int byLength = Integer.compare(a.length() - i, b.length() - j);
        return byLength != 0 ? byLength : one.compareTo(other);
    }

    /** Solo las cifras ASCII: otras (arábigas, de ancho completo) romperían el orden total frente a las letras. */
    private static boolean isAsciiDigit(char character) {
        return character >= '0' && character <= '9';
    }

    private static int digitsEnd(String text, int from) {
        int end = from;
        while (end < text.length() && isAsciiDigit(text.charAt(end))) {
            end++;
        }
        return end;
    }

    private static String withoutLeadingZeros(String digits) {
        int start = 0;
        while (start < digits.length() - 1 && digits.charAt(start) == '0') {
            start++;
        }
        return digits.substring(start);
    }

    /** Los perfiles de una vía mientras se recorren: cuántos van y cuáles están situados. */
    private static final class Counted {
        private int profiles;
        private final List<Located> located = new ArrayList<>();

        void add(ProfileOnMap profile) {
            if (profile.latitude() != null && profile.longitude() != null) {
                located.add(new Located(profile, profiles));
            }
            profiles++;
        }
    }

    /** Un perfil con coordenadas y su puesto entre todos los de su vía. */
    private record Located(ProfileOnMap profile, int index) {
    }
}
