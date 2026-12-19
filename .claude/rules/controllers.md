---
paths:
  - "src/main/java/com/alejandro/mtoconfiguration/controller/**/*.java"
  - "src/main/java/com/alejandro/mtoconfiguration/core/exception/**/*.java"
  - "src/main/java/com/alejandro/mtoconfiguration/configuration/security/**/*.java"
  - "src/main/java/com/alejandro/mtoconfiguration/configuration/web/**/*.java"
  - "src/test/java/com/alejandro/mtoconfiguration/controller/**/*.java"
  - "src/test/java/com/alejandro/mtoconfiguration/configuration/**/*.java"
  - "src/test/java/com/alejandro/mtoconfiguration/core/exception/**/*.java"
---
# Controladores, errores y seguridad de la API

## Rutas y clases base

- Toda ruta cuelga de `ConfigurationApiPaths.BASE_PATH` (`/api/v1/configuration`) o de
  `ASYNC_BASE_PATH` (`…/async`), en el `@RequestMapping` de la clase o a través de una constante que
  parte de ella (`ProfileJobResponseMapper.JOBS_PATH`…). Las reglas de `SecurityConfiguration` solo
  cubren ese prefijo: fuera de él, una ruta cae en el `anyRequest().authenticated()` final y le basta
  un token cualquiera.
- Un maestro nuevo extiende `CRUDController<DTO, Entity>`. Un catálogo nuevo extiende
  `AbstractLovController<DTO>` y no redefine sus métodos: hereda rutas, códigos de respuesta y el
  `@PreAuthorize` de `LOV_MANAGE`. Lo fijan `LovControllerContractTest` y
  `LovControllerGuardInheritanceTest` (un `@Override` sin volver a anotar pierde la comprobación).
- `create`, `bulkCreate` y `bulkUpdate` no se declaran en `SaveController` ni en ninguna interfaz
  compartida, solo en el controlador concreto, que es donde llevan `@Valid`. Un método que sobrescribe
  a otro no puede añadir restricciones a sus parámetros (HV000151): no falla al compilar ni al
  arrancar, sino en la petición, y tumba con un 500 todos los endpoints validados de esa clase. Lo fija
  `ControllerConstraintDeclarationTest`.
- Alta y alta en lote responden **201**; borrar, **204** (el `delete` por defecto de
  `DeleteController` responde 200, y cada maestro lo redeclara). Lanzar un trabajo responde **202** con
  `Location`, o **429** con `Retry-After` si no hay hueco. Lo fijan `ProfileControllerTest`,
  `LovControllerContractTest`, `ProfileJobControllerTest` y `LovImportJobControllerTest`.
- `DELETE /tracks/{id}?cascade=true` borra la vía entera (`TrackService.deleteWithEverything`, ver
  `services.md`); sin el parámetro, o con `false`, es el borrado de siempre. Es el mismo verbo y la
  misma ruta, así que pide lo mismo: `CONFIG_DELETE`. Solo la vía lo tiene. Lo fija
  `TrackControllerTest`.
- El historial de una fila es `GET /{recurso}/{id}/revisions` (`ConfigurationApiPaths.REVISIONS`),
  y no se escribe en cada controlador: lo sirven `CRUDController.revisions` y
  `AbstractLovController.revisions`, y un maestro o un catálogo nuevo lo hereda. Devuelve una página
  de `EntityRevisionDTO` (`{revision: {revision, revisionAt, operation, author, source,
  correlationId, …}, entity}`, la forma de `mto-stock` y `mto-maintenance`), la más reciente primero;
  sin ninguna revisión, 404 `NOT-001`, no una página vacía. Lo fijan `ProfileControllerTest`
  («Historial de cambios»), `LovControllerContractTest` y, contra PostgreSQL, `EntityRevisionsIT`.
- Un maestro grande no tiene lista entera. `GET /async/{recurso}` sin paginar (`BaseAsyncService.findAllAsync()`,
  que devuelve la tabla completa con el DTO de detalle) no se declara en perfiles, ménsulas, brazos,
  vías, paquetes ni estaciones: su detalle arrastra hijos, o su tabla crece con los perfiles, y un
  `GET` a esa raíz responde 405. Solo la conservan seccionadores, aisladores y puntos de acceso (pocos,
  de fila plana) y, en la vía síncrona, los catálogos. Un maestro nuevo lista paginado (`/paged`,
  `/search`, `/filter`) y no la añade. Lo fijan `ProfileAsyncControllerTest` y `LovControllerContractTest`.
- Una página sale como `{content, page: {size, number, totalElements, totalPages}}`
  (`spring.data.web.pageable.serialization-mode: via_dto`), la forma que lee el backoffice. Lo fija
  `ProfileControllerTest`.

## Errores

- Toda respuesta de error es un `ProblemDetail` que monta `RestExceptionHandler` con
  `ProblemDetailFactory`. El código sale de `ErrorCodes` y su estado HTTP lo da `ErrorCatalog`, por
  familia (validación 400, negocio 422, no encontrado 404, concurrencia 409, técnico 500) salvo las
  excepciones que lista. Un código nuevo va a `ErrorCodes` y a `StandardErrorCodes`: lo exigen
  `validator/ErrorCatalogTest` (toda constante tiene entrada) y `core/exception/ErrorCatalogTest`
  (toda entrada tiene estado y título).
- Lo que no existe se lanza como `NotFoundException` (o sale de `getReferenceById` como
  `EntityNotFoundException`): 404 `NOT-001`, al leer, al modificar y al borrar. Un `BaseException`
  cuyas alertas no llevan un código del catálogo acaba en 500 `TEC-999`, y un texto libre no es un
  código. Un `versionNumber` desactualizado es `ConcurrencyException`: 409 `CON-001` (ver
  `services.md`). Lo fija `ProfileControllerTest` («Errores»).
- Validación: el servicio lanza `ValidationException` con las alertas del validador y sale 400
  `VAL-000` con `errors[{field, code, message}]`, donde `field` es la ruta desde la raíz del cuerpo
  (`cantilevers[1].cwHeight`; `[0].name` en un lote). Una referencia a catálogo informada que no
  existe sale igual, con `BUS-001` en su campo, pero la lanza el mapper (ver `mappers.md`). Un `IllegalArgumentException` es 400 `VAL-000`,
  y un valor único repetido, 409 `BUS-002`: el de un índice único (`DataIntegrityViolationException`)
  y el que detecta un servicio (`BaseException` con `BUS-002`, la clave del seccionador). Borrar un
  maestro del que cuelga algo vivo es ese mismo 409 `BUS-002` (`EntityInUseException`, con su propio
  handler), con el `detail` que dice qué cuelga y cuánto y la propiedad `dependents`
  (`[{type, count}]`): las dos aplicaciones web ya leen el código. Lo fija `RestExceptionHandlerTest`.
- Lo que no responde no es un 500. Sin conexión del pool dentro de
  `spring.datasource.hikari.connection-timeout` (10 s, `DATABASE_POOL_CONNECTION_TIMEOUT`, por debajo
  de los 15 s del gateway), o con la base caída (`CannotCreateTransactionException`,
  `DataAccessResourceFailureException`): 503 `TEC-002` con `Retry-After: 1`. No poder pedir el token
  de la cuenta de servicio (`ServiceAccountTokenException`): 502 `INT-002`. No hay `lock_timeout`
  global: las esperas en cerrojos son intencionadas. Lo fijan `RestExceptionHandlerTest` y, el valor
  en el pool real, `FilterOutsideTransactionIT`.

## Seguridad

- El permiso lo decide el verbo, en `SecurityConfiguration`: `GET` y `HEAD` piden `CONFIG_READ`;
  `POST …/search`, `…/filter` y `…/jobs/export` también (`QUERY_BY_POST`); `…/bulk`,
  `…/jobs/bulk-create`, `…/jobs/bulk-update`, `…/jobs/import` y `master-data/republish` piden
  `CONFIG_IMPORT` (`BULK`); el resto de `POST`, `PUT` y `PATCH`, `CONFIG_WRITE`; `DELETE`,
  `CONFIG_DELETE`. Escribir o borrar un catálogo pide además `LOV_MANAGE`, e importarlo
  (`/lovs/jobs/import`) también: `CONFIG_IMPORT` por la ruta y `LOV_MANAGE` por el
  `@PreAuthorize` del controlador. El historial de una fila (`…/{id}/revisions`) pide `CONFIG_AUDIT`
  **y** `CONFIG_READ`: su regla (`ConfigurationApiPaths.REVISIONS_PATTERN`, `/*/*/revisions`) va antes
  que la general de `GET`. Ningún permiso implica otro. Lo fija `ApiAuthorizationRulesTest`,
  con controladores sonda en las rutas reales y, para la importación del catálogo, el
  `LovImportJobController` real, porque una sonda llevaría su propia copia de la anotación.
- La regla del historial cubre un recurso de **un** segmento tras el prefijo (`PathPattern` no admite
  `/**` en medio): un controlador montado más hondo serviría su historial solo con `CONFIG_READ`. Lo
  fija `RevisionsRouteGuardTest`, que recorre los controladores reales.
- Una ruta nueva que consulta por `POST`, o que escribe en masa, va a `QUERY_BY_POST` o a `BULK`; si
  no, cae en la regla general de escritura. Lleva su caso en `ApiAuthorizationRulesTest`.
- La plantilla de una importación (`GET …/jobs/import/template`, de perfiles y del catálogo) y los
  formatos de exportación (`GET /profiles/jobs/export/formats`) son lecturas: piden `CONFIG_READ` y
  nada más, tampoco `LOV_MANAGE` (el `@PreAuthorize` del catálogo va en el método de importar, no en
  la clase). Ayudan a preparar un trabajo y no lanzan ninguno. Un libro se sirve con
  `XlsxDownload.of`. Lo fijan `ProfileJobAuthorizationTest` y `ApiAuthorizationRulesTest`.
- Nada espera a Keycloak sin plazo (`app.keycloak.http.*`, `KeycloakHttpProperties`,
  `KeycloakHttpClients`, las mismas clases que los hermanos): el JWK Set se descarga con 2 s / 3 s y
  no con los 30 s / 30 s del decodificador, y el token de la cuenta de servicio
  (`FeignSecurityConfiguration`) se pide con 2 s / 5 s, cuando el cliente por defecto no tiene plazo.
  `setRestClient` sustituye el cliente de token entero, así que lleva los dos conversores y el
  manejador de errores de OAuth2 del de por defecto; un plazo a cero impide arrancar. Lo fijan
  `JwtDecoderConfigurationTest` y `ServiceAccountTokenInterceptorTest`.
- Los permisos son roles del cliente de la API; los roles de realm solo llegan como `ROLE_REALM_*`, de
  modo que un rol de realm con el nombre de un permiso no lo concede
  (`KeycloakJwtAuthenticationConverterTest`). Un permiso nuevo de `SecurityRoles` tiene que existir
  también en `keycloak/mto-configuration-partial-import.json`, o no lo tendrá nadie.

## Tests de controlador

- `@WebMvcTest(controllers = X.class)` sin la seguridad (las auto-configuraciones de seguridad y
  OAuth2 en `excludeAutoConfiguration`, `KeycloakJwtAuthenticationConverter` en `excludeFilters`,
  `@AutoConfigureMockMvc(addFilters = false)`), con `@Import` de `RestExceptionHandler`,
  `ProblemDetailFactory`, `ErrorCatalog` y `ApiErrorConfiguration`, y los servicios como
  `@MockitoBean`. La plantilla es `ProfileControllerTest`. La seguridad se prueba solo en
  `ApiAuthorizationRulesTest`.
