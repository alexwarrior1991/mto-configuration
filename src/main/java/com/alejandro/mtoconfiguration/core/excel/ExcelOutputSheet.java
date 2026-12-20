package com.alejandro.mtoconfiguration.core.excel;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Una hoja que {@link ExcelWriter} va a escribir: sus filas en orden, el ancho de cada columna (en
 * caracteres), cuantas filas se quedan fijas arriba al desplazarse y la ayuda de cada columna de
 * datos.
 *
 * <p>Es el espejo de escritura de {@link ExcelSheet}: un modelo sin Apache POI, para que quien arma
 * un fichero (una plantilla de importacion) no tenga que conocerlo.
 *
 * @param name         nombre de la pestaña
 * @param rows         filas, de la primera a la ultima
 * @param columnWidths ancho de cada columna en caracteres; tambien dice cuantas columnas ocupa una
 *                     fila que abarca todo el ancho (un titulo, un parrafo)
 * @param frozenRows   filas que se quedan fijas arriba (la cabecera de una hoja de datos)
 * @param guides       la ayuda que Excel enseña al elegir una celda de una columna, y sus valores
 *                     admitidos si los tiene
 * @param highlighted  si la pestaña va pintada con el color de la aplicacion
 */
public record ExcelOutputSheet(String name, List<Row> rows, List<Integer> columnWidths, int frozenRows,
                               List<ColumnGuide> guides, boolean highlighted) {

    public ExcelOutputSheet {
        Objects.requireNonNull(name, "name");
        rows = List.copyOf(rows);
        columnWidths = List.copyOf(columnWidths);
        guides = List.copyOf(guides);
        if (columnWidths.isEmpty()) {
            throw new IllegalArgumentException("La hoja " + name + " no tiene columnas");
        }
    }

    /** Cuantas columnas ocupa una fila de todo el ancho. */
    public int width() {
        return columnWidths.size();
    }

    /** Como se pinta una fila. */
    public enum RowStyle {
        /** El titulo de la hoja: grande, en el verde oscuro de la aplicacion, de todo el ancho. */
        TITLE,
        /** El comienzo de un apartado: blanco sobre verde, de todo el ancho. */
        SECTION,
        /** Un texto de todo el ancho, que se parte en lineas. */
        PARAGRAPH,
        /** Una nota de todo el ancho, en gris y cursiva. */
        NOTE,
        /** Los nombres de las columnas de una tabla: blanco sobre verde, con borde. */
        HEADER,
        /** Una fila de una tabla, con borde y partida en lineas. */
        DATA,
        /** Una fila vacia, para separar. */
        BLANK
    }

    /**
     * Una fila.
     *
     * @param style       como se pinta
     * @param cells       el texto de cada celda; una fila de todo el ancho lleva solo la primera
     * @param emphasized  las celdas que se resaltan: en una cabecera, las columnas obligatorias (en
     *                    el verde mas oscuro); en una fila de datos, en negrita
     */
    public record Row(RowStyle style, List<String> cells, Set<Integer> emphasized) {

        public Row {
            Objects.requireNonNull(style, "style");
            cells = cells.stream().map(cell -> cell == null ? "" : cell).toList();
            emphasized = Set.copyOf(emphasized);
        }

        public static Row of(RowStyle style, String... cells) {
            return new Row(style, List.of(cells), Set.of());
        }

        public static Row blank() {
            return new Row(RowStyle.BLANK, List.of(), Set.of());
        }
    }

    /**
     * La ayuda de una columna de datos, desde la fila {@code firstRow} hasta la {@code lastRow}
     * (las dos desde 0): el aviso que Excel enseña al elegir una de sus celdas y, si los tiene, los
     * valores que admite, que se ofrecen en un desplegable.
     *
     * <p>Excel corta el titulo a 32 caracteres y el texto a 255, asi que el texto es lo esencial de
     * la columna; lo demas va en la hoja de instrucciones.
     */
    public record ColumnGuide(int column, String title, String prompt, List<String> allowedValues,
                              int firstRow, int lastRow) {

        public ColumnGuide {
            allowedValues = List.copyOf(allowedValues);
        }
    }
}
