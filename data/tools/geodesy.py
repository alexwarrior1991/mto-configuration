#!/usr/bin/env python3
"""De las coordenadas de un plano portugues a latitud y longitud.

El sinoptico de la Linha Rubi (RUBI.xlsx) trae la posicion de cada apoyo en dos columnas,
'Coord. X' y 'Coord. Y': metros en la proyeccion oficial de Portugal continental,
ETRS89 / PT-TM06 (EPSG:3763). Con X = -41.600 e Y = 165.500 se esta en Oporto. La base de
datos guarda latitud y longitud en grados decimales (WGS 84), que es lo que entiende un
mapa, asi que el generador del maestro las convierte aqui.

PT-TM06 es una Mercator transversa sobre el elipsoide GRS80:

    latitud de origen      39° 40' 05,73" N
    meridiano central       8° 07' 59,19" O
    factor de escala       1
    falso este y norte     0 (el origen esta en el centro del pais: hay X e Y negativas)

ETRS89 y WGS 84 coinciden a efectos de un mapa (difieren en decimetros, lo que se ha movido
la placa europea), asi que no hay cambio de datum: la latitud y la longitud ETRS89 son las
que se guardan.

Python puro, sin dependencias: el generador solo necesita openpyxl y pyyaml, y anadirle
pyproj por una formula no compensa. La inversa es la serie de Krüger hasta n^4 (la de
Karney, 2011), exacta por debajo de la decima de milimetro en todo el pais; los tests la
comparan con valores calculados con pyproj.
"""

from __future__ import annotations

import math

# Elipsoide GRS80.
SEMI_MAJOR_AXIS = 6378137.0
INVERSE_FLATTENING = 298.257222101

# ETRS89 / PT-TM06 (EPSG:3763).
ORIGIN_LATITUDE = 39 + 40 / 60 + 5.73 / 3600
CENTRAL_MERIDIAN = -(8 + 7 / 60 + 59.19 / 3600)
SCALE_FACTOR = 1.0

# Lo que cabe en Portugal continental en esa proyeccion, en metros y con algo de holgura (el
# ambito de EPSG:3763 va de -119.192 a 162.129 en X y de -300.405 a 276.084 en Y). Una
# coordenada de fuera no es de un poste de aqui: es una errata (un punto decimal de menos
# multiplica por cien y manda la X a medio Atlantico).
X_MIN, X_MAX = -120000.0, 165000.0
Y_MIN, Y_MAX = -305000.0, 280000.0

_FLATTENING = 1 / INVERSE_FLATTENING
_ECCENTRICITY = math.sqrt(_FLATTENING * (2 - _FLATTENING))
_N = _FLATTENING / (2 - _FLATTENING)
# Radio rectificador: el de la esfera con el mismo arco de meridiano que el elipsoide.
_RADIUS = SEMI_MAJOR_AXIS / (1 + _N) * (1 + _N ** 2 / 4 + _N ** 4 / 64)

_ALPHA = (
    _N / 2 - 2 * _N ** 2 / 3 + 5 * _N ** 3 / 16 + 41 * _N ** 4 / 180,
    13 * _N ** 2 / 48 - 3 * _N ** 3 / 5 + 557 * _N ** 4 / 1440,
    61 * _N ** 3 / 240 - 103 * _N ** 4 / 140,
    49561 * _N ** 4 / 161280,
)
_BETA = (
    _N / 2 - 2 * _N ** 2 / 3 + 37 * _N ** 3 / 96 - _N ** 4 / 360,
    _N ** 2 / 48 + _N ** 3 / 15 - 437 * _N ** 4 / 1440,
    17 * _N ** 3 / 480 - 37 * _N ** 4 / 840,
    4397 * _N ** 4 / 161280,
)


def _conformal_latitude(latitude: float) -> float:
    """Latitud conforme (en radianes) de una latitud geodesica (en radianes)."""
    sine = math.sin(latitude)
    return math.asin(math.tanh(math.atanh(sine) - _ECCENTRICITY * math.atanh(_ECCENTRICITY * sine)))


def _geodetic_latitude(conformal: float) -> float:
    """La inversa de _conformal_latitude, por punto fijo: converge en cuatro o cinco vueltas."""
    isometric = math.atanh(math.sin(conformal))
    latitude = conformal
    for _ in range(12):
        following = math.asin(math.tanh(
            isometric + _ECCENTRICITY * math.atanh(_ECCENTRICITY * math.sin(latitude))))
        if abs(following - latitude) < 1e-14:
            return following
        latitude = following
    return latitude


def _origin_arc() -> float:
    """El arco de meridiano del ecuador a la latitud de origen, en unidades del radio rectificador."""
    xi = _conformal_latitude(math.radians(ORIGIN_LATITUDE))
    return xi + sum(alpha * math.sin(2 * j * xi) for j, alpha in enumerate(_ALPHA, start=1))


_ORIGIN_ARC = _origin_arc()


def in_mainland_portugal(x: float, y: float) -> bool:
    """True si (x, y), en metros PT-TM06, cae dentro de la caja de Portugal continental."""
    return X_MIN <= x <= X_MAX and Y_MIN <= y <= Y_MAX


def pt_tm06_to_wgs84(x: float, y: float) -> tuple[float, float]:
    """(latitud, longitud) en grados decimales de un punto (x, y) en metros ETRS89 / PT-TM06.

    No comprueba que el punto sea de Portugal (in_mainland_portugal): lejos del meridiano
    central la serie pierde precision, y quien llama decide que hace con lo de fuera.
    """
    xi = y / (SCALE_FACTOR * _RADIUS) + _ORIGIN_ARC
    eta = x / (SCALE_FACTOR * _RADIUS)
    xi_prime, eta_prime = xi, eta
    for j, beta in enumerate(_BETA, start=1):
        xi_prime -= beta * math.sin(2 * j * xi) * math.cosh(2 * j * eta)
        eta_prime -= beta * math.cos(2 * j * xi) * math.sinh(2 * j * eta)
    conformal = math.asin(math.sin(xi_prime) / math.cosh(eta_prime))
    longitude = CENTRAL_MERIDIAN + math.degrees(math.atan2(math.sinh(eta_prime), math.cos(xi_prime)))
    return math.degrees(_geodetic_latitude(conformal)), longitude
