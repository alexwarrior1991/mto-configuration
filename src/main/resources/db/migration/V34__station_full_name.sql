-- El nombre completo de una estacion.
--
-- NAME es el codigo de la estacion (MOM, PMO, TSA), y es por el que se la conoce en todas partes:
-- la clave natural del maestro de perfiles, la columna ESTACIONES de sus vias, el prefijo de sus
-- seccionadores, los eventos que leen los demas servicios. Las listas, en cambio, necesitan decir
-- cual es (Modi'n Merkaz, Patey Modi'n, Tel Aviv Center Savidor), y eso no estaba en ningun sitio.
--
--   - full_name, el nombre completo. Anulable: una estacion dada de alta a mano sin el, o cargada
--     con un maestro anterior, sigue valiendo. No es clave de nada y puede repetirse.
--
-- La columna lleva su gemela _aud en ESTA misma migracion (ver V25).
--
-- Todo idempotente (IF NOT EXISTS), por baseline-on-migrate.

alter table station     add column if not exists full_name varchar(200);
alter table station_aud add column if not exists full_name varchar(200);
