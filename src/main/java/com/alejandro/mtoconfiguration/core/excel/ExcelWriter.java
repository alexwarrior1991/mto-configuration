package com.alejandro.mtoconfiguration.core.excel;

import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.ColumnGuide;
import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.Row;
import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.RowStyle;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFDataValidationHelper;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Escribe un libro {@code .xlsx} a partir de {@link ExcelOutputSheet}. Es, con {@link ExcelReader},
 * lo unico del proyecto que conoce Apache POI: el que lee y el que escribe.
 *
 * <p>Pinta con los colores de la aplicacion (el verde de {@code mto-frontend} y del backoffice): la
 * cabecera de una tabla en blanco sobre verde, la de una columna obligatoria en el verde mas oscuro,
 * los apartados sobre verde y el titulo en verde oscuro. Excel no ajusta la altura de una fila que
 * abarca varias celdas combinadas, asi que la altura de cada fila se calcula aqui, por las lineas que
 * ocupa su texto en el ancho de su columna: si no, un parrafo largo saldria cortado en una sola linea.
 */
public class ExcelWriter {

    /** Los verdes de {@code src/ui/brand.js} de mto-frontend. */
    private static final String GREEN_DARK = "0A5531";
    private static final String GREEN = "17804A";
    private static final String GREEN_MID = "2B9E5F";
    private static final String GREEN_LIGHT = "EAF7EF";
    private static final String BORDER = "ACDFBF";
    private static final String GREY = "5C6B63";

    /** Altura de una linea de texto de 11 puntos, en puntos. */
    private static final float LINE_HEIGHT = 15f;
    private static final int MAX_COLUMN_WIDTH = 255;
    static final int MAX_LIST_LENGTH = 255;

    /** El libro escrito, en memoria: las plantillas son de unas decenas de KB. */
    public byte[] write(List<ExcelOutputSheet> sheets) {
        if (sheets == null || sheets.isEmpty()) {
            throw new ExcelException("Un libro necesita al menos una hoja");
        }
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            Map<RowStyle, XSSFCellStyle> styles = styles(workbook);
            XSSFCellStyle requiredHeader = requiredHeaderStyle(workbook, styles.get(RowStyle.HEADER));
            XSSFCellStyle emphasizedData = emphasizedDataStyle(workbook, styles.get(RowStyle.DATA));

            for (ExcelOutputSheet spec : sheets) {
                writeSheet(workbook, spec, styles, requiredHeader, emphasizedData);
            }
            workbook.setActiveSheet(0);
            workbook.setFirstVisibleTab(0);
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new ExcelException("No se ha podido escribir el fichero Excel: " + e.getMessage(), e);
        }
    }

    private void writeSheet(XSSFWorkbook workbook, ExcelOutputSheet spec, Map<RowStyle, XSSFCellStyle> styles,
                            XSSFCellStyle requiredHeader, XSSFCellStyle emphasizedData) {
        XSSFSheet sheet = workbook.createSheet(spec.name());
        for (int column = 0; column < spec.width(); column++) {
            sheet.setColumnWidth(column, Math.min(spec.columnWidths().get(column), MAX_COLUMN_WIDTH) * 256);
        }
        if (spec.highlighted()) {
            sheet.setTabColor(color(GREEN));
        }

        int rowIndex = 0;
        for (Row row : spec.rows()) {
            writeRow(sheet, rowIndex++, row, spec, styles, requiredHeader, emphasizedData);
        }

        if (spec.frozenRows() > 0) {
            sheet.createFreezePane(0, spec.frozenRows());
        }
        for (ColumnGuide guide : spec.guides()) {
            addGuide(sheet, guide);
        }
    }

    private void writeRow(XSSFSheet sheet, int index, Row row, ExcelOutputSheet spec,
                          Map<RowStyle, XSSFCellStyle> styles, XSSFCellStyle requiredHeader,
                          XSSFCellStyle emphasizedData) {
        XSSFRow excelRow = sheet.createRow(index);
        if (row.style() == RowStyle.BLANK) {
            return;
        }
        XSSFCellStyle style = styles.get(row.style());

        if (spansWholeWidth(row.style())) {
            XSSFCell cell = excelRow.createCell(0);
            cell.setCellValue(row.cells().isEmpty() ? "" : row.cells().getFirst());
            cell.setCellStyle(style);
            for (int column = 1; column < spec.width(); column++) {
                excelRow.createCell(column).setCellStyle(style);
            }
            if (spec.width() > 1) {
                sheet.addMergedRegion(new CellRangeAddress(index, index, 0, spec.width() - 1));
            }
            int totalWidth = spec.columnWidths().stream().mapToInt(Integer::intValue).sum();
            excelRow.setHeightInPoints(height(row.style(), lines(cell.getStringCellValue(), totalWidth)));
            return;
        }

        int lines = 1;
        for (int column = 0; column < row.cells().size() && column < spec.width(); column++) {
            String text = row.cells().get(column);
            XSSFCell cell = excelRow.createCell(column);
            cell.setCellValue(text);
            boolean emphasized = row.emphasized().contains(column);
            cell.setCellStyle(switch (row.style()) {
                case HEADER -> emphasized ? requiredHeader : style;
                case DATA -> emphasized ? emphasizedData : style;
                default -> style;
            });
            lines = Math.max(lines, lines(text, spec.columnWidths().get(column)));
        }
        excelRow.setHeightInPoints(height(row.style(), lines));
    }

    private static boolean spansWholeWidth(RowStyle style) {
        return style == RowStyle.TITLE || style == RowStyle.SECTION || style == RowStyle.PARAGRAPH
                || style == RowStyle.NOTE;
    }

    /**
     * Las lineas que ocupa un texto en una columna de ese ancho, partiendo por palabras como Excel. Se
     * cuenta un caracter de menos por el margen de la celda.
     */
    static int lines(String text, int widthInChars) {
        if (text == null || text.isEmpty()) {
            return 1;
        }
        int usable = Math.max(1, widthInChars - 1);
        int total = 0;
        for (String paragraph : text.split("\n", -1)) {
            int lineLength = 0;
            int lines = 1;
            for (String word : paragraph.split(" ")) {
                int length = word.length();
                if (lineLength == 0) {
                    lineLength = length;
                } else if (lineLength + 1 + length <= usable) {
                    lineLength += 1 + length;
                } else {
                    lines++;
                    lineLength = length;
                }
                while (lineLength > usable) {
                    lines++;
                    lineLength -= usable;
                }
            }
            total += lines;
        }
        return total;
    }

    private static float height(RowStyle style, int lines) {
        return switch (style) {
            case TITLE -> 30f;
            case SECTION -> 22f;
            case HEADER -> Math.max(20f, lines * LINE_HEIGHT + 4f);
            default -> lines * LINE_HEIGHT + 3f;
        };
    }

    /**
     * El aviso de la columna al elegir una de sus celdas y, con valores admitidos, su desplegable. Un
     * valor fuera de la lista avisa y deja seguir: el importador admite mas grafias (un {@code S} por
     * {@code SI}) que las que ofrece el desplegable.
     */
    private void addGuide(XSSFSheet sheet, ColumnGuide guide) {
        XSSFDataValidationHelper helper = new XSSFDataValidationHelper(sheet);
        // Excel no admite una lista escrita de mas de 255 caracteres: mas larga, solo el aviso.
        boolean withList = !guide.allowedValues().isEmpty()
                && String.join(",", guide.allowedValues()).length() <= MAX_LIST_LENGTH;
        DataValidationConstraint constraint = withList
                ? helper.createExplicitListConstraint(guide.allowedValues().toArray(String[]::new))
                : helper.createCustomConstraint("TRUE");
        DataValidation validation = helper.createValidation(constraint,
                new CellRangeAddressList(guide.firstRow(), guide.lastRow(), guide.column(), guide.column()));
        validation.createPromptBox(cut(guide.title(), 32), cut(guide.prompt(), 255));
        validation.setShowPromptBox(true);
        // En XSSF, true ENSEÑA la flecha del desplegable (el nombre de POI dice lo contrario).
        validation.setSuppressDropDownArrow(withList);
        if (withList) {
            validation.setErrorStyle(DataValidation.ErrorStyle.WARNING);
            validation.createErrorBox(cut(guide.title(), 32),
                    cut("No es uno de los valores de la lista: " + String.join(", ", guide.allowedValues()), 255));
            validation.setShowErrorBox(true);
        } else {
            validation.setShowErrorBox(false);
        }
        validation.setEmptyCellAllowed(true);
        sheet.addValidationData(validation);
    }

    private static String cut(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    // --- Estilos --------------------------------------------------------------------------------

    private Map<RowStyle, XSSFCellStyle> styles(XSSFWorkbook workbook) {
        Map<RowStyle, XSSFCellStyle> styles = new EnumMap<>(RowStyle.class);

        XSSFCellStyle title = workbook.createCellStyle();
        title.setFont(font(workbook, 16, true, false, GREEN_DARK));
        title.setVerticalAlignment(VerticalAlignment.CENTER);
        styles.put(RowStyle.TITLE, title);

        XSSFCellStyle section = workbook.createCellStyle();
        section.setFont(font(workbook, 12, true, false, "FFFFFF"));
        fill(section, GREEN);
        section.setVerticalAlignment(VerticalAlignment.CENTER);
        section.setIndention((short) 1);
        styles.put(RowStyle.SECTION, section);

        XSSFCellStyle paragraph = workbook.createCellStyle();
        paragraph.setFont(font(workbook, 11, false, false, "1F2A24"));
        paragraph.setWrapText(true);
        paragraph.setVerticalAlignment(VerticalAlignment.TOP);
        styles.put(RowStyle.PARAGRAPH, paragraph);

        XSSFCellStyle note = workbook.createCellStyle();
        note.setFont(font(workbook, 10, false, true, GREY));
        note.setWrapText(true);
        note.setVerticalAlignment(VerticalAlignment.TOP);
        styles.put(RowStyle.NOTE, note);

        XSSFCellStyle header = workbook.createCellStyle();
        header.setFont(font(workbook, 11, true, false, "FFFFFF"));
        fill(header, GREEN_MID);
        border(header, GREEN_DARK);
        header.setWrapText(true);
        header.setAlignment(HorizontalAlignment.LEFT);
        header.setVerticalAlignment(VerticalAlignment.CENTER);
        styles.put(RowStyle.HEADER, header);

        XSSFCellStyle data = workbook.createCellStyle();
        data.setFont(font(workbook, 11, false, false, "1F2A24"));
        data.setWrapText(true);
        data.setVerticalAlignment(VerticalAlignment.TOP);
        border(data, BORDER);
        styles.put(RowStyle.DATA, data);

        styles.put(RowStyle.BLANK, workbook.createCellStyle());
        return styles;
    }

    private XSSFCellStyle requiredHeaderStyle(XSSFWorkbook workbook, XSSFCellStyle header) {
        XSSFCellStyle style = workbook.createCellStyle();
        style.cloneStyleFrom(header);
        fill(style, GREEN_DARK);
        return style;
    }

    private XSSFCellStyle emphasizedDataStyle(XSSFWorkbook workbook, XSSFCellStyle data) {
        XSSFCellStyle style = workbook.createCellStyle();
        style.cloneStyleFrom(data);
        style.setFont(font(workbook, 11, true, false, GREEN_DARK));
        fill(style, GREEN_LIGHT);
        return style;
    }

    private static XSSFFont font(XSSFWorkbook workbook, int points, boolean bold, boolean italic, String rgb) {
        XSSFFont font = workbook.createFont();
        font.setFontHeightInPoints((short) points);
        font.setBold(bold);
        font.setItalic(italic);
        font.setColor(color(rgb));
        return font;
    }

    private static void fill(XSSFCellStyle style, String rgb) {
        style.setFillForegroundColor(color(rgb));
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
    }

    private static void border(XSSFCellStyle style, String rgb) {
        XSSFColor color = color(rgb);
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
        style.setTopBorderColor(color);
        style.setBottomBorderColor(color);
        style.setLeftBorderColor(color);
        style.setRightBorderColor(color);
    }

    private static XSSFColor color(String rgb) {
        int value = Integer.parseInt(rgb, 16);
        return new XSSFColor(new byte[]{(byte) (value >> 16), (byte) (value >> 8), (byte) value}, null);
    }
}
