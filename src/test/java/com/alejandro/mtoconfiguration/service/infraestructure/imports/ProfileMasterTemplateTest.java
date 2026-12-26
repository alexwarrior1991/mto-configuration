package com.alejandro.mtoconfiguration.service.infraestructure.imports;

import com.alejandro.mtoconfiguration.core.excel.ExcelException;
import com.alejandro.mtoconfiguration.core.excel.ExcelReader;
import com.alejandro.mtoconfiguration.core.excel.ExcelSheet;
import com.alejandro.mtoconfiguration.core.excel.ExcelWorkbook;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Column;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Sheet;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplateWriter;
import com.alejandro.mtoconfiguration.core.excel.TemplateWorkbooks;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.CantileverMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.DisconnectorMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileMasterRow;
import com.alejandro.mtoconfiguration.service.infraestructure.imports.ProfileMasterParser.ProfileMasterContent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

/**
 * La plantilla del maestro de perfiles dice lo que el parser lee: se le da al
 * {@link ProfileMasterParser} de verdad, vacía, con sus ejemplos y con una columna o una hoja de
 * menos, y se compara con las columnas del maestro que genera {@code build_profile_master.py}.
 */
class ProfileMasterTemplateTest {

    /** Columnas del maestro generado que solo informan a quien lo revisa: el parser no las lee. */
    private static final Map<String, Set<String>> INFORMATIVE = Map.of(
            ProfileMasterParser.TRACKS_SHEET, Set.of("HOJA_ORIGEN", "FILA_INICIO", "FILA_FIN"),
            ProfileMasterParser.PROFILES_SHEET, Set.of("REVISAR", "HOJA_ORIGEN", "FILA_ORIGEN"),
            ProfileMasterParser.CANTILEVERS_SHEET, Set.of("REVISAR", "FILA_ORIGEN"));

    private final ProfileMasterTemplate template = new ProfileMasterTemplate();
    private final ProfileMasterParser parser = new ProfileMasterParser();
    private final ImportTemplate described = template.template();

    @Test
    @DisplayName("la plantilla tal cual se lee sin error y no carga nada: sus hojas llevan solo la cabecera")
    void tallCualNoCargaNada() {
        ProfileMasterContent content = parser.parseAll(new ByteArrayInputStream(template.workbook()));

        assertThat(content.executionPackages()).isEmpty();
        assertThat(content.stations()).isEmpty();
        assertThat(content.tracks()).isEmpty();
        assertThat(content.profiles()).isEmpty();
        assertThat(content.cantilevers()).isEmpty();
        assertThat(content.sectionInsulators()).isEmpty();
        assertThat(content.sectionInsulatorSwitches()).isEmpty();
        assertThat(content.disconnectors()).isEmpty();
    }

    @Test
    @DisplayName("el libro trae las instrucciones delante y las ocho hojas del parser, en el orden en que se cargan")
    void lasHojas() {
        ExcelWorkbook workbook = new ExcelReader().read(new ByteArrayInputStream(template.workbook()));

        assertThat(workbook.sheetNames()).containsExactly(ImportTemplateWriter.INSTRUCTIONS_SHEET,
                ProfileMasterParser.EPS_SHEET, ProfileMasterParser.STATIONS_SHEET, ProfileMasterParser.TRACKS_SHEET,
                ProfileMasterParser.PROFILES_SHEET, ProfileMasterParser.CANTILEVERS_SHEET,
                ProfileMasterParser.SECTION_INSULATORS_SHEET, ProfileMasterParser.SECTION_INSULATOR_SWITCHES_SHEET,
                ProfileMasterParser.DISCONNECTORS_SHEET);
        assertThat(described.fileName()).isEqualTo(ProfileMasterTemplate.FILE_NAME);
    }

    @Nested
    @DisplayName("Lo que dice de cada columna es lo que lee el parser")
    class ComoLoLeeElParser {

        @Test
        @DisplayName("los ejemplos de cada columna forman una fila que el parser lee con esos valores")
        void losEjemplosSeLeen() {
            ProfileMasterContent content = parser.parseAll(TemplateWorkbooks.withExamples(described));

            assertThat(content.executionPackages()).singleElement().satisfies(row -> {
                assertThat(row.code()).isEqualTo("EP11B");
                assertThat(row.name()).isEqualTo("EP11");
                assertThat(row.companyIdentificationNumber()).isEqualTo("B10744258");
                assertThat(row.enabled()).isTrue();
                assertThat(row.startDate()).hasToString("2018-01-25");
            });
            assertThat(content.tracks()).singleElement()
                    .satisfies(row -> assertThat(row.stations()).containsExactly("MOM", "PMO"));
            ProfileMasterRow profile = content.profiles().getFirst();
            assertThat(profile.kp()).isEqualTo("17858");
            assertThat(profile.orderInTrack()).isEqualTo(1);
            assertThat(profile.span()).isEqualByComparingTo("53.3");
            assertThat(profile.railPoleDistance()).isEqualByComparingTo("550");
            assertThat(profile.latitude()).isEqualByComparingTo("41.160812");
            assertThat(profile.longitude()).isEqualByComparingTo("-8.628512");
            assertThat(profile.lov().supportType()).isEqualTo("S-1T-W");
            CantileverMasterRow cantilever = content.cantilevers().getFirst();
            assertThat(cantilever.slot()).isEqualTo(1);
            assertThat(cantilever.stagger()).isEqualByComparingTo(new BigDecimal("-30"));
            assertThat(cantilever.steadyArmLength()).isEqualTo(1150L);
            assertThat(content.sectionInsulatorSwitches()).singleElement()
                    .satisfies(row -> assertThat(row.turnoutDenominator()).isEqualTo(12));
            DisconnectorMasterRow disconnector = content.disconnectors().getFirst();
            assertThat(disconnector.station()).isEqualTo("MOM");
            assertThat(disconnector.profileId()).isEqualTo("0-1M.03");
            assertThat(disconnector.disconnectorFunction()).isEqualTo("LoadB/PP");
        }

        @Test
        @DisplayName("una columna que dice que tiene que estar, el parser la exige; una opcional puede faltar")
        void loObligatorioEnLaCabecera() {
            for (Sheet sheet : described.sheets()) {
                for (Column column : sheet.columns()) {
                    InputStream without = TemplateWorkbooks.without(described, sheet.name(), column.name());
                    if (column.requirement().inHeader()) {
                        assertThatThrownBy(() -> parser.parseAll(without))
                                .as("%s.%s es obligatoria en la cabecera", sheet.name(), column.name())
                                .isInstanceOf(ExcelException.class)
                                .hasMessageContaining(column.name());
                    } else {
                        assertThatCode(() -> parser.parseAll(without))
                                .as("%s.%s puede faltar", sheet.name(), column.name())
                                .doesNotThrowAnyException();
                    }
                }
            }
        }

        @Test
        @DisplayName("una hoja obligatoria no puede faltar; una opcional, sí")
        void lasHojasQuePuedenFaltar() {
            for (Sheet sheet : described.sheets()) {
                InputStream without = TemplateWorkbooks.without(described, sheet.name(), null);
                if (sheet.required()) {
                    assertThatThrownBy(() -> parser.parseAll(without)).as(sheet.name())
                            .isInstanceOf(ExcelException.class).hasMessageContaining(sheet.name());
                } else {
                    assertThatCode(() -> parser.parseAll(without)).as(sheet.name()).doesNotThrowAnyException();
                }
            }
        }
    }

    @Test
    @DisplayName("sus hojas y sus columnas son las del maestro generado, sin las que solo informan a quien lo revisa")
    void lasColumnasDelMaestro() throws IOException {
        Path master = Path.of("data", "profile-master.xlsx");
        assumeThat(Files.exists(master)).as("data/profile-master.xlsx generado").isTrue();
        ExcelWorkbook workbook;
        try (InputStream input = Files.newInputStream(master)) {
            workbook = new ExcelReader().read(input);
        }

        Map<String, Set<String>> real = new LinkedHashMap<>();
        Map<String, Set<String>> templated = new LinkedHashMap<>();
        for (Sheet sheet : described.sheets()) {
            ExcelSheet realSheet = workbook.sheet(sheet.name()).orElseThrow();
            Set<String> columns = new LinkedHashSet<>();
            realSheet.row(0).cells().forEach(cell -> cell.asString().filter(text -> !text.isBlank())
                    .ifPresent(columns::add));
            columns.removeAll(INFORMATIVE.getOrDefault(sheet.name(), Set.of()));
            real.put(sheet.name(), columns);
            templated.put(sheet.name(), new LinkedHashSet<>(sheet.columns().stream().map(Column::name).toList()));
        }
        assertThat(templated).isEqualTo(real);
        assertThat(described.sheets()).extracting(Sheet::name)
                .allMatch(name -> List.copyOf(workbook.sheetNames()).contains(name));
    }
}
