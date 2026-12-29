package com.alejandro.mtoconfiguration.repository.jpa.infrastructure;

import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.repository.jpa.commons.CRUDRepository;
import com.alejandro.mtoconfiguration.repository.jpa.commons.MessagingEntityGraphRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TrackRepository extends CRUDRepository<Track>,
        MessagingEntityGraphRepository<Track> {

    /**
     * Busqueda por la clave natural, para el find-or-create del importador.
     *
     * <p>Ignora mayusculas porque el origen no es consistente ({@code HR TRACK 3 HAD} y
     * {@code HR Track 3 BIN} conviven en el mismo workbook) y porque es lo que indexa
     * {@code ux_track_ep_name} (V12). El borrado logico lo filtra la
     * {@code @SQLRestriction} de {@code CRUDEntity}, igual que ese indice parcial.
     */
    Optional<Track> findByExecutionPackageIdAndNameIgnoreCase(Long executionPackageId, String name);

    /**
     * Las estaciones que atraviesa la via, como ids y sin inicializar la coleccion.
     *
     * <p>Mismo motivo que {@code ExecutionPackageRepository.findCompanyIdById}: la N:M es
     * {@code LAZY} y quien compara la via con el maestro trabaja fuera de transaccion, con la
     * entidad ya detached.
     */
    @Query("select s.id from Track t join t.stations s where t.id = :id")
    List<Long> findStationIdsById(@Param("id") Long id);

    List<Track> findByExecutionPackageId(Long executionPackageId);

    /**
     * {@code profiles} entra porque TrackMasterDataPayloadMapper la recorre. Sus seccionadores
     * no: hasta V29 {@code Profile.disconnector} era el lado inverso de un {@code @OneToOne}, que
     * Hibernate cargaba con un select por perfil y habia que traer en el grafo; ahora es una
     * coleccion perezosa que el mapper no lee.
     * <p>
     * {@code stations} SI entra desde V17, y multiplica las filas del resultado —una via de
     * 200 perfiles en 3 estaciones devuelve 600— porque no hay alternativa: hasta V17 la
     * estacion era un {@code @ManyToOne} del que el mapper solo leia el id, y el id de un
     * proxy se lee sin inicializarlo. Ahora es una coleccion, y una coleccion perezosa sobre
     * la entidad ya desatachada revienta con LazyInitializationException al publicar el
     * evento. 600 filas en una consulta es un precio pequeño al lado de eso.
     */
    @Override
    @EntityGraph(attributePaths = {
            "executionPackage",
            "stations",
            "profiles"
    })
    @Query("select t from Track t where t.id = :id")
    Optional<Track> findByIdForMessaging(@Param("id") Long id);

    /**
     * La cabecera del esquema de la via ({@code TrackSchematicService}): la via con su paquete y sus
     * estaciones en una sola consulta. Los perfiles no entran aqui: los trae
     * {@code ProfileRepository.findForSchematic} con lo que el dibujo necesita de cada uno.
     */
    @Query("select t from Track t left join fetch t.executionPackage left join fetch t.stations where t.id = :id")
    Optional<Track> findForSchematic(@Param("id") Long id);

    /**
     * Las vías del mapa ({@code TrackMapService}), como escalares: las de un paquete, unas cuantas por
     * su id, las dos cosas o, sin filtro, todas. Con {@code allTracks} a {@code true} la lista de ids
     * no se mira (y no puede ir vacía: un {@code in ()} no es SQL).
     *
     * <p>El paquete se une con un {@code left join} explícito y se filtra por el id del unido, no por
     * la ruta implícita {@code t.executionPackage.id}: así la consulta dice lo mismo con cualquier
     * Hibernate (ver {@code hibernate.version} en el pom.xml). Una vía cuyo paquete está borrado sale
     * sin paquete, y no entra en el filtro por paquete.
     */
    @Query("""
            select new com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository$TrackOnMap(
                t.id, t.name, t.enabled, ep.id, ep.name)
            from Track t left join t.executionPackage ep
            where (:executionPackageId is null or ep.id = :executionPackageId)
              and (:allTracks = true or t.id in :trackIds)
            """)
    List<TrackOnMap> findForMap(@Param("executionPackageId") Long executionPackageId,
                                @Param("allTracks") boolean allTracks,
                                @Param("trackIds") Collection<Long> trackIds);

    /** Una fila de {@link #findForMap}. */
    record TrackOnMap(Long id, String name, Boolean enabled, Long executionPackageId, String executionPackageName) {
    }

    /** Pagina de identificadores para el republicado, por clave: cada uno se relee despues con {@link #findByIdForMessaging}. */
    @Query("select t.id from Track t where t.id > :lastId order by t.id asc")
    List<Long> findIdsForRepublish(@Param("lastId") Long lastId, Pageable pageable);
}
