# `data/` — Maestros generados desde los workbooks

Esta carpeta contiene los workbooks de origen y las dos herramientas que los
consolidan: una produce el **catálogo de LOVs** y otra los **datos de infraestructura**
(paquetes, estaciones, vías, perfiles y ménsulas).

```
data/
├── workbook/                   # Workbooks de Execution Package (fuente, tal cual los entrega ingeniería)
├── tools/
│   ├── workbook_common.py      # Primitivas compartidas por los dos generadores
│   ├── synoptic.py             # Lector del formato sinóptico (RUBI), también compartido
│   ├── build_lov_master.py     # Generador del catálogo de LOVs
│   ├── build_profile_master.py # Generador de los datos de infraestructura
│   ├── build_sectioning_review.py # Seccionadores y aisladores desde el plano DXF (libro de revisión)
│   ├── arm_angle.py            # La macro ab() del ángulo del brazo, sin Excel (ver «El ángulo del brazo»)
│   ├── geodesy.py              # De las coordenadas del plano portugués (PT-TM06) a WGS 84 (ver «Las coordenadas de los postes»)
│   ├── aliases.yml             # Tablas de mapeo — se amplía aquí, no en los scripts
│   ├── topology.yml            # Lo que solo puede decir una persona (ver más abajo)
│   └── tests/                  # Pruebas de las reglas de mapeo (unittest, sin dependencias)
├── lov-master.xlsx             # Catálogo consolidado (generado)
└── profile-master.xlsx         # Infraestructura consolidada (generado)
```

Los dos maestros son lo único que lee la aplicación: los workbooks no los abre nunca.
El de LOVs va **primero**, porque los perfiles referencian sus códigos.

Quien prepare uno a mano, sin estos generadores, tiene su plantilla en Trabajos de las dos
aplicaciones (`GET /profiles/jobs/import/template` y `GET /lovs/jobs/import/template`): las mismas
hojas y columnas que estos maestros, sin las informativas (`HOJA_ORIGEN`, `FILA_ORIGEN`, `REVISAR`…,
que el importador no lee), con una hoja de instrucciones delante (README_ASYNC_JOBS.md, *Plantillas
de importación y formatos de exportación*).

El resto de este documento describe el catálogo de LOVs. El maestro de perfiles tiene
su propia sección más abajo, y el seccionamiento sacado del plano DXF, la suya al final.

## Por qué hay dos pasos

Los workbooks de origen son heterogéneos: cabeceras en español y en inglés,
categorías que cambian de nombre entre ficheros, notas escritas en la columna
equivocada, celdas con varios valores separados por salto de línea, y hojas con
formato aplicado al millón de filas (`EP9A` declara 2.127.071 filas físicas).

Meter todo eso en el código de la aplicación significaría arrastrar un mapa de
excepciones por fichero y un riesgo de memoria real. En su lugar:

1. **El generador** consolida los workbooks y produce `lov-master.xlsx`, limpio y
   estable.
2. **La aplicación** solo sabe leer ese maestro: una hoja de 12 columnas.

## Regenerar el maestro

```bash
pip install openpyxl pyyaml
python3 data/tools/build_lov_master.py                 # lee data/workbook/
python3 data/tools/build_lov_master.py otra/carpeta -o salida.xlsx
```

Tarda alrededor de un minuto con los 12 workbooks actuales (11 ferroviarios de hojas `HR Track`
y el sinóptico de RUBI, que tiene su propia sección al final de este documento).

**El script termina con código de salida distinto de cero si encuentra algo que no
sabe mapear.** No es un fallo del script: significa que el catálogo saldría
incompleto. Hay que mirar la hoja `NO_RECONOCIDO`, añadir el alias que falte en
`tools/aliases.yml` y volver a ejecutar.

Esa salvaguarda no es teórica: al incorporar los workbooks `EP9B`, `EP14A`, `EP14B`
y `EP15` destapó 13 categorías nuevas (~107 filas), entre ellas los 57 códigos de
`POSTES SIMPLES` / `POSTES DOBLES` / `POSTES ESPECIALES`, que se habrían perdido sin
que nadie se enterase.

## De dónde sale cada dato

Las tres fuentes son complementarias y ninguna basta por sí sola:

| Fuente | Hoja | Qué aporta |
|---|---|---|
| **BOQ** | `Recuento Conjuntos` | Volumen, número de plano y descripción |
| **Legend** | `Legend` (solo en 5 de los 11) | Semántica, y las entidades que el BOQ ignora |
| **Track** | `HR Track *` (178 hojas) | Uso real: cuántas veces se usa cada código |

El caso que lo justifica: el BOQ no contiene **ni una sola** fila de `Sectioning`,
que es una de las 8 relaciones de `Profile`. Los códigos que la app necesita
(`S/A` con 1713 usos, `A/S` con 1222) solo aparecen en el `Legend`.

## La hoja `LOVS`

Una fila por valor de LOV. Columnas:

| Columna | Significado |
|---|---|
| `ENTIDAD` | Entidad LOV destino (`Foundation`, `PoleType`, `Sectioning`…) |
| `CODIGO` | Código tal cual aparece. Máximo 40 caracteres |
| `DESCRIPCION_EN` / `DESCRIPCION_ES` | Descripción en cada idioma, si existe |
| `TIPO` | Solo `Foundation`, `Portal` y `AnchorageFoundation`. Ver hoja `TIPOS` |
| `N_PLANO` | Número de plano, vacío si el origen no traía uno numérico |
| `ENABLED` | **`SI`/`NO`. Es lo único que decide si la fila se carga en BBDD** |
| `ORIGEN` | `BOQ`, `LEGEND`, `BOQ+LEGEND` o `TRACK` |
| `CATEGORIAS_BOQ` | Categoría de origen en `Recuento Conjuntos` |
| `EPS` | Execution Packages en los que aparece |
| `USOS_EN_TRACKS` | Veces que se usa en hojas `HR Track` |
| `REVISAR` | `SI` cuando hace falta una decisión humana (fila resaltada) |

### Qué hay que revisar

Las filas con `ORIGEN=TRACK` salen con **`ENABLED=NO`**: son códigos que se usan en
las hojas de trazado pero que ningún catálogo curado recoge. Para aceptarlas, añade
el código a `track_accepted` en `tools/aliases.yml` y vuelve a generar — **no basta
con poner `ENABLED=SI` a mano**, porque la siguiente regeneración se lo lleva por
delante. Ver «Las dos tablas que deciden por ti» más abajo.

`USOS_EN_TRACKS` es la columna que permite decidir de un vistazo:

- `RW1` con 5262 usos es evidentemente un código real que faltaba en el BOQ.
- `ENT-1` con 1 uso es una errata de `EMT-1`.

También salen marcadas las filas cuyo `TIPO` no se ha podido deducir del código.

## Hojas auxiliares

| Hoja | Contenido |
|---|---|
| `LEEME` | La explicación de las columnas, dentro del propio Excel |
| `TIPOS` | Catálogos `FoundationType` / `PortalType` / `AnchorageFoundationType`. Se cargan **antes** que las LOVs que los referencian |
| `USO_TRACKS` | Qué columna de las hojas Track alimenta cada entidad |
| `DESCARTADOS` | Todo lo rechazado, con el motivo |
| `NO_RECONOCIDO` | Lo que el generador no supo mapear. **Si tiene filas, el catálogo está incompleto** |

## Las dos tablas que deciden por ti

Además de las tablas de alias de cabeceras y categorías, `aliases.yml` tiene dos secciones que
resuelven problemas distintos y conviene no confundir.

### `code_canonical` — varias grafías del mismo código

Una tabla por entidad, de la grafía que aparece en el origen a la forma canónica. Se aplica **antes
de agrupar**, así que los usos se suman en una única fila en lugar de repartirse.

Las diferencias de solo mayúsculas **no hacen falta aquí**: la clave del catálogo ya es
`(entidad, CÓDIGO en mayúsculas)`, de modo que `DISC/IO` y `Disc/IO` colapsan solas. Esto es para lo
que además cambia de caracteres.

El caso que lo justifica: la columna `Sectioning Feeding` escribe el mismo *feeder wire* como
`FW-25` (99 usos), `FW25` (14), `FW+25` (11) y `F-25` (2). Repartido así, ninguna de las tres
últimas llega al umbral en el que alguien se fija; junto, es un código de 126 usos que estaba sin
catalogar. Lo mismo con `LoadB/NZ` y `LoadB/NS`, que son el mismo equipo: la leyenda de `EP9B` llama
«N.Z. Disconnector» justo al código `Disc/NS`.

### `track_accepted` — códigos de trazado ya revisados

Un código que solo aparece en las hojas `HR Track` sale con `ENABLED=NO`: está en uso real pero
ningún catálogo curado lo recoge, y aceptarlo es una decisión humana.

**Esa decisión se declara aquí, no poniendo `ENABLED=SI` en el Excel generado.** El maestro se
regenera y se lleva por delante cualquier edición manual; en `aliases.yml` queda versionada y
revisable en el PR.

Lo que no está aceptado se queda con `ENABLED=NO` y `REVISAR=SI`, que es exactamente el estado
«pendiente de decidir»: a la vista, sin romper la generación. Hoy quedan ahí 13 códigos repartidos
entre `AnchorageFoundation`, `Foundation`, `Portal` y `ReturnSupport`, y ninguno es una familia:
son casos de uno en uno. **Ninguno le quita el valor a un perfil**: están en filas que no son
perfil —el cosechador recorre la columna entera, el generador de perfiles sólo lee filas de
perfil—, así que decidirlos es limpieza de catálogo, no dato perdido. El último que sí lo hacía,
`MP-ISusp` en la columna `Portals` de `110-2.26`, se quitó del workbook (ver «Códigos en la columna
de otro catálogo»).

**Aceptar no es la única salida, ni siempre la correcta.** Un código que el origen escribe en la
columna de otro catálogo no se acepta, se corrige en el workbook: dar de alta `B7` en `SupportType`
—cuando `B7` es un semipórtico, código de `Portal` con 140 usos en su propia columna— crearía un
soporte que no existe y lo dejaría ahí para siempre.

> Nota de coherencia pendiente: `LoadB/IO-pr` y `LoadB/PP-pr` **sí** están habilitados, porque vienen
> del BOQ y no solo de las hojas Track. Es la misma familia con dos tratamientos distintos; se
> resolverá cuando se decida qué es el sufijo.

## Probar el generador

```bash
python3 -m unittest discover -s data/tools/tests -v
```

Sin dependencias: usa `unittest` de la biblioteca estándar. Las pruebas de mecanismo
(canonicalización, aceptación, descartes, decisión de `ENABLED`) corren contra un `aliases.yml`
construido en el propio test, así que ampliar el catálogo no las rompe. La última clase contrasta el
`lov-master.xlsx` ya generado y se salta sola si no está o si falta `openpyxl`.

CI las ejecuta en su propio paso, antes de `./mvnw verify`: el generador queda fuera de Maven y sin
ese paso no las correría nadie.

## Qué queda fuera a propósito

- **Catálogo de materiales** (`WIRES AND CONDUCTORS`, `PROTECTIONS`, `OCR`,
  `RAIL CAT.`…): son conjuntos de material, más cercanos a `mto-stock` que a un LOV
  de configuración. Están listados en `aliases.yml` bajo `material_categories` para
  que no ensucien `NO_RECONOCIDO`.
- **`ProfileStatus`**: ya se cubre con el enum `enums/infrastructure/ProfileStatusValue`.
- **`Soil Found`, `Terrain Geometry`, `Survey`**: son columnas reales de las hojas
  Track pero hoy no tienen entidad LOV en el proyecto.

---

# El maestro de perfiles

`profile-master.xlsx` lleva los datos de infraestructura: paquetes de ejecución,
estaciones, vías, perfiles y ménsulas con sus brazos. Lo genera
`tools/build_profile_master.py` y es lo que importa la aplicación.

## Lo que hace falta declarar a mano: `topology.yml`

Hay conocimiento que **no está en los ficheros** y que solo puede aportar una persona:

- **Los metadatos de cada paquete**: nombre, fechas, longitud y empresa. Los workbooks
  no los traen; la hoja `Revision Data` solo tiene el histórico de revisiones.
- **Qué vía es cada hoja.** La celda A1 da un título legible que expande las
  abreviaturas del nombre de hoja (`HR Track 1 HER` → `TRACK 1 HERZLIYA`, `RIS` →
  `RISHPON`, `TSA` → `TLV SAVIDOR`), pero **miente**: `EP14B / HR Track 6` dice
  «TRACK 5» y `EP14B / HR Track 41` dice «TRACK 4», que además chocan con las hojas
  que sí se llaman así. Sirve de semilla, no de fuente de verdad.
- **Si una vía cuelga de una estación o del paquete.** No se deduce de ninguna parte, y
  `TRACK.STATION_ID` es anulable a propósito: `station: null` es una respuesta válida.
- **Dónde se parte una hoja que lleva dos tramos.** `EP9A / HR Track 1` y `HR Track 2`
  tienen el KP reiniciado a mitad y 47 y 46 códigos de perfil repetidos. Sin el corte,
  los dos tramos caerían en la misma vía y chocarían por `(vía, profileId)`.

```yaml
execution_packages:
  EP9A:
    file: EP9A.xlsm
    name: "EP-09A"
    initial_package: false
    length: 21000
    start_date: 2017-08-13
    end_date: 2020-12-31
    company_identification_number: "B12345678"
    stations: [TEL AVIV SOUTH, LOD]
    tracks:
      - sheet: "HR Track 1TLV S."
        name: "TRACK 1 TEL AVIV SOUTH"
        station: TEL AVIV SOUTH
      - sheet: "HR Track 1"              # esta hoja lleva DOS tramos
        name: "TRACK 1 (5+421 a 8+948)"
        station: null                    # cuelga del paquete, no de una estación
        rows: [5, 135]
      - sheet: "HR Track 1"
        name: "TRACK 1 (0+270 a 10+758)"
        station: null
        rows: [137, 785]
      - sheet: "HR Track X AAA"
        skip: "hoja vacía"
```

**Toda hoja `HR Track` tiene que estar declarada**, con `name` o con `skip`. Una hoja
sin declarar hace terminar el generador con código distinto de cero.

**Una vía que atraviesa varias estaciones las declara todas, y sigue siendo UNA vía.** No se
parte: `TRACK 1` de EP4 es larga y pasa por ZIC, por BIN y por HAD, mientras que `TRACK 5 BIN`
solo está en BIN. Desde `V17` la relación es N:M, así que se declaran en plural:

```yaml
      - sheet: "HR Track 1"
        name: "TRACK 1"
        stations: [ZIC, BIN, HAD]      # la vía larga: pasa por las tres
      - sheet: "HR Track 5 BIN"
        name: "TRACK 5 BIN"
        station: BIN                   # el singular sigue valiendo para una sola
      - sheet: "HR Track 1 RIS-HER"
        name: "TRACK 1 RISHPON-HERZLIYA"
        station: null                  # entre estaciones: cuelga del paquete
```

`station:` (una) y `stations:` (varias) valen las dos y pueden convivir en el fichero: las vías
que ya estaban rellenas en singular no hay que reescribirlas.

**Cada estación del paquete dice su nombre completo** (`V34`). La clave es su código, que es como
la nombran las vías, los seccionadores y el resto del maestro; el valor, el nombre que enseñan las
listas de las dos aplicaciones. Va a la columna `NOMBRE_COMPLETO` de la hoja `STATIONS`:

```yaml
    stations:
      - MOM: "Modi'n Merkaz"
      - PMO: "Patey Modi'n"
      - BUMA                         # sin nombre completo: la estación se queda sin él
```

Una estación escrita sola, como antes, no lo tiene. Las de RUBI se llaman ya por su nombre completo
(`Casa da Música`), y lo repiten como valor. El importador lo escribe con la estación; una celda vacía
lo quita, y un maestro anterior, sin la columna, deja el que hubiera (el que se escribió a mano en la
pantalla de estaciones, por ejemplo). Las estaciones de una base cargada antes de `V34` reciben el suyo
de `V35` al arrancar, sin reimportar: la migración pone estos mismos nombres a las que siguen sin él.

Lo que **no** se declara es dónde empieza cada estación dentro de la vía. Se valoró cortarla por
rangos de fila y se descartó: parte la vía en tres, que es contar una vía como tres. Y por KP no
se puede, que sería lo natural: de las 176 vías medidas, **31 traen el KP no monótono** y
`EP9B / TRACK 1 LOD_S` llega a un KP de 1.110.546 (un dedazo por 110.546), así que un límite
declarado en KP metería perfiles en la estación equivocada sin avisar.

**Una hoja con dos tramos concatenados YA NO se parte en dos vías.** `HR Track 1` y `HR Track 2`
de EP9A traen dos tramos seguidos con la kilometración reiniciada, y hasta `V18` había que
cortarlos con `rows` porque cada tramo se numeró por su cuenta y el identificador de perfil se
repetía —47 veces en la vía 1, 46 en la vía 2—. Son **una sola vía**, y ahora se declaran como
tal:

```yaml
      - sheet: "HR Track 1"
        name: "TRACK 1"
        stations: [TZG, BEN, TFAM]
```

Lo que lo hace posible: la clave natural del perfil pasa a ser `(vía, profileId, kp)`. Medido
sobre el origen, `5-1.01` aparece dos veces pero en KP distintos (5421 y 5017), así que el KP es
lo que distingue un mástil del otro. Sigue chocando —y sale en `DESCARTADOS`— la fila que repite
identificador **y** KP: en EP9A hay una, `8-1.12` en el KP 8447, con distinto tipo de poste en
cada aparición, que es un error del origen.

Y el orden de los perfiles pasa a una columna propia, `ORDEN` (1..N en el orden de la hoja),
porque ordenar por KP mezclaría los dos tramos en vez de ponerlos uno detrás del otro.

**Los tramos de una hoja partida** —`rows`, que sigue siendo solo para las hojas que llevan
**dos tramos concatenados**, como `EP9A / HR Track 1`— **tienen que cubrirla entera, y una sola
vez.** Si las filas
con perfil se quedan fuera de todo tramo, o caen en dos a la vez, el generador las saca en
`NO_RECONOCIDO` y termina con código distinto de cero. Sin esa comprobación, declarar
`[4, 120]` y `[200, 400]` en una hoja que llega a la 400 se tragaba las de en medio **en
silencio**: el maestro salía con menos perfiles y cuadraba consigo mismo, que es la peor
forma de perder datos, porque no hay nada que no cuadre.

**Una vía tampoco puede colgar de una estación que su paquete no declara.** Si `station:`
nombra algo que no está en la lista `stations:` de ese EP, el generador lo saca en
`NO_RECONOCIDO` y termina con código distinto de cero. Sin esa comprobación el error
aparecía mucho más tarde: el importador rechazaba la vía y se quedaba sin cargar, con el
trabajo ya a medias. La comparación ignora mayúsculas y espacios sobrantes; `station: null`
no se comprueba, porque es una respuesta válida.

**`UNIQUE SOLUTION` es un valor de cimentación, no un marcador.** Significa que esa
cimentación necesita una solución **específica, que viene aparte**, porque ninguna
convencional sirve. Estuvo en `code_rejections` por una suposición equivocada, y eso dejaba
468 perfiles sin `foundation`. Las grafías del origen (`Unique Solution`, `U.S.`,
`U.SOLUTION`, `U. SOLUTION`…) se canonicalizan a `UNIQUE SOLUTION`, y su `FoundationType` es
**`USX`**, un tipo propio: precisamente por no encajar en ninguna de las seis familias
estructurales (`CX`, `CXR_L`, `PLX`, `WX`, `WDX`, `WTX`). En la misma pasada se funden dos
erratas de `T-SIGN FOUND.` (`T-SING FOUND.`, `T-SIGN FOUND,`), 27 filas más.

`UNIQUE SOLUTION` vale igual en las tres columnas donde aparece: `FOUNDATION` (tipo `USX`),
`ANCHORAGE_FOUNDATION` (tipo `AnUS`, porque el anclaje también puede necesitar solución a
medida) y `POLE_TYPE`, que no lleva tipo.

**La familia `M<n> Ø<d>`** (`M3 Ø36`, `M5 Ø42`…) son cimentaciones de poste con pernos
métricos. Tipo propio **`MX`**, por la misma razón que `USX`: ninguna de las familias
estructurales describe un anclaje así. Ocho códigos, ~150 filas.

**`NON DEFINED`, `N.D.` y `U.S. N.D.` no son códigos: son «aquí no hay dato».** Siguen fuera
del catálogo, y además el generador de perfiles los convierte en **hueco**. Antes salían en
`NO_RECONOCIDO` como si faltara una lista de valores por declarar, que es justo lo
contrario de lo que pasa. La lista es la misma, `code_rejections`, y ahora la usan los dos
generadores con el mismo significado: esto no es un código.

**`SECTIONING`, `ANCHORAGE` y `SECTIONING_FEEDING` son las columnas multivalor.** Un perfil puede llevar varios
seccionamientos a la vez —`A/S P50(CS)` son dos, corriente en estaciones— y varios anclajes
—`FP+AnMC CP+AnMC` es uno con regulación de tensión y otro sin ella—. Y varios aparatos de seccionamiento —`Disc SECT-I` es un disconnector más un aislador de
sección—. El modelo es N:M en las tres desde `V14`, `V15` y `V16`. El generador **primero prueba la celda entera** como código y solo la parte si
**todas** sus partes son códigos válidos; si no, la vacía y la saca en
`NO_RECONOCIDO`. Sin esa condición, `A/S Diag` —que es `A/S-Diag` escrito con espacio— se
convertiría en `A/S` más un `Diag` inventado. En las demás columnas, dos códigos en una celda
siguen siendo una anomalía y se reportan.

**La partición la decide la leyenda de los workbooks, no el espacio.** El catálogo de
`Sectioning` se cosechó leyendo cada celda de las hojas Track como si fuera un código, así
que llegó a tener **45 códigos que en realidad eran varios juntos** (`P30(CS) A/S Diag`,
`S/A A/S Diag`…). La hoja `Legend` dice cuáles son los de verdad —diez: `A/S`, `A/S-Diag`,
`S/A`, `A`, `MP`, `MP/Tunnel`, `AnMP`, `AnMP/Tunnel`, `P50`, `P90`— más la familia de
agujas `P<valor>` y `P<valor>(CS)`.

`workbook_common.code_tokens` aplica esas reglas y **la usan los dos generadores**, que es
lo que impide que el catálogo y las referencias de los perfiles discrepen:

| Celda | Se parte en | Por qué |
|---|---|---|
| `A/S Diag` | `A/S-Diag` | *Diagonal Anchorage* es `A/S-Diag`; un `Diag` suelto no existe |
| `A/S Diag 2` | `A/S-Diag` | el número cuenta diagonales del poste, no es código |
| `A/S - S/A` | `A/S` · `S/A` | el guion suelto separa: *Overlap Anchorage* y *Overlap Semi-Axis* |
| `P50 (CS) S/A` | `P50(CS)` · `S/A` | el espacio antes del paréntesis es errata |
| `P50(CS)S/A` | `P50(CS)` · `S/A` | dos códigos pegados |
| `AnMP(T1)` | `AnMP` | el `(T1)` dice en qué vía está, y eso ya lo sabe la vía |
| `T-SIGN FOUND.` | `T-SIGN FOUND.` | ninguna de sus partes es código: **no** se parte |

La condición no cambia: se acepta la partición **solo si todas las partes son códigos** de
la misma entidad. Una celda con una parte que no es código sale entera en `NO_RECONOCIDO` en
vez de cargarse a medias: pasó con `AnMP T A/S-Diag`, cuya `T` era la de túnel (`AnMP/Tunnel`), y
se corrigió en el workbook.

**Códigos de `Anchorage` en la columna `SECTIONNING`.** `AnRW`, `AnFW` e `IO` los declara
la leyenda en `ANCHORAGE`, no en `SECTIONNING`. Están fuera del catálogo de seccionamiento
(`code_reassignment` con `to: null`), así que la celda que los trae sale nombrada con su
hoja y su fila: es un error del workbook, y ahí es donde hay que corregirlo. Los de los postes ya
están corregidos (ver «Códigos en la columna de otro catálogo»).

### El tipo de ménsula cuando el origen no lo escribe

`cantileverType` es una relación **obligatoria**: es lo único que `CantileverValidator`
sigue exigiendo después de relajar los seis numéricos. Y hay **348 huecos** M1/M2/M3 en
los que la celda del tipo está vacía pero otras columnas del mismo hueco traen números.
Sin un tipo al que colgarlas, esas ménsulas no se pierden a medias: se pierden **enteras**.

No todas son ménsulas, y ahí está la distinción que importa:

| Lo que trae el hueco | Qué es | Qué se hace |
|---|---|---|
| `stagger`, `catenaryHeight`, `cwElevation`, `windDeflection` o el brazo | una ménsula descrita a la que le falta el **nombre** | entra, con tipo supuesto y `REVISAR=SI` |
| solo `cwHeight` y/o `armAngle` | `cwHeight` es un valor de proyecto repetido a lo largo del tramo y `armAngle` es calculado: aparecen igual **donde no hay ménsula** | se descarta el hueco entero |

Son **217 y 131**. La lista de campos que sirven de prueba está en
`cantilever_type_fallback.evidence`, en `aliases.yml`, y que `cwHeight` y `armAngle`
queden fuera **no es un olvido**: son justamente los dos que aparecen sin ménsula.

El tipo supuesto sale de la columna `Supports` de la misma fila cuando ésta lo nombra:

- **`Supports = OCR SUPPORT`** → tipo **`OCR`** (*Overhead Conductor Rail*, catenaria
  rígida). Son las 58 de `EP6 / HR Track 1 TSA-THA` y `HR Track 2 TSA-THA`. **No hace
  falta un código nuevo**: `OCR` ya está en el catálogo, con 23 usos en `EP9B`, que sí lo
  escribe en la columna del tipo. Darle otro nombre partiría en dos una sola cosa.
  La celda se lee de la columna `Supports` que el perfil guarda como `SUPPORT_TYPE`
  (`row_support`). Cuando esa columna dejó de ir a `NO_MAPEADO`, la regla siguió
  buscándola allí, no la encontraba y las 58 salieron `UNKNOWN` hasta que se corrigió.
- **El resto** → **`UNKNOWN`**: 165 en las hojas de vía, 123 de ellas de `EP14A`, y 5 en
  el sinóptico de RUBI.

`UNKNOWN` es el único código que **no sale de ningún workbook**: lo declara
`synthetic_codes` en `aliases.yml` y el generador lo emite con **`ORIGEN=MTO`**, que lo
distingue a simple vista de `BOQ`, `LEGEND` y `TRACK`. Es deliberado que se vea: un código
que el origen no nombra tiene que poder auditarse. Las ménsulas que lo llevan salen todas
con `REVISAR=SI`.

Todas quedan anotadas en `DESCARTADOS` con el motivo `tipo de mensula supuesto: …`, su
hoja, su fila y el tipo que se les puso. Rellenar el tipo en el workbook las saca de esa
lista sin tocar nada aquí.

### El brazo: la longitud no es parte del tipo

La columna `Arm Type` escribe el tipo y su longitud juntos, `PHQ-1150`. El catálogo
`SteadyArmType` solo tiene los **ocho tipos base** —`BC`, `BCE`, `BTC`, `PH`, `PH-C`,
`PH-Q`, `PHC`, `PHQ`— y la longitud tiene su propia columna, `steady_arm.length`.

`workbook_common.split_steady_arm` aplica la regla «sufijo numérico = longitud», que
necesita la lista de tipos porque `PH-C` y `PH-Q` llevan guion **sin** que sea una
longitud. También limpia `PH- 1450` (espacio suelto), `PH950` (sin guion), `BTC_1651`
(guion bajo) y `PHC-1500E` (letra al final, que se ignora diciéndolo).

La usan **los dos generadores**, por lo mismo que `code_tokens`: mientras solo la aplicaba
el maestro de perfiles, el catálogo se quedaba con **62 filas que no son tipos de brazo**
(`PHQ-1150` con 1.160 usos, `PH-1150` con 720…). Nadie las referenciaba —el maestro ya
escribe el tipo base y manda el número a su columna— pero estaban marcadas
`REVISAR=SI`, es decir «pendiente de decidir»: habilitar una habría guardado la misma
medida **dos veces**, en `steady_arm.length` y dentro del código.

Con esto `SteadyArmType` pasa de **71 códigos a 9**, todos habilitados y ninguno pendiente.

Los dos valores que el catálogo no reconocía se resolvieron **de formas distintas a
propósito**, porque no eran lo mismo:

- **`BS` es un tipo real** y se da de alta. Solo aparece en una hoja (`EP9B / HR Track 2
  LOD_S`) y en ningún BOQ, así que va en `track_accepted`: los códigos que solo viven en
  las hojas de trazado necesitan que una persona los acepte.
- **`BHC` era `PHC` mal tecleado** y se corrige con un alias en `steady_arm_type_aliases`,
  **no** con un código nuevo: dar de alta una errata la convierte en un tipo para siempre.

El alias va en su propia sección y no en `code_canonical` porque hay que aplicarlo **antes**
de separar el tipo de la longitud: `BHC-1150` no llega entero a ningún sitio donde una tabla
de grafías pudiera verlo, y sin esto se perdía el brazo **y** su longitud, que sí era buena.

### `ANCHORAGE`: lo que la leyenda escribe al lado del código

El bloque `ANCHORAGE` de la leyenda declara **doce anclajes** —`CP+AnMC`, `FP+AnMC`,
`CP/Tunnel`, `FP/Tunnel`, `CP/TX-P/1100`, `CP/TX-T`, `CP/TX-W/1100`, `AnFW`, `AnRW`,
`AnFW/Tunnel`, `AnRW/Tunnel` e `IO`— **y algo que no es un anclaje**: una
`SEMI TENSION LENGTH xxx m.` que el origen teclea pegada al código. El dominio no tiene
dónde guardar esa longitud, así que se conserva el anclaje y el número se descarta.

Eso, más la palabra `Portal` —que tiene columna y catálogo propios— y las anotaciones de
vía, es lo que declara `code_noise_tokens` en `aliases.yml`: trozos que esa columna
escribe **al lado** del código sin formar parte de él. Va **por entidad** a propósito: un
número suelto no es un código en `ANCHORAGE`, pero eso no vale como regla general.

| Celda | Queda | Por qué |
|---|---|---|
| `CP+AnMC 265,00` | `CP+AnMC` | el número es la longitud de semitensión de la leyenda |
| `AnRW Portal` | `AnRW` | `Portal` es otro catálogo, con su propia columna |
| `AnMP (Track 02)` | `AnMP` | la vía ya la sabe la vía (igual que el `(T1)`) |
| `AnRW AnRW` | `AnRW` | el mismo anclaje dos veces es uno: el modelo es un conjunto |
| `FP+AnMCAnRW` | `FP+AnMC` · `AnRW` | dos pegados; los separa `code_canonical`, porque solos no hay forma de saber dónde parten |
| `TRACK 5` | — | no queda código: la celda sale en `NO_RECONOCIDO` |

Dos decisiones que **no** son ruido, y por eso están declaradas como códigos atómicos:

- **`AnRW2` es un anclaje distinto de `AnRW`**, no «dos `AnRW`». El número forma parte del
  código. Importa porque `Profile.anchorages` es un `@ManyToMany`, es decir un conjunto:
  si el `2` fuera una cantidad no habría dónde guardarlo y 108 perfiles perderían la mitad
  del dato sin que se notara. `AnRW1`, en cambio, **es `AnRW`**: uno de algo es ese algo, y
  el catálogo no puede llevar las dos grafías de lo mismo. Y el `2` **delante** (`2AnRW`)
  sí cuenta anclajes en vez de nombrar otro, así que colapsa a uno.
- **`CP/TX-P`, `CP/TX-T` y `CP/TX-W`, cada uno con o sin longitud, son nueve anclajes
  distintos.** La leyenda solo dibuja tres de los nueve, pero los datos traen las nueve
  combinaciones. Ahí el número va pegado con barra y sí es parte del código: por eso el
  filtro de ruido solo tira números **sueltos**.

Con esto el catálogo `Anchorage` pasa de **45 códigos a 28, todos atómicos y todos
habilitados**: las 17 que salen eran celdas con dos anclajes (`CP+AnMC IO`), erratas de
tecleo (`PF+AnMC` por `FP+AnMC`) o anotaciones (`TRACK 5`, `(Track 02)`) que habían
entrado porque el catálogo se cosecha leyendo cada celda de las hojas Track como si fuera
un código.

Dos reglas de `drop_concatenations` salieron de aquí y valen para **todas** las entidades:
canonicaliza cada trozo antes de comprobarlo —igual que hace `Catalog.add`, porque la
tabla de grafías se aplica a la celda entera y no casa cuando lleva dos códigos dentro—, y
distingue «no queda nada» de «no hay nada que partir». Sin lo segundo, una celda que era
solo una anotación se quedaba dentro del catálogo con `ENABLED=NO`, como si fuera un
código pendiente de decidir.

**El separador del maestro es la barra `|`, no el espacio**, y no puede ser el espacio: hay
códigos del catálogo que **llevan** espacios (`A/S Diag S/A`, `T-SIGN FOUND.`,
`CP+AnMC 265,00`), así que una celda separada por espacios es ambigua y el importador no
puede deshacerla. Es la misma barra que ya usa `ESTACIONES` en `TRACKS`. La barra solo se
escribe cuando el generador ha comprobado que **cada** parte está habilitada en el catálogo,
de modo que el importador puede partir por ella sin volver a decidir nada. Con el espacio,
`P30(CS) A/S Diag` —que es **un** código del catálogo— se partía en tres y se caían 142
perfiles al importar.

**Un código que no resuelve sale VACÍO, no tal cual.** Escribirlo daba un maestro que no se
puede cargar: el importador comprueba cada código contra su catálogo y tumbaba el perfil
entero por el valor de una relación opcional. Vaciarlo no lo esconde —queda en
`NO_RECONOCIDO` con su EP, su hoja y su fila, la fila sale `REVISAR=SI` y el generador sigue
terminando con código distinto de cero—, pero deja que el resto del perfil entre mientras se
decide qué hacer con ese código.

Dos erratas mecánicas se corrigen antes de nada, en los dos generadores: el **espacio antes
de un paréntesis** (`P50 (CS)` es `P50(CS)`, 50 códigos de cuatro catálogos) y el **código
repetido en la celda** (`S/A S/A` es `S/A`). La primera importa el doble ahora: partiendo la
cadena cruda, ese espacio rompía `P50(CS)` por la mitad.

**Una celda con varios valores no es un código.** El catálogo se cosecha leyendo cada celda
de las hojas Track como un código, así que `S/A A/S-Diag` entraba como si fuera uno más —y
al habilitar en bloque los `ENABLED=NO` se legitimaron 123 de ellos. Ahora se descartan: la
regla no es «tiene un espacio» (`T-SIGN FOUND.`, `UNIQUE SOLUTION` y `M3 Ø36` son legítimos),
sino que **todas** sus partes sean a su vez códigos de la misma entidad.

**El sufijo `-pr` es «montado en pórtico».** `Disc/IO-pr` es el mismo disconnector que
`Disc/IO`, pero sobre un pórtico en vez de sobre un poste. Lo confirma el propio catálogo:
`LoadB/PP` es *«Connections of Load Breaker (without feeder)»* y `LoadB/PP-pr` es
*«… in OCS portal (without feeder)»*. Las siete variantes están habilitadas y suman 182
perfiles. **`-pp` era una errata de `-pr`** —4 filas, todas de EP9A— y se canonicaliza.

**El maestro escribe la grafía del CATÁLOGO, no la del origen.** El importador resuelve con
`LovRepository.findByCode`, una consulta derivada y por tanto **sensible a mayúsculas**: si
el workbook trae `DISC/IO-pr` y el catálogo dice `Disc/IO-pr`, escribir lo del workbook
haría que el generador diera el maestro por bueno y el importador rechazara la fila. Los dos
candados tienen que decir lo mismo, así que el cruce busca sin distinguir mayúsculas pero
**escribe lo que dice el catálogo**.

**Todo código de lista de valores tiene que existir HABILITADO en el catálogo.** El
generador cruza cada columna de código (`SECTIONING`, `ANCHORAGE`, `ANCHORAGE_FOUNDATION`,
`FOUNDATION`, `POLE_TYPE`, `PORTAL`, `RETURN_SUPPORT`, `SECTIONING_FEEDING`,
`SUPPORT_TYPE`, `CANTILEVER_TYPE`, `STEADY_ARM_TYPE`) contra `lov-master.xlsx` y saca a `NO_RECONOCIDO` los
que no resuelven, terminando con código distinto de cero. Antes de aplicar el cruce
canonicaliza con la misma tabla `code_canonical` que usa el generador de LOV: tenerla en un
solo sitio y aplicarla solo en uno era un fallo que dejaba `FW25` sin convertir en `FW-25`.

Un código con `ENABLED=NO` cuenta como ausente: no llega a la base de datos, así que
referenciarlo desde un perfil está igual de roto que inventárselo.

Por qué importa tanto: `MasterDataService` resuelve un código desconocido a `null` **sin
quejarse**, y `ProfileValidator` no consulta ningún catálogo. Sin esta comprobación el perfil
se guardaba con la clave ajena vacía y el informe lo contaba como cargado. Medido sobre el
maestro real eran **5.814 asignaciones** que se habrían perdido en silencio. El importador
lleva además su propio candado (`InfrastructureUpsertService.requireResolvableCodes`), que
rechaza la fila nombrando todos los códigos que fallan de una vez.

**El `company_identification_number` se busca, no se da de alta.** Es el NIF de la
empresa, no su id: el importador lo traduce contra `business_entity`.

La empresa de los once paquetes **ya viene puesta**: `V19` siembra *Syneox*, NIF
`B10744258`, con su tipo `RAILWAY_COMPANY`, de modo que una base recién migrada puede
importar el maestro sin que nadie inserte nada a mano. Antes no era así, y había que
meter la fila en cada entorno antes de cada carga.

Para **cualquier otro** NIF sigue sin haber servicio ni endpoint que escriba esa tabla, así
que hay que darlo de alta por fuera. Un NIF que no esté **no se puede resolver**, así que
comprueba antes que existe:

```sql
SELECT id, identification_number, name FROM business_entity;
```

El importador distingue los dos fallos y los dice con ese nombre: si el campo está vacío,
que hay que rellenarlo aquí; si el NIF no corresponde a ninguna empresa, **cuál es el NIF**
que no encontró. Antes devolvía `null` en silencio y el paquete moría más abajo con
«companyId es un campo obligatorio», que nombra un campo inexistente en este fichero y no
distingue el hueco del NIF mal escrito — con once paquetes apuntando a la misma empresa,
un NIF mal tecleado tumbaba los once sin decir cuál era.

Para arrancar:

```bash
python3 data/tools/build_profile_master.py --seed-topology
```

Recorre las 179 hojas y escribe un `topology.yml` inicial con el nombre tomado de A1 y
todo marcado `# REVISAR`. Se corrige a mano y queda versionado, diffable en el PR.

## Lo que EP14B trae del libro de EP13

Las vías 12 y 22 de EP14B empezaban en `131-12.15` y `131-22.15` (KP 131.711,1): les faltaba el
tramo de Pleshet que hay antes, y que está en el libro de EP13 (`Add_Tracks_EP13.xlsm`, que no
vive en el repositorio). De él salen tres cambios en `EP14B.XLSM`:

- **`HR Track 12` y `HR Track 22` empiezan ahora con ese tramo**: las filas 5 a 38 y 5 a 40 de
  EP13, insertadas al principio. Van desde el poste de enlace con la vía 1 o la 2 (`130-1.22`,
  `130-2.23`, como en el resto de hojas, que repiten el poste donde se cruzan) hasta el anterior
  al primero que ya estaba. Las filas que había bajan con sus fórmulas, su autofiltro y los
  nombres definidos, como al insertar filas en Excel; el solape que traen los dos libros
  (`131-12.15` a `132-12.10`) se queda como estaba en EP14B.
- **Dos hojas nuevas, `HR Track 1 Pleshet` y `HR Track 2 Pleshet`**, vías de `PST`. Están hechas
  sobre `HR Track 12` de EP14B —su cabecera, su formato y su leyenda— con los datos de EP13.
- **De EP13 se copian valores, no fórmulas.** Las suyas apuntan a hojas que EP14B no tiene
  (`Foundation_Calc`) y a una macro que tampoco (`FL_2`), así que lo copiado es el valor que EP13
  tenía calculado, con su formato. Las columnas de EP13 que EP14B no tiene (la aprobación del
  anclaje y de la solución única, las marcas de revisión y las fechas de producción) se quedan
  fuera, y la referencia del cálculo del poste pasa de la columna 56 a la 54.

Dos cosas del origen que conviene revisar en el workbook:

- `HR Track 22` trae un `131-12.07-Bis` en el KP 131.360, entre `131-22.07` y `131-22.08`:
  por el nombre, parece `131-22.07-Bis`. Se carga como viene.
- Las dos hojas traen un `.` tecleado en la columna del perfil de una fila intermedia. Ya no es un
  perfil: el punto suelto es ruido, como el `0` (`TRACK_NOISE`).

## Lo que EP14A trae de `Add_Tracks_EP14_A.xlsm`

Las vías 1 y 2 de EP14A acababan en `154-1.18` y `154-2.18` (KP 154.592,3), justo antes de la zona
neutra de Ashkelon, así que sus seccionadores (`ASK-NS1` a `ASK-NS6`, `ASK-B02` y `ASK-B03`) no
encontraban poste en el maestro. El tramo que falta está en `Add_Tracks_EP14_A.xlsm`, que no vive en
el repositorio y cuyas `HR Track 1` y `HR Track 2` siguen hasta el 173+905. De él entra solo hasta
el final de la zona neutra: la fila que ese libro marca `Neutral Section` detrás de `155-1.04` y
`155-2.04`, la del anclaje del KP 155.130,63. Son 14 postes por vía, de `154-x.19` a `155-x.04`.

- **Las filas van a las que EP14A ya tenía preparadas** debajo de sus datos (de la 114 a la 142 en
  la vía 1 y de la 113 a la 141 en la 2): vacías, con el formato de fila de poste y de fila
  intermedia alternado. Cada celda se queda con el formato de EP14A, y como nada se desplaza, las
  fórmulas, el autofiltro y el formato condicional siguen como estaban.
- **Se copian valores, no fórmulas**, por lo mismo que en EP14B: las del libro nuevo apuntan a
  hojas que EP14A no tiene (`Foundation_Calc`, `ALIGNMENT TRACK 1`).
- **EP14A tiene una sola columna de aprobación**, la 53, donde el libro nuevo tiene tres (poste,
  anclaje y solución única). En ella va la de la fila, como en las filas de anclaje de EP14A. La
  referencia del cálculo del poste pasa de la columna 56 a la 54, y la marca de revisión (`R`) se
  queda fuera.
- **Los nombres que acotan los datos de las dos vías llegan hasta la última fila nueva**: el área
  de impresión y las áreas que cuentan `Recuento Conjuntos`, `Recuento Especiales` y `Arms`. Esas
  hojas guardan la cuenta que hizo Excel la última vez; la que incluye el tramo nuevo sale al
  recalcular en Excel.
- El solape entre los dos libros (de `154-x.11` a `154-x.18`) se queda como estaba en EP14A.

Para revisar en el workbook:

- En el solape, el libro nuevo trae otra revisión de algunos postes: `HEB-260` frente a
  `HEB-260 (CP)`, el descentramiento de `154-1.11` y de `154-2.12` a `154-2.17`, el orden de las
  ménsulas de `154-1.16` y el poste y la cimentación de `154-2.11`. También trae el tipo y el ángulo
  del brazo de `154-1.18` y `154-2.18`, que en EP14A faltan porque eran el último poste de la vía.
- En siete postes sin ménsula de la zona neutra, el desvío por viento (columna 43) cae en la fila
  del poste en vez de en la intermedia: tres señales `T-SIGN` y los cuatro `HEB-300L` de
  `154-x.25` y `155-x.02`. El generador lo toma como un hueco de ménsula y supone `UNKNOWN`, y lo
  apunta en `DESCARTADOS` como «tipo de mensula supuesto».
- `154-1.24` dice `AS-NS1` en la columna `Survey`, pero el seccionador del plano es `ASK-NS1`.

## Las erratas corregidas en EP9B

EP9B traía un `1` de más delante de `110` en un KP y en doce identificadores de poste, y se han
corregido en `EP9B.xlsm`:

- **El KP de `110-1.27`** (`HR Track 1 LOD_S`) era `1110546`: es `110546`, entre `110516` y `110594`.
  Con él, la vía parecía llegar hasta el kilómetro 1.110.
- **`1110-8.38`, `1110-8.38B`, `1110-14.38`, `1110-14.38B` y `1110-25D.13`, `.14`, `.16` y `.17`**
  (en las vías 8, 10 y 14 de LOD_S y 25 y 26 de LOD_D) son `110-…`, como el resto de su vía. Los
  seccionadores DLOD-29, DLOD-30 y DLOD-31 cuelgan de `110-8.38` y `110-8.38B`, y con la errata
  no encontraban su poste. Las hojas que copian esos identificadores con una fórmula guardan
  también el valor corregido.

**El KP de `110-1D.36`** (`HR Track 1 LOD_D`, C16) era `110559`, por debajo del anterior
(`110574`) y con un vano de −15 m: es `110599`, el de `110-2D.36` de la vía 2, que lleva los
mismos KP poste a poste. Con él se han recalculado los dos vanos que salen de esa celda (G15 y
G17: 25 y 32 m) y los tres ángulos del brazo que los leen (AT14, AT16 y AT18, con
`arm_angle.py`).

Tres identificadores de poste llevaban una coma en vez del punto: `111-3,25` (`HR Track 3
LOD_S`, fila 115), `110-21D,21` y `110-21D,22` (`HR Track 21 LOD_D`, filas 19 y 21), entre
`111-3.24`/`111-3.26` y `110-21D.20`/`110-21D.24`. Ahora son `111-3.25`, `110-21D.21` y
`110-21D.22`, y el seccionador `DP6-TE1` del libro de revisión, que cuelga del último, lo
nombra igual.

## Medidas con la coma o la unidad equivocadas

Se han corregido en los workbooks, porque el valor que falta se deduce sin dudas:

- **La altura de catenaria (m) escrita sin la coma**: `18` es 1,8 m, como las de al lado (1,2 a
  2,3 m). EP14B `HR Track 2` X602 (18 → 1,8); EP5 `HR Track 2` Y421 (14 → 1,4) y X617 (18 →
  1,8; `HR Track 3 SFM` X9 la copia y guarda también el valor nuevo); EP7 `HR Track INT SOUTH
  (4(6)-1)` W510 (12 → 1,2); EP9B `HR Track 14 LOD_S` W45 (14 → 1,4).
- **La elevación del hilo (m) escrita en centímetros**: las del resto del maestro van de 0,2 a
  0,6 m. EP6 `HR Track 1 BBR-TUN` y `HR Track 2 BBR-TUN` (Z53, Z55, AA57 y AA59: 40, 20, 20 y
  40 → 0,40, 0,20, 0,20 y 0,40), `HR Track 5 BBR-HER` (Z6, Z8, AA10 y AA12: 45, 25, 25 y 45 →
  0,45, 0,25, 0,25 y 0,45) y EP11B `HR Track 5` Z13 (100 → 1,00).

Lo que **no** se ha tocado, porque no hay un número que recuperar: `MPW` en la elevación de
EP5 `HR Track 4 NET` (Z23 y Z27) y el `.` de EP6 `HR Track 1 HER-TSA` Z162. Siguen en
`DESCARTADOS` como «no es un numero» y la ménsula entra sin esa medida.

## Códigos en la columna de otro catálogo

`NO_RECONOCIDO` del maestro de perfiles traía 22 valores en 40 celdas de poste, y casi todos eran
un código bueno escrito en la columna de al lado. Se han corregido en los workbooks, que es donde
estaba el error (`code_reassignment` de `aliases.yml` los mantiene fuera del catálogo equivocado,
para que no vuelvan a colarse):

| Lo que había | Dónde | Lo que queda |
|---|---|---|
| `AnRW`, `AnRW2`, `AnRW/Tunnel`, `AnFW` e `IO` en `Sectionning` | 19 postes de EP5, EP6, EP7, EP9A, EP9B y EP14A | En `Anchorage`, que es su catálogo (la leyenda los declara anclajes; `IO` es *Insulated Overlap*). Lo demás de la celda se queda en `Sectionning` (`S/A IO S/A` → `S/A` + `IO`) |
| `S/A A/S AnRW1 AnRW2` en `Sectionning` | EP11B `20-6.16` | `S/A A/S`: `AnRW2` ya estaba en `Anchorage`, y `AnRW1` no existe |
| `AnMP T A/S-Diag` | EP11B `17-1.20`, en túnel | `AnMP/Tunnel A/S-Diag` |
| `POLE TRACK 14S` en `Sectionning` | EP9B, siete postes de `HR Track 13 LOD_S` | Vacío: es una anotación, no un código |
| `FS/PP2`, `FS1` y `SECT-I` en `Supports` | EP4 `59-1.15A` y `59-1.15B`, EP7 `11-INT.01` y `11-INT.02` | En `Sectioning Feeding`, como `FS/PP-2`, `FS-1` y `SECT-I` |
| `B7` en `Supports` | EP4 `45-2.22` | En `Portals`: es un semipórtico |
| `TRACK 5` en `Anchorage` | EP6 `82-4.11` | Vacío: dice la vía, no un anclaje |
| `RW2` y `RW2T-C` en `Return Support`, que admite uno | EP6 `13-2.14` | `RW2T-C` |
| `PHQ-1150` en `Sectioning Feeding` | EP6 `88-4.14` | Vacío: es su brazo, que ya está en `Arm Type` |
| `FP` en `Sectioning Feeding` | EP9A `9-1.07`, el poste de las alimentaciones HSA-FP | `FS-1`, la función de sus seccionadores |
| `MP-ISusp` en `Portals` | EP9B `110-2.26`, que ya lleva `S1` en `Supports` | Vacío |

Dos de esas celdas tienen una copia por fórmula en otra hoja (`HR Track 1 RIS-HER` copia `82-4.11`
de `HR Track 4 HER`, y `HR Track 4 THA-HOLON` copia `96-5.16` de `HR Track 5 THA-HOLON`). Como el
generador lee lo que la fórmula guardó la última vez, el valor guardado de esas copias se ha puesto
también al día.

## Generar

```bash
pip install openpyxl pyyaml
python3 data/tools/build_profile_master.py
```

Como el de LOVs, **termina con código distinto de cero si encuentra algo que no sabe
mapear**: una hoja sin declarar o una cabecera desconocida van a `NO_RECONOCIDO`.

## Las hojas

| Hoja | Contenido |
|---|---|
| `LEEME` | La explicación de las columnas, dentro del propio Excel |
| `EPS` / `STATIONS` / `TRACKS` | Lo declarado en `topology.yml`, ya resuelto |
| `PROFILES` | Una fila por perfil: identificador, KP, las 9 LOV (con `ASSEMBLY_CONFIGURATION` desde `V21`, que solo trae RUBI), los 4 campos técnicos y, desde `V36`, `LATITUDE` y `LONGITUDE` (que solo trae RUBI: «Las coordenadas de los postes») |
| `CANTILEVERS` | Una fila por ménsula, con su `SLOT` (1..3) y el brazo ya partido en tipo y longitud |
| `DISCONNECTORS` / `SECTION_INSULATORS` / `SECTION_INSULATOR_SWITCHES` | El seccionamiento, copiado del libro de revisión del plano ya revisado (`data/sectioning-review.xlsx`, ver «El seccionamiento desde el plano DXF»). Sin ese fichero, cabeceras y **ninguna fila** |
| `NO_MAPEADO` | Columnas reales del origen que hoy no tienen campo en el dominio |
| `DESCARTADOS` | Todo lo rechazado, con motivo y celda de origen |
| `NO_RECONOCIDO` | Lo que no se supo mapear. **Si tiene filas, el maestro está incompleto** |

`ENABLED` (`SI`/`NO`) decide si la fila se carga; `REVISAR` resalta lo que necesita ojo
humano.

### La hoja de seccionadores

`DISCONNECTORS` identifica cada seccionador por `EP + NOMBRE`, su clave natural. No lleva la
estación, al contrario que el aislador, porque la de un seccionador es opcional: dos filas con el mismo
nombre en el mismo EP salen en el informe, y cambiar en la hoja la estación de uno ya cargado lo
modifica en vez de dar de alta otro. El resto de columnas:

- **`ESTACION`**: la del EP, o **`SIN ESTACION`** (con tilde o sin ella) si no es de ninguna: uno en
  plena vía, en una zona neutra o en una subestación. Se escribe porque en blanco sería un olvido, y
  la fila sale en el informe. Sin estación y sin poste, su `VIA` es lo único que lo sitúa, y una que
  no está entre las del paquete también sale en el informe.

- **`PROFILE_ID` y `VIA`**: el poste del que cuelga y la vía que maniobra. Lo normal es que sea la
  del poste, y ahí lo busca primero el importador, entre los perfiles de la hoja `PROFILES`. En un
  haz de vías (talleres, cocheras) un seccionador cuelga a veces del poste de una vía y maniobra
  otra, o une dos que no son la del poste: entonces `VIA` es la que maniobra (y `VIA_CONECTADA` la
  otra, si une dos), el poste se busca en todo su EP y la vía se guarda como suya, que es la que
  aísla. Una `VIA` así que no está entre las del paquete sale en el informe; con `VIA` vacía, su vía
  es la del poste. Un poste admite **varios** seccionadores (`V29`: casi siempre uno, a veces dos,
  en una zona neutra o en un haz de vías): cada uno es su fila, con el mismo `PROFILE_ID`. Lo que
  sale en el informe es un poste que en la base ya lleva un seccionador que **no está en la hoja**,
  con su nombre: casi siempre es uno renombrado en la hoja, que para el importador es otro, y sin
  ese aviso quedarían los dos. Sin
  `PROFILE_ID`, el seccionador no está en un poste (los de los pórticos de subestación, los de puesta
  a tierra) y `VIA` es la suya; una vía que no existe se queda vacía, como la de un aislador.
- **`KP_POSTE`**: el KP del poste, en metros. Una vía de dos tramos concatenados (EP9A) repite el
  `PROFILE_ID` dentro de la misma vía, y un poste de enlace está en las dos vías que se cruzan: ahí
  es lo único que distingue un poste del otro; con un solo poste con ese `PROFILE_ID` no se mira.
  Un poste de enlace en el mismo KP en dos vías, con una `VIA` que no es ninguna de las dos, sale en
  el informe: no se elige al azar de cuál cuelga. El libro de revisión lo rellena con el del poste
  que propone.
- **`KP`**: el del propio seccionador, en metros, **solo sin poste** (`V26`); con poste, el KP es el
  del perfil, y una fila con los dos sale en el informe.
- **`VIA_CONECTADA`**: la otra vía de uno que pone dos en paralelo (`Disc/PP`, `LoadB/PP`; `V27`),
  con poste o sin él, y vacía en los demás. Se busca por nombre entre las vías de su paquete, como
  la del aislador. Al contrario que `VIA` sin poste, una que no existe **no** se queda vacía en
  silencio: la fila sale en el informe, y lo mismo si es su propia vía (`VIA`, o la del poste con
  `VIA` vacía). Con el poste en otra vía, la del poste sí puede ser la conectada.
- **`ON_LOAD`** (`SI`/`NO`, obligatorio), **`NORMALLY_OPEN`** (`SI` = normalmente abierto, `NO` =
  cerrado, vacío = sin dato) y **`DRIVE_TYPE`** (`MOTOR`, `MANUAL` o vacío). Un valor que no es
  ninguno de esos no se adivina: la fila sale en el informe con su columna.
- **`DISCONNECTOR_FUNCTION`**: el código del catálogo `DisconnectorFunction`. Obligatorio, y
  tiene que existir habilitado.

Como en el resto de hojas, `ENABLED` decide si la fila se carga. La hoja es **opcional al leer**,
pero si está, sus columnas `PROFILE_ID` y `VIA` tienen que estar aunque la celda vaya vacía: sin
ellas, todos los seccionadores se cargarían sin poste sin una sola queja.

### Las dos hojas del aislador de sección

Salen del libro de revisión del plano (`data/sectioning-review.xlsx`, ver «El seccionamiento desde el
plano DXF»), y vacías sin él.

`SECTION_INSULATORS` identifica cada aislador por `EP + ESTACION + NOMBRE`, que es su clave
natural. `TIPO_INSTALACION` es `TRACK_CONNECTION` (el aislador separa las catenarias de **dos**
vías que conectan por una aguja, lo normal) o `IN_TRACK` (está en medio de una sola vía, y
entonces `VIA_CONECTADA` va vacía). Vacío también vale: el dominio no lo exige.

`SECTION_INSULATOR_SWITCHES` lleva una fila por aguja, colgada de su aislador repitiendo esos
tres valores en `AISLADOR`. En el libro de revisión no se escribe aparte: las agujas van en la fila
de su aislador y el generador saca de ahí estas filas. El `CODIGO` es el del plano —`W` y un número: `W31`, `W110`; las cuatro de RUBI llevan uno inventado, del bloque `W9001` en adelante (ver «Los aisladores de sección de RUBI»)— y no
puede repetirse dentro del mismo aislador, que es por donde se reconoce la aguja al reimportar:
así conserva su id y su histórico de auditoría aunque cambie de orden o aparezca una nueva en
medio.

Dos columnas tienen una convención que conviene no equivocar:

- **`KP` va en metros**, como el del perfil. El plano escribe `110+176` y eso son `110176`.
- **`TANGENTE` es sólo el denominador**: `9` para una aguja `1:9`, `12` para `1:12`. El numerador
  siempre es 1, así que no se escribe. Se guarda el número y no el texto para poder ordenar y
  comparar: un `1:12` es más tendido que un `1:9`, cosa que con el texto no se ve.
- **`ENABLED` en una aguja NO decide si la fila se carga**, al revés que en el resto de hojas. Una
  aguja con `NO` se importa **deshabilitada**: conserva su id y su histórico, viaja en el evento
  como `"enabled": false` y el parte de turno de `mto-maintenance` la escribe
  `W31 1:9 (out of service)`. Una aguja fuera de servicio sigue estando en el plano y el equipo
  necesita verla marcada, no que desaparezca. **Lo que borra una aguja es quitar su fila de la
  hoja**, no ponerle `NO`.

Las dos hojas son **opcionales al leer**: un maestro generado antes de `V23` no las trae y se
importa igual.

## Las tres trampas del origen

1. **Las columnas se resuelven por nombre, nunca por índice.** Las 179 hojas escriben
   las mismas ~36 columnas lógicas de 66 formas distintas, y `EP6 / HR Track 1 HER` no
   tiene columna `Sectionning`: todo lo posterior queda desplazado una posición. Leer
   por índice corrompería esa hoja **en silencio**.
2. **El vano vive en la fila intermedia.** Las filas alternan perfil / fila intermedia,
   y el `Span` está en la segunda: 11.475 de los 11.490 valores. Es el vano **hasta el
   perfil siguiente**, y por eso `Profile.span` significa eso.
3. **`'0'` es el marcador de hueco**, en todas las columnas, incluida la del
   identificador del perfil. Tratarlo como un valor metería ~320 perfiles fantasma y
   miles de medidas de cero inventadas.

Más casos de la columna del perfil y de la del KP:

- **El KP escrito como texto con la kilometración** (`30+719`) son 30719 m (`track_kp`, con la
  misma lectura que el sinóptico). Así lo escribe EP11B en `30-1.16b`, `30-1.23b`, `30-2.16b` y
  `30-2.23B`, que hasta ahora salían sin KP y no se cargaban; los seccionadores HRL-NS1 y HRL-NS2
  cuelgan de los dos primeros.
- **Las notas de la leyenda no son perfiles** (`is_legend_note`). Bajo los datos, las hojas de
  EP9A llevan la leyenda de colores con sus notas en la columna del perfil («Possible Signalling
  Interface Detected», «Not For Construction»…). Salían como perfiles deshabilitados sin KP; ahora
  van a `DESCARTADOS` como «nota de la leyenda». Son una **lista cerrada**, `LEGEND_NOTES`, con
  las cinco que hay (63 celdas en 16 hojas de EP9A): «Special and particular solution to be
  applied», «Sorted out by reducing gauge up to 2.90m», «Possible Signalling Interface Detected»,
  «Sorted out by using "L"foundation» y «Not For Construction», sin distinguir mayúsculas ni
  espacios de más. Antes era una regla por la forma del texto (tres palabras o más y la primera de
  letras), y con ella un poste de verdad llamado `PROFILE 2 BIS` se habría descartado como nota;
  `PROFILE 2` (un poste por numerar) se salvaba solo por tener dos palabras. Una nota nueva que no
  esté en la lista no se pierde: sale como un perfil sin KP, desactivado y con `REVISAR = SI`, y
  se añade a `LEGEND_NOTES`. El cambio no mueve nada en el maestro de hoy: regenerado, sale
  idéntico hoja a hoja.
- **El KP admite signo.** Los postes de antes del origen de la kilometración están en un KP
  negativo, y es su sitio: la cabecera de EP11A (`0-1.01` en −77,96, `0-1.02`, `0-2.01`, `0-2.02`,
  `0-1M.02`) y los dos primeros apoyos de Casa da Música en RUBI (−2,84). Hasta ahora salían sin KP
  y deshabilitados (`KP: negativo`); ahora entran, y la API los admite (`KpText`, el del perfil y
  el de un seccionador sin poste). El de un aislador, el de sus agujas y el de un punto de acceso
  siguen sin signo.
- **Un 0 en el KP del primer perfil de una vía es su origen** (`origin_kp`). El `0` es el
  marcador de hueco en todas las columnas, también en la del KP, pero `0-4M.02` de EP11A está
  justo en el origen de `HR Track 4 MOM`, y el KP de los siguientes sale de él (`=C6+G7`). Es el
  único perfil de los workbooks con un 0 escrito en el KP, así que la excepción es solo esa
  posición: en cualquier otra fila, un 0 sigue siendo un hueco.
- **Un perfil sin KP entre dos que lo tienen toma la media de los dos, y sale desactivado**
  (`supposed_kps`). Es el poste `Bis`, que se mete entre dos que ya estaban y la hoja deja sin
  KP: `25-1.01Bis` de EP11B sale en el 25055, entre `25-1.01` (25026) y `25-1.02` (25084). Solo
  con la celda **vacía** (un KP que no es un número sigue siendo un error) y solo con los **dos**
  vecinos inmediatos con KP: una racha sin KP no se reparte, porque de ella solo se sabe dónde
  empieza y dónde acaba (`PROFILE 2` a `PROFILE 12` de EP9B siguen sin KP). Con los vecinos a más
  de 300 m no son dos postes seguidos sino un tramo que reinicia la kilometración, y no se supone
  nada. Hoy son 17: los 16 `Bis` de EP9A y EP11B y `84-T.17` de EP6. Ver «Los postes con el KP
  supuesto» más abajo.
- **Una anotación de KP no es un perfil** (`is_kp_note`). EP11B escribe `T1:27+130` en la fila de
  debajo de `27-1.03`, que está justo en el 27130: es la vía y el KP de ese poste apuntados al lado.
  Va a `DESCARTADOS` como «nota de KP»; leída como perfil, la regla de arriba le daba la media de
  sus vecinos e inventaba un mástil en el 27152,5.

## Los postes con el KP supuesto

**Un poste con el KP supuesto sale desactivado, y no se carga hasta tener su KP real.** Sale en
el maestro con el KP de la media, en su sitio de la vía (`ORDEN`), con **`ENABLED = NO`** y
`REVISAR = SI`, y en
`DESCARTADOS` con el motivo «KP supuesto: media de los perfiles contiguos; desactivado hasta
tener su KP real» y sus dos vecinos: se ve y se revisa, pero el importador se lo salta.

El motivo es la clave natural con la que el importador casa un perfil, `(vía, profileId, kp)`.
Cargado activo con un KP inventado, el día que el origen trajera el de verdad el reimport no lo
encontraría por esa clave: daría de alta **otro** perfil y el del KP supuesto se quedaría al
lado, activo, sin que nada lo señalara.

Sus hijos siguen el criterio de cualquier perfil con `ENABLED = NO`, sin regla propia:

- **Ménsulas y brazos**: salen también con `ENABLED = NO` y `REVISAR = SI`. El importador solo
  escribe las ménsulas del perfil que está cargando, así que no pueden decir que son cargables.
  De los 17 solo `84-T.17` lleva una.
- **Seccionadores**: no se tocan (los decide quien revisa el libro del plano). Uno que nombrara
  uno de estos postes saldría en el informe de la importación, «su poste … no se ha podido
  cargar», como con cualquier poste desactivado. Hoy ninguno cuelga de ellos.

Las cifras del maestro, con los 17:

| | Antes | Ahora |
|---|---|---|
| Perfiles (`PROFILES`) | 12.863 | 12.863 |
| con `ENABLED = SI` | 12.837 | 12.820 |
| con `ENABLED = NO` | 26 | 43 |
| con `REVISAR = SI` | 44 | 44 |
| Ménsulas (`CANTILEVERS`) | 15.621 | 15.621 |
| con `ENABLED = SI` | 15.620 | 15.619 |
| con `REVISAR = SI` | 878 | 879 |

Los 43 desactivados son 24 sin KP, 2 que repiten identificador y KP en su vía (`78-1.17` de EP5
y `8-1.12` de EP9A) y los 17 del KP supuesto. (Desde la revisión 10 del caderno de RUBI el maestro
tiene 12.900 perfiles y 61 desactivados: los mismos 43 y los 18 apoyos de su zona 3713 que llegan
sin KP.) `REVISAR = SI` no cambia en los perfiles porque
los 17 ya salían señalados; el que queda con `ENABLED = SI` y `REVISAR = SI` es `3713CCA09` de
RUBI.

**Cuando llegue el KP real**: se escribe en la celda del KP de ese poste en su workbook
(`data/workbook/`, la fila que dice `DESCARTADOS`) y se regenera el maestro. El poste deja de ser
supuesto: entra con `ENABLED = SI`, sin `REVISAR` y sin línea en `DESCARTADOS`, y la carga lo da
de alta con su clave definitiva. No hay que poner `ENABLED = SI` a mano en el maestro: la
siguiente regeneración se lo llevaría, y con el KP supuesto es justo lo que no se quiere cargar.

**Si ya se cargaron** (un maestro generado entre el `73b615d` y este cambio los traía con
`ENABLED = SI`): reimportar el maestro nuevo **no los quita ni los desactiva**. El importador se
salta la fila de un perfil con `ENABLED = NO` (la cuenta en `omitidos`) sin buscarlo en la base
ni escribir nada: `ENABLED` decide si la fila se carga, y el importador no borra nunca lo que la
hoja deja de traer. Tampoco hay a qué estado pasarlo: un perfil no tiene `enabled` propio (el
`enabled` de su evento es el de su vía), así que «desactivado» en el maestro quiere decir «no se
carga», y en la base un perfil o está o está borrado. Esos 17 perfiles (y la ménsula de
`84-T.17`) hay que borrarlos a mano, y **antes** de cargar su KP real, o quedarán los dos:

```sql
-- Candidatos: los 'Bis' y 84-T.17 que la base tiene vivos.
SELECT p.id, t.name AS via, p.profile_id, p.kilometric_point
  FROM profile p JOIN track t ON t.id = p.track_id
 WHERE p.deleted = false
   AND (upper(p.profile_id) LIKE '%BIS' OR p.profile_id = '84-T.17');
```

De esa lista solo valen los que están en el KP supuesto que dice `DESCARTADOS` (el número tras
la flecha: `25-1.01Bis -> 25055.000`): hay otros `Bis` con su KP del origen, que están bien. Se
borran por la API, que es lo que publica su `DELETED` y deja su revisión
(`DELETE /profiles/{id}`, borrado lógico; ver `README_API.md`). El `DELETE` directo no toca lo
que cuelga, así que la ménsula de `84-T.17` se borra antes con `DELETE /cantilevers/{id}`. Un
`UPDATE` directo en la base no avisaría a `mto-maintenance`, que los tiene como activos.

## El brazo viene con la longitud dentro

La columna `Arm Type` trae tipo y longitud juntos (`PH-1150`, `BTC-1651`) pero el
catálogo `SteadyArmType` solo tiene el tipo base. La regla es «sufijo numérico =
longitud», y necesita la lista `steady_arm_types` de `aliases.yml` porque `PH-C` y
`PH-Q` son tipos que **también** llevan guion.

De las 14.653 ménsulas del maestro: 4.087 traen tipo y longitud, 5.838 solo el tipo y
4.728 no traen brazo. **Que falte la longitud no es un error**: no se conoce, y por eso
`steady_arm.length` es opcional.

## El ángulo del brazo lo calcula una macro

La columna `Arm Angle` es una fórmula, `=+ab($T$14,$T$12,$T$16,$G$13,$G$15, 1*$F$14,1200)`, y
`ab` es una función de la macro de cada `.xlsm`, la misma en los once:

```vba
Function ab(d, d1, d2, vano1, vano2, R, T)
    If (R = 0) Then R = 1000000000
    Pi = 3.1416 : dp1 = 3
    fb = T * ((d - d1) / 100 / vano1 + (d - d2) / 100 / vano2 + (vano1 + vano2) / 2 / R)
    ab = (Atn((0.818 + 1.067 * dp1) / fb)) * 180 / Pi
End Function
```

El generador no recalcula: lee lo que el libro guardó. Si el libro se recalcula con las macros
desactivadas, `ab` no existe y lo guardado es `#NAME?`. Así llegaron las dos hojas SOUTH de EP7
(`INT SOUTH (4(6)-1)`, 254 celdas, y `EXT SOUTH (3(4)-2)`, 21), y esas 275 ménsulas entraban sin
ángulo.

`tools/arm_angle.py` es la macro en Python, con `Pi = 3.1416` y la aritmética de VBA (una celda
vacía vale 0; un texto, aunque sea `inf`, es un error):

```bash
python3 data/tools/arm_angle.py check data/workbook          # el port contra lo que guardó Excel
python3 data/tools/arm_angle.py fill data/workbook/EP7.xlsm  # escribe lo que falta
```

`check` lo compara con las **9.453** celdas que Excel sí calculó, y coinciden todas (la mayor
diferencia es de 1,4·10⁻¹⁴, ruido de coma flotante); donde Excel guardó `#VALUE!` el port también
falla. `fill` escribe el resultado solo en las celdas `ab()` que guardan `#NAME?`, en su valor
guardado: la fórmula, la macro y el resto del libro quedan como estaban, y abrirlo en Excel con
las macros da lo mismo. Con él se escribieron los 275 de EP7.

Lo que la macro no puede calcular se queda sin ángulo, como en Excel (`#VALUE!`), y en
`DESCARTADOS` como «ARM_ANGLE: no es un numero»: un argumento `#REF!` (la fórmula apunta a una
fila borrada), un vano o una desviación vacíos de los que divide, o un texto (`R95 = 'inf'` en
EP9A). Las otras dos funciones de la macro que guardan `#NAME?` en EP7 (`FL_1` y `FL_2`, en la
columna AQ) no van al maestro y no se tocan.

## Qué se importa y qué no

De las ~36 columnas del origen, 17 tienen campo en el dominio. Las demás —`Survey`,
`Other KP`, `Theorical/Current Cant`, `Track Layout`, `Anchorage KP`, `Track KP`,
`Soil Found`, `Terrain Geometry`, `Depth Pole/Anchor F.` y `Approved by`— se conservan en
`NO_MAPEADO` con su EP, vía, perfil y fila de origen. No se importan, pero tampoco se
pierden: ampliar el modelo más adelante es un cambio de esquema y un mapper, no volver a
analizar 60 MB de Excel.

**`Supports` salió de esa lista en `V20`.** Dice qué pieza sujeta la catenaria en el poste
—`S1`, `S2`, `S1/B7`, `OCR SUPPORT`— y su catálogo, `SupportType`, existía desde `V1` y se
rellenaba desde los workbooks, pero **nadie apuntaba a él**: la columna se recogía en
`NO_MAPEADO` y se quedaba ahí. Lo incoherente no era que faltase el campo, sino que el dato
**ya decidía lo que se carga sin quedar guardado**: el generador lee
`Supports = OCR SUPPORT` para deducir que la ménsula de ese hueco es de catenaria rígida.
Se usaba la pista y se tiraba la fuente.

Es `@ManyToOne` y no una N:M como el seccionamiento o el anclaje, y no por comodidad: en
las 2.038 celdas medidas **no hay ninguna con dos códigos**. Donde el origen escribe varios
valores en una celda, el modelo lleva tabla de unión; aquí no los escribe. El maestro trae
**2.965 perfiles con tipo de soporte**, de los cuales **2.964 son cargables** —el que falta,
`84-T.17` de EP6, va `ENABLED=NO` por su KP supuesto, no por el soporte—.

Al pasar la columna por el catálogo salieron 13 grafías que nadie había revisado, porque hasta
`V20` esa columna no se comprobaba contra nada. **Nueve describían un soporte** y se aceptan en
`track_accepted` (`SF-2PR` 27 celdas, `Beam Support` 10, `MW/CW-ISusp` 7, `S1-CLAMP` 6, `S3T` 4,
`S2-R` 4, `MP-ISusp` 4, `MW-ISusp` 3, `S1(Diag)` 1). **Las otras cuatro no son soportes**: `SECT-I`,
`FS1` y `FS/PP2` son aparatos de `Sectioning Feeding`, y `B7` es un semipórtico de `Portal`; las
cuatro son celdas escritas en la columna equivocada y se arreglan en el workbook. El soporte que va
sobre ese semipórtico ya tiene código propio, `S1/B7`, con 119 usos.

Tres de las nueve llegaban con la mayúscula bailando (`MP-Isusp`, `MW-Isusp`, `MW/CW-Isusp`). Van a
`code_canonical` junto a las variantes que ya estaban: si no, el catálogo guardaría la grafía que
llegase primero y `findByCode` distingue mayúsculas.

## Probar

```bash
python3 -m unittest discover -s data/tools/tests -v
```

Las pruebas de mecanismo construyen las hojas en memoria, sin abrir ningún workbook.
Las dos últimas clases contrastan los maestros ya generados y se saltan solas si no
están.

---

# El formato sinóptico (RUBI)

`RUBI.xlsx` es el **Caderno de Montagem** de la Linha Rubi de Metro do Porto (Casa da Música –
Santo Ovídio), hoy en su **revisión 10**: catenaria **rígida** en túnel, **flexible** en viaducto y
**de ménsula** (tranviaria) en los extremos. No se parece a los workbooks ferroviarios: trae cada
vía general en su hoja (`VIA 1`, `VIA 2`) y las dos juntas en la hoja `Sinóptico`, **una tabla con
las dos vías lado a lado**, cada campo en una columna por vía (`Maciços V1` / `Maciços V2`), con las
cabeceras en portugués y en español y con conceptos propios (`Tipologia`, `Consolas`, `Maciços`,
`Configuraciones`). Hasta la revisión 9 el `Sinóptico` traía las dos vías en espejo, con una banda
central sin cabecera: ese formato ya no existe en el repositorio, y el lector tampoco lo lee.

Lo lee `tools/synoptic.py`, que usan **los dos generadores** —el catálogo se cosecha con él y los
perfiles se generan con él—, igual que `workbook_common.py`: si el catálogo y las referencias de
los perfiles leyeran la hoja de dos maneras, discreparían sin que nadie lo notase. Se activa con
`format: synoptic` en `topology.yml`; un EP sin `format` sigue exactamente el camino de las hojas
`HR Track`.

```yaml
  RUBI:
    file: RUBI.xlsx
    format: synoptic
    name: "EP RUBI Casa da Musica - Santo Ovidio"
    stations: [Casa da Música, Campo Alegre, Arrábida, Candal, Rotunda, Devesas, Soares dos Reis, Santo Ovídio]
    tracks:
      - sheet: "VIA 1"           # la hoja que manda
        block: "VIA 1"           # la vía dentro de la hoja
        complement: {sheet: "Sinóptico", block: "VIA 1"}   # la que pone lo que la otra no trae
        name: "TRACK 1"
        stations: [Casa da Música, ..., Santo Ovídio]   # las dos vías recorren la línea entera
      - sheet: "Bret. 6+225"
        block: "VIA 1"
        name: "BRETELLE 6+225 TRACK 1"
        station: Santo Ovídio
```

Todo lo específico del formato vive en la sección `synoptic` de `aliases.yml`. Las reglas de la
casa se conservan: columnas por nombre y no por índice, nada se descarta en silencio, y el maestro
escribe la grafía del catálogo.

## Las hojas del workbook

Cada hoja de un workbook sinóptico se declara: como la hoja de una vía, como el `complement` de
otra, o con `skip` y su motivo. Una sin declarar va a `NO_RECONOCIDO` (`hoja sinoptico sin
declarar`).

- **`VIA 1` y `VIA 2`**: una vía general por hoja. **Son las que mandan** (decisión del
  responsable del dato): `TRACK 1` y `TRACK 2` salen de ellas.
- **`Sinóptico`**: las dos vías generales juntas. **Completa** a las hojas de vía con lo que no
  traen (ver «Mandan las hojas de vía»); no es una vía por sí mismo.
- **`Bret. 6+225`**: la bretelle (el escape doble) de antes de Santo Ovídio. Sus apoyos no están
  en el `Sinóptico`, así que entra como **dos vías más del paquete**, `BRETELLE 6+225 TRACK 1` y
  `BRETELLE 6+225 TRACK 2`, una por columna de la hoja, con sus apoyos y su KP (el de la vía general
  de su lado). No se meten en las vías generales porque romperían su cadena de vanos: `3711CCA121`
  (6212,71) caería entre `3711CCA119` y `3711CCA121_`, que están a un vano. Los identificadores se
  importan literales: el `_` es como el origen distingue los que se llaman igual en las dos tablas
  (`3711CCA121_` es el de la vía general; `3711CCA119_` y `3711CCA135_` son los extremos de la
  bretelle, junto a los apoyos `3711CCA119` —en su mismo KP— y `3711CCA135` de la vía general, y
  no traen ni tipo de poste ni altura).

## Mandan las hojas de vía

Las dos vías generales están dos veces en el workbook, y las dos lecturas no dicen lo mismo. La
regla es del responsable del dato: **mandan las hojas `VIA 1` y `VIA 2`; lo que no traigan se coge
del `Sinóptico`** (`complement` en `topology.yml`, `merge_records` en `synoptic.py`).

- **Una columna que la hoja de vía tiene, manda celda a celda, vacía incluida.** El KP, el vano, la
  función, el poste, el maciço, las ménsulas, el seccionamiento y los equipos salen de la hoja de
  vía aunque el `Sinóptico` diga otra cosa o diga algo donde ella calla.
- **Lo que la hoja de vía no trae sale del `Sinóptico`**: `Configuraciones`
  (`ASSEMBLY_CONFIGURATION`) y las columnas sin campo que solo tiene él (`Activo`, `Troço`,
  `Terreno`, `Troço 2`, `Tipología`, `Lanço`, `SUBIDA FEEDER`, los feeders y las canalizaciones),
  que van a `NO_MAPEADO`. Al revés, la altura del hilo de contacto de la **segunda** ménsula solo
  está en las hojas de vía.
- **Los apoyos se casan** (`pair_records`) por nombre y KP; después por el KP solo, si en ese KP
  queda un único apoyo sin casar en cada hoja (la zona 3713 está renumerada en el `Sinóptico`: el
  nombre que entra es el de la hoja de vía); y al final por el nombre solo, si el KP es otro (el KP
  que entra es el de la hoja de vía). Casar primero por nombre emparejaría, en la zona renumerada,
  apoyos distintos.
- **Un apoyo que solo está en el `Sinóptico` entra de él**, detrás del último apoyo casado que lo
  precede allí: son los 18 de la zona 3713 que solo traen su código y `3713CCA016` de la vía 2.
  Uno que solo está en la hoja de vía entra sin lo que solo trae el `Sinóptico` (`3301CCA18`).
- **Nada de esto es silencioso.** `DESCARTADOS` lleva, con la hoja y la fila del apoyo: `apoyo
  casado con Sinóptico por su KP` (5) o `por su nombre` (2), `apoyo que no esta en Sinóptico` (1),
  `apoyo que solo esta en Sinóptico` (19) y, por cada celda en la que las dos hojas discrepan,
  `manda la hoja de la via: Sinóptico dice otra cosa`, con el campo, los dos valores y la fila del
  `Sinóptico` (93: 60 son la altura de la segunda ménsula, que él no tiene). Los hitos son los de la
  hoja de vía; los del `Sinóptico`, que son los mismos, no se repiten.

## Cómo se lee la hoja

- **La cabecera se localiza por contenido** (la fila que trae la columna del apoyo, `SUPORTE`): es
  la fila 1 en el `Sinóptico` y la 4 en las hojas de vía y en la bretelle.
- **La vía de cada columna la dice su cabecera.** Las marcas de cada vía se declaran en
  `synoptic.blocks` (` V1`, `(via 1)`, `via 1`…), y lo que queda al quitarlas es el nombre de la
  columna, que se busca en `synoptic.columns`: `Maciços V1` es `maciços` de la vía 1 y
  `P.K. (via 2)`, `p.k.` de la vía 2. Una cabecera desconocida va a `NO_RECONOCIDO`. Tres casos
  aparte:
  - **La cabecera repetida sin marca** (`Vão (m)`, `Lanço`, `Medição (m)`, dos veces cada una) se
    reparte **por posición**: la primera es de la primera vía declarada. Es la única lectura por
    posición, y solo vale si la cabecera está exactamente una vez por vía; si no, va a
    `NO_RECONOCIDO` (`cabecera sinoptico que no dice su via`).
  - **La subcabecera** de la bretelle: la fila de debajo de la cabecera trae solo `VIA 1` / `VIA 2`,
    una por columna, y la cabecera de arriba vale para sus dos columnas. Manda la subcabecera: su
    `P.K. (vía 2)` es el KP de las dos.
  - **`SUPORTE V2` está dos veces** (columnas A e Y), con lo mismo: se lee la primera con dato. La
    A lleva además las notas del pie.
  - **Una hoja de una sola vía** (`VIA 1`, `VIA 2`): su cabecera del apoyo no lleva marca
    (`SUPORTE` a secas) y no hay subcabecera, así que la hoja entera es de la vía que declara
    `topology.yml`. La marca que lleve alguna cabecera no reparte nada: la hoja `VIA 2` rotula
    `P.K. Abs.vía 1`.
- **La segunda ménsula.** En el `Sinóptico` tiene sus columnas: `Consolas 2` y
  `Desalinhamentos2 (cm)` se declaran con `slot: 2`, y `Equipamentos associados 2` es una columna
  más del mismo campo multivalor; no hay una segunda `Alt. FC (m)`. En las hojas de vía no tiene
  cabecera: va en la **columna gemela**, la columna sin cabecera pegada a la derecha de `Consolas`,
  `Alt. FC (m)`, `Desalinhamentos` y `Equipamentos associados` (`synoptic.twins`). Es la única
  columna sin cabecera que se lee como un campo, y solo esa: la siguiente ya no lo es.
- **Lo que no se lee está declarado**, no escondido en el código:
  - `synoptic.ignored_patterns`: toda cabecera que lleve **`(traçado Jul.2026)`** se ignora entera
    —ni se importa, ni va a `NO_MAPEADO`, ni a `NO_RECONOCIDO`—, por decisión del responsable del
    dato: es la comparación con el trazado de julio de 2026, no el caderno. (Una de ellas,
    `Tipologia (traçado Jul.2026)`, está además mal rotulada: trae la función del apoyo.)
  - `synoptic.ignored`: las tablas pegadas a la derecha que no hablan de los apoyos (la
    verificación de ocupación de tubos y la lista de planos de referencia).
  - Una columna cuya cabecera es solo la marca de vía (`VIA 2`, `VIA 1`: B y W) es relleno.
- **Una columna sin cabecera** es la continuación de la que tiene a su izquierda (una celda de
  cabecera combinada) cuando esa no tiene campo o no se lee: `Cabos feeder longitudinais V1` ocupa
  tres columnas. Detrás de un campo, si no es su gemela, lo que traiga se conserva en `NO_MAPEADO`
  con su letra (`sin cabecera AB`).
- **Las columnas que no son de una vía** (`synoptic.shared`: `Activo`, `Troço`, `Terreno`,
  `Troço 2`, la `Tipología` sin marca —`TIPO R` / `TIPO D e E`, que **no** es la función del
  apoyo—, y las columnas con un `1` por cabecera, que son lo que queda de la banda central) se
  conservan en `NO_MAPEADO` en las dos vías, una vez por apoyo aunque la fila intermedia las repita.
- **Las filas alternan apoyo / fila intermedia**, como en las hojas `HR Track`, y lo que trae la
  fila intermedia es del apoyo **anterior**: el vano (hasta el apoyo siguiente), el
  `Seccionamento` escrito entre los dos apoyos de un solape, la aguja (`PA30`) y el
  `Disp. Transic.` de una transición. El vano es el de la fila intermedia; el que cuatro apoyos por
  vía traen además en su propia fila (un `4` en `3503CCA01`, `35`, `37` y `133`) solo vale si la
  intermedia no trae ninguno.
- **Un texto sin KP en la columna del apoyo es un hito** si empieza como dice
  `synoptic.landmarks` (`Iníc. Est. Campo Alegre (00+966)`, `Fim Ponte`, `Cruzamento Rodoviário`,
  `Existente`): va a `DESCARTADOS` como `hito de trazado, no es un apoyo`. Se escribe **en la fila
  intermedia**, así que lo demás de su fila —el vano— sigue siendo del apoyo anterior. Las
  estaciones no se deducen de ahí: se declaran en `topology.yml`, como siempre.
- **Una fila con KP y sin apoyo** no es una fila intermedia: va a `DESCARTADOS` (`fila con KP y sin
  apoyo: no se suma al apoyo anterior`): un `-` donde iría el apoyo de la vía 1 en el 6+376,9 (en
  su hoja de vía y en el `Sinóptico`) y las dos filas de la bretelle que solo tienen apoyo en la
  vía 1 (`3711CCA125.BIS`, `3711CCA129.BIS`).
- **Los datos acaban en la primera fila sin nada de ninguna vía.** Cuentan todas las columnas de
  vía, también las que no se leen: los últimos apoyos de la zona 3713 solo traen su código. No
  cuentan las columnas que no son de una vía: una tabla de medición suelta ocupa justo esas filas.
  Debajo hay notas al pie, una de las cuales escribe un código y un KP donde iría un apoyo
  (`3703CCA36`, fila 955); salen en `DESCARTADOS` como `fila fuera del bloque de datos`, con su fila.
- **El KP es el P.K. de línea de cada vía** (`P.K. (via 1)` / `P.K. (via 2)`), en metros, y
  admite la kilometración con signo más (`1+118,8` son 1118,8 m; el signo de delante es el del
  KP entero: `-0+010` son −10 m y `-1+200`, −1200 m). El P.K. absoluto de la red (`P.K. Abs.`) se
  conserva en `NO_MAPEADO`. Los dos primeros apoyos de Casa da Música están en un KP negativo
  (−2,84), antes del origen, y entran con él: el KP admite signo, como en los demás EPs. Un apoyo
  sin KP entre dos que lo tienen toma la media y sale desactivado, como en una hoja HR Track (hoy,
  ninguno). **Los 18 últimos de la zona 3713** (`3713CCA17`…`33` y `3713CCA018`…`034`, pendiente
  de renumerar) no traen KP ni nada más: entran sin KP, con `ENABLED = NO` y `REVISAR = SI`.
- `Implantação (m)` es la distancia carril-poste, en metros: el campo `RAIL_POLE_DISTANCE` va en
  milímetros (`1,77` → `1770`).
- `Coord. X` y `Coord. Y` son las coordenadas del apoyo en el plano, y van a `LATITUDE` y `LONGITUDE`
  («Las coordenadas de los postes», justo debajo).

## Las coordenadas de los postes

Las hojas `VIA 1` y `VIA 2` (y el `Sinóptico`, con las mismas cifras) traen dónde está cada apoyo:
`Coord. X` y `Coord. Y`, en metros, en el sistema del plano de la obra, **ETRS89 / PT-TM06**
(EPSG:3763): la Mercator transversa de Portugal continental, sobre el elipsoide GRS80, con origen en
39° 40' 05,73" N, 8° 07' 59,19" O, factor de escala 1 y sin falso este ni falso norte (X crece al
este y Y al norte desde ese punto, así que en Oporto X es negativa y Y ronda los 165 km). El dominio
guarda grados decimales **WGS 84** (`profile.latitude` y `profile.longitude`, `V36`), que es lo que
pinta un mapa, así que el generador las convierte y el maestro las lleva en `LATITUDE` y `LONGITUDE`
de `PROFILES`, con seis decimales (unos once centímetros).

La conversión es `tools/geodesy.py`: la inversa de la Mercator transversa por las series de Krüger
(hasta n⁴), en Python puro, sin dependencias nuevas. ETRS89 y WGS 84 coinciden a menos de un metro en
Europa y no hay cambio de datum que hacer. Está contrastada con `pyproj` sobre 20.000 puntos de todo
Portugal continental (la diferencia mayor, 2 × 10⁻¹³ grados); `pyproj` no es una dependencia: cinco de
esos puntos están fijados como esperados en `test_build_profile_master.py`, con una tolerancia de
10⁻⁶ grados.

De los 970 perfiles de RUBI, **884 llevan coordenadas** (441 de la `TRACK 1` y 443 de la `TRACK 2`:
427 del libro y 16 del plano, abajo).
La vía 1 empieza en 41,158144 N, 8,629245 O (`3503CCA35`, a unos 300 m de la estación de Casa da
Música) y acaba en 41,114347 N, 8,606817 O (`3713CCA20`, a unos 160 m de la de Santo Ovídio); el salto
mayor entre dos apoyos seguidos con coordenadas es de 332 m. De los otros 86, seis traen una
coordenada que no sirve (abajo) y los demás no traen ninguna en el libro: entre ellos, los 18 de las
bretelles, cuyas hojas no tienen esas columnas.

**Una coordenada que no sitúa nada no se adivina.** Si la celda no es un número, si falta una de las
dos o si el punto cae fuera de Portugal continental (X entre −120 y 165 km, Y entre −305 y 280 km), el
perfil sale **sin coordenadas** y con `REVISAR = SI`, el motivo va a `DESCARTADOS` con su hoja, su fila
y lo que decía cada celda, y las dos celdas se conservan en `NO_MAPEADO`. El perfil se carga igual:
solo le falta el sitio en el mapa. Hoy son seis, todas con la `Coord. X` mal tecleada en el libro (el
`Sinóptico` repite el mismo valor, así que no hay de dónde corregirla):

| Hoja | Fila | Apoyo | `Coord. X` | Qué le pasa |
|---|---|---|---|---|
| `VIA 1` | 269 | `3600CCA39` | `-422138.62` | Una cifra de más: diez veces más al oeste que sus vecinos (−42.2xx) |
| `VIA 1` | 271 | `3600CCA41` | `-422142.13` | Lo mismo |
| `VIA 1` | 273 | `3600CCA43` | `-422147.29` | Lo mismo |
| `VIA 1` | 317 | `3701CCA03` | `-422163.05` | Lo mismo |
| `VIA 2` | 183 | `3504CCA02` | `-4198153` | Sin el punto decimal (−41981,53) |
| `VIA 2` | 735 | `3709CCA186` | `3709CCA186_` | El nombre de un apoyo en la columna de la coordenada |

Se corrigen en el libro, no aquí. Como en cualquier campo, manda la hoja de la vía sobre el
`Sinóptico`, y donde dicen otra cosa queda anotado en `DESCARTADOS` (hoy, tres celdas de dos apoyos,
con diferencias de centímetros a dos metros).

**Lo que el libro no trae y el plano sí se declara en `topology.yml`**, en `coordinates` de su vía:
cada apoyo con su pareja `[x, y]`, en los mismos metros PT-TM06 que las celdas, y el plano del que se
copió citado en el comentario. Solo rellena un hueco: si el libro ya dice algo de ese apoyo, o la vía
no lo tiene, el generador se para, en vez de decidir cuál manda. Hoy son los 16 apoyos de la `TRACK 2`
del `3703CCA36` al `3703CCA66`, entre Arrábida y Candal, que la hoja `VIA 2` y el `Sinóptico` dejan
vacíos: comparten sitio con el apoyo de la vía 1 de su mismo punto (el `3703CCA64` tiene en el plano
exactamente las coordenadas del `3703CCA63`, y los demás quedan a entre unos milímetros y dos
metros del suyo). Salen de la tabla de cada apoyo en la «Planta Geral do Traçado» de catenaria,
Arrábida - Candal (`P-PR-LH-3703-SC-DS-AYQ-111020` rev. 11 y `-111021` rev. 08). Contrastadas: los
otros 61 apoyos de esas dos hojas tienen en el plano la coordenada del libro (mediana, 8 cm; la mayor
diferencia, 1,35 m), y la distancia entre cada dos de los 16 seguidos es el vano del libro con 0,7 m
de diferencia como mucho.

Los once libros de los EP **no traen coordenadas**: sus perfiles salen con las dos columnas vacías.
Para el importador, una fila con las dos vacías no dice nada de las coordenadas: el perfil **conserva
las que tuviera** (las puestas a mano por la API no se pierden al reimportar el maestro). Con las dos
informadas, mandan las del maestro.

## Todo llega en inglés

El origen escribe en portugués y en español; **a la base de datos llega inglés**. La tabla
`synoptic.translations` es el único sitio que conoce las grafías del origen y las convierte, por
campo, en códigos del catálogo; `synoptic.descriptions` es la leyenda que el sinóptico no trae.
Los códigos nuevos son 84 y todos llegan como `ORIGEN=TRACK` —el sinóptico no tiene BOQ ni
`Legend`—, así que están aceptados en `track_accepted`, que es donde se versiona esa decisión.

| Columna del origen | Campo | Códigos |
|---|---|---|
| `Tipologia` (sistema de catenaria) | `SUPPORT_TYPE` | `Rígida` → `OCR SUPPORT` (el que ya usa EP6); `Funicular` → `FLEXIBLE`; `Consola` y `Cons. Simp.` → `SINGLE CANTILEVER`; `Cons. Dob.` → `DOUBLE CANTILEVER` |
| `Tipología` (función del apoyo) | `SECTIONING` | Sin códigos nuevos salvo `P80`: `S` → vacío (suspensión simple); `SE`/`S/E` → `S/A`; `A/S`; `PF` → `MP`; `E` → `A`; `Elev.` → `S/A`; `PA30`/`PA50`/`PA80` → `P30`/`P50`/`P80`. Multivalor: `S/E A/S` → `S/A\|A/S`; `S / PA30` (la bretelle) → `P30`. `Aislad.` (o `Isolad.`) es el aislador de sección y va a `SECTIONING_FEEDING` como `SECT-I`. `Anc` es una errata: vacío y anotado |
| `Seccionamento` | `SECTIONING` | `Seccionamento` → `OVERLAP`; `Transição Catenaria` → `TRANSITION`; `Cantón 396,4 m` es la longitud del cantón, sin campo → `NO_MAPEADO` |
| `Equipamentos associados` (y `… 2`) | `ANCHORAGE` / `SECTIONING_FEEDING` | Se reparte por código (`synoptic.routing`): `Ancoraem 1HC/2HC/coneção Sto Ov.` → `An1CW`, `An2CW`, `AnCONN`; `Caix. Secc. e Con.` → `SectConnBox`; `Caix. Imped.` → `ImpBox`; `Disp. Transic.` → `TransDev`; `Aislador 1HC/2HC` → `SECT-I-1CW`, `SECT-I-2CW` |
| `Consolas` (y `Consolas 2`) | `CANTILEVER_TYPE` | `Delta` → `DELTA`; `B. Fun.` → `FLEXIBLE ARM`; `C3- C.L.` → `C3-LONG` (long cantilever); `C3- C.C.` → `C3-SHORT` (short cantilever). Con `Desalinhamentos` → `STAGGER` (cm) y `Alt. FC` → `CW_HEIGHT` (m). Un apoyo `Rígida` con desalineamiento y sin consola recibe la ménsula `OCR` por el fallback existente (`cantilever_type_fallback.by_support`), igual que EP6, y sale `REVISAR=SI` |
| `Tipo de Suporte` | `POLE_TYPE` | 17 nuevos: los planos `C859-A/B`, `C860-A/B`, `C863-A/B`, los perfiles `HEA 220/240/280/280 G./300`, `HEM 320`, `IPE 120`, el tubo `Ø300/Ø180/e16`, `Parafil` y `Pendulo 140` tal cual, `Marquise` → `CANOPY` |
| `Maciços` | `FOUNDATION` (tipo `MTX`) | `M1`, `M2`, `M4`–`M7`; `Anc. Corrente` → `STANDARD ANCHOR`; `Anc. Ancoragem` → `ANCHORAGE ANCHOR`; `Anc. Ponte` → `BRIDGE ANCHOR`; `Anc. Sot.` → `UNDERGROUND ANCHOR`; `Anc. Suelo` → `GROUND ANCHOR`; `Anc. Pavi.` → `PAVEMENT ANCHOR`; `Poste parede` → `WALL POLE`; `Fixação Muro` (y `Fixaçao Muro`) → `WALL FIXING`. `MTX` es un `FoundationType` nuevo ("Metro pole foundation / fixing"): ninguna familia estructural describe estas fijaciones |
| `Configuraciones` | `ASSEMBLY_CONFIGURATION` | Catálogo **nuevo** (`V21`, `AssemblyConfiguration`, `profile.assembly_configuration_id`): 35 referencias de plano tal cual, `C.F.1`…`C.F.28` (catenaria flexible), `C.C.1`…`C.C.6` (catenaria de ménsula) y `C. Cut&cover` (el túnel en cut & cover), con la errata `C.C,2` → `C.C.2`. La revisión 10 trae `C.F.20`, `C.F.25`, `C.F.28` y `C. Cut&cover`, y deja de usar `C.F.20.B`. Los once EPs ferroviarios no traen la columna y la dejan vacía |
| `Lanço`, `Medição (m)`, `P.K. Abs.`, `Curve Radius (m)`, `L tubos consola`, `SUBIDA FEEDER`, `Cabos feeder longitudinais`, `Canalização`, `Caixa`, `Ocupação`, y las que no son de una vía | — | `NO_MAPEADO`, con EP, vía, apoyo y fila |

Los códigos del catálogo no pasan por ninguna migración: llegan a la base al importar
`lov-master.xlsx`, como los de cualquier workbook.

Dos cosas que conviene no confundir con el catálogo ferroviario: `M1`, `M2` y `M3` son
subcabeceras de las hojas `HR Track` (y por eso `is_noise` las tira allí), pero aquí son maciços
de verdad, así que el sinóptico usa su propio marcador de hueco (`is_hole`: vacío, `0`, `-` y
errores de fórmula). Y los identificadores de apoyo se importan **literales** (`3711CCA121_`,
`3709CCA181.Bis`, el `1-00.10` repetido en la vía 1, el `3301CCA18` de la hoja `VIA 2`): son
identificadores, no códigos de catálogo, y corregirlos es cosa del workbook.

## Los aisladores de sección de RUBI

El perfil solo sabe que un apoyo lleva un aislador (`SECT-I`, `SECT-I-1CW`, `SECT-I-2CW` en
`SECTIONING_FEEDING`). El aislador como entidad —con su vía, su vía conectada y su KP— no sale del
caderno, y RUBI no tiene plano DXF del que `build_sectioning_review.py` pueda proponerlo. Entran
como entra lo que no sale de un plano: **filas escritas a mano** en `SECTION_INSULATORS` de
`data/sectioning-review.xlsx` (sin `HANDLE`), con el porqué en `MOTIVO_REVISAR`. Se leyeron del
caderno y de la *Planta Geral do Traçado* de catenaria (un PDF que no está en el repositorio), y el
responsable del dato las revisó: son **ocho**, todas con `ENABLED = SI`.

| Dónde | Filas | Qué dice cada fuente | `REVISAR` |
|---|---|---|---|
| Escape del 1+139 (`3505CCA05`-`06`) | 1, `TRACK_CONNECTION` (`TRACK 1` con `TRACK 2`) | Los dos apoyos del pórtico llevan la tipología `Aislad.` en las hojas de vía; en la planta, un rombo rojo en el cruce | `NO` |
| Escape doble del 2+471 | 2, `TRACK_CONNECTION`: `SI 3703CCA29` (`TRACK 1` con `TRACK 2`) y `SI 3703CCA30` (`TRACK 2` con `TRACK 1`), los dos con KP 2473 | **Dos aisladores cruzados, uno por diagonal**, confirmado por el responsable, que dio los KP de sus agujas: de la vía 1 a la 2, 2+463 y 2+482,9; de la 2 a la 1, 2+466,8 y 2+479,5. Sus códigos, `W9001` a `W9004`, son inventados | `NO` |
| Escape del 3+605 (`3705CCA45`-`46`) | 1, `TRACK_CONNECTION` | Uno solo, confirmado por el responsable | `NO` |
| 2+075 y 3+754, una por vía | 4, `IN_TRACK` | `Aislador 2HC` con caja de seccionamiento en su hoja de vía y el rombo magenta de la leyenda (*isolador de secção*) en la planta | `NO` |

Las ocho las ha confirmado el responsable del dato. La estación es la más cercana por KP. Solo de los
dos del 2+471 hay dato de sus agujas, y es solo el KP: la tangente va vacía, y **sus códigos son
inventados**, por decisión del responsable del dato, porque el plano de la Linha Rubi no trae código
de aguja y el servicio no admite una aguja sin él (`W` y hasta cuatro cifras):

| Código | Aislador | Aguja | KP | Vía |
|---|---|---|---|---|
| `W9001` | `SI 3703CCA29` (de la vía 1 a la 2) | 1ª | 2463 | `TRACK 1` |
| `W9002` | `SI 3703CCA29` | 2ª | 2482,9 | `TRACK 2` |
| `W9003` | `SI 3703CCA30` (de la vía 2 a la 1) | 1ª | 2466,8 | `TRACK 2` |
| `W9004` | `SI 3703CCA30` | 2ª | 2479,5 | `TRACK 1` |

El criterio: el bloque `W9001`–`W9999` queda reservado a las agujas cuyo plano no trae código. Los
del plano llegan hoy a `W157`, así que un `W9xxx` se reconoce a la vista como asignado aquí. Se
numeran seguidos, sin reutilizar ninguno y sin repetir entre aisladores (aunque el servicio solo
exige que no se repita dentro del mismo aislador): la siguiente aguja sin código, de RUBI o de otra
línea, es `W9005`. Si un día el plano trae el código real, se sustituye en la fila del libro de
revisión. El KP de cada uno de los dos sale de sus agujas: es el punto medio
(2473 en los dos: las diagonales se cruzan). Su nombre, el del apoyo con `Aislad.` de la
vía de la que sale su diagonal, es solo una etiqueta: no hay dato de qué apoyo sostiene el aislador
de cada diagonal, y el modelo no lo guarda. Los otros seis se cargan sin agujas.

Lo que **no** es un aislador, también confirmado por el responsable: el `Aislador 2HC` que solo el
`Sinóptico` anota en `3703CCA01`, `3703CCA02` y `3706CCA06` (ni la hoja de vía ni la planta lo
traen), y los dos símbolos de *isolador de secção diodo* que la planta dibuja hacia el 6+430: en la
línea no hay ninguno con diodo. Esas cinco filas estuvieron en el libro con `ENABLED = NO` y se han
quitado.

Como cualquier fila añadida a mano, no sobreviven a regenerar el libro desde un plano: se vuelven a
escribir.

## Probar

`tools/tests/test_synoptic.py` construye las tres hojas en memoria y prueba cada manera de decir la
vía (el sufijo, la posición, la subcabecera, la columna repetida, la hoja de una sola vía), la
segunda ménsula con su cabecera y en la columna gemela, la vía que sale de dos hojas (qué manda,
qué se completa, cómo se casan los apoyos y qué queda anotado), lo ignorado
por declaración, la fila intermedia, los hitos, las notas al pie y el fin de los datos, el KP con
signo más, las hojas declaradas del workbook, cada tabla de traducción, las coordenadas (las que
se convierten y las tres maneras de no situar nada) y que **ningún código
emitido lleva una grafía del origen**. Los guardianes de recuento de
`test_build_profile_master.py` incluyen las cuatro vías, los apoyos, las ménsulas y los
aisladores de RUBI, y sus coordenadas: cuántos perfiles las llevan por vía, que todas caen entre
Casa da Música y Santo Ovídio sin saltos y cuáles se descartaron y por qué. La proyección tiene allí
su propia clase (`CoordenadasDeUnPoste`), con los puntos calculados con `pyproj`.

---

## El tamaño de `workbook/`

Son ~55 MB de binarios en el árbol. Cuando se escribió esta sección eran **29,1 de los 32 MB
del `.git`**, todos en un único commit (`af82953`), y de entonces son las cifras de la tabla de
abajo. Desde que se completaron EP14A y EP14B, que llevan ya dos versiones cada uno, un clon nuevo
pesa ~69 MB: ~34 son workbooks y ~31, las 23 versiones de `profile-master.xlsx`, que se regenera
entero con cada cambio de datos. **Decisión tomada: no se toca de momento.** Esta sección existe
para que se pueda reconsiderar con datos en lugar de por intuición.

El malentendido a evitar: **activar Git LFS «solo hacia adelante» no recupera nada**.
Los blobs ya están en el historial y LFS solo intercepta lo que se añade después.
Peor aún, no es ni siquiera un estado estable: en cuanto se añade la regla
`data/workbook/** filter=lfs`, git marca los 11 workbooks como modificados de forma
permanente, así que hay que convertirlos a punteros. Y al hacerlo el clon **empeora**,
porque los blobs viejos siguen ahí y encima se descargan los objetos LFS.

| Escenario | Tamaño de un clon nuevo |
|---|---|
| Hoy, sin tocar nada | 32 MB |
| Sin LFS, tras 1 re-subida de los 11 workbooks | ~61 MB |
| Sin LFS, tras 2 re-subidas | ~90 MB |
| LFS convertido, sin reescribir historia | ~92 MB, y ya no crece |
| LFS + reescritura de historia | ~63 MB, y ya no crece |

Conclusión: LFS a medias solo compensa a partir de la **tercera** re-subida, y aun así
queda peor que hacerlo bien. **Si llega ese momento, la opción correcta es la completa**:

```bash
git lfs install
git lfs migrate import --include="data/workbook/**" --everything
git push --force-with-lease origin master
```

Coste de esa vía, que hay que coordinar con el equipo: cambia el SHA de los commits
afectados, obliga a todo el mundo a re-clonar, y rompe la base de cualquier PR abierto.
Cuanto antes se haga, más barato sale: cada re-subida es un commit más que reescribir.

Alternativa a considerar en ese punto: los workbooks son **entrada** del generador y la
aplicación no los abre nunca —solo necesita `lov-master.xlsx`, que son 124 KB—, así que
podrían vivir fuera del repo con su ubicación documentada aquí.

---

# El seccionamiento desde el plano DXF

Las hojas `DISCONNECTORS`, `SECTION_INSULATORS` y `SECTION_INSULATOR_SWITCHES` del maestro de
perfiles salen vacías porque los workbooks no traen esos datos. Los trae el **plano de operación de
seccionadores** («Operational disconnectors 28.07.25 (based on OCS-SCADA_PD_R38)»), exportado a DXF.
`tools/build_sectioning_review.py` lo lee y escribe un **libro de revisión**, no un maestro:
`DISCONNECTORS` y `SECTION_INSULATORS` con las columnas que copia `build_profile_master.py` primero
(las agujas, en la fila de su aislador), cruzadas con los postes de `profile-master.xlsx`, y cada
dato dudoso señalado para que lo complete una persona.

```bash
pip install ezdxf scipy openpyxl
python3 data/tools/build_sectioning_review.py RUTA/plano.dxf -o libro-nuevo.xlsx
```

El plano no viaja con el repositorio (ver «El plano no está en el repositorio»).

**Del libro revisado al maestro.** Una vez revisado, el libro se guarda como
`data/sectioning-review.xlsx` y `build_profile_master.py` escribe con él las tres hojas del maestro
(`--sectioning` para otra ruta): solo las columnas de la costura y tal cual, porque lo que se carga
lo decide `ENABLED`, que es de quien revisa. `ESTACION_CORRECTA` de `ESTACION_POR_PREFIJO` se aplica
a los seccionadores de ese prefijo y ese EP, porque la estación de una zona neutra o de una
subestación se decide una vez por prefijo. Sin el fichero, las tres hojas salen vacías.

**Las agujas van en la fila de su aislador**, para no escribir dos veces el aislador y sus agujas:
`AGUJA_1`, `KP_AGUJA_1` y `TANGENTE_1` son la del lado de `VIA`, y `AGUJA_2`, `KP_AGUJA_2` y
`TANGENTE_2` la del lado de `VIA_CONECTADA`; en un `IN_TRACK`, las dos son de `VIA`. Un aislador
puede no tener ninguna. `build_profile_master.py` escribe con ellas `SECTION_INSULATOR_SWITCHES`
(`insulator_switches`), todas con `ENABLED = SI`, porque lo que no se carga lo decide el aislador; una
con KP o tangente y sin código va a `DESCARTADOS`. Del plano salen el código y la tangente de la
aguja de cada extremo del escape; su KP no, y va en amarillo. Un libro anterior, sin esas columnas,
trae su hoja `SECTION_INSULATOR_SWITCHES` y se copia tal cual (en el revisado de 2026 queda oculta y
vacía).

**El KP del aislador** (`insulator_kp`) es el que se escribe a mano en `KP`. Si no, sale de sus
agujas:
- las dos a 300 m o menos: el punto medio, redondeado al metro como el `ROUND` de Excel. En el libro
  revisado, las dos agujas de un escape están a 185 m como mucho (los de 1:18 y 1:20);
- más separadas: el de la aguja 1. La aguja 2 va entonces con el KP de otra vía, una de estación o de
  taller con el suyo propio (`TBA SI W13-W15`: 89388 y 408);
- una sola: la suya.

La columna `KP` del libro lleva esa regla como fórmula (`insulator_kp_formula`), pero el generador
del maestro no se fía del valor guardado (es el de la última vez que se calculó) y la vuelve a
aplicar. Un número escrito en `KP` manda: el que el libro trae escrito cuando un seccionador rotulado
puentea el aislador, hasta que se borre, y el de un aislador sin agujas, que se escribe a mano. Las
dos herramientas comparten las columnas y el umbral, y un test lo comprueba.

## El plano no está en el repositorio

**El DXF no está versionado**, ni aquí ni en Git LFS, y nada en el repositorio dice dónde vive: son
46 MB más de binarios (ver «El tamaño de `workbook/`»). Lo que se sabe de él es su título, el del
cajetín: «Operational disconnectors 28.07.25 (based on OCS-SCADA_PD_R38)», exportado a DXF desde
AutoCAD. Hay que pedirlo a quien mantiene el seccionamiento.

Lo que eso quiere decir:

- **El libro de revisión no se puede reproducir desde el repositorio.** `build_sectioning_review.py`
  espera el plano como primer argumento, con el nombre que tenga (`RUTA/plano.dxf`). Sin él, con una
  ruta que no existe, con un `.dwg` o con un fichero que no empieza como un DXF, lo dice, explica qué
  fichero falta y termina con código 2, sin escribir nada (`plan_problem`). Además del plano necesita
  `ezdxf` y `scipy`, que CI no instala.
- **La huella del plano de julio de 2025 no está apuntada en ningún sitio**: ni su sha256, ni su
  tamaño exacto, ni su fecha están en el libro, en este documento o en el historial. No se puede
  comprobar que un DXF que aparezca sea aquel con el que se generó `data/sectioning-review.xlsx`. Desde
  ahora el generador la escribe: al leer el plano imprime su nombre, su tamaño y su sha256, y los deja
  en la fila `PLANO` de la hoja `LEEME` del libro que genera (`plan_fingerprint`). El día que se
  vuelva a generar, esa fila se copia aquí.
- **`data/sectioning-review.xlsx` no es la salida del generador: es esa salida, revisada a mano.**
  Tiene filas cambiadas, 43 aisladores añadidos y 121 seccionadores menos: los que su inventario
  (`SECCIONADORES_DXF`) sitúa en un EP del maestro y no están en `DISCONNECTORS` (los de los
  prefijos `KFH`, `MSD`, `KAF`, `MOS`, `YAM`…). Generar otro libro, aun con el mismo plano, no
  trae nada de eso: no hay un paso que pase la revisión de un libro a otro. Por eso el generador se
  niega a escribir encima de `data/sectioning-review.xlsx` (`-o` a otra ruta), y lo que sí se puede
  rehacer sin el plano son sus dos hojas calculadas (ver «`RESUMEN` y `PENDIENTE`»).

Qué se puede hacer sin el plano: leer el libro, editarlo, refrescar y comprobar `RESUMEN` y
`PENDIENTE`, y pasar el libro al maestro (`build_profile_master.py`). Qué no: generar el libro,
comprobar una fila contra el dibujo, o saber si una regla nueva del generador cambia lo que sale.

Si algún día se versiona, lo que se dice en «El tamaño de `workbook/`» vale igual para él: es
**entrada** de un generador y la aplicación no lo abre nunca, así que su sitio natural es fuera del
árbol (un almacén de artefactos, o LFS hecho entero), con su ruta y su sha256 escritos aquí.

## Qué lee del plano

| Dato | De dónde sale |
|---|---|
| Seccionador | Bloque dinámico `DISCONNECTOR` (1.168), más `Disc_open`/`Disc_closed`, `EARTHING DISCONNECTOR 2`, `OnLoad_Circuit_breaker_opened` y 33 dibujados explotados |
| On-load / off-load | El círculo de accionamiento medio relleno (estado de visibilidad `ON-LOAD`) o vacío |
| Estado normal (`NORMALLY_OPEN`) | La cuchilla inclinada (abierto, `SI`) o alineada con sus dos contactos (cerrado, `NO`) |
| Accionamiento (`DRIVE_TYPE`) | El círculo del accionamiento es el motor: `MOTOR`. Lo llevan todos los símbolos del plano de julio de 2025 |
| Nombre y KP | El MTEXT de la capa `0_Disconnectors` (`TSA-BF06` / `KP93+451` = 93451 m) |
| Vía | El rótulo `-N-` de la línea a la que se conectan las patas |
| Lo que puentea | La lámina de aire (`Insu_Overlap`) o el aislador (`Section_insulator`) entre sus dos patas |
| Aislador de sección | Bloque `Section_insulator`: en un escape entre dos vías o en una sola vía |
| Agujas | El rótulo `W31` y su `1:9` junto a cada extremo del escape |

**El rótulo y el símbolo no están unidos en el DXF.** El nombre es un MTEXT suelto encima o debajo del
símbolo, a veces con una línea de referencia y a veces solo en su columna. Se asocian en tres pasos:
la línea de referencia, luego una asignación global de coste mínimo con el símbolo en la columna del
rótulo, y al final la misma asignación, más permisiva, con lo que haya sobrado. «El más cercano» no
vale: con dos símbolos apilados, dos rótulos se quedaban el mismo y uno ninguno.

## Qué entra y qué no

**Lo decide el EP, no la capa.** Entra todo lo que cae en un EP del maestro: lo dibujado en
servicio, lo de las capas `0_FutureSectionEquip` y `0_NeutralSections_FutureStage`, lo de vía no
electrificada y la zona neutra de Holtz, dibujada como deshabilitada. `ESTADO_DIBUJO` dice cuál es
cada uno, y lo que no está en servicio lleva una nota en `MOTIVO_REVISAR` que no impide cargarlo.

- **El EP sale del prefijo** del nombre, si es una estación del maestro; si no, de los seccionadores
  ya situados alrededor cuyo EP cubre el KP. Sin KP (un rótulo `KP47+XXX` o un símbolo sin rótulo),
  de los tres vecinos más cercanos si los tres dicen el mismo: así entra en EP4 la zona neutra
  futura de Remez, entre Binyamina y Hadera.
- **El depósito de Haifa/Kishon** (el recuadro rayado en verde) es de EP futuros que el maestro no
  tiene: no recibe EP nunca y solo sale en el inventario, con su estado.
- **Las líneas que el maestro no tiene** (prefijos BSD, OFA, GOR, NAN, LCH…): sin EP ni poste
  posibles, van a `SECCIONADORES_FUERA_MAESTRO` y `AISLADORES_FUERA_MAESTRO`.
- **Un aislador junto a una estación de otra línea**: si su KP lo deja en un EP pero su estación no
  sale entre las de ese EP y en el plano está junto a una estación que no es de ningún EP del maestro,
  es de una línea que no se mantiene, y va a `AISLADORES_FUERA_MAESTRO`. Así quedan fuera de EP9B
  los de NAAN, YAVNE MA'ARAV, HA-RISHONIM y REHOVOT. Junto a una estación de otro EP del maestro se
  queda en el libro, sin estación y para revisar.
- **El color del rótulo** (verde o rojo, instalado o no): está desactualizado y se ignora.

## El cruce con el maestro

- **Poste**: la propuesta es una asignación 1:1 por EP (un poste admite varios desde `V29`, pero casi
  siempre lleva uno, y el reparto evita que dos se queden con el más cercano; el segundo de un poste
  se pone a mano) contra los postes con `Disc*`/`LoadB*`/`ED*` en
  `SECTIONING_FEEDING`, a menos de 80 m del KP, preferente en la misma vía y del mismo tipo (y uno
  de puesta a tierra, solo con `ED`). Medido
  sobre el plano de julio de 2025: el 87 % de los casados está a menos de 10 m del KP del rótulo, y
  on-load coincide con `LoadB`/`Disc` en el 94 %. Sin poste con código, se propone el más cercano a
  menos de 30 m, con su KP en `KP_POSTE`: los dos van juntos y en naranja.
- **Sin poste**: el poste es opcional en `Disconnector` (`V25`), porque hay seccionadores que no
  están en uno: los de los pórticos de subestación y los de puesta a tierra. Los de alimentación
  (`FP` en el nombre: `HSA-FP1.1`) no compiten por los postes, y uno de puesta a tierra solo casa
  con un poste que el maestro marca con `ED`; sin él, los dos salen sin poste y con una nota. De
  los demás, el generador no distingue uno que no está en un poste de un poste que no ha sabido
  encontrar, así que la fila sale con `ENABLED = NO` y el motivo lo dice: si no está en un poste,
  se deja `PROFILE_ID` vacío y se pone `ENABLED = SI`.
- **KP y vía sin poste**: uno que no está en un poste guarda su propio KP y su vía (`V26`), y el
  libro rellena `KP` con el del rótulo (`KP_ROTULO_M`) solo en esas filas. Con poste, `KP` va vacío
  y `KP_POSTE` lleva el del poste, que es lo que lo distingue en una vía que repite su `PROFILE_ID`.
- **Vía**: la del plano solo desempata. Numera las vías de la estación y no las del maestro (`1`/`2`
  donde el maestro dice `INT`/`EXT`), así que una vía distinta con el KP casado a 10 m o menos es
  una nota («vía distinta»); con el KP más lejos, la fila espera a una persona.
- **Estación**: el prefijo del nombre si es una estación del maestro. Las zonas neutras, túneles y
  subestaciones (`KAF`, `TN3`, `HSA`) no lo son: se propone la estación del plano más cercana y se
  decide **una vez por prefijo**, en la hoja `ESTACION_POR_PREFIJO`. Un seccionador puede no ser de
  ninguna estación: entonces se escribe `SIN ESTACION`, en su fila o en `ESTACION_CORRECTA` de su
  prefijo. Las estaciones del plano son los textos `NOMBRE (CODIGO)` de la capa `0_Stations`; las
  que el plano rotula sin código (`TZOMET REMEZ` es `REM`, `PLESHET` es `PST`) se declaran en
  `PLAN_STATION_NAMES`, y una estación nueva en `topology.yml` que el plano rotule así necesita su
  línea allí.
- **Nombre repetido**: el importador identifica cada seccionador por su EP y su nombre, así que dos
  filas con el mismo nombre en el mismo EP salen las dos con `REVISAR = SI` y `ENABLED = NO`.
- **Función**: el código del poste casado; si no hay, una propuesta por lo que puentea y el nombre.
- **Vía conectada** (`V27`): un seccionador de puesta en paralelo une su vía con otra. Lo es si su
  poste lleva `PP` en `SECTIONING_FEEDING` (`Disc/PP`, `LoadB/PP`), o si el nombre lleva la B del
  by-pass (`HER-B02`, `THS-BF01`) y sus patas tocan dos vías del plano. Entonces `VIA_CONECTADA`
  propone, en naranja, la vía del maestro para la otra del plano, si solo hay una candidata; si no,
  la celda sale en amarillo y el motivo dice por qué. Si ninguna de las dos vías del plano es la
  del poste propuesto, puede ser uno que cuelga del poste de una vía y une otras dos (un haz de vías,
  en talleres y cocheras): el motivo dice entonces que se ponga en `VIA` la que maniobra y en
  `VIA_CONECTADA` la otra, con las dos del plano, y que se deje el poste. No se propone solo, porque
  el plano numera las vías de la estación y no las del maestro. No bloquea `ENABLED`. A uno de la
  B con las patas en dos vías y sin código en su poste se le propone `Disc/PP` o `LoadB/PP`, y no
  lo que puentea: el aislador o la lámina que hay entre sus patas es lo que separa las dos vías, y
  el maestro marca esos postes con `PP`.

## Lo que el plano no dice

- **El nombre y el KP de los aisladores.** El nombre que sale es una propuesta (las agujas del
  escape); el KP, solo cuando un seccionador rotulado lo puentea. `KP_ESTIMADO_M` interpola entre
  los vecinos y es solo una pista: el plano no está a escala. Contra los 165 aisladores del libro
  revisado que la tienen, la mediana de error es de 41 m, uno de cada cinco se va de más de 370 m y
  28 de más de 1 km, porque sus vecinos van con el KP de otra vía o de otro tramo.
- **El KP de las agujas, casi nunca.** Solo algunas lo llevan, en la anotación `Wn Switch` de la capa
  `0_Turnouts Text` (`W24 Switch KP78+177`); el libro de revisión no lo lee, y en el libro revisado
  se tomaron de ahí y de los workbooks y se completaron a mano.
- **El número de vía en plena vía.** Solo se rotula en las estaciones. Donde el maestro tiene dos
  postes con seccionador al mismo KP, uno por vía, y la vía del plano no dice cuál es, la fila lo
  dice («vía sin comprobar»).

## Cuándo una fila está revisada

**Una fila de `DISCONNECTORS` o de `SECTION_INSULATORS` está revisada cuando su celda `REVISAR` dice
`NO`, y solo entonces** (`is_reviewed` en `build_sectioning_review.py`; sin distinguir mayúsculas ni
espacios, como lee el importador un `SI`/`NO`).

| `REVISAR` | Estado | Quién lo escribe |
|---|---|---|
| `NO` | revisada | El generador, en la fila de la que no tiene nada que preguntar; quien revisa, al dar la fila por buena contra el plano |
| `SI` | pendiente | El generador, con el porqué en `MOTIVO_REVISAR` |
| vacía (u otro valor) | sin marcar: cuenta como pendiente | Nadie: así llega una fila añadida a mano, y así quedaría un olvido |

Revisar una fila es, entonces: mirarla contra el plano según `MOTIVO_REVISAR`, corregir lo que haga
falta, decidir `ENABLED` y escribir `REVISAR = NO`. `MOTIVO_REVISAR` se deja como está: es el porqué
de la pregunta, y sirve para saber qué se miró.

**`ENABLED` no dice si la fila está revisada**: decide si se carga, como en el resto de `data/`. Las
dos columnas son independientes a propósito. Una fila puede cargarse con una duda abierta (el
generador deja `ENABLED = SI` con una nota que no bloquea: «vía distinta», «rótulo sin KP»), y puede
estar revisada y no cargarse. Hasta ahora el libro solo decía «corrige y pon `ENABLED = SI`», así que
`ENABLED = SI` hacía de las dos cosas, y con todo activado ya no se distinguía la fila mirada de la
activada en bloque.

En `ESTACION_POR_PREFIJO` no hay filas que revisar: `ESTACION_CORRECTA` es un atajo que se rellena
**solo si la propuesta no vale**, y vacía quiere decir «la estación de cada fila es la que lleva la
fila». Lo que cuenta es la `ESTACION` de cada seccionador.

El criterio es de este libro. El maestro de perfiles no copia `REVISAR` ni lo mira: carga lo que
tenga `ENABLED = SI`, revisado o no.

Con este criterio, el libro de hoy (`data/sectioning-review.xlsx`) tiene:

| Hoja | Filas | Revisadas (`NO`) | Pendientes (`SI`) | Sin marcar (vacía) | Con `ENABLED = SI` |
|---|---|---|---|---|---|
| `DISCONNECTORS` | 711 | 198 | 513 | 0 | 711 |
| `SECTION_INSULATORS` | 284 | 34 | 207 | 43 | 284 |

Es decir, se cargan 513 seccionadores y 250 aisladores que el libro no da por revisados: son las 763
filas de su hoja `PENDIENTE` (ver «`RESUMEN` y
`PENDIENTE`»). Las 43 sin marcar son los aisladores añadidos a mano (no llevan `HANDLE`: no
salieron del plano); los ocho de RUBI, que tampoco salen de un plano, sí llevan su `REVISAR`: los ocho
`NO` (ver «Los aisladores de sección de RUBI»). Si esas filas
ya se miraron, cerrarlas es escribir `NO` en su `REVISAR`; eso es de quien revisó, no del generador.

## `RESUMEN` y `PENDIENTE`

Son las dos hojas **calculadas** del libro: salen de las hojas de datos y de nada más, y no se
editan. `RESUMEN` cuenta (`summary_lines`); `PENDIENTE` lista, fila a fila, lo que no está revisado
(`pending_rows`): las de `REVISAR = SI` con su motivo y las de `REVISAR` vacío, separadas en las que
ya se cargan (`ENABLED = SI`) y las que no, y al final las revisadas que se cargan y a las que les
falta un dato. `FILA` lleva a la fila en su hoja, y `COMPLETAR` dice el dato que falta en ella
(`missing_data`: la estación, el nombre, on-load o la función de un seccionador, la vía conectada de
uno de puesta en paralelo; la estación, el nombre, la vía o el KP de un aislador, y el código de una
aguja que trae KP o tangente). No es todo lo que comprueba el importador, que además abre el maestro.

`RESUMEN` cuenta también lo que el libro **ha dejado de traer**: los símbolos a los que el inventario
(`SECCIONADORES_DXF`, `AISLADORES_DXF`) da un EP del maestro y que no están ni en su hoja del maestro
ni en la de «fuera del maestro». El generador no deja ninguno así («nunca descartar en silencio»);
los que hay se quitaron después, al revisar. Hoy son 121 seccionadores (78 dibujados en servicio, 24
como futuros, 11 en vía no electrificada y 8 de la zona neutra deshabilitada; por eso `DISCONNECTORS`
ya no tiene ninguno que no esté en servicio) y 17 aisladores, todos en servicio.

**No llevan fórmulas.** Las llevaba `RESUMEN`, y por eso dejó de casar con los datos: contaba los
`HANDLE` y no las filas (233 aisladores, cuando la hoja tenía 276: los 43 añadidos a mano no vienen
del plano), contaba las agujas en la hoja `SECTION_INSULATOR_SWITCHES`, que desde que van en la fila
de su aislador está vacía (420 guardadas, 0 al recalcular; son 457), y lo que enseñaba era el valor
de la última vez que alguien abrió el libro en Excel. `PENDIENTE` se escribió una vez, a mano, antes
de la revisión: decía 165 seccionadores y 203 aisladores con `ENABLED = NO` cuando ya no queda
ninguno. Ahora las dos se calculan con la misma regla al generar el libro y al refrescarlo.

**Después de editar el libro, se refrescan:**

```bash
python3 data/tools/build_sectioning_review.py --refresh data/sectioning-review.xlsx
python3 data/tools/build_sectioning_review.py --check data/sectioning-review.xlsx    # 0 si casan
```

`--refresh` no necesita el plano y **solo reescribe esas dos hojas**. El resto del libro no pasa por
`openpyxl`, que al guardar pierde lo que no entiende (los desplegables que escribe Excel van en una
extensión, y se quedaría sin ellos): se copia parte a parte del `.xlsx`, byte a byte, y lo único que
cambia fuera de las dos hojas es el rango del filtro de `PENDIENTE` en `xl/workbook.xml`. Lo que
alguien ha escrito en las hojas de datos no se toca, y refrescar dos veces da el mismo fichero.

`--check` (y `check_review`) dice si lo escrito en las dos hojas es lo que dan los datos. Lo corre el
test `test_the_versioned_workbook_agrees_with_its_data` sobre `data/sectioning-review.xlsx`, en el
paso de CI de `data/tools/tests`: **un libro editado y sin refrescar no pasa**.

## Los desplegables

Lo que se elige lleva desplegable, así que revisar es elegir y no ir a buscar al maestro:

| Columna | Opciones |
|---|---|
| `ESTACION`, `VIA`, `VIA_CONECTADA`, `ESTACION_CORRECTA` | Las del EP de la fila en el maestro, y en la estación de un seccionador, `SIN ESTACION` al final. Otra se admite con un aviso: si lo que está mal es el EP, la lista sigue siendo la del EP de antes |
| `PROFILE_ID`, `KP_POSTE` | El poste de la fila primero, y después los del EP a menos de 80 m del KP del rótulo, del más cercano al más lejano. `POSTES_CERCANOS` dice de cada uno su vía, su KP, a cuántos metros está y sus códigos: cambiar de poste es cambiar también `VIA` y `KP_POSTE`. Otro se admite con un aviso |
| `NOMBRE` | En un símbolo sin rótulo, los rótulos sueltos de `ROTULOS_SIN_SIMBOLO` que tiene al lado. Otro se admite con un aviso |
| `DISCONNECTOR_FUNCTION` | El catálogo `DisconnectorFunction` habilitado de `lov-master.xlsx` (`--lovs`), los de seccionador (`Disc`, `LoadB`, `ED`) primero |
| `ON_LOAD`, `NORMALLY_OPEN`, `ENABLED` | `SI` o `NO` |
| `DRIVE_TYPE` | `MOTOR` o `MANUAL` |
| `TIPO_INSTALACION` | `TRACK_CONNECTION` o `IN_TRACK` |

Las cuatro últimas no admiten otro valor, porque el importador lo rechazaría. Las listas van en la
hoja `OPCIONES`, y las de cada fila en la hoja oculta `OPCIONES_FILA`, cada valor con su tipo. No
van dentro de la validación de la celda: ahí todo es texto, y un Excel con coma decimal no leería
`93453.41` como un número; además no caben más de 255 caracteres ni una coma dentro de un valor. El
KP, la tangente y el nombre de un aislador no llevan desplegable: son un número o un nombre que no
sale de ninguna lista; tampoco las agujas.

## Probar

`tools/tests/test_build_sectioning_review.py` prueba las reglas que no necesitan el DXF: la lectura
del KP, cuántos aparatos nombra un rótulo, qué es un rótulo de subestación, la columna de un rótulo
girado, la elección de la vía del maestro, y qué filas de `DISCONNECTORS` entran y cuáles salen
listas para cargar (las de otra capa dentro de un EP, la de Haifa, la que no tiene poste, la vía
distinta y los dos postes al mismo KP), el KP propio solo sin poste, y los desplegables: los postes
cercanos con el de la fila primero, el KP del poste propuesto, los rótulos sueltos como nombre, el
orden del catálogo de funciones y el libro con sus listas; y la vía conectada: la propuesta, la
ambigua, la que falta en amarillo y la función `PP` de uno de la B entre dos vías; cuándo una fila está
revisada (`ReviewStateTest`); lo que dice sin el plano y la huella que apunta de él (`PlanTest`);
`RESUMEN` y `PENDIENTE` (`SummaryAndPendingTest`: lo que cuentan y lo
que listan, un libro generado que casa consigo mismo, uno editado que no pasa hasta refrescarlo y
conserva el resto byte a byte, y el libro versionado); y las agujas en la
fila de su aislador, con la fórmula de `KP` de esa fila, el KP escrito de un seccionador que lo
puentea y el de un aislador sin agujas, y un libro generado que `build_profile_master.py` lee hasta
sacar sus agujas y su KP. El módulo importa
`ezdxf` y `scipy` solo dentro de las funciones que los usan, así que corre en el mismo paso de CI
que los demás, con `openpyxl` y `pyyaml`. `tools/tests/test_build_profile_master.py` prueba el
paso del libro revisado al maestro.
