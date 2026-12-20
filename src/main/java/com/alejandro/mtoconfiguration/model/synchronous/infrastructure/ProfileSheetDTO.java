package com.alejandro.mtoconfiguration.model.synchronous.infrastructure;

/**
 * La ficha de un perfil ({@code GET /profiles/{id}/sheet}): el perfil con la forma de su detalle,
 * su puesto en el orden fisico de su via ({@code position} de {@code count}, desde 1) y el perfil
 * anterior y el siguiente, o {@code null} en los extremos. Solo de salida.
 *
 * <p>Un perfil sin via es el unico de su lista: 1 de 1, sin vecinos.
 */
public record ProfileSheetDTO(
        ProfileDTO profile,
        int position,
        int count,
        Neighbour previous,
        Neighbour next
) {

    /** Lo justo para nombrar al vecino y pedir su ficha. {@code kp} es texto, como en el perfil. */
    public record Neighbour(Long id, String profileId, String kp) {
    }
}
