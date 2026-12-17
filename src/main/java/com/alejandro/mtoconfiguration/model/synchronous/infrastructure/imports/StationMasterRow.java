package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports;

/**
 * Una fila de la hoja STATIONS. La clave natural es {@code (paquete, nombre)}.
 *
 * @param fullName el nombre completo (columna {@code NOMBRE_COMPLETO}, {@code V34}): {@code null} si
 *                 la hoja no trae la columna (un maestro anterior), que deja el guardado como esta; en
 *                 blanco si la trae vacia, que lo quita
 */
public record StationMasterRow(String executionPackage, String name, String fullName, int sourceRow) {
}
