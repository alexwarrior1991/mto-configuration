package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter;

/**
 * El filtro de {@code POST /tracks/filter}. Lo que no viene ({@code null}, o el texto vacío) no
 * filtra.
 *
 * <p>{@code executionPackageId} y {@code stationId} eligen por id: las vías de ese paquete, y las que
 * pasan por esa estación (por su nombre serían «contiene», y el EP1 traería las del EP11).
 * {@code hasProfiles} separa las vías que tienen algún perfil vivo de las que no tienen ninguno.</p>
 */
public record TrackFilter(
        String name,
        String executionPackageName,
        String stationName,
        String searchText,
        /** {@code true} o {@code false} filtran por ese estado; ausente ({@code null}) no filtra. */
        Boolean enabled,
        Long executionPackageId,
        Long stationId,
        /** {@code true}: las que tienen algún perfil sin borrar; {@code false}: las que no tienen ninguno. */
        Boolean hasProfiles
) {
    public TrackFilter {
        if (name == null) name = "";
        if (executionPackageName == null) executionPackageName = "";
        if (stationName == null) stationName = "";
        if (searchText == null) searchText = "";
    }
}
