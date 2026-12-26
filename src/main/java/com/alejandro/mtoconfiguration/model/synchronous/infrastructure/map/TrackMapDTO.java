package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * El mapa cartográfico de la catenaria: los postes que tienen coordenadas, vía a vía.
 *
 * <p>Es la respuesta de {@code GET /tracks/map} (README_API.md §6, «El mapa de la catenaria») y a la vez lo que se guarda en
 * Redis, así que su forma obedece a las dos cosas, como la del esquema de vía
 * ({@code TrackSchematicDTO}):
 * <ul>
 *   <li>Solo lo que un mapa enseña de cada poste: su código, su KP, dónde está y su tipo. Lo demás se
 *       pide a la ficha del perfil por su {@code id}.</li>
 *   <li>Sin {@code BigDecimal}, que la caché no sabe releer: el KP viaja como texto plano
 *       ({@code "17525.000"}), como en el esquema, y la latitud y la longitud, como números
 *       ({@code Double}; con seis decimales no pierden nada).</li>
 *   <li>Listas siempre mutables ({@code ArrayList}), y lo que va a {@code null} no viaja
 *       ({@code NON_NULL}).</li>
 * </ul>
 *
 * @param profiles     perfiles sin borrar de las vías de la respuesta: la suma de los de cada vía.
 * @param located      cuántos de ellos tienen coordenadas.
 * @param tracks       las vías del filtro con algún perfil sin borrar, por paquete y por nombre.
 * @param accessPoints los puntos de acceso a vía del mismo filtro que tienen coordenadas.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrackMapDTO(
        Integer profiles,
        Integer located,
        List<TrackLine> tracks,
        List<AccessPointMark> accessPoints
) {

    /**
     * Una vía en el mapa. {@code profiles} son sus perfiles sin borrar y {@code located}, los que
     * tienen coordenadas; {@code poles} trae solo esos, en el orden físico de la vía. Una vía sin
     * ninguno situado viene con {@code poles} vacío: la pantalla dice cuáles faltan.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TrackLine(
            Long id,
            String name,
            Boolean enabled,
            Long executionPackageId,
            String executionPackageName,
            Integer profiles,
            Integer located,
            List<Pole> poles
    ) {
    }

    /**
     * Un poste situado.
     *
     * @param code          el identificador del perfil ({@code profileId}), como en las listas y el esquema.
     * @param kp            en metros, como texto plano.
     * @param poleType      el código de su tipo de poste, o no viaja.
     * @param enabled       el de su vía: un perfil no tiene uno propio, y es el mismo {@code enabled}
     *                      que lleva su evento de datos maestros.
     * @param index         su puesto (desde 0) entre <b>todos</b> los perfiles sin borrar de su vía en
     *                      el orden físico: dos postes situados con 4 y 6 tienen entre medias uno sin
     *                      coordenadas.
     * @param joinsPrevious si la línea de la catenaria lo une con el anterior de {@code poles}:
     *                      {@code false} en el primero y cuando entre los dos hay más de 1.500 m en
     *                      línea recta ({@code TrackMapService.JOIN_LIMIT_METRES}).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Pole(
            Long id,
            String code,
            String kp,
            Double latitude,
            Double longitude,
            String poleType,
            Boolean enabled,
            Integer index,
            Boolean joinsPrevious
    ) {
    }

    /** Un punto de acceso a vía con coordenadas. {@code kind} es la cadena del maestro. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AccessPointMark(
            Long id,
            String name,
            String kind,
            Long trackId,
            String trackName,
            String kp,
            Double latitude,
            Double longitude,
            Boolean enabled
    ) {
    }
}
