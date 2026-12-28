package com.alejandro.mtoconfiguration.repository.jpa.infrastructure;

import java.util.Collection;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.repository.jpa.commons.CRUDRepository;
import com.alejandro.mtoconfiguration.repository.jpa.commons.MessagingEntityGraphRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
public interface ProfileRepository extends CRUDRepository<Profile>,
        MessagingEntityGraphRepository<Profile> {

    /**
     * Busqueda por la clave natural, para el find-or-create del importador.
     *
     * <p>Ignora mayusculas porque el origen no es consistente ({@code HR TRACK 3 HAD} y
     * {@code HR Track 3 BIN} conviven en el mismo workbook) y porque es lo que indexa
     * {@code ux_profile_track_profile_id_kp} (V18). El borrado logico lo filtra la
     * {@code @SQLRestriction} de {@code CRUDEntity}, igual que ese indice parcial.
     *
     * <p>El KP entra en la clave desde V18. Una via puede llevar dos tramos concatenados con
     * la numeracion reiniciada, asi que '5-1.01' existe dos veces en la misma via: uno en el
     * KP 5421 y otro en el 5017. Son dos mastiles distintos, y sin el KP el importador
     * actualizaria el primero con los datos del segundo.
     */
    Optional<Profile> findByTrackIdAndProfileIdIgnoreCaseAndKp(Long trackId, String profileId,
                                                               BigDecimal kp);

    List<Profile> findByTrackNameContainingIgnoreCase(String trackName);

    List<Profile> findByTrackStationsNameContainingIgnoreCase(String stationName);

    // Método para la primera página (o búsqueda normal)
    // 1. Añade JOIN FETCH a la consulta de la primera página
    // Con las mensulas va su brazo: es el lado inverso de un @OneToOne, que Hibernate no deja
    // perezoso, y sin el fetch cada mensula de la ventana costaba un select de steady_arm. El limite
    // de la pagina se aplica en la base (una subconsulta sobre el perfil), no en memoria.
    @Query("select p from Profile p " +
            "left join fetch p.track " +
            "left join fetch p.foundation " +
            "left join fetch p.poleType " +
            "left join fetch p.cantilevers c " +
            "left join fetch c.steadyArm " +
            "where p.track.id = :trackId " +
            "order by p.kp, p.id asc")
    List<Profile> findByTrackIdOrderByKpAscIdAsc(@Param("trackId") Long trackId, Pageable pageable);

    // Método Keyset: Busca después del último KP e ID procesado
    @Query("select p from Profile p " +
            "left join fetch p.track " +
            "left join fetch p.foundation " +
            "left join fetch p.poleType " +
            "left join fetch p.cantilevers c " +
            "left join fetch c.steadyArm " +
            "where p.track.id = :trackId and " +
            "(p.kp > :lastKp or (p.kp = :lastKp and p.id > :lastId)) " +
            "order by p.kp, p.id asc")
    List<Profile> findNextPage(@Param("trackId") Long trackId,
                               @Param("lastKp") BigDecimal lastKp,
                               @Param("lastId") Long lastId,
                               Pageable pageable);


    @EntityGraph(value = "Profile.export", type = EntityGraph.EntityGraphType.FETCH)
    @Query("select p from Profile p where p.track.id = :trackId order by p.kp, p.id asc")
    List<Profile> findByTrackIdOrderByKpAscIdAscGraph(@Param("trackId") Long trackId, Pageable pageable);


    @EntityGraph(value = "Profile.export", type = EntityGraph.EntityGraphType.FETCH)
    @Query("select p from Profile p " +
            "where p.track.id = :trackId and " +
            "(p.kp > :lastKp or (p.kp = :lastKp and p.id > :lastId)) " +
            "order by p.kp, p.id asc")
    List<Profile> findNextPageGraph(@Param("trackId") Long trackId,
                               @Param("lastKp") BigDecimal lastKp,
                               @Param("lastId") Long lastId,
                               Pageable pageable);

    @Query("SELECT p FROM Profile p " +
            "left join fetch p.track " +
            "left join fetch p.cantilevers c " +
            "left join fetch c.steadyArm " +
            "WHERE p.track.id = :trackId AND " +
            "p.kp BETWEEN :startKp AND :endKp " +
            "ORDER BY p.kp ASC, p.id ASC")
    List<Profile> findByKpRange(@Param("trackId") Long trackId,
                                @Param("startKp") BigDecimal startKp,
                                @Param("endKp") BigDecimal endKp);




    /**
     * Pagina de identificadores para el republicado de datos maestros, por clave.
     *
     * <p>Solo ids y no entidades a proposito: el trabajo relee cada uno con
     * {@code findByIdForMessaging} para que el payload republicado sea identico al de un cambio
     * real. Traerse aqui la entidad cargaria un grafo distinto del de mensajeria, que habria que
     * descartar.</p>
     *
     * <p>Keyset sobre {@code id} y no sobre {@code (kp, id)} como {@code findNextPage}: aqui no
     * hace falta un orden funcional, solo cubrir cada fila una vez, y el id ya es unico. Y
     * {@code findNextPage} no vale ademas por dos motivos propios: exige {@code trackId}, de modo
     * que no sirve para republicar la tabla entera, y arrastra {@code join fetch} de colecciones
     * —una coleccion con {@code Pageable} hace que Hibernate pagine EN MEMORIA (HHH000104), asi
     * que cada pagina cargaria todas las filas restantes de la via.</p>
     *
     * <p>El {@code @SQLRestriction} de {@code CRUDEntity} sigue aplicando, asi que los borrados
     * logicos quedan fuera solos: no se republica como UPDATED algo que esta borrado.</p>
     */
    @Query("select p.id from Profile p "
            + "where (:trackId is null or p.track.id = :trackId) and p.id > :lastId "
            + "order by p.id asc")
    List<Long> findIdsForRepublish(@Param("trackId") Long trackId,
                                   @Param("lastId") Long lastId,
                                   Pageable pageable);

    /**
     * Recuento de la misma seleccion que recorre {@code findIdsForRepublish}.
     *
     * <p>Se usa antes de crear la fila del trabajo, para rechazar con 400 una seleccion vacia o una
     * que supere {@code app.jobs.republish.max-items}, y para que el 202 lleve ya su
     * {@code totalItems} en lugar de descubrirlo al terminar.</p>
     */
    @Query("select count(p.id) from Profile p where (:trackId is null or p.track.id = :trackId)")
    long countForRepublish(@Param("trackId") Long trackId);

    /**
     * {@code cantilevers.steadyArm} es obligatorio: es el lado INVERSO de un
     * {@code @OneToOne}, que Hibernate no puede proxear, asi que sin el se paga un select por
     * fila. {@code disconnectors} (V29, una coleccion) entra porque el mapper la recorre, y
     * desatachada no se podria.
     * <p>
     * {@code track.stations} entra desde V17 por lo mismo: dejo de ser un {@code @ManyToOne}
     * del que basta el id del proxy y paso a ser una coleccion, que desatachada no se puede
     * recorrer.
     * <p>
     * Las rutas anidadas de las que el mapper solo lee el id se quedan fuera
     * ({@code track.executionPackage},
     * {@code cantilevers.cantileverType}, {@code cantilevers.steadyArm.steadyArmType}
     * y {@code disconnectors.disconnectorFunction}): con acceso por propiedad, leer el
     * id de un proxy no lo inicializa.
     * <p>
     * El grafo trae VARIAS colecciones ({@code cantilevers} y las tres N:M de LOVs de
     * V14-V16, mas {@code track.stations} desde V17), asi que el join produce un producto
     * cartesiano. Se acepta porque los factores son diminutos —un perfil tiene tres mensulas
     * como mucho y un puñado de codigos por lista— y la alternativa es un select por
     * coleccion o, peor, una LazyInitializationException al publicar el evento.
     */
    @Override
    @EntityGraph(attributePaths = {
            "track",
            "track.stations",
            "anchorages",
            "anchorageFoundation",
            "foundation",
            "poleType",
            "portal",
            "profileStatus",
            "returnSupport",
            "sectionings",
            "sectioningFeedings",
            "supportType",
            "assemblyConfiguration",
            "cantilevers",
            "cantilevers.steadyArm",
            "disconnectors"
    })
    @Query("select p from Profile p where p.id = :id")
    Optional<Profile> findByIdForMessaging(@Param("id") Long id);

    /**
     * Los perfiles vivos de una via, para volver a publicarlos cuando cambia lo que su evento copia
     * de ella ({@code CopiedDataRepublisher}). Solo los ids: se cargan despues por lotes.
     */
    @Query("select p.id from Profile p where p.track.id = :trackId order by p.id asc")
    List<Long> findIdsByTrackId(@Param("trackId") Long trackId);

    /**
     * Un lote de perfiles con <b>el mismo grafo</b> que {@link #findByIdForMessaging}, en una sola
     * sentencia: quien anade una relacion alli la anade aqui, o el mapper del payload la cargaria
     * perfil a perfil. Lo comprueba {@code CopiedDataRepublishIT}, que saca el payload fuera de la sesion.
     */
    @EntityGraph(attributePaths = {
            "track",
            "track.stations",
            "anchorages",
            "anchorageFoundation",
            "foundation",
            "poleType",
            "portal",
            "profileStatus",
            "returnSupport",
            "sectionings",
            "sectioningFeedings",
            "supportType",
            "assemblyConfiguration",
            "cantilevers",
            "cantilevers.steadyArm",
            "disconnectors"
    })
    @Query("select p from Profile p where p.id in :ids order by p.id asc")
    List<Profile> findAllByIdForMessaging(@Param("ids") Collection<Long> ids);

    /**
     * Los perfiles de una via para su esquema ({@code TrackSchematicService}), en el <b>orden
     * fisico</b> de {@code Track.profiles} ({@code orderInTrack, kp, id}; README_API.md §4), no
     * en el de las ventanas por KP.
     *
     * <p>Trae en la misma consulta lo que el dibujo lee: las tres LOV que enseña y los seccionadores
     * del poste (V29: casi siempre uno, a veces dos) con su estacion, su funcion, la via que maniobra
     * si no es la del poste y la via con la que pone la suya en paralelo (V27). Sin el {@code fetch}
     * de {@code disconnectors} se pagaria un select por perfil, 600 en la via mas larga; un poste con
     * dos repite su fila, y Hibernate devuelve el perfil una vez. Las
     * ménsulas y los seccionamientos van en consultas aparte
     * ({@code CantileverRepository.findForSchematic}, {@link #findSectioningCodesForSchematic})
     * para no multiplicar filas con dos colecciones.
     */
    @Query("""
            select p from Profile p
            left join fetch p.poleType
            left join fetch p.supportType
            left join fetch p.profileStatus
            left join fetch p.disconnectors d
            left join fetch d.station
            left join fetch d.disconnectorFunction
            left join fetch d.track
            left join fetch d.connectedTrack
            where p.track.id = :trackId
            order by p.orderInTrack asc, p.kp asc, p.id asc
            """)
    List<Profile> findForSchematic(@Param("trackId") Long trackId);

    /**
     * Los codigos de seccionamiento de cada perfil de la via, como pares de escalares: una
     * consulta para toda la via en vez de inicializar {@code Profile.sectionings} perfil a perfil.
     */
    @Query("""
            select p.id as profileId, s.code as code
            from Profile p join p.sectionings s
            where p.track.id = :trackId
            order by p.id asc, s.code asc
            """)
    List<ProfileSectioningCode> findSectioningCodesForSchematic(@Param("trackId") Long trackId);

    /**
     * Los perfiles de una via en su <b>orden fisico</b>, el de {@link #findForSchematic} y de
     * {@code Track.profiles} ({@code orderInTrack} con los nulos al final, {@code kp}, {@code id}),
     * solo con lo que nombra a cada uno: de aqui salen el puesto y los vecinos de la ficha de un
     * perfil ({@code ProfileService.getSheet}).
     */
    @Query("""
            select p.id as id, p.profileId as profileId, p.kp as kp
            from Profile p
            where p.track.id = :trackId
            order by p.orderInTrack asc, p.kp asc, p.id asc
            """)
    List<ProfileInTrack> findSequenceOfTrack(@Param("trackId") Long trackId);

    /**
     * Los perfiles vivos de las vías del mapa ({@code TrackMapService}), <b>todos</b>, también los que
     * no tienen coordenadas: el puesto de cada poste situado ({@code index}) se cuenta entre todos los
     * de su vía. Vía a vía, y dentro de cada una en su orden físico, el de {@link #findForSchematic}.
     *
     * <p>Solo escalares, en una sentencia para todas las vías: son más de 12.000 perfiles, y cargarlos
     * como entidades (con sus catálogos y sus colecciones) o vía a vía no es una lectura de mapa. El
     * filtro es el de {@code TrackRepository.findForMap}, con sus uniones explícitas; la vía se une
     * con {@code join}, así que un perfil de una vía borrada no sale.
     */
    @Query("""
            select new com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository$ProfileOnMap(
                p.id, t.id, p.profileId, p.kp, p.latitude, p.longitude, pt.code)
            from Profile p
            join p.track t
            left join t.executionPackage ep
            left join p.poleType pt
            where (:executionPackageId is null or ep.id = :executionPackageId)
              and (:allTracks = true or t.id in :trackIds)
            order by t.id asc, p.orderInTrack asc, p.kp asc, p.id asc
            """)
    List<ProfileOnMap> findForMap(@Param("executionPackageId") Long executionPackageId,
                                  @Param("allTracks") boolean allTracks,
                                  @Param("trackIds") Collection<Long> trackIds);

    /** Una fila de {@link #findForMap}. */
    record ProfileOnMap(Long id, Long trackId, String profileId, BigDecimal kp, BigDecimal latitude,
                        BigDecimal longitude, String poleType) {
    }

    /**
     * Lo que el fichero KML del mapa ({@code TrackMapKmlService}) dice de cada poste <b>situado</b> y
     * el mapa no trae: su vano, su tipo de soporte, su cimentación. El mismo filtro que
     * {@link #findForMap}, en una sentencia y solo escalares.
     */
    @Query("""
            select new com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository$ProfileMapDetail(
                p.id, p.span, st.code, f.code)
            from Profile p
            join p.track t
            left join t.executionPackage ep
            left join p.supportType st
            left join p.foundation f
            where p.latitude is not null and p.longitude is not null
              and (:executionPackageId is null or ep.id = :executionPackageId)
              and (:allTracks = true or t.id in :trackIds)
            """)
    List<ProfileMapDetail> findDetailsForMap(@Param("executionPackageId") Long executionPackageId,
                                             @Param("allTracks") boolean allTracks,
                                             @Param("trackIds") Collection<Long> trackIds);

    /** Una fila de {@link #findDetailsForMap}. */
    record ProfileMapDetail(Long id, BigDecimal span, String supportType, String foundation) {
    }

    /** Los seccionamientos de los postes situados del mapa, uno por fila, por perfil y por código. */
    @Query("""
            select new com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository$ProfileSectioningOnMap(
                p.id, s.code)
            from Profile p
            join p.track t
            left join t.executionPackage ep
            join p.sectionings s
            where p.latitude is not null and p.longitude is not null
              and (:executionPackageId is null or ep.id = :executionPackageId)
              and (:allTracks = true or t.id in :trackIds)
            order by p.id asc, s.code asc
            """)
    List<ProfileSectioningOnMap> findSectioningsForMap(@Param("executionPackageId") Long executionPackageId,
                                                       @Param("allTracks") boolean allTracks,
                                                       @Param("trackIds") Collection<Long> trackIds);

    /** Una fila de {@link #findSectioningsForMap}. */
    record ProfileSectioningOnMap(Long profileId, String code) {
    }

    /** Proyeccion de {@link #findSequenceOfTrack(Long)}. */
    interface ProfileInTrack {
        Long getId();

        String getProfileId();

        BigDecimal getKp();
    }

    /** Proyeccion de {@link #findSectioningCodesForSchematic(Long)}. */
    interface ProfileSectioningCode {
        Long getProfileId();

        String getCode();
    }
}
