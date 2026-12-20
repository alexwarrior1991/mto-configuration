package com.alejandro.mtoconfiguration.service.lov.imports;

import com.alejandro.mtoconfiguration.core.excel.ExcelException;
import com.alejandro.mtoconfiguration.core.excel.ExcelReader;
import com.alejandro.mtoconfiguration.core.excel.ExcelSheet;
import com.alejandro.mtoconfiguration.core.excel.ExcelWorkbook;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Column;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Sheet;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplateWriter;
import com.alejandro.mtoconfiguration.core.excel.TemplateWorkbooks;
import com.alejandro.mtoconfiguration.model.synchronous.lov.imports.LovMasterRow;
import com.alejandro.mtoconfiguration.service.lov.imports.LovMasterParser.LovMasterContent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

/**
 * La plantilla del catálogo de LOV dice lo que el parser lee, y las entidades que ofrece son las del
 * registro del importador: se le da al {@link LovMasterParser} de verdad y se compara con las columnas
 * del maestro que genera {@code build_lov_master.py}.
 */
class LovMasterTemplateTest {

    /** Columnas del maestro generado que solo informan a quien lo revisa: el parser no las lee. */
    private static final Map<String, Set<String>> INFORMATIVE = Map.of(
            LovMasterParser.LOVS_SHEET, Set.of("ORIGEN", "CATEGORIAS_BOQ", "EPS", "USOS_EN_TRACKS", "REVISAR"));

    private final LovImportRegistry registry = registry();
    private final LovMasterTemplate template = new LovMasterTemplate(registry);
    private final LovMasterParser parser = new LovMasterParser();
    private final ImportTemplate described = template.template();

    /** El registro de verdad, con sus servicios y repositorios dobles: solo se mira qué entidades tiene. */
    private static LovImportRegistry registry() {
        try {
            Constructor<?> constructor = LovImportRegistry.class.getConstructors()[0];
            Object[] collaborators = Arrays.stream(constructor.getParameterTypes()).map(Mockito::mock).toArray();
            return (LovImportRegistry) constructor.newInstance(collaborators);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private Column column(String sheet, String name) {
        return described.sheets().stream().filter(each -> each.name().equals(sheet)).findFirst().orElseThrow()
                .columns().stream().filter(each -> each.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("la plantilla tal cual se lee sin error y no carga nada")
    void talCualNoCargaNada() {
        LovMasterContent content = parser.parseAll(new ByteArrayInputStream(template.workbook()));

        assertThat(content.types()).isEmpty();
        assertThat(content.lovs()).isEmpty();
        assertThat(new ExcelReader().read(new ByteArrayInputStream(template.workbook())).sheetNames())
                .containsExactly(ImportTemplateWriter.INSTRUCTIONS_SHEET, LovMasterParser.TYPES_SHEET,
                        LovMasterParser.LOVS_SHEET);
        assertThat(described.fileName()).isEqualTo(LovMasterTemplate.FILE_NAME);
    }

    @Nested
    @DisplayName("Las entidades son las del importador")
    class LasEntidades {

        @Test
        @DisplayName("TIPOS ofrece los catálogos de tipo y LOVS las demás, todas las que el importador carga")
        void entidadesDeCadaHoja() {
            assertThat(column(LovMasterParser.TYPES_SHEET, "ENTIDAD_TIPO").allowedValues())
                    .containsExactlyElementsOf(LovImportRegistry.TYPE_ENTITIES);
            assertThat(column(LovMasterParser.LOVS_SHEET, "ENTIDAD").allowedValues())
                    .containsExactlyElementsOf(registry.valueEntities())
                    .doesNotContainAnyElementsOf(LovImportRegistry.TYPE_ENTITIES)
                    .contains("Foundation", "PoleType", "CantileverType", "DisconnectorFunction");
            assertThat(registry.supportedEntities())
                    .containsExactlyInAnyOrderElementsOf(
                            java.util.stream.Stream.concat(LovImportRegistry.TYPE_ENTITIES.stream(),
                                    registry.valueEntities().stream()).toList())
                    // Los tipos van primero: los demas los citan.
                    .startsWith(LovImportRegistry.TYPE_ENTITIES.toArray(String[]::new));
        }

        @Test
        @DisplayName("TIPO y N_PLANO dicen qué listas los llevan, sacadas del registro")
        void tipoYPlano() {
            assertThat(registry.entitiesRequiringType()).containsExactly("AnchorageFoundation", "Foundation", "Portal");
            assertThat(column(LovMasterParser.LOVS_SHEET, "TIPO").description())
                    .contains("AnchorageFoundation, Foundation, Portal");
            assertThat(column(LovMasterParser.LOVS_SHEET, "N_PLANO").description())
                    .contains(String.join(", ", registry.entitiesWithDrawingNumber()))
                    .contains("PoleType");
        }
    }

    @Nested
    @DisplayName("Lo que dice de cada columna es lo que lee el parser")
    class ComoLoLeeElParser {

        @Test
        @DisplayName("los ejemplos forman una fila de cada hoja que el parser lee con esos valores")
        void losEjemplosSeLeen() {
            LovMasterContent content = parser.parseAll(TemplateWorkbooks.withExamples(described));

            assertThat(content.types()).singleElement().satisfies(row -> {
                assertThat(row.entity()).isEqualTo("FoundationType");
                assertThat(row.code()).isEqualTo("CX");
                assertThat(row.enabled()).isTrue();
            });
            LovMasterRow value = content.lovs().getFirst();
            assertThat(value.entity()).isEqualTo("Foundation");
            assertThat(value.code()).isEqualTo("2C3R");
            assertThat(value.type()).isEqualTo("CX");
            assertThat(value.drawingNumber()).isEqualTo(6902L);
            assertThat(value.description()).isEqualTo("Pole foundation 2C3R");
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
                assertThatThrownBy(() -> parser.parseAll(TemplateWorkbooks.without(described, sheet.name(), null)))
                        .as("la hoja %s no puede faltar", sheet.name())
                        .isInstanceOf(ExcelException.class).hasMessageContaining(sheet.name());
            }
        }
    }

    @Test
    @DisplayName("sus hojas y sus columnas son las del maestro generado, sin las que solo informan a quien lo revisa")
    void lasColumnasDelMaestro() throws IOException {
        Path master = Path.of("data", "lov-master.xlsx");
        assumeThat(Files.exists(master)).as("data/lov-master.xlsx generado").isTrue();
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
    }
}
