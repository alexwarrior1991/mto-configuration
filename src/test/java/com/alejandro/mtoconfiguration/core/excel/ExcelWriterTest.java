package com.alejandro.mtoconfiguration.core.excel;

import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.ColumnGuide;
import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.Row;
import com.alejandro.mtoconfiguration.core.excel.ExcelOutputSheet.RowStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * El escritor es la otra frontera con Apache POI: lo que escribe se vuelve a leer con
 * {@link ExcelReader}, que es como lo leera el importador, y con POI para ver lo que el lector no
 * cuenta (lo combinado, la altura, los colores, la ayuda de cada columna).
 */
class ExcelWriterTest {

    private final ExcelWriter writer = new ExcelWriter();

    private static ExcelOutputSheet sheet(String name, List<Row> rows, List<ColumnGuide> guides) {
        return new ExcelOutputSheet(name, rows, List.of(10, 20, 30), 0, guides, false);
    }

    private static XSSFWorkbook poi(byte[] bytes) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    @Test
    @DisplayName("lo escrito se lee igual con el lector del importador, hoja a hoja y en su orden")
    void loEscritoSeLeeConElLector() {
        byte[] bytes = writer.write(List.of(
                sheet("PRIMERA", List.of(Row.of(RowStyle.HEADER, "A", "B", "C"), Row.of(RowStyle.DATA, "1", "dos", "")), List.of()),
                sheet("SEGUNDA", List.of(Row.of(RowStyle.TITLE, "Título")), List.of())));

        ExcelWorkbook workbook = new ExcelReader().read(new ByteArrayInputStream(bytes));

        assertThat(workbook.sheetNames()).containsExactly("PRIMERA", "SEGUNDA");
        ExcelSheet first = workbook.sheet("PRIMERA").orElseThrow();
        assertThat(first.cell(0, 0).asString()).contains("A");
        assertThat(first.cell(1, 1).asString()).contains("dos");
        assertThat(workbook.sheet("SEGUNDA").orElseThrow().cell(0, 0).asString()).contains("Título");
    }

    @Test
    @DisplayName("un libro sin hojas no se escribe")
    void sinHojasNoSeEscribe() {
        assertThatThrownBy(() -> writer.write(List.of())).isInstanceOf(ExcelException.class);
        assertThatThrownBy(() -> writer.write(null)).isInstanceOf(ExcelException.class);
    }

    @Nested
    @DisplayName("Lo que ocupa todo el ancho")
    class TodoElAncho {

        @Test
        @DisplayName("un párrafo combina todas las columnas y su fila crece con las líneas que ocupa")
        void unParrafoCombinaYCrece() throws IOException {
            String largo = String.join(" ", Collections.nCopies(40, "palabra"));
            byte[] bytes = writer.write(List.of(sheet("H", List.of(
                    Row.of(RowStyle.PARAGRAPH, "corto"),
                    Row.of(RowStyle.PARAGRAPH, largo)), List.of())));

            try (XSSFWorkbook workbook = poi(bytes)) {
                XSSFSheet sheet = workbook.getSheetAt(0);
                assertThat(sheet.getMergedRegions()).hasSize(2)
                        .allSatisfy(region -> assertThat(region.getLastColumn()).isEqualTo(2));
                // 40 palabras de 8 en 59 caracteres utiles: seis lineas, no una.
                assertThat(sheet.getRow(1).getHeightInPoints()).isGreaterThan(sheet.getRow(0).getHeightInPoints() * 4);
                assertThat(sheet.getRow(1).getCell(0).getCellStyle().getWrapText()).isTrue();
            }
        }

        @Test
        @DisplayName("una fila vacía separa sin celdas")
        void unaFilaVacia() throws IOException {
            byte[] bytes = writer.write(List.of(sheet("H", List.of(Row.of(RowStyle.TITLE, "T"), Row.blank(),
                    Row.of(RowStyle.SECTION, "S")), List.of())));

            try (XSSFWorkbook workbook = poi(bytes)) {
                assertThat(workbook.getSheetAt(0).getRow(1).getPhysicalNumberOfCells()).isZero();
                assertThat(workbook.getSheetAt(0).getRow(2).getCell(0).getStringCellValue()).isEqualTo("S");
            }
        }
    }

    @Nested
    @DisplayName("Lo resaltado")
    class LoResaltado {

        @Test
        @DisplayName("en una cabecera, la columna resaltada va en el verde más oscuro; en los datos, en negrita")
        void cabeceraYDatosResaltados() throws IOException {
            byte[] bytes = writer.write(List.of(sheet("H", List.of(
                    new Row(RowStyle.HEADER, List.of("OBLIGATORIA", "OPCIONAL", "OTRA"), Set.of(0)),
                    new Row(RowStyle.DATA, List.of("negrita", "normal", ""), Set.of(0))), List.of())));

            try (XSSFWorkbook workbook = poi(bytes)) {
                XSSFSheet sheet = workbook.getSheetAt(0);
                XSSFCellStyle required = sheet.getRow(0).getCell(0).getCellStyle();
                XSSFCellStyle optional = sheet.getRow(0).getCell(1).getCellStyle();
                assertThat(required.getFillForegroundXSSFColor().getARGBHex()).endsWith("0A5531");
                assertThat(optional.getFillForegroundXSSFColor().getARGBHex()).endsWith("2B9E5F");
                assertThat(required.getFont().getBold()).isTrue();
                assertThat(sheet.getRow(1).getCell(0).getCellStyle().getFont().getBold()).isTrue();
                assertThat(sheet.getRow(1).getCell(1).getCellStyle().getFont().getBold()).isFalse();
            }
        }
    }

    @Nested
    @DisplayName("La ayuda de cada columna")
    class LaAyuda {

        @Test
        @DisplayName("una columna con valores admitidos lleva su desplegable y su aviso; una sin ellos, solo el aviso")
        void desplegableYAviso() throws IOException {
            byte[] bytes = writer.write(List.of(new ExcelOutputSheet("H", List.of(Row.of(RowStyle.HEADER, "A", "B")),
                    List.of(10, 10), 1, List.of(
                            new ColumnGuide(0, "A", "Obligatoria. Lo que sea.", List.of("SI", "NO"), 1, 100),
                            new ColumnGuide(1, "B", "Opcional. Texto libre.", List.of(), 1, 100)), false)));

            try (XSSFWorkbook workbook = poi(bytes)) {
                XSSFSheet sheet = workbook.getSheetAt(0);
                List<? extends DataValidation> validations = sheet.getDataValidations();
                assertThat(validations).hasSize(2);
                DataValidation list = validations.stream()
                        .filter(each -> each.getRegions().getCellRangeAddress(0).getFirstColumn() == 0)
                        .findFirst().orElseThrow();
                assertThat(list.getValidationConstraint().getValidationType())
                        .isEqualTo(DataValidationConstraint.ValidationType.LIST);
                assertThat(list.getValidationConstraint().getExplicitListValues()).containsExactly("SI", "NO");
                assertThat(list.getPromptBoxTitle()).isEqualTo("A");
                assertThat(list.getPromptBoxText()).isEqualTo("Obligatoria. Lo que sea.");
                assertThat(list.getShowPromptBox()).isTrue();
                // Un valor fuera de la lista avisa y deja seguir: el importador admite mas grafias.
                assertThat(list.getErrorStyle()).isEqualTo(DataValidation.ErrorStyle.WARNING);
                assertThat(list.getRegions().getCellRangeAddress(0).getLastRow()).isEqualTo(100);

                DataValidation free = validations.stream()
                        .filter(each -> each.getRegions().getCellRangeAddress(0).getFirstColumn() == 1)
                        .findFirst().orElseThrow();
                assertThat(free.getValidationConstraint().getValidationType())
                        .isNotEqualTo(DataValidationConstraint.ValidationType.LIST);
                assertThat(free.getPromptBoxText()).isEqualTo("Opcional. Texto libre.");
                assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
            }
        }

        @Test
        @DisplayName("una lista de más de 255 caracteres, que Excel no admite, se queda en el aviso; y el aviso se corta a 255")
        void listaDemasiadoLarga() throws IOException {
            List<String> muchos = Collections.nCopies(30, "UnValorBastanteLargo");
            String aviso = "x".repeat(400);
            byte[] bytes = writer.write(List.of(new ExcelOutputSheet("H", List.of(Row.of(RowStyle.HEADER, "A")),
                    List.of(10), 1, List.of(new ColumnGuide(0, "Un título de más de treinta y dos caracteres", aviso,
                    muchos, 1, 10)), false)));

            try (XSSFWorkbook workbook = poi(bytes)) {
                DataValidation validation = workbook.getSheetAt(0).getDataValidations().getFirst();
                assertThat(validation.getValidationConstraint().getValidationType())
                        .isNotEqualTo(DataValidationConstraint.ValidationType.LIST);
                assertThat(validation.getPromptBoxText()).hasSize(255).endsWith("…");
                assertThat(validation.getPromptBoxTitle()).hasSize(32);
            }
        }
    }

    @Test
    @DisplayName("las líneas de un texto se cuentan por palabras en el ancho de su columna, y los saltos cuentan")
    void lineasDeUnTexto() {
        assertThat(ExcelWriter.lines("", 10)).isEqualTo(1);
        assertThat(ExcelWriter.lines("hola", 10)).isEqualTo(1);
        // Nueve caracteres utiles: «una frase» cabe, «una frase larga» no.
        assertThat(ExcelWriter.lines("una frase", 10)).isEqualTo(1);
        assertThat(ExcelWriter.lines("una frase larga", 10)).isEqualTo(2);
        assertThat(ExcelWriter.lines("uno\ndos\ntres", 50)).isEqualTo(3);
        // Una palabra mas larga que la columna se parte.
        assertThat(ExcelWriter.lines("x".repeat(20), 10)).isEqualTo(3);
    }
}
