package com.alejandro.mtoconfiguration.service.lov.imports;

import com.alejandro.mtoconfiguration.core.excel.ImportTemplate;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Column;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Sheet;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplateWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Requirement.OPTIONAL;
import static com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Requirement.REQUIRED;

/**
 * La plantilla del catalogo de LOV ({@code GET /lovs/jobs/import/template}): las dos hojas que lee
 * {@link LovMasterParser} y la hoja de instrucciones.
 *
 * <p>Las entidades que admite cada hoja, las que exigen su tipo y las que guardan el numero de plano
 * salen de {@link LovImportRegistry}, el mismo que usa el importador: una entidad nueva alli sale aqui
 * sola. El texto lo vigila {@code ImportTemplateTest}, como el de los perfiles.
 */
@Component
@RequiredArgsConstructor
public class LovMasterTemplate {

    public static final String FILE_NAME = "plantilla-catalogo-lov.xlsx";

    private static final List<String> YES_NO = List.of("SI", "NO");
    private static final String TEXT = "Texto";

    private final LovImportRegistry registry;

    /** La plantilla como libro {@code .xlsx}, lista para descargar. */
    public byte[] workbook() {
        return new ImportTemplateWriter().write(template());
    }

    public ImportTemplate template() {
        return new ImportTemplate(
                "Plantilla del catálogo de LOV (lov-master.xlsx)",
                FILE_NAME,
                "Las listas de valores que usan los perfiles y las ménsulas (tipos de poste, cimentaciones, "
                        + "seccionamientos, tipos de ménsula...), por su código. Las hojas de datos van con su cabecera "
                        + "y sin filas: rellénalas desde la fila 2. Esta hoja de instrucciones no se importa.",
                List.of(
                        "Rellena desde la fila 2 las dos hojas, TIPOS y LOVS (las dos tienen que estar, aunque una vaya "
                                + "sin filas). No cambies el nombre de las hojas ni el de las columnas: se buscan por "
                                + "su nombre. Puedes añadir columnas tuyas, que se ignoran.",
                        "En Trabajos, «Importar el catálogo de LOV» (pide además el permiso de gestionar las listas): "
                                + "elige el fichero y marca «Simulación» la primera vez. No escribe nada, y su informe "
                                + "dice qué daría de alta, qué modificaría y qué fallaría, con su fila.",
                        "Corrige lo que diga el informe e impórtalo de verdad, sin «Simulación».",
                        "Reimportar el mismo fichero no duplica nada: cada valor se reconoce por su entidad y su "
                                + "código, y se modifica. Lo que deja de venir en el fichero no se borra.",
                        "Después, el maestro de perfiles ya puede usar estos códigos."),
                List.of(
                        "La fila 1 es la cabecera; los datos empiezan en la 2. Una fila sin entidad o sin código se "
                                + "salta.",
                        "ENABLED decide si una fila se carga: SI la carga; NO, o vacía, la deja fuera. También valen S, "
                                + "X, TRUE y 1.",
                        "El código es la clave y se compara tal cual: con otras mayúsculas es otro código. Como mucho, "
                                + "40 caracteres.",
                        "La descripción que se guarda es la inglesa; sin ella, la española; sin ninguna, el código.",
                        "Primero se cargan los tipos (hoja TIPOS) y después las listas (hoja LOVS), que los citan.",
                        "El fichero, .xlsx y de 20 MB como mucho."),
                List.of(types(), values()));
    }

    private Sheet types() {
        return new Sheet(LovMasterParser.TYPES_SHEET, true, "ENTIDAD_TIPO + CODIGO", "",
                "Un tipo por fila: los catálogos que otras listas exigen por su código ("
                        + String.join(", ", LovImportRegistry.TYPE_ENTITIES) + ").",
                List.of(
                        new Column("ENTIDAD_TIPO", REQUIRED, String.join(", ", LovImportRegistry.TYPE_ENTITIES),
                                "El catálogo del tipo.",
                                LovImportRegistry.FOUNDATION_TYPE, LovImportRegistry.TYPE_ENTITIES),
                        new Column("CODIGO", REQUIRED, "Texto, 40 caracteres como mucho",
                                "Código del tipo: el que escribe la columna TIPO de LOVS.", "CX"),
                        new Column("DESCRIPCION_EN", OPTIONAL, TEXT,
                                "Descripción del tipo. Sin ella, la descripción es el código.",
                                "Pole foundation Type CX"),
                        new Column("ENABLED", REQUIRED, "SI o NO", "SI carga la fila; NO, o vacía, la deja fuera.",
                                "SI", YES_NO)));
    }

    private Sheet values() {
        List<String> withType = registry.entitiesRequiringType();
        List<String> withDrawing = registry.entitiesWithDrawingNumber();
        return new Sheet(LovMasterParser.LOVS_SHEET, true, "ENTIDAD + CODIGO", LovMasterParser.TYPES_SHEET,
                "Un valor de una lista por fila.",
                List.of(
                        new Column("ENTIDAD", REQUIRED, String.join(", ", registry.valueEntities()),
                                "La lista a la que pertenece el valor.",
                                "Foundation", registry.valueEntities()),
                        new Column("CODIGO", REQUIRED, "Texto, 40 caracteres como mucho",
                                "Código del valor: el que escriben los perfiles y las ménsulas.", "2C3R"),
                        new Column("DESCRIPCION_EN", OPTIONAL, TEXT, "Descripción en inglés (la que se guarda).",
                                "Pole foundation 2C3R"),
                        new Column("DESCRIPCION_ES", OPTIONAL, TEXT, "Descripción en español, si no hay inglesa.",
                                "Cimentación 2C3R"),
                        new Column("TIPO", OPTIONAL, "Código de la hoja TIPOS",
                                "Solo en " + String.join(", ", withType) + ", donde es obligatorio: el código de su "
                                        + "tipo. En las demás listas va vacío.", "CX"),
                        new Column("N_PLANO", OPTIONAL, "Número entero",
                                "Número de plano. Solo lo guardan " + String.join(", ", withDrawing) + ".", "6902"),
                        new Column("ENABLED", REQUIRED, "SI o NO", "SI carga la fila; NO, o vacía, la deja fuera.",
                                "SI", YES_NO)));
    }
}
