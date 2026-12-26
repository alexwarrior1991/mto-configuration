-- Las coordenadas de un poste (perfil): por donde pasa la catenaria en el mapa.
--
-- El mapa cartografico (GET /tracks/map) une vía a vía los postes que las tienen. Los cuadernos de
-- montaje de los EP no las traen; el de la Linha Rubi sí, en la proyeccion oficial portuguesa
-- (ETRS89 / PT-TM06), y el generador del maestro las convierte a WGS 84 (data/README.md).
--
--   - latitude y longitude, en grados decimales (WGS 84), numeric(9, 6) como las del punto de acceso
--     a la via (V28): seis decimales son unos once centimetros. Opcionales y SIEMPRE juntas.
--
-- Las reglas las comprueba ProfileValidator, que las devuelve como 400 con su campo, igual que
-- TrackAccessPointValidator; los CHECK de aqui son la red por debajo, para lo que escriba la base
-- sin pasar por la API. Las gemelas de profile_aud van en ESTA misma migracion, sin restricciones
-- (ver V11).
--
-- Anadir una columna anulable sin valor por defecto no reescribe la tabla, y los CHECK sobre
-- columnas recien creadas (todas a NULL) se validan recorriendola una vez: con los perfiles que hay
-- (unos 12.000) es inmediato.
--
-- Todo idempotente (IF NOT EXISTS / DROP IF EXISTS), por baseline-on-migrate.

alter table profile     add column if not exists latitude  numeric(9, 6);
alter table profile     add column if not exists longitude numeric(9, 6);
alter table profile_aud add column if not exists latitude  numeric(9, 6);
alter table profile_aud add column if not exists longitude numeric(9, 6);

alter table profile drop constraint if exists ck_profile_latitude;
alter table profile add constraint ck_profile_latitude check (latitude between -90 and 90);

alter table profile drop constraint if exists ck_profile_longitude;
alter table profile add constraint ck_profile_longitude check (longitude between -180 and 180);

alter table profile drop constraint if exists ck_profile_coordinates;
alter table profile add constraint ck_profile_coordinates check ((latitude is null) = (longitude is null));
