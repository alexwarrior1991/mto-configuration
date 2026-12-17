package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter;

/**
 * Filtros de {@code POST /stations/filter}, combinados con AND. Los textos en blanco no filtran, y
 * {@code executionPackageId} solo si viene.
 */
public record StationFilter(
        String name,
        String executionPackageName,
        String trackName,
        /** El codigo, el nombre completo, el paquete o una via contienen el texto. */
        String searchText,
        /**
         * Las del paquete, por su id. El nombre ({@code executionPackageName}) se compara con
         * «contiene», y con el EP1 salian tambien las del EP11, el EP14 y el EP15.
         */
        Long executionPackageId
) {
    public StationFilter {
        if (name == null) name = "";
        if (executionPackageName == null) executionPackageName = "";
        if (trackName == null) trackName = "";
        if (searchText == null) searchText = "";
    }
}
