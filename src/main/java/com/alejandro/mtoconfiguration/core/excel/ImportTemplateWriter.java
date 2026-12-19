package com.alejandro.mtoconfiguration.core.excel;

import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.ColumnGuide;
import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.Row;
import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.RowStyle;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Column;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Sheet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Escribe una {@link ImportTemplate} como libro {@code .xlsx}:
 *
 * <ul>
 *   <li>{@value #INSTRUCTIONS_SHEET}, la primera y la que se abre: como se usa, las reglas comunes,
 *       las hojas en el orden en que se cargan y, de cada una, sus columnas (si es obligatoria, el
 *       formato, que es y un ejemplo). El parser no la lee: no es ninguna de sus hojas.</li>
 *   <li>una hoja por cada hoja de datos, con su cabecera (las columnas que hay que rellenar siempre,
 *       en el verde mas oscuro) y <b>sin filas</b>: importar la plantilla tal cual no carga nada.
 *       Al elegir una celda, Excel enseña que es esa columna, y las listas cerradas llevan su
 *       desplegable.</li>
 * </ul>
 */
public class ImportTemplateWriter {

    public static final String INSTRUCTIONS_SHEET = "INSTRUCCIONES";

    /** El tipo de un {@code .xlsx}, para la respuesta que lo sirve. */
    public static final String XLSX_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** Hasta donde llega la ayuda de cada columna en las hojas de datos (el maestro de perfiles pasa de 12.000). */
    static final int GUIDED_ROWS = 50_000;

    private static final List<Integer> INSTRUCTION_WIDTHS = List.of(26, 22, 32, 66, 26);
    private static final int MIN_DATA_WIDTH = 12;
    private static final int MAX_DATA_WIDTH = 36;

    private final ExcelWriter writer = new ExcelWriter();

    public byte[] write(ImportTemplate template) {
        List<ExcelOutputSheet> sheets = new ArrayList<>();
        sheets.add(instructions(template));
        template.sheets().forEach(sheet -> sheets.add(dataSheet(sheet)));
        return writer.write(sheets);
    }

    private ExcelOutputSheet instructions(ImportTemplate template) {
        List<Row> rows = new ArrayList<>();
        rows.add(Row.of(RowStyle.TITLE, template.title()));
        rows.add(Row.of(RowStyle.NOTE, template.summary()));
        rows.add(Row.blank());

        rows.add(Row.of(RowStyle.SECTION, "Cómo se usa"));
        for (int index = 0; index < template.steps().size(); index++) {
            rows.add(Row.of(RowStyle.PARAGRAPH, (index + 1) + ". " + template.steps().get(index)));
        }
        rows.add(Row.blank());

        rows.add(Row.of(RowStyle.SECTION, "Reglas que valen para todas las hojas"));
        template.rules().forEach(rule -> rows.add(Row.of(RowStyle.PARAGRAPH, "•  " + rule)));
        rows.add(Row.of(RowStyle.NOTE, "En las hojas de datos, la cabecera en verde oscuro es la de las columnas "
                + "que hay que rellenar en cada fila; las demás pueden ir vacías. Al elegir una celda, Excel "
                + "enseña qué es su columna."));
        rows.add(Row.blank());

        rows.add(Row.of(RowStyle.SECTION, "Las hojas, en el orden en que se cargan"));
        rows.add(Row.of(RowStyle.HEADER, "HOJA", "OBLIGATORIA", "SE RECONOCE POR", "QUÉ LLEVA CADA FILA",
                "VA DESPUÉS DE"));
        for (Sheet sheet : template.sheets()) {
            rows.add(new Row(RowStyle.DATA, List.of(sheet.name(), sheet.required() ? "Sí" : "No",
                    sheet.key(), sheet.purpose(), blankAsDash(sheet.dependsOn())), Set.of(0)));
        }

        for (Sheet sheet : template.sheets()) {
            rows.add(Row.blank());
            rows.add(Row.of(RowStyle.SECTION, "Hoja " + sheet.name() + (sheet.required() ? " · obligatoria" : " · opcional")));
            rows.add(Row.of(RowStyle.PARAGRAPH, sheet.purpose() + " Se reconoce por " + sheet.key() + "."));
            rows.add(Row.of(RowStyle.HEADER, "COLUMNA", "OBLIGATORIA", "FORMATO", "QUÉ ES", "EJEMPLO"));
            for (Column column : sheet.columns()) {
                Set<Integer> emphasized = column.requirement().filled() ? Set.of(0, 1) : Set.of(0);
                rows.add(new Row(RowStyle.DATA, List.of(column.name(), column.requirement().label(),
                        formatOf(column), column.description(), blankAsDash(column.example())), emphasized));
            }
        }
        return new ExcelOutputSheet(INSTRUCTIONS_SHEET, rows, INSTRUCTION_WIDTHS, 0, List.of(), true);
    }

    private ExcelOutputSheet dataSheet(Sheet sheet) {
        List<Column> columns = sheet.columns();
        Set<Integer> required = new HashSet<>();
        IntStream.range(0, columns.size())
                .filter(index -> columns.get(index).requirement().filled())
                .forEach(required::add);

        Row header = new Row(RowStyle.HEADER, columns.stream().map(Column::name).toList(), required);
        List<Integer> widths = columns.stream().map(ImportTemplateWriter::widthOf).toList();
        List<ColumnGuide> guides = IntStream.range(0, columns.size())
                .mapToObj(index -> guideOf(index, columns.get(index)))
                .toList();
        return new ExcelOutputSheet(sheet.name(), List.of(header), widths, 1, guides, false);
    }

    private static ColumnGuide guideOf(int index, Column column) {
        String prompt = switch (column.requirement()) {
            case REQUIRED, REQUIRED_VALUE -> "Obligatoria. ";
            case HEADER_ONLY -> "Puede ir vacía. ";
            case OPTIONAL -> "Opcional. ";
        } + column.description();
        if (column.example() != null && !column.example().isBlank()) {
            prompt = prompt + " Ej.: " + column.example();
        }
        return new ColumnGuide(index, column.name(), prompt, column.allowedValues(), 1, GUIDED_ROWS);
    }

    private static int widthOf(Column column) {
        int example = column.example() == null ? 0 : column.example().length() + 2;
        return Math.min(MAX_DATA_WIDTH, Math.max(MIN_DATA_WIDTH, Math.max(column.name().length() + 4, example)));
    }

    /** El formato escrito, o, si no lo hay, los valores que admite. */
    private static String formatOf(Column column) {
        return column.format() == null || column.format().isBlank()
                ? String.join(", ", column.allowedValues())
                : column.format();
    }

    private static String blankAsDash(String text) {
        return text == null || text.isBlank() ? "—" : text;
    }
}
