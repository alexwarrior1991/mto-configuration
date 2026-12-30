package com.alejandro.mtoconfiguration.enums.jobs;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Que se republica en un trabajo de tipo {@link JobType#MASTER_DATA_REPUBLISH}.
 *
 * <p>Siete de las nueve entidades de datos maestros: los paquetes, las estaciones y las vias, de las
 * que mantenimiento guarda el nombre; las tres que materializa como activos de catenaria; y los
 * puntos de acceso a la via, que materializa {@code mto-resources}. Las otras dos —mensula y brazo—
 * se publican igual cuando cambian, pero ningun consumidor las necesita de golpe y republicarlas
 * seria escribir decenas de miles de filas de outbox para que alguien las ignore.</p>
 *
 * <p>El valor que viaja en la peticion es el <b>mismo nombre logico que lleva el evento</b>
 * ({@code @PublishMasterDataEvent}): asi quien lee la cola y quien lanza el republicado hablan el
 * mismo idioma, en vez de tener que traducir {@code SECTION_INSULATOR} a {@code section-insulator}
 * mentalmente.</p>
 */
public enum MasterDataRepublishTarget {

    /** Paquetes de ejecucion: pocos, siempre todos. */
    EXECUTION_PACKAGE("execution-package", Scope.NONE),

    /** Estaciones, siempre todas. */
    STATION("station", Scope.NONE),

    /** Vias, siempre todas. */
    TRACK("track", Scope.NONE),

    PROFILE("profile", Scope.TRACK),

    DISCONNECTOR("disconnector", Scope.STATION),

    SECTION_INSULATOR("section-insulator", Scope.STATION),

    /** Puntos de acceso a la via (V28). */
    TRACK_ACCESS_POINT("track-access-point", Scope.TRACK),

    /** Todos, enteros. No admite filtros: ver {@code MasterDataRepublishJobService}. */
    ALL("all", Scope.NONE);

    /** Por que se puede acotar un tipo. */
    public enum Scope {
        NONE,
        TRACK,
        STATION
    }

    private final String parameter;
    private final Scope scope;

    MasterDataRepublishTarget(String parameter, Scope scope) {
        this.parameter = parameter;
        this.scope = scope;
    }

    /** Valor tal y como viaja en el parametro {@code entity} de la peticion. */
    public String getParameter() {
        return parameter;
    }

    public Scope getScope() {
        return scope;
    }

    /** De los dos filtros de la peticion, el que acota este tipo; nulo si no admite ninguno. */
    public Long filterOf(Long trackId, Long stationId) {
        return switch (scope) {
            case TRACK -> trackId;
            case STATION -> stationId;
            case NONE -> null;
        };
    }

    /**
     * Tipos concretos que recorre esta seleccion, en orden estable: primero los que nombran a los demas (paquete,
     * estacion y via), para que al consumidor le lleguen antes que lo que cuelga de ellos.
     */
    public List<MasterDataRepublishTarget> expand() {
        return this == ALL
                ? List.of(EXECUTION_PACKAGE, STATION, TRACK, PROFILE, DISCONNECTOR, SECTION_INSULATOR, TRACK_ACCESS_POINT)
                : List.of(this);
    }

    /**
     * Resuelve el parametro de la peticion, sin distinguir mayusculas.
     *
     * <p>Devuelve {@code null} ante un valor desconocido en lugar de lanzar: quien llama es el
     * servicio, que convierte el fallo en una {@code ValidationException} con el resto de las
     * comprobaciones de parametros y asi el cliente recibe UN solo 400 con todos los problemas,
     * no el primero que se encontro.</p>
     */
    public static MasterDataRepublishTarget fromParameter(String value) {
        if (value == null) {
            return null;
        }

        String normalized = value.trim().toLowerCase();

        return Arrays.stream(values())
                .filter(target -> target.parameter.equals(normalized))
                .findFirst()
                .orElse(null);
    }

    /** Valores admitidos, para el mensaje de error y la documentacion del endpoint. */
    public static String admittedValues() {
        return Arrays.stream(values())
                .map(MasterDataRepublishTarget::getParameter)
                .collect(Collectors.joining(", "));
    }
}
