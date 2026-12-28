package com.alejandro.mtoconfiguration.service.infraestructure.imports;

import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ExecutionPackageMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileImportReport;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileLovCodes;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileMasterRow;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ExecutionPackageRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository;
import com.alejandro.mtoconfiguration.service.lov.imports.LovMasterImporter;
import com.alejandro.mtoconfiguration.support.PostgresTestDatabase;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/**
 * Importa el maestro de perfiles REAL contra una base de datos real.
 *
 * <p>Los tests unitarios comprueban las reglas con dobles; este comprueba que el fichero
 * que de verdad se va a cargar entra sin pelearse con el esquema. Es donde saldrian a la
 * luz las cosas que ningun doble puede ver: una medida que no cabe en su columna, un KP
 * que se sale de {@code NUMERIC(12,3)}, una LOV que el catalogo no tiene.
 *
 * <p>La segunda pasada es la que justifica los indices unicos de V12: sin ellos el upsert
 * no seria idempotente y reimportar duplicaria 11.715 perfiles.
 */
@SpringBootTest
@DisplayName("Importacion del maestro de perfiles real")
class ProfileMasterImportIT {

    private static final Path PROFILE_MASTER = Path.of("data", "profile-master.xlsx");
    private static final Path LOV_MASTER = Path.of("data", "lov-master.xlsx");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry);
        registry.add("app.lov.seed-on-startup", () -> "false");
    }

    /**
     * Las tablas que toca la importacion, de la hoja a la raiz.
     *
     * <p>Se vacian al terminar porque aqui las altas se CONFIRMAN de verdad: dejarlas
     * puestas romperia a cualquier otro test que diera de alta una via o un perfil con un
     * nombre del maestro, ya que desde V12 hay indices UNIQUE sobre sus claves naturales.
     *
     * <p>El orden importa aunque haya {@code cascade}: {@code reservation} y
     * {@code stock_movement} de mto-stock no existen aqui, pero disconnector si referencia
     * a profile.
     */
    private static final List<String> TABLES = List.of(
            "steady_arm", "cantilever", "disconnector", "profile", "track",
            "section_insulator", "station", "execution_package");

    /**
     * Las empresas NO se limpian.
     *
     * <p>Desde V19 la migracion siembra Syneox —el NIF que declaran los once paquetes— y
     * el catalogo de tipos de entidad comercial. Vaciar esas tablas al terminar borraria
     * datos que la migracion da por puestos, y el siguiente test que los mirase
     * —{@code FlywayMigrationIT}— fallaria por el orden de ejecucion, no por el esquema.
     */

    private static final List<String> LOV_TABLES = List.of(
            "foundation", "foundation_type", "portal", "portal_type",
            "anchorage", "anchorage_foundation", "anchorage_foundation_type",
            "pole_type", "support_type", "cantilever_type", "steady_arm_type",
            "return_support", "disconnector_function", "sectioning",
            "assembly_configuration");

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ProfileMasterImporter importer;
    @Autowired
    private ProfileMasterParser parser;
    @Autowired
    private LovMasterImporter lovImporter;
    @Autowired
    private ExecutionPackageRepository executionPackageRepository;
    @Autowired
    private TrackRepository trackRepository;
    @Autowired
    private ProfileRepository profileRepository;

    @AfterEach
    void limpia() {
        String tables = Stream.of(TABLES, LOV_TABLES).flatMap(List::stream)
                .flatMap(table -> Stream.of(table, table + "_aud"))
                .collect(Collectors.joining(", "));

        jdbcTemplate.execute("truncate table " + tables + " restart identity cascade");
    }

    /**
     * La carga entera, comprobada de una sola pasada.
     *
     * <p>Las cuatro cosas que se miran aqui —que carga, que ningun perfil se queda sin estado,
     * que la clave natural no se repite y que reimportar no crea nada— comparten la misma
     * importacion <b>a proposito</b>. Cada pasada escribe 11.714 perfiles y 14.244 mensulas con
     * una transaccion por elemento; una por asercion eran cuatro pasadas y un cuarto de hora de
     * CI para mirar exactamente las mismas filas. Con {@link SoftAssertions} un fallo no tapa a
     * los otros, que es lo unico que se perdia al juntarlas.
     */
    @Test
    @DisplayName("carga el maestro entero y reimportarlo no crea nada nuevo")
    void importaYEsIdempotente() throws IOException {
        prepara();

        ProfileImportReport first = importMaster(false);

        assertThat(first.getCreated())
                .as("la primera pasada tiene que cargar el maestro: %s", desglose(first))
                .isPositive();

        long profilesAfterFirst = profileRepository.count();
        long tracksAfterFirst = trackRepository.count();

        SoftAssertions comprobaciones = new SoftAssertions();
        // Ninguna fila del maestro puede quedarse por el camino: el maestro se genera ya filtrado
        // (lo que no se puede cargar sale ENABLED=NO y se cuenta aparte), asi que un fallo aqui
        // es un defecto de la carga, no un dato malo.
        comprobaciones.assertThat(first.getFailed())
                .as("ninguna fila del maestro puede fallar: %s", desglose(first))
                .isZero();
        comprobaciones.assertThat(executionPackageRepository.count()).isPositive();
        comprobaciones.assertThat(tracksAfterFirst).isPositive();
        comprobaciones.assertThat(profilesAfterFirst)
                .as("no basta con que entre alguno: tienen que entrar TODOS los cargables, y son "
                        + "los que el maestro marca ENABLED=SI. %s", desglose(first))
                .isEqualTo(perfilesCargables());

        // V34: el nombre completo de cada estacion, tal como lo trae la hoja STATIONS.
        comprobaciones.assertThat(jdbcTemplate.queryForList(
                        "select name || ' = ' || full_name from station where full_name is not null",
                        String.class))
                .as("cada estacion del maestro con NOMBRE_COMPLETO tiene que llegar con el suyo")
                .containsExactlyInAnyOrderElementsOf(nombresCompletos());

        // El fallo silencioso que tapa V12: sin las tres filas de profile_status, el codigo se
        // resuelve a null sin quejarse y el perfil entra con la clave ajena vacia.
        comprobaciones.assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from profile where profile_status_id is null", Integer.class))
                .as("ningun perfil cargado puede quedarse sin estado")
                .isZero();

        // EP9A / HR Track 1 y HR Track 2 llevan dos tramos concatenados, y con ellos 47 y 46
        // codigos de perfil repetidos dentro de la MISMA via: no se parten en dos, van juntos y
        // en orden. Lo que no puede repetirse es la clave natural que fija V18, que incluye el
        // punto kilometrico: dos perfiles con el mismo identificador estan en dos sitios
        // distintos de la via. Comprobar solo (via, identificador) seria comprobar lo contrario
        // de lo que el esquema permite desde V18.
        comprobaciones.assertThat(jdbcTemplate.queryForObject("""
                        select count(*) from (
                            select track_id, upper(profile_id), kilometric_point
                            from profile where deleted = false
                            group by 1, 2, 3 having count(*) > 1
                        ) repetidos
                        """, Integer.class))
                .as("ningun perfil puede repetir identificador Y punto kilometrico en su via")
                .isZero();

        // Las dos relaciones N:M del perfil, contadas contra el maestro. Un perfil puede llevar
        // varios seccionamientos y varios anclajes, y el maestro los escribe separados por '|'.
        //
        // Comprobar solo que el perfil entra no vale: si el importador se quedase con el primer
        // codigo de la celda, o si el mapper reconciliase la coleccion dejando uno, el recuento
        // de perfiles daria exactamente igual y se perderian 850 pertenencias sin un solo error.
        // Por eso se cuentan las FILAS DE LA TABLA DE UNION, que es donde vive el dato.
        comprobaciones.assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from profile_sectioning", Long.class))
                .as("cada seccionamiento del maestro tiene que ser su propia fila")
                .isEqualTo(pertenenciasEsperadas(ProfileLovCodes::sectioning));
        comprobaciones.assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from profile_anchorage", Long.class))
                .as("cada anclaje del maestro tiene que ser su propia fila")
                .isEqualTo(pertenenciasEsperadas(ProfileLovCodes::anchorage));

        // Y que el caso de varios existe de verdad: sin esto, los dos recuentos de arriba
        // cuadrarian igual con un maestro en el que cada perfil llevara un solo codigo, que es
        // justo lo que el modelo N:M vino a arreglar.
        comprobaciones.assertThat(perfilesConVarios("profile_sectioning"))
                .as("el maestro trae perfiles con varios seccionamientos")
                .isPositive();
        comprobaciones.assertThat(perfilesConVarios("profile_anchorage"))
                .as("el maestro trae perfiles con varios anclajes")
                .isPositive();

        // Y las SEIS de un solo valor, por el mismo motivo que las N:M y con el mismo agujero
        // detras: si el mapper dejara de resolver una —o el @Mapping(ignore) se quedara sin su
        // linea en el @AfterMapping— el importador seguiria diciendo 11.938 altas y 0 errores,
        // porque una LOV que no resuelve se guarda como null SIN QUEJARSE. Es el mismo fallo que
        // tapo V12 con profile_status, y el recuento de perfiles no lo ve.
        //
        // 'support_type_id' es el ultimo en llegar (V20) y el que menos filas informa, asi que
        // seria tambien el que mas facil pasaria desapercibido.
        record Lov(String columna, Function<ProfileLovCodes, String> campo) { }
        List<Lov> unaSolaLov = List.of(
                new Lov("anchorage_foundation_id", ProfileLovCodes::anchorageFoundation),
                new Lov("foundation_id", ProfileLovCodes::foundation),
                new Lov("pole_type_id", ProfileLovCodes::poleType),
                new Lov("portal_id", ProfileLovCodes::portal),
                new Lov("return_support_id", ProfileLovCodes::returnSupport),
                new Lov("support_type_id", ProfileLovCodes::supportType),
                new Lov("assembly_configuration_id", ProfileLovCodes::assemblyConfiguration));
        for (Lov lov : unaSolaLov) {
            long esperados = perfilesConCodigo(lov.campo());
            comprobaciones.assertThat(esperados)
                    .as("el maestro tiene que traer algun valor de " + lov.columna())
                    .isPositive();
            comprobaciones.assertThat(jdbcTemplate.queryForObject(
                            "select count(*) from profile where " + lov.columna() + " is not null",
                            Long.class))
                    .as("cada codigo de " + lov.columna() + " del maestro tiene que llegar a la tabla")
                    .isEqualTo(esperados);
        }
        // Las coordenadas (V36): solo las trae la Linha Rubi, de sus 'Coord. X' / 'Coord. Y' convertidas a
        // WGS 84, y todas caen en Oporto y Vila Nova de Gaia. El primer apoyo situado de la via 1, junto
        // a Casa da Música; lo demas del maestro, sin coordenadas. De las 443 de la via 2, 16 no estan en
        // el libro: las declara topology.yml, copiadas del plano (del 3703CCA36 al 3703CCA66).
        comprobaciones.assertThat(jdbcTemplate.queryForList("""
                        select ep.name || ' / ' || t.name || ': ' || count(*)
                        from profile p join track t on t.id = p.track_id
                        join execution_package ep on ep.id = t.execution_package_id
                        where p.latitude is not null group by ep.name, t.name order by 1
                        """, String.class))
                .as("los perfiles con coordenadas, por via")
                .containsExactly("EP RUBI Casa da Musica - Santo Ovidio / TRACK 1: 441",
                        "EP RUBI Casa da Musica - Santo Ovidio / TRACK 2: 443");
        comprobaciones.assertThat(jdbcTemplate.queryForObject("""
                        select count(*) from profile
                        where latitude is not null
                          and (latitude not between 41.11 and 41.17 or longitude not between -8.64 and -8.60)
                        """, Long.class))
                .as("coordenadas fuera de Oporto y Vila Nova de Gaia").isZero();
        comprobaciones.assertThat(jdbcTemplate.queryForList("""
                        select latitude || ' ' || longitude from profile p join track t on t.id = p.track_id
                        join execution_package ep on ep.id = t.execution_package_id
                        where ep.name like 'EP RUBI%' and t.name = 'TRACK 1' and p.profile_id = '3503CCA35'
                        """, String.class))
                .containsExactly("41.158144 -8.629245");
        comprobaciones.assertAll();

        // Un poste de un EP situado a mano por la API: el maestro no dice nada de sus coordenadas, y
        // reimportarlo no se las puede quitar.
        Long situadoAMano = jdbcTemplate.queryForObject("""
                select min(p.id) from profile p join track t on t.id = p.track_id
                join execution_package ep on ep.id = t.execution_package_id where ep.name not like 'EP RUBI%'
                """, Long.class);
        jdbcTemplate.update("update profile set latitude = 31.669342, longitude = 34.574119 where id = ?",
                situadoAMano);

        ProfileImportReport second = importMaster(false);

        assertThat(jdbcTemplate.queryForList("select latitude || ' ' || longitude from profile where id = ?",
                String.class, situadoAMano))
                .as("las coordenadas puestas a mano sobreviven a reimportar un maestro que no las trae")
                .containsExactly("31.669342 34.574119");
        assertThat(jdbcTemplate.queryForObject("select count(*) from profile where latitude is not null",
                Long.class))
                .as("y las de la Linha Rubi siguen todas").isEqualTo(441 + 427 + 1);

        SoftAssertions segundaPasada = new SoftAssertions();
        segundaPasada.assertThat(second.getCreated())
                .as("reimportar el mismo fichero no puede crear nada.%n"
                        + "  primera pasada: %s%n"
                        + "  segunda pasada: %s", desglose(first), desglose(second))
                .isZero();
        // Y tampoco puede fallar. Sin esta linea la idempotencia daba verde mientras las
        // 11.714 modificaciones reventaban una por una: crear cero es lo que se esperaba,
        // pero lo estaba consiguiendo por no llegar a escribir nada.
        segundaPasada.assertThat(second.getFailed())
                .as("la segunda pasada tiene que MODIFICAR, no fallar: %s", desglose(second))
                .isZero();
        segundaPasada.assertThat(second.getUpdated() + second.getUnchanged())
                .as("y volver a ver TODO lo que cargo la primera: %s", desglose(second))
                .isEqualTo(first.getCreated());

        // Paquete, estacion y via tienen que salir SIN CAMBIOS, no modificados. No es un matiz
        // del informe: modificar uno de los tres materializa su subarbol entero —el DTO anida
        // tracks, stations, profiles y cantilevers— y con el maestro cargado eso son horas.
        // Contarlos como 'updated' seria la senal de que la comparacion de InfrastructureUpsertService
        // ha dejado de detectar que no hay nada que escribir.
        List<String> sinHijos = List.of(ProfileImportReport.EXECUTION_PACKAGE,
                ProfileImportReport.STATION, ProfileImportReport.TRACK);
        // Antes de mirar los recuentos, que los recuentos existan. Si la segunda pasada revienta
        // —paso: la comparacion tocaba una asociacion LAZY sobre una entidad detached— byEntity
        // se queda vacio y un get() directo da un NullPointer que no dice absolutamente nada de
        // lo que ha fallado. El desglose, en cambio, enseña que solo hay errores.
        segundaPasada.assertThat(second.getByEntity())
                .as("la segunda pasada no ha llegado a contar nada: %s", desglose(second))
                .containsKeys(sinHijos.toArray(String[]::new));
        segundaPasada.assertAll();

        for (String entidad : sinHijos) {
            segundaPasada.assertThat(second.getByEntity().get(entidad).getUpdated())
                    .as("reimportar el mismo maestro no puede reescribir ningun %s: %s",
                            entidad, desglose(second))
                    .isZero();
            segundaPasada.assertThat(second.getByEntity().get(entidad).getUnchanged())
                    .as("%s tiene que contarse como 'sin cambios': %s", entidad, desglose(second))
                    .isEqualTo(first.getByEntity().get(entidad).getCreated());
        }
        segundaPasada.assertAll();
        assertThat(profileRepository.count())
                .as("los perfiles no pueden duplicarse: para eso estan los indices unicos de V12")
                .isEqualTo(profilesAfterFirst);
        assertThat(trackRepository.count()).isEqualTo(tracksAfterFirst);
    }

    /**
     * Una base cargada con un maestro anterior a {@code V34} tiene sus estaciones sin nombre completo,
     * y reimportar el maestro de ahora, que trae {@code NOMBRE_COMPLETO}, tiene que ponerselo: es como se
     * rellena un entorno que ya existia. La estacion se modifica, no se crea otra.
     */
    @Test
    @DisplayName("reimportar con NOMBRE_COMPLETO lo pone en las estaciones cargadas sin el")
    void reimportarPoneElNombreCompleto() throws IOException {
        importLovMaster();
        Map<String, List<String[]>> hojas = new LinkedHashMap<>(maestroConSeccionadores());
        ProfileImportReport antiguo = importer.importFrom(workbook(hojas), false);
        assertThat(antiguo.getFailed()).as("%s", desglose(antiguo)).isZero();
        assertThat(jdbcTemplate.queryForList("select full_name from station where name = 'STA IT'", String.class))
                .containsExactly((String) null);

        hojas.put(ProfileMasterParser.STATIONS_SHEET, List.of(
                new String[]{"EP", "NOMBRE", "NOMBRE_COMPLETO"},
                new String[]{"EPIT", "STA IT", "Estacion de la prueba"}));
        ProfileImportReport nuevo = importer.importFrom(workbook(hojas), false);

        assertThat(nuevo.getFailed()).as("%s", desglose(nuevo)).isZero();
        assertThat(nuevo.outcomeOf(ProfileImportReport.STATION).getUpdated()).as("%s", desglose(nuevo)).isEqualTo(1);
        assertThat(nuevo.outcomeOf(ProfileImportReport.STATION).getCreated()).as("%s", desglose(nuevo)).isZero();
        assertThat(jdbcTemplate.queryForList("select full_name from station where name = 'STA IT'", String.class))
                .containsExactly("Estacion de la prueba");
    }

    @Test
    @DisplayName("la simulacion no escribe nada")
    void laSimulacionNoEscribe() throws IOException {
        prepara();

        ProfileImportReport report = importMaster(true);

        assertThat(report.dryRun()).isTrue();
        assertThat(report.getCreated())
                .as("la simulacion recorre lo mismo y cuenta igual")
                .isPositive();
        assertThat(profileRepository.count())
                .as("dryRun no puede tocar la base de datos")
                .isZero();
        assertThat(executionPackageRepository.count()).isZero();
    }

    /**
     * La hoja DISCONNECTORS de punta a punta, contra la base.
     *
     * <p>El maestro real la trae vacia mientras no se revise el plano de seccionamiento, asi que
     * aqui se construye uno minimo: un paquete, una estacion, una via de dos tramos que repite un
     * poste y cuatro seccionadores, uno en un poste, otro en el poste repetido, otro sin poste y otro
     * sin poste y sin estacion ({@code SIN ESTACION}); el primero y el tercero ponen su via en
     * paralelo con la otra de la estacion. Es lo que ningun doble ve: que KP_POSTE elige el poste
     * bueno de los dos, que el KP y la via propios y la via conectada llegan a sus columnas, que la
     * segunda pasada compara sobre una entidad detached sin reventar y dice "sin cambios", que la
     * clave es el paquete y el nombre (quitarle la estacion en la hoja modifica el mismo seccionador),
     * y que un poste ocupado se dice con el nombre de quien lo ocupa.
     */
    @Test
    @DisplayName("carga los seccionadores de la hoja DISCONNECTORS, y reimportarlos no cambia nada")
    void cargaLosSeccionadores() throws IOException {
        importLovMaster();
        Map<String, List<String[]>> hojas = maestroConSeccionadores();

        ProfileImportReport first = importer.importFrom(workbook(hojas), false);

        assertThat(first.getFailed()).as("%s", desglose(first)).isZero();
        assertThat(first.outcomeOf(ProfileImportReport.DISCONNECTOR).getCreated())
                .as("%s", desglose(first))
                .isEqualTo(4);

        Long via1 = viaDelMaestroMinimo("TRACK 1");
        Long via2 = viaDelMaestroMinimo("TRACK 2");
        SoftAssertions carga = new SoftAssertions();
        carga.assertThat(seccionador("STA-01").get("conectada"))
                .as("la via conectada de uno en un poste: es suya, no del poste").isEqualTo(via2);
        Map<String, Object> enElPosteRepetido = seccionador("STA-02");
        carga.assertThat(enElPosteRepetido.get("poste")).isEqualTo("1-1.01");
        carga.assertThat((BigDecimal) enElPosteRepetido.get("kp_poste"))
                .as("de los dos postes 1-1.01 de la via, el que dice KP_POSTE")
                .isEqualByComparingTo("5000");
        carga.assertThat(enElPosteRepetido.get("kp")).as("con poste, el KP es el del perfil").isNull();
        carga.assertThat(enElPosteRepetido.get("via")).isNull();
        carga.assertThat(enElPosteRepetido.get("en_carga")).isEqualTo(false);
        carga.assertThat(enElPosteRepetido.get("abierto")).isEqualTo(true);
        carga.assertThat(enElPosteRepetido.get("accionamiento")).isEqualTo("MANUAL");
        carga.assertThat(enElPosteRepetido.get("funcion")).isEqualTo("ED");
        carga.assertThat(enElPosteRepetido.get("conectada")).isNull();

        Map<String, Object> sinPoste = seccionador("STA-03");
        carga.assertThat(sinPoste.get("poste")).isNull();
        carga.assertThat((BigDecimal) sinPoste.get("kp")).isEqualByComparingTo("98375.5");
        carga.assertThat(sinPoste.get("via")).isEqualTo(via1);
        carga.assertThat(sinPoste.get("conectada")).isEqualTo(via2);
        carga.assertThat(sinPoste.get("abierto")).as("NORMALLY_OPEN vacia es 'sin dato'").isNull();
        carga.assertThat(sinPoste.get("accionamiento")).isNull();
        carga.assertThat(sinPoste.get("estacion")).isEqualTo("STA IT");

        Map<String, Object> sinEstacion = seccionador("STA-04");
        carga.assertThat(sinEstacion.get("estacion")).as("SIN ESTACION no es de ninguna").isNull();
        carga.assertThat(sinEstacion.get("poste")).isNull();
        carga.assertThat(sinEstacion.get("via")).as("su via es lo que lo situa").isEqualTo(via2);
        carga.assertThat((BigDecimal) sinEstacion.get("kp")).isEqualByComparingTo("98400");
        carga.assertAll();

        ProfileImportReport second = importer.importFrom(workbook(hojas), false);

        assertThat(second.getFailed()).as("%s", desglose(second)).isZero();
        assertThat(second.outcomeOf(ProfileImportReport.DISCONNECTOR).getUnchanged())
                .as("reimportar la misma hoja no puede reescribir ningun seccionador: %s", desglose(second))
                .isEqualTo(4);

        // La clave es el paquete y el nombre: quitarle la estacion en la hoja modifica el mismo
        // seccionador, en vez de dar de alta otro con su nombre.
        Object idSinPoste = sinPoste.get("id");
        hojas.get(ProfileMasterParser.DISCONNECTORS_SHEET).get(3)[1] = "SIN ESTACION";
        ProfileImportReport withoutStation = importer.importFrom(workbook(hojas), false);

        assertThat(withoutStation.getFailed()).as("%s", desglose(withoutStation)).isZero();
        assertThat(withoutStation.outcomeOf(ProfileImportReport.DISCONNECTOR).getUpdated())
                .as("%s", desglose(withoutStation))
                .isEqualTo(1);
        assertThat(seccionador("STA-03")).containsEntry("id", idSinPoste).containsEntry("estacion", null);

        // Renombrar en la hoja uno ya cargado es, para la clave natural, otro seccionador: el de
        // antes sigue en su poste, y el informe tiene que decir cual es. Un poste admite varios (V29),
        // pero no uno que la hoja ya no tiene.
        hojas.get(ProfileMasterParser.DISCONNECTORS_SHEET).get(1)[6] = "STA-01B";
        ProfileImportReport renamed = importer.importFrom(workbook(hojas), false);

        assertThat(renamed.getErrors())
                .extracting(ProfileImportReport.ItemError::reference)
                .containsExactly("EPIT / STA-01B");
        assertThat(renamed.getErrors().getFirst().message()).contains("'STA-01'");
        assertThat(jdbcTemplate.queryForObject("select count(*) from disconnector where deleted = false",
                Integer.class)).isEqualTo(4);
    }

    /**
     * Reimportar el libro cuando cambia, con los guardas del borrado delante
     * ({@code DeletionGuard}, {@code LiveParentGuard}).
     *
     * <p>Borrar un maestro con algo vivo colgando, o quitarlo del {@code PUT} de su padre, es un 409.
     * La importacion escribe por los mismos servicios, asi que la pregunta es si puede chocar con
     * el. No puede, y esto lo fija con los dos casos que importan:
     * <ul>
     *   <li><b>el libro cambia datos</b>: otro tipo de poste, otra mensula, una mensula de menos en
     *       un poste que ademas lleva un seccionador. La unica coleccion que la importacion manda
     *       entera es la de mensulas de un perfil (y las agujas de un aislador), que son hijos
     *       propios: la mensula que ya no viene se borra con su brazo, y nada lo impide;</li>
     *   <li><b>el libro trae filas de menos</b>: un perfil con un seccionador en su poste, una via
     *       y varios seccionadores. La importacion solo da de alta y modifica; lo que esta en la
     *       base y no viene en el libro <b>se queda como estaba</b>. No lo borra, y por eso no hay
     *       409 ni fila fallida: quien quiera quitarlo lo borra por la API.</li>
     * </ul>
     */
    @Test
    @DisplayName("reimportar el libro con cambios entra entero, y lo que el libro ya no trae se queda en la base")
    void reimportarConCambiosYConFilasDeMenos() throws IOException {
        importLovMaster();
        Map<String, List<String[]>> hojas = new LinkedHashMap<>(maestroConSeccionadores());
        hojas.put(ProfileMasterParser.PROFILES_SHEET, new java.util.ArrayList<>(List.of(
                new String[]{"EP", "VIA", "PROFILE_ID", "KP", "ORDEN", "PROFILE_STATUS", "ENABLED", "POLE_TYPE"},
                new String[]{"EPIT", "TRACK 1", "1-1.01", "100", "1", "DEFINITIVE", "SI", "2HEB-240"},
                // El poste del seccionador STA-01.
                new String[]{"EPIT", "TRACK 1", "1-1.02", "150", "2", "DEFINITIVE", "SI", "2HEB-240"},
                new String[]{"EPIT", "TRACK 1", "1-1.01", "5000", "3", "DEFINITIVE", "SI", "2HEB-240"})));
        hojas.put(ProfileMasterParser.CANTILEVERS_SHEET, new java.util.ArrayList<>(List.of(
                new String[]{"EP", "VIA", "PROFILE_ID", "ORDEN", "SLOT", "CANTILEVER_TYPE", "CW_HEIGHT",
                        "STEADY_ARM_TYPE", "STEADY_ARM_LENGTH", "ENABLED"},
                new String[]{"EPIT", "TRACK 1", "1-1.02", "2", "1", "C3-LONG", "5.3", "BC", "1000", "SI"},
                new String[]{"EPIT", "TRACK 1", "1-1.02", "2", "2", "C3-SHORT", "5.3", "BS", "1200", "SI"})));

        ProfileImportReport first = importer.importFrom(workbook(hojas), false);

        assertThat(first.getFailed()).as("%s", desglose(first)).isZero();
        assertThat(vivas("cantilever")).isEqualTo(2);
        assertThat(vivas("steady_arm")).isEqualTo(2);
        Object poste = seccionador("STA-01").get("poste");
        assertThat(poste).isEqualTo("1-1.02");

        // --- El libro cambia datos: otro tipo de poste, otra mensula y una mensula de menos. ---
        hojas.get(ProfileMasterParser.PROFILES_SHEET).get(2)[7] = "2HEB-240 V";
        hojas.get(ProfileMasterParser.CANTILEVERS_SHEET).get(1)[5] = "DELTA";
        hojas.get(ProfileMasterParser.CANTILEVERS_SHEET).remove(2);
        long antesDeCambiar = ultimoEvento();

        ProfileImportReport changed = importer.importFrom(workbook(hojas), false);

        assertThat(changed.getFailed()).as("%s", desglose(changed)).isZero();
        // Un perfil no tiene «sin cambios»: reimportarlo es siempre una modificacion.
        assertThat(changed.outcomeOf(ProfileImportReport.PROFILE).getUpdated())
                .as("%s", desglose(changed))
                .isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("""
                select pt.code from profile p join pole_type pt on pt.id = p.pole_type_id
                where p.profile_id = '1-1.02' and p.deleted = false
                """, String.class)).isEqualTo("2HEB-240 V");
        assertThat(vivas("cantilever")).as("la mensula que ya no viene se borra").isEqualTo(1);
        assertThat(vivas("steady_arm")).as("y su brazo con ella").isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                select ct.code from cantilever c join cantilever_type ct on ct.id = c.cantilever_type_id
                where c.deleted = false
                """, String.class)).isEqualTo("DELTA");
        assertThat(eventosDesde(antesDeCambiar))
                .contains("profile.updated", "cantilever.deleted", "steady-arm.deleted")
                .doesNotContain("profile.deleted", "disconnector.deleted");
        assertThat(seccionador("STA-01").get("poste")).as("el seccionador sigue en su poste").isEqualTo(poste);

        // --- El libro trae filas de menos: el poste del seccionador, una via y tres seccionadores. ---
        hojas.get(ProfileMasterParser.PROFILES_SHEET).remove(2);
        hojas.put(ProfileMasterParser.CANTILEVERS_SHEET, List.<String[]>of(
                new String[]{"EP", "VIA", "PROFILE_ID", "SLOT", "ENABLED"}));
        hojas.put(ProfileMasterParser.TRACKS_SHEET, List.of(
                new String[]{"EP", "NOMBRE", "ESTACIONES", "ENABLED"},
                new String[]{"EPIT", "TRACK 1", "STA IT", "SI"}));
        List<String[]> seccionadores = hojas.get(ProfileMasterParser.DISCONNECTORS_SHEET);
        // Queda solo STA-02, que no nombra ni el poste ni la via que el libro ya no trae.
        hojas.put(ProfileMasterParser.DISCONNECTORS_SHEET, List.of(seccionadores.get(0), seccionadores.get(2)));
        long antesDeQuitar = ultimoEvento();

        ProfileImportReport smaller = importer.importFrom(workbook(hojas), false);

        assertThat(smaller.getFailed())
                .as("lo que falta no se borra, asi que nada choca con el 409: %s", desglose(smaller))
                .isZero();
        assertThat(smaller.getCreated()).as("%s", desglose(smaller)).isZero();
        assertThat(vivas("profile")).as("el perfil que ya no viene sigue vivo").isEqualTo(3);
        assertThat(vivas("track")).as("y la via").isEqualTo(2);
        assertThat(vivas("disconnector")).as("y los seccionadores").isEqualTo(4);
        assertThat(vivas("cantilever")).as("y la mensula del perfil que ya no viene").isEqualTo(1);
        assertThat(vivas("steady_arm")).isEqualTo(1);
        assertThat(seccionador("STA-01").get("poste")).isEqualTo(poste);
        assertThat(eventosDesde(antesDeQuitar)).as("ningun borrado").noneMatch(evento -> evento.endsWith(".deleted"));
    }

    private int vivas(String tabla) {
        return jdbcTemplate.queryForObject(
                "select count(*) from " + tabla + " where deleted = false", Integer.class);
    }

    private long ultimoEvento() {
        return jdbcTemplate.queryForObject(
                "select coalesce(max(sequence_number), 0) from outbox_message", Long.class);
    }

    /** Los eventos escritos despues de esa marca, sin repetir: {@code cantilever.deleted}. */
    private List<String> eventosDesde(long marca) {
        return jdbcTemplate.queryForList("""
                select distinct replace(routing_key, 'mto.master-data.', '')
                  from outbox_message where sequence_number > ?
                """, String.class, marca);
    }

    /**
     * Recuento por entidad en una linea, para que un fallo de idempotencia diga QUE se ha
     * creado y no solo cuanto. Con 11.714 perfiles, "esperaba 0 y fue 831" no permite ni
     * empezar a mirar; "Profile creados=831" apunta al sitio.
     */
    private static String desglose(ProfileImportReport report) {
        String entidades = report.getByEntity().entrySet().stream()
                .map(entry -> "%s[+%d ~%d =%d]".formatted(entry.getKey(),
                        entry.getValue().getCreated(), entry.getValue().getUpdated(),
                        entry.getValue().getUnchanged()))
                .collect(Collectors.joining(" "));
        String errores = report.getErrors().stream()
                .limit(3)
                .map(error -> "fila %d %s: %s".formatted(error.row(), error.reference(), error.message()))
                .collect(Collectors.joining(" | "));
        return "%s mensulas=%d saltadas=%d fallidas=%d%s".formatted(
                entidades, report.getCantileversWritten(), report.getSkippedDisabled(),
                report.getFailed(), errores.isEmpty() ? "" : " -> " + errores);
    }

    /**
     * Deja el entorno listo, o salta el test si el maestro todavia es un borrador.
     *
     * <p>Los metadatos de los paquetes no estan en los workbooks: los declara una persona en
     * {@code data/tools/topology.yml}. Mientras esa declaracion no este completa, el maestro
     * trae marcadores de relleno y {@code ExecutionPackageValidator} rechaza los paquetes, con
     * lo que no se carga NADA. Saltar es lo honesto: el test no puede comprobar una carga que
     * aun no se puede hacer, y fallar solo diria que el fichero de declaracion sigue a medias,
     * que ya se sabe.
     *
     * <p>Se exigen TODOS los paquetes, no uno cualquiera. Con un solo paquete declarado los
     * cuatro tests pasarian sin haber cargado los otros diez, y {@code hojaConDosTramos} —que
     * existe para EP9A— daria verde sin que EP9A hubiera entrado. Un verde asi es peor que un
     * salto, porque parece una comprobacion.
     *
     * <p>Y la condicion es la de verdad, no "alguien ha escrito un NIF": el validador tambien
     * exige que la fecha de fin sea posterior a la de inicio, y la plantilla sembrada deja las
     * dos en 1970-01-01. Con solo mirar el NIF, el test se ponia a correr contra un maestro que
     * seguia sin poder cargarse.
     */
    private void prepara() throws IOException {
        assumeThat(Files.isReadable(PROFILE_MASTER))
                .as("data/profile-master.xlsx tiene que estar generado")
                .isTrue();

        List<ExecutionPackageMasterRow> paquetes = enabledPackages();
        assumeThat(paquetes).as("el maestro no trae ningun paquete activo").isNotEmpty();

        List<String> incompletos = paquetes.stream()
                .filter(row -> !esDeclaracionCompleta(row))
                .map(ExecutionPackageMasterRow::code)
                .toList();
        assumeThat(incompletos)
                .as("topology.yml todavia es un borrador: a estos paquetes les falta el NIF de "
                        + "la empresa o la fecha de fin posterior a la de inicio, asi que el "
                        + "maestro no se puede cargar")
                .isEmpty();

        List<String> companies = paquetes.stream()
                .map(ExecutionPackageMasterRow::companyIdentificationNumber)
                .distinct()
                .toList();
        seedCompanies(companies);

        // El catalogo va PRIMERO: los perfiles referencian sus codigos, y una LOV que no
        // esta se resuelve a null en silencio.
        importLovMaster();
    }

    /** Los paquetes cargables que declara el maestro. */
    private List<ExecutionPackageMasterRow> enabledPackages() throws IOException {
        try (InputStream in = Files.newInputStream(PROFILE_MASTER)) {
            return parser.parseAll(in).executionPackages().stream()
                    .filter(ExecutionPackageMasterRow::enabled)
                    .toList();
        }
    }

    /**
     * Cuantos perfiles tiene que cargar el maestro.
     *
     * <p>Se cuenta del fichero, no de una constante: el maestro se regenera y el numero cambia.
     * Y se compara el total, no "que entre alguno": con {@code isPositive()}, 11.091 de los
     * 11.714 perfiles se caian con la misma excepcion sin que ninguna asercion lo dijera. Lo que
     * acabo delatandolo fue la idempotencia, que habla de otra cosa.
     */
    /**
     * Cuantas filas tiene que tener una tabla de union, contadas sobre el maestro.
     *
     * <p>Una celda multivalor del maestro lleva los codigos separados por {@code '|'} —el
     * separador no puede ser el espacio, porque hay codigos del catalogo que lo llevan dentro—,
     * y cada uno es una pertenencia. Se cuentan aqui y no se fija un numero a mano para que el
     * test siga valiendo cuando el maestro se regenere.
     */
    private long pertenenciasEsperadas(Function<ProfileLovCodes, String> campo) throws IOException {
        try (InputStream in = Files.newInputStream(PROFILE_MASTER)) {
            return parser.parseAll(in).profiles().stream()
                    .filter(ProfileMasterRow::enabled)
                    .map(row -> campo.apply(row.lov()))
                    .filter(codes -> codes != null && !codes.isBlank())
                    .flatMap(codes -> Arrays.stream(codes.trim().split("\\|")))
                    .filter(code -> !code.isBlank())
                    .count();
        }
    }

    /**
     * Cuantos perfiles trae el maestro con un valor en esa columna de una sola LOV.
     *
     * <p>Hermana de {@link #pertenenciasEsperadas}, y separada a proposito: aquella parte la
     * celda por {@code '|'} porque cuenta pertenencias, y aqui la celda es UN codigo. Si el dia
     * de manana el origen escribiera dos en una de estas columnas, contarlos como uno es lo
     * correcto: la clave ajena solo admite uno y el importador fallaria esa fila.
     */
    private long perfilesConCodigo(Function<ProfileLovCodes, String> campo) throws IOException {
        try (InputStream in = Files.newInputStream(PROFILE_MASTER)) {
            return parser.parseAll(in).profiles().stream()
                    .filter(ProfileMasterRow::enabled)
                    .map(row -> campo.apply(row.lov()))
                    .filter(code -> code != null && !code.isBlank())
                    .count();
        }
    }

    /** Perfiles con mas de una fila en esa tabla de union. */
    private int perfilesConVarios(String tabla) {
        return jdbcTemplate.queryForObject(
                "select count(*) from (select profile_id from " + tabla
                        + " group by profile_id having count(*) > 1) varios", Integer.class);
    }

    /** {@code NOMBRE = NOMBRE_COMPLETO} de cada estacion de la hoja STATIONS que trae el suyo. */
    private List<String> nombresCompletos() throws IOException {
        try (InputStream in = Files.newInputStream(PROFILE_MASTER)) {
            return parser.parseAll(in).stations().stream()
                    .filter(row -> row.fullName() != null && !row.fullName().isBlank())
                    .map(row -> row.name() + " = " + row.fullName())
                    .toList();
        }
    }

    private long perfilesCargables() throws IOException {
        try (InputStream in = Files.newInputStream(PROFILE_MASTER)) {
            return parser.parseAll(in).profiles().stream()
                    .filter(ProfileMasterRow::enabled)
                    .count();
        }
    }

    /** Lo que ExecutionPackageValidator va a exigir, comprobado antes de intentar cargar. */
    private static boolean esDeclaracionCompleta(ExecutionPackageMasterRow row) {
        return row.companyIdentificationNumber() != null
                && !row.companyIdentificationNumber().isBlank()
                && row.startDate() != null
                && row.endDate() != null
                && row.endDate().isAfter(row.startDate());
    }

    /**
     * Las empresas vienen de un maestro externo y no se dan de alta aqui, asi que en una base
     * limpia no existen y el paquete se quedaria sin {@code companyId}. Se siembran con SQL
     * para que el test pruebe la importacion y no la ausencia de datos de referencia.
     */
    /**
     * Rellena las empresas que el maestro declara y la migracion no siembra.
     *
     * <p>Desde V19, el NIF de los once paquetes —B10744258, Syneox— ya viene puesto, asi
     * que en la practica esto no inserta nada: la carga se prueba contra la fila de
     * verdad, que es lo que se quiere. Sigue aqui para que declarar un NIF nuevo en
     * {@code topology.yml} no rompa el test antes de que a nadie le de tiempo a darlo de
     * alta donde toque.
     *
     * <p>El conflicto se resuelve por {@code identification_number} y no por {@code id}:
     * la fila sembrada tiene su propio id, asi que insertar una copia con id negativo no
     * chocaria por id —chocaria por el NIF, que es UNIQUE— y la sentencia moriria.
     */
    private void seedCompanies(List<String> identificationNumbers) {
        jdbcTemplate.update("""
                insert into comercial_entity_type (id, code, description, enabled,
                        create_date, create_user, version_date, version_user, version_number)
                values (-1, 'IT-CET', 'Tipo de entidad para el test', true,
                        now(), 'test', now(), 'test', 1)
                on conflict (id) do nothing
                """);

        for (int index = 0; index < identificationNumbers.size(); index++) {
            jdbcTemplate.update("""
                    insert into business_entity (id, name, code, identification_number,
                            comercial_entity_type_id, deleted,
                            create_date, create_user, version_date, version_user, version_number)
                    values (?, ?, ?, ?, -1, false, now(), 'test', now(), 'test', 1)
                    on conflict (identification_number) do nothing
                    """, -(index + 1L), "Empresa " + (index + 1), "IT-" + (index + 1),
                    identificationNumbers.get(index));
        }
    }

    /**
     * Un maestro minimo con las hojas que exige el parser. Lo que cuenta es la via: dos tramos
     * concatenados que repiten el poste 1-1.01 en los KP 100 y 5000, como EP9A en el maestro real.
     */
    private static Map<String, List<String[]>> maestroConSeccionadores() {
        Map<String, List<String[]>> hojas = new LinkedHashMap<>();
        hojas.put(ProfileMasterParser.EPS_SHEET, List.of(
                new String[]{"EP", "NOMBRE", "INITIAL_PACKAGE", "LENGTH", "START_DATE", "END_DATE",
                        "COMPANY_ID_NUMBER", "ENABLED"},
                // B10744258 es la empresa que siembra V19.
                new String[]{"EPIT", "EP IT SECCIONADORES", "NO", "1000", "2018-01-01", "2020-01-01",
                        "B10744258", "SI"}));
        hojas.put(ProfileMasterParser.STATIONS_SHEET, List.of(
                new String[]{"EP", "NOMBRE"},
                new String[]{"EPIT", "STA IT"}));
        hojas.put(ProfileMasterParser.TRACKS_SHEET, List.of(
                new String[]{"EP", "NOMBRE", "ESTACIONES", "ENABLED"},
                new String[]{"EPIT", "TRACK 1", "STA IT", "SI"},
                new String[]{"EPIT", "TRACK 2", "STA IT", "SI"}));
        hojas.put(ProfileMasterParser.PROFILES_SHEET, List.of(
                new String[]{"EP", "VIA", "PROFILE_ID", "KP", "ORDEN", "PROFILE_STATUS", "ENABLED"},
                new String[]{"EPIT", "TRACK 1", "1-1.01", "100", "1", "DEFINITIVE", "SI"},
                new String[]{"EPIT", "TRACK 1", "1-1.02", "150", "2", "DEFINITIVE", "SI"},
                new String[]{"EPIT", "TRACK 1", "1-1.01", "5000", "3", "DEFINITIVE", "SI"}));
        hojas.put(ProfileMasterParser.CANTILEVERS_SHEET, List.<String[]>of(
                new String[]{"EP", "VIA", "PROFILE_ID", "SLOT", "ENABLED"}));
        hojas.put(ProfileMasterParser.DISCONNECTORS_SHEET, List.of(
                new String[]{"EP", "ESTACION", "VIA", "VIA_CONECTADA", "PROFILE_ID", "KP_POSTE", "NOMBRE", "KP",
                        "ON_LOAD", "NORMALLY_OPEN", "DRIVE_TYPE", "DISCONNECTOR_FUNCTION", "ENABLED"},
                new String[]{"EPIT", "STA IT", "TRACK 1", "TRACK 2", "1-1.02", "", "STA-01", "", "SI", "NO",
                        "MOTOR", "Disc/IO", "SI"},
                new String[]{"EPIT", "STA IT", "TRACK 1", "", "1-1.01", "5000", "STA-02", "", "NO", "SI",
                        "MANUAL", "ED", "SI"},
                new String[]{"EPIT", "STA IT", "TRACK 1", "Track 2", "", "", "STA-03", "98375.5", "SI", "", "",
                        "Disc/IO", "SI"},
                new String[]{"EPIT", "SIN ESTACION", "TRACK 2", "", "", "", "STA-04", "98400", "NO", "NO",
                        "MANUAL", "Disc/IO", "SI"}));
        return hojas;
    }

    /** La primera fila de cada hoja es su cabecera. */
    private static InputStream workbook(Map<String, List<String[]>> hojas) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            hojas.forEach((nombre, filas) -> {
                Sheet sheet = workbook.createSheet(nombre);
                for (int index = 0; index < filas.size(); index++) {
                    Row row = sheet.createRow(index);
                    String[] valores = filas.get(index);
                    for (int column = 0; column < valores.length; column++) {
                        row.createCell(column).setCellValue(valores[column]);
                    }
                }
            });
            workbook.write(out);
        }
        return new ByteArrayInputStream(out.toByteArray());
    }

    /**
     * Un seccionador del paquete del maestro minimo, por su nombre, con su estacion, su poste y su
     * funcion por codigo. Por el paquete y no por la estacion, que es opcional.
     */
    private Map<String, Object> seccionador(String nombre) {
        return jdbcTemplate.queryForMap("""
                select d.id, s.name as estacion, p.profile_id as poste, p.kilometric_point as kp_poste,
                       d.kilometric_point as kp, d.track_id as via, d.connected_track_id as conectada,
                       d.onload as en_carga, d.normally_open as abierto,
                       d.drive_type as accionamiento, f.code as funcion
                from disconnector d
                left join station s on s.id = d.station_id
                left join profile p on p.id = d.profile_id
                left join track pt on pt.id = p.track_id
                left join track t on t.id = d.track_id
                left join disconnector_function f on f.id = d.disconnector_function_id
                join execution_package e
                     on e.id = coalesce(s.execution_package_id, pt.execution_package_id, t.execution_package_id)
                where e.name = 'EP IT SECCIONADORES' and d.name = ? and d.deleted = false
                """, nombre);
    }

    /** Una via del maestro minimo de {@link #maestroConSeccionadores()}, por su nombre. */
    private Long viaDelMaestroMinimo(String nombre) {
        return jdbcTemplate.queryForObject("""
                select t.id from track t join execution_package e on e.id = t.execution_package_id
                where e.name = 'EP IT SECCIONADORES' and t.name = ?
                """, Long.class, nombre);
    }

    private ProfileImportReport importMaster(boolean dryRun) throws IOException {
        try (InputStream in = Files.newInputStream(PROFILE_MASTER)) {
            return importer.importFrom(in, dryRun);
        }
    }

    private void importLovMaster() throws IOException {
        assumeThat(Files.isReadable(LOV_MASTER))
                .as("data/lov-master.xlsx tiene que estar generado")
                .isTrue();
        try (InputStream in = Files.newInputStream(LOV_MASTER)) {
            lovImporter.importFrom(in, false);
        }
    }
}
