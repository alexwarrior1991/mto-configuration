package com.alejandro.mtoconfiguration.core.excel;

import java.util.List;
import java.util.Objects;

/**
 * La plantilla de un fichero que se importa: lo que hay que saber para rellenarlo. La escribe
 * {@link ImportTemplateWriter} como un libro con una hoja de instrucciones y una hoja de datos, con
 * su cabecera y vacia, por cada {@link Sheet}.
 *
 * <p>Es una descripcion, no el parser: quien la arma (un {@code *MasterTemplate}) la tiene que
 * mantener a la par con lo que su parser lee, y su test lo comprueba leyendo la plantilla con el
 * parser de verdad.
 *
 * @param title    el titulo de la hoja de instrucciones
 * @param fileName el nombre con el que se descarga
 * @param summary  que es el fichero, en una o dos frases
 * @param steps    como se usa, paso a paso
 * @param rules    lo que vale para todas las hojas
 * @param sheets   las hojas de datos, en el orden en que se cargan
 */
public record ImportTemplate(String title, String fileName, String summary, List<String> steps,
                             List<String> rules, List<Sheet> sheets) {

    public ImportTemplate {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(fileName, "fileName");
        steps = List.copyOf(steps);
        rules = List.copyOf(rules);
        sheets = List.copyOf(sheets);
    }

    /**
     * Una hoja de datos.
     *
     * @param name      su nombre, tal como lo busca el parser
     * @param required  si el fichero tiene que traerla
     * @param key       por que se reconoce una fila al reimportar (su clave natural)
     * @param dependsOn lo que tiene que estar cargado antes, o vacio
     * @param purpose   que lleva cada fila
     * @param columns   sus columnas, en el orden de la plantilla
     */
    public record Sheet(String name, boolean required, String key, String dependsOn, String purpose,
                        List<Column> columns) {

        public Sheet {
            Objects.requireNonNull(name, "name");
            columns = List.copyOf(columns);
        }
    }

    /**
     * Una columna.
     *
     * @param name          su nombre en la cabecera, tal como lo busca el parser
     * @param requirement   si tiene que estar y si su celda puede ir vacia
     * @param format        como se escribe el valor
     * @param description   que es
     * @param example       un valor de ejemplo
     * @param allowedValues los valores que admite, si es una lista cerrada; vacio si no
     */
    public record Column(String name, Requirement requirement, String format, String description,
                         String example, List<String> allowedValues) {

        public Column {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(requirement, "requirement");
            allowedValues = List.copyOf(allowedValues);
        }

        public Column(String name, Requirement requirement, String format, String description, String example) {
            this(name, requirement, format, description, example, List.of());
        }
    }

    /**
     * Si una columna tiene que estar en la cabecera y si su celda se puede dejar vacia. Para quien
     * rellena el fichero, {@link #REQUIRED} y {@link #REQUIRED_VALUE} son lo mismo (hay que
     * rellenarla); la diferencia es de quien lo rechaza, y la vigilan los tests de cada plantilla.
     */
    public enum Requirement {
        /** El parser no lee un fichero sin la columna, y una fila con la celda vacía no se carga. */
        REQUIRED("Sí", true, true),
        /**
         * El parser lee un fichero sin la columna, pero una fila sin el dato falla al cargarse (lo
         * exige el importador o el validador): hay que rellenarla igual.
         */
        REQUIRED_VALUE("Sí", false, true),
        /** La columna tiene que estar en la cabecera, pero la celda puede ir vacía. */
        HEADER_ONLY("La columna sí; la celda puede ir vacía", true, false),
        /** La columna puede faltar, y la celda ir vacía. */
        OPTIONAL("No", false, false);

        private final String label;
        private final boolean inHeader;
        private final boolean filled;

        Requirement(String label, boolean inHeader, boolean filled) {
            this.label = label;
            this.inHeader = inHeader;
            this.filled = filled;
        }

        public String label() {
            return label;
        }

        /** Si el parser rechaza un fichero que no trae la columna. */
        public boolean inHeader() {
            return inHeader;
        }

        /** Si hay que rellenar la celda en cada fila. */
        public boolean filled() {
            return filled;
        }
    }
}
