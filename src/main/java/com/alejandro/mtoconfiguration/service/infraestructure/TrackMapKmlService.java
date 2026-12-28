package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.AccessPointMark;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.Pole;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO.TrackLine;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository.CantileverOnMap;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository.ProfileMapDetail;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository.ProfileSectioningOnMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * El mapa de la catenaria como fichero KML, para abrirlo en Google Earth: {@code GET /tracks/map/kml}
 * (README_API.md §6, «El mapa como fichero KML»).
 *
 * <p>Es el mapa de {@link TrackMapService#getMap} (las mismas vías, los mismos postes situados, la
 * línea cortada donde él la corta y los mismos accesos), así que las pantallas y el fichero dicen lo
 * mismo, y encima lo que el mapa no trae de cada poste y una ficha de Google Earth sí enseña: su vano,
 * su soporte, su cimentación, sus seccionamientos y sus ménsulas. Eso son tres sentencias más, de
 * escalares, para toda la selección.
 *
 * <p>No se cachea: es una descarga, no una lectura que se repite. El mapa del que parte sí viene de
 * la caché.
 *
 * <p>El XML lo escribe {@link XMLStreamWriter}, que escapa cada texto: un nombre con {@code <} o
 * {@code &} no rompe el fichero ni mete marcado en él.
 */
@Service
@RequiredArgsConstructor
public class TrackMapKmlService {

    /** El tipo de un fichero KML (OGC KML 2.2). */
    public static final String CONTENT_TYPE = "application/vnd.google-earth.kml+xml";

    private static final String KML_NAMESPACE = "http://www.opengis.net/kml/2.2";

    /**
     * Un color por vía, en el orden de la respuesta y en ciclo: los de {@code TRACK_PALETTE} del mapa
     * de las dos aplicaciones, para que una vía tenga en Google Earth el color que tiene en pantalla.
     */
    static final List<String> TRACK_PALETTE = List.of("#1b7f5c", "#1c7ed6", "#e8590c", "#9c36b5", "#e03131",
            "#0c8599", "#f08c00", "#5f3dc4", "#2b8a3e", "#c2255c");

    /** El verde oscuro de la marca: los accesos a vía, como en el mapa. */
    static final String ACCESS_POINT_COLOR = "#0a5531";

    private static final String POLE_ICON = "http://maps.google.com/mapfiles/kml/shapes/placemark_circle.png";
    private static final String ACCESS_POINT_ICON = "http://maps.google.com/mapfiles/kml/shapes/square.png";

    /** Lo que se pone en el {@code in (...)} cuando no se filtra por vía: no puede ir vacío. */
    private static final List<Long> NO_TRACK = List.of(-1L);

    private final TrackMapService trackMapService;
    private final ProfileRepository profileRepository;
    private final CantileverRepository cantileverRepository;

    /** El fichero y el nombre con el que se guarda. */
    public record KmlFile(String fileName, byte[] content) {
    }

    /**
     * @param executionPackageId el paquete, o {@code null} para no filtrar por él.
     * @param trackIds           las vías, ya pasadas por {@link TrackMapService#selection}, o {@code null}.
     * @return el KML de esa selección. Sin ningún poste situado es un documento sin vías: las
     *         pantallas no lo ofrecen entonces, pero pedirlo no es un error.
     */
    @Transactional(readOnly = true)
    public KmlFile export(Long executionPackageId, List<Long> trackIds) {
        TrackMapDTO map = trackMapService.getMap(executionPackageId, trackIds);
        boolean allTracks = trackIds == null;
        Collection<Long> ids = allTracks ? NO_TRACK : trackIds;

        Map<Long, ProfileMapDetail> details = new HashMap<>();
        Map<Long, List<String>> sectionings = new HashMap<>();
        Map<Long, List<CantileverOnMap>> cantilevers = new HashMap<>();
        if (map.located() != null && map.located() > 0) {
            for (ProfileMapDetail detail : profileRepository.findDetailsForMap(executionPackageId, allTracks, ids)) {
                details.put(detail.id(), detail);
            }
            for (ProfileSectioningOnMap row : profileRepository.findSectioningsForMap(executionPackageId, allTracks, ids)) {
                sectionings.computeIfAbsent(row.profileId(), id -> new ArrayList<>()).add(row.code());
            }
            for (CantileverOnMap row : cantileverRepository.findForMap(executionPackageId, allTracks, ids)) {
                cantilevers.computeIfAbsent(row.profileId(), id -> new ArrayList<>()).add(row);
            }
        }

        String packageName = executionPackageId == null ? null : map.tracks().stream()
                .map(TrackLine::executionPackageName).filter(Objects::nonNull).findFirst().orElse(null);
        String title = packageName == null ? "Catenaria" : "Catenaria · " + packageName;
        try {
            return new KmlFile(fileName(packageName), write(map, title, details, sectionings, cantilevers));
        } catch (XMLStreamException e) {
            throw new IllegalStateException("No se ha podido escribir el KML del mapa", e);
        }
    }

    private static byte[] write(TrackMapDTO map, String title, Map<Long, ProfileMapDetail> details,
                                Map<Long, List<String>> sectionings,
                                Map<Long, List<CantileverOnMap>> cantilevers) throws XMLStreamException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(bytes, StandardCharsets.UTF_8.name());
        xml.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
        xml.writeStartElement("kml");
        xml.writeDefaultNamespace(KML_NAMESPACE);
        xml.writeStartElement("Document");
        text(xml, "name", title);
        text(xml, "description", "%d vias · %d de %d postes situados".formatted(
                map.tracks().size(), map.located(), map.profiles()));

        List<TrackLine> located = map.tracks().stream().filter(track -> !track.poles().isEmpty()).toList();
        for (int i = 0; i < map.tracks().size(); i++) {
            TrackLine track = map.tracks().get(i);
            if (!track.poles().isEmpty()) {
                style(xml, trackStyle(track), TRACK_PALETTE.get(i % TRACK_PALETTE.size()), POLE_ICON, "0.5");
            }
        }
        if (!map.accessPoints().isEmpty()) {
            style(xml, "acceso", ACCESS_POINT_COLOR, ACCESS_POINT_ICON, "0.8");
        }

        for (TrackLine track : located) {
            xml.writeStartElement("Folder");
            text(xml, "name", track.name());
            text(xml, "description", "%d de %d postes situados".formatted(track.located(), track.profiles()));
            line(xml, track);
            xml.writeStartElement("Folder");
            text(xml, "name", "Postes");
            for (Pole pole : track.poles()) {
                pole(xml, track, pole, details.get(pole.id()), sectionings.get(pole.id()), cantilevers.get(pole.id()));
            }
            xml.writeEndElement();
            xml.writeEndElement();
        }
        if (!map.accessPoints().isEmpty()) {
            xml.writeStartElement("Folder");
            text(xml, "name", "Accesos a via");
            for (AccessPointMark point : map.accessPoints()) {
                accessPoint(xml, point);
            }
            xml.writeEndElement();
        }

        xml.writeEndElement();
        xml.writeEndElement();
        xml.writeEndDocument();
        xml.close();
        return bytes.toByteArray();
    }

    /** La línea de una vía: un tramo por cada tirada de postes que el mapa une ({@code joinsPrevious}). */
    private static void line(XMLStreamWriter xml, TrackLine track) throws XMLStreamException {
        List<List<Pole>> stretches = new ArrayList<>();
        for (Pole pole : track.poles()) {
            if (stretches.isEmpty() || !Boolean.TRUE.equals(pole.joinsPrevious())) {
                stretches.add(new ArrayList<>());
            }
            stretches.getLast().add(pole);
        }
        stretches.removeIf(stretch -> stretch.size() < 2);
        if (stretches.isEmpty()) {
            return;
        }
        xml.writeStartElement("Placemark");
        text(xml, "name", track.name());
        text(xml, "styleUrl", "#" + trackStyle(track));
        xml.writeStartElement("MultiGeometry");
        for (List<Pole> stretch : stretches) {
            xml.writeStartElement("LineString");
            text(xml, "tessellate", "1");
            text(xml, "coordinates", stretch.stream()
                    .map(pole -> coordinates(pole.longitude(), pole.latitude()))
                    .collect(Collectors.joining(" ")));
            xml.writeEndElement();
        }
        xml.writeEndElement();
        xml.writeEndElement();
    }

    private static void pole(XMLStreamWriter xml, TrackLine track, Pole pole, ProfileMapDetail detail,
                             List<String> sectionings, List<CantileverOnMap> cantilevers) throws XMLStreamException {
        xml.writeStartElement("Placemark");
        text(xml, "name", pole.code());
        text(xml, "styleUrl", "#" + trackStyle(track));
        xml.writeStartElement("ExtendedData");
        data(xml, "KP", kp(pole.kp()));
        data(xml, "Via", track.name());
        data(xml, "Paquete", track.executionPackageName());
        data(xml, "Tipo de poste", pole.poleType());
        if (detail != null) {
            data(xml, "Tipo de soporte", detail.supportType());
            data(xml, "Cimentacion", detail.foundation());
            data(xml, "Vano (m)", plain(detail.span()));
        }
        if (sectionings != null) {
            data(xml, "Seccionamientos", String.join(", ", sectionings));
        }
        if (cantilevers != null) {
            data(xml, "Mensulas", each(cantilevers, CantileverOnMap::cantileverType));
            data(xml, "Altura del hilo (m)", each(cantilevers, row -> plain(row.cwHeight())));
            data(xml, "Altura del sistema (m)", each(cantilevers, row -> plain(row.catenaryHeight())));
            data(xml, "Descentramiento (cm)", each(cantilevers, row -> plain(row.stagger())));
        }
        data(xml, "Estado", Boolean.FALSE.equals(pole.enabled()) ? "Desactivado" : "Activo");
        data(xml, "Latitud", number(pole.latitude()));
        data(xml, "Longitud", number(pole.longitude()));
        xml.writeEndElement();
        point(xml, pole.longitude(), pole.latitude());
        xml.writeEndElement();
    }

    private static void accessPoint(XMLStreamWriter xml, AccessPointMark point) throws XMLStreamException {
        xml.writeStartElement("Placemark");
        text(xml, "name", point.name());
        text(xml, "styleUrl", "#acceso");
        xml.writeStartElement("ExtendedData");
        data(xml, "Tipo", point.kind());
        data(xml, "Via", point.trackName());
        data(xml, "KP", kp(point.kp()));
        data(xml, "Estado", Boolean.FALSE.equals(point.enabled()) ? "Desactivado" : "Activo");
        data(xml, "Latitud", number(point.latitude()));
        data(xml, "Longitud", number(point.longitude()));
        xml.writeEndElement();
        point(xml, point.longitude(), point.latitude());
        xml.writeEndElement();
    }

    /** El estilo de una vía: el de su línea y el de los puntos de sus postes, con su color. */
    private static void style(XMLStreamWriter xml, String id, String colour, String icon, String scale)
            throws XMLStreamException {
        xml.writeStartElement("Style");
        xml.writeAttribute("id", id);
        xml.writeStartElement("LineStyle");
        text(xml, "color", kmlColour(colour));
        text(xml, "width", "3");
        xml.writeEndElement();
        xml.writeStartElement("IconStyle");
        text(xml, "color", kmlColour(colour));
        text(xml, "scale", scale);
        xml.writeStartElement("Icon");
        text(xml, "href", icon);
        xml.writeEndElement();
        xml.writeEndElement();
        xml.writeStartElement("LabelStyle");
        text(xml, "scale", "0.7");
        xml.writeEndElement();
        xml.writeEndElement();
    }

    private static String trackStyle(TrackLine track) {
        return "via-" + track.id();
    }

    private static void point(XMLStreamWriter xml, Double longitude, Double latitude) throws XMLStreamException {
        xml.writeStartElement("Point");
        text(xml, "coordinates", coordinates(longitude, latitude));
        xml.writeEndElement();
    }

    private static void text(XMLStreamWriter xml, String element, String value) throws XMLStreamException {
        xml.writeStartElement(element);
        xml.writeCharacters(value == null ? "" : clean(value));
        xml.writeEndElement();
    }

    /** Un dato de la ficha; lo que no tiene valor no se escribe. */
    private static void data(XMLStreamWriter xml, String name, String value) throws XMLStreamException {
        if (value == null || value.isBlank()) {
            return;
        }
        xml.writeStartElement("Data");
        xml.writeAttribute("name", name);
        text(xml, "value", value);
        xml.writeEndElement();
    }

    /** XML 1.0 no admite los caracteres de control (salvo tabulador y saltos): se quitan. */
    private static String clean(String value) {
        StringBuilder out = new StringBuilder(value.length());
        value.codePoints()
                .filter(c -> c == 0x9 || c == 0xA || c == 0xD || (c >= 0x20 && c <= 0xD7FF)
                        || (c >= 0xE000 && c <= 0xFFFD) || c >= 0x10000)
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    /** El valor de cada ménsula, en su orden, con una raya donde una no lo tiene; nada si ninguna lo tiene. */
    private static String each(List<CantileverOnMap> cantilevers, java.util.function.Function<CantileverOnMap, String> value) {
        List<String> values = cantilevers.stream().map(value).toList();
        if (values.stream().allMatch(Objects::isNull)) {
            return null;
        }
        return values.stream().map(v -> v == null ? "-" : v).collect(Collectors.joining(" / "));
    }

    /** KML escribe {@code longitud,latitud,altura}, en ese orden y con punto decimal. */
    private static String coordinates(Double longitude, Double latitude) {
        return number(longitude) + "," + number(latitude) + ",0";
    }

    /** Sin notación científica: {@code 1.0E-5} no es una coordenada para Google Earth. */
    private static String number(Double value) {
        return value == null ? null : BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    /** {@code #rrggbb} como lo quiere KML: {@code aabbggrr}, opaco. */
    static String kmlColour(String hex) {
        return "ff" + hex.substring(5, 7) + hex.substring(3, 5) + hex.substring(1, 3);
    }

    /**
     * Un KP en metros como se dice en la obra, kilómetro + metros ({@code "17525.000"} es
     * {@code 17+525}; {@code "-77.96"}, {@code -0+077.96}), como en las dos aplicaciones. Lo que no
     * es un número sale tal cual.
     */
    static String kp(String metres) {
        if (metres == null || metres.isBlank()) {
            return null;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(metres.trim());
        } catch (NumberFormatException e) {
            return metres;
        }
        BigDecimal absolute = value.abs();
        BigDecimal kilometres = absolute.divideToIntegralValue(BigDecimal.valueOf(1000));
        BigDecimal rest = absolute.subtract(kilometres.multiply(BigDecimal.valueOf(1000)))
                .setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
        String[] parts = rest.toPlainString().split("\\.");
        String whole = "0".repeat(Math.max(0, 3 - parts[0].length())) + parts[0];
        return (value.signum() < 0 ? "-" : "") + kilometres.toBigInteger() + "+" + whole
                + (parts.length > 1 ? "." + parts[1] : "");
    }

    /** {@code catenaria-ep-rubi-casa-da-musica-santo-ovidio.kml}; sin paquete, {@code catenaria.kml}. */
    static String fileName(String packageName) {
        if (packageName == null) {
            return "catenaria.kml";
        }
        String slug = Normalizer.normalize(packageName, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "catenaria.kml" : "catenaria-" + slug + ".kml";
    }
}
