-- El nombre completo de las estaciones que ya estaban cargadas.
--
-- V34 anadio station.full_name vacio, y lo rellena el importador del maestro de perfiles con la
-- columna NOMBRE_COMPLETO de su hoja STATIONS. Una base cargada antes no lo tiene hasta que se
-- reimporta, y solo si el fichero que se sube es el de ahora: un maestro anterior, sin la columna,
-- deja el nombre completo como estaba (vacio). Asi se quedaron las 48 estaciones de la plataforma,
-- reimportadas y con la columna Nombre en blanco.
--
-- Esta migracion pone el nombre completo que declara data/topology.yml (el mismo que escribe
-- build_profile_master.py en data/profile-master.xlsx) a cada estacion de esas que siga sin el, por
-- su clave natural: el nombre de su paquete y su codigo, sin distinguir mayusculas, entre las vivas
-- (ux_station_ep_name, V12). Solo donde full_name es null: el que se escribio a mano en la pantalla
-- de estaciones, o el que ya trajo una reimportacion, se queda.
--
-- La fila cambia, asi que sube su version (el bloqueo optimista: quien la leyo antes recibe el 409
-- CON-001 en vez de pisar el nombre con null) y su fecha de modificacion. Como en V19, Envers no ve
-- esta escritura: el historial de la estacion no tiene la revision del nombre completo. No sale
-- evento de datos maestros (ningun consumidor lee el nombre completo de una estacion), y el esquema
-- de una via cacheado lo recoge al caducar (6 h) o con la siguiente escritura de infraestructura.
--
-- Idempotente: una segunda pasada no encuentra nada a null. En una base nueva no hace nada; la
-- carga del maestro trae el nombre completo con la estacion.

UPDATE station s
SET full_name      = seed.full_name,
    version_number = s.version_number + 1,
    version_date   = now(),
    version_user   = 'system'
FROM (VALUES
        ('EP11A',                                 'MOM',             'Modi''n Merkaz'),
        ('EP11A',                                 'PMO',             'Patey Modi''n'),
        ('EP11',                                  'DNL',             'Tzomet Daniel'),
        ('EP11',                                  'MSMR',            'Mishmar'),
        ('EP11',                                  'BMO',             'B.Modi''n'),
        ('EP14 Ashkelon Station-Depot',           'ASK-D',           'Ashkelon Depot'),
        ('EP14 Ashkelon Station-Depot',           'ASK',             'Ashkelon Station'),
        ('EP14',                                  'PST',             'Pleshet'),
        ('EP14',                                  'ASH',             'Ashdod South'),
        ('EP14',                                  'NIZ',             'Nizanim'),
        ('EP14',                                  'ASK-S',           'Ashkelon Station Line'),
        ('EP15',                                  'BUMA',            'Binyanei Hauma'),
        ('EP4',                                   'ZIC',             'Zichron Ya''akov'),
        ('EP4',                                   'BIN',             'Binyamina'),
        ('EP4',                                   'REM',             'Tzomet Remez'),
        ('EP4',                                   'HAD',             'Hadera West'),
        ('EP4',                                   'KFA',             'Kfar Vitkin'),
        ('EP5',                                   'NET',             'Netanya'),
        ('EP5',                                   'BEI',             'Beit Yehoshua'),
        ('EP5',                                   'SFM',             'Shfaim'),
        ('EP6',                                   'HER',             'Herzliya'),
        ('EP6',                                   'TBA',             'Tel Baruch'),
        ('EP6',                                   'TUN',             'Tel Aviv University'),
        ('EP6',                                   'TSA',             'Tel Aviv Center Savidor'),
        ('EP6',                                   'THS',             'Tel Aviv Hashalom'),
        ('EP6',                                   'THA',             'Tel Aviv Hahagana'),
        ('EP7',                                   'RMA',             'Ra''annana Ma''arav'),
        ('EP7',                                   'RME',             'Ra''annana Merkaz'),
        ('EP7',                                   'HOD',             'Hod Hasharon'),
        ('EP7',                                   'KFS',             'Kfar Saba'),
        ('EP7',                                   'ELI',             'Elishema'),
        ('EP7',                                   'PSGL',            'Rosh Ha-ayin Ma''arav'),
        ('EP7',                                   'PET',             'Petah Tikva Segula'),
        ('EP7',                                   'BBR',             'Benei Brak'),
        ('EP9A',                                  'TSO',             'Tel Aviv South'),
        ('EP9A',                                  'TZG',             'Tzomet Gannot'),
        ('EP9A',                                  'BEN',             'Ben Gurion Airport'),
        ('EP9A',                                  'TFAM',            'Teufa Maarav'),
        ('EP9 Lod',                               'LOD_S',           'Lod Station'),
        ('EP9 Lod',                               'LOD_D',           'Lod Depot'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Casa da Música',  'Casa da Música'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Campo Alegre',    'Campo Alegre'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Arrábida',        'Arrábida'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Candal',          'Candal'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Rotunda',         'Rotunda'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Devesas',         'Devesas'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Soares dos Reis', 'Soares dos Reis'),
        ('EP RUBI Casa da Musica - Santo Ovidio', 'Santo Ovídio',    'Santo Ovídio')
     ) AS seed(package_name, station_name, full_name)
     JOIN execution_package ep ON upper(ep.name) = upper(seed.package_name) AND ep.deleted = false
WHERE s.execution_package_id = ep.id
  AND upper(s.name) = upper(seed.station_name)
  AND s.deleted = false
  AND s.full_name IS NULL;
