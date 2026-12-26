package com.alejandro.mtoconfiguration.model.synchronous.infrastructure;


import com.alejandro.mtoconfiguration.model.commons.BaseDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
public class ProfileDTO extends BaseDTO {

    private String profileId;
    private String kp;

    /**
     * Posicion del perfil a lo largo de la via, 1..N. Opcional: solo la trae la importacion,
     * que es la unica que conoce el orden del origen. Ver {@code Profile.orderInTrack}.
     */
    private Integer orderInTrack;

    /** Vano hasta el perfil siguiente, en metros. */
    private BigDecimal span;
    /** Altura del soporte de ménsula, en milímetros. */
    private BigDecimal heightCantileverSupport;
    /** Distancia horizontal del eje de la vía a la cara del poste, en milímetros. */
    private BigDecimal poleGaugeLocation;
    /**
     * Desnivel entre la cabeza del carril y la base del soporte, en milímetros, con signo: positivo
     * con la base por debajo del carril (un mástil), negativo por encima (un soporte de túnel). No
     * dice el lado de la vía. Ver {@code Profile.getRailPoleDistance()}.
     */
    private BigDecimal railPoleDistance;

    /**
     * Coordenadas del poste en grados decimales (WGS 84), como números, igual que las del punto de
     * acceso a la vía ({@code TrackAccessPointDTO}). Opcionales, pero las dos o ninguna (V36): es lo
     * que lo sitúa en el mapa ({@code GET /tracks/map}). Como todo el perfil, el {@code PUT} las
     * sustituye: sin ellas (o a {@code null}) el poste se queda sin situar.
     */
    private BigDecimal latitude;
    private BigDecimal longitude;

    private Long trackId;
    /**
     * Los seccionadores que cuelgan del perfil, por nombre (V29: casi siempre uno, a veces dos),
     * <b>solo de salida</b>. Al escribir se ignoran: el vinculo y los datos son de cada seccionador,
     * y se cambian con su propio recurso y su {@code profileId} (README_API.md §4).
     */
    private List<DisconnectorDTO> disconnectors = new ArrayList<>();
    /**
     * El primero de {@code disconnectors}, o {@code null}: lo que habia antes de V29, para quien lo
     * lea todavia. Tambien solo de salida.
     */
    private DisconnectorDTO disconnector;
    private List<CantileverDTO> cantilevers = new ArrayList<>();

    /** Anclajes del perfil: <b>varios</b>. Ver {@code sectionings}: mismo motivo. */
    private List<AnchorageDTO> anchorages;
    private AnchorageFoundationDTO anchorageFoundation;
    private FoundationDTO foundation;
    private PoleTypeDTO poleType;
    private PortalDTO portal;
    private ProfileStatusDTO profileStatus;
    private ReturnSupportDTO returnSupport;
    /**
     * Seccionamientos del perfil: <b>varios</b>. Un perfil de estacion puede llevar 'A/S' y
     * 'P50' a la vez, y antes solo cabia uno.
     */
    private List<SectioningDTO> sectionings;
    /** Columna {@code Sectioning Feeding} del origen; usa el catálogo DisconnectorFunction. */
    /**
     * Aparatos de seccionamiento y alimentacion: <b>varios</b>. 'Disc SECT-I' es un
     * disconnector mas un aislador de seccion. Usa el catalogo DisconnectorFunction.
     */
    private List<DisconnectorFunctionDTO> sectioningFeedings;
    /**
     * Columna {@code Supports} del origen: la pieza que sujeta la catenaria en el poste.
     * Uno solo, no una lista — el origen no escribe dos en la misma celda.
     */
    private SupportTypeDTO supportType;
    /**
     * Configuracion de montaje de la catenaria en el apoyo ({@code C.F.21}, {@code C.C.2}).
     * Opcional y una sola; hoy solo la trae el sinoptico de RUBI.
     */
    private AssemblyConfigurationDTO assemblyConfiguration;
}
