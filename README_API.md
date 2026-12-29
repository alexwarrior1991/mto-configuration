# API de configuración — cómo se usan los endpoints

Guía práctica de las rutas síncronas de infraestructura, las listas de valores y la fachada
asíncrona. El foco está en lo que **no** se deduce leyendo el OpenAPI: qué código devuelve cada
verbo, quién manda cuando el id viaja dos veces, y sobre todo **cómo se tratan las colecciones de
hijos en una modificación**, que es donde es fácil equivocarse y borrar datos.

Ruta base: `/api/v1/configuration` — en los ejemplos aparece como `$BASE`.

---

## 1. Un vistazo rápido

| Verbo y ruta | Código | Cuerpo de respuesta |
|---|---|---|
| `GET $BASE/{recurso}/{id}` | `200` | el DTO |
| `POST $BASE/{recurso}` | **`201`** | el DTO creado, con su `id` |
| `POST $BASE/{recurso}/bulk` | **`201`** | array de DTO creados |
| `PUT $BASE/{recurso}/{id}` | `200` | el DTO actualizado |
| `PUT $BASE/{recurso}/bulk` | `200` | array de DTO actualizados |
| `DELETE $BASE/{recurso}/{id}` | **`204`** | vacío |
| `DELETE $BASE/tracks/{id}?cascade=true` | **`204`** | vacío: la vía con todo lo suyo |
| `GET $BASE/{recurso}/paged` | `200` | página de Spring Data |
| `POST $BASE/{recurso}/search` | `200` | página de Spring Data |
| `POST $BASE/{recurso}/filter` | `200` | página de Spring Data |
| `GET $BASE/tracks/{id}/schematic` | `200` | el esquema de la vía, cacheado (§6) |
| `GET $BASE/tracks/map` | `200` | el mapa de la catenaria: los postes con coordenadas, vía a vía, cacheado (§6) |
| `GET $BASE/tracks/map/kml` | `200` | ese mapa como fichero KML, para Google Earth (§6) |
| `GET $BASE/{recurso}/{id}/revisions` | `200` | el historial de cambios de la fila, paginado (§6); pide además `config-audit` |

Recursos de infraestructura: `cantilevers`, `disconnectors`, `execution-packages`, `profiles`,
`section-insulators`, `stations`, `steady-arms`, `track-access-points` (§4 quinquies), `tracks`.
Aparte, `business-entities` (las empresas a las que apunta el `companyId` de un paquete) es de
**solo lectura**: `GET $BASE/business-entities` y `GET $BASE/business-entities/{id}`. Se cargan con
el maestro de perfiles, no por la API.

**Las filas de una lista no llevan hijos.** En `/paged`, `/search` y `/filter` de
`execution-packages`, `stations` y `tracks`, las colecciones (`tracks`, `stations`, `profiles`,
`disconnectors`, `sectionInsulators`) van a `null`: una página de vías con sus miles de perfiles no
es una lista, es media base de datos. El detalle (`GET $BASE/{recurso}/{id}`) las trae completas. Y
`null` es precisamente lo que deja los hijos intactos si devuelves la fila tal cual en un `PUT` (§4).

**`disconnectors` lleva el perfil legible.** Además de `profileId`, cada seccionador sale con
`profileCode` (el identificador del perfil del que cuelga) y `profileKp`, los dos **solo de
salida**: una lista de seccionadores se lee sin ir perfil por perfil, y son miles. Al escribir se
ignoran; el perfil se elige por `profileId`, que es **opcional**: no todos los seccionadores están
en un poste.

**La estación también es opcional** (`stationId`): uno en plena vía, en una zona neutra o en una
subestación no es de ninguna. Pero tiene que estar en algún sitio: con su estación, en un poste o
con su vía propia (`trackId`, abajo). Sin ninguno de los tres, 400 `BUS-001` sobre `stationId`. Dentro
de su estación (`PUT /stations/{id}` con sus `disconnectors`) la estación es la del padre y no se
mira. El que no tiene estación sale en las listas como los demás, también ordenadas por estación (en
orden ascendente, después de los que la tienen); y `GET /disconnectors/station/{id}` solo devuelve los
de esa estación.

**Un seccionador lleva su estado normal y su accionamiento** (`V25`): `normallyOpen` (`true`
normalmente abierto, `false` normalmente cerrado) y `driveType` (`MOTOR` o `MANUAL`). Los dos son
opcionales, y como el resto de la fila, un `PUT` que no los lleva los deja sin dato: se devuelven
como se leyeron (§4, «devuélvelo entero»).

**Uno sin poste lleva su propio KP y su vía** (`V26`): `kp`, en metros y como texto (`"98375.5"`),
igual que el del perfil (con signo: «El `kp` admite signo», §4 ter), y `trackId`. El KP propio es
solo sin poste: en uno con `profileId` es el de su perfil, y mandarlo es un 400 `BUS-001` sobre `kp`. Al colgar de un poste un seccionador que no lo
estaba, se manda a `null`.

**Con poste, `trackId` es la vía que maniobra cuando no es la del poste.** En un haz de vías
(talleres, cocheras) un seccionador cuelga a veces del poste de una vía y aísla otra, o une dos que
no son la del poste. Sin `trackId`, su vía es la del poste, como hasta ahora; con él, es esa, y el
poste es solo de dónde cuelga (su KP sigue siendo el del perfil). La vía del propio poste no se
guarda dos veces: mandarla como `trackId` la deja a `null`, y así vuelve en la respuesta.

**Uno que pone dos vías en paralelo lleva la otra** (`V27`): `connectedTrackId`, con poste o sin él.
Son los de puesta en paralelo (`Disc/PP`, `LoadB/PP`), que unen la catenaria de su vía con la de
otra: su vía es su `trackId` si lo tiene, y si no la del poste, y esta es con la que la une. No puede
ser la suya (400 `BUS-001` sobre `connectedTrackId`; con poste y sin `trackId` se compara con la vía
del perfil). Con `trackId`, la del poste sí puede ser la conectada: el que une la vía del poste con la
que maniobra. Es opcional y, como el resto de la fila, un `PUT` que no la lleva la quita.

**El nombre de un seccionador es único dentro de su paquete**, sin distinguir mayúsculas. Es la
clave con la que el importador del maestro lo reconoce (`data/README.md`): el paquete de su
estación, el de la vía de su poste o el de su vía propia, lo que tenga, porque la estación es
opcional. Un segundo con el mismo nombre en el mismo paquete es un **409 `BUS-002`** («El valor del
campo 'name' está repetido»), también en otra estación del paquete, en un lote y dentro del `PUT` de
su estación; en otro paquete sí entra, y uno borrado no ocupa su nombre.

**El nombre de un aislador de sección es único dentro de su estación** (`V31`), igual: 409
`BUS-002`, y uno borrado no cuenta (§4 quater).

El borrado es **lógico**: marca la fila (`deleted = true`) y deja de aparecer en las consultas. No
hay endpoint para restaurarla.

### Borrar un maestro del que cuelga algo: 409

`DELETE $BASE/{recurso}/{id}` de un maestro del que cuelga algo **vivo** es un **409 `BUS-002`**, y
no escribe nada: ni la fila, ni un evento. Antes se borraba y dejaba lo que colgaba apuntando a una
fila que ya nadie podía leer. Lo que cuelga de cada uno (lo ya borrado no cuenta):

| Maestro | Lo que impide borrarlo |
|---|---|
| paquete de ejecución | sus vías y sus estaciones |
| estación | las vías enlazadas a ella (`stationIds`), sus seccionadores, sus aisladores y sus puntos de acceso |
| vía | sus perfiles; los seccionadores que están en sus postes, la maniobran (`trackId`) o la conectan (`connectedTrackId`); los aisladores que están en ella o la conectan; las agujas de otros aisladores que dan a ella; sus puntos de acceso |
| perfil | los seccionadores de su poste |

El `detail` dice qué cuelga y cuánto, y `dependents` lo mismo en claro, para decirlo con tus
palabras (los `type`: `tracks`, `stations`, `profiles`, `disconnectors`, `sectionInsulators`,
`sectionInsulatorSwitches`, `trackAccessPoints`):

```json
{
  "status": 409,
  "code": "BUS-002",
  "detail": "No se puede borrar la vía: tiene 412 perfiles, 3 seccionadores y 1 aislador. Bórralos antes, o borra la vía entera con todo lo suyo.",
  "dependents": [
    { "type": "profiles", "count": 412 },
    { "type": "disconnectors", "count": 3 },
    { "type": "sectionInsulators", "count": 1 }
  ]
}
```

El `detail` va en lenguaje llano, sin rutas, porque las aplicaciones lo enseñan tal cual; «borrar la
vía entera» es `DELETE $BASE/tracks/{id}?cascade=true`, abajo.

Se arregla borrando o moviendo antes lo que cuelga (una vía se desenlaza de una estación quitándola
de sus `stationIds`). Un alta que llega a la vez que el borrado de su padre no se cuela: o el borrado
la ve y responde este 409, o el alta responde 400 `BUS-001` en el campo de su padre.

**Lo que no existe sin su padre se va con él**, y no impide nada: las ménsulas de un perfil con sus
brazos, el brazo de una ménsula y las agujas de un aislador. `DELETE $BASE/profiles/{id}` borra el
perfil con sus ménsulas y los brazos de ellas, y cada uno publica su `DELETED`
(README_MESSAGING.md §2.4). Antes se quedaban vivos, apuntando al perfil borrado.

### Borrar una vía entera

```bash
curl -X DELETE "$BASE/tracks/3?cascade=true" -H "Authorization: Bearer $TOKEN"    # 204
```

Con `cascade=true` (el mismo permiso, `config-delete`) se borra, en lógico y en una sola transacción,
la vía **y todo lo suyo**: sus perfiles con sus ménsulas y sus brazos, los seccionadores que están en
ella (en uno de sus postes, maniobren la vía que maniobren, o sin poste y con ella de `trackId`), sus
aisladores con sus agujas y sus puntos de acceso. Cada cosa publica su `DELETED`, el de la vía el
primero. Solo la vía tiene esta forma: un paquete o una estación se borran vacíos.

**No toca nada de otra vía.** Si algo de otra vía la nombra (un seccionador o un aislador que la
tiene de `connectedTrackId`, un seccionador en el poste de otra vía que la maniobra, la aguja de un
aislador de otra vía), el borrado es el mismo **409 `BUS-002`** y no se borra nada: ni se vacía esa
referencia (un aislador `TRACK_CONNECTION` se quedaría sin su segunda vía) ni se borra lo ajeno.
Cámbialas antes, o bórralos.

Es síncrono, y lo que tarda crece con la vía: son tres escrituras y tres eventos por perfil con su
ménsula y su brazo. Medido contra un PostgreSQL en la misma máquina: unos 4 s una vía de 500 perfiles,
5 s una de 1.000 y 10 s una de 3.000 (9.000 eventos). Con la base en otra máquina tarda más, y una
vía muy grande puede pasar de los 15 s que espera el gateway (un plazo total de la llamada, no un
tiempo sin recibir bytes): la petición devuelve un **504 del gateway, sin `Retry-After`**, que dice
que no se sabe si la operación se hizo, y el borrado **sigue y termina** (o se deshace entero); un
segundo intento responde 404 si terminó.

### Lo que apuntaba a una fila borrada

Hasta que tener algo colgando lo impidió, ni `DELETE $BASE/{recurso}/{id}` ni quitar un hijo del
`PUT` de su padre (§4) tocaban lo que colgaba del maestro. Hoy los dos son un 409, pero en las bases
que ya existían hay
filas que siguen existiendo con una referencia que ya no existe (el perfil de una vía borrada, el
seccionador de una estación o de un poste borrados, la vía de un paquete borrado):

- **Se leen.** Su `trackId`, `stationId`, `profileId` o `executionPackageId` sigue diciendo a cuál
  apuntaban; lo que se copiaba del maestro borrado va a `null` (`profileCode` y `profileKp` de un
  seccionador). En una vía, la estación borrada deja de salir en `stationIds`.
- **Modificarlas es un 400 `BUS-001` sobre ese campo**, como cualquier referencia que no existe
  (§9), mientras sigan apuntando a la fila borrada. Un seccionador o un aislador se pueden apuntar a
  otra vía viva (`trackId`, `connectedTrackId`) o quitarle la que es opcional.
- **Se borran** con su `DELETE`, y su evento `DELETED` lleva esa referencia a `null`.

---

## 2. Alta

```bash
curl -X POST "$BASE/tracks" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
        "name": "VIA 1",
        "enabled": true,
        "executionPackageId": 100
      }'
```

Responde **201** con el DTO completo, ya con `id`, `createUser`, `createDate` y `versionNumber`.

Las propiedades de auditoría que mandes en el cuerpo **se ignoran**. Es deliberado: las pone el
servidor, y aceptarlas del cliente permitiría falsear quién creó un registro. Puedes mandarlas o
no, da igual.

### Alta con hijos anidados

Los hijos van dentro del padre, **sin `id`** (todavía no existen):

```bash
curl -X POST "$BASE/profiles" \
  -H "Content-Type: application/json" \
  -d '{
        "profileId": "P-001",
        "kp": "10.500",
        "trackId": 3,
        "cantilevers": [
          { "cwHeight": "5.500", "stagger": "-30" },
          { "cwHeight": "6.000", "stagger": "30" }
        ]
      }'
```

Se insertan las tres filas (perfil + dos ménsulas) en la misma transacción, y cada ménsula queda
con su clave ajena al perfil. La respuesta trae los `id` asignados.

### Alta en lote

```bash
curl -X POST "$BASE/tracks/bulk" \
  -H "Content-Type: application/json" \
  -d '[{ "name": "VIA 1", "enabled": true },
       { "name": "VIA 2", "enabled": true }]'
```

Responde **201**. Es **una sola transacción**: si un elemento falla la validación, no se guarda
ninguno. Los errores llegan con la ruta del campo indexada: `[1].name`.

---

## 3. Modificación

```bash
curl -X PUT "$BASE/tracks/42" \
  -H "Content-Type: application/json" \
  -d '{ "id": 999, "name": "VIA PRINCIPAL", "enabled": true }'
```

**El id de la ruta manda.** El controlador hace `dto.setId(42)` antes de delegar, así que ese `999`
del cuerpo se descarta. Es lo que impide modificar el recurso 999 llamando a la ruta del 42.

La auditoría tampoco se pisa: `createUser`, `createDate` y `versionNumber` conservan lo que hay en
base de datos aunque mandes otra cosa. El `versionNumber` que mandas no se copia, se **compara**: si
no es el guardado, alguien ha escrito desde tu lectura y la respuesta es un 409 (§9). Un id que no
existe responde 404, igual al modificar que al borrar.

**Las referencias a catálogo se resuelven por su `code`** (`poleType`, `profileStatus`,
`cantileverType`, `disconnectorFunction`…); el resto del objeto no cuenta, así que devolver la que
leíste la deja como está. En un perfil, una referencia a `null` (o que no viaja) es «no la toques»,
y para quitar una opcional se manda **vacía**, sin código y sin id:

```jsonc
{
  "id": 7,
  // …el resto del perfil, como lo leíste
  "poleType": {},     // se quita
  "portal": null,     // se queda como estaba
  "versionNumber": 3
}
```

La `disconnectorFunction` de un seccionador no se puede quitar: es obligatoria, y vacía se rechaza.

**Una referencia informada tiene que existir.** Si trae `code`, se busca por él (el `id` que lo
acompañe no cuenta); si solo trae `id`, por el id. Si el catálogo no la tiene, la petición se
rechaza entera con un **400** y el error en su campo, con el código `BUS-001`:

```jsonc
// PUT /disconnectors/9 con "disconnectorFunction": { "id": 4, "code": "SurgA" }   (es «SurgeA»)
{
  "status": 400, "code": "VAL-000",
  "errors": [ { "field": "disconnectorFunction", "code": "BUS-001", "message": "…" } ]
}
```

Vale para todas las referencias a catálogo de todos los maestros, en altas, modificaciones y lotes
(`[1].poleType`), para los elementos de las listas del perfil (`sectionings[1]`, §4 ter) y para los
hijos anidados (`cantilevers[1].cantileverType`, `cantilevers[0].steadyArm.steadyArmType`,
`disconnectors[0].disconnectorFunction` dentro de su estación). Antes no daba error: dejaba la
referencia vacía con un 200, y un código mal escrito borraba el dato. `null` y `{}` no cambian: la
primera no toca nada y la segunda vacía una opcional del perfil.

---

## 4. Colecciones de hijos en una modificación — **léelo antes de tocar nada**

Esta es la parte que hay que entender. Al modificar un padre, **la lista de hijos que mandas es el
estado final completo**, no una lista de cambios. El servidor la compara con lo que hay guardado y
decide qué hacer con cada hijo según traiga `id` o no:

| Lo que mandas | Lo que hace el servidor |
|---|---|
| hijo **con `id`** que ya existe | **UPDATE** de esa fila |
| hijo **sin `id`** | **INSERT** de fila nueva |
| hijo que existe y **no mandas** | se **borra**, igual que con su `DELETE`: con lo que no existe sin él, y con un **409** si le queda algo vivo colgando |
| hijo con un `id` que no es de este padre | se **ignora** |

El borrado es **lógico**, como el de `DELETE $BASE/{recurso}/{id}`: la fila se queda marcada, con su
`id` y su historial, y deja de salir en las lecturas.

**Quitar un hijo es borrarlo, con la regla de su `DELETE` (§1).** Se va con lo que no existe sin él
(un perfil, con sus ménsulas y los brazos de ellas; un aislador, con sus agujas), y si le queda algo
vivo colgando, **el `PUT` entero es un 409 `BUS-002`** y no se escribe nada de él, tampoco los demás
cambios del cuerpo:

| Lo que quitas | Dentro del `PUT` de | Es un 409 si tiene vivos |
|---|---|---|
| una vía (`tracks`) | su paquete | perfiles, seccionadores o aisladores que están en ella o la nombran, puntos de acceso |
| una estación (`stations`) | su paquete | vías enlazadas, seccionadores, aisladores, puntos de acceso |
| un perfil (`profiles`) | su vía | seccionadores en su poste |
| un seccionador, un aislador, una ménsula, un brazo, una aguja | su padre | nada: nunca lo impiden |

Hasta ahora quitar una vía del `PUT` de su paquete borraba sus perfiles con sus ménsulas y sus brazos,
y dejaba sus seccionadores, aisladores y puntos de acceso apuntando a una vía borrada. Ya no: una vía
con perfiles no se quita así, igual que no se borra con su `DELETE`. Para dar de baja una vía con todo
lo suyo está `DELETE $BASE/tracks/{id}?cascade=true`.

La respuesta es la del `DELETE` (`detail` y `dependents`), dice el `id` del hijo quitado, y trae en
`errors[]` la colección del cuerpo de la que faltaba:

```json
{
  "status": 409,
  "code": "BUS-002",
  "detail": "No se puede quitar la vía 3: tiene 412 perfiles y 3 seccionadores. Bórralos antes, o borra la vía entera con todo lo suyo.",
  "dependents": [ { "type": "profiles", "count": 412 }, { "type": "disconnectors", "count": 3 } ],
  "errors": [ { "field": "tracks", "code": "BUS-002", "message": "No se puede quitar la vía 3: tiene…" } ]
}
```

`field` es el nombre de la colección (`tracks`, `stations`, `profiles`), sin la ruta de su padre ni
índice: el hijo que lo impide no está en el cuerpo. Se cuenta **el estado final** del `PUT`: lo que el
mismo cuerpo borra en otra parte no cuenta (quitar una vía y, en su estación, el seccionador que la
nombraba, entra).

**Cada hijo publica su propio evento**, en la misma transacción que el del padre
(README_MESSAGING.md §2.4): `DELETED` el que se quita y cada entidad de su rama, `CREATED` el que
llega sin `id` y `UPDATED` el que llega con cambios. Un hijo que devuelves tal como lo leíste no se
escribe, no cambia de `versionNumber` y no publica nada.

### Ejemplo completo

Perfil 7 con tres ménsulas en base de datos:

```
id=1  cw_height=5.500
id=2  cw_height=6.000
id=3  cw_height=6.500
```

Quieres: cambiar la altura de la 1, dejar la 2, borrar la 3 y añadir una nueva.

```bash
curl -X PUT "$BASE/profiles/7" \
  -H "Content-Type: application/json" \
  -d '{
        "profileId": "P-001",
        "kp": "10.500",
        "trackId": 3,
        "cantilevers": [
          { "id": 1, "cwHeight": "5.300", "stagger": "-30" },
          { "id": 2, "cwHeight": "6.000", "stagger": "30" },
          {           "cwHeight": "5.500", "stagger": "-35" }
        ]
      }'
```

Resultado:

```
id=1     UPDATE  cw_height=9.999    <- venía con id: se actualiza
id=2     UPDATE  cw_height=6.000    <- venía con id: se actualiza (sin cambios reales)
id=57    INSERT  cw_height=7.777    <- venía sin id: fila nueva
                                       la 3 no venía: BORRADA (deleted = true)
```

Y en el outbox, además del `UPDATED` del perfil 7: `UPDATED` de la ménsula 1, `CREATED` de la 57 y
`DELETED` de la 3. La 2 no ha cambiado y no publica.

### Los dos errores que cuestan datos

**No mandar la colección con la intención de "no tocarla".** Una lista vacía o ausente significa
*«el padre no tiene ninguno»*, y **borra todos los hijos**:

```jsonc
// PUT $BASE/profiles/7
{ "profileId": "P-001", "kp": "10.500", "cantilevers": [] }
// -> borra las tres ménsulas
```

Si sólo quieres cambiar el `kp` del perfil, **devuelve las ménsulas tal como las leíste**, con sus
`id`.

> `"cantilevers": null` —el valor JSON `null`, no una lista vacía ni el campo omitido— es lo único
> que significa *«de esta colección no digo nada»* y deja los hijos intactos. **Omitir el campo no
> vale**: el DTO lo inicializa a lista vacía, así que el servidor lee `[]` y borra. Es una salida
> para quien construye la petición desde código y sabe que no está tocando esa rama; para un
> cliente normal la regla práctica de abajo sigue siendo la buena.

**Perder los `id` al reenviar.** Si mandas los mismos hijos pero sin su `id`, el servidor entiende
que los existentes se han quitado y que llegan otros nuevos: borra tres filas e inserta tres. Los
datos acaban pareciendo correctos pero cambian de `id`, pierden su histórico de auditoría y
rompen cualquier referencia que apuntara a ellos.

**Regla práctica:** lee el recurso, modifica sobre lo leído, devuélvelo entero. Ni construyas el
cuerpo desde cero ni le quites campos.

### Dónde aplica

| Padre | Colecciones |
|---|---|
| `execution-packages` | `tracks`, `stations` |
| `stations` | `tracks`&nbsp;⚠️, `disconnectors`, `sectionInsulators` |
| `tracks` | `profiles` |
| `profiles` | `cantilevers` |
| `section-insulators` | `switches` |

⚠️ **`stations` → `tracks` es la única excepción, y desde `V17`.** Ahí la vía que no mandas se
**desliga** de esa estación; no se borra. La regla general vale para un hijo que no existe sin su
padre, y una vía sí existe: `TRACK 1` de EP4 atraviesa ZIC, BIN y HAD a la vez. Si un `PUT` sobre
ZIC que no la menciona la borrara, se la llevaría por delante también a BIN y a HAD, con sus
perfiles. Para dar de baja una vía de verdad está `DELETE $BASE/tracks/{id}?cascade=true` (§1).

Y **anida**: en un `PUT $BASE/execution-packages/{id}` puedes traer vías, y dentro de cada vía sus
perfiles, y dentro de cada perfil sus ménsulas. Cada nivel se reconcilia con la misma regla, y cada
entidad que cambia publica su evento, a cualquier profundidad.

El paquete trae cada vía dos veces, en `tracks` y dentro de cada una de sus `stations`. La que
quitas de `tracks` queda borrada aunque siga dentro de una estación del mismo cuerpo: esa copia se
ignora.

### En qué orden te llegan los hijos

El orden lo decide el servidor, no la posición en la que los mandaste:

- **Perfiles de una vía** → por `orderInTrack`, con el `kp` y el `id` de desempate. Es el orden
  físico a lo largo de la vía. Hasta `V18` ordenaba el `kp` solo, y dejó de valer: una vía puede
  llevar **dos tramos concatenados** con la kilometración reiniciada —el segundo tramo de
  `EP9A / TRACK 1` empieza en el KP 270 cuando el primero acaba en el 8947—, así que ordenar por
  `kp` no pone un tramo detrás del otro, los **mezcla**. Los perfiles sin `orderInTrack` (los dados
  de alta por la API, que no tienen posición conocida) van al final.
  ⚠️ `/profiles/track/{id}/keyset` y `/range` **siguen paginando por `kp`**: son ventanas
  kilométricas, no el recorrido de la vía, y en una vía con dos tramos ya no coinciden con el
  orden físico.
- **Resto de colecciones** → por `id`, que es simplemente un orden estable.

Mandar los hijos en otro orden no cambia nada: no hay forma de reordenarlos desde la API. Si
necesitas mover un perfil dentro de la vía, lo que se cambia es su `kp`.

La relación 1:1 va aparte, y no funciona igual en los dos casos:

- **`cantilevers.steadyArm`**: mandar el objeto crea el brazo o lo actualiza, y mandar `null` lo
  quita: se borra en lógico y publica su `DELETED`, como un hijo de una colección. Una ménsula lleva un brazo vivo como mucho (un segundo es 409 `BUS-002`), y uno borrado
  no cuenta (`V30`): tras `DELETE $BASE/steady-arms/{id}` se puede dar de alta otro en la misma
  ménsula, con `POST $BASE/steady-arms` y su `cantileverId` o dentro del `PUT` de la ménsula.
- **`profiles.disconnectors`** (y `profiles.disconnector`): son **solo de salida**, como `profileCode`
  y `profileKp` en el seccionador. `disconnectors` trae todos los seccionadores vivos del poste, por
  nombre: casi siempre uno, a veces dos (`V29`); `[]` si no lleva ninguno. `disconnector` es el
  primero de esa lista, o `null`, y sigue ahí para quien lo leía antes de `V29`. Al escribir un
  perfil se ignoran los dos: no se crea, no se modifica, no se desvincula ningún seccionador y su
  versión no se comprueba, así que da igual devolverlos como los leíste o no mandarlos. El vínculo y
  los datos son de cada seccionador, y se cambian con `PUT $BASE/disconnectors/{id}`: el perfil del
  que cuelga es su `profileId`. Se mueve de perfil cambiándolo y se desvincula mandándolo a `null`
  (desde `V25` el poste es opcional: hay seccionadores que no están en uno). Un borrado no cuenta.

Cada hijo que devuelves con su `id` lleva también su `versionNumber`, y se comprueba como el del
padre (§9): si otro ha guardado esa ménsula, ese brazo o esa aguja desde tu lectura, la petición
entera responde 409 y no se escribe nada. Es otra razón para devolver lo leído tal cual.

---

## 4 bis. Campos técnicos del perfil

Además de `profileId`, `kp` y sus listas de valores, un perfil admite cuatro medidas, **todas
opcionales**:

| Campo | Unidad | Columna | Nota |
|---|---|---|---|
| `span` | metros | `NUMERIC(6,3)`, ≥ 0 | Vano **hasta el perfil siguiente**, no del perfil en sí |
| `heightCantileverSupport` | milímetros | `NUMERIC(6,0)`, ≥ 0 | Altura del soporte de la ménsula sobre su base: unos 6.000 en un mástil, unos 200 en un soporte de túnel |
| `poleGaugeLocation` | milímetros | `NUMERIC(6,0)`, ≥ 0 | Distancia horizontal del eje de la vía a la cara del poste (de 2.300 a 2.600 en plena vía) |
| `railPoleDistance` | milímetros | `NUMERIC(6,0)` | **Con signo**: desnivel de la cabeza del carril a la base del soporte. Positivo, la base queda por debajo del carril (un mástil, de 450 a 970); negativo, por encima (un soporte de túnel o de muro, en torno a -5.000) |

⚠️ `railPoleDistance` **no dice a qué lado de la vía está el poste**, y el maestro no trae ese dato
en ninguna columna. La línea RUBI lo rellena con su «Implantação», que es otra medida (una distancia
horizontal, de 1.500 a 6.730): sus valores no se comparan con los del resto.

Las medidas de una **ménsula** (`cantilevers`), también opcionales:

| Campo | Unidad | Columna | Nota |
|---|---|---|---|
| `cwHeight` | metros | `NUMERIC(4,3)`, ≥ 0 | Altura del hilo de contacto sobre el carril |
| `catenaryHeight` | metros | `NUMERIC(4,3)` | Altura del sistema: del hilo de contacto al sustentador |
| `cwElevation` | metros | `NUMERIC(4,3)` | Elevación del hilo de contacto |
| `windDeflection` | metros | `NUMERIC(4,3)` | Desplazamiento del hilo por el viento |
| `stagger` | **centímetros** | `NUMERIC(3,0)` | **Con signo**: descentramiento del hilo respecto al eje de la vía. Negativo hacia el poste (una ménsula atirantada, EMT-1), positivo al otro lado (una empujada, EMT-2); en el origen, ±35 lo habitual |
| `armAngle` | grados | `NUMERIC(5,3)`, de -90 a 90 | Ángulo del brazo de atirantado, con el signo del descentramiento |
| `steadyArm.length` | milímetros | entero, de 1 a 2.000 | Longitud del brazo de atirantado |

```jsonc
{
  "profileId": "P-001",
  "kp": "10.500",
  "trackId": 3,
  "span": "47.970",
  "heightCantileverSupport": "200",
  "poleGaugeLocation": "1475",
  "railPoleDistance": "-4960",
  "sectioningFeeding": { "code": "Disc/IO" }
}
```

Los cinco llegan también por la importación masiva del maestro
(`POST /profiles/jobs/import`, ver `README_ASYNC_JOBS.md`), que es como se cargan los 11.715
perfiles de los workbooks de ingeniería.

`span` es el único con una sutileza de modelado: en los workbooks de origen el vano no está en la
fila del perfil sino en la intermedia, entre ese perfil y el siguiente, así que pertenece al tramo
que arranca en el perfil. Si necesitas el vano *anterior* a un perfil, es el `span` del perfil que
lo precede por `kp`.

---

## 4 ter. `sectionings`, `anchorages` y `sectioningFeedings`: el perfil lleva VARIOS

Un perfil puede tener más de un seccionamiento a la vez —es corriente en estaciones: un
perfil puede ser `A/S` y `P50(CS)`—, así que desde `V14` la relación es N:M. Lo mismo pasa con los **anclajes** (`V15`): un perfil puede llevar uno de catenaria **con**
regulación de tensión y otro **sin** ella (`FP+AnMC CP+AnMC`), o uno de catenaria más uno de
retorno (`CP+AnMC AnRW`). Que el origen escriba el mismo par en los dos órdenes confirma que
el orden no significa nada.

Y con los **aparatos de seccionamiento y alimentación** (`V16`): `Disc SECT-I` es un
disconnector **más** un aislador de sección. Ese campo usa el catálogo
`DisconnectorFunction`, y su nombre viene del papel que juega, no del catálogo.

Son las **tres únicas** relaciones N:M del perfil: las demás listas de valores llevan una
sola, y ahí una celda con dos códigos sigue siendo una anomalía que se reporta.

**La clave natural del perfil incluye el `kp`** desde `V18`. El identificador solo dejó de bastar
al dejar de partir las vías con dos tramos: cada tramo se numeró por su cuenta, así que `5-1.01`
existe **dos veces** en `EP9A / TRACK 1` — uno en el KP 5421 y otro en el 5017, dos mástiles
distintos. Un `PUT` que quiera modificar un perfil concreto tiene que mandar su `kp`; mandarlo
cambiado crea uno nuevo en vez de modificar el que había.

**El `kp` admite signo.** Viaja como texto, en metros y con punto decimal (`"10.500"`), y un poste
de antes del origen de la kilometración va en negativo (`"-77.960"`, la cabecera de `EP11A`). El
patrón es `-?\d+(\.\d+)?`, con la precisión de la columna (9 enteros y 3 decimales): `+5`, `12,5`
o `1e5` son un 400 sobre `kp`. Lo mismo vale para el `kp` propio de un seccionador sin poste; el de
un aislador, el de sus agujas y el de un punto de acceso a la vía siguen sin signo.

**La vía tiene la suya propia** (`V17`): `stationId` pasa a `stationIds`, porque una vía larga
atraviesa varias estaciones sin dejar de ser una vía —`TRACK 1` de EP4 pasa por ZIC, por BIN y
por HAD— mientras que `TRACK 5 BIN` solo está en BIN. La lista vacía es una respuesta válida y
frecuente: un tramo entre estaciones cuelga directamente del paquete de ejecución.

```jsonc
// antes
"stationId": 12
// ahora
"stationIds": [12, 13, 14]
```

Lo que este modelo **no** dice es dónde empieza cada estación dentro de la vía: dice que pasa por
las tres, no por qué mástil entra en cada una. El origen no marca ese límite de forma fiable —de
las 176 vías medidas, 31 traen el punto kilométrico no monótono y una llega a un KP de 1.110.546
por un dedazo—, así que declararlo sería inventarse una precisión que el dato no tiene.

```jsonc
// antes
"sectioning":  { "code": "A/S" }
"anchorage":   { "code": "CP+AnMC" }
// ahora
"sectionings": [ { "code": "A/S" }, { "code": "P50(CS)" } ]
"anchorages":  [ { "code": "CP+AnMC" }, { "code": "FP+AnMC" } ]
"sectioningFeedings": [ { "code": "Disc" }, { "code": "SECT-I" } ]
```

Como el resto de colecciones de esta API (§4), **mandar la lista reemplaza el conjunto
entero**: el seccionamiento que no mandas se quita. Mandar `[]` los deja todos fuera; omitir
el campo no toca nada.

Un código que el catálogo no tenga **rechaza la petición**: 400, con el error en la posición del
elemento (`sectionings[1]`, `BUS-001`), como cualquier otra referencia a catálogo (§3) y como la
importación, que rechaza la fila y nombra el código. Antes se ignoraba y el resto se guardaba, de
modo que una errata quitaba el seccionamiento sin avisar. Un elemento vacío (`{}`) no cuenta.

Dos efectos secundarios que conviene tener presentes:

- `GET /profiles?sectioningCode=X` y `?anchorageCode=X` pasan de significar «el suyo es X»
  a **«tiene X entre los suyos»**.
- En la exportación CSV la columna se llama `sectionings` y trae los códigos separados por
  espacio. Una columna por seccionamiento haría que el ancho del fichero dependiera del
  perfil con más, y dejaría de ser fijo.

---

## 4 quater. El aislador de sección y sus agujas

Un aislador de sección separa eléctricamente dos secciones de alimentación de la catenaria.
**Normalmente se coloca donde conectan dos vías**, es decir sobre una aguja; a veces se coloca en
medio de una sola vía. Eso es lo que declara `installationType`:

| Valor | Qué significa |
|---|---|
| `TRACK_CONNECTION` | Separa las catenarias de **dos** vías que conectan por una aguja. Lleva `trackId` y `connectedTrackId`, y son obligatorias y distintas |
| `IN_TRACK` | Está en medio de **una** vía. `connectedTrackId` tiene que venir vacío |

**El `name` es único dentro de su estación**, sin distinguir mayúsculas (`V31`): es la clave con la
que el importador del maestro reconoce el aislador. Un repetido es 409 `BUS-002`, por su alta, su
modificación, un lote o el `PUT` de su estación; uno borrado no cuenta. Como en cualquier colección
de hijos (§4), un aislador que sigue en su estación se devuelve con su `id`: sin él sería otro nuevo
con el mismo nombre, y no entra.

`installationType` es **opcional**: los aisladores que ya estaban en base no lo traen, así que
exigirlo habría convertido el despliegue en una migración de datos. Las dos reglas de arriba solo
se aplican cuando el campo viene.

Por lo mismo, **la vía (`trackId`) solo es obligatoria en `TRACK_CONNECTION`**. El aislador que no
la tiene sale en las listas como los demás: lo encuentra `searchText` por su nombre, su estación o
sus agujas, y en la lista ordenada por vía (`track.name`) va, en orden ascendente, después de los que
la tienen.

Cada conexión con la vía se identifica por una **aguja**, que en el plano se rotula `W` y un
número, en un punto kilométrico, con la tangente de su desvío al lado: `W31 1:9`, `W35 1:12`,
`W57 1:8`. Van en la colección `switches`:

```jsonc
{
  "name": "B7",
  "enabled": true,
  "stationId": 12,
  "kp": 110176.000,                       // en METROS: el plano escribe 110+176
  "installationType": "TRACK_CONNECTION",
  "trackId": 3,
  "connectedTrackId": 4,
  "switches": [
    { "code": "W31", "kp": 110176.000, "turnoutDenominator": 9,  "trackId": 3, "enabled": true },
    { "code": "W41", "kp": 110249.000, "turnoutDenominator": 12, "trackId": 4, "enabled": true }
  ]
}
```

**La tangente viaja como denominador, no como texto.** `turnoutDenominator: 9` es el `1:9` del
plano: el numerador siempre es 1, así que no se escribe, y guardando el número se puede ordenar y
comparar —un `1:12` es más tendido que un `1:9`, cosa que con el texto no se ve—. La respuesta
añade `turnoutRate` (`"1:9"`), que es de **solo lectura** y no hace falta mandar.

Reglas propias de la colección:

- `code` tiene que ser `W` seguido de hasta cuatro cifras, y **no puede repetirse** dentro del
  mismo aislador: es por donde se reconoce la aguja al reimportar el maestro, y hay un índice
  único parcial detrás.
- `kp` y `turnoutDenominator` son **opcionales**. El plano rotula el KP una vez para un grupo de
  agujas y no lo repite en cada una.
- `trackId` de una aguja es opcional y **no** se comprueba contra las dos vías del aislador: el
  plano trae puntos donde coinciden agujas de más de dos vías (`W47,W61` en el mismo KP).
- Se leen en orden de `kp`, que es el orden físico a lo largo de la vía; el `id` desempata y las
  que no traen KP salen al final.

Por lo demás `switches` se comporta como el resto de colecciones de hijos (§4): **la aguja que no
mandas se borra**, y `[]` las deja al aislador sin ninguna.

## 4 sexies. Las coordenadas de un perfil

Un perfil admite desde `V36` dónde está su poste, para situarlo en un mapa (`GET /tracks/map`, §6):

```jsonc
{
  "profileId": "3503CCA35",
  "kp": "197.860",
  "trackId": 7,
  "profileStatus": { "code": "DEFINITIVE" },
  "latitude": 41.158144,               // grados decimales WGS 84; opcionales, las dos o ninguna
  "longitude": -8.629245               // el oeste de Greenwich, en negativo
}
```

| Campo | Obligatorio | Reglas |
|---|---|---|
| `latitude` | no | `numeric(9,6)`, de -90 a 90, con 6 decimales como mucho |
| `longitude` | no | `numeric(9,6)`, de -180 a 180, con 6 decimales como mucho. Con la latitud: si llega una sin la otra, 400 `VAL-001` sobre la que falta |

Son las reglas y los errores de las coordenadas del punto de acceso a la vía (§4 quinquies), y por
debajo tres `CHECK` de la tabla dicen lo mismo. Viajan **como número JSON**, no como texto como el
`kp`: seis decimales de grado son unos once centímetros. Un valor fuera de rango o con más decimales
de los de su columna es un 400 `VAL-003` sobre su campo; no se redondea.

Salen en el detalle (`GET /profiles/{id}`), en cada fila de las listas (`POST /profiles/filter`,
`/search`, `/paged`, las ventanas por vía y los perfiles anidados en `GET /tracks/{id}`) y en la ficha
(`GET /profiles/{id}/sheet`, dentro de `profile`). Un perfil sin coordenadas no lleva las dos claves, o
las lleva a `null`.

Como el resto de la fila, **un `PUT` que no las lleva las vacía** (§3): quien edita un perfil situado
las devuelve como las leyó. Para quitarlas, las dos a `null` o sin las claves. El historial
(`/revisions`) las guarda como cualquier otro campo.

Solo las trae cargadas la Linha Rubi: su cuaderno de montaje tiene las coordenadas del plano
(`Coord. X` / `Coord. Y`, ETRS89 / PT-TM06), que el generador del maestro convierte a WGS 84
(`data/README.md`). Los libros de los EP no las tienen: esos postes nacen sin coordenadas y se sitúan
por la API. El importador del maestro **no vacía** las de un perfil cuya fila no las trae.

**El evento `profile` de datos maestros no las lleva**: ningún consumidor las lee, y su contrato
(`README_MESSAGING.md` §2.4) no cambia.

## 4 quinquies. El punto de acceso a la vía

Un punto de acceso a la vía (`V28`) es por donde un vehículo bivial sale de la carretera y se
encarrila. Es un maestro suelto, con las rutas de todos (`$BASE/track-access-points`: §1, más
`POST /filter`, `POST /search` y `GET /paged`) y además los de una vía,
`GET $BASE/track-access-points/track/{trackId}`, por KP. Ni la vía ni la estación lo llevan en una
colección, así que no viaja anidado en ningún otro recurso. Cada escritura publica su evento
`track-access-point`, que materializa `mto-resources` (`README_MESSAGING.md` §2.4). Como el evento
copia el nombre de su vía, su paquete y el nombre de su estación, modificar la vía o la estación lo
vuelve a publicar.

```jsonc
{
  "name": "Acceso km 110+176",
  "trackId": 3,                        // obligatoria
  "stationId": 12,                     // opcional: muchos están en plena vía
  "kp": 110176.000,                    // en METROS, como el del aislador; opcional
  "kind": "PREPARED_ACCESS",           // PREPARED_ACCESS | LEVEL_CROSSING | DEPOT
  "side": "LEFT",                      // LEFT | RIGHT | BOTH
  "roadRailAccess": true,              // si sirve para encarrilar biviales
  "maxAxleLoadT": 12.5,                // toneladas; opcional
  "maxGrossWeightT": 40,               // toneladas; opcional
  "latitude": 31.669342,               // grados decimales WGS 84; opcionales, las dos o ninguna
  "longitude": 34.574119,
  "enabled": true
}
```

| Campo | Obligatorio | Reglas |
|---|---|---|
| `name` | sí | Hasta 200 caracteres, **único dentro de su vía** sin distinguir mayúsculas (un repetido es 409 `BUS-002`; uno borrado no cuenta) |
| `trackId` | sí | La vía a la que da acceso. Una que no existe o está borrada es un 400 `BUS-001` sobre `trackId` |
| `stationId` | no | Una que no existe o está borrada, 400 `BUS-001` sobre `stationId` |
| `kp` | no | `numeric(12,3)`: hasta 9 enteros y 3 decimales, ≥ 0 |
| `kind` | sí | `PREPARED_ACCESS` (acceso preparado), `LEVEL_CROSSING` (paso a nivel) o `DEPOT` (base o cochera) |
| `side` | sí | `LEFT`, `RIGHT` o `BOTH`, en el sentido creciente del KP |
| `roadRailAccess` | sí | `true` si no viaja |
| `maxAxleLoadT`, `maxGrossWeightT` | no | `numeric(8,3)`: hasta 5 enteros y 3 decimales, ≥ 0 |
| `latitude` | no | `numeric(9,6)`, de -90 a 90, con 6 decimales como mucho |
| `longitude` | no | `numeric(9,6)`, de -180 a 180, con 6 decimales como mucho. Con la latitud: si llega una sin la otra, 400 sobre la que falta |
| `enabled` | sí | `true` si no viaja |

Los decimales viajan **como número**, como el KP del aislador, y no como texto como el del perfil o el
del seccionador: este recurso no pasa por la caché, que es lo único que obligaba al texto. Un valor
con más decimales de los de su columna es un 400 sobre su campo, no se redondea. Un `kind` o un `side`
que no existe es un 400.

Como el resto de la fila, un `PUT` que no lleva un campo opcional lo deja vacío (§3), y uno sin
`roadRailAccess` o sin `enabled` los deja a `true`. El borrado es lógico, y desactivar sin borrar es
un `PUT` con `"enabled": false`.

El filtro (`POST /filter`) admite `name`, `trackId`, `trackName`, `stationName`, `kind`, `side`,
`roadRailAccess`, `enabled` y `searchText` (el nombre, la vía o la estación). La lista blanca de
`sortBy` en `/search` es `name`, `enabled`, `kp`, `kind`, `side`, `roadRailAccess`, `createDate`,
`versionDate`, `track.name` y `station.name`.

## 5. Listas de valores

Las LOV van por código, no por id. Al referenciarlas desde otra entidad basta el `code`:

```jsonc
{ "profileId": "P-001", "poleType": { "code": "PT1" } }
```

El servidor resuelve el código contra el catálogo. Lo que mandes en `description` u otros campos de
la LOV **se ignora**: manda el catálogo, no la petición.

Un caso a tener presente: **`profile.sectioningFeeding` usa el catálogo `DisconnectorFunction`**, el
mismo que `disconnector.disconnectorFunction`. No es un catálogo propio, y no lo necesita: el bloque
`FEEDING` de la leyenda de los workbooks define 22 códigos (`Disc`, `Disc/NS`, `Disc/IO`, `Disc/SI`,
`Disc/t`, `LoadB` y sus variantes, `ED`, `ED/T`, `SurgeA`, `VoltageD`, `SECT-I`, `CurrentT`, `FS-1`,
`FS-1D`, `FS/PP-2`, `FS/PP-3`, `PP-2`, `PP-3`, `PP-4`) y los 22 ya están ahí. El campo se llama por
su papel; el catálogo no se duplica.

```jsonc
{ "profileId": "P-001", "sectioningFeeding": { "code": "Disc/IO" } }
```

**`profile.supportType`** (desde `V20`) es la pieza que sujeta la catenaria en el poste —la columna
`Supports` de los workbooks: `S1`, `S2`, `S1/B7`, `OCR SUPPORT`—. Opcional, y **uno solo**, no una
lista: en las 2.038 celdas medidas no hay ninguna con dos códigos, al revés que `sectionings`,
`anchorages` y `sectioningFeedings`.

```jsonc
{ "profileId": "P-001", "supportType": { "code": "S1" } }
```

**`profile.assemblyConfiguration`** (desde `V21`) es la configuración de montaje de la catenaria en
el apoyo: `C.F.21` (catenaria flexible), `C.C.2` (catenaria de ménsula). Catálogo propio,
`AssemblyConfiguration` (`/assembly-configurations`), que hoy solo rellena el sinóptico de la
Linha Rubi; los perfiles de los EPs ferroviarios la llevan a `null`. Opcional y **una sola**.

```jsonc
{ "profileId": "3703CCA13", "assemblyConfiguration": { "code": "C.F.7.B" } }
```

Endpoints propios de cada LOV (`anchorages`, `pole-types`, `profile-statuses`, `sectionings`,
`portals`, `foundations`, `cantilever-types`, `steady-arm-types`, `assembly-configurations`, …):

```bash
GET    $BASE/pole-types            # 200, catálogo completo
GET    $BASE/pole-types/{id}       # 200
GET    $BASE/pole-types/code/PT1   # 200, por código
POST   $BASE/pole-types            # 201
POST   $BASE/pole-types/bulk       # 201
PUT    $BASE/pole-types/{id}       # 200
PUT    $BASE/pole-types/bulk       # 200
DELETE $BASE/pole-types/{id}       # 204
```

Un id o código inexistente responde **404**.

Un `code` repetido dentro del mismo catálogo responde **409** `BUS-002` (`DUPLICATED_RESOURCE`): hay un
índice único por `code` en cada tabla LOV desde `V9`. Un cuerpo sin `code` responde **400** `VAL-000`.

### Una entrada de catálogo

```jsonc
// GET $BASE/foundations/12
{
  "id": 12,
  "code": "ZAP-1",
  "description": "Zapata aislada",
  "type": null,
  "enabled": true,
  "versionNumber": 3,                       // el bloqueo optimista (§9)
  "versionDate": "2026-09-30T08:15:00",     // la última modificación…
  "versionUser": "ana",                     // …y quién la hizo
  "drawingNumber": 1234,                    // solo en nueve catálogos
  "foundationType": { "id": 4, "code": "FT1", "description": "Superficial", … }  // otra entrada, entera
}
```

- **`versionNumber`, `versionDate` y `versionUser` salen en todos los catálogos**, también en los
  que viajan dentro de un maestro. Hasta este cambio no salían, así que ningún cliente podía devolver
  la versión y no se comprobaba. La fecha y el usuario de creación no salen.
- **`drawingNumber`** (número de plano) lo tienen `anchorages`, `anchorage-foundations`,
  `assembly-configurations`, `cantilever-types`, `foundations`, `pole-types`, `portals`,
  `return-supports` y `support-types`.
- **Tres catálogos dependen de otro, y el tipo es obligatorio**, en el alta y en la modificación:
  `foundations` → `foundationType` (`foundation-types`), `portals` → `portalType` (`portal-types`) y
  `anchorage-foundations` → `anchorageFoundationType` (`anchorage-foundation-types`). Se manda como
  referencia, `{ "id": 4 }` o `{ "code": "FT1" }`. Sin él la respuesta es **400** `VAL-000`, y con
  uno que no existe, **404** `NOT-001`.
- **El alta** no lleva `id` ni versión: si llegan, se ignoran. Nace con `versionNumber: 1`.
- **Una modificación (`PUT /{id}` y `PUT /bulk`) sustituye la entrada entera**: lo que no viaja se
  queda vacío, también `drawingNumber`. Se manda la entrada leída con lo cambiado encima, con su
  `versionNumber` (§9). El id de la ruta manda sobre el del cuerpo; en `/bulk`, cada elemento lleva el
  suyo.
- **`DELETE` borra la fila**, no es un borrado lógico. Si otro registro la usa (un perfil, una
  ménsula, una cimentación de ese tipo…), no se borra: **409** `BUS-002`. Para retirar una entrada en
  uso se modifica con `"enabled": false`.

Escribir en una LOV exige el rol **`LOV_MANAGE`** además del permiso de escritura habitual. Es
deliberado: un perfil de edición diaria (`mto-editor`) mantiene infraestructura sin poder tocar el
catálogo del que depende todo lo demás.

---

## 6. Consultas

### Paginada

```bash
GET "$BASE/profiles/paged?page=0&size=20&sort=kp,desc"
```

Sin parámetros: página 0 de **20 elementos**.

La respuesta paginada tiene siempre esta forma, la de `PagedModel` de Spring Data: la fija
`spring.data.web.pageable.serialization-mode: via_dto` en `application.yaml` y la pina
`ProfileControllerTest`. `/paged`, `/search` y `/filter` la comparten.

```json
{
  "content": [ { "id": 1, "profileId": "P-1", "kp": "12.345", "...": "..." } ],
  "page": { "size": 20, "number": 0, "totalElements": 11715, "totalPages": 586 }
}
```

En `execution-packages`, `stations` y `tracks` cada elemento de `content` va **sin sus colecciones
de hijos** (`null`, ver §1); el resto de recursos devuelve la fila completa.

### Filtro funcional

Campos concretos, combinados con AND. Los vacíos no filtran.

```bash
curl -X POST "$BASE/profiles/filter?page=0&size=20" \
  -H "Content-Type: application/json" \
  -d '{ "trackId": 3, "profileStatusCode": "OK", "searchText": "torre" }'
```

`searchText` busca a la vez en varias columnas, incluidas las de tablas asociadas (en perfiles:
identificador, nombre de vía y nombre de estación).

En `profiles`, `executionPackageId` y `trackId` eligen por id: los perfiles de las vías de ese
paquete y los de esa vía, ninguno más. **Sin `sort`, la lista sale en el orden físico de cada vía**
(la vía por su id y, dentro de ella, `orderInTrack`, `kp` e `id`, como en el esquema; los perfiles
sin `orderInTrack` al final), y con un `sort` pedido ese mismo orden desempata detrás, así que una
página nunca repite ni pierde perfiles iguales en la columna. Hasta ahora, sin `sort` salían en el
que diera la base.

```bash
curl -X POST "$BASE/profiles/filter?page=0&size=50" \
  -H "Content-Type: application/json" \
  -d '{ "executionPackageId": 6, "trackId": 3 }'
```

La **ficha** de un perfil es su detalle, su puesto en el orden físico de su vía y el perfil anterior
y el siguiente, para recorrer la vía de uno en uno:

```bash
GET "$BASE/profiles/7/sheet"
```

```jsonc
{
  "profile": { "id": 7, "profileId": "17-1.20", "kp": "17525.000", "trackId": 3, /* … el detalle */ },
  "position": 42,          // de 1 a count, en el orden físico de la vía
  "count": 312,
  "previous": { "id": 6, "profileId": "17-1.19", "kp": "17473.500" },
  "next": null             // el último de la vía
}
```

Pide `config-read`, como cualquier lectura. Un perfil que no existe o está borrado es 404 `NOT-001`,
y uno sin vía es el único de su lista (1 de 1, sin vecinos). No se cachea.

En `stations`, el paquete se elige por su id (`executionPackageId`, solo si viene): las del EP6 y
ninguna más. `executionPackageName` sigue comparando con «contiene», así que `EP1` trae también las
del EP11, el EP14 y el EP15. `searchText` mira el código (`name`), el nombre completo (`fullName`,
`V34`), el paquete y las vías de la estación.

```bash
curl -X POST "$BASE/stations/filter?page=0&size=50&sort=fullName,asc" \
  -H "Content-Type: application/json" \
  -d '{ "executionPackageId": 6, "searchText": "tel aviv" }'
```

En `tracks`, lo mismo por id: `executionPackageId` (las vías de ese paquete) y `stationId` (las que
pasan por esa estación, una vez cada una). `hasProfiles` separa las que tienen algún perfil sin
borrar (`true`) de las que no tienen ninguno (`false`): un perfil borrado no cuenta. Los tres, solo
si vienen.

```bash
curl -X POST "$BASE/tracks/filter?page=0&size=50&sort=name,asc" \
  -H "Content-Type: application/json" \
  -d '{ "executionPackageId": 6, "stationId": 12, "enabled": true, "hasProfiles": true }'
```

En `track-access-points`, también por id: `executionPackageId` (los accesos de las vías de ese
paquete) y `trackId` (los de esa vía), solo si vienen. **Sin `sort`, salen vía a vía y por KP** (la
vía por su nombre, y por su id si dos se llaman igual; dentro de ella, `kp` e `id`), y con un `sort`
pedido ese mismo orden desempata detrás. Hasta ahora, sin `sort` salían en el que diera la base.

```bash
curl -X POST "$BASE/track-access-points/filter?page=0&size=50" \
  -H "Content-Type: application/json" \
  -d '{ "executionPackageId": 6, "trackId": 3 }'
```

En `disconnectors` y `section-insulators`, `executionPackageId` también elige por id, solo si viene.
Un seccionador es de un paquete por su estación, por la vía de su poste o por su vía propia (cualquiera
de las tres, que son opcionales); uno sin ninguna no es de ninguno. Un aislador, por su estación o por
su vía, no por la conectada: el que une una vía del EP11 con una del EP11A es del paquete de su vía.

```bash
curl -X POST "$BASE/disconnectors/filter?page=0&size=50&sort=name,asc" \
  -H "Content-Type: application/json" \
  -d '{ "executionPackageId": 6 }'
```

Una referencia opcional vacía **no saca la fila de la lista**: `searchText` encuentra el aislador
sin vía, el seccionador sin estación o el punto de acceso sin estación si casa por otra columna, y ordenar por una columna de la
tabla asociada (`track.name`, `station.name`, `poleType.code`) deja esas filas al final en orden
ascendente y al principio en descendente. Filtrar por un campo de esa referencia (`trackName`,
`stationName`, `poleTypeCode`) sí las deja fuera, porque no tienen con qué casar.

### Búsqueda por criteria

Más genérica: mapa de filtros libre más paginación y orden.

```bash
curl -X POST "$BASE/profiles/search" \
  -H "Content-Type: application/json" \
  -d '{
        "filters": { "name": "via", "enabled": true },
        "pageable": { "page": 0, "size": 50,
                      "sortBy": ["name"], "sortDirection": ["asc"] }
      }'
```

`sortBy` va contra una **lista blanca** por recurso. Una columna no permitida no da error: se
ignora y se aplica el orden por defecto.

En `tracks`, `station.name` **sale de esa lista** con `V17`: una vía puede estar en varias
estaciones, y no hay forma de ordenar una fila por un valor del que tiene tres. Filtrar por
`stationName` sí sigue funcionando —devuelve las vías que pasan por esa estación—, y como el
filtro salta a una colección, ahí una vía puede aparecer una vez por estación suya.

Los filtros booleanos de `/filter` (`enabled` en `execution-packages`, `tracks`,
`section-insulators` y `track-access-points`; `onLoad` en `disconnectors`; `roadRailAccess` en
`track-access-points`) filtran **solo si vienen**: `true` o `false`
devuelven ese estado y ausente no filtra (activos e inactivos a la vez). Antes eran primitivos, así
que un cuerpo sin el campo valía `false` y `POST /tracks/filter` con `{}` devolvía solo las vías
desactivadas.

### Ventanas de perfiles por vía

Para recorrer una vía entera sin paginar por offset:

```bash
GET "$BASE/profiles/track/3/keyset?pageSize=50"                    # primera ventana
GET "$BASE/profiles/track/3/keyset?lastKp=12.5&lastId=99&pageSize=50"  # siguiente
GET "$BASE/profiles/track/3/range?startKp=1.5&endKp=9.75"          # tramo por KP
```

El cursor son **los dos valores juntos** (`lastKp` y `lastId`). Mandar sólo uno se trata como
primera ventana; hacen falta los dos porque dos perfiles pueden compartir KP.

### El esquema de una vía

Para dibujar una vía entera como una línea, en **una llamada** y sin paginar:

```bash
GET "$BASE/tracks/3/schematic"
```

Devuelve los perfiles de la vía en su **orden físico** (`orderInTrack`, `kp`, `id`, el mismo que
`GET /tracks/{id}`; no el de `keyset`/`range`), cada uno con sus ménsulas y con sus seccionadores, y
los aisladores de sección que cuelgan de la vía **o que conectan con ella** desde otra
(`track` y `connectedTrack` dicen cuál es cuál). Solo lo que un esquema pinta: códigos de catálogo
en vez de listas de valores, nada de auditoría ni de medidas que no se dibujen. Los KP y las
medidas viajan como texto plano (`"12.345"`), igual que `kp` en el perfil, y en las unidades de
cada campo (§4 bis: alturas en metros, `stagger` en centímetros y `railPoleDistance` en milímetros,
los dos con signo).

```json
{
  "trackId": 3, "trackName": "VIA 1", "enabled": true, "executionPackageName": "EP4",
  "stations": ["ATOCHA", "CHAMARTIN"],
  "profiles": [
    { "id": 7, "code": "P-007", "kp": "12.345", "orderInTrack": 1, "span": "55.000",
      "poleType": "HEB", "supportType": "STD", "profileStatus": "OK", "railPoleDistance": "550",
      "sectionings": ["S1"],
      "cantilevers": [ { "id": 21, "type": "PT1", "stagger": "-30", "cwHeight": "5.300",
                         "catenaryHeight": "1.400", "steadyArmType": "SA1", "steadyArmLength": 1200 } ],
      "disconnector": { "id": 40, "name": "SEC-40", "onLoad": true, "function": "Disc/PP", "station": "ATOCHA",
                        "track": "VIA 3", "connectedTrack": "VIA 2" },
      "disconnectors": [
        { "id": 40, "name": "SEC-40", "onLoad": true, "function": "Disc/PP", "station": "ATOCHA",
          "track": "VIA 3", "connectedTrack": "VIA 2" },
        { "id": 41, "name": "SEC-41", "onLoad": false, "function": "Disc/IO", "station": "ATOCHA" } ] }
  ],
  "sectionInsulators": [
    { "id": 50, "name": "AIS-50", "kp": "15.000", "installationType": "TRACK_CONNECTION", "enabled": true,
      "station": "ATOCHA", "track": "VIA 1", "connectedTrack": "VIA 2",
      "switches": [ { "id": 60, "code": "W31", "kp": "15.500", "turnoutDenominator": 9, "track": "VIA 1" } ] }
  ],
  "stationZones": [
    { "name": "ATOCHA", "fullName": "Madrid Puerta de Atocha", "fromKp": "12.345", "toKp": "15.000" },
    { "name": "CHAMARTIN" }
  ]
}
```

Lo que va a `null` no viaja. El perfil no tiene estación en el modelo: las de la vía van en
`stations` y la del seccionador o del aislador, en su marca. Un seccionador que no está en un poste
no sale: el esquema dibuja cada seccionador en su perfil. Un poste puede llevar varios (`V29`):
`disconnectors` los trae todos, por nombre, y `disconnector` es el primero, para quien lo leía antes.
El que maniobra otra vía que la de su poste
la lleva en `track`; sin ella, la suya es la del esquema. El que pone dos vías en paralelo lleva en
`connectedTrack` la otra (`V27`). Los dos salen en el esquema de la vía de su poste, no en el de esas
otras.
Una vía sin perfiles devuelve las listas vacías; una vía inexistente, `404 NOT-001`.

`stationZones` dice **dónde está cada estación en esta vía**, para pintarla sobre el esquema. Una
estación no tiene KP en el modelo, así que el tramo sale de lo que se sabe suyo en la vía: el KP del
poste de cada uno de sus seccionadores (o el suyo, si no está en un poste), el de cada uno de sus
aisladores y de sus agujas en esta vía, y el de cada uno de sus puntos de acceso a la vía. Todo se
pone **a lo largo de la vía**, en el orden de sus perfiles, y solo cuenta lo que cae en su
kilometración:

- un KP cae en el vano más corto que lo contiene, o a 500 m como mucho antes del primer perfil o
  después del último; un tramo de más de 1.000 m entre dos perfiles seguidos no es un vano sino un
  cambio de kilometración (la TRACK 1 del EP11A salta del 17+967 al -0+077.96), no contiene nada y no
  suma a lo largo de la vía;
- en la vía conectada, un aislador cuenta por sus agujas en ella, y por su KP solo si está a 300 m
  como mucho de una: en una vía de estación con su kilometración propia, su KP es el de la vía
  principal y la estiraba kilómetros.

`fromKp` es el KP de lo primero en el orden de la vía y `toKp` el de lo último (los dos iguales si solo
hay uno): en una vía que decrece `toKp` es menor, y en una con dos kilometraciones, uno puede ser de
cada una. Entran las estaciones de la vía (`stations`) y las de cualquier cosa que esté en ella. Las
que se pueden situar van primero, por dónde empiezan a lo largo de la vía; detrás, por su nombre, las
que no, sin `fromKp` ni `toKp`. `fullName` (`V34`) solo viaja si la estación lo tiene. Una vía sin
estaciones devuelve la lista vacía. Una entrada cacheada antes de esta clave no la trae: el cliente
la lee como vacía hasta que se vacíe la caché, con la siguiente escritura o a las 6 h.

Está **cacheado** en Redis (`normal:item`, clave `TrackSchematicService:getSchematic:{id}`, 6 h):
la segunda petición de la misma vía no toca la base de datos. Cualquier escritura de
infraestructura (paquete, estación, vía, perfil, ménsula, brazo, seccionador, aislador o punto de
acceso, también por los importadores) y cualquier cambio de catálogo vacían el esquema de **todas** las vías al
confirmar la transacción, porque el evento de invalidación solo dice qué servicio escribió, no
qué vía. Con el mapa de la catenaria, justo debajo, son las dos lecturas de infraestructura que se
cachean con sus hijos (`README.md`, Redis).

### El mapa de la catenaria

Para situar los postes en un mapa cartográfico, de un paquete entero o de unas vías, en **una
llamada** y sin paginar:

```bash
GET "$BASE/tracks/map"                                  # todo
GET "$BASE/tracks/map?executionPackageId=4"             # las vías de un paquete
GET "$BASE/tracks/map?trackId=7&trackId=8"              # unas vías; el parámetro se repite
GET "$BASE/tracks/map?executionPackageId=4&trackId=7"   # las pedidas que son de ese paquete
```

Con `config-read`, como cualquier lectura. Los dos parámetros son opcionales; uno que no es un número
es un 400. Un paquete o una vía que no existen (o borrados) no son un 404: el filtro es una selección,
y lo que no casa con nada devuelve el mapa vacío (`profiles` y `located` a 0 y las dos listas vacías).

```json
{
  "profiles": 960, "located": 884,
  "tracks": [
    { "id": 7, "name": "TRACK 1", "enabled": true,
      "executionPackageId": 4, "executionPackageName": "EP RUBI Casa da Musica - Santo Ovidio",
      "profiles": 476, "located": 441,
      "poles": [
        { "id": 9001, "code": "3503CCA35", "kp": "197.860", "latitude": 41.158144, "longitude": -8.629245,
          "poleType": "C860-A", "enabled": true, "index": 0, "joinsPrevious": false },
        { "id": 9002, "code": "3503CCA37", "kp": "206.560", "latitude": 41.158087, "longitude": -8.629178,
          "poleType": "C860-A", "enabled": true, "index": 1, "joinsPrevious": true }
      ] }
  ],
  "accessPoints": [
    { "id": 30, "name": "Acceso km 0+150", "kind": "PREPARED_ACCESS", "trackId": 7, "trackName": "TRACK 1",
      "kp": "150.000", "latitude": 41.158300, "longitude": -8.629400, "enabled": true }
  ]
}
```

- **`tracks`**: las vías del filtro que tienen **algún perfil vivo**, aunque ninguno esté situado
  (entonces `located` es 0 y `poles` va vacía: la pantalla dice cuántos faltan). Una vía sin perfiles
  no sale. Van por el nombre de su paquete y por el suyo, los dos en **orden natural** (la TRACK 2
  delante de la TRACK 10) y sin distinguir mayúsculas, con el id para desempatar; las que no tienen
  paquete, al final.
- **`profiles`** y **`located`**, en cada vía, son cuántos perfiles vivos tiene y cuántos de ellos
  tienen coordenadas; arriba, la suma de las vías de la respuesta.
- **`poles`**: solo los perfiles con coordenadas, en el **orden físico** de la vía (`orderInTrack`,
  `kp`, `id`: el del esquema). `code` es el `profileId`; `kp` viaja como texto plano, como en el perfil;
  `latitude` y `longitude`, como número; `poleType` es el código del catálogo. `enabled` es el de la
  **vía**: un perfil no tiene estado propio.
- **`index`** es el puesto del poste, desde 0, entre **todos** los perfiles vivos de su vía, estén
  situados o no: dos postes seguidos de `poles` con índices 3 y 9 tienen cinco sin situar en medio.
- **`joinsPrevious`** dice si la línea de la catenaria une este poste con el anterior de `poles`. Es
  `false` en el primero de cada vía y cuando los separan **más de 1.500 m** en línea recta (haversine):
  eso no es un vano sino un salto de kilometración o una tirada de postes sin situar, y ahí la línea se
  corta en vez de cruzar el mapa. Lo decide el servicio para que las dos aplicaciones dibujen lo mismo.
- **`accessPoints`**: los puntos de acceso a la vía (§4 quinquies) vivos, de las vías del mismo
  filtro, **que tienen coordenadas**, en el orden de las vías de la respuesta y, en cada una, por KP.
  También los de una vía sin perfiles, al final.

Lo que va a `null` no viaja (`poleType`, el paquete de una vía que no lo tiene, el `kp` de un acceso).

Está **cacheado** en Redis como el esquema (`normal:item`, clave
`TrackMapService:getMap:{paquete}:{vías}`, 6 h; las vías entran sin repetir y en orden, así que
`?trackId=8&trackId=7` es la misma entrada que `?trackId=7&trackId=8`), y lo vacían las mismas
escrituras: cualquiera de infraestructura (también los importadores y el borrado de una vía entera) y
cualquier cambio de catálogo vacían el mapa de **todos** los filtros al confirmar la transacción.
Montarlo cuesta tres sentencias, tenga las vías y los postes que tenga.

### El mapa como fichero KML

```bash
GET "$BASE/tracks/map/kml?executionPackageId=4"         # el mismo filtro que /tracks/map
```

El mismo mapa, de la misma selección (`executionPackageId`, `trackId` repetido, o nada), como un
documento **KML** para abrirlo en Google Earth o importarlo en Google My Maps. Con `config-read`.
Responde `200` con `Content-Type: application/vnd.google-earth.kml+xml` y
`Content-Disposition: attachment; filename="catenaria-<paquete>.kml"` (el nombre del paquete sin
tildes, espacios ni símbolos; sin paquete, `catenaria.kml`). No se cachea: es una descarga.

Dentro, lo que dibujan las pantallas y con sus mismos colores:

- una carpeta por **vía con algún poste situado**, con su línea (un tramo por cada tirada de postes
  que el mapa une, `joinsPrevious`) y, en «Postes», un punto por poste situado;
- la ficha de cada poste (`ExtendedData`): KP en km+m, vía, paquete, tipo de poste, tipo de soporte,
  cimentación, vano (m), seccionamientos, y de sus ménsulas, en su orden y separadas por ` / `, el
  tipo, la altura del hilo (m), la del sistema (m) y el descentramiento (cm); el estado de su vía y
  sus coordenadas. Lo que no tiene valor no se escribe;
- una carpeta «Accesos a via» con los puntos de acceso situados: tipo, vía, KP, estado y coordenadas.

Solo salen postes con coordenadas. Una selección sin ninguno es un `200` con un documento sin vías
(las pantallas no ofrecen la descarga entonces: lo saben por `located` de `/tracks/map`). Todo texto
va escapado. Cuesta las tres sentencias del mapa (o ninguna, si está en la caché) y tres más, de
escalares, para la ficha.

### El historial de una fila

`GET $BASE/{recurso}/{id}/revisions` devuelve quién cambió una fila, cuándo y cómo quedó: sus
revisiones de auditoría (Envers), **la más reciente primero**. Lo tienen los nueve recursos de
infraestructura (§1) y los diecisiete catálogos (§5), con la misma ruta y la misma respuesta.

```bash
curl -H "Authorization: Bearer $TOKEN" "$BASE/disconnectors/1533/revisions?page=0&size=20"
```

```jsonc
{
  "content": [
    {
      "revision": {
        "revision": 4217,                          // número de revisión: crece, y lo comparte todo lo escrito en la misma transacción
        "revisionAt": "2026-11-13T07:29:37.512Z",  // instante, en UTC
        "operation": "UPDATED",                    // CREATED, UPDATED o DELETED
        "author": "config.responsable",            // usuario del token; "system" si no había
        "source": "HTTP",                          // HTTP: una petición; SYSTEM: un trabajo en segundo plano o una importación
        "correlationId": "5f0c2c1e-…",             // el X-Correlation-Id de esa petición, si lo traía
        "userId": "0b9d6a51-…",                    // el sub del token
        "requestMethod": "PUT",
        "requestUri": "/api/v1/configuration/disconnectors/1533"
      },
      "entity": {                                  // la fila tal como quedó en esa revisión
        "id": 1533, "name": "S-12", "onLoad": false, "stationId": 12, "profileId": 8841,
        "profileCode": "110-1D.36", "profileKp": "110176.000",
        "disconnectorFunction": { "id": 3, "code": "Disc" },
        "createUser": "config.responsable", "createDate": "2026-11-02T08:01:11.2",
        "versionUser": "config.responsable", "versionDate": "2026-11-13T07:29:37.5",
        "versionNumber": null
      }
    }
  ],
  "page": { "size": 20, "number": 0, "totalElements": 2, "totalPages": 1 }
}
```

- **Permiso**: `config-audit` **y** `config-read`, los dos (los perfiles `mto-auditor` y
  `mto-admin`). Con `config-read` solo, 403: leer el dato no da derecho a ver quién lo cambió. Con
  `config-audit` solo, también: el historial enseña la fila, y eso es leer.
- **Paginación**: `page` y `size` (20 por defecto), con la forma de página de siempre. `sort` no se
  mira: el orden es el del historial. Una página más allá del final va vacía.
- **Una fila sin ninguna revisión es un `404 NOT-001`**, no una página vacía: el id no ha existido
  nunca, o la fila se sembró con SQL en una migración (las tres de `profile-statuses`), que la
  auditoría no ve. Toda fila escrita por la API, por un trabajo o por
  un importador tiene al menos la revisión de su alta.
- **`operation`**: el borrado de un maestro es lógico, así que su última revisión es `DELETED` con
  la fila entera, como estaba al borrarla. El de un catálogo es físico: su revisión `DELETED` solo
  guarda el `id`, y lo demás de `entity` va a `null` (está en la revisión anterior).
- **`entity` es la fila de una lista**, no el detalle: en `execution-packages`, `stations` y
  `tracks` va sin sus colecciones de hijos, como en `/paged` (§1). Cada hijo tiene su propio
  historial (`profiles`, `cantilevers`, `steady-arms`...). Un perfil sí lleva las ménsulas (con su
  brazo) y sus seccionadores, y un aislador las agujas, **que tenía en esa revisión**: lo que se le
  quitó o se borró deja de salir desde la revisión en que se quitó, y cada hijo sale con los datos
  que tenía entonces.
- **Cambiar solo un hijo no es una revisión del padre.** Quitar una ménsula sin tocar nada más del
  perfil no añade una revisión al historial del perfil: está en el de la ménsula. La siguiente
  revisión del perfil ya sale sin ella.
- **Lo que no es de entonces**: las referencias a otras filas (la estación, la vía, el poste de un
  seccionador, una entrada de catálogo) guardan en cada revisión **a cuál** apuntaba. Los datos de
  una entrada de catálogo (su `code`) se leen como están hoy; los de otro maestro (`profileCode`,
  `profileKp`) se leen de la auditoría de ese maestro, también si después se borró. En los tres
  conjuntos de catálogo de un perfil (`anchorages`, `sectionings`, `sectioningFeedings`) solo sale
  la entrada que tiene alguna revisión propia: todas las escritas por la API, por un importador o
  por la siembra del arranque la tienen; una insertada a mano con SQL, no. Y `versionNumber` va
  siempre a `null`: la auditoría no guarda el contador del bloqueo optimista. La `entity` de una
  revisión no es un cuerpo para un `PUT`.
- La IP y el agente de usuario de quien escribió se guardan, pero no salen por la API.

La forma `{revision: {…}, entity: {…}}` y las claves `revision`, `revisionAt`, `operation`, `author`,
`source` y `correlationId` son las de `GET /{recurso}/{id}/revisions` en `mto-stock` y
`mto-maintenance`; `userId`, `requestMethod` y `requestUri` son de este servicio.

---

## 7. Fachada asíncrona

Mismos recursos y mismos cuerpos bajo `/api/v1/configuration/async`:

```bash
POST "$BASE/async/profiles"        # 201
PUT  "$BASE/async/profiles/{id}"   # 200
GET  "$BASE/async/profiles/paged"
```

La petición se atiende en un hilo del pool, pero **se responde en la misma conexión**: el cliente
espera igual. Los errores salen con el mismo cuerpo que en la vía síncrona.

**No hay lista entera de los maestros grandes.** `GET $BASE/async/{recurso}` sin paginar devolvía la
tabla completa con el cuerpo del detalle, y ya no existe para `profiles`, `cantilevers`,
`steady-arms`, `tracks`, `execution-packages` y `stations`: responde **405**. Un perfil arrastra sus
ménsulas, sus brazos y sus catálogos; una vía, todos sus perfiles; un paquete y una estación, sus
vías. Con decenas de miles de perfiles eso era miles de consultas y decenas de MB en una sola
respuesta. Se lista paginado, aquí o en la vía síncrona: `GET …/paged`, `POST …/search` o
`POST …/filter` (§6). Seccionadores, aisladores y puntos de acceso, que son pocos y de fila plana,
conservan su `GET $BASE/async/{recurso}`; los catálogos tienen su lista entera en `GET $BASE/{catálogo}`.

Si lo que quieres es no esperar, lo que necesitas son los trabajos del apartado siguiente.

---

## 8. Trabajos en segundo plano

Para exportaciones y cargas masivas grandes. Devuelven **202** al instante con un `jobId`.

```bash
# lanzar
curl -X POST "$BASE/profiles/jobs/export?trackId=42&mapperType=basic"
# 202 + Location: $BASE/profiles/jobs/{jobId}

curl -X POST "$BASE/profiles/jobs/bulk-create" \
  -H "Content-Type: application/json" -d '[ ... ]'
# 202

# consultar estado
curl "$BASE/profiles/jobs/{jobId}"        # 200: PENDING | RUNNING | COMPLETED | FAILED

# descargar el resultado
curl "$BASE/profiles/jobs/{jobId}/file"   # 200 con el CSV adjunto
```

Y el republicado de datos maestros, que vuelve a emitir los eventos de lo que **ya existe** para un
consumidor que se conecta a un dominio poblado (ver `README_ASYNC_JOBS.md`):

```bash
curl -X POST "$BASE/master-data/republish?entity=profile&trackId=2"
# 202 + Location: $BASE/master-data/republish/{jobId}

curl "$BASE/master-data/republish/{jobId}"   # 200: estado y contadores
```

`entity` es `execution-package`, `station`, `track`, `profile`, `disconnector`, `section-insulator`,
`track-access-point` o `all`; los tres primeros van siempre enteros; `trackId` acota solo perfiles y puntos de acceso, `stationId` solo seccionadores y aisladores (un seccionador sin estación sale sin filtro, nunca con
uno), y `all` no admite filtros. No produce fichero, así que aquí no hay `/file`. Repetirlo es inocuo: el consumidor lo absorbe por su upsert idempotente.

Códigos de la descarga, que distinguen casos que un 404 mezclaría:

| Código | Significado |
|---|---|
| `409` | el trabajo existe pero aún no ha terminado: reintenta más tarde |
| `410` | terminó, pero el fichero ya se purgó, o lo sirve una réplica que no lo ve (ficheros sin almacenamiento compartido): hay que relanzar la exportación |
| `404` | no existe ese trabajo, o es de un tipo que no produce fichero |
| `429` | no hay hueco de concurrencia; incluye `Retry-After` |

`GET /profiles/track/{trackId}/export` ya no existe (404): escribía el CSV en un directorio fijo del
contenedor, contestaba con la ruta del fichero en el servidor y no había forma de descargarlo. Su
sustituto es `POST /profiles/jobs/export?trackId=…&mapperType=…`, con los mismos tres formatos
(`basic`, `default`, `technical`) más la cabecera, el estado y la descarga.

Detalle completo en [`README_ASYNC_JOBS.md`](README_ASYNC_JOBS.md).

---

## 9. Errores

Todos con el mismo formato (`application/problem+json`, RFC 9457):

```json
{
  "type": "https://api.mto-configuration/errors/val-000",
  "title": "Error de validación",
  "status": 400,
  "detail": "La petición tiene 2 errores de validación",
  "instance": "/api/v1/configuration/profiles",
  "code": "VAL-000",
  "timestamp": "2026-08-31T10:15:00Z",
  "traceId": "a4f7fe56a69a450a",
  "retryable": false,
  "errors": [
    { "field": "profileId",               "code": "VAL-001", "message": "El campo es obligatorio" },
    { "field": "cantilevers[1].cwHeight", "code": "VAL-004", "message": "Debe ser mayor que cero" }
  ]
}
```

Cada entrada de `errors` trae `field`, `code` y `message`. El `code` es estable y viene del
catálogo: úsalo para reaccionar en el cliente en lugar de parsear el texto, que puede cambiar.

`retryable` dice si volver a intentarlo puede funcionar: en un `429`, repitiendo la misma petición
más tarde; en un `409` `CON-001`, releyendo primero (ver «Concurrencia», abajo). En un error de
validación no, hasta que cambies el cuerpo.

| HTTP | `code` | Cuándo |
|---|---|---|
| `400` | `VAL-000` | validación fallida, o cuerpo mal formado |
| `401` / `403` | — | sin token, o sin el rol necesario (el historial de una fila pide `config-audit` además de `config-read`, §6) |
| `404` | `NOT-001` | el recurso no existe: al leerlo, al modificarlo o al borrarlo |
| `400` | `VAL-000` con `BUS-001` en `errors[]` | una referencia que no existe: una vía, una estación, o una entrada de catálogo informada por `code` o por `id` (§3) |
| `409` | `CON-001` | conflicto de concurrencia: el `versionNumber` que mandas no es el guardado |
| `409` | `BUS-002` | un valor único repetido (el `code` de un catálogo, el nombre de un maestro dentro de su padre: una estación o una vía en su paquete, un punto de acceso en su vía, un aislador en su estación, un seccionador en su paquete), o al borrar, una fila que otro registro usa: una entrada de catálogo en uso, o un maestro del que cuelga algo vivo (§1), que trae en `detail` y en `dependents` qué cuelga y cuánto |
| `429` | — | sin hueco para el trabajo |
| `500` | `TEC-999` | error inesperado; el `traceId` es lo que hay que dar en la incidencia |
| `503` | `TEC-002` | la base de datos no ha dado una conexión a tiempo (10 s) o no responde; lleva `Retry-After` y `retryable: true`. Normalmente no se ha escrito nada; si la petición ya había empezado a escribir (la conexión se pierde en el `COMMIT`, o falla una segunda transacción cuando la primera ya confirmó), compruébalo antes de repetirla |
| `502` / `503` / `504` | — (del gateway) | el servicio no está (503, con `Retry-After`: la petición no llegó a salir), no ha contestado en 15 s (504) o ha cortado la conexión sin contestar (502); el 504 y el 502 van sin `Retry-After`: **no se sabe si la operación se hizo**; compruébalo antes de repetirla |

La ruta del campo en `errors[].field` es **navegable desde la raíz del cuerpo**: `cantilevers[1].cwHeight`
en un objeto, `[0].name` en un endpoint de lote.

### Concurrencia: el `versionNumber`

Cada fila lleva un `versionNumber` que sube con cada escritura. Al modificar (`PUT /{id}` y
`PUT /bulk`, en los maestros y en los catálogos) devuelve el que leíste:

- si es el guardado, la escritura entra y la respuesta trae el nuevo;
- si no lo es, alguien ha guardado desde tu lectura: **409 `CON-001`** y no se escribe nada. En un
  lote, un solo elemento desactualizado aborta el lote entero. Repetir la misma petición vuelve a
  fallar: hay que releer, aplicar otra vez el cambio y guardar con la versión nueva;
- si no lo mandas (`null` u omitido), **no se comprueba** y la escritura pisa lo que haya. Es lo que
  hacen a propósito el importador del maestro (que es la fuente del dato) y los trabajos que
  construyen el cuerpo en Java. Un cliente que edita lo que enseña debe mandarlo siempre.

Los hijos que viajan dentro del padre (§4), también los 1:1, se comprueban igual, cada uno con su
propio `versionNumber`. Un hijo sin `id` es nuevo y no tiene versión que comprobar.
