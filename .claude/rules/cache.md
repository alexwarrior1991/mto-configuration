---
paths:
  - "src/main/java/com/alejandro/mtoconfiguration/configuration/cache/**/*.java"
  - "src/main/java/com/alejandro/mtoconfiguration/service/**/*.java"
  - "src/main/java/com/alejandro/mtoconfiguration/model/**/*.java"
  - "src/test/java/com/alejandro/mtoconfiguration/cache/**/*.java"
---
# Caché (Redis)

- Solo Redis (`spring.cache.type: redis`). Los nombres de caché salen de `CacheNames`, cada uno con su
  TTL en `RedisCacheConfig` y `cache.redis.*` (`normal:item` 6 h, `normal:list` 30 min,
  `normal:page` y `normal:search` 10 min, `lov:*` 24 h). `cacheNames` no admite SpEL: un TTL distinto
  es un nombre distinto.
- La clave la genera `redisCacheKeyGenerator` como `<ClaseDelServicio>:<método>:<parámetros>`, con el
  prefijo `mto-configuration::<caché>::`. La invalidación borra por el nombre del servicio, así que una
  entrada con otra clave no se vacía nunca. Cuando la caché vive en otro bean, la clave se construye
  con `RedisCacheKeyGenerator.buildKey(this, …)`, como en `BaseService.findAll`. Lo fija
  `RedisCacheKeyGeneratorTest`.
- `@Cacheable` en un método que se llama desde su propia clase no hace nada (autoinvocación): el
  método cacheado vive en otro bean (`PageCacheService`, `LovReferenceResolver`,
  `TrackSchematicService`, `TrackMapService`).
- Lo que se guarda tiene que poder leerse. El serializador usa tipado por defecto restringido a
  `cache.redis.allowed-subtypes` (el paquete del proyecto, `java.util`, `java.time`,
  `org.springframework.data.domain`), y escribir funciona aunque luego leer falle:
  - nada de `java.math.BigDecimal`: al leer, el validador de tipos lo rechaza. Los decimales viajan
    como texto (`ProfileDTO.kp`, `DisconnectorDTO.profileKp`, el esquema de vía);
  - nada de listas inmutables (`List.of`, `Stream.toList()`): se escriben sin marcador de tipo y no se
    pueden leer. Siempre `ArrayList`;
  - nada de escalares sueltos: un `Long` vuelve como `Integer` y el proxy lanza `ClassCastException`.
    Se envuelve en un record (`LovReferenceDTO`).

  Lo fija `RedisCacheValueSerializationTest`, que usa el serializador real. Un tipo cacheado nuevo
  añade allí su ida y vuelta.
- Cachear es la excepción. `BaseService.isCacheable()` devuelve `false`, y solo devuelven `true` los
  servicios cuyo DTO no embebe otro DTO de entidad ni lleva un `BigDecimal` (que no se podría leer,
  arriba): hoy `SteadyArmService` y `DisconnectorService`. La invalidación es por servicio y no por
  id, así que un DTO con hijos se quedaría obsoleto en cuanto cambiase cualquier hijo. El punto de
  acceso a la vía no embebe nada, pero lleva sus decimales como número y no se cachea. Lo fija
  `CacheableServicesTest`, cuya lista `DECLARADOS_CACHEABLES` tiene que coincidir con esos servicios.
- Invalidación: cada escritura publica `CacheEvictionEvent` con el nombre del servicio (los catálogos,
  `LovCacheEvictionEvent`), y `CacheEvictionListener` y `LovCacheEvictionListener` vacían sus cachés y
  las del esquema de vía al confirmar la transacción (`AFTER_COMMIT`), con una sola conexión
  (`RedisCacheEvictService`). Una escritura de catálogo vacía además las cuatro cachés de **todo
  servicio que se declara cacheable**, porque su DTO lleva embebida la entrada de catálogo entera
  (`DisconnectorDTO.disconnectorFunction`, `SteadyArmDTO.steadyArmType`): la lista no se escribe a
  mano, `LovCacheEvictionListener` se la pregunta a los servicios (`isCacheable()`), así que uno
  nuevo queda cubierto solo. Lo fija «Un cambio de catálogo» de `CacheEvictionListenerTest`, con los
  servicios de verdad. Una escritura anidada solo publica el servicio padre: un DTO cacheable
  que copia campos de otra entidad, o cuya fila se escribe anidada desde otro servicio, necesita su
  entrada en `CacheEvictionListener.DEPENDENT_SERVICES`. Lo fija `CacheEvictionListenerTest`, que
  también comprueba que los nombres del mapa existen.
- Un `put` no puede llegar después del vaciado con lo de antes de la escritura (`CacheGeneration`).
  Cada tanda de `RedisCacheEvictService` sube la generación (`<aplicación>::cache-generation`, sin
  TTL, fuera de todo patrón de vaciado) por su conexión y antes de borrar, aunque no haya clave que
  borrar. `ResilientCache` la apunta en el hilo al fallar un `get` y, tras el `put` de esa clave, la
  vuelve a leer: si subió, borra lo guardado. Primero guarda y luego mira, nunca al revés. Un `put`
  sin fallo antes en el hilo guarda sin más. Solo cubre el `get`/método/`put` de un `@Cacheable` sin
  `sync`: un `sync = true` o un `@CachePut` nuevos no pasan por ahí. Lo fijan `ResilientCacheTest`,
  `RedisCacheEvictServiceTest` y, contra Redis con la carrera forzada, `CacheGenerationIT`.
- `TrackSchematicService.getSchematic` (una clave por vía) y `TrackMapService.getMap` (el mapa de la
  catenaria, una clave por filtro: el paquete y las vías, estas sin repetir y en orden,
  `TrackMapService.selection`) son los dos DTO con hijos que se cachean: se vacían, enteros, con cualquier
  escritura de infraestructura o de catálogo (`RedisCacheEvictService.evictAfterInfrastructureWrite` y
  `evictAfterLovWrite`, por el prefijo de su clave). Una lectura nueva de este tipo añade su prefijo a esas
  dos tandas, su caso a `RedisCacheEvictServiceTest` y su ida y vuelta a `RedisCacheValueSerializationTest`.
  Lo fijan `TrackSchematicServiceTest` y `TrackMapServiceTest` (la clave contra el prefijo).
- Redis es opcional en ejecución. Si no responde, `ResilientCache` cortocircuita durante
  `cache.redis.degraded-retry-window` (30 s) y se sirve desde la base de datos;
  `ResilientCacheErrorHandler` degrada los fallos de conexión, purga una entrada ilegible y relanza lo
  demás. La invalidación respeta el mismo cortocircuito y guarda lo pendiente para la siguiente
  escritura. Los servicios no capturan excepciones de caché. Lo fijan `ResilientCacheErrorHandlerTest`
  y `RedisCacheEvictServiceTest`. Conectar y cada comando tienen plazo (`spring.data.redis.connect-timeout`
  y `timeout`, 1 s; Lettuce espera 10 s y 60 s por defecto): vencido, es un fallo de conexión más, que
  cae por ese mismo camino (`MtoConfigurationApplicationTests`).
- Las escrituras en Redis son inmediatas: `RedisCacheConfig` construye el escritor de la caché con
  `immediateWrites()`. Spring Data Redis 4 escribe en segundo plano por defecto con Lettuce, por la
  conexión reactiva, y entonces:
  - el `put` volvía antes de que Redis tuviera el valor;
  - una lectura justo después podía no encontrarlo, sin excepción ni traza;
  - y un `SET` fallido no pasaba por `ResilientCacheErrorHandler`: ni contaba en `cache.errors` ni
    armaba el cortocircuito.

  Quien cambie el `RedisCacheManager` o su escritor lo conserva. Lo fija `RedisCacheConfigTest`.
- Los aciertos de caché se prueban contra Redis de verdad:
  - `RedisCacheIT`: cada caché, las páginas y los tipos que viajan;
  - `RedisCacheResilienceIT`: el acierto antes de la caída;
  - `CacheGenerationIT`: la lectura pausada entre la base y el `put` mientras una escritura vacía.

  Estuvieron en cuarentena por intermitentes hasta que se vio que la causa era la escritura en
  segundo plano. `RedisCacheEvictIT` escribe sus claves a mano para probar solo el `SCAN` y el `DEL`.
