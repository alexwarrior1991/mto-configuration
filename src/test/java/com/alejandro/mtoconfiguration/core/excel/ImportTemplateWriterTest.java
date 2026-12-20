package com.alejandro.mtoconfiguration.core.excel;

import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Column;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Requirement;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Sheet;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cómo queda una plantilla en Excel: la hoja de instrucciones delante y una hoja de datos vacía, con
 * su cabecera y su ayuda, por cada hoja que se importa.
 */
class ImportTemplateWriterTest {

    private static final ImportTemplate TEMPLATE = new ImportTemplate("Plantilla de prueba", "prueba.xlsx",
            "Lo que es.", List.of("Rellénala.", "Impórtala."), List.of("ENABLED decide."),
            List.of(new Sheet("UNA", true, "CODIGO", "", "Una cosa por fila.", List.of(
                            new Column("CODIGO", Requirement.REQUIRED, "Texto", "El código.", "C-1"),
                            new Column("NOTA", Requirement.OPTIONAL, "Texto", "Una nota.", ""),
                            new Column("ENABLED", Requirement.REQUIRED, "SI o NO", "Si se carga.", "SI",
                                    List.of("SI", "NO")))),
                    new Sheet("OTRA", false, "PADRE + NOMBRE", "UNA", "Lo de cada cosa.", List.of(
                            new Column("PADRE", Requirement.REQUIRED, "Texto", "Su cosa.", "C-1"),
                            new Column("VIA", Requirement.HEADER_ONLY, "Texto", "Puede ir vacía.", "V1")))));

    private final byte[] bytes = new ImportTemplateWriter().write(TEMPLATE);

    @Test
    @DisplayName("las instrucciones van delante y abiertas, y detrás una hoja por cada hoja que se importa")
    void lasInstruccionesDelante() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getSheetName(0)).isEqualTo(ImportTemplateWriter.INSTRUCTIONS_SHEET);
            assertThat(workbook.getActiveSheetIndex()).isZero();
            assertThat(workbook.getSheetName(1)).isEqualTo("UNA");
            assertThat(workbook.getSheetName(2)).isEqualTo("OTRA");
        }
    }

    @Test
    @DisplayName("una hoja de datos trae solo su cabecera: importar la plantilla tal cual no carga nada")
    void hojasDeDatosVacias() {
        ExcelWorkbook workbook = new ExcelReader().read(new ByteArrayInputStream(bytes));

        ExcelSheet una = workbook.sheet("UNA").orElseThrow();
        assertThat(una.rowCount()).isEqualTo(1);
        assertThat(una.row(0).cells()).extracting(cell -> cell.asString().orElse(""))
                .containsExactly("CODIGO", "NOTA", "ENABLED");
        assertThat(workbook.sheet("OTRA").orElseThrow().rowCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("la cabecera de lo que hay que rellenar siempre va en el verde más oscuro, y la cabecera se queda fija")
    void cabeceraDeLoObligatorio() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet una = workbook.getSheet("UNA");
            assertThat(una.getRow(0).getCell(0).getCellStyle().getFillForegroundXSSFColor().getARGBHex()).endsWith("0A5531");
            assertThat(una.getRow(0).getCell(1).getCellStyle().getFillForegroundXSSFColor().getARGBHex()).endsWith("2B9E5F");
            // HEADER_ONLY: la columna tiene que estar, pero la celda puede ir vacia: no se pinta como obligatoria.
            XSSFSheet otra = workbook.getSheet("OTRA");
            assertThat(otra.getRow(0).getCell(1).getCellStyle().getFillForegroundXSSFColor().getARGBHex()).endsWith("2B9E5F");
            assertThat(una.getPaneInformation().isFreezePane()).isTrue();
        }
    }

    @Test
    @DisplayName("cada columna dice qué es al elegir una de sus celdas, y una lista cerrada trae su desplegable")
    void ayudaDeCadaColumna() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            List<? extends DataValidation> guides = workbook.getSheet("UNA").getDataValidations();
            assertThat(guides).hasSize(3);
            assertThat(guides).extracting(DataValidation::getPromptBoxText).containsExactlyInAnyOrder(
                    "Obligatoria. El código. Ej.: C-1", "Opcional. Una nota.", "Obligatoria. Si se carga. Ej.: SI");
            assertThat(guides).filteredOn(guide -> guide.getValidationConstraint().getValidationType()
                            == DataValidationConstraint.ValidationType.LIST)
                    .singleElement()
                    .satisfies(guide -> assertThat(guide.getValidationConstraint().getExplicitListValues())
                            .containsExactly("SI", "NO"));
            assertThat(workbook.getSheet("OTRA").getDataValidations()).extracting(DataValidation::getPromptBoxText)
                    .contains("Puede ir vacía. Puede ir vacía. Ej.: V1");
            assertThat(guides.getFirst().getRegions().getCellRangeAddress(0).getLastRow())
                    .isEqualTo(ImportTemplateWriter.GUIDED_ROWS);
        }
    }

    @Test
    @DisplayName("las instrucciones dicen los pasos, las reglas, las hojas en su orden y cada columna con su formato y su ejemplo")
    void lasInstrucciones() {
        ExcelSheet instructions = new ExcelReader().read(new ByteArrayInputStream(bytes))
                .sheet(ImportTemplateWriter.INSTRUCTIONS_SHEET).orElseThrow();
        List<String> lines = new ArrayList<>();
        for (int row = 0; row < instructions.rowCount(); row++) {
            lines.add(String.join(" | ", instructions.row(row).cells().stream()
                    .map(cell -> cell.asString().orElse("")).filter(text -> !text.isBlank()).distinct().toList()));
        }

        assertThat(lines).contains(
                "Plantilla de prueba",
                "1. Rellénala.",
                "2. Impórtala.",
                "•  ENABLED decide.",
                "UNA | Sí | CODIGO | Una cosa por fila. | —",
                "OTRA | No | PADRE + NOMBRE | Lo de cada cosa. | UNA",
                "Hoja UNA · obligatoria",
                "Hoja OTRA · opcional",
                "CODIGO | Sí | Texto | El código. | C-1",
                "NOTA | No | Texto | Una nota. | —",
                "ENABLED | Sí | SI o NO | Si se carga. | SI",
                "VIA | La columna sí; la celda puede ir vacía | Texto | Puede ir vacía. | V1");
    }
}
