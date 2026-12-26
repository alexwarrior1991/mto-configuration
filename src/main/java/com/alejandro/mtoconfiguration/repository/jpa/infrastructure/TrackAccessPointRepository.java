package com.alejandro.mtoconfiguration.repository.jpa.infrastructure;

import com.alejandro.mtoconfiguration.entity.infrastructure.TrackAccessPoint;
import com.alejandro.mtoconfiguration.enums.infrastructure.TrackAccessPointKind;
import com.alejandro.mtoconfiguration.repository.jpa.commons.CRUDRepository;
import com.alejandro.mtoconfiguration.repository.jpa.commons.MessagingEntityGraphRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TrackAccessPointRepository extends CRUDRepository<TrackAccessPoint>,
        MessagingEntityGraphRepository<TrackAccessPoint>, JpaSpecificationExecutor<TrackAccessPoint> {

    /** Los accesos de una vía, por KP (los que no lo tienen, al final) y por id para desempatar. */
    List<TrackAccessPoint> findByTrackIdOrderByKpAscIdAsc(Long trackId);

    /** Los accesos de una estación, en el mismo orden: los que se vuelven a publicar si cambia. */
    List<TrackAccessPoint> findByStationIdOrderByKpAscIdAsc(Long stationId);

    /**
     * Los accesos de una vía que dicen su estación y su KP, con la estación en la misma sentencia: el esquema
     * de la vía ({@code TrackSchematicService}) los usa para situar cada estación entre sus KP.
     */
    @Query("""
            select tap from TrackAccessPoint tap
            join fetch tap.station
            where tap.track.id = :trackId and tap.kp is not null
            order by tap.kp asc, tap.id asc
            """)
    List<TrackAccessPoint> findWithStationForSchematic(@Param("trackId") Long trackId);

    /**
     * Los accesos con coordenadas de las vías del mapa ({@code TrackMapService}), como escalares y con
     * el filtro de {@code TrackRepository.findForMap}: vía a vía, por KP y por id.
     */
    @Query("""
            select new com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackAccessPointRepository$AccessPointOnMap(
                tap.id, tap.name, tap.kind, t.id, t.name, tap.kp, tap.latitude, tap.longitude, tap.enabled)
            from TrackAccessPoint tap
            join tap.track t
            left join t.executionPackage ep
            where tap.latitude is not null and tap.longitude is not null
              and (:executionPackageId is null or ep.id = :executionPackageId)
              and (:allTracks = true or t.id in :trackIds)
            order by t.id asc, tap.kp asc, tap.id asc
            """)
    List<AccessPointOnMap> findForMap(@Param("executionPackageId") Long executionPackageId,
                                      @Param("allTracks") boolean allTracks,
                                      @Param("trackIds") Collection<Long> trackIds);

    /** Una fila de {@link #findForMap}. */
    record AccessPointOnMap(Long id, String name, TrackAccessPointKind kind, Long trackId, String trackName,
                            BigDecimal kp, BigDecimal latitude, BigDecimal longitude, Boolean enabled) {
    }

    /**
     * Pagina de identificadores para el republicado, por clave, como
     * {@code SectionInsulatorRepository.findIdsForRepublish}: solo ids, y cada uno se relee despues con
     * {@link #findByIdForMessaging}. Acota por via, que es como lo pide el consumidor; lo borrado queda
     * fuera por el {@code @SQLRestriction} de {@code CRUDEntity}.
     */
    @Query("select tap.id from TrackAccessPoint tap "
            + "where (:trackId is null or tap.track.id = :trackId) and tap.id > :lastId "
            + "order by tap.id asc")
    List<Long> findIdsForRepublish(@Param("trackId") Long trackId,
                                   @Param("lastId") Long lastId,
                                   Pageable pageable);

    /** Recuento de la misma seleccion que recorre {@link #findIdsForRepublish}. */
    @Query("select count(tap.id) from TrackAccessPoint tap "
            + "where (:trackId is null or tap.track.id = :trackId)")
    long countForRepublish(@Param("trackId") Long trackId);

    /**
     * Grafo completo del evento {@code track-access-point}, en una sola sentencia: la estacion y la
     * via. El paquete de la via no entra: el payload solo lee su id ({@code executionPackageId}), y el
     * id de un proxy se lee sin inicializarlo.
     */
    @Override
    @EntityGraph(attributePaths = {
            "station",
            "track"
    })
    @Query("select tap from TrackAccessPoint tap where tap.id = :id")
    Optional<TrackAccessPoint> findByIdForMessaging(@Param("id") Long id);
}
