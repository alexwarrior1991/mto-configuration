package com.alejandro.mtoconfiguration.service.infraestructure.jobs;

import com.alejandro.mtoconfiguration.enums.jobs.MasterDataRepublishTarget;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.DisconnectorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ExecutionPackageRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.StationRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackAccessPointRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** El {@link MasterDataRepublishSource} de cada tipo. Un tipo nuevo se añade aqui y en {@link MasterDataRepublishTarget}. */
@Component
@RequiredArgsConstructor
class MasterDataRepublishSources {

    private final ExecutionPackageRepository executionPackageRepository;
    private final StationRepository stationRepository;
    private final TrackRepository trackRepository;
    private final ProfileRepository profileRepository;
    private final DisconnectorRepository disconnectorRepository;
    private final SectionInsulatorRepository sectionInsulatorRepository;
    private final TrackAccessPointRepository trackAccessPointRepository;

    MasterDataRepublishSource of(MasterDataRepublishTarget target) {
        return switch (target) {
            case EXECUTION_PACKAGE -> new MasterDataRepublishSource(
                    filter -> executionPackageRepository.count(),
                    (filter, lastId, page) -> executionPackageRepository.findIdsForRepublish(lastId, page),
                    executionPackageRepository::findByIdForMessaging);
            case STATION -> new MasterDataRepublishSource(
                    filter -> stationRepository.count(),
                    (filter, lastId, page) -> stationRepository.findIdsForRepublish(lastId, page),
                    stationRepository::findByIdForMessaging);
            case TRACK -> new MasterDataRepublishSource(
                    filter -> trackRepository.count(),
                    (filter, lastId, page) -> trackRepository.findIdsForRepublish(lastId, page),
                    trackRepository::findByIdForMessaging);
            case PROFILE -> new MasterDataRepublishSource(profileRepository::countForRepublish,
                    profileRepository::findIdsForRepublish, profileRepository::findByIdForMessaging);
            case DISCONNECTOR -> new MasterDataRepublishSource(disconnectorRepository::countForRepublish,
                    disconnectorRepository::findIdsForRepublish, disconnectorRepository::findByIdForMessaging);
            case SECTION_INSULATOR -> new MasterDataRepublishSource(sectionInsulatorRepository::countForRepublish,
                    sectionInsulatorRepository::findIdsForRepublish, sectionInsulatorRepository::findByIdForMessaging);
            case TRACK_ACCESS_POINT -> new MasterDataRepublishSource(trackAccessPointRepository::countForRepublish,
                    trackAccessPointRepository::findIdsForRepublish, trackAccessPointRepository::findByIdForMessaging);
            // Inalcanzable: quien pregunta expande ALL antes. Se lanza en vez de devolver algo vacio porque un
            // republicado que no republica nada y termina COMPLETED es el peor resultado posible: nadie se entera.
            case ALL -> throw new IllegalStateException("ALL no se recorre: se expande antes");
        };
    }
}
