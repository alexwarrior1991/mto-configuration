package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter;

import com.alejandro.mtoconfiguration.enums.infrastructure.TrackAccessPointKind;
import com.alejandro.mtoconfiguration.enums.infrastructure.TrackAccessPointSide;

/**
 * Filtros de {@code POST /track-access-points/filter}, combinados con AND. Los textos en blanco no
 * filtran; los demás, solo si vienen ({@code null} no filtra, {@code false} sí).
 *
 * <p>{@code trackId} y {@code executionPackageId} eligen por id: los accesos de esa vía, y los de las
 * vías de ese paquete, ninguno más (por el nombre sería "contiene", y el EP1 traería los del EP11),
 * como en perfiles, estaciones y vías.
 */
public record TrackAccessPointFilter(
        String name,
        /** Los de esa vía, por su id. */
        Long trackId,
        String trackName,
        String stationName,
        TrackAccessPointKind kind,
        TrackAccessPointSide side,
        Boolean roadRailAccess,
        /** El nombre, la vía o la estación contienen el texto. */
        String searchText,
        Boolean enabled,
        /** Los de las vías de ese paquete, por su id. */
        Long executionPackageId
) {
    public TrackAccessPointFilter {
        if (name == null) name = "";
        if (trackName == null) trackName = "";
        if (stationName == null) stationName = "";
        if (searchText == null) searchText = "";
    }
}
