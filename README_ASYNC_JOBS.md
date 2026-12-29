# Operaciones asíncronas de verdad (trabajos en segundo plano)

Capa **nueva y paralela** para las operaciones largas de perfiles. `POST/PUT /profiles/bulk` y todos
los endpoints `/async/profiles` siguen exactamente igual. La exportación antigua,
`GET /profiles/track/{id}/export`, se quitó: su sustituto es `POST /profiles/jobs/export` (§11).

---

## 1. El problema que resuelve

Los endpoints `/async` existentes devuelven `CompletableFuture<ResponseEntity<...>>`. Eso cambia el
**hilo** que hace el trabajo, no **quién espera**: la petición HTTP sigue viva hasta que el trabajo
termina, el cliente sigue bloqueado y, si la conexión se corta, el resultado no llega a ninguna
parte. Es concurrencia interna, no una operación asíncrona.

Lo que cambia aquí:

| | `/async/profiles/bulk` | `/profiles/jobs/bulk-create` |
|---|---|---|
| Respuesta | 200 con el resultado final | **202 inmediato** con `jobId` y `Location` |
| Conexión HTTP | abierta hasta el final | cerrada en milisegundos |
| Si el cliente se desconecta | el resultado se pierde | el trabajo **sigue** |
| Progreso | invisible | `processedItems` / `successfulItems` / `failedItems` en BD |
| Un elemento inválido | tumba el lote entero (una transacción) | cuesta ese elemento |
| Tras un reinicio | no queda rastro | la fila del trabajo sigue ahí |

El trabajo no cuelga de la petición ni de un *future* que alguien tenga que resolver: cuelga de una
tarea encolada en el executor y de una fila en `async_job` que cualquier réplica puede consultar.

---

## 2. Endpoints

Prefijo: `ConfigurationApiPaths.BASE_PATH + "/profiles/jobs"` → `/api/v1/configuration/profiles/jobs`

| Método | Ruta | Permiso | Respuesta |
|---|---|---|---|
| POST | `/export?trackId=123&mapperType=basic` | `CONFIG_READ` | 202 · 429 |
| POST | `/bulk-create` | `CONFIG_IMPORT` | 202 · 400 · 429 |
| POST | `/bulk-update` | `CONFIG_IMPORT` | 202 · 400 · 429 |
| POST | `/import?dryRun=false` (multipart, campo `file`) | `CONFIG_IMPORT` | 202 · 400 · 429 |
| GET | `/import/template` | `CONFIG_READ` | 200 (`.xlsx`) |
| GET | `/export/formats` | `CONFIG_READ` | 200 |
| GET | `/{jobId}` | `CONFIG_READ` | 200 · 404 |
| GET | `/{jobId}/file` | `CONFIG_READ` | 200 · 404 · 409 · 410 |

`/import/template` y `/export/formats` no lanzan ningún trabajo: dicen cómo preparar uno (ver
*Plantillas de importación y formatos de exportación*, más abajo). Sus segmentos literales ganan a
`/{jobId}`.

Fuera del prefijo de cada familia, `GET /api/v1/configuration/jobs` lista los trabajos de **todas**
(ver *Listado*, más abajo).

`mapperType`: `basic` (por defecto), `default`, `technical`. Un valor desconocido cae en `basic`,
igual que hacía el endpoint antiguo.

### Importación del maestro de infraestructura

`POST /profiles/jobs/import` carga `data/profile-master.xlsx` (ver `data/README.md`): paquetes de
ejecución, estaciones, vías, perfiles y ménsulas, aisladores de sección con sus agujas y
seccionadores, **en ese orden**, porque cada nivel necesita el identificador del anterior.

Cada entidad se da de alta o se actualiza **por su clave natural** —`execution_package(name)`,
`station(paquete, name)`, `track(paquete, name)`, `profile(vía, profileId, kp)`,
`section_insulator(estación, name)`, `disconnector(paquete, name)`—, apoyándose en los índices
únicos parciales que añaden `V12` y `V18`. Reimportar el mismo maestro no crea nada: eso es lo que
hace que la carga se pueda repetir sin miedo.

**La carga solo da de alta y modifica: no borra nada que el libro deje de traer.** Un perfil, una vía,
una estación, un seccionador o un aislador que están en la base y ya no vienen en el libro se quedan
como estaban, sin tocar; quien quiera quitarlos los borra por la API (README_API.md §1). Por eso
reimportar no choca nunca con el 409 de «tiene algo colgando»: ni se queda a medias ni falla una fila
por eso. Lo único que una reimportación quita es lo que no existe sin su fila y la fila ya no trae: la
ménsula de un perfil que el libro ya no lista (con su brazo) y la aguja de un aislador, que publican su
`DELETED`; un seccionador en ese poste no lo impide. Lo fija
`ProfileMasterImportIT.reimportarConCambiosYConFilasDeMenos`.

El seccionador va por su paquete y no por su estación porque la estación es opcional: uno en plena
vía, en una zona neutra o en una subestación no es de ninguna, y la hoja lo dice escribiendo
`SIN ESTACION` (con tilde o sin ella) en `ESTACION`. En blanco no vale: sería un olvido, y la fila sale
en el informe. Así, cambiar en la hoja la estación de un seccionador, o quitársela, lo modifica en vez
de dar de alta otro. Dos filas con el mismo nombre en el mismo paquete se señalan, la segunda con la
primera, y un nombre que la base ya tiene dos veces en el paquete también: la carga no elige uno. Sin
estación y sin poste, su `VIA` es lo único que lo sitúa y tiene que estar entre las de su paquete.

El poste de un seccionador se busca en la hoja `PROFILES` por su vía y su identificador, y en una vía
que lo repite, por `KP_POSTE`. Su vía conectada (`VIA_CONECTADA`, `V27`) se busca entre las vías de su
paquete que ha escrito la carga: si no está, o si es su propia vía, la fila sale en el informe.

Solo se cargan las filas marcadas `ENABLED=SI`. Con `dryRun=true` no se escribe nada y el informe
sale con **los mismos recuentos** que la carga real, que es lo único que hace útil una simulación:
poder comparar lo que dijo con lo que después hizo.

Tres cosas que conviene saber:

- **Las ménsulas no son una entidad más del informe.** Viajan dentro de su perfil y comparten su
  transacción, así que se cuentan aparte (`cantileversWritten`) en lugar de fingir que se pueden
  crear sueltas. Se reconcilian por su `SLOT` contra las que ya existen, ordenadas por id: sin eso,
  cada reimport las borraría y las volvería a insertar, perdiendo sus identificadores y su
  histórico de auditoría.
- **Si falla un padre, sus hijos no se intentan.** Se cuentan como error una sola vez y con el
  motivo real («su paquete EP6 no se ha podido cargar»), en lugar de repetir mil violaciones de
  clave ajena que solo dicen que algo fue mal más arriba.
- **El importador va entidad a entidad, nunca por el árbol entero.** Un `PUT` del paquete con sus
  vías y perfiles sería una línea de código y una bomba: en la reconciliación de colecciones
  (`README_API.md` §4) **el hijo que no mandas se borra**, así que un maestro al que le faltase una
  vía la borraría con todos sus perfiles y ménsulas.
- **Lo que no ha cambiado no se reescribe, y el informe lo dice.** Paquete, estación y vía se
  comparan contra lo que ya hay antes de tocarlas, y salen como `unchanged` cuando coinciden. No es
  contabilidad decorativa: `BaseService.update` termina volcando la entidad entera en el DTO, y los
  DTO de infraestructura anidan el árbol completo (`ExecutionPackageDTO → tracks[], stations[]`,
  `TrackDTO → profiles[] → cantilevers[]`), de modo que modificar **un** paquete materializa su
  subárbol entero. Con la base vacía no cuesta nada —se crea sin hijos—, pero con los 11.714
  perfiles ya dentro cada uno de los 11 paquetes arrastra los suyos, y luego otra vez cada estación
  y cada vía: medido en local, la primera carga hizo 11.938 elementos en 16 minutos y la segunda
  iba a 5 por minuto. El perfil **sí** pasa siempre por `update`, a propósito: no anida más que sus
  ménsulas, así que su escritura ya es proporcional, mientras que compararlo obligaría a mirar seis
  listas de valores, tres colecciones y las ménsulas con sus brazos once mil veces. Ante la duda se
  escribe: un falso «sin cambios» sería una corrección del workbook que no llega a la tabla y nadie
  lo nota.

El informe descargable en `/{jobId}/file` es JSON y está disponible **también cuando el trabajo
termina con errores por fila**: su fichero *es* el informe de esos errores, y negarlo justo entonces
dejaría al cliente sin lo único que le dice qué fila falló.

### Importación del catálogo maestro de LOVs

Prefijo propio: `ConfigurationApiPaths.BASE_PATH + "/lovs/jobs"` → `/api/v1/configuration/lovs/jobs`

| Método | Ruta | Permiso | Respuesta |
|---|---|---|---|
| POST | `/import?dryRun=false` (multipart, campo `file`) | `CONFIG_IMPORT` + rol `LOV_MANAGE` | 202 · 400 · 429 |
| GET | `/import/template` | `CONFIG_READ` | 200 (`.xlsx`) |
| GET | `/{jobId}` | `CONFIG_READ` | 200 · 404 |
| GET | `/{jobId}/file` | `CONFIG_READ` | 200 · 404 · 409 · 410 |

Carga `data/lov-master.xlsx` (ver `data/README.md`): da de alta o actualiza cada LOV **por su
código**, así que reimportar el mismo fichero es idempotente. Solo se cargan las filas marcadas
`ENABLED=SI`. Con `dryRun=true` no se escribe nada y el informe describe exactamente lo que haría
la carga real, que es la forma prevista de revisarla antes de aplicarla.

El fichero descargable en `/{jobId}/file` es el informe en JSON, y está disponible **también
cuando el trabajo termina con errores**: es justo entonces cuando hace falta leerlo. A diferencia
de las exportaciones, aquí `409` significa "aún no ha terminado", no "no está COMPLETED".

El catálogo también puede sembrarse al arrancar con `app.lov.seed-on-startup=true`
(desactivado por defecto: escribir en base de datos al levantar el proceso es algo que hay que
pedir explícitamente). Ambas vías pasan por el mismo `LovMasterImporter`.

### Plantillas de importación y formatos de exportación

Quien prepara un fichero para importar, o elige un formato para exportar, tiene que saber qué va
dentro sin leer el código. Las dos cosas las da el servicio, con la misma definición con la que
lee o escribe, para que lo que se explica no se separe de lo que se hace.

**La plantilla de cada importación** (`GET /profiles/jobs/import/template`,
`plantilla-maestro-perfiles.xlsx`; `GET /lovs/jobs/import/template`, `plantilla-catalogo-lov.xlsx`)
es un libro listo para rellenar, generado al pedirlo (`ProfileMasterTemplate`, `LovMasterTemplate`,
escritos por `ImportTemplateWriter` sobre `ExcelWriter`):

- una primera hoja, `INSTRUCCIONES`, con los pasos (cargar antes el catálogo, simular, corregir e
  importar), las reglas comunes (la cabecera, `ENABLED`, el KP en metros, los códigos de catálogo y su
  separador «|», el tamaño máximo), las hojas en el orden en que se cargan y, de cada una, sus
  columnas: si es obligatoria, su formato, qué es y un ejemplo;
- detrás, una hoja por cada una de las que lee el importador, con su nombre exacto y solo la fila de
  cabecera, en verde oscuro las columnas obligatorias. Cada celda de datos lleva la ayuda de su
  columna al seleccionarla y, donde los valores son unos pocos (`SI`/`NO`, el slot de una ménsula, el
  accionamiento de un seccionador, las entidades del catálogo), su desplegable.

Lo que dice de obligatorio es lo que exige el lector: `REQUIRED` es una columna que tiene que estar
en la cabecera y llevar valor; `REQUIRED_VALUE`, una que puede faltar en la cabecera pero cuyo valor
exige el importador (el estado de un perfil, el tipo y el orden de una ménsula, la empresa de un
paquete); `HEADER_ONLY`, una que tiene que estar aunque la celda vaya vacía (las estaciones de una
vía, el perfil de un seccionador). Los tests leen la plantilla con el parser de verdad: tal cual sale
no da error ni carga nada, sus ejemplos se cargan con sus valores, quitar una columna obligatoria es
el error de cabecera del parser y quitar una opcional no lo es, y sus columnas son las del maestro de
`data/` menos las informativas (`ProfileMasterTemplateTest`, `LovMasterTemplateTest`). Una columna que
el parser empiece a leer va también a su plantilla.

**Los formatos de exportación** (`GET /profiles/jobs/export/formats`) son una lista con cada
`mapperType`: su nombre, su título, qué es, si es el de por defecto, sus columnas (nombre, qué es y un
ejemplo, en el orden del fichero), el tipo de fichero, el separador, la codificación, si lleva
cabecera, cómo sale lo que falta (`N/A`), el orden de las filas, dos líneas de ejemplo y unas notas.
Sale de `ProfileExportService.describeFormats()`, la misma lista de la que sale la cabecera del CSV
(`resolveHeader`), y `ProfileExportServiceCsvTest` comprueba que cada formato escribe tantos campos
como columnas dice.

### Republicado de datos maestros

Prefijo propio: `ConfigurationApiPaths.BASE_PATH + "/master-data/republish"` →
`/api/v1/configuration/master-data/republish`

| Método | Ruta | Permiso | Respuesta |
|---|---|---|---|
| POST | `/?entity=profile&trackId=2` | `CONFIG_IMPORT` | 202 · 400 · 429 |
| GET | `/{jobId}` | `CONFIG_READ` | 200 · 404 |

`entity`: `execution-package`, `station`, `track`, `profile`, `disconnector`, `section-insulator`,
`track-access-point` o `all` (todos, en ese orden: primero los que nombran a los demás). Los paquetes, las
estaciones y las vías van siempre enteros. `trackId` acota **solo** perfiles y puntos de acceso; `stationId` **solo** seccionadores y aisladores
(un seccionador sin estación va sin filtro, nunca con uno); `all` no admite filtros. Cualquier otra
combinación es un 400, igual que una selección vacía o una que supere `app.jobs.republish.max-items`.

**El problema que resuelve.** Los eventos de datos maestros solo nacen al pasar por la capa de
servicio: `BaseService.create/update/bulkCreate` y `CRUDService.delete` publican un
`EntityChangeApplicationEvent` que `MasterDataEntityChangedEventListener` convierte en una fila de
outbox. Lo que ya estaba en la base cuando se conectó un consumidor nuevo **no publicó nunca nada**,
así que ese consumidor nace vacío y nadie va a volver a editar los once mil perfiles que ya estaban.
Esto los recorre y escribe por cada uno el mismo evento que habría escrito una edición.

Cuatro decisiones que lo sostienen:

- **Se publica como `UPDATED`.** No hay un valor nuevo en `MasterDataOperation`, y no por pereza: el
  valor viaja en el contrato del mensaje, así que uno desconocido rompería a `mto-stock` —ya
  desplegado— al deserializar.
- **Cada lote lee y publica en la MISMA transacción.** El `sequence_number` lo asigna la base al
  insertar la fila de outbox, y el consumidor descarta por marca de agua lo que llega con un número
  menor del que ya aplicó. Si el trabajo leyera la entidad, alguien la editase y el trabajo
  escribiera después, el republicado viajaría con un número **más alto** y datos **más viejos**:
  pisaría la edición en destino, en silencio. Compartir transacción estrecha la ventana de todo el
  trabajo a un lote; **no la cierra** —sin bloqueo pesimista una edición confirmada entre la lectura
  y el `INSERT` todavía puede quedar por debajo—, así que conviene lanzarlo en una ventana sin
  ediciones.
- **Se recorren ids por páginas y cada uno se relee con `findByIdForMessaging`**, el método con
  `@EntityGraph` que usa el listener de un cambio real. Así el payload republicado es idéntico al de
  una edición y el mapeador no dispara un select por relación. Las consultas son un keyset **solo de
  ids** (`findIdsForRepublish`), no el `findNextPage` de la exportación: aquél exige `trackId` y
  arrastra `join fetch` de colecciones, y una colección con `Pageable` hace que Hibernate pagine **en
  memoria** (HHH000104), de modo que cada página cargaría todas las filas restantes de la vía.
- **Cupo propio** (`JobSlotGroup.REPUBLISH`, `app.jobs.republish.max-concurrency`), a diferencia de
  las importaciones, que van en `BULK`. Un republicado no es una ráfaga de escrituras sobre las
  tablas de negocio, es un recorrido de lectura que solo escribe outbox; meterlo en `BULK` —que es
  de uno— dejaría bloqueada cualquier importación durante todo el recorrido, y al revés.

**Es reejecutable.** Al otro lado el upsert es idempotente por `(source_service, source_entity_id)` y
la marca de agua acepta los números nuevos por ser mayores, así que relanzarlo no duplica nada.

Lo que **no** viaja en la respuesta: la entidad republicada y el `stationId`. `async_job` no tiene
columnas para ellos y añadirlas para un trabajo puntual no lo justifica; quedan en el log de
arranque, igual que el `dryRun` de la importación de perfiles. El `trackId` sí, porque su columna ya
existe y significa exactamente eso.

Este trabajo **no produce fichero**: `GET /{jobId}/file` no existe en esta ruta.

Un republicado de miles de perfiles deja miles de filas en `outbox_message`; la purga del outbox
(`app.outbox.purge.retention`, 7 días) se las lleva después.

### Arranque de un trabajo

```
HTTP/1.1 202 Accepted
Location: https://host/api/v1/configuration/profiles/jobs/6f1c...-...
Content-Type: application/json

{
  "id": "6f1c...",
  "type": "PROFILE_BULK_CREATE",
  "status": "PENDING",
  "createdAt": "2026-08-27T09:12:03Z",
  "totalItems": 4200,
  "processedItems": 0,
  "successfulItems": 0,
  "failedItems": 0
}
```

Los campos que no aplican se **omiten** en lugar de viajar a `null`. `totalItems` es uno de ellos
mientras no se sabe:

- en un alta o una modificación masiva se conoce desde el 202: es el tamaño de la lista enviada;
- en una exportación falta hasta que termina, cuando ya se sabe cuántos perfiles se han escrito;
- en una importación no se conoce nunca;
- en un republicado se cuenta antes de crear la fila, así que también llega en el 202.

### Consulta del estado

```json
{
  "id": "6f1c...",
  "type": "PROFILE_BULK_CREATE",
  "status": "COMPLETED_WITH_ERRORS",
  "createdAt": "2026-08-27T09:12:03Z",
  "startedAt": "2026-08-27T09:12:03Z",
  "finishedAt": "2026-08-27T09:14:41Z",
  "totalItems": 4200,
  "processedItems": 4200,
  "successfulItems": 4197,
  "failedItems": 3,
  "itemErrors": [
    { "index": 118, "operation": "create", "code": "ValidationException", "message": "kp obligatorio [kp]" }
  ]
}
```

En una exportación terminada aparece además:

```json
"downloadUrl": "/api/v1/configuration/profiles/jobs/6f1c.../file"
```

`downloadUrl` es una **ruta HTTP**, no una ruta del servidor: la ubicación real del CSV no sale
nunca de la aplicación. Tampoco se persiste, se deriva del tipo y del estado — persistirla habría
significado descubrir, el día que cambie el prefijo de la API, que hay miles de filas apuntando a
una ruta que ya no existe.

### Listado

`GET /api/v1/configuration/jobs` lista los trabajos de **todas** las familias, del más reciente al
más antiguo, con `CONFIG_READ`. Hasta aquí un trabajo solo se podía consultar por id: quien lo
lanzaba era el único que podía volver a verlo, y solo mientras recordase el identificador (el
backoffice guardaba la lista en la sesión de la persona, y un reinicio la perdía). La tabla ya
tenía todos los trabajos hasta la purga (§5); esto solo la lee.

| Parámetro | Valores |
|---|---|
| `type` | `PROFILE_EXPORT`, `PROFILE_BULK_CREATE`, `PROFILE_BULK_UPDATE`, `PROFILE_IMPORT`, `LOV_IMPORT`, `MASTER_DATA_REPUBLISH`; ausente, todos |
| `status` | los seis estados de §3; ausente, todos |
| `page`, `size`, `sort` | los de Spring Data (20 por página). `sort` admite `createdAt`, `startedAt`, `finishedAt`, `status` y `type`; cualquier otro campo cae a `createdAt,desc` sin dar error, para que un cliente no pueda pedir un orden por una columna sin índice |

Cada fila lleva lo que las tres respuestas de detalle tienen en común (`id`, `type`, `status`, las
tres fechas, `trackId`, `mapperType`, los contadores y `error`), con la misma regla de omitir lo que
no aplica. **No lleva `itemErrors` ni `downloadUrl`**: los errores por elemento pueden ser miles de
líneas por trabajo y se piden al detalle de la familia, y la descarga también
(`GET /{familia}/{jobId}/file`). La página tiene la forma `{content, page:{size, number,
totalElements, totalPages}}` de `README_API.md` §6.

```json
{
  "content": [
    { "id": "6f1c...", "type": "PROFILE_EXPORT", "status": "COMPLETED", "createdAt": "2026-08-27T09:12:03Z",
      "startedAt": "2026-08-27T09:12:03Z", "finishedAt": "2026-08-27T09:12:09Z", "trackId": 123,
      "mapperType": "basic", "totalItems": 4200, "processedItems": 4200, "successfulItems": 4200, "failedItems": 0 }
  ],
  "page": { "size": 20, "number": 0, "totalElements": 1, "totalPages": 1 }
}
```

### Descarga

| Situación | Código | Por qué |
|---|---|---|
| El trabajo no existe | 404 | — |
| El trabajo no produce fichero (carga masiva) | 404 | no hay recurso |
| El trabajo no está `COMPLETED` | **409** | el recurso existe y la petición es legítima; falta esperar. Un 404 mandaría al cliente a buscar un error en su identificador |
| El fichero ya no está | **410** | existió y no está. Un 404 sugiere reintentar; un 410 dice que hay que relanzar la exportación |
| Todo bien | 200 | `text/csv` en una exportación, `application/json` en una importación; `Content-Disposition: attachment` |

Una **importación** admite además `COMPLETED_WITH_ERRORS`, y no por laxitud: su fichero es el
informe de lo que pasó. Una exportación solo se sirve completa, porque un CSV a medias no es un CSV.

---

## 3. Estados

```
PENDING ──▶ RUNNING ──┬──▶ COMPLETED               (nada falló)
                      ├──▶ COMPLETED_WITH_ERRORS   (éxito parcial)
                      └──▶ FAILED                  (error global)

REJECTED  (estado terminal de entrada: nunca llegó a encolarse)
```

Tipos: `PROFILE_EXPORT`, `PROFILE_BULK_CREATE`, `PROFILE_BULK_UPDATE`, `LOV_IMPORT`,
`PROFILE_IMPORT`, `MASTER_DATA_REPUBLISH`.

> Añadir un valor a `JobStatus` o `JobType` exige **una migración de Flyway** que amplíe el `CHECK`
> de `async_job`. `ddl-auto: validate` no comprueba los `CHECK`, así que el fallo no saldría al
> arrancar: saldría en el primer `INSERT`, ya en producción.

---

## 4. Capacidad: 429 **y** `REJECTED`

Cuando no hay hueco se hacen las dos cosas:

- el controlador responde **429 Too Many Requests** con `Retry-After`, que es lo que un cliente
  entiende y sabe reintentar. Un 202 con un trabajo que nunca va a correr sería mentirle;
- el trabajo **se persiste** como `REJECTED`, con su `Location`. Eso es lo que hace el rechazo
  observable: queda un identificador que consultar y la métrica
  `mto.jobs.submitted.total{outcome="rejected"}` para contarlos.

Hay **tres** grupos de cupo —`EXPORT`, `BULK` y `REPUBLISH`—, cada uno con su clave de cerrojo, de
modo que pedir hueco para uno no espera por los otros.

Que la ejecución sea en hilos virtuales no elimina la necesidad de un tope, más bien al contrario:
crear diez mil hilos virtuales es trivial, y justamente por eso nada frena por sí solo a diez mil
trabajos peleándose por las conexiones de HikariCP. **El recurso escaso no es el hilo, es la
conexión.** Exportaciones y cargas masivas tienen cupos separados porque no compiten por lo mismo:
una es una lectura larga, la otra una ráfaga de escrituras.

La reserva nunca espera. Encolar la petición HTTP hasta que hubiera hueco sería volver al problema
que esta capa viene a resolver.

### El cupo es del despliegue, no de cada réplica

El tope se cuenta **contra la tabla**, no contra un semáforo en memoria. Un semáforo es uno por JVM,
así que con tres réplicas «máximo 2 exportaciones» eran seis contra la misma base de datos — justo
lo que el tope existía para impedir.

La reserva es un `INSERT` condicionado, atómico:

```
pg_advisory_xact_lock(clave del grupo)      -- serializa el "mira y coge"
SELECT count(*) ... WHERE job_type IN (…)
                      AND status IN ('PENDING','RUNNING')
                      AND heartbeat_at > now() - timeout
if count >= tope  → INSERT ... REJECTED
else              → INSERT ... PENDING
```

Todo en **una** transacción. Separar el «cuenta» del «inserta» reabre una condición de carrera de
manual: dos peticiones simultáneas leen el mismo recuento, las dos ven hueco y las dos entran. Con
un tope de uno, eso son dos cargas masivas a la vez. El cerrojo es *advisory* porque el cupo es un
concepto, no una fila que bloquear, y se suelta solo al confirmar: no hay ruta de error que lo deje
cogido. Cada grupo tiene su clave, así que pedir hueco de exportación no espera por uno de carga.

De paso desaparece una clase entera de fallos: **el hueco no lo suelta nadie**. Se deja de ocupar
porque el trabajo sale de un estado vivo, no porque alguien acuerde devolver un permiso. El permiso
no devuelto —que reducía el tope en silencio— ya no puede existir.

### El latido

Contar filas `RUNNING` tiene un problema propio: si una réplica muere a mitad de una exportación, su
fila se queda en `RUNNING` para siempre y el hueco no vuelve nunca.

Por eso un trabajo ocupa sitio **mientras late**, no mientras su fila diga `RUNNING`. Cada réplica
refresca `heartbeat_at` de todos sus trabajos vivos con **un solo UPDATE** cada
`app.jobs.heartbeat.interval`; pasado `app.jobs.heartbeat.timeout` sin latir, el trabajo deja de
contar y su hueco queda libre solo.

El latido es **independiente del progreso**, y esa separación es deliberada: atarlo al volcado de
contadores habría sido gratis, pero un trabajo cuyo elemento en curso tarda cinco minutos habría
dejado de latir estando perfectamente vivo, y otra réplica se habría llevado su hueco.

Una pasada aparte (`app.jobs.heartbeat.reaper-fixed-delay`) cierra como `FAILED` los que dejaron de
latir. **No libera cupo** —eso ya pasó al enfriarse el latido—: solo corrige el estado que se le
enseña a quien consulta, para que un trabajo difunto no aparezca eternamente como `RUNNING`. Y es
segura con varias réplicas precisamente por el latido: la versión ingenua —marcar `RUNNING` como
fallidos al arrancar— habría matado los trabajos vivos de las demás.

**Lo que el reaper cierra, cerrado queda.** Un trabajo puede dejar de latir sin que su proceso haya
muerto (una pausa larga, la base sin responder al latido), y su hilo sigue trabajando después de que
el reaper lo haya dado por `FAILED`. Antes ese hilo escribía encima su `RUNNING`, sus contadores o su
`COMPLETED`: el trabajo resucitaba, con un `job.finished` que contradecía lo ya enseñado y quizá con
otro igual ya relanzado en su hueco. Ahora **toda escritura de estado** (`markRunning`,
`saveProgress`, `markFinished`) empieza por un `UPDATE … WHERE id = ? AND status IN ('PENDING',
'RUNNING')` (`AsyncJobRepository.claimActive`) cuya respuesta es el número de filas: con 0 no se
escribe nada ni se publica `job.finished`, y queda un `WARN`; con 1 la fila queda bloqueada hasta el
commit, así que el reaper que llegue en ese momento espera y ya no la ve activa. Vale igual para un
segundo cierre de un trabajo ya terminado. Lo fija `AsyncJobSlotIT`.

## 5. Purga

`async_job` solo crece y el directorio de exportación acumula CSV para siempre. De los dos, **el
disco es el que da problemas antes**: una exportación de una vía grande son megas y nadie los
borraba.

Cada `app.jobs.purge.fixed-delay` se borran los trabajos **terminados** anteriores a
`app.jobs.purge.retention`, por lotes y con una transacción corta por lote — igual que la purga del
outbox, para que el trabajo hecho quede confirmado aunque la pasada se corte y ninguna transacción
bloquee el vacuum de la tabla.

Dos detalles que importan:

- **El fichero se borra antes que la fila.** Al revés, un corte entre las dos operaciones dejaría un
  CSV que ya no referencia nadie y que ninguna pasada volvería a mirar. Así el peor caso es un
  fichero borrado cuya fila sigue ahí, que la siguiente pasada recoge sin inmutarse.
- **Hay una barrida de huérfanos**, porque los huérfanos existen: una exportación que falla a mitad
  deja un CSV escrito a medias cuyo nombre **nunca llegó a guardarse** —solo se guarda cuando el
  volcado termina bien—, así que ninguna fila lo delata. La barrida solo toca ficheros con el patrón
  que genera esta aplicación: el directorio puede estar compartido, y una limpieza que borra lo que
  no reconoce es una limpieza que un día se lleva algo que importaba.

Los trabajos vivos no se purgan aunque sean viejos: borrarle la fila a uno que avanza sería peor que
dejarlo.

## 6. Métricas

Sin ellas, quedarse sin cupo es invisible: la aplicación responde 429, deja su fila y nadie se entera
hasta que alguien se queja de que «no le deja exportar».

| Métrica | Tipo | Etiquetas |
|---|---|---|
| `mto.jobs.submitted.total` | contador | `type`, `outcome` = `accepted`/`rejected` |
| `mto.jobs.finished.total` | contador | `type`, `status` |
| `mto.jobs.duration` | timer | `type`, `status` |
| `mto.jobs.reaped.total` | contador | — |
| `mto.jobs.active` | gauge | `group` |
| `mto.jobs.slots.max` | gauge | `group` |

Las señales que vigilar: **`submitted.total{outcome="rejected"}`** subiendo de forma sostenida (los
topes se han quedado cortos, o hay zombis ocupando sitio) y **`reaped.total`** subiendo (réplicas
muriéndose a mitad de un trabajo; se recupera solo, pero alguien debería mirarlo).

Los gauges de ocupación salen del **mismo recuento que decide si hay hueco**, así que el panel
enseña exactamente lo que aplica el tope y no una aproximación por otro camino. Se refrescan desde
una foto periódica (`app.jobs.metrics-refresh-delay`), no en cada scrape: un gauge que consulta la
base de datos cada vez que Prometheus pregunta convierte la observabilidad en carga.

## 7. Configuración

```yaml
app:
  jobs:
    metrics-refresh-delay: 30s
    heartbeat:
      interval: 15s              # un UPDATE por réplica y pasada, no uno por trabajo
      timeout: 2m                # silencio a partir del cual el hueco se libera
      reaper-fixed-delay: 1m     # solo corrige el estado; el hueco ya estaba libre
    purge:
      enabled: true
      retention: 7d
      batch-size: 200
      max-batches-per-run: 20
      fixed-delay: 1h
    profile:
      export-max-concurrency: 2  # APP_JOBS_PROFILE_EXPORT_MAX_CONCURRENCY — de TODO el despliegue
      bulk-max-concurrency: 1    # APP_JOBS_PROFILE_BULK_MAX_CONCURRENCY  — de TODO el despliegue
      max-bulk-items: 50000
      export-directory: exports  # APP_JOBS_PROFILE_EXPORT_DIRECTORY
      import-report-directory: profile-imports  # APP_JOBS_PROFILE_IMPORT_REPORT_DIRECTORY
      progress-flush-interval: 2s
      max-item-errors: 50
      max-item-error-message-length: 500
    republish:
      max-concurrency: 1         # APP_JOBS_REPUBLISH_MAX_CONCURRENCY — de TODO el despliegue
      batch-size: 500            # elementos por lote, y por tanto por transaccion
      max-items: 200000          # tope, comprobado con un recuento ANTES de crear la fila
    lov:
      report-directory: lov-imports  # APP_JOBS_LOV_REPORT_DIRECTORY
```

- `heartbeat.timeout` debe quedar **holgado** respecto a `heartbeat.interval`. Con varios latidos de
  margen, una pausa larga de GC o un pico en la base de datos no bastan para que un trabajo
  perfectamente vivo sea declarado difunto y su hueco entregado a otro.
- `max-bulk-items` **llega tarde y conviene reconocerlo**: para cuando se comprueba, el cuerpo entero
  ya está deserializado en memoria en el hilo de la petición, así que no protege del cliente que
  manda un fichero de un giga. Lo que hace es convertir en un 400 explícito lo que si no sería un
  trabajo de horas que nadie pidió conscientemente. La protección de verdad es un límite de tamaño
  de petición en el proxy de entrada.
- `progress-flush-interval`: el progreso se acota **por tiempo**, no por número de elementos. Un
  elemento de una carga masiva es una transacción entera (un `UPDATE` cada 25 sería un 4% de coste),
  pero uno de una exportación es una línea de CSV: con cadencia por recuento, ese mismo 25
  significaba **cuatro mil escrituras** para exportar una vía de cien mil perfiles. Por tiempo, un
  único valor sirve para las dos clases de trabajo y el número de escrituras deja de depender del
  tamaño del trabajo.

  > **Presupuesto de conexiones.** Durante una exportación este volcado ocurre *dentro* de la
  > transacción de solo lectura que recorre la vía y, al ir en `REQUIRES_NEW`, pide una **segunda**
  > conexión mientras la primera sigue retenida. Cada exportación en curso puede ocupar dos
  > conexiones a la vez, así que la suma de los topes debe quedar holgadamente por debajo del
  > tamaño del pool de HikariCP.

## 8. Por qué las cargas van elemento a elemento

`ProfileService.bulkCreate` / `bulkUpdate` son **una sola transacción para todo el lote**. Para una
petición síncrona de veinte elementos, todo o nada es la garantía correcta. Para una carga de miles
lanzada en segundo plano es lo contrario de lo que hace falta: no hay progreso que enseñar —nada
está confirmado hasta el final— y un único elemento inválido en la posición 9.999 deshace los 9.998
anteriores.

Por eso el trabajo llama a `create` / `update` **por elemento**: cada uno abre su propia transacción
(son métodos `@Transactional` de otro bean, así que el proxy las separa de verdad) y con ellos vienen
intactas las validaciones, los mappers, la auditoría, los eventos del outbox y la invalidación de
caché. Reimplementar el bucle contra el repositorio habría sido más rápido y se habría saltado todo
eso en silencio.

**El precio es real**: N transacciones pequeñas en vez de una grande, y un evento de outbox por
elemento. Se paga a cambio de progreso visible y de que un fallo cueste un elemento. Si algún día
pesa demasiado, el paso siguiente es un método transaccional **por bloques** (cien elementos por
transacción), que conserva el progreso parcial con una fracción de los commits. Lo que no se debe
hacer es meter los miles de elementos en una única transacción.

En `bulk-update` el `id` es obligatorio y se comprueba explícitamente: sin esa comprobación,
`update` descarta el DTO sin `id` por su filtro `Utils::exists` y devuelve sin hacer nada, de modo
que el elemento se contaría como exitoso y el cliente creería haber modificado algo que nunca se
tocó. En `bulk-create` no se exige.

---

## 9. Piezas

| Clase | Papel |
|---|---|
| `controller.synchronous.infraestructure.ProfileJobController` | contrato HTTP. **Ningún** método devuelve `CompletableFuture` |
| `service.infraestructure.jobs.ProfileJobService` | arranque, salto de hilo y cierre del trabajo |
| `service.infraestructure.jobs.AsyncJobStore` | estado y reserva de cupo, cada operación en `REQUIRES_NEW` |
| `service.infraestructure.jobs.AsyncJobHeartbeat` | señal de vida de los trabajos de esta réplica |
| `service.infraestructure.jobs.AsyncJobReaper` | cierra los que dejaron de latir |
| `service.infraestructure.jobs.AsyncJobPurgeService` / `…Scheduler` | borrado de filas y ficheros viejos |
| `service.infraestructure.jobs.AsyncJobMetrics` / `…Scheduler` | Micrometer |
| `service.infraestructure.jobs.ProfileJobProgress` | contadores + volcado periódico |
| `service.infraestructure.jobs.ProfileExportJobRunner` / `ProfileBulkJobRunner` | el trabajo en sí |
| `controller.synchronous.infraestructure.MasterDataRepublishJobController` | contrato HTTP del republicado |
| `service.infraestructure.jobs.MasterDataRepublishJobService` | arranque y cierre del republicado |
| `service.infraestructure.jobs.MasterDataRepublishJobRunner` | recorrido por páginas de ids |
| `service.infraestructure.jobs.MasterDataRepublishBatchPublisher` | la transacción del lote: lee y publica dentro de ella |
| `enums.jobs.MasterDataRepublishTarget` | qué se republica y por qué se acota cada tipo |
| `service.infraestructure.jobs.MasterDataRepublishSources` | de dónde sale cada tipo: su recuento, sus páginas de ids y su lectura con el grafo de mensajería |
| `service.infraestructure.jobs.ProfileJobFiles` | dueño del directorio de exportación: nombra, localiza, borra |
| `service.infraestructure.imports.ProfileMasterTemplate` / `service.lov.imports.LovMasterTemplate` | la plantilla de cada importación: sus hojas, sus columnas y sus instrucciones |
| `core.excel.ImportTemplateWriter` + `core.excel.ExcelWriter` | la plantilla como libro: la hoja de instrucciones, las cabeceras, la ayuda y los desplegables |
| `ProfileExportService.describeFormats()` | lo que contiene cada formato de exportación, de la misma lista que su cabecera |
| `service.infraestructure.jobs.JobFinishedEventPublisher` | el evento `job.finished` en el outbox, en la transacción del cierre (ver §12) |
| `service.infraestructure.jobs.JobCorrelation` | el `jobId` como `correlationId` del hilo de fondo |
| `enums.jobs.JobSlotGroup` | grupos de cupo y claves de cerrojo |
| `controller.synchronous.infraestructure.AsyncJobController` + `service.infraestructure.jobs.AsyncJobQueryService` | el listado de todas las familias (`GET /jobs`), solo lectura |
| `entity.jobs.AsyncJob` + `repository.jpa.jobs.AsyncJobRepository` | persistencia |
| `db/migration/V6…`, `V7__async_job_heartbeat.sql` | tabla `async_job` y latido |

Cuatro decisiones que sostienen el resto:

- **El executor es el de la aplicación** (`applicationTaskExecutor`), no uno propio. Es el que
  propaga el `SecurityContext`: sin eso el trabajo correría sin identidad y, como el
  `SecurityContextHolder` no protesta por estar vacío, la auditoría de cada perfil creado por una
  carga masiva se habría atribuido a «system» sin que nadie lo notara.
- **El estado se confirma aparte del trabajo** (`REQUIRES_NEW`). Si compartieran transacción, nadie
  vería progreso hasta el final y —peor— el intento de dejar constancia de un fallo se iría abajo
  con la transacción que falló, dejando el trabajo eternamente en `RUNNING` sin explicación.
- **Un fallo global conserva el diagnóstico.** Al cerrar en `FAILED` viajan los contadores y los
  errores por elemento ya recogidos: son lo único que dice por dónde iba el trabajo cuando se cayó.
  En una exportación el nombre del fichero solo se fija cuando el CSV está completo, así que un
  volcado a medias no llega a ofrecerse para descarga.
- **El cupo se reserva en la base de datos, no en memoria**, y se ocupa mientras el trabajo late.
  Así el tope es del despliegue entero y ningún proceso muerto se queda un hueco para siempre.

## 10. Limitaciones conocidas

- **Los ficheros se escriben en un directorio del proceso.** Con varias réplicas, `export-directory`,
  `import-report-directory` y `app.jobs.lov.report-directory` deben apuntar a almacenamiento
  compartido; si no, la descarga responderá 410 cuando la sirva una réplica distinta de la que
  generó el fichero. El cupo ya es de clúster; el fichero lo es solo si su directorio lo es.

  En OpenShift los tres van a un PVC `ReadWriteMany` (CephFS de ODF, por ejemplo) montado en `/data`:

  ```yaml
  APP_JOBS_PROFILE_EXPORT_DIRECTORY: /data/exports
  APP_JOBS_PROFILE_IMPORT_REPORT_DIRECTORY: /data/profile-imports
  APP_JOBS_LOV_REPORT_DIRECTORY: /data/lov-imports
  ```

  Los directorios los crea el servicio al escribir el primer fichero (`Files.createDirectories`), así
  que **la raíz del volumen tiene que admitir escribir al UID del pod**. Montado, el PVC tapa el `/data`
  de la imagen y sus permisos para el grupo 0: lo que cuenta son los del volumen. Con la SCC
  `restricted-v2` el pod lleva un `fsGroup` del rango del namespace, y un driver CSI que lo aplica
  (`fsGroupPolicy`, como el de CephFS de ODF) le da la raíz a ese grupo; si el del clúster no lo hace,
  la raíz se prepara aparte (un `chmod g+w` una vez) o se usa un subdirectorio ya escribible. Se
  comprueba con `oc rsh deploy/mto-configuration touch /data/.probe`. En Docker Compose el volumen con
  nombre de `compose.yaml` hereda al crearse los permisos de la imagen, y no hay que hacer nada.

  **Sin ese PVC, con más de una réplica, una descarga responde 410** cada vez que la atiende una réplica que no generó el fichero,
  aunque el trabajo haya terminado bien; un `ReadWriteOnce` tampoco sirve, porque solo lo monta el
  nodo de una de ellas. La purga (§5) corre en todas las réplicas sobre el mismo directorio, y no
  importa: borrar un fichero que otra ya borró no es un error.
- **No hay cancelación** de un trabajo en curso.
- **`max-bulk-items` no protege de la memoria**, solo del trabajo inútil (ver §7).
- **El republicado estrecha la ventana de desorden, no la cierra** (ver más arriba): una edición
  confirmada entre la lectura y el `INSERT` del outbox todavía puede quedar con un
  `sequence_number` menor. Lo correcto es lanzarlo cuando no haya ediciones en curso.
- **Un trabajo cuya réplica muere se pierde, no se reanuda.** Se cierra como `FAILED` y hay que
  volver a lanzarlo; el progreso parcial de una carga masiva ya está confirmado, así que relanzarla
  reintenta también lo que ya se hizo. Y ese cierre lo hace el reaper con un `UPDATE` masivo, sin
  pasar por `markFinished`, así que **no publica `job.finished`**: quien lo lanzó no recibe aviso.
- **Un trabajo que el reaper cerró estando vivo sigue hasta acabar, pero ya no lo cuenta.** Su hilo no
  se interrumpe: lo que haga a partir de ahí (perfiles escritos, eventos de datos maestros) es real
  y queda confirmado, y su fila se queda en `FAILED` «dejó de dar señales de vida» sin contadores
  nuevos ni `job.finished` (§4). Es el precio de no resucitarlo; que no ocurra depende de que
  `app.jobs.heartbeat.timeout` sea holgado frente al intervalo del latido.

## 11. Cambios en lo que ya existía

Todo aditivo salvo la exportación antigua, que se quitó después:

- `ProfileExportService`: deja de crear su propio `ExecutorService` (que nunca se cerraba y corría
  **sin identidad**). Se extrae `writeCsv(...)` síncrono, se añaden `resolveMapper` /
  `resolveHeader` / `resolveMapperName`, los fallos de E/S salen como `UncheckedIOException` y se
  crean los directorios que falten.
- **`GET /profiles/track/{id}/export` ya no existe.** Exportaba en segundo plano sin estado ni aviso
  de fallo, a `exports/profiles-track-{id}.csv` relativo al proceso —sin pasar por
  `export-directory`, así que con varias réplicas el fichero quedaba en la de turno—, contestaba con
  esa ruta del servidor en texto y no había forma de descargarlo; la purga de huérfanos (§5) además
  borraba ese fichero, porque su nombre encaja con los de los trabajos. No lo usaban ni
  `mto-backoffice` ni `mto-frontend`. Con él se fueron `exportToCsvAsync` y
  `exportToCsvNoWindowAsync`, que estaba `@Deprecated` (cargaba la vía entera en memoria). Ahora
  responde 404; se exporta con `POST /profiles/jobs/export`, los mismos tres formatos con cabecera.
- `SecurityConfiguration`: se añaden los patrones de las rutas nuevas. Sin ellos habrían caído en la
  regla general del verbo y **bastaría `config-write` para lanzar una carga masiva**.
- `application.yaml`: bloque `app.jobs`.
- `FlywayMigrationIT`: versiones esperadas hasta `7`, más comprobaciones de `async_job` (columnas,
  latido obligatorio, índices parciales y `CHECK` de estado).

## 12. El evento `job.finished`

Un trabajo que llega a un estado terminal por `AsyncJobStore.markFinished` deja en el outbox, **en
la misma transacción `REQUIRES_NEW` que su estado**, el evento `mto.configuration.job.finished`
(`JobFinishedEventPublisher`): o se confirman los dos o ninguno. Sale por `mto.configuration.exchange`
—el exchange propio del servicio, no el de datos maestros— con `eventType`
`CONFIGURATION_JOB_FINISHED`, agregado `job`/`<jobId>` y `data` en la forma `DomainEvent`:

```json
{
  "entityName": "job",
  "entityId": "00000000-0000-4000-8000-0000000000aa",
  "eventName": "finished",
  "values": {
    "jobId": "00000000-0000-4000-8000-0000000000aa",
    "type": "LOV_IMPORT",
    "status": "COMPLETED_WITH_ERRORS",
    "createdBy": "config.responsable",
    "createdAt": "2026-09-29T07:00:00Z",
    "startedAt": "2026-09-29T07:00:01Z",
    "finishedAt": "2026-09-29T07:00:09Z",
    "totalItems": 120,
    "processedItems": 120,
    "successfulItems": 118,
    "failedItems": 2,
    "fileName": "lov-import-00000000-0000-4000-8000-0000000000aa.json",
    "trackId": null,
    "mapperType": null,
    "errorMessage": null
  }
}
```

El sobre completo, con `actor` (quien lanzó el trabajo, porque el executor propaga su
`SecurityContext` al hilo de fondo) y `correlationId` (el propio `jobId`), está en
`docs/messaging/examples/job-finished.json`; `MessagingContractExamplesTest` lo mantiene igual que
el código. Lo consume `mto-notification`, que avisa a quien lo lanzó con un resumen («Importación
de LOV terminada: 120 filas, 2 errores») en vez de con los miles de eventos de datos maestros que
una importación emite por el camino. Por eso mismo el detalle de errores por elemento **no viaja**:
puede pesar megas, y para eso está el trabajo, al que el aviso enlaza.

Tres cosas que conviene saber:

- **El `jobId` es el `correlationId` del hilo de fondo** (`JobCorrelation.wrap`, al encolar). Todo lo
  que el trabajo escribe en el outbox —cada evento `profile` de una importación, su `job.finished`—
  sale con él, y cada línea de log del trabajo también. Es lo que permite a `mto-notification`
  contar una importación entera como una sola ráfaga.
- **Un trabajo rechazado por capacidad no publica nada.** Nace y muere `REJECTED` en la petición
  que lo lanzó, que ya se lleva el 429.
- **Con `app.rabbitmq.enabled=false` no hay evento**, como tampoco lo hay de datos maestros: el
  publicador es condicional y `AsyncJobStore` lo recibe como `ObjectProvider`.
