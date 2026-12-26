# mto-configuration

Aplicación backend desarrollada con Spring Boot para gestionar configuración y datos maestros relacionados con infraestructura ferroviaria. El proyecto está organizado por capas y reutiliza componentes comunes para CRUD, búsqueda, validación, auditoría, caché y mensajería asíncrona.

## Estado actual de la aplicación

Actualmente la aplicación contiene una base funcional para exponer y gestionar entidades de configuración del dominio `MTO`:

- Gestión de entidades de infraestructura, como perfiles, vías, estaciones, ménsulas, brazos de atirantado, seccionadores, aisladores de sección, puntos de acceso a la vía y paquetes de ejecución.
- Gestión de tablas maestras o valores catalogados (`LOV`), como tipos de cimentación, anclajes, soportes, pórticos, estados de perfil y otros catálogos de apoyo.
- Capas genéricas para operaciones `CRUD`, lectura, guardado, borrado, cancelación, búsqueda y lectura masiva.
- DTOs separados de las entidades JPA para transportar información hacia/desde la API.
- Mappers con MapStruct para convertir entre entidades y modelos DTO.
- Repositorios JPA con soporte para Querydsl y búsquedas por criterios.
- Servicios síncronos y servicios asíncronos basados en `CompletableFuture` y `@Async`.
- Validadores reutilizables para reglas comunes y reglas específicas de infraestructura/LOV.
- Auditoría con Spring Data auditing y Hibernate Envers.
- Manejo centralizado de excepciones y respuestas de error.
- Integración con Redis para caché.
- Configuración de RabbitMQ para publicar/consumir eventos de datos maestros.
- Integración con Keycloak/OAuth2 mediante Spring Security y Resource Server; el token de la cuenta de servicio para las llamadas salientes lo pide el cliente OAuth2 de Spring Security (`client_credentials`) y lo pone un interceptor de Feign.

## Tecnologías principales

- Java 25.
- Spring Boot 4.2.1.
- Spring MVC para API REST.
- Spring Data JPA con PostgreSQL.
- Hibernate 7.4.6, fijado en `pom.xml` (`hibernate.version`) por debajo del que trae Boot 4.2.1: las versiones siguientes convierten en INNER JOIN la ruta hasta el id de un padre con borrado lógico (`s.executionPackage.id`), y unas cincuenta consultas dependen de que no lo sea. El motivo y qué hay que hacer para quitarlo están en el comentario de esa propiedad.
- Spring Security y OAuth2 Resource Server para validación JWT.
- Spring Cloud OpenFeign para llamadas HTTP declarativas.
- Hibernate Envers para auditoría de cambios.
- MapStruct para mapeo entre entidades y DTOs.
- Lombok para reducir código repetitivo.
- Querydsl para consultas dinámicas.
- Redis como sistema de caché.
- RabbitMQ como broker de mensajería.
- Maven como herramienta de construcción.

## Estructura del proyecto

```text
src/main/java/com/alejandro/mtoconfiguration
├── business
├── configuration
├── constant
├── controller
├── core
├── entity
├── enums
├── mapper
├── model
├── repository
├── service
├── utils
└── validator
```

### `business`

Contiene lógica de negocio y abstracciones comunes. Se separan componentes genéricos en `business/commons` y lógica específica del dominio en `business/infrastructure`.

### `configuration`

Agrupa configuración técnica de la aplicación. Actualmente destaca la configuración relacionada con caché.

### `constant`

Contiene constantes reutilizables de la aplicación.

### `controller`

Expone contratos y controladores REST. Incluye:

- `controller/commons`: interfaces reutilizables para controladores base, lectura, búsqueda, guardado, borrado, cancelación y respuestas estándar.
- `controller/synchronous`: controladores síncronos.
- `controller/synchronous/infraestructure`: endpoints del dominio de infraestructura.

### `core`

Incluye componentes transversales de la aplicación:

- `core/audit`: auditoría con Spring Data y Envers.
- `core/exception`: excepciones propias y manejador REST centralizado.
- `core/messaging`: modelo y utilidades para mensajes asíncronos.
- `core/rabbitmq`: configuración, propiedades y constantes de RabbitMQ.
- `core/model`: modelos comunes para respuestas técnicas, como errores.

### `entity`

Define las entidades persistentes JPA:

- `entity/commons`: entidades base, identificadores y soporte común para CRUD.
- `entity/configuration`: entidades de configuración.
- `entity/infrastructure`: entidades principales del dominio ferroviario.
- `entity/lov`: entidades tipo catálogo.
- `entity/lov/commons`: base común para entidades `LOV`.

### `enums`

Contiene enumeraciones de dominio, separadas por áreas como infraestructura y catálogos.

### `mapper`

Contiene mappers MapStruct para convertir entre entidades y DTOs:

- `mapper/commons`: contratos y configuración común.
- `mapper/infraestructure`: mappers de infraestructura.
- `mapper/lov`: mappers de catálogos.
- `mapper/lov/commons`: base común para mappers `LOV`.

### `model`

Contiene DTOs y modelos de entrada/salida:

- `model/commons`: DTOs base, paginación, búsqueda, errores y modelos comunes.
- `model/synchronous/infrastructure`: DTOs de infraestructura.
- `model/synchronous/infrastructure/filter`: filtros para búsquedas de infraestructura.
- `model/synchronous/lov`: DTOs de catálogos.

### `repository`

Agrupa acceso a datos e integraciones externas:

- `repository/jpa`: repositorios JPA para entidades persistentes.
- `repository/jpa/commons`: repositorios base y búsqueda por criterios.
- `repository/jpa/infrastructure`: repositorios de infraestructura.
- `repository/jpa/lov`: repositorios de catálogos.
- `repository/feign`: hoy solo `config`, la configuración de OpenFeign para integraciones HTTP (`FeignSecurityConfiguration` y `ServiceAccountTokenInterceptor`, que pone el token de la cuenta de servicio en cada llamada saliente). Todavía no hay ninguna interfaz `@FeignClient`.

### `service`

Contiene servicios de aplicación:

- `service/commons`: servicios base reutilizables, incluyendo operaciones CRUD y variantes asíncronas.
- `service/infraestructure`: servicios específicos de infraestructura.
- `service/infraestructure/asynchronous`: servicios asíncronos del dominio.
- `service/audit`: `AuditService`, la lectura de las revisiones de Envers. Lo sirve `GET /{recurso}/{id}/revisions`, el historial de una fila, que pide `config-audit` (README_API.md §6).

### `utils`

Funciones auxiliares reutilizables para validaciones, utilidades de infraestructura, ventanas de listas y lógica común.

### `validator`

Contiene reglas de validación:

- `validator/commons`: infraestructura común de validación, catálogo de errores y anotaciones.
- `validator/commons/annotation`: anotaciones personalizadas.
- `validator/commons/validator`: implementaciones de validadores comunes.
- `validator/infrastructure`: validaciones específicas de infraestructura.
- `validator/lov`: validaciones específicas de catálogos.
- `validator/lov/commons`: validaciones base para entidades `LOV`.

## Configuración principal

La configuración principal se encuentra en `src/main/resources/application.yaml`.

### Aplicación

```yaml
spring:
  application:
    name: mto-configuration
```

### Redis

La aplicación usa Redis como sistema de caché:

```yaml
spring:
  cache:
    type: redis
  data:
    redis:
      host: localhost
      port: 6379
```

También existe una configuración propia bajo `cache.redis` con tiempos de vida diferenciados para elementos normales, listas, páginas, búsquedas y catálogos.

Redis no se espera con los plazos por defecto de Lettuce (10 s para conectar, 60 s por comando):
`spring.data.redis.connect-timeout` y `spring.data.redis.timeout` valen **1 s** cada uno
(`SPRING_DATA_REDIS_CONNECT_TIMEOUT`, `SPRING_DATA_REDIS_TIMEOUT`). Un plazo vencido es un fallo de
conexión más: `ResilientCacheErrorHandler` lo degrada, la petición se sirve desde la base de datos y
la caché se cortocircuita su ventana (ver abajo); nunca llega como error a quien llama.

Los maestros de infraestructura no se cachean con sus hijos (`BaseService.isCacheable()`: la
invalidación es por servicio y un DTO con hijos quedaría obsoleto con cualquier escritura). Las
dos excepciones son el esquema de una vía (`GET /tracks/{id}/schematic`) y el mapa de la catenaria
(`GET /tracks/map`; los dos en `README_API.md` §6): van en `normal:item` con las claves
`TrackSchematicService:getSchematic:<id>` y `TrackMapService:getMap:<paquete>:<vías>`, y
`RedisCacheEvictService` los vacía enteros, para todas las vías y todos los filtros, tras
cualquier escritura de infraestructura o de catálogo (`CacheEvictionListener` y
`LovCacheEvictionListener`, siempre después del commit), porque el evento solo trae el nombre del
servicio que escribió.

Por lo mismo, las dos cachés de entidad (`DisconnectorService`, `SteadyArmService`) se vacían
también cuando escribe otro servicio que copia sus datos o escribe sus filas anidadas: el
seccionador lleva `profileCode`/`profileKp` del perfil y se modifica dentro de un perfil o de una
estación; el brazo, dentro de su ménsula. La tabla de quién arrastra a quién es
`CacheEvictionListener.DEPENDENT_SERVICES`. Y también cuando cambia un catálogo: las dos llevan
embebida una entrada entera (`disconnectorFunction`, `steadyArmType`), así que
`LovCacheEvictionListener` vacía con cualquier escritura de catálogo las cachés de todo servicio que
se declara cacheable, preguntándoselo a los servicios en vez de llevar una lista.

Todo lo que vacía una escritura va por **una sola conexión** a Redis y respeta el cortocircuito de
`RedisCacheAvailability`, como la lectura: con la caché degradada no se intenta nada, y un fallo
de conexión la degrada (la traza sale una vez por ventana). Lo que no se pudo vaciar queda
pendiente en memoria y se vacía con la siguiente escritura que encuentre Redis; si no llega
ninguna, lo acota el TTL. Antes era una conexión por patrón: con Redis caído, una escritura de
perfil pagaba trece intentos fallidos y trece trazas.

**Una lectura que carga mientras se vacía la caché no deja lo de antes** (`CacheGeneration`). Un
`@Cacheable` que falla lee la base y guarda después. Si entre las dos cosas una escritura confirma y
vacía la caché, el `put` llegaba después del `DEL` y dejaba en Redis lo de antes de la escritura
hasta el TTL: 24 horas un catálogo. Así, la lista que una pantalla pidió al abrirse, lenta en frío,
tapó un alta hecha mientras tanto (el e2e de mto-frontend). Ahora cada vaciado sube un contador en
Redis (`mto-configuration::cache-generation`) antes de borrar. `ResilientCache` lo apunta al fallar
una lectura y lo vuelve a mirar después de guardar: si subió, borra lo que acaba de guardar. Queda
el instante entre ese `put` y su borrado, en el que otra lectura podría llevarse lo viejo una vez.
El contador es uno para toda la caché: una escritura deshace el `put` de cualquier lectura que
estuviera cargando a la vez, y esa lectura se guarda en la siguiente.

Las escrituras en la caché son **inmediatas** (`RedisCacheConfig`, con `immediateWrites()`): el
`put` vuelve cuando Redis ya tiene el valor. Spring Data Redis 4 escribe en segundo plano por
defecto con Lettuce, por otra conexión. Con eso, una lectura justo después podía no encontrar el
valor y volver a la base de datos. Y un `SET` fallido no llegaba a `ResilientCacheErrorHandler`: ni
degradaba la caché ni contaba en `cache.errors`.

### RabbitMQ

RabbitMQ está habilitado mediante `app.rabbitmq.enabled=true`. La configuración define:

- Exchange `mto.master-data.exchange` de tipo `topic`: los datos maestros, con claves
  `mto.master-data.<entidad>.<created|updated|deleted>`.
- Exchange `mto.configuration.exchange` de tipo `topic`: lo que el servicio cuenta de sí mismo, hoy
  `mto.configuration.job.finished`.
- Ninguna cola: pertenecen a los consumidores (`mto-stock`, `mto-maintenance`, `mto-notification` y
  `mto-resources`, que solo escucha `mto.master-data.track-access-point.*`), que las declaran con sus
  bindings y su dead letter. Ver `README_MESSAGING.md` §9.1.
- Cada mensaje lleva `actor` (quién) y `correlationId` (la petición, o el trabajo en segundo plano
  que lo escribió). Un ejemplo por evento en `docs/messaging/examples/`.
- La conexión con el broker se abre con un plazo de **5 s** (`spring.rabbitmq.connection-timeout`,
  `SPRING_RABBITMQ_CONNECTION_TIMEOUT`) en vez de los 60 s del cliente de RabbitMQ: es lo que
  esperaba el relay del outbox ante un host que no enruta. El saludo AMQP de un broker que acepta la
  conexión y no contesta ya lo corta el cliente a los 10 s. Un broker caído rechaza la conexión al
  momento, y el mensaje sigue en el outbox.

### Persistencia

La aplicación usa Spring Data JPA y PostgreSQL. En `application.yaml` se define configuración de Hibernate como `default_batch_fetch_size`, mientras que la dependencia del driver PostgreSQL está declarada en `pom.xml`.

Una petición espera una conexión libre del pool **10 s** como mucho (`spring.datasource.hikari.connection-timeout`, `DATABASE_POOL_CONNECTION_TIMEOUT`, en ms), por debajo de los 15 s que `mto-gateway` espera por ella: con los 30 s por defecto de Hikari, una petición encolada en el pool seguía esperando, y escribiendo, después de que el gateway hubiera respondido. Pasado el plazo, o con la base caída, la respuesta es un **503 `TEC-002`** con `Retry-After`, no un 500. No hay `lock_timeout` global, a propósito: las esperas en cerrojos (el consultivo del cupo de trabajos, las filas de una escritura) son intencionadas y cortas, y un tope global cortaría también las de los trabajos en segundo plano.

### Seguridad

El proyecto incluye Spring Security y OAuth2 Resource Server para validar tokens JWT. Para las llamadas salientes, el token de la cuenta de servicio lo obtiene el cliente OAuth2 de Spring Security (`client_credentials`, registro `mto-services`) y `ServiceAccountTokenInterceptor` lo añade a cada petición de Feign; no hay clientes Feign que pidan tokens a Keycloak.

Nada espera a Keycloak sin plazo (`app.keycloak.http.*`, las mismas claves que en los demás servicios). El JWK Set con el que se validan los tokens se descarga con 2 s de conexión y 3 s por lectura (`KEYCLOAK_JWK_SET_CONNECT_TIMEOUT`, `KEYCLOAK_JWK_SET_READ_TIMEOUT`) en vez de los 30 s y 30 s del decodificador por defecto; si Keycloak no lo sirve y la clave no está ya en la caché, el token se rechaza (401), porque Spring Security no ofrece una forma limpia de servir un JWK Set caducado. El token de la cuenta de servicio se pide con 2 s de conexión y 5 s para la respuesta entera (`KEYCLOAK_TOKEN_CONNECT_TIMEOUT`, `KEYCLOAK_TOKEN_READ_TIMEOUT`): el cliente de token por defecto de Spring Security no tiene plazo, y con un Keycloak que acepta la conexión y no contesta la llamada saliente se quedaba colgada. Si no se puede pedir, la llamada falla con `ServiceAccountTokenException` (502 `INT-002` si llega a la API). Un plazo a cero o negativo impide arrancar.

No tiene CORS propio: todo navegador llega por `mto-gateway`, que resuelve el CORS y quita `Origin` antes de llamar a este servicio. Aquí no hay `.cors()` ni `OPTIONS` abierto, así que un *preflight* que llegara directamente pide token como cualquier otra petición (`ApiAuthorizationRulesTest`).

## Componentes comunes destacados

### Servicios base

La capa `service/commons` centraliza operaciones reutilizables. Por ejemplo, `BaseAsyncService` encapsula llamadas asíncronas para:

- Buscar por identificador.
- Crear y actualizar DTOs.
- Listar todos los elementos.
- Ejecutar búsquedas paginadas.
- Obtener y procesar varias entidades de forma asíncrona, registrando errores por ID sin detener todo el procesamiento.

### Controladores base

La capa `controller/commons` define contratos reutilizables para construir controladores consistentes. Esto permite que distintas entidades compartan patrones de endpoints y respuestas.

### Repositorios base

La capa `repository/jpa/commons` define repositorios genéricos para entidades CRUD y LOV, además de soporte para búsquedas dinámicas mediante criterios.

### Validación

La validación está separada en componentes comunes y validadores específicos. Esto permite reutilizar reglas transversales y mantener reglas de dominio en paquetes concretos.

## Comandos básicos

Compilar el proyecto:

```bash
./mvnw clean compile
```

Ejecutar tests:

```bash
./mvnw test              # solo los unitarios
./mvnw verify            # unitarios + los *IT, que necesitan Docker (Testcontainers)
```

### Informe de fallos

Maven deja un informe por clase en `target/surefire-reports` (unitarios) y `target/failsafe-reports`
(los `*IT`), pero son decenas de ficheros y la mayoría corresponden a clases que han pasado. Para
juntar en uno solo los que han fallado:

```bash
./mvnw clean verify -DtrimStackTrace=false
./scripts/test-report.sh                      # escribe test-failures.txt
```

`-DtrimStackTrace=false` importa: sin él Maven recorta la traza y a veces se lleva justo la línea
que dice dónde falló de verdad.

Si no hay informes, los tests no llegaron a ejecutarse —normalmente porque falló la compilación— y
el script lo dice: en ese caso lo que hace falta es la salida de Maven.

Arrancar la aplicación:

```bash
./mvnw spring-boot:run
```

En Windows también se puede usar:

```bat
mvnw.cmd spring-boot:run
```

## Servicios externos necesarios

Para ejecutar la aplicación localmente, según la configuración actual, se espera disponer de:

- PostgreSQL para persistencia.
- Redis en `localhost:6379`.
- RabbitMQ en `localhost:5672` con usuario `guest` y contraseña `guest`.
- Keycloak u otro proveedor compatible con OAuth2/JWT si se prueban flujos protegidos o llamadas salientes con la cuenta de servicio.

## Notas actuales

- El proyecto está en una fase de construcción de base backend y arquitectura común.
- La estructura favorece la reutilización mediante clases e interfaces genéricas para CRUD, búsqueda, validación, mapeo y controladores.
- Algunas rutas usan el nombre `infraestructure`; conviene mantenerlo mientras exista en el código para no romper paquetes/imports.
- Este documento describe el estado actual observado del proyecto y puede ampliarse cuando se definan endpoints finales, perfiles de entorno, despliegue o ejemplos de uso de la API.