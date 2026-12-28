#!/usr/bin/env python3
"""Construye data/profile-master.xlsx a partir de los workbooks de Execution Package.

Por que este script vive fuera de la aplicacion
-----------------------------------------------
El mismo motivo que documenta build_lov_master.py, con dos vueltas de tuerca mas.
Las 177 hojas de trazado escriben las mismas ~36 columnas logicas de 66 formas
distintas, y una de ellas (EP6 / HR Track 1 HER) no tiene columna 'Sectionning', de
modo que todo lo posterior queda desplazado una posicion. Por eso las columnas se
resuelven SIEMPRE por nombre: leer por indice corromperia esa hoja en silencio.

Ademas hay conocimiento que no esta en los ficheros y que solo puede declarar una
persona: que vía es cada hoja, si esa vía cuelga de una estacion o del paquete, y
donde se parte una hoja que en realidad lleva dos tramos concatenados (EP9A trae
dos, con el KP reiniciado y 47 codigos de perfil repetidos). Eso vive en
topology.yml, versionado y revisable en el PR, no adivinado aqui.

Regla de oro: nunca descartar en silencio
-----------------------------------------
Una hoja sin declarar, una cabecera desconocida o un valor que no cabe en su columna
no se tiran: van a NO_RECONOCIDO o a DESCARTADOS con su motivo, y en el primer caso
el proceso termina con codigo != 0.

Uso
---
    python3 data/tools/build_profile_master.py --seed-topology   # solo la primera vez
    python3 data/tools/build_profile_master.py [carpeta] [-o salida.xlsx]
"""

from __future__ import annotations

import argparse
import collections
import os
import re
import sys
from decimal import ROUND_HALF_UP, Decimal, InvalidOperation

import openpyxl
import yaml
from openpyxl.styles import Alignment, Font, PatternFill
from openpyxl.utils import get_column_letter

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from workbook_common import (  # noqa: E402  (necesita el sys.path de arriba)
    STEADY_ARM_LENGTH_MAX,
    STEADY_ARM_LENGTH_MIN,
    code_tokens,
    MAX_ROWS_TRACK,
    TRACK_DATA_MAX_COL,
    discover,
    find_header_row,
    is_blank,
    is_noise,
    is_track_sheet,
    norm_header,
    normalize_code,
    split_steady_arm,
    squash,
)
from geodesy import in_mainland_portugal, pt_tm06_to_wgs84  # noqa: E402
from synoptic import (  # noqa: E402
    COORDINATE_FIELDS,
    MULTI_FIELDS,
    SINGLE_LOV_FIELDS,
    declared_tracks,
    is_synoptic,
    parse_kp,
    synoptic_layout,
    synoptic_records,
    translate_codes,
    translate_single,
)

CANTILEVER_SLOTS = 3

# Precision de cada columna numerica, tomada del esquema. Aceptar aqui mas de lo que
# admite la columna solo cambia el 400 con el campo señalado por un 500 del driver.
#   campo: (enteros, decimales, minimo o None)
NUMERIC_LIMITS = {
    # Con signo: los postes de antes del origen de la kilometracion —los de la cabecera de
    # EP11A, los de Casa da Musica en RUBI— estan en un KP negativo, y es su sitio.
    "KP": (9, 3, None),
    "SPAN": (3, 3, Decimal(0)),
    "HEIGHT_CANTILEVER_SUPPORT": (6, 0, Decimal(0)),
    "POLE_GAUGE_LOCATION": (6, 0, Decimal(0)),
    "RAIL_POLE_DISTANCE": (6, 0, None),          # con signo: marca el lado de la via
    "STAGGER": (3, 0, None),
    "CATENARY_HEIGHT": (1, 3, None),
    "CW_ELEVATION": (1, 3, None),
    "CW_HEIGHT": (1, 3, None),
    "WIND_DEFLECTION": (1, 3, None),
    "ARM_ANGLE": (2, 3, None),
}
ARM_ANGLE_MIN, ARM_ANGLE_MAX = Decimal("-90"), Decimal("90")

PROFILE_LOV_FIELDS = ("SECTIONING", "ANCHORAGE", "ANCHORAGE_FOUNDATION", "FOUNDATION",
                      "POLE_TYPE", "PORTAL", "RETURN_SUPPORT", "SECTIONING_FEEDING",
                      "SUPPORT_TYPE", "ASSEMBLY_CONFIGURATION")

# A que catalogo pertenece cada columna de codigo. Es lo que permite canonicalizar y,
# sobre todo, comprobar que el codigo EXISTE habilitado antes de escribir el maestro:
# MasterDataService resuelve un codigo desconocido a null SIN QUEJARSE, asi que sin esta
# comprobacion el perfil se cargaria con la clave ajena vacia y el informe diria que todo
# fue bien. Es el mismo fallo silencioso que dejo profile_status vacia.
# Las columnas multivalor: un perfil puede llevar varios seccionamientos ('A/S P50' son
# dos, corriente en estaciones) y varios anclajes ('FP+AnMC CP+AnMC' es uno con regulacion
# de tension y otro sin ella). En las demas, dos codigos en una celda es una anomalia y por
# eso alli sigue saliendo a NO_RECONOCIDO.
LOV_MULTIVALUE = {"SECTIONING", "ANCHORAGE", "SECTIONING_FEEDING"}

# Separador de las columnas multivalor del maestro. NO es el espacio, y no puede serlo:
# hay codigos del catalogo que LLEVAN espacios —'A/S Diag S/A', 'T-SIGN FOUND.',
# 'CP+AnMC 265,00'—, asi que una celda separada por espacios es ambigua y el importador
# no puede deshacerla. Partiendo 'P30(CS) A/S Diag' —que es UN codigo del catalogo— se
# inventaba un 'Diag' que no existe, y con el se caian 142 perfiles al importar. La barra
# es la misma que ya usa la columna ESTACIONES.
LOV_SEPARATOR = "|"

LOV_ENTITY = {
    "SECTIONING": "Sectioning",
    "ANCHORAGE": "Anchorage",
    "ANCHORAGE_FOUNDATION": "AnchorageFoundation",
    "FOUNDATION": "Foundation",
    "POLE_TYPE": "PoleType",
    "PORTAL": "Portal",
    "RETURN_SUPPORT": "ReturnSupport",
    "SECTIONING_FEEDING": "DisconnectorFunction",
    "SUPPORT_TYPE": "SupportType",
    # Configuracion de montaje del apoyo (V21). Solo la trae el sinoptico de RUBI; en las
    # hojas HR Track no hay columna y la celda sale vacia.
    "ASSEMBLY_CONFIGURATION": "AssemblyConfiguration",
    "CANTILEVER_TYPE": "CantileverType",
    "STEADY_ARM_TYPE": "SteadyArmType",
}

HEADER_FILL = PatternFill("solid", fgColor="1F3864")
REVIEW_FILL = PatternFill("solid", fgColor="FFF2CC")
HEADER_FONT = Font(color="FFFFFF", bold=True)


# --------------------------------------------------------------------------------
# Acumulador
# --------------------------------------------------------------------------------

class Master:
    """Junta las filas de las cinco hojas de datos y los tres informes."""

    def __init__(self):
        self.eps = []
        self.stations = []
        self.tracks = []
        self.profiles = []
        self.cantilevers = []
        self.unmapped = []
        self.discarded = []
        self.unknown = {}
        # Las tres hojas del seccionamiento, del libro de revision del plano: ver load_sectioning.
        self.sectioning = {name: [] for name in SECTIONING_SHEETS}

    def discard(self, *, motivo, ep, hoja, fila, detalle=""):
        self.discarded.append({"motivo": motivo, "ep": ep, "hoja": hoja,
                               "fila": fila, "detalle": detalle})

    def unrecognised(self, kind, value, ep, sheet, row_index=None):
        key = (kind, value, ep, sheet)
        entry = self.unknown.get(key)
        if entry is None:
            self.unknown[key] = {"tipo": kind, "valor": value, "ep": ep,
                                 "hoja": sheet, "primera_fila": row_index,
                                 "apariciones": 0}
            entry = self.unknown[key]
        entry["apariciones"] += 1


# --------------------------------------------------------------------------------
# Normalizacion de valores
# --------------------------------------------------------------------------------

def to_decimal(value):
    """Decimal de una celda, o None si no es un numero.

    openpyxl devuelve float para las celdas numericas, y un float trae ruido: los
    milimetros del origen llegan como 1475.0000000000002. Se pasa por str para
    quedarse con la representacion corta, que es la que el humano ve en Excel.
    """
    if value is None:
        return None
    if isinstance(value, bool):
        return None
    text = squash(value).replace(",", ".")
    if not text:
        return None
    try:
        return Decimal(repr(value) if isinstance(value, float) else text)
    except (InvalidOperation, ValueError):
        return None


def track_kp(value):
    """El KP de la celda de una hoja HR Track, listo para fit_numeric.

    Un numero pasa tal cual. Un texto con la kilometracion con signo mas ('30+719', como la
    escribe el plano) son 30719 m: la misma lectura que synoptic.parse_kp hace en el
    sinoptico. Cualquier otro texto pasa tal cual, para que fit_numeric diga que no es un
    numero. EP11B escribe asi el KP de 30-1.16b, 30-1.23b, 30-2.16b y 30-2.23B.
    """
    if isinstance(value, str) and "+" in value:
        parsed = parse_kp(value)
        if parsed is not None:
            return parsed
    return value


# Las notas de la leyenda de colores que las hojas de EP9A llevan bajo los datos, en la columna
# del perfil. Es una lista cerrada, con las cinco que hay: una regla por la forma del texto
# («tres palabras o mas y la primera de letras») se llevaba tambien un poste de verdad que se
# llamara 'PROFILE 2 BIS'. Una nota nueva que no este aqui no se pierde: sale como un perfil sin
# KP, desactivado y con REVISAR = SI, y entonces se añade.
LEGEND_NOTES = frozenset(note.casefold() for note in (
    "Special and particular solution to be applied",
    "Sorted out by reducing gauge up to 2.90m",
    "Possible Signalling Interface Detected",
    'Sorted out by using "L"foundation',
    "Not For Construction",
))


def is_legend_note(code):
    """True si el identificador de perfil es un texto de la leyenda, no un poste.

    Las hojas de EP9A llevan bajo los datos la leyenda de colores, con sus notas en la
    columna del perfil ('Possible Signalling Interface Detected', 'Not For Construction').
    Solo lo son las de LEGEND_NOTES, sin distinguir mayusculas ni espacios de mas: 'PROFILE 2'
    y 'PROFILE 2 BIS' son postes por numerar, por muchas palabras que lleven.
    """
    return squash(code).casefold() in LEGEND_NOTES


def is_kp_note(code):
    """True si en la columna del perfil hay una anotacion de KP, no un poste.

    EP11B escribe 'T1:27+130' en la fila de debajo de 27-1.03, que esta justo en el KP
    27130: es la via y el KP de ese poste apuntados al lado. Leida como perfil, la regla del
    KP supuesto le daba la media de sus vecinos e inventaba un mastil en el 27152,5.
    """
    return re.fullmatch(r"T\d+\s*:\s*\d+\+\d+(?:[.,]\d+)?", code) is not None


# Un perfil sin KP cuyos DOS vecinos lo tienen toma la media de los dos. Es el poste 'Bis',
# que se mete entre dos que ya estaban y que la hoja deja sin KP (25-1.01Bis, 7-1.17Bis...).
# Mas separados que esto los vecinos no son dos postes seguidos —el vano mas largo no llega
# a 70 m—, sino un tramo que reinicia la kilometracion, y su media no seria ningun sitio.
PROFILE_KP_MAX_GAP_M = Decimal(300)

# Un poste con el KP supuesto entra DESACTIVADO (ENABLED = NO) hasta que el origen traiga el
# suyo. La clave natural con la que el importador casa un perfil es (via, profileId, kp):
# cargado activo con un KP inventado, el dia que el origen trajera el real el reimport daria
# de alta OTRO perfil y el del KP supuesto se quedaria, activo, al lado. Asi el poste esta en
# el maestro —se ve y se revisa— y no entra en la base de datos hasta tener su clave.
SUPPOSED_KP_REASON = ("KP supuesto: media de los perfiles contiguos; "
                      "desactivado hasta tener su KP real")


def supposed_kps(entries):
    """KP supuesto de los perfiles sin KP de un tramo: {indice: (kp, anterior, siguiente)}.

    ``entries`` son los perfiles del tramo en su orden, cada uno (codigo, kp, celda_vacia),
    con el kp ya leido (None si no hay o no vale). Solo se supone el de una celda VACIA —un
    KP que no es un numero sigue siendo un error del origen— y solo con los dos vecinos
    inmediatos con KP: una racha de perfiles sin KP no se reparte ('PROFILE 2' a
    'PROFILE 12' de EP9B), porque de ella solo se sabe donde empieza y donde acaba. Con los
    vecinos demasiado lejos, el kp devuelto es None y el llamador lo dice.
    """
    supposed = {}
    for index, (_, kp, blank) in enumerate(entries):
        if kp is not None or not blank or index == 0 or index + 1 == len(entries):
            continue
        before, after = entries[index - 1], entries[index + 1]
        if before[1] is None or after[1] is None:
            continue
        middle = None
        if abs(after[1] - before[1]) <= PROFILE_KP_MAX_GAP_M:
            middle = ((before[1] + after[1]) / 2).quantize(Decimal("0.001"),
                                                           rounding=ROUND_HALF_UP)
        supposed[index] = (middle, before, after)
    return supposed


def origin_kp(value, index):
    """El KP 0 del PRIMER perfil de una via es su origen, no una celda vacia.

    El '0' es el marcador de hueco del origen en todas las columnas (fit_numeric), tambien
    en la del KP. Pero el primer poste de una via puede estar justo en el origen de su
    kilometracion: '0-4M.02' de EP11A esta en el 0, y el KP de los siguientes sale de el
    (=C6+G7). En los workbooks no hay ningun otro perfil con un 0 escrito en el KP, asi
    que la excepcion es solo esa posicion: un 0 en cualquier otra fila sigue siendo un hueco.
    """
    if index == 0 and isinstance(value, (int, float, Decimal)) and not isinstance(value, bool) \
            and value == 0:
        return Decimal("0.000")
    return None


def apply_supposed_kp(supposed, index, *, code, ep, sheet, row, master: Master):
    """El KP supuesto del perfil ``index`` (o None), anotado en DESCARTADOS con sus vecinos."""
    if index not in supposed:
        return None
    middle, before, after = supposed[index]
    vecinos = f"{before[0]} en {before[1]} y {after[0]} en {after[1]}"
    if middle is None:
        master.discard(motivo=f"KP sin valor: los contiguos estan a mas de "
                              f"{PROFILE_KP_MAX_GAP_M} m", ep=ep, hoja=sheet, fila=row,
                       detalle=f"{code}: {vecinos}")
        return None
    master.discard(motivo=SUPPOSED_KP_REASON, ep=ep, hoja=sheet,
                   fila=row, detalle=f"{code} -> {middle} ({vecinos})")
    return middle


# Las coordenadas del maestro: grados decimales con seis decimales (unos once centimetros), que
# es lo que cabe en la columna (numeric(9, 6), como las de un punto de acceso a la via).
COORDINATE_DECIMALS = 6
COORDINATE_LABELS = ("Coord. X", "Coord. Y")
COORDINATE_NOT_A_NUMBER = "coordenada que no es un numero: el perfil sale sin coordenadas"
COORDINATE_INCOMPLETE = "coordenada incompleta (falta la X o la Y): el perfil sale sin coordenadas"
COORDINATE_OUT_OF_RANGE = ("coordenada fuera de Portugal continental (ETRS89 / PT-TM06): "
                           "el perfil sale sin coordenadas")


def track_coordinates(decl, ep):
    """{apoyo: (x, y)} de 'coordinates' de una via de topology.yml: lo que su libro no trae.

    Son metros del mismo sistema que las celdas 'Coord. X' / 'Coord. Y' (ETRS89 / PT-TM06),
    copiados de un plano que la declaracion cita. Cada apoyo, una pareja [x, y].
    """
    declared = {}
    for code, pair in (decl.get("coordinates") or {}).items():
        if not isinstance(pair, (list, tuple)) or len(pair) != 2:
            raise ValueError("%s / %s: 'coordinates' de %s no es una pareja [x, y]: %r" % (
                ep, decl.get("name"), code, pair))
        declared[squash(code)] = tuple(pair)
    return declared


def profile_coordinates(x, y):
    """(latitud, longitud, motivo) de las celdas 'Coord. X' y 'Coord. Y' de un apoyo.

    Las celdas traen metros en la proyeccion oficial portuguesa (ETRS89 / PT-TM06) y el
    maestro lleva latitud y longitud WGS 84 con seis decimales (geodesy.py). Sin ninguna de
    las dos, el apoyo no tiene coordenadas y no hay nada que decir: (None, None, None).

    Nada se adivina. Una coordenada que no es un numero ('3709CCA186_' en la columna de la
    X), a la que le falta su pareja o que cae fuera de Portugal continental (-4198153 es
    -41981,53 sin el punto decimal, pero eso no lo dice la celda) deja el apoyo SIN
    coordenadas y devuelve el motivo, para DESCARTADOS.
    """
    if is_blank(x) and is_blank(y):
        return None, None, None
    if is_blank(x) or is_blank(y):
        return None, None, COORDINATE_INCOMPLETE
    east, north = to_decimal(x), to_decimal(y)
    if east is None or north is None or not (east.is_finite() and north.is_finite()):
        return None, None, COORDINATE_NOT_A_NUMBER
    if not in_mainland_portugal(float(east), float(north)):
        return None, None, COORDINATE_OUT_OF_RANGE
    latitude, longitude = pt_tm06_to_wgs84(float(east), float(north))
    return round(latitude, COORDINATE_DECIMALS), round(longitude, COORDINATE_DECIMALS), None


def fit_numeric(field, value, *, ep, sheet, row, master: Master):
    """Redondea a la escala de la columna y comprueba que cabe.

    Devuelve None y anota el motivo cuando no cabe: se pierde ESE valor, no la fila
    entera. Un perfil con una altura de catenaria imposible sigue siendo un perfil.
    """
    # El '0' se trata como hueco, igual que en el resto del generador: el origen lo
    # usa como marcador de celda vacia en TODAS las columnas. Cargarlo como un cero
    # de verdad meteria miles de medidas inventadas indistinguibles de las reales.
    if is_blank(value):
        return None, False

    number = to_decimal(value)
    if number is None:
        master.discard(motivo=f"{field}: no es un numero", ep=ep, hoja=sheet,
                       fila=row, detalle=squash(value))
        return None, True

    integers, decimals, minimum = NUMERIC_LIMITS[field]
    number = number.quantize(Decimal(1).scaleb(-decimals))

    if minimum is not None and number < minimum:
        master.discard(motivo=f"{field}: negativo", ep=ep, hoja=sheet, fila=row,
                       detalle=str(number))
        return None, True

    if field == "ARM_ANGLE" and not (ARM_ANGLE_MIN <= number <= ARM_ANGLE_MAX):
        master.discard(motivo="ARM_ANGLE: fuera de +-90", ep=ep, hoja=sheet,
                       fila=row, detalle=str(number))
        return None, True

    if abs(number) >= Decimal(10) ** integers:
        master.discard(motivo=f"{field}: no cabe en NUMERIC({integers + decimals},{decimals})",
                       ep=ep, hoja=sheet, fila=row, detalle=str(number))
        return None, True

    return number, False


# --------------------------------------------------------------------------------
# Lectura de una hoja de trazado
# --------------------------------------------------------------------------------

def resolve_columns(header, cfg, ep, sheet, master: Master):
    """Cabecera -> indices, por NOMBRE. Devuelve (simples, mensula) o (None, None)."""
    single_map = {norm_header(k): v for k, v in cfg["profile_columns"]["profile"].items()}
    multi_map = {norm_header(k): v for k, v in cfg["profile_columns"]["cantilever"].items()}
    ignored = {norm_header(v) for v in cfg["profile_columns"]["unmapped"]}

    single, multi, unmapped = {}, {}, {}
    for index, value in enumerate(header):
        name = norm_header(value)
        if not name:
            continue
        if name in single_map:
            single.setdefault(single_map[name], index)
        elif name in multi_map:
            # Cabecera combinada sobre tres columnas: M1/M2/M3, D1/D2/D3, ...
            multi.setdefault(multi_map[name], [index + slot for slot in range(CANTILEVER_SLOTS)])
        elif name in ignored:
            unmapped.setdefault(squash(value), index)
        else:
            master.unrecognised("cabecera Track", name, ep, sheet)

    return single, multi, unmapped


def cell(row, index):
    return row[index] if index is not None and index < len(row) else None


def load_lov_catalog(path):
    """Codigos HABILITADOS de lov-master.xlsx: {entidad: {CODIGO_EN_MAYUSCULAS: grafia}}.

    Solo los habilitados: un codigo con ENABLED=NO no llega a la base de datos, asi que
    referenciarlo desde un perfil es exactamente igual de roto que inventarselo.

    Se guarda la GRAFIA EXACTA del catalogo, no solo la clave en mayusculas, porque el
    importador resuelve con LovRepository.findByCode, que es una consulta derivada y por
    tanto SENSIBLE A MAYUSCULAS. Comparar aqui sin distinguirlas y escribir luego la
    grafia del origen dejaria pasar 'DISC/IO-pr' cuando el catalogo dice 'Disc/IO-pr': el
    generador daria el maestro por bueno y el importador rechazaria la fila.
    """
    workbook = openpyxl.load_workbook(path, read_only=True, data_only=True)
    try:
        sheet = workbook["LOVS"]
        rows = sheet.iter_rows(values_only=True)
        header = list(next(rows))
        i_entity = header.index("ENTIDAD")
        i_code = header.index("CODIGO")
        i_enabled = header.index("ENABLED")
        catalog = collections.defaultdict(dict)
        for row in rows:
            if not row or row[i_code] is None:
                continue
            if squash(row[i_enabled]).upper() != "SI":
                continue
            code = squash(row[i_code])
            catalog[squash(row[i_entity])][code.upper()] = code
        return dict(catalog)
    finally:
        workbook.close()


def resolve_lov(field, text, cfg, ep, sheet, row, master: Master):
    """Canonicaliza un codigo y comprueba que el catalogo lo tiene habilitado.

    Devuelve (codigo, sin_resolver). Los codigos que resuelven salen con la grafia del
    catalogo y, si son varios, unidos por LOV_SEPARATOR.

    El que NO resuelve sale VACIO, no tal cual. Escribirlo daba un maestro que no se
    puede cargar: el importador comprueba cada codigo contra su catalogo —tiene que
    hacerlo, porque MasterDataService resuelve un codigo desconocido a null sin quejarse—
    y tumbaba la fila entera por el valor de una relacion opcional. Vaciarlo no lo
    esconde: sigue anotado en NO_RECONOCIDO con su EP, su hoja y su fila, la fila sale
    marcada REVISAR y el generador sigue terminando con codigo != 0.
    """
    if not text:
        return text, False

    entity = LOV_ENTITY.get(field)
    if entity is None:
        return text, False

    # Multivalor: PRIMERO se prueba la celda entera. Solo si no es un codigo se parte, y
    # solo se acepta la particion cuando TODAS las partes son codigos validos. El orden
    # importa: hay codigos legitimos con espacio dentro ('T-SIGN FOUND.'), y probar la
    # celda entera primero es lo que impide romperlos.
    #
    # La particion la hace code_tokens, la MISMA que limpia el catalogo en
    # build_lov_master.py. Ahi estan las reglas que dice la leyenda de los workbooks:
    # 'A/S Diag' es 'A/S-Diag', el guion suelto separa, el (T1) sobra. Partiendo por
    # espacios a secas, 'P30(CS) A/S Diag' se convertia en 'P30(CS)' + 'A/S' + un 'Diag'
    # que no existe.
    if field in LOV_MULTIVALUE:
        catalog = cfg.get("lov_catalog")
        entero = canonical_code(entity, text, cfg)
        if catalog is None or entero.upper() in catalog.get(entity, {}):
            return resolve_lov_single(field, text, cfg, ep, sheet, row, master)

        # Se trocea 'entero', no 'text': la tabla de grafias puede ser justo lo que
        # separa dos codigos pegados ('FP+AnMCAnRW' -> 'FP+AnMC AnRW'), y partiendo el
        # texto original ese arreglo no llegaria a aplicarse nunca.
        noise = cfg.get("code_noise_tokens", {}).get(entity)
        partes = [canonical_code(entity, part, cfg) for part in code_tokens(entero, noise)]
        conocidos = catalog.get(entity, {})
        if partes and all(part.upper() in conocidos for part in partes):
            vistos = []
            for part in partes:                      # 'S/A S/A' es uno, no dos
                exacto = conocidos[part.upper()]     # la grafia del catalogo, no la del origen
                if exacto.upper() not in {v.upper() for v in vistos}:
                    vistos.append(exacto)
            return LOV_SEPARATOR.join(vistos), False

    return resolve_lov_single(field, text, cfg, ep, sheet, row, master)


def canonical_code(entity, text, cfg):
    """El codigo que declara aliases.yml para esta grafia, o el mismo texto."""
    text = normalize_code(text)
    table = cfg.get("code_canonical", {}).get(entity, {})
    upper = text.upper()
    for raw, canonical in table.items():
        if squash(raw).upper() == upper:
            return canonical
    return text


def resolve_lov_single(field, text, cfg, ep, sheet, row, master: Master):
    """Un solo codigo: canonicaliza y comprueba que el catalogo lo tiene habilitado."""
    if not text:
        return text, False

    entity = LOV_ENTITY[field]

    # 'NON DEFINED', 'N.D.', 'U.S. N.D.', 'PENDIENTE'... no son codigos: son la forma de
    # escribir "aqui no hay dato". La misma lista que impide que entren en el catalogo
    # (code_rejections) los convierte aqui en el hueco que son. Dejarlos pasar los sacaria
    # en NO_RECONOCIDO como si faltara una LOV por declarar, que es justo lo contrario.
    if any(squash(marker).upper() == text.upper() for marker in cfg.get("code_rejections", [])):
        return "", False

    # La misma errata mecanica que corrige el catalogo: 'P50 (CS)' es 'P50(CS)'.
    text = normalize_code(text)

    # La misma tabla que usa build_lov_master.py: si alli 'FW25' es 'FW-25', aqui tambien.
    # Tenerla en un solo sitio y aplicarla en uno solo era el fallo: el catalogo quedaba
    # canonicalizado y las referencias de los perfiles no.
    table = cfg.get("code_canonical", {}).get(entity, {})
    upper = text.upper()
    for raw, canonical in table.items():
        if squash(raw).upper() == upper:
            text, upper = canonical, canonical.upper()
            break

    catalog = cfg.get("lov_catalog")
    if catalog is None:
        return text, False
    if upper in catalog.get(entity, {}):
        return catalog[entity][upper], False  # la grafia del catalogo: findByCode distingue

    # 'AnM-R AnM-R', 'AnRW/Tunnel AnRW/Tunnel': no son dos valores, es uno escrito dos
    # veces. Se colapsa solo cuando TODAS las partes son identicas, asi que no puede
    # elegir por su cuenta entre dos codigos distintos —eso si es una decision humana— ni
    # romper un codigo que lleve espacio, como 'T-SIGN FOUND.'.
    parts = text.split()
    if len(parts) > 1 and len({p.upper() for p in parts}) == 1:
        single = parts[0]
        if single.upper() in catalog.get(entity, {}):
            master.discard(motivo=f"{entity}: codigo repetido en la celda", ep=ep,
                           hoja=sheet, fila=row, detalle=text)
            return catalog[entity][single.upper()], False

    master.unrecognised(f"codigo sin {entity} habilitado", text, ep, sheet, row)
    return "", True


# El plano de una hoja: sus filas y donde cae cada cosa. Se resuelve UNA vez por hoja
# aunque la hoja lleve varios tramos declarados; antes se resolvia una vez por tramo.
TrackLayout = collections.namedtuple(
    "TrackLayout", "sheet rows header_index single multi unmapped")


def track_layout(ws, ep, cfg, master: Master):
    """Plano de la hoja, o None si no hay cabecera o no hay columna de perfil."""
    sheet = ws.title
    rows = list(ws.iter_rows(min_row=1, max_row=min(ws.max_row, MAX_ROWS_TRACK),
                             max_col=TRACK_DATA_MAX_COL, values_only=True))
    header_index = find_header_row(rows)
    if header_index is None:
        master.discard(motivo="hoja sin cabecera reconocible", ep=ep, hoja=sheet, fila=1)
        return None

    single, multi, unmapped = resolve_columns(rows[header_index], cfg, ep, sheet, master)
    if "PROFILE_ID" not in single:
        master.unrecognised("hoja sin columna PROFILE", sheet, ep, sheet, header_index + 1)
        return None

    return TrackLayout(sheet, rows, header_index, single, multi, unmapped)


def profile_rows(layout: TrackLayout, start=None, end=None):
    """Numeros de fila (los que enseña Excel) que llevan un perfil de verdad."""
    first = layout.header_index + 1 if start is None else start
    last = len(layout.rows) if end is None else end
    found = []
    for offset in range(first, last):
        raw_id = cell(layout.rows[offset], layout.single["PROFILE_ID"])
        if not is_blank(raw_id) and not is_noise(squash(raw_id)):
            found.append(offset + 1)
    return found


def ranges_text(numbers):
    """[121, 122, 123, 130] -> '121-123, 130'. Un listado de 79 filas no lo lee nadie."""
    grupos, inicio, previo = [], None, None
    for number in numbers:
        if inicio is None:
            inicio = previo = number
        elif number == previo + 1:
            previo = number
        else:
            grupos.append((inicio, previo))
            inicio = previo = number
    if inicio is not None:
        grupos.append((inicio, previo))
    return ", ".join(str(a) if a == b else f"{a}-{b}" for a, b in grupos)


def check_sheet_coverage(layout: TrackLayout, ep, declarations, master: Master):
    """Toda fila con perfil tiene que caer en UN tramo declarado. Ni cero, ni dos.

    Solo aplica a las hojas que se cortan con 'rows'. Sin esto, declarar [4, 120] y
    [200, 400] en una hoja que llega a la 400 se traga las 79 filas de en medio sin
    decir nada: el maestro sale con menos perfiles y cuadra consigo mismo, que es la
    peor forma de perder datos. Y al reves, dos tramos que se pisan cargan el mismo
    perfil en dos vias.
    """
    tramos = [(decl["rows"][0], decl["rows"][1]) for decl in declarations
              if decl.get("rows") and not decl.get("skip")]
    if not tramos:
        return

    veces = collections.Counter()
    for first, last in tramos:
        veces.update(range(first, last + 1))

    todas = profile_rows(layout)
    fuera = [number for number in todas if veces[number] == 0]
    repetidas = [number for number in todas if veces[number] > 1]

    if fuera:
        master.unrecognised("filas con perfil fuera de los tramos declarados",
                            ranges_text(fuera), ep, layout.sheet, fuera[0])
    if repetidas:
        master.unrecognised("filas con perfil en dos tramos a la vez",
                            ranges_text(repetidas), ep, layout.sheet, repetidas[0])


def read_track(ws, ep, decl, cfg, master: Master, layout: TrackLayout = None):
    """Vuelca una hoja (o el tramo declarado de una hoja) al maestro."""
    if layout is None:
        layout = track_layout(ws, ep, cfg, master)
        if layout is None:
            return 0, 0

    sheet = layout.sheet
    track_name = decl["name"]
    rows, header_index = layout.rows, layout.header_index
    single, multi, unmapped_cols = layout.single, layout.multi, layout.unmapped

    # La fila siguiente a la cabecera es la subcabecera de grupos (M1/M2/M3): no trae
    # identificador de perfil, asi que se descarta sola por el filtro de mas abajo.
    start, end = header_index + 1, len(rows)
    if decl.get("rows"):
        declared_first, declared_last = decl["rows"]
        start, end = max(start, declared_first - 1), min(end, declared_last)

    profiles = cantilevers = 0
    # (via, profileId, KP) es la clave natural del perfil desde V18. El identificador solo
    # no basta: una via puede llevar dos tramos concatenados con la numeracion reiniciada
    # —'HR Track 1' de EP9A repite 47 identificadores— y ahi '5-1.01' son DOS mastiles, uno
    # en el KP 5421 y otro en el 5017. El KP es lo que los distingue.
    #
    # Lo que sigue chocando es la fila que repite identificador Y kp: eso ya no es un tramo
    # nuevo, es un error del origen (en EP9A hay uno, '8-1.12' en el KP 8447, con distinto
    # tipo de poste en cada aparicion). Se carga la primera y la siguiente sale marcada.
    seen_keys = set()

    # Posicion a lo largo de la via, que es lo que ordena los perfiles desde V18: con dos
    # tramos concatenados el KP no vale, porque el segundo reinicia la kilometracion.
    position = 0

    # Primera pasada, solo para el KP: el de un perfil sin KP sale de sus DOS vecinos, y el
    # siguiente aun no se ha leido cuando se llega a el. Lo que se anote aqui no cuenta:
    # la pasada de verdad vuelve a leer cada KP y dice lo que haya que decir.
    entries, entry_of = [], {}
    for offset in range(start, end):
        code = squash(cell(rows[offset], single["PROFILE_ID"]))
        if (is_blank(cell(rows[offset], single["PROFILE_ID"])) or is_noise(code)
                or is_legend_note(code) or is_kp_note(code)):
            continue
        raw_kp = track_kp(cell(rows[offset], single.get("KP")))
        kp, _ = fit_numeric("KP", raw_kp, ep=ep, sheet=sheet, row=offset + 1, master=Master())
        kp = kp if kp is not None else origin_kp(raw_kp, len(entries))
        entry_of[offset] = len(entries)
        entries.append((code, kp, is_blank(raw_kp)))
    supposed = supposed_kps(entries)

    for offset in range(start, end):
        row = rows[offset]
        raw_id = cell(row, single["PROFILE_ID"])
        code = squash(raw_id)
        if is_blank(raw_id) or is_noise(code):
            continue

        number = offset + 1                       # el numero que enseña Excel
        if is_legend_note(code):
            master.discard(motivo="nota de la leyenda, no es un perfil", ep=ep, hoja=sheet,
                           fila=number, detalle=code)
            continue
        if is_kp_note(code):
            master.discard(motivo="nota de KP, no es un perfil", ep=ep, hoja=sheet,
                           fila=number, detalle=code)
            continue
        review = False
        record = {"EP": ep, "VIA": track_name, "PROFILE_ID": code[:50],
                  "HOJA_ORIGEN": sheet, "FILA_ORIGEN": number}
        if len(code) > 50:
            master.discard(motivo="PROFILE_ID mas largo de 50", ep=ep, hoja=sheet,
                           fila=number, detalle=code)
            review = True

        raw_kp = track_kp(cell(row, single.get("KP")))
        kp, bad = fit_numeric("KP", raw_kp, ep=ep, sheet=sheet, row=number, master=master)
        if kp is None:
            kp = origin_kp(raw_kp, entry_of[offset])
        supposed_kp = False
        if kp is None:
            kp = apply_supposed_kp(supposed, entry_of[offset], code=code, ep=ep, sheet=sheet,
                                   row=number, master=master)
            supposed_kp = kp is not None      # sale, pero desactivado: el KP no es del origen
            bad = bad or supposed_kp
        record["KP"] = kp
        review = review or bad

        # El vano vive en la fila INTERMEDIA, entre este perfil y el siguiente.
        span_value = cell(row, single.get("SPAN"))
        if is_blank(span_value):
            span_value = lookahead(rows, offset, end, single, "SPAN")
        span, bad = fit_numeric("SPAN", span_value, ep=ep, sheet=sheet, row=number,
                                master=master)
        record["SPAN"] = span
        review = review or bad

        for field in ("HEIGHT_CANTILEVER_SUPPORT", "POLE_GAUGE_LOCATION", "RAIL_POLE_DISTANCE"):
            value, bad = fit_numeric(field, cell(row, single.get(field)), ep=ep,
                                     sheet=sheet, row=number, master=master)
            record[field] = value
            review = review or bad

        for field in PROFILE_LOV_FIELDS:
            raw = cell(row, single.get(field))
            text = squash(raw)
            text = "" if is_blank(raw) or is_noise(text) else text
            record[field], sin_resolver = resolve_lov(field, text, cfg, ep, sheet,
                                                      number, master)
            review = review or sin_resolver

        position += 1
        emit_profile(record, code=code, kp=kp, review=review, seen_keys=seen_keys,
                     position=position, cfg=cfg, ep=ep, sheet=sheet, number=number,
                     master=master, supposed_kp=supposed_kp)
        profiles += 1

        cantilevers += read_cantilevers(row, multi, cfg, record, ep, sheet,
                                        number, master,
                                        support=row_support(row, single, unmapped_cols))
        collect_unmapped(rows, offset, end, unmapped_cols, record, master)

    return profiles, cantilevers


def emit_profile(record, *, code, kp, review, seen_keys, position, cfg, ep, sheet, number,
                 master: Master, supposed_kp=False):
    """Cierra un perfil y lo escribe en el maestro. Lo comparten los dos lectores.

    Aqui esta lo que no depende del formato del origen: la clave natural
    (via, profileId, kp), el orden dentro de la via, el estado por defecto y la decision
    de ENABLED / REVISAR.

    ``supposed_kp`` dice que el KP no es del origen sino la media de sus vecinos: el perfil
    sale con el, pero desactivado (ver SUPPOSED_KP_REASON), y sus mensulas con el.
    """
    key = (code.upper(), None if kp is None else str(kp))
    duplicated = key in seen_keys
    if duplicated:
        master.discard(motivo="PROFILE_ID y KP repetidos dentro de la via", ep=ep,
                       hoja=sheet, fila=number, detalle=f"{record['VIA']} / {code} / kp {kp}")
        review = True
    seen_keys.add(key)

    record["ORDEN"] = position
    record["PROFILE_STATUS"] = cfg_default_status(cfg, ep)
    record["ENABLED"] = ("SI" if (record["PROFILE_ID"] and kp is not None
                                  and not duplicated and not supposed_kp) else "NO")
    record["REVISAR"] = "SI" if review or record["ENABLED"] == "NO" else "NO"
    master.profiles.append(record)


def lookahead(rows, offset, end, single, field):
    """Primer valor del campo en las filas intermedias hasta el perfil siguiente."""
    index = single.get(field)
    if index is None:
        return None
    for ahead in range(offset + 1, end):
        row = rows[ahead]
        if not is_blank(cell(row, single["PROFILE_ID"])):
            return None
        value = cell(row, index)
        if not is_blank(value):
            return value
    return None


def fallback_cantilever_type(values, support, cfg, ep, sheet, number, master: Master):
    """Tipo de mensula para un hueco que trae medidas propias y no trae tipo.

    Devuelve (codigo, explicacion) o (None, None) cuando no hay que suponer nada.

    La prueba de que ahi hay una mensula son las medidas que NO se rellenan donde no la
    hay: desviacion, altura de catenaria, elevacion del hilo, deflexion y el brazo. Los
    dos que quedan fuera —cwHeight y armAngle— aparecen igual en postes sin mensula:
    el primero es un valor de proyecto repetido a lo largo del tramo y el segundo es
    calculado. Un hueco que SOLO trae esos dos se sigue tirando entero.

    El codigo sale de la columna 'Supports' de la misma fila cuando esta lo nombra:
    'OCR SUPPORT' es catenaria rigida (Overhead Conductor Rail) y su mensula es 'OCR',
    que ya esta en el catalogo. Si no, el marcador 'UNKNOWN', que existe justamente
    para que la mensula pueda entrar con su relacion obligatoria resuelta.
    """
    rules = cfg.get("cantilever_type_fallback")
    if not rules:
        return None, None

    evidence = rules.get("evidence", [])
    if not any(not is_blank(values.get(field)) for field in evidence):
        return None, None

    texto = squash(support)
    for declared, code in (rules.get("by_support") or {}).items():
        if squash(declared).upper() == texto.upper():
            resuelto, _ = resolve_lov("CANTILEVER_TYPE", code, cfg, ep, sheet, number, master)
            if resuelto:
                return resuelto, f"Supports={texto}"

    code = rules.get("default")
    resuelto, _ = resolve_lov("CANTILEVER_TYPE", code, cfg, ep, sheet, number, master)
    return (resuelto, "sin declarar en el origen") if resuelto else (None, None)


def column_value(row, columns, header):
    """Valor de una columna del origen buscada por su cabecera, sin importar mayusculas.

    Sirve para leer una columna que NO tiene campo en el maestro cuando hace falta para
    decidir sobre otra que si lo tiene.
    """
    for name, index in columns.items():
        if squash(name).upper() == header.upper():
            return cell(row, index)
    return None


def row_support(row, single, unmapped):
    """Lo que escribe la columna 'Supports' en la fila, tal cual.

    Es el tipo de soporte del perfil (SUPPORT_TYPE) desde que dejo de ir a NO_MAPEADO, y
    buscarla solo entre las columnas sin mapear dejo de encontrarla: la regla de la
    catenaria rigida no actuaba, y las 58 mensulas de EP6 / TSA-THA con 'OCR SUPPORT'
    salian UNKNOWN en vez de OCR. Se lee la celda y no el codigo resuelto, porque la regla
    compara con lo que escribe el origen. Sin esa columna, la sin mapear de antes.
    """
    if "SUPPORT_TYPE" in single:
        return cell(row, single["SUPPORT_TYPE"])
    return column_value(row, unmapped, "Supports")


def read_cantilevers(row, multi, cfg, profile, ep, sheet, number, master: Master,
                     support=None):
    """Hasta tres mensulas por perfil, una por slot ocupado."""
    arm_types = cfg["steady_arm_types"]
    written = 0
    for slot in range(CANTILEVER_SLOTS):
        values = {}
        for field, indexes in multi.items():
            values[field] = cell(row, indexes[slot])

        if all(is_blank(v) for v in values.values()):
            continue

        raw_type = values.get("CANTILEVER_TYPE")
        type_code = squash(raw_type)
        type_code = "" if is_blank(raw_type) or is_noise(type_code) else type_code
        cantilever_type, review = resolve_lov(
            "CANTILEVER_TYPE", type_code, cfg, ep, sheet, number, master)

        # SIN TIPO NO HAY MENSULA, y sin mensula no hay nada suyo que guardar.
        #
        # El slot puede venir con medidas —desviacion, altura de catenaria, hasta un tipo
        # de brazo— y la celda del tipo vacia o con el marcador '-'. Eso no es una mensula
        # a la que le falte un dato: es que ahi NO hay mensula, y lo que aparezca en las
        # demas columnas de ese slot es ruido de la hoja. Si un perfil lleva mensula en M1
        # y M2, un valor suelto en M3 esta mal puesto.
        #
        # Un poste sin ninguna mensula es normal —hace de anclaje, por ejemplo— y entonces
        # no tiene ni parametros de mensula ni brazo. Es el mismo caso, con las tres vacias.
        #
        # Se tira el slot ENTERO, con sus medidas y su brazo, y se anota en DESCARTADOS
        # con lo que se tira: 348 slots del maestro estaban asi, y antes salian como una
        # mensula ENABLED=NO que arrastraba unos valores que no describen nada.
        if not cantilever_type:
            tirado = ", ".join(
                f"{field}={squash(value)}" for field, value in values.items()
                if field != "CANTILEVER_TYPE" and not is_blank(value))

            # ...SALVO que el hueco traiga una medida que solo tiene sentido con una
            # mensula puesta. Entonces la mensula ESTA y lo que falta es su nombre, que
            # no es lo mismo. Tirarla perdia 217 mensulas descritas por completo.
            cantilever_type, supuesto = fallback_cantilever_type(
                values, support, cfg, ep, sheet, number, master)
            if not cantilever_type:
                master.discard(
                    motivo="slot sin tipo de mensula: ahi no hay mensula",
                    ep=ep, hoja=sheet, fila=number,
                    detalle=f"{profile['PROFILE_ID']} slot {slot + 1}"
                            + (f": se tira {tirado}" if tirado else ""))
                continue
            master.discard(
                motivo=f"tipo de mensula supuesto: {supuesto}",
                ep=ep, hoja=sheet, fila=number,
                detalle=f"{profile['PROFILE_ID']} slot {slot + 1}"
                        f" -> {cantilever_type} ({tirado})")
            review = True      # la mensula entra, pero senalada: el tipo no es del origen

        # ORDEN y no solo PROFILE_ID: una via con dos tramos concatenados repite el
        # identificador, asi que sin el orden las mensulas de los DOS perfiles se
        # agruparian juntas y cada uno se llevaria las del otro.
        record = {"EP": ep, "VIA": profile["VIA"], "PROFILE_ID": profile["PROFILE_ID"],
                  "ORDEN": profile["ORDEN"], "SLOT": slot + 1, "FILA_ORIGEN": number,
                  "CANTILEVER_TYPE": cantilever_type}

        for field in ("STAGGER", "CATENARY_HEIGHT", "CW_ELEVATION", "CW_HEIGHT",
                      "WIND_DEFLECTION", "ARM_ANGLE"):
            value, bad = fit_numeric(field, values.get(field), ep=ep, sheet=sheet,
                                     row=number, master=master)
            record[field] = value
            review = review or bad

        arm_type, arm_length, reason = split_steady_arm(
            values.get("STEADY_ARM"), arm_types, cfg.get("steady_arm_type_aliases"))
        if reason:
            master.discard(motivo=f"STEADY_ARM: {reason}", ep=ep, hoja=sheet,
                           fila=number, detalle=squash(values.get("STEADY_ARM")))
            review = True
        record["STEADY_ARM_TYPE"], sin_resolver = resolve_lov(
            "STEADY_ARM_TYPE", arm_type or "", cfg, ep, sheet, number, master)
        review = review or sin_resolver
        record["STEADY_ARM_LENGTH"] = arm_length

        # Aqui ya hay tipo; lo que queda por mirar es el perfil. El importador agrupa las
        # mensulas por (EP, via, ORDEN) y solo escribe las del perfil que esta cargando,
        # asi que una mensula de un perfil ENABLED=NO no llegaba nunca a la base de datos
        # y el maestro seguia contandola como cargable: cuatro decian SI y no podian entrar.
        record["ENABLED"] = "SI" if profile["ENABLED"] == "SI" else "NO"
        record["REVISAR"] = "SI" if review or record["ENABLED"] == "NO" else "NO"
        master.cantilevers.append(record)
        written += 1

    return written


def read_synoptic_track(ws, ep, decl, cfg, master: Master, layout=None, records=None,
                        sheet=None):
    """Vuelca UNA via de un workbook sinoptico al maestro.

    El plano de la hoja y la clasificacion de sus filas los hace synoptic.py; aqui se
    aplica lo mismo que a una hoja HR Track: cada codigo se traduce al catalogo, se
    comprueba que exista habilitado, los numeros se ajustan a su columna y el perfil se
    cierra con emit_profile. ``records`` son los apoyos ya leidos (los de una via que sale
    de dos hojas traen cada uno la suya); sin ellos se leen de ``ws``. Devuelve
    (perfiles, mensulas), como read_track.
    """
    if records is None:
        if layout is None:
            layout = synoptic_layout(ws, ep, cfg, master)
            if layout is None:
                return 0, 0
        block_name = squash(decl["block"]).upper()
        sheet = f"{layout.sheet} / {block_name}"
        records = synoptic_records(layout, block_name, cfg)
    track_sheet = sheet
    track_name = decl["name"]
    declared_coordinates = track_coordinates(decl, ep)
    seen_keys, position = set(), 0
    profiles = cantilevers = 0

    # El KP supuesto, como en una hoja HR Track: la media de los dos apoyos contiguos.
    entries, entry_of = [], {}
    for position_in_block, item in enumerate(records):
        if item["kind"] != "profile":
            continue
        kp_value = item["kp"] if item["kp"] is not None else item["kp_raw"]
        kp, _ = fit_numeric("KP", kp_value, ep=ep, sheet=track_sheet, row=item["number"],
                            master=Master())
        kp = kp if kp is not None else origin_kp(kp_value, len(entries))
        entry_of[position_in_block] = len(entries)
        entries.append((item["code"], kp, is_blank(kp_value)))
    supposed = supposed_kps(entries)

    for position_in_block, item in enumerate(records):
        number = item["number"]
        sheet = item.get("sheet") or track_sheet
        if item["kind"] == "landmark":
            master.discard(motivo="hito de trazado, no es un apoyo", ep=ep, hoja=sheet,
                           fila=number, detalle=item["code"])
            continue
        if item["kind"] == "footnote":
            master.discard(motivo="fila fuera del bloque de datos", ep=ep, hoja=sheet,
                           fila=number, detalle=item["detail"])
            continue
        if item["kind"] == "orphan":
            master.discard(motivo="fila con KP y sin apoyo: no se suma al apoyo anterior",
                           ep=ep, hoja=sheet, fila=number, detalle=item["detail"])
            continue

        code = item["code"]
        review = False
        for motivo, detalle in item.get("notes") or ():
            master.discard(motivo=motivo, ep=ep, hoja=sheet, fila=number, detalle=detalle)
        record = {"EP": ep, "VIA": track_name, "PROFILE_ID": code[:50],
                  "HOJA_ORIGEN": sheet, "FILA_ORIGEN": number}
        if len(code) > 50:
            master.discard(motivo="PROFILE_ID mas largo de 50", ep=ep, hoja=sheet,
                           fila=number, detalle=code)
            review = True

        # El KP ya viene interpretado ('1+118,8' son 1118,8 m); si no se pudo, se pasa
        # la celda tal cual para que fit_numeric diga que no es un numero.
        kp_value = item["kp"] if item["kp"] is not None else item["kp_raw"]
        kp, bad = fit_numeric("KP", kp_value, ep=ep, sheet=sheet, row=number, master=master)
        if kp is None:
            kp = origin_kp(kp_value, entry_of[position_in_block])
        supposed_kp = False
        if kp is None:
            kp = apply_supposed_kp(supposed, entry_of[position_in_block], code=code, ep=ep,
                                   sheet=sheet, row=number, master=master)
            supposed_kp = kp is not None
            bad = bad or supposed_kp
        record["KP"] = kp
        review = review or bad

        span, bad = fit_numeric("SPAN", item["span"], ep=ep, sheet=sheet, row=number,
                                master=master)
        record["SPAN"] = span
        review = review or bad

        # 'Implantação' viene en metros y el campo es en milimetros.
        distance = item["rail_pole_distance"]
        metres = to_decimal(distance) if not is_blank(distance) else None
        record["RAIL_POLE_DISTANCE"], bad = fit_numeric(
            "RAIL_POLE_DISTANCE", metres * 1000 if metres is not None else distance,
            ep=ep, sheet=sheet, row=number, master=master)
        review = review or bad
        for field in ("HEIGHT_CANTILEVER_SUPPORT", "POLE_GAUGE_LOCATION"):
            record[field] = None

        # 'Coord. X' / 'Coord. Y' son metros PT-TM06 y el campo es latitud y longitud. Lo que
        # no se puede situar no se adivina: el perfil sale sin coordenadas, el motivo va a
        # DESCARTADOS y lo que decia la celda se conserva en NO_MAPEADO.
        coordinates = item.get("coordinates") or {}
        if code in declared_coordinates:
            # Lo que el libro no trae y el plano si (topology.yml, 'coordinates' de la via).
            # Solo rellena un hueco: si el libro ya dice algo de ese apoyo, la declaracion
            # sobra y se quita, en vez de decidir aqui cual de las dos manda.
            if any(not is_blank(coordinates.get(field)) for field in COORDINATE_FIELDS):
                raise ValueError(
                    "%s / %s: %s tiene coordenadas en el libro y tambien en 'coordinates' de "
                    "topology.yml; se quita de topology.yml" % (ep, track_name, code))
            coordinates = dict(zip(COORDINATE_FIELDS, declared_coordinates.pop(code)))
        record["LATITUDE"], record["LONGITUDE"], motivo = profile_coordinates(
            coordinates.get("COORD_X"), coordinates.get("COORD_Y"))
        if motivo:
            master.discard(motivo=motivo, ep=ep, hoja=sheet, fila=number,
                           detalle="%s: Coord. X = %s, Coord. Y = %s" % (
                               code, squash(coordinates.get("COORD_X")) or "(vacia)",
                               squash(coordinates.get("COORD_Y")) or "(vacia)"))
            for field, label in zip(COORDINATE_FIELDS, COORDINATE_LABELS):
                if not is_blank(coordinates.get(field)):
                    master.unmapped.append({
                        "EP": ep, "VIA": track_name, "PROFILE_ID": record["PROFILE_ID"],
                        "COLUMNA": label, "VALOR": squash(coordinates.get(field)),
                        "FILA_ORIGEN": number})
            review = True

        for field in PROFILE_LOV_FIELDS:
            record[field] = ""
        for field in SINGLE_LOV_FIELDS:
            translated = translate_single(field, item["single"][field], cfg)
            record[field], sin_resolver = resolve_lov_single(field, translated, cfg, ep,
                                                             sheet, number, master)
            review = review or sin_resolver

        # Los campos multivalor se reparten por codigo: la funcion del apoyo y el
        # seccionamiento van a SECTIONING (salvo lo que la tabla reasigna), y
        # 'Equipamentos associados' se reparte entre ANCHORAGE y SECTIONING_FEEDING.
        by_field = collections.defaultdict(list)
        for field in MULTI_FIELDS:
            translated = translate_codes(field, item["multi"][field], cfg)
            for target, code_ in translated.codes:
                by_field[target].append(code_)
            for piece, row_number in translated.rejected:
                master.discard(motivo=f"errata del origen: {piece!r} no es un codigo",
                               ep=ep, hoja=sheet, fila=row_number, detalle=field)
                review = True
            for value, row_number, label in translated.noise:
                master.unmapped.append({
                    "EP": ep, "VIA": track_name, "PROFILE_ID": record["PROFILE_ID"],
                    "COLUMNA": label, "VALOR": value, "FILA_ORIGEN": row_number})
            for piece, row_number in translated.unrouted:
                master.unrecognised(f"codigo sin destino en {field}", piece, ep, sheet,
                                    row_number)
                review = True
        for target, codes in by_field.items():
            resolved = []
            for code_ in codes:
                exact, sin_resolver = resolve_lov_single(target, code_, cfg, ep, sheet,
                                                         number, master)
                review = review or sin_resolver
                if exact and exact.upper() not in {v.upper() for v in resolved}:
                    resolved.append(exact)
            record[target] = LOV_SEPARATOR.join(resolved)

        position += 1
        emit_profile(record, code=code, kp=kp, review=review, seen_keys=seen_keys,
                     position=position, cfg=cfg, ep=ep, sheet=sheet, number=number,
                     master=master, supposed_kp=supposed_kp)
        profiles += 1

        # Las dos mensulas del apoyo, con el tipo ya traducido, por el mismo camino que
        # las hojas HR Track: sin tipo pero con medidas, el fallback decide (OCR cuando
        # el soporte es de catenaria rigida).
        slots = []
        for values in item["cantilever"]:
            slot = dict(values)
            slot["CANTILEVER_TYPE"] = translate_single("CANTILEVER_TYPE", values["CANTILEVER_TYPE"], cfg)
            slots.append(slot)
        row = []
        multi = {}
        for field in ("CANTILEVER_TYPE", "STAGGER", "CW_HEIGHT"):
            multi[field] = []
            for slot in slots:
                multi[field].append(len(row))
                row.append(slot[field])
            multi[field].append(None)
        cantilevers += read_cantilevers(row, multi, cfg, record, ep, sheet, number, master,
                                        support=record["SUPPORT_TYPE"])

        for label, value, row_number in item["unmapped"]:
            master.unmapped.append({
                "EP": ep, "VIA": track_name, "PROFILE_ID": record["PROFILE_ID"],
                "COLUMNA": label, "VALOR": value, "FILA_ORIGEN": row_number})

    if declared_coordinates:
        raise ValueError("%s / %s: 'coordinates' de topology.yml nombra apoyos que la via no "
                         "tiene: %s" % (ep, track_name, ", ".join(sorted(declared_coordinates))))
    return profiles, cantilevers


def collect_unmapped(rows, offset, end, unmapped_cols, profile, master: Master):
    """Guarda las columnas reales que hoy no tienen campo en el dominio.

    No se descartan: conservarlas aqui hace que ampliar el modelo mas adelante sea un
    cambio de esquema y un mapper, y no volver a analizar 60 MB de Excel.
    """
    for label, index in unmapped_cols.items():
        value = rows[offset][index] if index < len(rows[offset]) else None
        if is_blank(value):
            continue
        master.unmapped.append({
            "EP": profile["EP"], "VIA": profile["VIA"],
            "PROFILE_ID": profile["PROFILE_ID"], "COLUMNA": label,
            "VALOR": squash(value), "FILA_ORIGEN": profile["FILA_ORIGEN"],
        })


def cfg_default_status(cfg, ep):
    """Estado por defecto del perfil, con la posibilidad de fijarlo por EP."""
    per_ep = cfg.get("execution_packages", {}).get(ep, {}).get("profile_status")
    return per_ep or cfg.get("defaults", {}).get("profile_status", "DEFINITIVE")


# --------------------------------------------------------------------------------
# Siembra de topology.yml
# --------------------------------------------------------------------------------

def sheet_title(ws):
    """Titulo legible de la celda A1, que expande las abreviaturas del nombre de hoja.

    'HR Track 1 HER' -> 'TRACK 1 HERZLIYA'. Es una SEMILLA, no una fuente de verdad:
    EP14B/HR Track 6 dice 'TRACK 5' y EP4/HR TRACK 4 KFA dice 'TRACK 04 KFA'.
    """
    for row in ws.iter_rows(min_row=1, max_row=1, max_col=6, values_only=True):
        for value in row:
            text = squash(value)
            if text:
                return text
    return ""


def seed_topology(folder, output):
    """Escribe un topology.yml inicial para que un humano lo corrija.

    Todo sale marcado: el nombre viene de A1, que miente en cuatro hojas, y la
    estacion no se puede deducir de ninguna parte.
    """
    files = discover(folder)
    if not files:
        print(f"ERROR: no hay workbooks en {folder}", file=sys.stderr)
        return 2

    lines = [
        "# Declaracion de la topologia de los workbooks.",
        "#",
        "# Aqui vive lo que NO esta en los ficheros y solo puede decir una persona:",
        "# los metadatos de cada Execution Package, que via es cada hoja, si esa via",
        "# cuelga de una estacion o directamente del paquete, y donde se parte una hoja",
        "# que en realidad lleva dos tramos concatenados.",
        "#",
        "# Generado con --seed-topology. TODAS las entradas necesitan repaso:",
        "#   - 'name' viene de la celda A1, que miente en cuatro hojas.",
        "#   - 'station: null' es el valor de arranque, NO una afirmacion. Sin estacion es",
        "#     una respuesta valida: la via cuelga del paquete de ejecucion.",
        "#   - una via LARGA atraviesa varias estaciones sin dejar de ser una via, y se",
        "#     declaran en plural: 'stations: [ZIC, BIN, HAD]'. El singular 'station: ZIC'",
        "#     sigue valiendo para la via que solo pasa por una.",
        "#   - cada estacion del paquete puede decir su nombre completo, el que ensenan",
        "#     las listas: '- MOM: \"Modi'n Merkaz\"'. La clave (MOM) es su codigo.",
        "#   - 'rows: [primera, ultima]' solo hace falta cuando una hoja lleva mas de un",
        "#     tramo. EP9A / HR Track 1 y HR Track 2 son el caso conocido.",
        "#   - 'skip: motivo' para una hoja que no hay que importar.",
        "#",
        "# Una hoja HR Track sin declarar hace terminar el generador con codigo != 0.",
        "",
        "defaults:",
        "  profile_status: DEFINITIVE",
        "",
        "execution_packages:",
    ]

    for path in files:
        ep = os.path.splitext(os.path.basename(path))[0]
        wb = openpyxl.load_workbook(path, read_only=True, data_only=True)
        try:
            lines += [
                f"  {ep}:",
                f"    file: {os.path.basename(path)}",
                f'    name: "{ep}"                  # REVISAR: nombre real del paquete',
                "    initial_package: false        # REVISAR",
                "    length: 0                     # REVISAR: longitud en metros",
                "    start_date: 1970-01-01        # REVISAR",
                "    end_date: 1970-01-01          # REVISAR",
                '    company_identification_number: ""   # REVISAR: NIF de la empresa',
                "    stations: []                  # REVISAR: estaciones del paquete",
                "    tracks:",
            ]
            for ws in wb.worksheets:
                if not is_track_sheet(ws.title):
                    continue
                title = sheet_title(ws) or ws.title
                lines += [
                    f'      - sheet: "{ws.title}"',
                    f'        name: "{title}"          # REVISAR: derivado de A1',
                    "        station: null            # REVISAR",
                ]
        finally:
            wb.close()

    with open(output, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")

    print(f"Escrito {output}. Repasa las entradas marcadas REVISAR antes de generar.")
    return 0


# --------------------------------------------------------------------------------
# Escritura del maestro
# --------------------------------------------------------------------------------

SHEETS = {
    "EPS": ["EP", "NOMBRE", "INITIAL_PACKAGE", "LENGTH", "START_DATE", "END_DATE",
            "COMPANY_ID_NUMBER", "ENABLED"],
    "STATIONS": ["EP", "NOMBRE", "NOMBRE_COMPLETO"],
    "TRACKS": ["EP", "NOMBRE", "ESTACIONES", "ENABLED", "HOJA_ORIGEN", "FILA_INICIO", "FILA_FIN"],
    "PROFILES": ["EP", "VIA", "PROFILE_ID", "KP", "ORDEN", "PROFILE_STATUS",
                 "SECTIONING", "ANCHORAGE", "ANCHORAGE_FOUNDATION", "FOUNDATION",
                 "POLE_TYPE", "PORTAL", "RETURN_SUPPORT", "SECTIONING_FEEDING",
                 "SUPPORT_TYPE", "ASSEMBLY_CONFIGURATION", "SPAN", "HEIGHT_CANTILEVER_SUPPORT",
                 "POLE_GAUGE_LOCATION", "RAIL_POLE_DISTANCE", "LATITUDE", "LONGITUDE",
                 "ENABLED", "REVISAR",
                 "HOJA_ORIGEN", "FILA_ORIGEN"],
    "CANTILEVERS": ["EP", "VIA", "PROFILE_ID", "ORDEN", "SLOT", "CANTILEVER_TYPE", "STAGGER",
                    "CATENARY_HEIGHT", "CW_ELEVATION", "CW_HEIGHT", "WIND_DEFLECTION",
                    "ARM_ANGLE", "STEADY_ARM_TYPE", "STEADY_ARM_LENGTH",
                    "ENABLED", "REVISAR", "FILA_ORIGEN"],
    # Las costuras para lo que falta: se escriben con cabecera y sin filas.
    "DISCONNECTORS": ["EP", "ESTACION", "VIA", "VIA_CONECTADA", "PROFILE_ID", "KP_POSTE", "NOMBRE",
                      "KP", "ON_LOAD", "NORMALLY_OPEN", "DRIVE_TYPE", "DISCONNECTOR_FUNCTION",
                      "ENABLED"],
    "SECTION_INSULATORS": ["EP", "ESTACION", "NOMBRE", "KP", "TIPO_INSTALACION",
                           "VIA", "VIA_CONECTADA", "ENABLED"],
    # Las agujas del aislador, una fila por aguja. AISLADOR es el NOMBRE de la hoja anterior.
    "SECTION_INSULATOR_SWITCHES": ["EP", "ESTACION", "AISLADOR", "CODIGO", "KP",
                                   "TANGENTE", "VIA", "ENABLED"],
    "NO_MAPEADO": ["EP", "VIA", "PROFILE_ID", "COLUMNA", "VALOR", "FILA_ORIGEN"],
    "DESCARTADOS": ["MOTIVO", "EP", "HOJA", "FILA", "DETALLE"],
    "NO_RECONOCIDO": ["TIPO", "VALOR", "EP", "HOJA", "PRIMERA_FILA", "APARICIONES"],
}

READ_ME = [
    ("CONCEPTO", "EXPLICACION"),
    ("Que es este fichero",
     "Maestro de perfiles generado desde data/workbook. Es lo unico que lee la aplicacion."),
    ("Como se regenera", "python3 data/tools/build_profile_master.py"),
    ("ENABLED", "SI/NO. Es lo unico que decide si la fila se carga en BBDD."),
    ("REVISAR", "SI cuando hace falta una decision humana. La fila sale resaltada."),
    ("HOJA_ORIGEN / FILA_ORIGEN",
     "Hoja y numero de fila del workbook, tal como los enseña Excel, para poder ir a la celda."),
    ("KP", "En metros y con signo: un poste de antes del origen de la kilometracion va en "
           "negativo, y un 0 en el primer perfil de una via es su origen (en cualquier otra fila "
           "es un hueco). Un perfil sin KP entre dos que lo tienen toma la media de los dos (los "
           "postes 'Bis') y sale DESACTIVADO: ENABLED=NO y REVISAR=SI, con sus mensulas, y en "
           "DESCARTADOS como 'KP supuesto', con sus vecinos. No se carga hasta que el origen "
           "traiga su KP: el perfil se identifica por via, PROFILE_ID y KP, y cargado con un KP "
           "supuesto se quedaria duplicado al llegar el de verdad."),
    ("SPAN", "Vano HASTA EL PERFIL SIGUIENTE, en metros. En el origen vive en la fila intermedia."),
    ("LATITUDE / LONGITUDE",
     "Coordenadas del poste en grados decimales (WGS 84), con seis decimales. Solo las trae la "
     "Linha Rubi: sus 'Coord. X' / 'Coord. Y' son metros ETRS89 / PT-TM06 y se convierten "
     "(data/tools/geodesy.py). Una coordenada que no es un numero o que cae fuera de Portugal "
     "continental no se adivina: el perfil sale sin coordenadas, con REVISAR=SI, el motivo en "
     "DESCARTADOS y la celda en NO_MAPEADO. Vacias, el importador conserva las que el perfil "
     "tuviera."),
    ("ARM_ANGLE", "Lo calcula la macro ab() del workbook. Donde el libro lo guardo como #NAME? "
                  "(recalculado sin macros) lo escribe data/tools/arm_angle.py con la misma "
                  "formula; el que la macro no puede calcular (#VALUE!) va vacio."),
    ("SLOT", "1, 2 o 3. Posicion de la mensula dentro del perfil (columnas M1/M2/M3)."),
    ("STATIONS: NOMBRE / NOMBRE_COMPLETO",
     "NOMBRE es el codigo de la estacion (MOM), el que usan TRACKS y los seccionadores. "
     "NOMBRE_COMPLETO es el que ensenan las listas (Modi'n Merkaz); vacio, la estacion se "
     "queda sin el."),
    ("Un slot sin tipo no sale",
     "Si la celda de tipo de mensula viene vacia o con '-', ahi no hay mensula: el slot "
     "entero se descarta con sus medidas y su brazo, y sale en DESCARTADOS. Un poste sin "
     "mensulas es normal, hace de anclaje."),
    ("SECTIONING / ANCHORAGE / SECTIONING_FEEDING",
     "Admiten VARIOS codigos, separados por '|'. No por espacio: hay codigos del catalogo "
     "que llevan espacios ('A/S Diag S/A', 'T-SIGN FOUND.'). Sin barra, uno solo."),
    ("Codigo vacio con REVISAR=SI",
     "El origen traia un codigo que el catalogo no tiene habilitado. Sale en NO_RECONOCIDO "
     "con su hoja y su fila; el resto del perfil se carga igual."),
    ("STEADY_ARM_TYPE / LENGTH",
     "La columna 'Arm Type' del origen trae los dos juntos ('PH-1150'). Sin longitud es normal."),
    ("DISCONNECTORS / SECTION_INSULATORS / SECTION_INSULATOR_SWITCHES",
     "El seccionamiento. Lo trae el plano, no los workbooks: build_sectioning_review.py escribe "
     "un libro de revision con estas mismas columnas, y una vez revisado se guarda como "
     "data/sectioning-review.xlsx, de donde este generador copia sus filas. Las agujas se "
     "rellenan alli en la fila de su aislador, y de ahi salen SECTION_INSULATOR_SWITCHES y el KP "
     "del aislador que no se escribio a mano: el punto medio de sus dos agujas, o el de la primera "
     "si estan a mas de 300 m. Sin ese fichero, las tres hojas salen con cabecera y sin filas."),
    ("ESTACION / NOMBRE del seccionador",
     "El seccionador se identifica por EP + NOMBRE: dos filas con el mismo nombre en el mismo EP "
     "salen en el informe de la importacion. La estacion es opcional: SIN ESTACION si no es de "
     "ninguna (en plena via, una zona neutra, una subestacion). En blanco no se carga, porque "
     "seria un olvido. Sin estacion y sin poste, su VIA es lo unico que lo situa, y tiene que ser "
     "una del EP."),
    ("PROFILE_ID / VIA / KP del seccionador",
     "Con PROFILE_ID, VIA es la via que maniobra: casi siempre la del poste, donde se busca "
     "primero (un PROFILE_ID se repite en vias distintas), y KP va vacio, porque el KP es el del "
     "poste. En un haz de vias (talleres, cocheras) cuelga a veces del poste de una via y "
     "maniobra otra, o une dos que no son la del poste: VIA es entonces la que maniobra, y el "
     "poste se busca en todo su EP. Sin PROFILE_ID (un seccionador que no esta en un poste), VIA "
     "y KP son los suyos, KP en metros."),
    ("KP_POSTE",
     "El KP del poste, en metros. Una via de dos tramos concatenados (EP9A) repite el "
     "PROFILE_ID dentro de la misma via, y un poste de enlace esta en las dos vias que se "
     "cruzan: entonces KP_POSTE dice cual es; con un solo poste con ese PROFILE_ID no se mira."),
    ("VIA_CONECTADA del seccionador",
     "La otra via de uno que pone dos en paralelo (Disc/PP, LoadB/PP), con poste o sin el; vacia "
     "en los demas. Es una via de su paquete y nunca la suya (VIA, o la del poste con VIA "
     "vacia): la fila que nombre una que no existe, o la suya, sale en el informe de la "
     "importacion. Con el poste en otra via, la del poste si puede ser la conectada."),
    ("NORMALLY_OPEN / DRIVE_TYPE",
     "Estado normal (SI = normalmente abierto, NO = normalmente cerrado) y accionamiento (MOTOR "
     "o MANUAL). Vacio es valido: el dominio no los exige."),
    ("SECTION_INSULATORS / SECTION_INSULATOR_SWITCHES",
     "El aislador de seccion y sus agujas. Hoy salen con cabecera y sin filas: el origen "
     "todavia no trae el dato. El aislador se identifica por EP + ESTACION + NOMBRE, y cada "
     "aguja se cuelga del suyo repitiendo esos tres valores en AISLADOR."),
    ("TIPO_INSTALACION",
     "TRACK_CONNECTION si el aislador separa las catenarias de DOS vias que conectan por una "
     "aguja (lo normal), IN_TRACK si esta en medio de una sola via. Un IN_TRACK no lleva "
     "VIA_CONECTADA. Vacio es valido: el dominio no lo exige."),
    ("KP del aislador y de la aguja",
     "En METROS, como el del perfil: el plano escribe '110+176' y eso son 110176. Vacio es "
     "valido; el plano rotula el KP una vez para un grupo de agujas y no lo repite en cada una."),
    ("TANGENTE",
     "SOLO el denominador: 9 para una aguja 1:9, 12 para 1:12. El numerador siempre es 1, asi "
     "que no se escribe. Se guarda el numero y no el texto para poder ordenar y comparar."),
    ("CODIGO de la aguja",
     "El identificador del plano: 'W' y un numero (W31, W110). No puede repetirse dentro del "
     "mismo aislador, que es por donde se reconoce al reimportar."),
    ("ENABLED de la aguja",
     "A diferencia del resto de hojas, aqui NO decide si la fila se carga: una aguja con NO se "
     "importa DESHABILITADA y llega asi a mantenimiento, que la imprime marcada en el parte de "
     "turno. Una aguja fuera de servicio sigue estando en el plano. Lo que borra una aguja es "
     "quitar su fila de la hoja."),
    ("NO_MAPEADO",
     "Columnas reales del origen que hoy no tienen campo en el dominio. No se importan."),
    ("DESCARTADOS", "Todo lo rechazado, con el motivo y la celda de origen."),
    ("NO_RECONOCIDO",
     "Lo que el generador no supo mapear. Si tiene filas, el maestro esta incompleto."),
]


def write_sheet(wb, name, headers, rows, review_key=None):
    ws = wb.create_sheet(name)
    ws.append(headers)
    for index in range(1, len(headers) + 1):
        cell_ = ws.cell(row=1, column=index)
        cell_.fill, cell_.font = HEADER_FILL, HEADER_FONT
        cell_.alignment = Alignment(horizontal="center")
        ws.column_dimensions[get_column_letter(index)].width = max(12, len(headers[index - 1]) + 2)
    for record in rows:
        ws.append([record.get(header) for header in headers])
        if review_key and record.get(review_key) == "SI":
            for index in range(1, len(headers) + 1):
                ws.cell(row=ws.max_row, column=index).fill = REVIEW_FILL
    ws.freeze_panes = "A2"
    if rows:
        ws.auto_filter.ref = f"A1:{get_column_letter(len(headers))}{ws.max_row}"
    return ws


SECTIONING_SHEETS = ("DISCONNECTORS", "SECTION_INSULATORS", "SECTION_INSULATOR_SWITCHES")

# Las dos agujas de un aislador, en su fila del libro de revision: la 1 es la del lado de VIA y la 2
# la del lado de VIA_CONECTADA (en un IN_TRACK, las dos de VIA).
INSULATOR_SWITCH_COLUMNS = (("AGUJA_1", "KP_AGUJA_1", "TANGENTE_1"),
                            ("AGUJA_2", "KP_AGUJA_2", "TANGENTE_2"))
# En el libro, las dos agujas de un escape estan a 185 m como mucho (los de 1:18 y 1:20 son los mas
# largos). Mas lejos, la segunda va con el KP de otra via (una de estacion o de taller con el suyo
# propio), y el KP del aislador es el de la primera, la de VIA.
SWITCH_KP_MAX_GAP_M = 300


def is_number(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def insulator_kp(written, kp_1, kp_2):
    """El KP de un aislador: el que se escribio a mano; si no, el de sus agujas.

    Con las dos a SWITCH_KP_MAX_GAP_M o menos, el punto medio redondeado al metro, como el ROUND de
    la formula del libro; mas separadas, el de la aguja 1; con una, el suyo. Sin nada, ninguno.
    """
    if is_number(written):
        return written
    if is_number(kp_1) and is_number(kp_2):
        if abs(kp_1 - kp_2) > SWITCH_KP_MAX_GAP_M:
            return kp_1
        return int(Decimal(str((kp_1 + kp_2) / 2)).quantize(Decimal(1), rounding=ROUND_HALF_UP))
    if is_number(kp_1):
        return kp_1
    return kp_2 if is_number(kp_2) else None


def insulator_switches(row, master=None, sheet_row=None):
    """Las filas de SECTION_INSULATOR_SWITCHES de un aislador, desde las columnas de su fila.

    Una aguja se identifica en su aislador por su codigo (W31): una con KP o tangente y sin codigo no
    se puede cargar, y va a DESCARTADOS en lugar de perderse. Entran todas con ENABLED = SI: lo que
    no se carga lo decide el ENABLED del aislador.
    """
    switches = []
    connection = squash(row.get("TIPO_INSTALACION")).upper() == "TRACK_CONNECTION"
    for index, (code_column, kp_column, tangent_column) in enumerate(INSULATOR_SWITCH_COLUMNS):
        code = squash(row.get(code_column))
        if not code:
            if master is not None and (row.get(kp_column) not in (None, "")
                                       or row.get(tangent_column) not in (None, "")):
                master.discard(motivo="aguja sin codigo", ep=row.get("EP"),
                               hoja="sectioning-review / SECTION_INSULATORS", fila=sheet_row,
                               detalle=f"{row.get('NOMBRE')}: {code_column} vacia")
            continue
        track = row.get("VIA_CONECTADA") if index == 1 and connection else row.get("VIA")
        switches.append({"EP": row.get("EP"), "ESTACION": row.get("ESTACION"),
                         "AISLADOR": row.get("NOMBRE"), "CODIGO": code,
                         "KP": row.get(kp_column), "TANGENTE": row.get(tangent_column),
                         "VIA": track, "ENABLED": "SI"})
    return switches


def load_sectioning(path, master=None):
    """Las tres hojas del seccionamiento, del libro de revision del plano ya revisado.

    El libro lo escribe build_sectioning_review.py con las columnas de estas hojas primero y las
    de ayuda a la revision despues; de el solo se copian las de la costura (SHEETS), tal cual: lo
    que se carga lo decide ENABLED, que es de quien revisa. ESTACION_CORRECTA de la hoja
    ESTACION_POR_PREFIJO se aplica a los seccionadores de ese prefijo en ese EP, porque la
    estacion de una zona neutra o de una subestacion se decide una vez por prefijo, no fila a fila.
    SIN ESTACION, en ESTACION o en ESTACION_CORRECTA, pasa tal cual: es lo que el importador lee
    como un seccionador que no es de ninguna estacion.

    Las agujas se rellenan en la fila de su aislador (AGUJA_1 ... TANGENTE_2), para no escribir dos
    veces el aislador y sus agujas: de ahi salen las filas de SECTION_INSULATOR_SWITCHES
    (insulator_switches) y el KP del aislador (insulator_kp). Un numero escrito en KP manda; una
    formula no, porque su valor guardado es el de la ultima vez que se calculo, y se recalcula aqui
    con la misma regla. Un libro anterior, sin esas columnas, trae su hoja de agujas y se copia.

    Sin fichero, las tres hojas salen vacias, como antes de que hubiera plano.
    """
    sheets = {name: [] for name in SECTIONING_SHEETS}
    if not path or not os.path.exists(path):
        return sheets

    wb = openpyxl.load_workbook(path, read_only=True, data_only=True)
    formulas = openpyxl.load_workbook(path, read_only=True, data_only=False)
    try:
        def rows(name, with_formulas=False):
            if name not in wb.sheetnames:
                return []
            values = wb[name].iter_rows(values_only=True)
            raw = formulas[name].iter_rows(values_only=True) if with_formulas else None
            header = [str(h).strip() if h is not None else "" for h in next(values, [])]
            if raw is not None:
                next(raw, None)
            found = []
            for index, row in enumerate(values, start=2):
                raw_row = next(raw, ()) if raw is not None else ()
                if row and any(v not in (None, "") for v in row):
                    record = dict(zip(header, row))
                    record["_row"] = index
                    record["_raw"] = dict(zip(header, raw_row))
                    found.append(record)
            return found

        corrections = {(r.get("PREFIJO"), r.get("EP")): str(r["ESTACION_CORRECTA"]).strip()
                       for r in rows("ESTACION_POR_PREFIJO")
                       if r.get("ESTACION_CORRECTA") not in (None, "")}
        insulators = rows("SECTION_INSULATORS", with_formulas=True)
        switches_in_columns = bool(insulators) and "AGUJA_1" in insulators[0]
        for name in SECTIONING_SHEETS:
            if name == "SECTION_INSULATOR_SWITCHES" and switches_in_columns:
                continue
            for row in (insulators if name == "SECTION_INSULATORS" else rows(name)):
                copied = {column: row.get(column) for column in SHEETS[name]}
                if name == "DISCONNECTORS":
                    fixed = corrections.get((row.get("PREFIJO"), row.get("EP")))
                    if fixed:
                        copied["ESTACION"] = fixed
                if name == "SECTION_INSULATORS" and switches_in_columns:
                    # Lo escrito a mano pasa tal cual (un texto lo rechaza el importador con su
                    # fila); una formula o una celda vacia se calcula.
                    written = row["_raw"].get("KP")
                    formula = isinstance(written, str) and written.startswith("=")
                    if written in (None, "") or formula:
                        copied["KP"] = insulator_kp(None, row.get("KP_AGUJA_1"),
                                                    row.get("KP_AGUJA_2"))
                    else:
                        copied["KP"] = written
                    sheets["SECTION_INSULATOR_SWITCHES"].extend(
                        insulator_switches(row, master, row["_row"]))
                sheets[name].append(copied)
    finally:
        wb.close()
        formulas.close()
    return sheets


def write_master(path, master: Master):
    wb = openpyxl.Workbook()
    wb.remove(wb.active)

    ws = wb.create_sheet("LEEME")
    for row in READ_ME:
        ws.append(list(row))
    for index in (1, 2):
        ws.cell(row=1, column=index).fill = HEADER_FILL
        ws.cell(row=1, column=index).font = HEADER_FONT
    ws.column_dimensions["A"].width = 26
    ws.column_dimensions["B"].width = 100

    write_sheet(wb, "EPS", SHEETS["EPS"], master.eps)
    write_sheet(wb, "STATIONS", SHEETS["STATIONS"], master.stations)
    write_sheet(wb, "TRACKS", SHEETS["TRACKS"], master.tracks)
    write_sheet(wb, "PROFILES", SHEETS["PROFILES"], master.profiles, review_key="REVISAR")
    write_sheet(wb, "CANTILEVERS", SHEETS["CANTILEVERS"], master.cantilevers, review_key="REVISAR")
    for name in SECTIONING_SHEETS:
        write_sheet(wb, name, SHEETS[name], master.sectioning[name])
    write_sheet(wb, "NO_MAPEADO", SHEETS["NO_MAPEADO"], master.unmapped)
    write_sheet(wb, "DESCARTADOS", SHEETS["DESCARTADOS"],
                [{"MOTIVO": d["motivo"], "EP": d["ep"], "HOJA": d["hoja"],
                  "FILA": d["fila"], "DETALLE": d["detalle"]} for d in master.discarded])
    write_sheet(wb, "NO_RECONOCIDO", SHEETS["NO_RECONOCIDO"],
                [{"TIPO": u["tipo"], "VALOR": u["valor"], "EP": u["ep"], "HOJA": u["hoja"],
                  "PRIMERA_FILA": u["primera_fila"], "APARICIONES": u["apariciones"]}
                 for u in master.unknown.values()])

    wb.save(path)


# --------------------------------------------------------------------------------
# Entrada
# --------------------------------------------------------------------------------

def track_stations(track):
    """Las estaciones que declara una via. Cualquiera de las cuatro formas vale.

        station:  ZIC                 stations: [ZIC, BIN, HAD]
        station:  [ZIC, BIN, HAD]     stations: ZIC

    Las dos claves y las dos formas, a proposito. 'station' en singular es lo que hay en
    las vias rellenas antes de V17 y no hay por que reescribirlas; y una lista bajo la
    clave en singular es lo que sale solo al rellenar a mano, sin que la intencion sea
    dudosa. La alternativa era que 27 vias del fichero acabaran con una estacion llamada
    "['MOM', 'PMO']", que no existe y que solo se habria visto al fallar la comprobacion.
    """
    nombres = []
    for clave in ("station", "stations"):
        valor = track.get(clave)
        if valor is None:
            continue
        for nombre in (valor if isinstance(valor, (list, tuple)) else [valor]):
            nombre = squash(nombre)
            if nombre and nombre.upper() not in {n.upper() for n in nombres}:
                nombres.append(nombre)
    return nombres


def declared_stations(declared):
    """Las estaciones que declara un paquete, cada una con su nombre completo, si lo dice.

        stations:                       stations: [ZIC, BIN, HAD]
          - MOM: "Modi'n Merkaz"
          - PMO                         -> [("MOM", "Modi'n Merkaz"), ("PMO", None)]

    La clave es el codigo, que es lo que nombran las vias (station/stations) y los
    seccionadores; el valor, el nombre completo que ensenan las listas. Sin valor, o con la
    entrada como texto suelto, la estacion no lo tiene.
    """
    result = []
    for item in declared.get("stations") or []:
        pairs = item.items() if isinstance(item, dict) else [(item, None)]
        for name, full_name in pairs:
            result.append((squash(name), squash(full_name) or None))
    return result


def check_declared_stations(ep, declared, master: Master):
    """Comprueba que cada via cuelgue de estaciones declaradas en su paquete.

    Sin estacion es una respuesta valida y no se toca: una via de tramo entre estaciones
    cuelga del paquete. Se miran TODAS las que declara, que desde V17 pueden ser varias.
    """
    stations = {name.upper() for name, _ in declared_stations(declared) if name}

    for track in declared.get("tracks") or []:
        if track.get("skip"):
            continue
        for station in track_stations(track):
            if station.upper() not in stations:
                master.unrecognised("estacion no declarada en el paquete", station, ep,
                                    squash(track.get("sheet")))


def read_synoptic_workbook(wb, ep, declared, by_sheet, cfg, master: Master):
    """Las vias de un workbook sinoptico, en el orden en que las declara topology.yml.

    Que hojas se leen, cual manda y cual completa lo resuelve synoptic.declared_tracks,
    igual para este generador y para el del catalogo.
    """
    sheets, profiles, cantilevers = set(), 0, 0
    for decl, sheet, records in declared_tracks(wb.worksheets, declared, ep, cfg, master):
        if records is None:
            master.discard(motivo=f"hoja omitida: {decl['skip']}", ep=ep, hoja=sheet, fila=1)
            continue
        master.tracks.append({
            "EP": ep, "NOMBRE": decl["name"],
            "ESTACIONES": " | ".join(track_stations(decl)),
            "ENABLED": "SI", "HOJA_ORIGEN": sheet,
            "FILA_INICIO": None, "FILA_FIN": None,
        })
        written, arms = read_synoptic_track(None, ep, decl, cfg, master, records=records,
                                            sheet=sheet)
        profiles += written
        cantilevers += arms
        sheets.add(squash(decl.get("sheet")))
    return len(sheets), profiles, cantilevers


def load_declared(topology, ep):
    return topology.get("execution_packages", {}).get(ep)


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", nargs="?", default="data/workbook")
    parser.add_argument("-o", "--output", default="data/profile-master.xlsx")
    parser.add_argument("--aliases", default=os.path.join(os.path.dirname(__file__), "aliases.yml"))
    parser.add_argument("--topology", default=os.path.join(os.path.dirname(__file__), "topology.yml"))
    parser.add_argument("--lov-master", default="data/lov-master.xlsx")
    parser.add_argument("--sectioning", default="data/sectioning-review.xlsx",
                        help="libro de revision del seccionamiento ya revisado "
                             "(build_sectioning_review.py); sin el, sus tres hojas salen vacias")
    parser.add_argument("--seed-topology", action="store_true",
                        help="escribe un topology.yml inicial y termina")
    args = parser.parse_args()

    if args.seed_topology:
        return seed_topology(args.folder, args.topology)

    with open(args.aliases, encoding="utf-8") as handle:
        cfg = yaml.safe_load(handle)
    if not os.path.exists(args.topology):
        print(f"ERROR: falta {args.topology}. Generalo con --seed-topology y repasalo.",
              file=sys.stderr)
        return 2
    with open(args.topology, encoding="utf-8") as handle:
        topology = yaml.safe_load(handle) or {}
    cfg = {**cfg, **{k: v for k, v in topology.items() if k in ("defaults", "execution_packages")}}

    if not os.path.exists(args.lov_master):
        print(f"ERROR: falta {args.lov_master}. Generalo con build_lov_master.py: sin el "
              f"catalogo no se puede comprobar que los codigos de los perfiles existan.",
              file=sys.stderr)
        return 2
    cfg["lov_catalog"] = load_lov_catalog(args.lov_master)

    files = discover(args.folder)
    if not files:
        print(f"ERROR: no hay workbooks en {args.folder}", file=sys.stderr)
        return 2

    master = Master()
    print(f"Leyendo {len(files)} workbooks de {args.folder}\n")
    totals = collections.Counter()

    for path in files:
        ep = os.path.splitext(os.path.basename(path))[0]
        declared = load_declared(topology, ep)
        if declared is None:
            master.unrecognised("EP sin declarar en topology.yml", ep, ep, "")
            print(f"  {ep:8} SIN DECLARAR")
            continue

        master.eps.append({
            "EP": ep, "NOMBRE": declared.get("name", ep),
            "INITIAL_PACKAGE": "SI" if declared.get("initial_package") else "NO",
            "LENGTH": declared.get("length"),
            "START_DATE": declared.get("start_date"), "END_DATE": declared.get("end_date"),
            "COMPANY_ID_NUMBER": declared.get("company_identification_number", ""),
            "ENABLED": "SI",
        })
        for name, full_name in declared_stations(declared):
            master.stations.append({"EP": ep, "NOMBRE": name, "NOMBRE_COMPLETO": full_name})

        # Una hoja puede llevar mas de un tramo, asi que se indexa por nombre de hoja.
        by_sheet = collections.defaultdict(list)
        for track in declared.get("tracks") or []:
            by_sheet[squash(track.get("sheet"))].append(track)

        # Una via no puede inventarse una estacion: si la que declara no esta en la lista
        # del paquete, el importador la rechaza y esa via se queda sin cargar. Vale mas
        # enterarse aqui, generando, que descubrirlo con el trabajo a medias.
        check_declared_stations(ep, declared, master)

        wb = openpyxl.load_workbook(path, read_only=True, data_only=True)
        sheets = profiles = cantilevers = 0
        try:
            if is_synoptic(declared):
                sheets, profiles, cantilevers = read_synoptic_workbook(
                    wb, ep, declared, by_sheet, cfg, master)
            for ws in ([] if is_synoptic(declared) else wb.worksheets):
                if not is_track_sheet(ws.title):
                    continue
                declarations = by_sheet.get(squash(ws.title))
                if not declarations:
                    master.unrecognised("hoja Track sin declarar", ws.title, ep, ws.title)
                    continue
                layout = track_layout(ws, ep, cfg, master)
                if layout is None:
                    continue
                check_sheet_coverage(layout, ep, declarations, master)
                for decl in declarations:
                    if decl.get("skip"):
                        master.discard(motivo=f"hoja omitida: {decl['skip']}", ep=ep,
                                       hoja=ws.title, fila=1)
                        continue
                    rows = decl.get("rows") or [None, None]
                    master.tracks.append({
                        "EP": ep, "NOMBRE": decl["name"],
                        # Barra vertical y no espacio: 'TLV SAVIDOR' lleva un espacio dentro.
                        "ESTACIONES": " | ".join(track_stations(decl)),
                        "ENABLED": "SI", "HOJA_ORIGEN": ws.title,
                        "FILA_INICIO": rows[0], "FILA_FIN": rows[1],
                    })
                    written, arms = read_track(ws, ep, decl, cfg, master, layout)
                    profiles += written
                    cantilevers += arms
                sheets += 1
        finally:
            wb.close()

        totals["profiles"] += profiles
        totals["cantilevers"] += cantilevers
        print(f"  {ep:8} hojas={sheets:<3} perfiles={profiles:<6} mensulas={cantilevers}")

    master.sectioning = load_sectioning(args.sectioning, master)
    write_master(args.output, master)

    enabled_profiles = sum(1 for p in master.profiles if p["ENABLED"] == "SI")
    enabled_cantilevers = sum(1 for c in master.cantilevers if c["ENABLED"] == "SI")
    print(f"\n{'HOJA':22}{'FILAS':>9}{'ENABLED':>9}")
    print(f"{'EPS':22}{len(master.eps):>9}{len(master.eps):>9}")
    print(f"{'STATIONS':22}{len(master.stations):>9}{len(master.stations):>9}")
    print(f"{'TRACKS':22}{len(master.tracks):>9}{len(master.tracks):>9}")
    print(f"{'PROFILES':22}{len(master.profiles):>9}{enabled_profiles:>9}")
    print(f"{'CANTILEVERS':22}{len(master.cantilevers):>9}{enabled_cantilevers:>9}")
    for name in SECTIONING_SHEETS:
        rows = master.sectioning[name]
        print(f"{name:22}{len(rows):>9}{sum(1 for r in rows if r.get('ENABLED') == 'SI'):>9}")
    print(f"{'NO_MAPEADO':22}{len(master.unmapped):>9}")
    print(f"\nDescartados: {len(master.discarded)}")
    print(f"Escrito: {args.output}")

    if master.unknown:
        unknown = list(master.unknown.values())
        distintos = len({(u["tipo"], u["valor"]) for u in unknown})
        print(f"\nATENCION: {distintos} valores NO RECONOCIDOS en {len(unknown)} filas "
              f"({sum(u['apariciones'] for u in unknown)} celdas).")
        print("El maestro esta incompleto. Revisa la hoja NO_RECONOCIDO, declara la hoja "
              "en topology.yml o amplia data/tools/aliases.yml:")
        for item in unknown[:15]:
            print(f"  [{item['tipo']}] {item['valor']!r} ({item['ep']}/{item['hoja']}, "
                  f"x{item['apariciones']})")
        return 1

    print("\nSin valores no reconocidos: el maestro esta completo.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
