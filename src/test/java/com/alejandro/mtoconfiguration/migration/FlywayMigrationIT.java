package com.alejandro.mtoconfiguration.migration;

import com.alejandro.mtoconfiguration.support.PostgresTestDatabase;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Aplica las migraciones sobre un schema VACIO y deja que Hibernate valide el
 * resultado con ddl-auto: validate.
 * <p>
 * Que el contexto arranque ya es la afirmacion principal del test: significa que
 * V1 reproduce exactamente lo que las entidades esperan. Sin esto, la migracion y
 * las entidades se separan en silencio y el desajuste aparece al desplegar, que es
 * el momento mas caro para enterarse.
 * <p>
 * El resto de comprobaciones cubren lo que ddl-auto: validate NO mira: los indices
 * y las restricciones CHECK.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// El slice de @DataJpaTest no trae Flyway: hay que pedirlo explicitamente.
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class FlywayMigrationIT {

    /** Schema propio y recreado de cero: las migraciones deben partir de vacio. */
    private static final String SCHEMA = "flyway_migration_it";

    static {
        recreateSchema();
    }

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    @DynamicPropertySource
    static void migrationProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");

        // Aqui SI queremos Flyway: es lo que se esta probando.
        registry.add("spring.flyway.enabled", () -> "true");
        // application.yaml da a Flyway su propia url/user/password, asi que no basta
        // con apuntar el datasource: sin esto Flyway migraria OTRA base de datos.
        registry.add("spring.flyway.url", PostgresTestDatabase::url);
        registry.add("spring.flyway.user", PostgresTestDatabase::username);
        registry.add("spring.flyway.password", PostgresTestDatabase::password);
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.create-schemas", () -> "true");
        registry.add("spring.flyway.baseline-on-migrate", () -> "true");
        registry.add("spring.flyway.baseline-version", () -> "1");

        // Y Hibernate solo valida, como en produccion.
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @Test
    void lasMigracionesSeAplicanEnOrdenYSinFallos() {
        // Se filtra por type SQL: create-schemas anade ademas una fila SCHEMA sin version.
        List<String> versiones = jdbc().queryForList(
                "select version from " + SCHEMA + ".flyway_schema_history"
                        + " where success and type = 'SQL' order by installed_rank",
                String.class);

        assertThat(versiones).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30", "31", "32", "33", "34", "35", "36");
    }

    /**
     * V9 amplia LOV.code a varchar(40).
     *
     * <p>Se comprueba aqui porque {@code ddl-auto: validate} <b>no</b> mira las longitudes
     * de varchar: si la migracion y la anotacion {@code @Size} de
     * {@link com.alejandro.mtoconfiguration.entity.lov.commons.Lov} se separasen, la
     * aplicacion arrancaria tan tranquila y el fallo saldria al insertar el primer codigo
     * largo del catalogo, como {@code CP/TX-P/1100} o {@code 2HEB-300 V (CP)}.
     */
    @Test
    void elCodigoDeLasLovAceptaLosCodigosLargosDelCatalogo() {
        List<String> cortas = jdbc().queryForList(
                "select table_name from information_schema.columns"
                        + " where table_schema = ? and column_name = 'code'"
                        + " and character_maximum_length < 40 order by table_name",
                String.class, SCHEMA);

        assertThat(cortas)
                .as("ninguna tabla con columna code deberia quedarse por debajo de 40")
                .isEmpty();
    }

    /**
     * V9 anade unicidad por codigo en las 16 tablas LOV base, pero NO en sus gemelas _aud.
     *
     * <p>Sin el indice unico, reimportar el catalogo duplicaria filas y
     * {@code LovRepository.findByCode}, que devuelve un unico resultado, reventaria con
     * {@code NonUniqueResultException}. En las tablas _aud el indice seria justo lo
     * contrario de lo que hace falta: Envers guarda una fila por revision.
     */
    @Test
    void elCodigoDeLasLovEsUnicoEnLasTablasBasePeroNoEnLasDeAuditoria() {
        List<String> conIndiceUnico = jdbc().queryForList(
                "select tablename from pg_indexes"
                        + " where schemaname = ? and indexname like 'ux_%_code' order by tablename",
                String.class, SCHEMA);

        assertThat(conIndiceUnico)
                .hasSize(17)
                .contains("foundation", "pole_type", "sectioning", "anchorage")
                .as("las tablas _aud guardan una fila por revision: alli el codigo se repite")
                .noneMatch(tabla -> tabla.endsWith("_aud"));
    }

    /**
     * V10 amplia el CHECK de {@code async_job.job_type} con {@code LOV_IMPORT}.
     *
     * <p>Mismo motivo que {@link #elEstadoDeUnTrabajoEstaAcotadoPorLaBaseDeDatos()}: los CHECK
     * no los valida Hibernate, asi que sin la migracion el fallo aparece al lanzar la primera
     * importacion, no al arrancar.
     */
    @Test
    void elTipoDeTrabajoAdmiteLaImportacionDeLov() {
        assertThatCode(() -> jdbc().update(insertAsyncJob("LOV_IMPORT", "PENDING")))
                .doesNotThrowAnyException();
    }

    /**
     * V22 amplia el CHECK de {@code async_job.job_type} con {@code MASTER_DATA_REPUBLISH}.
     *
     * <p>Y comprueba ademas que el CHECK sigue <b>acotando</b>: una migracion que lo recreara mal
     * —o que lo dejara caido tras el DROP— pasaria la mitad de arriba sin que nadie lo notase, y el
     * dia que alguien renombrase una constante del enumerado la tabla se lo tragaria.
     */
    @Test
    void elTipoDeTrabajoAdmiteElRepublicadoDeDatosMaestros() {
        assertThatCode(() -> jdbc().update(insertAsyncJob("MASTER_DATA_REPUBLISH", "PENDING")))
                .doesNotThrowAnyException();

        // Se exige el nombre de la restriccion, no «que lance algo»: un DROP sin su ADD, o una
        // sentencia que muriera antes de llegar al CHECK, pasarian igual una comprobacion laxa.
        assertThatCode(() -> jdbc().update(insertAsyncJob("REPUBLICADO", "PENDING")))
                .as("el CHECK sigue acotando el tipo despues de recrearlo")
                .isInstanceOf(Exception.class)
                .hasMessageContaining("async_job_type_check");
    }

    /**
     * V11 anade a profile los cuatro campos tecnicos. La quinta columna que traia,
     * {@code sectioning_feeding_id}, ya no esta aqui: V16 la convirtio en tabla de union y por eso
     * este test no la busca (lo hace {@link #elAparatoDeSeccionamientoEsAhoraUnaTablaDeUnion()}).
     *
     * <p>El tipo si lo mira {@code ddl-auto: validate}, pero <b>la gemela de auditoria no</b>:
     * Envers no participa en esa validacion, asi que si {@code profile_aud} se quedara sin estas
     * columnas la aplicacion arrancaria igual y el fallo saldria al guardar la primera revision de
     * un perfil, con el dato ya perdido para el historico.
     */
    @Test
    void elPerfilYSuGemelaDeAuditoriaTienenLosCamposTecnicos() {
        List<String> esperadas = List.of("span", "height_cantilever_support", "pole_gauge_location",
                "rail_pole_distance");

        for (String tabla : List.of("profile", "profile_aud")) {
            List<String> columnas = jdbc().queryForList(
                    "select column_name from information_schema.columns"
                            + " where table_schema = ? and table_name = ?",
                    String.class, SCHEMA, tabla);

            assertThat(columnas).as(tabla).containsAll(esperadas);
        }
    }

    /**
     * V34: el nombre completo de una estacion, en la tabla y en su gemela, del ancho de su nombre y
     * anulable (es opcional). {@code ddl-auto: validate} no mira la gemela ni la longitud.
     */
    @Test
    void laEstacionYSuGemelaTienenElNombreCompleto() {
        for (String tabla : List.of("station", "station_aud")) {
            List<String> columna = jdbc().queryForList(
                    "select character_maximum_length || ' ' || is_nullable from information_schema.columns"
                            + " where table_schema = ? and table_name = ? and column_name = 'full_name'",
                    String.class, SCHEMA, tabla);

            assertThat(columna).as(tabla).containsExactly("200 YES");
        }
    }

    /**
     * {@code sectioningFeeding} reutiliza el catalogo DisconnectorFunction en lugar de tener una
     * LOV propia. Sin la clave ajena, un codigo inexistente se guardaria como un id huerfano y el
     * evento de datos maestros saldria con una referencia rota.
     *
     * <p>Desde V16 la clave ajena vive en la tabla de union, no en {@code profile}: la relacion es
     * N:M porque el origen trae celdas con dos aparatos (un disconnector <b>mas</b> un aislador de
     * seccion, por ejemplo). Lo que se protege es lo mismo; solo ha cambiado donde esta.
     */
    @Test
    void laAlimentacionDelPerfilApuntaAlCatalogoDeFuncionesDeSeccionador() {
        List<String> referenciadas = jdbc().queryForList(
                """
                select ccu.table_name
                from information_schema.table_constraints tc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema
                join information_schema.constraint_column_usage ccu
                  on ccu.constraint_name = tc.constraint_name and ccu.table_schema = tc.table_schema
                where tc.table_schema = ? and tc.table_name = 'profile_sectioning_feeding'
                  and tc.constraint_type = 'FOREIGN KEY'
                  and kcu.column_name = 'sectioning_feeding_id'
                """, String.class, SCHEMA);

        assertThat(referenciadas).containsExactly("disconnector_function");
    }

    /**
     * V12 anade los indices unicos que hacen idempotente la importacion masiva.
     *
     * <p>El {@code WHERE deleted = false} no es un detalle: estas cuatro tablas llevan
     * borrado logico, asi que un indice unico plano chocaria con las filas ya borradas e
     * impediria volver a dar de alta una via que se borro en su dia.
     */
    @Test
    void lasClavesNaturalesDeInfraestructuraSonUnicasSalvoLoBorrado() {
        Map<String, String> indices = new java.util.HashMap<>();
        jdbc().query("select indexname, indexdef from pg_indexes"
                        + " where schemaname = ? and indexname like 'ux_%'", rs -> {
            indices.put(rs.getString("indexname"), rs.getString("indexdef"));
        }, SCHEMA);

        for (String nombre : List.of("ux_execution_package_name", "ux_station_ep_name",
                "ux_track_ep_name", "ux_profile_track_profile_id_kp", "ux_track_access_point_track_name",
                "ux_section_insulator_station_name")) {
            assertThat(indices).containsKey(nombre);
            assertThat(indices.get(nombre))
                    .as("%s tiene que ser UNIQUE y parcial", nombre)
                    .contains("UNIQUE")
                    .contains("deleted = false");
        }
    }

    /**
     * V31 sobre una base que ya tiene aisladores repetidos, que es lo que la API dejaba crear: la
     * migracion no puede crear el indice, y lo que se fija aqui es <b>como</b> falla. Con el mensaje
     * del motor ({@code could not create unique index}) solo se sabria de una pareja; el suyo dice
     * todas, con sus ids, y que hacer. No deja nada a medias: arreglado el dato, la misma migracion
     * entra. Los seccionadores repetidos no la paran (su clave no es un indice), solo se avisan.
     *
     * <p>Va en un schema propio, migrado a mano hasta V30: el del resto de la clase ya esta en la
     * ultima version cuando arranca el contexto.
     */
    @Test
    void v31DiceQueAisladoresEstanRepetidosEnVezDeFallarConElMensajeDelMotor() throws SQLException {
        String schema = "flyway_v31_it";

        try (Connection connection = DriverManager.getConnection(
                PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password());
             Statement statement = connection.createStatement()) {
            statement.execute("drop schema if exists " + schema + " cascade");

            flyway(schema, "30").migrate();

            statement.execute("set search_path to " + schema);
            statement.execute("""
                    insert into execution_package (id, name, enabled, deleted, initial_package, length,
                            start_date, end_date, create_date, create_user, version_date, version_user, version_number)
                    values (1, 'EP', true, false, false, 0, date '2020-01-01', date '2020-12-31',
                            now(), 'test', now(), 'test', 1)
                    """);
            statement.execute("""
                    insert into station (id, name, execution_package_id, deleted, create_date, create_user,
                            version_date, version_user, version_number)
                    values (10, 'ZIC', 1, false, now(), 'test', now(), 'test', 1)
                    """);
            for (String aislador : List.of("(101, 'SI-1', false)", "(102, 'si-1', false)", "(103, 'SI-1', true)",
                    "(104, 'SI-2', false)")) {
                statement.execute("insert into section_insulator (id, name, deleted, status, station_id,"
                        + " create_date, create_user, version_date, version_user, version_number)"
                        + " select v.id, v.name, v.deleted, true, 10, now(), 'test', now(), 'test', 1"
                        + " from (values " + aislador + ") as v(id, name, deleted)");
            }
            for (String seccionador : List.of("(201, 'S-1')", "(202, 's-1')")) {
                statement.execute("insert into disconnector (id, name, deleted, onload, station_id,"
                        + " create_date, create_user, version_date, version_user, version_number)"
                        + " select v.id, v.name, false, true, 10, now(), 'test', now(), 'test', 1"
                        + " from (values " + seccionador + ") as v(id, name)");
            }

            assertThatThrownBy(() -> flyway(schema, null).migrate())
                    .isInstanceOf(FlywayException.class)
                    .hasMessageContaining("V31 no se puede aplicar")
                    .hasMessageContaining("estacion 10, nombre SI-1 (ids 101, 102)")
                    .hasMessageContaining("Renombra o borra en logico");

            try (ResultSet indices = statement.executeQuery("select count(*) from pg_indexes where schemaname = '"
                    + schema + "' and indexname = 'ux_section_insulator_station_name'")) {
                indices.next();
                assertThat(indices.getInt(1)).as("la migracion fallida no deja el indice a medias").isZero();
            }

            statement.execute("update section_insulator set name = 'SI-1B' where id = 102");

            assertThatCode(() -> flyway(schema, null).migrate())
                    .as("con el dato arreglado entra, aunque queden seccionadores repetidos y un aislador borrado con el mismo nombre")
                    .doesNotThrowAnyException();

            try (ResultSet indices = statement.executeQuery("select indexdef from pg_indexes where schemaname = '"
                    + schema + "' and indexname = 'ux_section_insulator_station_name'")) {
                assertThat(indices.next()).isTrue();
                assertThat(indices.getString(1)).contains("UNIQUE").contains("deleted = false");
            }

            statement.execute("drop schema if exists " + schema + " cascade");
        }
    }

    /**
     * V35 sobre una base cargada antes de V34: las estaciones del maestro tienen {@code full_name} a null y la
     * migracion les pone el de {@code topology.yml}, por el nombre de su paquete y su codigo, sin distinguir
     * mayusculas, y les sube la version. No toca el nombre completo que ya tiene una (el escrito a mano), ni
     * una estacion borrada, ni la del mismo codigo en otro paquete, ni la de un paquete borrado.
     *
     * <p>Va en un schema propio, migrado a mano hasta V34, como el de V31.
     */
    @Test
    void v35PoneElNombreCompletoALasEstacionesDelMaestroQueNoLoTienen() throws SQLException {
        String schema = "flyway_v35_it";

        try (Connection connection = DriverManager.getConnection(
                PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password());
             Statement statement = connection.createStatement()) {
            statement.execute("drop schema if exists " + schema + " cascade");

            flyway(schema, "34").migrate();

            statement.execute("set search_path to " + schema);
            for (String paquete : List.of("(1, 'EP11A', false)", "(2, 'ep6', false)", "(3, 'OTRO', false)",
                    "(4, 'EP5', true)")) {
                statement.execute("insert into execution_package (id, name, enabled, deleted, initial_package, length,"
                        + " start_date, end_date, create_date, create_user, version_date, version_user, version_number)"
                        + " select v.id, v.name, true, v.deleted, false, 0, date '2020-01-01', date '2020-12-31',"
                        + " now(), 'test', timestamp '2026-12-16 10:19', 'test', 1"
                        + " from (values " + paquete + ") as v(id, name, deleted)");
            }
            for (String estacion : List.of(
                    "(10, 'MOM', 1, false, null)",            // del maestro y sin nombre completo
                    "(11, 'PMO', 1, false, 'Escrito a mano')", // con el suyo: se queda
                    "(12, 'tsa', 2, false, null)",            // otras mayusculas en el paquete y en el codigo
                    "(13, 'MOM', 3, false, null)",            // el mismo codigo en un paquete que no es el suyo
                    "(14, 'HER', 2, true, null)",             // borrada
                    "(15, 'NET', 4, false, null)")) {         // de un paquete borrado
                statement.execute("insert into station (id, name, execution_package_id, deleted, full_name,"
                        + " create_date, create_user, version_date, version_user, version_number)"
                        + " select v.id, v.name, v.ep, v.deleted, v.full_name, now(), 'test',"
                        + " timestamp '2026-12-16 10:19', 'test', 3"
                        + " from (values " + estacion + ") as v(id, name, ep, deleted, full_name)");
            }

            flyway(schema, null).migrate();

            Map<Integer, String> despues = new TreeMap<>();
            try (ResultSet filas = statement.executeQuery("select id, coalesce(full_name, '-') || ' v'"
                    + " || version_number || ' ' || version_user || ' ' || (version_date <> timestamp '2026-12-16 10:19')"
                    + " from station order by id")) {
                while (filas.next()) {
                    despues.put(filas.getInt(1), filas.getString(2));
                }
            }

            assertThat(despues).containsExactly(
                    Map.entry(10, "Modi'n Merkaz v4 system true"),
                    Map.entry(11, "Escrito a mano v3 test false"),
                    Map.entry(12, "Tel Aviv Center Savidor v4 system true"),
                    Map.entry(13, "- v3 test false"),
                    Map.entry(14, "- v3 test false"),
                    Map.entry(15, "- v3 test false"));

            statement.execute("drop schema if exists " + schema + " cascade");
        }
    }

    /** Flyway sobre un schema aparte, con las migraciones de verdad, hasta {@code target} (o todas). */
    private static Flyway flyway(String schema, String target) {
        var configuration = Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .defaultSchema(schema)
                .schemas(schema)
                .createSchemas(true);

        if (target != null) {
            configuration.target(target);
        }

        return configuration.load();
    }

    /**
     * V32: las mensulas de un perfil se leen por {@code profile_id}, y la clave ajena no lleva
     * indice propio.
     *
     * <p>Parcial sobre las vivas, porque toda lectura lleva el {@code deleted = false} de
     * {@code @SQLRestriction}, y con el {@code id} detras, que es el orden en que se piden. Sin el,
     * el importador, el evento de cada perfil y cada pagina de perfiles recorrian la tabla entera.
     */
    @Test
    void lasMensulasDeUnPerfilTienenSuIndice() {
        List<String> indices = jdbc().queryForList("select indexdef from pg_indexes"
                + " where schemaname = ? and indexname = 'idx_cantilever_profile_id'", String.class, SCHEMA);

        assertThat(indices).singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .doesNotContain("UNIQUE")
                .contains("cantilever")
                .contains("(profile_id, id)")
                .contains("deleted = false");
    }

    /**
     * V33: el historial lee las gemelas {@code _aud} por el {@code id} de la fila y, para los hijos
     * de cada revision, por la columna del padre; su clave primaria, {@code (rev, id)}, no sirve
     * para ninguna de las dos cosas. Son las tablas que crecen sin limite.
     */
    @Test
    void lasGemelasDeAuditoriaQueCrecenTienenLosIndicesDelHistorial() {
        Map<String, String> indices = new java.util.HashMap<>();
        jdbc().query("select indexname, indexdef from pg_indexes"
                        + " where schemaname = ? and indexname like 'idx_%_aud_%'", rs -> {
            indices.put(rs.getString("indexname"), rs.getString("indexdef"));
        }, SCHEMA);

        Map<String, String> esperados = Map.of(
                "idx_profile_aud_id_rev", "profile_aud USING btree (id, rev)",
                "idx_cantilever_aud_id_rev", "cantilever_aud USING btree (id, rev)",
                "idx_steady_arm_aud_id_rev", "steady_arm_aud USING btree (id, rev)",
                "idx_cantilever_aud_profile_id", "cantilever_aud USING btree (profile_id)",
                "idx_steady_arm_aud_cantilever_id", "steady_arm_aud USING btree (cantilever_id)",
                "idx_profile_sectioning_aud_profile",
                "profile_sectioning_aud USING btree (profile_id, sectioning_id, rev)",
                "idx_profile_anchorage_aud_profile",
                "profile_anchorage_aud USING btree (profile_id, anchorage_id, rev)",
                "idx_profile_sectioning_feeding_aud_profile",
                "profile_sectioning_feeding_aud USING btree (profile_id, sectioning_feeding_id, rev)");

        esperados.forEach((nombre, definicion) ->
                assertThat(indices.get(nombre)).as(nombre).isNotNull().endsWith(definicion));
    }

    /**
     * Ninguna migracion siembra los catalogos que un perfil lleva como CONJUNTO (anclajes,
     * seccionamientos y funciones de alimentacion).
     *
     * <p>El historial de un perfil cruza esos conjuntos con la gemela {@code _aud} del catalogo
     * (Envers no respeta {@code NOT_AUDITED} en una coleccion), asi que una entrada sin ninguna
     * revision desaparece de el. Una fila insertada con SQL no deja revision. Las de
     * {@code profile_status} y {@code comercial_entity_type}, que si se siembran, solo se usan en
     * relaciones a uno, donde se leen de su tabla viva. Si una migracion tiene que sembrar uno de
     * estos tres, inserta tambien su fila en la gemela, con una revision en {@code audit_revision}.
     */
    @Test
    void losCatalogosQueUnPerfilLlevaComoConjuntoNoSeSiembranSinRevision() {
        for (String tabla : List.of("anchorage", "sectioning", "disconnector_function")) {
            Integer sinRevision = jdbc().queryForObject("select count(*) from " + SCHEMA + "." + tabla + " t"
                    + " where not exists (select 1 from " + SCHEMA + "." + tabla + "_aud a where a.id = t.id)",
                    Integer.class);
            assertThat(sinRevision).as("filas de %s sin ninguna revision", tabla).isZero();
        }
    }

    /**
     * V29: un poste admite varios seccionadores vivos.
     *
     * <p>V24 cambio el {@code unique} de {@code disconnector.profile_id} de V1, que contaba tambien
     * las filas borradas, por un indice unico parcial. V29 lo quita: en la linea hay postes con dos.
     * Queda un indice normal sobre las filas vivas, el que usan el esquema y el evento del perfil.
     */
    @Test
    void unPosteAdmiteVariosSeccionadoresVivos() {
        List<String> unicos = jdbc().queryForList("select indexdef from pg_indexes"
                + " where schemaname = ? and indexname = 'ux_disconnector_profile_id'", String.class, SCHEMA);
        assertThat(unicos).as("el indice unico de V24 ya no existe").isEmpty();

        List<String> indices = jdbc().queryForList("select indexdef from pg_indexes"
                + " where schemaname = ? and indexname = 'idx_disconnector_profile_id'", String.class, SCHEMA);
        assertThat(indices).singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .doesNotContain("UNIQUE")
                .contains("(profile_id)")
                .contains("deleted = false");

        Integer restriccionesUnicas = jdbc().queryForObject("""
                select count(*) from pg_constraint c
                  join pg_class t on t.oid = c.conrelid
                  join pg_namespace n on n.oid = t.relnamespace
                 where n.nspname = ? and t.relname = 'disconnector' and c.contype = 'u'
                """, Integer.class, SCHEMA);
        assertThat(restriccionesUnicas)
                .as("el unique de V1 sobre profile_id tampoco")
                .isZero();
    }

    /**
     * V12 hace opcional la longitud del brazo.
     *
     * <p>5.691 de las 14.592 mensulas de los workbooks traen el tipo pero no la longitud.
     * No es un dato que falte por descuido: no se conoce.
     */
    /**
     * V14: el seccionamiento pasa a N:M porque un perfil puede llevar varios a la vez.
     *
     * <p>Lo que se comprueba aqui es que la columna vieja YA NO ESTA. Dejarla seria peor que
     * no migrar: habria dos sitios donde mirar y ninguna garantia de que digan lo mismo.
     */
    @Test
    void elSeccionamientoEsAhoraUnaTablaDeUnion() {
        assertThat(existeTabla("profile_sectioning")).isTrue();
        assertThat(existeColumna("profile", "sectioning_id")).isFalse();
        assertThat(existeColumna("profile_aud", "sectioning_id")).isFalse();

        assertThat(jdbc().queryForObject(
                "select count(*) from information_schema.table_constraints"
                        + " where table_schema = ? and table_name = 'profile_sectioning'"
                        + " and constraint_type = 'PRIMARY KEY'", Integer.class, SCHEMA))
                .isEqualTo(1);
    }

    /**
     * Envers audita la PERTENENCIA de una N:M, no la entidad del otro lado (Sectioning es un
     * catalogo, NOT_AUDITED). Sin esta gemela la aplicacion no arranca con ddl-auto: validate.
     */
    @Test
    void laTablaDeUnionTieneGemelaDeAuditoria() {
        assertThat(existeTabla("profile_sectioning_aud")).isTrue();
        assertThat(existeColumna("profile_sectioning_aud", "rev")).isTrue();
        assertThat(existeColumna("profile_sectioning_aud", "revtype")).isTrue();
        assertThat(existeColumna("profile_sectioning_aud", "profile_id")).isTrue();
        assertThat(existeColumna("profile_sectioning_aud", "sectioning_id")).isTrue();
    }

    /**
     * V30: una mensula admite un solo brazo VIVO.
     *
     * <p>El {@code unique} de {@code steady_arm.cantilever_id} de V1 contaba tambien las filas
     * borradas, y el borrado logico conserva la mensula: un brazo borrado la dejaba ocupada para
     * siempre. Ahora es un indice unico parcial, como las claves naturales.
     */
    @Test
    void unaMensulaAdmiteUnSoloBrazoVivo() {
        List<String> indices = jdbc().queryForList("select indexdef from pg_indexes"
                + " where schemaname = ? and indexname = 'ux_steady_arm_cantilever_id'", String.class, SCHEMA);
        assertThat(indices).singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("UNIQUE")
                .contains("(cantilever_id)")
                .contains("deleted = false");

        Integer restriccionesUnicas = jdbc().queryForObject("""
                select count(*) from pg_constraint c
                  join pg_class t on t.oid = c.conrelid
                  join pg_namespace n on n.oid = t.relnamespace
                 where n.nspname = ? and t.relname = 'steady_arm' and c.contype = 'u'
                """, Integer.class, SCHEMA);
        assertThat(restriccionesUnicas).as("el unique de V1 ya no existe").isZero();
    }

    @Test
    void laLongitudDelBrazoAdmiteNulo() {
        String nullable = jdbc().queryForObject(
                "select is_nullable from information_schema.columns"
                        + " where table_schema = ? and table_name = 'steady_arm'"
                        + " and column_name = 'length'",
                String.class, SCHEMA);

        assertThat(nullable).isEqualTo("YES");
    }

    /**
     * V12 siembra profile_status, que estaba VACIO.
     *
     * <p>Sin estas tres filas el fallo es silencioso: {@code ProfileValidator} exige
     * {@code profileStatus}, mandar {@code {"code":"DEFINITIVE"}} pasa la validacion,
     * {@code MasterDataService} resuelve el codigo a null sin quejarse y el perfil se
     * guarda con {@code profile_status_id} nulo.
     */
    @Test
    void elCatalogoDeEstadosDePerfilEstaSembrado() {
        List<String> codigos = jdbc().queryForList(
                "select code from " + SCHEMA + ".profile_status order by code", String.class);

        assertThat(codigos).containsExactly("DEFINITIVE", "DRAFT", "PROVISIONAL");
    }

    /**
     * V19 siembra la empresa que declaran los once paquetes de {@code topology.yml}.
     *
     * <p>Sin ella una base recien migrada no puede importar el maestro de perfiles:
     * {@code InfrastructureUpsertService.resolveCompany} traduce el NIF de cada paquete
     * contra {@code business_entity} y, si no esta, tumba el paquete y con el sus
     * estaciones, sus vias y sus perfiles. Habia que meter la fila a mano en cada entorno.
     *
     * <p>Se comprueba por el NIF y no por el nombre porque el NIF es lo que busca el
     * importador, y es la unica columna con restriccion UNIQUE.
     */
    @Test
    void laEmpresaDeLosPaquetesEstaSembrada() {
        Map<String, Object> empresa = jdbc().queryForMap("""
                select b.name, b.code, b.deleted, t.code as tipo
                from %s.business_entity b
                join %s.comercial_entity_type t on t.id = b.comercial_entity_type_id
                where b.identification_number = 'B10744258'
                """.formatted(SCHEMA, SCHEMA));

        assertThat(empresa)
                .containsEntry("name", "Syneox")
                .containsEntry("code", "SYNEOX")
                .containsEntry("deleted", false)
                .as("es la compania ferroviaria: isRailwayCompany() compara contra ese codigo")
                .containsEntry("tipo", "RAILWAY_COMPANY");
    }

    /**
     * El catalogo de tipos de entidad comercial tambien estaba vacio, y la clave ajena
     * desde {@code business_entity} es obligatoria: sin sus filas no hay empresa posible.
     * Los tres codigos son los del enum {@code ComercialEntityTypeValue}, que es contra
     * lo que comparan {@code isCustoms()}, {@code isConsignee()} e
     * {@code isRailwayCompany()}.
     */
    @Test
    void elCatalogoDeTiposDeEntidadComercialEstaSembrado() {
        List<String> codigos = jdbc().queryForList(
                "select code from " + SCHEMA + ".comercial_entity_type"
                        + " where code in ('CONSIGNEE', 'CUSTOMS', 'RAILWAY_COMPANY')"
                        + " order by code", String.class);

        assertThat(codigos).containsExactly("CONSIGNEE", "CUSTOMS", "RAILWAY_COMPANY");
    }

    @Test
    void elEsquemaMigradoCuadraConLasEntidades() {
        // Si V1 se hubiera separado de las entidades, el contexto no habria
        // arrancado: ddl-auto: validate falla antes de llegar hasta aqui.
        Integer tablas = jdbc().queryForObject(
                "select count(*) from information_schema.tables where table_schema = ?",
                Integer.class, SCHEMA);

        assertThat(tablas)
                .as("el schema migrado deberia tener las tablas de negocio, las _AUD de Envers y el historico de Flyway")
                .isGreaterThan(50);
    }

    @Test
    void losTrabajosEnSegundoPlanoTienenSuTabla() {
        List<String> columnas = jdbc().queryForList(
                """
                select column_name from information_schema.columns
                where table_schema = ? and table_name = 'async_job'
                """, String.class, SCHEMA);

        // Si la tabla se hubiera separado de la entidad, el contexto no habria arrancado:
        // ddl-auto: validate falla antes de llegar hasta aqui. Lo que se comprueba es que estan
        // las columnas de las que depende el reparto de cupo.
        assertThat(columnas).contains("job_type", "status", "heartbeat_at", "file_name",
                "processed_items", "successful_items", "failed_items", "error_details_json");
    }

    @Test
    void elLatidoEsObligatorio() {
        List<String> opcionales = jdbc().queryForList(
                """
                select column_name from information_schema.columns
                where table_schema = ? and table_name = 'async_job'
                  and column_name = 'heartbeat_at' and is_nullable = 'YES'
                """, String.class, SCHEMA);

        // Un latido nulo seria un trabajo que nace muerto para el reparto de cupo, y el fallo no
        // se veria: simplemente dejaria de contar y el tope se relajaria en silencio.
        assertThat(opcionales).isEmpty();
    }

    @Test
    void losTrabajosTienenSusIndicesParciales() {
        List<String> indices = jdbc().queryForList(
                "select indexname from pg_indexes where schemaname = ? and tablename = 'async_job'",
                String.class, SCHEMA);

        // Parciales, como los del outbox: async_job solo crece, pero los trabajos vivos son
        // siempre un punado y el indice se mantiene diminuto aunque se acumulen millones.
        assertThat(indices).contains("idx_async_job_slot", "idx_async_job_purge",
                "idx_async_job_active", "idx_async_job_created_at");
    }

    @Test
    void elEstadoDeUnTrabajoEstaAcotadoPorLaBaseDeDatos() {
        // ddl-auto: validate NO comprueba los CHECK, asi que si la migracion se olvidara de
        // ampliarlos al anadir un estado nuevo, el fallo saldria en el primer INSERT en produccion.
        // OJO: la SQL se compone concatenando y no con un bloque de texto. En un text block
        // de Java los espacios FINALES se eliminan, asi que "insert into " se quedaba en
        // "insert into" y la sentencia moria de un error de sintaxis antes de llegar al CHECK.
        // El test pasaba igual (solo exigia "que lance algo") y habria seguido pasando con la
        // restriccion borrada, que es justo lo que venia a comprobar.
        assertThatCode(() -> jdbc().update(insertAsyncJob("PROFILE_EXPORT", "ESTADO_INVENTADO")))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("async_job_status_check");
    }

    @Test
    void elPayloadDelOutboxEsTextYNoUnLargeObject() {
        String tipo = jdbc().queryForObject(
                """
                select data_type from information_schema.columns
                where table_schema = ? and table_name = 'outbox_message' and column_name = 'payload'
                """, String.class, SCHEMA);

        // Con oid, borrar una fila deja el contenido huerfano en pg_largeobject y la
        // purga adelgazaria la tabla mientras la base de datos sigue engordando.
        assertThat(tipo).isEqualTo("text");
    }

    @Test
    void elOutboxGuardaElContextoDeTraza() {
        List<String> columnas = jdbc().queryForList(
                """
                select column_name from information_schema.columns
                where table_schema = ? and table_name = 'outbox_message'
                """, String.class, SCHEMA);

        // Sin estas columnas la traza se parte en el salto del outbox: el span de
        // publicacion cuelga del scheduler y no de la operacion que lo origino.
        assertThat(columnas).contains("trace_parent", "trace_state");
    }

    @Test
    void elContextoDeTrazaEsOpcional() {
        // Los mensajes anteriores a la migracion no lo tienen, y tampoco lo tendran los
        // eventos generados fuera de una peticion trazada (una tarea programada).
        List<String> obligatorias = jdbc().queryForList(
                """
                select column_name from information_schema.columns
                where table_schema = ? and table_name = 'outbox_message'
                  and column_name in ('trace_parent', 'trace_state') and is_nullable = 'NO'
                """, String.class, SCHEMA);

        assertThat(obligatorias).isEmpty();
    }

    @Test
    void elOutboxTieneSusIndicesParciales() {
        List<String> indices = jdbc().queryForList(
                "select indexname from pg_indexes where schemaname = ? and tablename = 'outbox_message'",
                String.class, SCHEMA);

        assertThat(indices)
                .contains("idx_outbox_message_claim", "idx_outbox_message_purge",
                        "idx_outbox_message_failed", "idx_outbox_message_aggregate");
    }

    @Test
    void elEstadoInProgressEsAceptadoPorLaRestriccionCheck() {
        // ddl-auto: validate no mira las restricciones CHECK. Una base creada antes
        // de que existiera IN_PROGRESS lo rechaza en la primera pasada del relay.
        assertThatCode(() -> jdbc().update(
                """
                insert into %s.outbox_message
                    (id, aggregate_type, aggregate_id, event_type, exchange_name, routing_key,
                     payload, status, attempts, max_attempts, created_at)
                values (gen_random_uuid(), 'station', '1', 'X', 'e', 'r', '{}', 'IN_PROGRESS', 0, 20, now())
                """.formatted(SCHEMA)))
                .doesNotThrowAnyException();

        jdbc().update("delete from " + SCHEMA + ".outbox_message");
    }

    @Test
    void laBaseDeDatosAsignaElNumeroDeSecuencia() {
        // El DEFAULT vive en la migracion, no en el mapeo: es la base quien reparte el
        // contador, porque con varias replicas escribiendo es el unico sitio donde de
        // verdad es unico y creciente.
        jdbc().update("""
                insert into %s.outbox_message
                    (id, aggregate_type, aggregate_id, event_type, exchange_name, routing_key,
                     payload, status, attempts, max_attempts, created_at)
                values (gen_random_uuid(), 'station', '1', 'X', 'e', 'r', '{}', 'PENDING', 0, 20, now())
                """.formatted(SCHEMA));

        assertThat(jdbc().queryForObject(
                "select sequence_number from " + SCHEMA + ".outbox_message", Long.class))
                .isNotNull()
                .isPositive();

        jdbc().update("delete from " + SCHEMA + ".outbox_message");
    }

    @Test
    void laConsultaDeReclamoPuedeUsarSusIndices() {
        // Con la tabla casi vacia el planificador elige seq scan por tamano, no por
        // falta de indice. Desactivandolo se comprueba lo que interesa: que los
        // indices parciales SIRVEN para la consulta tal y como esta escrita.
        JdbcTemplate jdbc = jdbc();
        jdbc.execute("set enable_seqscan = off");

        String plan = String.join("\n", jdbc.queryForList(
                """
                explain select * from %1$s.outbox_message o
                where o.status in ('PENDING', 'IN_PROGRESS')
                  and coalesce(o.next_attempt_at, o.created_at) <= now()
                  and not exists (
                      select 1 from %1$s.outbox_message anterior
                      where anterior.aggregate_type = o.aggregate_type
                        and anterior.aggregate_id = o.aggregate_id
                        and anterior.status in ('PENDING', 'IN_PROGRESS')
                        and anterior.sequence_number < o.sequence_number
                  )
                order by o.sequence_number
                limit 50
                """.formatted(SCHEMA), String.class));

        jdbc.execute("set enable_seqscan = on");

        // Se comprueba que la consulta es INDEXABLE, no cual de los dos indices gana:
        // con la tabla vacia el planificador no elige lo mismo que elegiria con
        // millones de filas, y fijar el indice concreto seria un test que miente.
        // Lo que no puede aparecer nunca es un recorrido de la tabla entera.
        assertThat(plan)
                .as("sin indice, cada pasada del relay recorre outbox_message entera")
                .contains("idx_outbox_message_")
                .doesNotContain("Seq Scan on outbox_message");
    }

    private static void recreateSchema() {
        try (Connection connection = DriverManager.getConnection(
                PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password());
             Statement statement = connection.createStatement()) {

            statement.execute("drop schema if exists " + SCHEMA + " cascade");
        } catch (SQLException exception) {
            throw new IllegalStateException("No se ha podido preparar el schema de migracion", exception);
        }
    }

    /**
     * INSERT minimo en {@code async_job}. Compuesto por concatenacion a proposito: ver la
     * nota de {@link #elEstadoDeUnTrabajoEstaAcotadoPorLaBaseDeDatos()}.
     */
    /** V15: el anclaje sigue el mismo camino que el seccionamiento en V14. */
    @Test
    void elAnclajeEsAhoraUnaTablaDeUnion() {
        assertThat(existeTabla("profile_anchorage")).isTrue();
        assertThat(existeTabla("profile_anchorage_aud")).isTrue();
        assertThat(existeColumna("profile", "anchorage_id")).isFalse();
        assertThat(existeColumna("profile_aud", "anchorage_id")).isFalse();
    }

    /**
     * V20: el perfil guarda su tipo de soporte.
     *
     * <p>El catalogo existia desde V1 y se rellenaba desde los workbooks, pero nadie apuntaba a
     * el: la columna 'Supports' se quedaba en la hoja NO_MAPEADO del maestro. Es @ManyToOne y no
     * una N:M porque en las 2.038 celdas medidas no hay ninguna con dos codigos.
     */
    @Test
    void elPerfilGuardaSuTipoDeSoporte() {
        assertThat(existeColumna("profile", "support_type_id")).isTrue();
        assertThat(existeColumna("profile_aud", "support_type_id"))
                .as("la gemela de Envers tiene que llevar la misma columna, o ddl-auto validate no arranca")
                .isTrue();

        List<String> referenciadas = jdbc().queryForList(
                """
                select ccu.table_name
                from information_schema.table_constraints tc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema
                join information_schema.constraint_column_usage ccu
                  on ccu.constraint_name = tc.constraint_name and ccu.table_schema = tc.table_schema
                where tc.table_schema = ? and tc.table_name = 'profile'
                  and tc.constraint_type = 'FOREIGN KEY'
                  and kcu.column_name = 'support_type_id'
                """, String.class, SCHEMA);
        assertThat(referenciadas).containsExactly("support_type");

        // La gemela de auditoria lleva UNA clave ajena, rev -> audit_revision, que es la de
        // Envers. Lo que no lleva es una hacia el catalogo: apuntaria a filas que pueden
        // haber cambiado desde la revision que se esta guardando.
        assertThat(jdbc().queryForList(
                """
                select kcu.column_name
                from information_schema.table_constraints tc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema
                where tc.table_schema = ? and tc.table_name = 'profile_aud'
                  and tc.constraint_type = 'FOREIGN KEY'
                """, String.class, SCHEMA))
                .as("profile_aud solo referencia la revision, nunca un catalogo")
                .containsExactly("rev");
    }

    /**
     * V21: el perfil guarda su configuracion de montaje, en un catalogo nuevo.
     *
     * <p>Llega con el sinoptico de RUBI ('C.F.21', 'C.C.2'). Misma forma que support_type:
     * tabla base con codigo unico, gemela _aud con la columna y sin clave ajena al catalogo.
     */
    @Test
    void elPerfilGuardaSuConfiguracionDeMontaje() {
        assertThat(existeTabla("assembly_configuration")).isTrue();
        assertThat(existeTabla("assembly_configuration_aud")).isTrue();
        assertThat(existeColumna("profile", "assembly_configuration_id")).isTrue();
        assertThat(existeColumna("profile_aud", "assembly_configuration_id"))
                .as("la gemela de Envers tiene que llevar la misma columna, o ddl-auto validate no arranca")
                .isTrue();

        List<String> referenciadas = jdbc().queryForList(
                """
                select ccu.table_name
                from information_schema.table_constraints tc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema
                join information_schema.constraint_column_usage ccu
                  on ccu.constraint_name = tc.constraint_name and ccu.table_schema = tc.table_schema
                where tc.table_schema = ? and tc.table_name = 'profile'
                  and tc.constraint_type = 'FOREIGN KEY'
                  and kcu.column_name = 'assembly_configuration_id'
                """, String.class, SCHEMA);
        assertThat(referenciadas).containsExactly("assembly_configuration");

        assertThat(jdbc().queryForList(
                "select indexname from pg_indexes where schemaname = ? and tablename = 'assembly_configuration'",
                String.class, SCHEMA))
                .contains("ux_assembly_configuration_code");
    }

    /** V16: tercera y ultima N:M del perfil. */
    @Test
    void elAparatoDeSeccionamientoEsAhoraUnaTablaDeUnion() {
        assertThat(existeTabla("profile_sectioning_feeding")).isTrue();
        assertThat(existeTabla("profile_sectioning_feeding_aud")).isTrue();
        assertThat(existeColumna("profile", "sectioning_feeding_id")).isFalse();
        assertThat(existeColumna("profile_aud", "sectioning_feeding_id")).isFalse();
    }

    /**
     * V17: la via atraviesa VARIAS estaciones.
     *
     * <p>La cuarta N:M del dominio, y la primera que no cuelga del perfil. Se comprueba tambien
     * que la clave ajena apunte a station: sin ella un id de estacion inexistente se quedaria
     * como referencia rota, y el evento de datos maestros la publicaria igual.
     */
    @Test
    void laViaAtraviesaVariasEstaciones() {
        assertThat(existeTabla("track_station")).isTrue();
        assertThat(existeTabla("track_station_aud")).isTrue();
        assertThat(existeColumna("track", "station_id")).isFalse();
        assertThat(existeColumna("track_aud", "station_id")).isFalse();

        List<String> referenciadas = jdbc().queryForList(
                """
                select ccu.table_name
                from information_schema.table_constraints tc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema
                join information_schema.constraint_column_usage ccu
                  on ccu.constraint_name = tc.constraint_name and ccu.table_schema = tc.table_schema
                where tc.table_schema = ? and tc.table_name = 'track_station'
                  and tc.constraint_type = 'FOREIGN KEY'
                  and kcu.column_name = 'station_id'
                """, String.class, SCHEMA);

        assertThat(referenciadas).containsExactly("station");
    }

    /**
     * V18: la clave natural del perfil incluye el KP, y la via tiene orden propio.
     *
     * <p>El identificador solo dejo de bastar cuando una via lleva dos tramos concatenados: cada
     * tramo se numero por su cuenta, asi que '5-1.01' existe dos veces en la misma via. Son dos
     * mastiles distintos —KP 5421 y KP 5017— y sin el KP en el indice el importador actualizaria
     * uno con los datos del otro, en silencio y sin violar ninguna restriccion.
     */
    @Test
    void laClaveNaturalDelPerfilIncluyeElPuntoKilometrico() {
        Map<String, String> indices = new java.util.HashMap<>();
        jdbc().query("select indexname, indexdef from pg_indexes"
                        + " where schemaname = ? and indexname like 'ux_profile%'", rs -> {
            indices.put(rs.getString("indexname"), rs.getString("indexdef"));
        }, SCHEMA);

        assertThat(indices)
                .as("el indice que solo miraba el identificador ya no puede seguir ahi: dejaria "
                        + "fuera el segundo tramo de la via")
                .doesNotContainKey("ux_profile_track_profile_id");
        assertThat(indices.get("ux_profile_track_profile_id_kp"))
                .contains("UNIQUE")
                .contains("kilometric_point")
                .contains("deleted = false");
    }

    /** V18: el orden a lo largo de la via, que el KP ya no puede dar. */
    @Test
    void elPerfilYSuGemelaDeAuditoriaTienenElOrdenEnLaVia() {
        assertThat(existeColumna("profile", "order_in_track")).isTrue();
        assertThat(existeColumna("profile_aud", "order_in_track"))
                .as("sin la columna en la gemela, la primera revision de un perfil revienta")
                .isTrue();
    }

    /**
     * V36: las coordenadas del poste, en la tabla y en su gemela, con la precision de las del punto de
     * acceso (V28) y sus tres CHECK, que ddl-auto: validate no mira. La gemela no lleva ninguno.
     */
    @Test
    void elPerfilYSuGemelaTienenLasCoordenadas() {
        for (String tabla : List.of("profile", "profile_aud")) {
            for (String columna : List.of("latitude", "longitude")) {
                Map<String, Object> definicion = jdbc().queryForMap("""
                        select data_type, numeric_precision, numeric_scale, is_nullable
                        from information_schema.columns
                        where table_schema = ? and table_name = ? and column_name = ?
                        """, SCHEMA, tabla, columna);
                assertThat(definicion).as(tabla + "." + columna)
                        .containsEntry("data_type", "numeric")
                        .containsEntry("numeric_precision", 9)
                        .containsEntry("numeric_scale", 6)
                        .containsEntry("is_nullable", "YES");
            }
        }

        assertThat(restriccionesCheck("profile"))
                .contains("ck_profile_latitude", "ck_profile_longitude", "ck_profile_coordinates");
        assertThat(restriccionesCheck("profile_aud"))
                .as("la gemela guarda lo que hubo: no lleva restricciones")
                .doesNotContain("ck_profile_latitude", "ck_profile_longitude", "ck_profile_coordinates");
    }

    /** V36: una latitud sin longitud, o una fuera de rango, la rechaza la base aunque no pase por la API. */
    @Test
    void laBaseRechazaLasCoordenadasDeUnPerfilQueNoSituanNada() {
        try {
            assertThatCode(() -> jdbc().update(insertProfile(-361, "41.158144", "null")))
                    .isInstanceOf(Exception.class).hasMessageContaining("ck_profile_coordinates");
            assertThatCode(() -> jdbc().update(insertProfile(-362, "null", "-8.629245")))
                    .isInstanceOf(Exception.class).hasMessageContaining("ck_profile_coordinates");
            assertThatCode(() -> jdbc().update(insertProfile(-363, "90.000001", "-8.629245")))
                    .isInstanceOf(Exception.class).hasMessageContaining("ck_profile_latitude");
            assertThatCode(() -> jdbc().update(insertProfile(-364, "41.158144", "-180.000001")))
                    .isInstanceOf(Exception.class).hasMessageContaining("ck_profile_longitude");
            assertThatCode(() -> jdbc().update(insertProfile(-365, "41.158144", "-8.629245")))
                    .doesNotThrowAnyException();
            assertThatCode(() -> jdbc().update(insertProfile(-366, "null", "null")))
                    .as("sin coordenadas es lo normal: los libros de los EP no las traen")
                    .doesNotThrowAnyException();
            assertThatCode(() -> jdbc().update(insertProfile(-367, "-90", "180")))
                    .doesNotThrowAnyException();
        } finally {
            jdbc().update("delete from " + SCHEMA + ".profile where id between -369 and -360");
        }
    }

    private List<String> restriccionesCheck(String tabla) {
        return jdbc().queryForList("""
                select c.conname from pg_constraint c
                join pg_class t on t.oid = c.conrelid
                join pg_namespace n on n.oid = t.relnamespace
                where n.nspname = ? and t.relname = ? and c.contype = 'c'
                """, String.class, SCHEMA, tabla);
    }

    private String insertProfile(long id, String latitude, String longitude) {
        return "insert into " + SCHEMA + ".profile"
                + " (id, profile_id, kilometric_point, latitude, longitude, deleted,"
                + "  create_date, create_user, version_date, version_user, version_number)"
                + " values (" + id + ", 'V36" + id + "', 1, " + latitude + ", " + longitude + ", false,"
                + " now(), 'test', now(), 'test', 1)";
    }

    /** V27: la via conectada del seccionador, con su gemela de auditoria y su clave ajena. */
    @Test
    void elSeccionadorYSuGemelaTienenLaViaConectada() {
        assertThat(existeColumna("disconnector", "connected_track_id")).isTrue();
        assertThat(existeColumna("disconnector_aud", "connected_track_id"))
                .as("sin la columna en la gemela, la primera revision de un seccionador revienta")
                .isTrue();
        Integer claves = jdbc().queryForObject("""
                select count(*) from pg_constraint c
                join pg_class t on t.oid = c.conrelid
                join pg_namespace n on n.oid = t.relnamespace
                where n.nspname = ? and t.relname = 'disconnector'
                  and c.conname = 'fk_disconnector_connected_track' and c.contype = 'f'
                """, Integer.class, SCHEMA);
        assertThat(claves).isEqualTo(1);
    }

    /**
     * V28: el punto de acceso a la via, con su gemela de auditoria, sus dos claves ajenas y los CHECK
     * que hacen de red bajo el validador. ddl-auto: validate no mira ni los CHECK ni los indices.
     */
    @Test
    void elPuntoDeAccesoTieneSuTablaSuGemelaYSusRestricciones() {
        assertThat(existeTabla("track_access_point")).isTrue();
        assertThat(existeTabla("track_access_point_aud"))
                .as("sin la gemela, la primera revision de un acceso revienta")
                .isTrue();

        List<String> claves = jdbc().queryForList("""
                select c.conname from pg_constraint c
                join pg_class t on t.oid = c.conrelid
                join pg_namespace n on n.oid = t.relnamespace
                where n.nspname = ? and t.relname = 'track_access_point' and c.contype in ('f', 'c')
                """, String.class, SCHEMA);
        assertThat(claves).contains("fk_track_access_point_track", "fk_track_access_point_station",
                "ck_track_access_point_kp", "ck_track_access_point_max_axle_load",
                "ck_track_access_point_max_gross_weight", "ck_track_access_point_latitude",
                "ck_track_access_point_longitude", "ck_track_access_point_coordinates");

        String viaObligatoria = jdbc().queryForObject("""
                select is_nullable from information_schema.columns
                where table_schema = ? and table_name = 'track_access_point' and column_name = 'track_id'
                """, String.class, SCHEMA);
        assertThat(viaObligatoria).isEqualTo("NO");
    }

    /** V28: una latitud sin longitud la rechaza la base aunque llegue sin pasar por la API. */
    @Test
    void laBaseRechazaUnaCoordenadaSola() {
        jdbc().update("""
                insert into %1$s.execution_package (id, name, enabled, deleted, initial_package, length,
                        start_date, end_date, create_date, create_user, version_date, version_user, version_number)
                values (-281, 'V28', true, false, false, 0, date '2020-01-01', date '2020-12-31',
                        now(), 'test', now(), 'test', 1)
                """.formatted(SCHEMA));
        jdbc().update("""
                insert into %1$s.track (id, name, status, deleted, execution_package_id, create_date,
                        create_user, version_date, version_user, version_number)
                values (-282, 'V28', true, false, -281, now(), 'test', now(), 'test', 1)
                """.formatted(SCHEMA));
        try {
            assertThatCode(() -> jdbc().update(insertAccessPoint("31.669342", "null")))
                    .isInstanceOf(Exception.class)
                    .hasMessageContaining("ck_track_access_point_coordinates");
            assertThatCode(() -> jdbc().update(insertAccessPoint("31.669342", "34.574119")))
                    .doesNotThrowAnyException();
        } finally {
            jdbc().update("delete from " + SCHEMA + ".track_access_point where track_id = -282");
            jdbc().update("delete from " + SCHEMA + ".track where id = -282");
            jdbc().update("delete from " + SCHEMA + ".execution_package where id = -281");
        }
    }

    private String insertAccessPoint(String latitude, String longitude) {
        return "insert into " + SCHEMA + ".track_access_point"
                + " (id, name, track_id, kind, side, road_rail_access, latitude, longitude, status, deleted,"
                + "  create_date, create_user, version_date, version_user, version_number)"
                + " values (nextval('" + SCHEMA + ".track_access_point_seq'), 'Acceso V28', -282,"
                + " 'PREPARED_ACCESS', 'LEFT', true, " + latitude + ", " + longitude + ", true, false,"
                + " now(), 'test', now(), 'test', 1)";
    }

    private boolean existeTabla(String tabla) {
        Integer n = jdbc().queryForObject(
                "select count(*) from information_schema.tables"
                        + " where table_schema = ? and table_name = ?",
                Integer.class, SCHEMA, tabla);
        return n != null && n > 0;
    }

    private boolean existeColumna(String tabla, String columna) {
        Integer n = jdbc().queryForObject(
                "select count(*) from information_schema.columns"
                        + " where table_schema = ? and table_name = ? and column_name = ?",
                Integer.class, SCHEMA, tabla, columna);
        return n != null && n > 0;
    }

    private String insertAsyncJob(String jobType, String status) {
        return "insert into " + SCHEMA + ".async_job"
                + " (id, job_type, status, created_at, heartbeat_at,"
                + "  processed_items, successful_items, failed_items)"
                + " values (gen_random_uuid(), '" + jobType + "', '" + status + "',"
                + "         now(), now(), 0, 0, 0)";
    }

}
