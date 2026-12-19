package com.alejandro.mtoconfiguration.model.synchronous.infrastructure.jobs;

import java.util.List;

/**
 * Lo que contiene un formato de la exportación de perfiles ({@code GET /profiles/jobs/export/formats}):
 * lo que las dos aplicaciones enseñan al elegirlo, para saber qué fichero va a salir antes de
 * lanzarlo.
 *
 * <p>Sale de la misma definicion que la cabecera del CSV ({@code ProfileExportService}), asi que las
 * columnas que dice son, en el mismo orden, las que escribe.
 *
 * @param name          el {@code mapperType} que se manda al exportar
 * @param title         su nombre para una persona
 * @param summary       para que sirve, en una frase
 * @param defaultFormat si es el que se usa cuando no se elige ninguno
 * @param columns       sus columnas, en el orden del fichero
 * @param fileType      el tipo de fichero
 * @param separator     el separador de columnas
 * @param encoding      la codificacion del texto
 * @param headerRow     si la primera linea lleva los nombres de las columnas
 * @param missingValue  lo que se escribe cuando el perfil no tiene ese dato
 * @param rowOrder      en que orden salen los perfiles
 * @param sample        las dos primeras lineas de un fichero de ejemplo, separadas por un salto de linea
 * @param notes         lo que conviene saber para abrirlo
 */
public record ProfileExportFormatResponse(
        String name,
        String title,
        String summary,
        boolean defaultFormat,
        List<Column> columns,
        String fileType,
        String separator,
        String encoding,
        boolean headerRow,
        String missingValue,
        String rowOrder,
        String sample,
        List<String> notes
) {

    /**
     * Una columna del fichero.
     *
     * @param name        su nombre en la cabecera
     * @param description qué lleva
     * @param example     un valor de ejemplo
     */
    public record Column(String name, String description, String example) {
    }
}
