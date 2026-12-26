package com.alejandro.mtoconfiguration.service.infraestructure.imports;

import com.alejandro.mtoconfiguration.core.excel.ImportTemplate;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Column;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Sheet;
import com.alejandro.mtoconfiguration.core.excel.ImportTemplateWriter;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Requirement.HEADER_ONLY;
import static com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Requirement.OPTIONAL;
import static com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Requirement.REQUIRED;
import static com.alejandro.mtoconfiguration.core.excel.ImportTemplate.Requirement.REQUIRED_VALUE;

/**
 * La plantilla del maestro de perfiles ({@code GET /profiles/jobs/import/template}): las hojas que lee
 * {@link ProfileMasterParser}, con su cabecera, y la hoja de instrucciones que dice como rellenarlas.
 *
 * <p>Describe lo que el parser y el importador hacen hoy; no lo decide. Un cambio en lo que se lee
 * (una columna nueva, una que pasa a ser obligatoria) cambia esta plantilla en el mismo commit: lo
 * vigila {@code ImportTemplateTest}, que lee la plantilla con el parser de verdad y compara sus
 * columnas con las de {@code data/profile-master.xlsx}.
 */
@Component
public class ProfileMasterTemplate {

    public static final String FILE_NAME = "plantilla-maestro-perfiles.xlsx";

    private static final List<String> YES_NO = List.of("SI", "NO");
    private static final String TEXT = "Texto";
    private static final String YES_NO_FORMAT = "SI o NO";
    private static final String METRES_KP = "Metros, con signo y punto decimal (hasta 3 decimales)";
    private static final String METRES = "Metros, hasta 3 decimales";
    private static final String WHOLE_MM = "Milímetros, número entero";
    private static final String DEGREES = "Grados decimales con punto decimal (hasta 6 decimales)";

    private static final Column ENABLED = new Column("ENABLED", REQUIRED, YES_NO_FORMAT,
            "SI carga la fila; NO, o vacía, la deja fuera y el informe la cuenta como omitida. También valen S, X, "
                    + "TRUE y 1.", "SI", YES_NO);

    /** La plantilla como libro {@code .xlsx}, lista para descargar. */
    public byte[] workbook() {
        return new ImportTemplateWriter().write(template());
    }

    public ImportTemplate template() {
        return new ImportTemplate(
                "Plantilla del maestro de perfiles (profile-master.xlsx)",
                FILE_NAME,
                "Paquetes de ejecución, estaciones, vías, perfiles con sus ménsulas, aisladores de sección con sus "
                        + "agujas y seccionadores. Las hojas de datos van con su cabecera y sin filas: rellénalas desde "
                        + "la fila 2. Esta hoja de instrucciones no se importa.",
                List.of(
                        "Carga antes el catálogo de LOV (su propia plantilla): los códigos de tipo de poste, "
                                + "cimentación, seccionamiento, ménsula... que lleven los perfiles y las ménsulas tienen "
                                + "que existir habilitados en él.",
                        "Rellena desde la fila 2 las hojas que vayas a cargar. No cambies el nombre de las hojas ni "
                                + "el de las columnas: se buscan por su nombre. Puedes cambiar el orden de las "
                                + "columnas y añadir otras tuyas, que se ignoran.",
                        "En Trabajos, «Importar el maestro de perfiles»: elige el fichero y marca «Simulación» la "
                                + "primera vez. No escribe nada, y su informe dice qué daría de alta, qué modificaría y "
                                + "qué fallaría, con la hoja y la fila tal como las enseña Excel.",
                        "Corrige lo que diga el informe e impórtalo de verdad, sin «Simulación».",
                        "Reimportar el mismo fichero no duplica nada: cada fila se reconoce por su clave (ver «Las "
                                + "hojas») y se modifica. La carga da de alta y modifica, pero no borra lo que deja de "
                                + "venir en el fichero; solo se quitan la ménsula de un perfil y la aguja de un aislador "
                                + "que ya no vienen."),
                List.of(
                        "La fila 1 es la cabecera; los datos empiezan en la 2. Una fila vacía se salta.",
                        "ENABLED decide si una fila se carga: SI la carga; NO, o vacía, la deja fuera. En "
                                + "SECTION_INSULATOR_SWITCHES es distinto: allí NO carga la aguja fuera de servicio.",
                        "Un KP va en metros, con signo y con punto decimal: 17+525 es 17525, y 110+176,5 es "
                                + "110176.5. Un poste de antes del origen de la kilometración va en negativo. Cada "
                                + "medida, en la unidad que dice su columna.",
                        "Un código de lista de valores (tipo de poste, cimentación, ménsula...) tiene que existir "
                                + "habilitado en su catálogo; si no, la fila falla y el informe dice qué códigos faltan. "
                                + "Los que admiten varios van separados por «|» (no por espacios: hay códigos con "
                                + "espacios).",
                        "Si falla un padre (un paquete, una vía, un aislador), sus hijos no se intentan, y el "
                                + "informe lo dice una vez, con el motivo.",
                        "El fichero, .xlsx y de 20 MB como mucho."),
                List.of(executionPackages(), stations(), tracks(), profiles(), cantilevers(), sectionInsulators(),
                        sectionInsulatorSwitches(), disconnectors()));
    }

    private static Sheet executionPackages() {
        return new Sheet(ProfileMasterParser.EPS_SHEET, true, "NOMBRE", "",
                "Un paquete de ejecución (EP) por fila: el contrato de una parte de la obra.",
                List.of(
                        new Column("EP", REQUIRED, TEXT,
                                "Código del paquete: con él lo citan las demás hojas.", "EP11B"),
                        new Column("NOMBRE", REQUIRED, TEXT,
                                "Nombre del paquete. Uno que ya existe con ese nombre se modifica; si no, se da de "
                                        + "alta.", "EP11"),
                        new Column("INITIAL_PACKAGE", OPTIONAL, YES_NO_FORMAT,
                                "Si es uno de los paquetes iniciales de la obra.", "SI", YES_NO),
                        new Column("LENGTH", OPTIONAL, "Metros, número entero", "Longitud del paquete.", "41236"),
                        new Column("START_DATE", OPTIONAL, "Fecha (celda de fecha, o texto AAAA-MM-DD)",
                                "Inicio del paquete.", "2018-01-25"),
                        new Column("END_DATE", OPTIONAL, "Fecha (celda de fecha, o texto AAAA-MM-DD)",
                                "Fin del paquete.", "2020-03-31"),
                        new Column("COMPANY_ID_NUMBER", REQUIRED_VALUE, TEXT,
                                "NIF de la empresa del paquete. Tiene que existir ya en mto-configuration; sin él, "
                                        + "o con uno que no existe, el paquete no se carga.", "B10744258"),
                        ENABLED));
    }

    private static Sheet stations() {
        return new Sheet(ProfileMasterParser.STATIONS_SHEET, true, "EP + NOMBRE", "EPS",
                "Una estación por fila. Esta hoja no lleva ENABLED: se cargan todas sus filas.",
                List.of(
                        new Column("EP", REQUIRED, TEXT, "Código del paquete de la estación (columna EP de EPS).",
                                "EP11A"),
                        new Column("NOMBRE", REQUIRED, TEXT,
                                "Código de la estación: el que usan las vías (ESTACIONES) y los seccionadores.",
                                "MOM"),
                        new Column("NOMBRE_COMPLETO", OPTIONAL, TEXT,
                                "Nombre completo, el que enseñan las listas. Sin la columna se conserva el que "
                                        + "hubiera; con la columna y la celda vacía, se quita.", "Modi'n Merkaz")));
    }

    private static Sheet tracks() {
        return new Sheet(ProfileMasterParser.TRACKS_SHEET, true, "EP + NOMBRE", "EPS, STATIONS",
                "Una vía por fila.",
                List.of(
                        new Column("EP", REQUIRED, TEXT, "Código del paquete de la vía (columna EP de EPS).",
                                "EP11A"),
                        new Column("NOMBRE", REQUIRED, TEXT, "Nombre de la vía, único en su paquete.", "TRACK 1"),
                        new Column("ESTACIONES", HEADER_ONLY, "Códigos separados por «|»",
                                "Las estaciones de la vía, por su código (NOMBRE de STATIONS) y de su paquete. "
                                        + "Vacía, la vía no tiene estación; una que no existe hace fallar la fila.",
                                "MOM | PMO"),
                        ENABLED));
    }

    private static Sheet profiles() {
        return new Sheet(ProfileMasterParser.PROFILES_SHEET, true, "EP + VIA + PROFILE_ID + KP", "TRACKS",
                "Un perfil (un poste con su catenaria) por fila.",
                List.of(
                        new Column("EP", REQUIRED, TEXT, "Código del paquete (columna EP de EPS).", "EP11A"),
                        new Column("VIA", REQUIRED, TEXT, "Nombre de la vía (NOMBRE de TRACKS).", "TRACK 1"),
                        new Column("PROFILE_ID", REQUIRED, TEXT, "Identificador del poste, como en el plano.",
                                "17-1.20"),
                        new Column("KP", REQUIRED, METRES_KP,
                                "Punto kilométrico del poste. 17+858 se escribe 17858.", "17858"),
                        new Column("ORDEN", OPTIONAL, "Número entero (1, 2, 3...)",
                                "Posición del poste en la vía. Las ménsulas de CANTILEVERS se cuelgan de su perfil por "
                                        + "este número: rellénalo si el perfil lleva ménsulas.", "1"),
                        new Column("PROFILE_STATUS", REQUIRED_VALUE, "Código",
                                "Estado del perfil: un código del catálogo de estados (DRAFT, PROVISIONAL o "
                                        + "DEFINITIVE).", "DEFINITIVE"),
                        new Column("SECTIONING", OPTIONAL, "Códigos separados por «|»",
                                "Seccionamientos del poste (catálogo Sectioning).", "A/S-Diag"),
                        new Column("ANCHORAGE", OPTIONAL, "Códigos separados por «|»",
                                "Anclajes del poste (catálogo Anchorage).", "FP/Tunnel"),
                        new Column("ANCHORAGE_FOUNDATION", OPTIONAL, "Código",
                                "Macizo del anclaje (catálogo AnchorageFoundation).", "AnFW"),
                        new Column("FOUNDATION", OPTIONAL, "Código", "Cimentación del poste (catálogo Foundation).",
                                "C4R"),
                        new Column("POLE_TYPE", OPTIONAL, "Código", "Tipo de poste (catálogo PoleType).", "HEB-260"),
                        new Column("PORTAL", OPTIONAL, "Código", "Pórtico (catálogo Portal).", "B7"),
                        new Column("RETURN_SUPPORT", OPTIONAL, "Código",
                                "Soporte del retorno (catálogo ReturnSupport).", "AnRW"),
                        new Column("SECTIONING_FEEDING", OPTIONAL, "Códigos separados por «|»",
                                "Aparatos de seccionamiento y alimentación (catálogo DisconnectorFunction).",
                                "Disc/IO"),
                        new Column("SUPPORT_TYPE", OPTIONAL, "Código",
                                "Qué sujeta la catenaria en el poste (catálogo SupportType). OCR SUPPORT es un soporte "
                                        + "de catenaria rígida.", "S-1T-W"),
                        new Column("ASSEMBLY_CONFIGURATION", OPTIONAL, "Código",
                                "Configuración de montaje del apoyo (catálogo AssemblyConfiguration).", "C.C.1"),
                        new Column("SPAN", OPTIONAL, METRES + ", 0 o más",
                                "Vano hasta el perfil siguiente.", "53.3"),
                        new Column("HEIGHT_CANTILEVER_SUPPORT", OPTIONAL, WHOLE_MM + ", 0 o más",
                                "Altura del soporte de la ménsula sobre su base: unos 6000 en un mástil, unos 200 en un "
                                        + "soporte de túnel.", "6000"),
                        new Column("POLE_GAUGE_LOCATION", OPTIONAL, WHOLE_MM + ", 0 o más",
                                "Distancia horizontal del eje de la vía a la cara del poste.", "2450"),
                        new Column("RAIL_POLE_DISTANCE", OPTIONAL, WHOLE_MM + ", con signo",
                                "Desnivel de la cabeza del carril a la base del soporte: positivo, la base queda por "
                                        + "debajo (un mástil); negativo, por encima (un soporte de túnel o de muro).",
                                "550"),
                        new Column("LATITUDE", OPTIONAL, DEGREES + ", de -90 a 90",
                                "Latitud del poste (WGS 84): lo sitúa en el mapa. Va con LONGITUDE: las dos o "
                                        + "ninguna. Vacías las dos, el perfil conserva las coordenadas que tuviera.",
                                "41.160812"),
                        new Column("LONGITUDE", OPTIONAL, DEGREES + ", de -180 a 180",
                                "Longitud del poste (WGS 84). El oeste de Greenwich va en negativo.", "-8.628512"),
                        ENABLED));
    }

    private static Sheet cantilevers() {
        return new Sheet(ProfileMasterParser.CANTILEVERS_SHEET, true, "EP + VIA + ORDEN + SLOT", "PROFILES",
                "Una ménsula por fila, colgada de su perfil por su paquete, su vía y su ORDEN. Un perfil lleva hasta "
                        + "tres. Una hoja con la cabecera y sin filas es válida: perfiles sin ménsulas.",
                List.of(
                        new Column("EP", REQUIRED, TEXT, "Código del paquete de su perfil.", "EP11A"),
                        new Column("VIA", REQUIRED, TEXT, "Vía de su perfil.", "TRACK 1"),
                        new Column("PROFILE_ID", REQUIRED, TEXT,
                                "Identificador de su perfil. Sirve para leer la hoja: lo que la cuelga es ORDEN.",
                                "17-1.21"),
                        new Column("ORDEN", REQUIRED_VALUE, "Número entero",
                                "El ORDEN de su perfil en la hoja PROFILES. Una ménsula cuyo ORDEN no está en esa vía "
                                        + "sale en el informe.", "2"),
                        new Column("SLOT", REQUIRED, "1, 2 o 3",
                                "Posición de la ménsula en el poste. Al reimportar, cada una se reconoce por su SLOT.",
                                "1", List.of("1", "2", "3")),
                        new Column("CANTILEVER_TYPE", REQUIRED_VALUE, "Código",
                                "Tipo de ménsula (catálogo CantileverType).", "EMT-1"),
                        new Column("STAGGER", OPTIONAL, "Centímetros, número entero con signo",
                                "Descentramiento del hilo respecto al eje de la vía: negativo hacia el poste "
                                        + "(atirantada), positivo al otro lado (empujada).", "-30"),
                        new Column("CATENARY_HEIGHT", OPTIONAL, METRES,
                                "Altura del sistema: del hilo de contacto al sustentador.", "1.4"),
                        new Column("CW_ELEVATION", OPTIONAL, METRES, "Elevación del hilo de contacto.", "0.45"),
                        new Column("CW_HEIGHT", OPTIONAL, METRES + ", 0 o más",
                                "Altura del hilo de contacto sobre el carril.", "5.3"),
                        new Column("WIND_DEFLECTION", OPTIONAL, METRES,
                                "Desplazamiento del hilo por el viento.", "0.25"),
                        new Column("ARM_ANGLE", OPTIONAL, "Grados, de -90 a 90, hasta 3 decimales",
                                "Ángulo del brazo de atirantado, con el signo del descentramiento.", "12.5"),
                        new Column("STEADY_ARM_TYPE", OPTIONAL, "Código",
                                "Tipo del brazo de atirantado (catálogo SteadyArmType).", "BS"),
                        new Column("STEADY_ARM_LENGTH", OPTIONAL, "Milímetros, número entero de 1 a 2000",
                                "Longitud del brazo de atirantado.", "1150"),
                        new Column("ENABLED", REQUIRED, YES_NO_FORMAT,
                                "SI carga la ménsula; NO, o vacía, la deja fuera (y al reimportar se quita del "
                                        + "perfil).", "SI", YES_NO)));
    }

    private static Sheet sectionInsulators() {
        return new Sheet(ProfileMasterParser.SECTION_INSULATORS_SHEET, false, "EP + ESTACION + NOMBRE",
                "STATIONS, TRACKS",
                "Un aislador de sección por fila. La hoja puede faltar; si está, con todas sus columnas obligatorias.",
                List.of(
                        new Column("EP", REQUIRED, TEXT, "Código del paquete.", "EP11A"),
                        new Column("ESTACION", REQUIRED, TEXT, "Código de su estación (NOMBRE de STATIONS).", "MOM"),
                        new Column("NOMBRE", REQUIRED, TEXT, "Nombre del aislador, único en su estación.",
                                "SI W5-W6"),
                        new Column("KP", OPTIONAL, METRES_KP, "Punto kilométrico del aislador.", "7174"),
                        new Column("TIPO_INSTALACION", OPTIONAL, "TRACK_CONNECTION o IN_TRACK",
                                "TRACK_CONNECTION si separa las catenarias de dos vías que conectan por una aguja (lo "
                                        + "normal); IN_TRACK si está en medio de una sola vía.", "TRACK_CONNECTION",
                                List.of("TRACK_CONNECTION", "IN_TRACK")),
                        new Column("VIA", OPTIONAL, TEXT, "Su vía, de su paquete.", "TRACK 1"),
                        new Column("VIA_CONECTADA", OPTIONAL, TEXT,
                                "La otra vía, en un TRACK_CONNECTION; vacía en un IN_TRACK.", "TRACK 1 MOM"),
                        ENABLED));
    }

    private static Sheet sectionInsulatorSwitches() {
        return new Sheet(ProfileMasterParser.SECTION_INSULATOR_SWITCHES_SHEET, false,
                "EP + ESTACION + AISLADOR + CODIGO", "SECTION_INSULATORS",
                "Una aguja por fila, colgada de su aislador repitiendo su paquete, su estación y su nombre. La hoja "
                        + "puede faltar.",
                List.of(
                        new Column("EP", REQUIRED, TEXT, "Código del paquete de su aislador.", "EP11A"),
                        new Column("ESTACION", REQUIRED, TEXT, "Estación de su aislador.", "MOM"),
                        new Column("AISLADOR", REQUIRED, TEXT, "Nombre de su aislador (NOMBRE de SECTION_INSULATORS).",
                                "SI W5-W6"),
                        new Column("CODIGO", REQUIRED, TEXT,
                                "Identificador del plano: W y un número. No se repite en el mismo aislador: al "
                                        + "reimportar, la aguja se reconoce por él.", "W5"),
                        new Column("KP", OPTIONAL, METRES_KP, "Punto kilométrico de la aguja.", "7127"),
                        new Column("TANGENTE", OPTIONAL, "Número entero",
                                "Solo el denominador: 9 para una aguja 1:9, 12 para una 1:12.", "12"),
                        new Column("VIA", OPTIONAL, TEXT, "La vía de la aguja.", "TRACK 1"),
                        new Column("ENABLED", REQUIRED, YES_NO_FORMAT,
                                "Aquí NO decide si se carga: una aguja con NO se importa fuera de servicio. Para "
                                        + "quitar una aguja, se quita su fila.", "SI", YES_NO)));
    }

    private static Sheet disconnectors() {
        return new Sheet(ProfileMasterParser.DISCONNECTORS_SHEET, false, "EP + NOMBRE",
                "STATIONS, TRACKS, PROFILES",
                "Un seccionador por fila. La hoja puede faltar; si está, PROFILE_ID y VIA tienen que estar en la "
                        + "cabecera aunque la celda vaya vacía.",
                List.of(
                        new Column("EP", REQUIRED, TEXT, "Código del paquete.", "EP11A"),
                        new Column("ESTACION", REQUIRED, "Código de estación, o SIN ESTACION",
                                "Su estación, o SIN ESTACION si no es de ninguna (en plena vía, una zona neutra, una "
                                        + "subestación). En blanco no se carga: sería un olvido.", "MOM"),
                        new Column("VIA", HEADER_ONLY, TEXT,
                                "Con poste, la vía que maniobra si no es la del poste (vacía: la del poste). Sin poste, "
                                        + "la suya, de su paquete.", "TRACK 1 MOM"),
                        new Column("VIA_CONECTADA", OPTIONAL, TEXT,
                                "La otra vía de uno que pone dos en paralelo (Disc/PP, LoadB/PP); vacía en los demás. "
                                        + "Nunca la suya.", "TRACK 1"),
                        new Column("PROFILE_ID", HEADER_ONLY, TEXT,
                                "El poste del que cuelga (PROFILE_ID de PROFILES). Vacío, no está en un poste. Un poste "
                                        + "admite varios seccionadores, cada uno en su fila.", "0-1M.03"),
                        new Column("KP_POSTE", OPTIONAL, METRES_KP,
                                "El KP del poste, solo si su PROFILE_ID se repite en la vía o el poste está en dos "
                                        + "vías.", "21.69"),
                        new Column("NOMBRE", REQUIRED, TEXT, "Nombre del seccionador, único en su paquete.",
                                "MOM-03"),
                        new Column("KP", OPTIONAL, METRES_KP,
                                "Su KP, solo sin poste; con poste va vacío (el KP es el del poste).", "702"),
                        new Column("ON_LOAD", REQUIRED, YES_NO_FORMAT, "Si corta en carga.", "SI", YES_NO),
                        new Column("NORMALLY_OPEN", OPTIONAL, "SI, NO o vacía",
                                "SI, normalmente abierto; NO, normalmente cerrado; vacía, sin dato.", "NO", YES_NO),
                        new Column("DRIVE_TYPE", OPTIONAL, "MOTOR, MANUAL o vacía", "Accionamiento.", "MOTOR",
                                List.of("MOTOR", "MANUAL")),
                        new Column("DISCONNECTOR_FUNCTION", REQUIRED, "Código",
                                "Función del seccionador (catálogo DisconnectorFunction, habilitada).", "LoadB/PP"),
                        ENABLED));
    }
}
