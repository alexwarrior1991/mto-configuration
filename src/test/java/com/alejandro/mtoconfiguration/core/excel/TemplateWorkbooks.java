package com.alejandro.mtoconfiguration.core.excel;

import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.Row;
import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.RowStyle;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Column;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Sheet;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Para los tests de las plantillas: un libro con las hojas de una plantilla, su cabecera y una fila
 * con los ejemplos de sus columnas, que es lo que se le da al parser de verdad para ver que la
 * plantilla dice lo que el parser lee. Puede quitar una hoja o una columna, para ver si el parser la
 * exige.
 */
public final class TemplateWorkbooks {

    private TemplateWorkbooks() {
    }

    /** Todas las hojas, cada una con su cabecera y una fila de ejemplos. */
    public static InputStream withExamples(ImportTemplate template) {
        return without(template, null, null);
    }

    /**
     * Como {@link #withExamples}, sin la hoja {@code sheetName} (si {@code columnName} es nulo) o sin
     * su columna {@code columnName}.
     */
    public static InputStream without(ImportTemplate template, String sheetName, String columnName) {
        List<ExcelOutputSheet> sheets = new ArrayList<>();
        for (Sheet sheet : template.sheets()) {
            boolean thisOne = sheet.name().equals(sheetName);
            if (thisOne && columnName == null) {
                continue;
            }
            List<Column> columns = sheet.columns().stream()
                    .filter(column -> !(thisOne && column.name().equals(columnName)))
                    .toList();
            sheets.add(new ExcelOutputSheet(sheet.name(), List.of(
                    Row.of(RowStyle.DATA, columns.stream().map(Column::name).toArray(String[]::new)),
                    Row.of(RowStyle.DATA, columns.stream().map(Column::example).toArray(String[]::new))),
                    Collections.nCopies(Math.max(1, columns.size()), 12), 0, List.of(), false));
        }
        return new ByteArrayInputStream(new ExcelWriter().write(sheets));
    }
}
