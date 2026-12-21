package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter;

import com.alejandro.mtoconfiguration.enums.infrastructure.SectionInsulatorInstallationType;

/**
 * Filtros de {@code POST /section-insulators/filter}, combinados con AND. Los textos en blanco no filtran; los demás,
 * solo si vienen.
 *
 * <p>{@code executionPackageId} elige por id (por el nombre sería «contiene», y el EP1 traería los del EP11): los
 * aisladores de ese paquete, que son los de sus estaciones y los de sus vías. Uno que conecta con una vía de otro
 * paquete es del de su vía, no del de la conectada.
 */
public record SectionInsulatorFilter(
        String name,
        String stationName,
        String trackName,
        String switchCode,
        SectionInsulatorInstallationType installationType,
        String searchText,
        /** {@code true} o {@code false} filtran por ese estado; ausente ({@code null}) no filtra. */
        Boolean enabled,
        /** Los de ese paquete, por su id. */
        Long executionPackageId
) {
    public SectionInsulatorFilter {
        if (name == null) name = "";
        if (stationName == null) stationName = "";
        if (trackName == null) trackName = "";
        if (switchCode == null) switchCode = "";
        if (searchText == null) searchText = "";
    }
}
