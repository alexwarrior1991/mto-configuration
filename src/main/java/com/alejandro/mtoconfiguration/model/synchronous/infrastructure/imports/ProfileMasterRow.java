package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports;

import java.math.BigDecimal;

/**
 * Una fila de la hoja PROFILES. La clave natural es {@code (via, profileId, kp)}.
 *
 * @param kp           viaja como texto porque asi lo declara {@code ProfileDTO}: la
 *                     validacion de formato vive en {@code ProfileValidator} y se quiere
 *                     ejecutar tal cual. Desde V18 forma parte de la clave natural: una via
 *                     con dos tramos concatenados repite el identificador de perfil, y el KP
 *                     es lo que distingue un mastil del otro.
 * @param orderInTrack posicion 1..N a lo largo de la via, en el orden del origen. Es lo que
 *                     ordena los perfiles desde V18, porque con dos tramos concatenados el KP
 *                     ya no vale: el segundo reinicia la kilometracion.
 * @param span         vano <b>hasta el perfil siguiente</b>, en metros.
 * @param latitude     latitud del poste en grados decimales (WGS 84), columna {@code LATITUDE}
 *                     (V36). {@code null} si la celda va vacia o el maestro no trae la columna:
 *                     entonces la fila no dice nada de las coordenadas, y el importador conserva
 *                     las que el perfil tuviera (ver {@code InfrastructureUpsertService.upsertProfile}).
 * @param longitude    longitud, columna {@code LONGITUDE}; va con la latitud.
 */
public record ProfileMasterRow(
        String executionPackage,
        String track,
        String profileId,
        String kp,
        Integer orderInTrack,
        String profileStatus,
        ProfileLovCodes lov,
        BigDecimal span,
        BigDecimal heightCantileverSupport,
        BigDecimal poleGaugeLocation,
        BigDecimal railPoleDistance,
        BigDecimal latitude,
        BigDecimal longitude,
        boolean enabled,
        int sourceRow
) {

    /**
     * Una coordenada escrita que no es un numero. No es un nulo, que seria "la fila no dice nada" y dejaria
     * las coordenadas que el perfil tuviera: quien carga la fila la rechaza. Esta ademas fuera de rango,
     * asi que tampoco pasaria el validador.
     */
    public static final BigDecimal UNREADABLE_COORDINATE = new BigDecimal("999");

    /** Una fila sin coordenadas: la de un maestro anterior a V36, o la de un poste sin situar. */
    public ProfileMasterRow(String executionPackage, String track, String profileId, String kp,
                            Integer orderInTrack, String profileStatus, ProfileLovCodes lov, BigDecimal span,
                            BigDecimal heightCantileverSupport, BigDecimal poleGaugeLocation,
                            BigDecimal railPoleDistance, boolean enabled, int sourceRow) {
        this(executionPackage, track, profileId, kp, orderInTrack, profileStatus, lov, span,
                heightCantileverSupport, poleGaugeLocation, railPoleDistance, null, null, enabled, sourceRow);
    }
}
