package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository.CantileverOnMap;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository.ProfileMapDetail;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository.ProfileSectioningOnMap;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackMapKmlService.KmlFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("El mapa de la catenaria como fichero KML")
class TrackMapKmlServiceTest {

    private static final String KML = "http://www.opengis.net/kml/2.2";

    @Mock
    private TrackMapService trackMapService;
    @Mock
    private ProfileRepository profileRepository;
    @Mock
    private CantileverRepository cantileverRepository;
    @InjectMocks
    private TrackMapKmlService service;

    private static TrackMapDTO.Pole poste(long id, String codigo, String kp, double latitud, double longitud,
                                         String tipo, boolean une) {
        return new TrackMapDTO.Pole(id, codigo, kp, latitud, longitud, tipo, true, 0, une);
    }

    /** Dos vías situadas (la segunda, desactivada y de un solo poste), una sin situar y un acceso. */
    private static TrackMapDTO mapa() {
        var via1 = new TrackMapDTO.TrackLine(7L, "TRACK 1", true, 4L, "EP RUBI Casa da Música - Santo Ovídio", 4, 4,
                new ArrayList<>(List.of(
                        poste(100, "3503CCA35", "197.860", 41.158144, -8.629245, "C860-A", false),
                        poste(101, "3503CCA37", "17525.000", 41.158001, -8.629123, null, true),
                        // La línea se corta aquí: otro tramo.
                        poste(102, "P <3> & \"co\"", "-77.960", 41.18, -8.63, null, false),
                        poste(103, "3503CCA41", "abc", 41.1805, -8.63, null, true))));
        var via2 = new TrackMapDTO.TrackLine(8L, "TRACK 2", false, 4L, "EP RUBI Casa da Música - Santo Ovídio", 3, 1,
                new ArrayList<>(List.of(new TrackMapDTO.Pole(200L, "3703CCA36", "2527.910", 41.139, 0.00001, null,
                        false, 0, false))));
        var sinSituar = new TrackMapDTO.TrackLine(9L, "TRACK 3", true, 4L, "EP RUBI Casa da Música - Santo Ovídio",
                12, 0, new ArrayList<>());
        var acceso = new TrackMapDTO.AccessPointMark(30L, "PN 2+500", "LEVEL_CROSSING", 7L, "TRACK 1", "2500.000",
                41.15, -8.62, true);
        return new TrackMapDTO(19, 5, new ArrayList<>(List.of(via1, via2, sinSituar)),
                new ArrayList<>(List.of(acceso)));
    }

    private static Document leer(KmlFile fichero) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(fichero.content()));
    }

    private static List<Element> hijos(Element padre, String nombre) {
        List<Element> hijos = new ArrayList<>();
        NodeList nodos = padre.getChildNodes();
        for (int i = 0; i < nodos.getLength(); i++) {
            if (nodos.item(i) instanceof Element hijo && nombre.equals(hijo.getLocalName())) {
                assertThat(hijo.getNamespaceURI()).isEqualTo(KML);
                hijos.add(hijo);
            }
        }
        return hijos;
    }

    private static Element hijo(Element padre, String nombre) {
        List<Element> hijos = hijos(padre, nombre);
        assertThat(hijos).as(nombre).hasSize(1);
        return hijos.getFirst();
    }

    private static String texto(Element padre, String nombre) {
        return hijo(padre, nombre).getTextContent();
    }

    /** La ficha de un punto: cada dato con su valor, en el orden del fichero. */
    private static Map<String, String> ficha(Element placemark) {
        Map<String, String> ficha = new LinkedHashMap<>();
        for (Element dato : hijos(hijo(placemark, "ExtendedData"), "Data")) {
            ficha.put(dato.getAttribute("name"), texto(dato, "value"));
        }
        return ficha;
    }

    @Test
    @DisplayName("una carpeta por via situada con su linea por tramos y un punto por poste con su ficha; los accesos, aparte")
    void elFichero() throws Exception {
        when(trackMapService.getMap(4L, null)).thenReturn(mapa());
        when(profileRepository.findDetailsForMap(4L, true, List.of(-1L))).thenReturn(List.of(
                new ProfileMapDetail(100L, new BigDecimal("52.500"), "S1", "M-2")));
        when(profileRepository.findSectioningsForMap(4L, true, List.of(-1L))).thenReturn(List.of(
                new ProfileSectioningOnMap(100L, "SM"), new ProfileSectioningOnMap(100L, "SLA")));
        when(cantileverRepository.findForMap(4L, true, List.of(-1L))).thenReturn(List.of(
                new CantileverOnMap(100L, "CS", new BigDecimal("5.300"), new BigDecimal("1.400"), new BigDecimal("20")),
                new CantileverOnMap(100L, null, new BigDecimal("5.250"), null, new BigDecimal("-20")),
                new CantileverOnMap(101L, null, null, null, null)));

        KmlFile fichero = service.export(4L, null);

        assertThat(fichero.fileName()).isEqualTo("catenaria-ep-rubi-casa-da-musica-santo-ovidio.kml");
        assertThat(new String(fichero.content(), StandardCharsets.UTF_8)).startsWith("<?xml version=\"1.0\"");
        Element documento = hijo(leer(fichero).getDocumentElement(), "Document");
        assertThat(leer(fichero).getDocumentElement().getLocalName()).isEqualTo("kml");
        assertThat(texto(documento, "name")).isEqualTo("Catenaria · EP RUBI Casa da Música - Santo Ovídio");
        assertThat(texto(documento, "description")).isEqualTo("3 vias · 5 de 19 postes situados");

        // Un estilo por via situada, con el color que tiene en el mapa (KML lo escribe aabbggrr), y el de los accesos.
        List<Element> estilos = hijos(documento, "Style");
        assertThat(estilos).extracting(estilo -> estilo.getAttribute("id")).containsExactly("via-7", "via-8", "acceso");
        assertThat(texto(hijo(estilos.get(0), "LineStyle"), "color")).isEqualTo("ff5c7f1b");
        assertThat(texto(hijo(estilos.get(1), "IconStyle"), "color")).isEqualTo("ffd67e1c");

        // La via sin ningun poste situado no tiene carpeta.
        List<Element> carpetas = hijos(documento, "Folder");
        assertThat(carpetas).extracting(carpeta -> texto(carpeta, "name"))
                .containsExactly("TRACK 1", "TRACK 2", "Accesos a via");

        Element via1 = carpetas.get(0);
        assertThat(texto(via1, "description")).isEqualTo("4 de 4 postes situados");
        Element linea = hijo(via1, "Placemark");
        assertThat(texto(linea, "styleUrl")).isEqualTo("#via-7");
        List<Element> tramos = hijos(hijo(linea, "MultiGeometry"), "LineString");
        // Longitud, latitud, altura: en ese orden. Dos tramos, cortados donde el mapa corta la linea.
        assertThat(tramos).extracting(tramo -> texto(tramo, "coordinates")).containsExactly(
                "-8.629245,41.158144,0 -8.629123,41.158001,0", "-8.63,41.18,0 -8.63,41.1805,0");

        List<Element> postes = hijos(hijo(via1, "Folder"), "Placemark");
        assertThat(postes).extracting(poste -> texto(poste, "name"))
                .containsExactly("3503CCA35", "3503CCA37", "P <3> & \"co\"", "3503CCA41");
        assertThat(texto(hijo(postes.get(0), "Point"), "coordinates")).isEqualTo("-8.629245,41.158144,0");
        assertThat(ficha(postes.get(0))).containsExactly(
                Map.entry("KP", "0+197.86"), Map.entry("Via", "TRACK 1"),
                Map.entry("Paquete", "EP RUBI Casa da Música - Santo Ovídio"), Map.entry("Tipo de poste", "C860-A"),
                Map.entry("Tipo de soporte", "S1"), Map.entry("Cimentacion", "M-2"), Map.entry("Vano (m)", "52.5"),
                Map.entry("Seccionamientos", "SM, SLA"), Map.entry("Mensulas", "CS / -"),
                Map.entry("Altura del hilo (m)", "5.3 / 5.25"), Map.entry("Altura del sistema (m)", "1.4 / -"),
                Map.entry("Descentramiento (cm)", "20 / -20"), Map.entry("Estado", "Activo"),
                Map.entry("Latitud", "41.158144"), Map.entry("Longitud", "-8.629245"));
        // Lo que no viene no se escribe: ni el tipo, ni los datos de una mensula que no dice nada.
        assertThat(ficha(postes.get(1))).containsOnlyKeys("KP", "Via", "Paquete", "Estado", "Latitud", "Longitud")
                .containsEntry("KP", "17+525");
        assertThat(ficha(postes.get(2))).containsEntry("KP", "-0+077.96");
        assertThat(ficha(postes.get(3))).containsEntry("KP", "abc");

        // Un solo poste no hace linea; el de una via desactivada lo dice, y su longitud no sale como 1.0E-5.
        Element via2 = carpetas.get(1);
        assertThat(hijos(via2, "Placemark")).isEmpty();
        Element solo = hijo(hijo(via2, "Folder"), "Placemark");
        assertThat(ficha(solo)).containsEntry("Estado", "Desactivado").containsEntry("Longitud", "0.00001");
        assertThat(texto(hijo(solo, "Point"), "coordinates")).isEqualTo("0.00001,41.139,0");

        Element acceso = hijo(carpetas.get(2), "Placemark");
        assertThat(texto(acceso, "name")).isEqualTo("PN 2+500");
        assertThat(texto(acceso, "styleUrl")).isEqualTo("#acceso");
        assertThat(ficha(acceso)).containsExactly(Map.entry("Tipo", "LEVEL_CROSSING"), Map.entry("Via", "TRACK 1"),
                Map.entry("KP", "2+500"), Map.entry("Estado", "Activo"), Map.entry("Latitud", "41.15"),
                Map.entry("Longitud", "-8.62"));
    }

    @Test
    @DisplayName("con unas vias pedidas, las consultas de detalle llevan esas vias; sin paquete, el fichero es catenaria.kml")
    void porVias() throws Exception {
        when(trackMapService.getMap(null, List.of(7L, 8L))).thenReturn(mapa());

        KmlFile fichero = service.export(null, List.of(7L, 8L));

        assertThat(fichero.fileName()).isEqualTo("catenaria.kml");
        assertThat(texto(hijo(leer(fichero).getDocumentElement(), "Document"), "name")).isEqualTo("Catenaria");
        org.mockito.Mockito.verify(profileRepository).findDetailsForMap(null, false, List.of(7L, 8L));
        org.mockito.Mockito.verify(profileRepository).findSectioningsForMap(null, false, List.of(7L, 8L));
        org.mockito.Mockito.verify(cantileverRepository).findForMap(null, false, List.of(7L, 8L));
    }

    @Test
    @DisplayName("sin ningun poste situado es un documento sin vias, y no se consulta nada mas")
    void sinPostes() throws Exception {
        var sinSituar = new TrackMapDTO.TrackLine(9L, "TRACK 3", true, 4L, "EP4", 12, 0, new ArrayList<>());
        when(trackMapService.getMap(4L, null)).thenReturn(
                new TrackMapDTO(12, 0, new ArrayList<>(List.of(sinSituar)), new ArrayList<>()));

        KmlFile fichero = service.export(4L, null);

        Element documento = hijo(leer(fichero).getDocumentElement(), "Document");
        assertThat(texto(documento, "description")).isEqualTo("1 vias · 0 de 12 postes situados");
        assertThat(hijos(documento, "Folder")).isEmpty();
        assertThat(hijos(documento, "Style")).isEmpty();
        assertThat(fichero.fileName()).isEqualTo("catenaria-ep4.kml");
        verifyNoInteractions(profileRepository, cantileverRepository);
    }

    @Test
    @DisplayName("el nombre del fichero no lleva tildes, espacios ni simbolos; el KP se dice en km+m")
    void nombresYKp() {
        assertThat(TrackMapKmlService.fileName("EP 11 / Tel-Aviv «Norte»")).isEqualTo("catenaria-ep-11-tel-aviv-norte.kml");
        assertThat(TrackMapKmlService.fileName("···")).isEqualTo("catenaria.kml");
        assertThat(TrackMapKmlService.fileName(null)).isEqualTo("catenaria.kml");
        assertThat(TrackMapKmlService.kp("110176.000")).isEqualTo("110+176");
        assertThat(TrackMapKmlService.kp("5.5")).isEqualTo("0+005.5");
        assertThat(TrackMapKmlService.kp("0")).isEqualTo("0+000");
        assertThat(TrackMapKmlService.kp(null)).isNull();
        assertThat(TrackMapKmlService.kmlColour("#1b7f5c")).isEqualTo("ff5c7f1b");
    }
}
