# Mensajería: eventos de datos maestros y eventos propios

- El contrato de los eventos de `mto.master-data.exchange` es de este repositorio, y lo consumen
  `mto-stock`, `mto-maintenance`, `mto-notification`, desde `V28` (los puntos de acceso a la vía),
  `mto-resources`, y `mto-production` (el control de producción de la obra: lee `profile`, `cantilever`,
  `disconnector`, `section-insulator`, el `DELETED` de `track` y los nombres de `track` y de `execution-package`). Solo se **añaden** claves: renombrar o quitar una clave, un nombre de entidad o una
  clave de enrutado rompe a los consumidores. `mto-maintenance` lee además el nombre de `execution-package`,
  `station` y `track` (su panel, su mapa y sus informes); por eso los tres se republican
  (`MasterDataRepublishTarget`; de dónde sale cada tipo, `MasterDataRepublishSources`). Cada cambio se documenta en README_MESSAGING.md (§2.4,
  con su aviso al principio del fichero) y se avisa a los cinco.
- El sobre (`AsynchronousMessage`) lleva, además de las siete claves originales, `actor`
  (`{id, username, kind}`, con `kind` `PERSON`/`SERVICE`/`SYSTEM`) y `correlationId`. Los pone
  `AsynchronousMessageFactory` leyendo `MessageContextResolver` (el `SecurityContext` y el MDC) en
  el momento de crear el mensaje, que es el único en el que existe ese contexto; `messageHash` sigue
  siendo la huella de las siete claves originales. Un evento nunca lleva secretos en `values`. Lo
  fijan `AsynchronousMessageFactoryTest` y `MessageContextResolverTest`.
- Publican las nueve entidades anotadas con `@PublishMasterDataEvent(name = "…")`:
  `execution-package`, `station`, `track`, `profile`, `cantilever`, `steady-arm`, `disconnector`,
  `section-insulator` y `track-access-point` (V28, que consume `mto-resources`). El nombre del evento
  sale de esa anotación, así que cambiarla es cambiar el contrato. `SectionInsulatorSwitch` no
  publica: viaja dentro de su aislador.
- Lo que este servicio cuenta de sí mismo sale por su propio exchange, `mto.configuration.exchange`
  (`ConfigurationRabbitMqNames`), con `data` en la forma `DomainEvent`
  (`{entityName, entityId, eventName, values}`), nunca por el de datos maestros: quien escucha
  `mto.master-data.#` no recibe nada que no sea un dato maestro. Hoy hay un evento,
  `mto.configuration.job.finished` (`JobFinishedEventPublisher`), escrito en la misma transacción
  `REQUIRES_NEW` que el estado terminal del trabajo, y solo si ese cierre cambió la fila: toda
  escritura de estado de un trabajo pasa por `AsyncJobRepository.claimActive` (un `UPDATE`
  condicional a `PENDING`/`RUNNING`, el número de filas como respuesta), así que el trabajo que el
  reaper ya cerró no resucita ni publica (`AsyncJobSlotIT`). Lo fijan `JobFinishedEventPublisherTest`
  y `ConfigurationRabbitMqNamesTest`.
- Un trabajo en segundo plano corre con su `jobId` como `correlationId` (`JobCorrelation.wrap`, al
  encolar), así que todos los eventos que escribe —los de datos maestros de una importación y su
  propio `job.finished`— viajan agrupados bajo él. El MDC de la petición cruza al hilo de fondo por
  `MdcTaskDecorator` en el executor de la aplicación. Lo fijan `JobCorrelationTest`,
  `ProfileJobServiceTest` y `MdcTaskDecoratorTest`.
- Publica cada entidad que una escritura cambia, no solo su raíz: el hijo creado, modificado o
  quitado dentro del `PUT` de su padre deja su `CREATED`, `UPDATED` o `DELETED` (y el quitado, el de
  cada entidad de su rama), con los mismos `values` que su escritura directa. Lo decide el flush de
  Hibernate, no el mapper, así que lo que no cambia no publica (README_MESSAGING.md §2.4, ver
  `services.md`). Lo fija `NestedChildEventsIT`. El `DELETE` directo también: publica el `DELETED`
  de los hijos propios que se van con la entidad, y el de una vía borrada entera
  (`?cascade=true`), el de todo lo suyo, con el de la vía delante; un `DELETE` rechazado por tener
  algo colgando (409) no publica nada. Un `DELETED` no relee la fila
  (`MasterDataEntityChangedEventListener`): ya no se puede cargar. Lo fija `DeleteWithDependentsIT`.
- Lo que copia datos de su vía o de su estación se vuelve a publicar cuando cambian
  (`CopiedDataRepublisher`, README_MESSAGING.md §2.4): los perfiles de una vía con su nombre,
  `enabled`, sus estaciones o su paquete; los seccionadores y aisladores con el nombre de su vía o
  de su estación, y también, detrás de los perfiles, con el paquete de su vía (no lo llevan, pero
  `mto-maintenance` lo recalcula al recibirlos); y los seccionadores, con el paquete de su estación
  (`station.executionPackageId`, lo único que sitúa a uno sin poste ni vía). Solo si el dato cambió: lo dice Hibernate
  (`core.audit.ChangedPropertiesListener` → `EntityChangeTracker.changedProperties`), nunca el DTO, y
  sin repetir lo que la escritura ya publica (`publishesItsOwnEvent`). Una clave nueva en un payload
  que copie otro dato de la vía, de la estación o del paquete añade ese dato aquí. Carga por lotes
  con `findAllByIdForMessaging`, que repite el grafo de `findByIdForMessaging`: una relación nueva
  en uno va en los dos. Los puntos de acceso siguen con `TrackAccessPointRepublisher`, que no mira
  qué cambió. Lo fijan `CopiedDataRepublisherTest` y `CopiedDataRepublishIT`.
- El evento se escribe en el outbox dentro de la transacción de negocio
  (`MasterDataEntityChangedEventListener` es un `@EventListener` síncrono) y el relay lo publica
  después. Solo el relay habla con el broker (`OutboxRabbitPublisher`), y no arranca sin publisher
  confirms (`OutboxWiringTest`). El relay renueva el reclamo de cada mensaje antes de publicarlo y no
  publica el que ya no es suyo, cuenta el intento al reclamar (el mensaje que lo tumba también acaba en
  `FAILED`) y vacía lo que hay dentro de `pass-time-budget`; los plazos que se contradicen impiden
  arrancar (README_MESSAGING.md §11.6, `OutboxRelayIT`, `OutboxPublisherSchedulerTest`). `core/outbox`
  lo copian `mto-maintenance`, `mto-stock`, `mto-field` y `mto-resources`: un cambio aquí se lleva a los
  cuatro.
- Cada entidad publicada tiene su mapper de payload explícito. Sin él cae en la serialización genérica
  de la entidad JPA, que entra en recursión con las relaciones bidireccionales
  (`MasterDataPayloadMapperCoverageTest`). Su repositorio tiene `findByIdForMessaging`, cuyo
  `@EntityGraph` carga en una sola sentencia todo lo que lee ese mapper (`MasterDataPayloadContractIT`,
  `MessagingEntityGraphIT`).
- Hay un ejemplo JSON por evento en `docs/messaging/examples/` (los nueve de datos maestros y
  `job.finished`), y `MessagingContractExamplesTest` lo construye con la factoría real y, los de datos
  maestros, con su mapper de payload real, y lo compara con el fichero: un evento nuevo o una clave
  nueva cambian el ejemplo en el mismo commit. `MESSAGING_EXAMPLES_WRITE=true ./mvnw test
  -Dtest=MessagingContractExamplesTest` reescribe los que salen de un mapper, y el diff se revisa como
  un cambio de contrato. Los consumidores los copian como fixtures.
- Este servicio publica y no consume: no hay ningún `@RabbitListener` y **no declara ninguna cola**,
  solo sus dos exchanges. Una cola pertenece a quien la consume, que la declara con sus bindings
  (`ApplicationRabbitMqTopologyTest`). Los argumentos de una cola que ya existe no se pueden cambiar
  (README_MESSAGING.md §9).
