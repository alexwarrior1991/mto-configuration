package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter;

/**
 * Filtros de {@code POST /disconnectors/filter}, combinados con AND. Los textos en blanco no filtran; los demás, solo si
 * vienen.
 *
 * <p>{@code executionPackageId} elige por id (por el nombre sería «contiene», y el EP1 traería los del EP11): los
 * seccionadores de ese paquete, que son los de sus estaciones, los de los postes de sus vías y los que dicen como suya
 * una de sus vías. Uno sin estación ni poste ni vía no es de ninguno.
 */
public record DisconnectorFilter(
        String name,
        String stationName,
        String functionName,
        String searchText,
        /** {@code true} o {@code false} filtran por ese estado; ausente ({@code null}) no filtra. */
        Boolean onLoad,
        /** Los de ese paquete, por su id. */
        Long executionPackageId
) {
    public DisconnectorFilter {
        if (name == null) name = "";
        if (stationName == null) stationName = "";
        if (functionName == null) functionName = "";
        if (searchText == null) searchText = "";
    }
}
