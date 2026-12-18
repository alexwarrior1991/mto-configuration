package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.business.infrastructure.ProfileBusiness;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.QProfile;
import com.alejandro.mtoconfiguration.mapper.infraestructure.ProfileMapper;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileSheetDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter.ProfileFilter;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileCriteriaSearchRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.service.commons.CRUDService;
import com.alejandro.mtoconfiguration.utils.PermissionUtils;
import com.alejandro.mtoconfiguration.utils.WindowIterator;
import com.alejandro.mtoconfiguration.validator.infrastructure.ProfileValidator;
import com.querydsl.core.BooleanBuilder;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

@Service
@RequiredArgsConstructor
public class ProfileService extends CRUDService<ProfileDTO, Profile>
        implements IProfileService {

    private final ProfileRepository repository;
    private final ProfileMapper mapper;
    private final ProfileValidator validator;
    private final ProfileBusiness business;
    private final ProfileCriteriaSearchRepository criteriaSearchRepository;

    @PersistenceContext
    private EntityManager entityManager;

    // --- Métodos de configuración de Base Service ---

    @Override
    protected ProfileMapper getMapper() {
        return mapper;
    }

    @Override
    protected ProfileValidator getValidator() {
        return validator;
    }

    @Override
    public Profile getEntity() {
        return new Profile();
    }

    @Override
    public ProfileDTO getDTO() {
        return new ProfileDTO();
    }

    @Override
    protected ProfileRepository getRepository() {
        return repository;
    }

    @Override
    protected ProfileCriteriaSearchRepository getCriteriaSearchRepository() {
        return criteriaSearchRepository;
    }

    @Override
    protected ProfileBusiness getBusiness() {
        return business;
    }

    @Override
    protected Map<String, Object> searchParams() {
        return Optional.of(new HashMap<String, Object>())
                .map(params -> {
                    params.put("userId", PermissionUtils.getUserId());
                    params.put("username", PermissionUtils.getUsername());

                    Optional.ofNullable(PermissionUtils.getCurrentRoles())
                            .filter(roles -> !roles.isEmpty())
                            .ifPresent(roles -> params.put("roles", roles));

                    return params;
                })
                .map(Collections::unmodifiableMap)
                .orElseGet(Map::of);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ProfileDTO> getProfiles(Pageable pageable, ProfileFilter filter) {
        log.info("Buscando perfiles con filtros por código LOV: {}", filter);

        QProfile qEntity = QProfile.profile;
        BooleanBuilder builder = new BooleanBuilder();

        // Filtros directos y de texto
        applyCondition(builder, filter.profileId(), qEntity.profileId::containsIgnoreCase);
        applyCondition(builder, filter.kp(), qEntity.kp::eq);

        // Filtros de navegación (paquete, vía y estación)
        applyCondition(builder, filter.executionPackageId(), qEntity.track.executionPackage.id::eq);
        applyCondition(builder, filter.trackId(), qEntity.track.id::eq);
        applyCondition(builder, filter.trackName(), qEntity.track.name::containsIgnoreCase);
        applyCondition(builder, filter.stationName(),
                name -> qEntity.track.stations.any().name.containsIgnoreCase(name));

        // Filtros por CÓDIGO de las LOVs
        applyCondition(builder, filter.anchorageCode(),
                code -> qEntity.anchorages.any().code.eq(code));
        applyCondition(builder, filter.anchorageFoundationCode(), qEntity.anchorageFoundation.code::eq);
        applyCondition(builder, filter.foundationCode(), qEntity.foundation.code::eq);
        applyCondition(builder, filter.poleTypeCode(), qEntity.poleType.code::eq);
        applyCondition(builder, filter.portalCode(), qEntity.portal.code::eq);
        applyCondition(builder, filter.profileStatusCode(), qEntity.profileStatus.code::eq);
        applyCondition(builder, filter.returnSupportCode(), qEntity.returnSupport.code::eq);
        // Con varios seccionamientos por perfil, filtrar por codigo pasa de "es" a "tiene".
        applyCondition(builder, filter.sectioningCode(),
                code -> qEntity.sectionings.any().code.eq(code));

        // Búsqueda general (SearchText)
        Optional.ofNullable(filter.searchText())
                .filter(text -> !text.isBlank())
                .ifPresent(text -> {
                    BooleanBuilder searchBuilder = new BooleanBuilder();
                    searchBuilder.or(qEntity.profileId.containsIgnoreCase(text));
                    searchBuilder.or(qEntity.track.name.containsIgnoreCase(text));
                    searchBuilder.or(qEntity.track.stations.any().name.containsIgnoreCase(text));
                    builder.and(searchBuilder);
                });

        return getRepository().findAll(builder, inPhysicalOrder(pageable))
                .map(getMapper()::toDTO);
    }

    /**
     * El orden de {@code /profiles/filter}: el que pida el cliente y, detras, el fisico (README_API.md
     * §4). Sin orden pedido, la lista sale en el orden fisico de cada via; antes salia sin
     * {@code ORDER BY}, en el que diera la base, y en la pantalla el 17-1.20 iba delante del 0-1.01.
     *
     * <p>Las vias van por su id, no por su nombre: el id es la columna del propio perfil y no une la
     * via, que haria desaparecer de la lista un perfil sin via. Dentro de una via, {@code orderInTrack}
     * (los nulos al final, como en {@code Track.profiles}), {@code kp} y {@code id}: el KP solo no
     * basta, porque una via puede ser dos tramos con la kilometracion reiniciada. Con un orden pedido
     * (por KP, por estado...) el fisico desempata, y sin desempate una pagina podria repetir o perder
     * filas iguales en la columna.
     */
    static Pageable inPhysicalOrder(Pageable pageable) {
        Sort requested = pageable.getSort();
        Set<String> present = new HashSet<>();
        requested.forEach(order -> present.add(order.getProperty()));
        Sort sort = requested.and(Sort.by(PHYSICAL_ORDER.stream()
                .filter(order -> !present.contains(order.getProperty()))
                .toList()));
        return pageable.isPaged()
                ? PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort)
                : Pageable.unpaged(sort);
    }

    /** El orden fisico de los perfiles, via a via. Ver {@link #inPhysicalOrder(Pageable)}. */
    static final Sort PHYSICAL_ORDER = Sort.by(
            Sort.Order.asc("track.id"),
            Sort.Order.asc("orderInTrack"),
            Sort.Order.asc("kp"),
            Sort.Order.asc("id"));

    /**
     * La ficha de un perfil ({@code GET /profiles/{id}/sheet}): el perfil con la forma de su detalle,
     * su puesto en el orden fisico de su via y el anterior y el siguiente, para recorrer la via perfil
     * a perfil desde la ficha.
     *
     * <p>Los vecinos salen de una consulta de tres columnas sobre la via entera
     * ({@code ProfileRepository.findSequenceOfTrack}), en el mismo orden que el esquema y que
     * {@code Track.profiles}: seiscientas filas en la via mas larga. No se cachea: lleva el detalle del
     * perfil, con sus hijos y sus decimales (ver {@code CacheableServicesTest}).
     *
     * <p>Lo que no existe, o esta borrado, es un 404 como el de {@link #getById(Long)}.
     */
    @Override
    @Transactional(readOnly = true)
    public ProfileSheetDTO getSheet(Long id) {
        ProfileDTO profile = getById(id);
        if (profile.getTrackId() == null) {
            return new ProfileSheetDTO(profile, 1, 1, null, null);
        }
        List<ProfileRepository.ProfileInTrack> sequence = repository.findSequenceOfTrack(profile.getTrackId());
        int index = 0;
        while (index < sequence.size() && !sequence.get(index).getId().equals(profile.getId())) {
            index++;
        }
        if (index == sequence.size()) {
            // Borrado entre las dos lecturas.
            throw notFound(id);
        }
        return new ProfileSheetDTO(profile, index + 1, sequence.size(),
                index > 0 ? neighbour(sequence.get(index - 1)) : null,
                index < sequence.size() - 1 ? neighbour(sequence.get(index + 1)) : null);
    }

    private static ProfileSheetDTO.Neighbour neighbour(ProfileRepository.ProfileInTrack row) {
        return new ProfileSheetDTO.Neighbour(row.getId(), row.getProfileId(),
                row.getKp() == null ? null : row.getKp().toPlainString());
    }

    @Override
    @Transactional(readOnly = true)
    public void processProfilesByTrack(Long trackId, Consumer<Profile> processor) {
        int pageSize = 500; // Tamaño óptimo de ventana
        Pageable pageRequest = PageRequest.of(0, pageSize);

        // Definimos la lógica de "búsqueda de la siguiente ventana"
        Function<Profile, List<Profile>> fetchNextWindow = (lastProfile) -> {
            if (lastProfile == null) {
                return repository.findByTrackIdOrderByKpAscIdAscGraph(trackId, pageRequest);
            }
            return repository.findNextPageGraph(trackId, lastProfile.getKp(), lastProfile.getId(), pageRequest);
        };

        // Creamos el iterador con nuestra lambda
        WindowIterator<Profile> iterator = new WindowIterator<>(fetchNextWindow);

        // Procesamos cada ventana de forma eficiente
        iterator.forEachRemaining(window -> {
            log.info("Procesando ventana de {} perfiles para la vía {}", window.size(), trackId);
            window.forEach(profile -> {
                processor.accept(profile);
                // PASO CLAVE: Desacoplar el objeto individual para liberar memoria
                entityManager.detach(profile);
            });
        });
    }

    /**
     * Una ventana de perfiles de una via ({@code GET /profiles/track/{id}/keyset}).
     *
     * <p>Transaccional, como las demas lecturas (ver {@code BaseService.findAll()}): mapear un perfil
     * recorre lo perezoso (sus seccionadores, sus anclajes, sus seccionamientos), y sin transaccion
     * eso era {@code LazyInitializationException}, un 500 en cuanto la via tenia un perfil. Las
     * mensulas y el brazo de cada una vienen en el {@code fetch} de la consulta: el brazo es el lado
     * inverso de un uno a uno y, si no viene con su mensula, cuesta un {@code select} por mensula.
     * Lo fija {@code ProfileWindowsIT}.
     */
    @Override
    @Transactional(readOnly = true)
    public List<ProfileDTO> getProfilesByKeyset(Long trackId, BigDecimal lastKp, Long lastId, int pageSize) {
        log.debug("Petición de ventana de perfiles para vía {} desde KP {}", trackId, lastKp);

        Pageable pageRequest = PageRequest.of(0, pageSize);
        List<Profile> entityPage;

        if (lastKp == null || lastId == null) {
            // Primera carga: traemos desde el principio de la vía
            entityPage = repository.findByTrackIdOrderByKpAscIdAsc(trackId, pageRequest);
        } else {
            // Carga de "Siguiente": usamos el Keyset para saltar instantáneamente al punto
            entityPage = repository.findNextPage(trackId, lastKp, lastId, pageRequest);
        }

        // Convertimos a DTO para el frontend
        return entityPage.stream()
                .map(mapper::toDTO)
                .toList();
    }

    /** Un tramo de una via por KP ({@code /range}). Transaccional y con el mismo {@code fetch} que la ventana. */
    @Override
    @Transactional(readOnly = true)
    public List<ProfileDTO> getProfilesByKpRange(Long trackId, BigDecimal startKp, BigDecimal endKp) {
        log.debug("Obteniendo sector de vía {}: del KP {} al {}", trackId, startKp, endKp);

        // Llamada al repositorio (aprovecha el índice compuesto)
        List<Profile> profiles = repository.findByKpRange(trackId, startKp, endKp);

        // Transformación funcional a DTO
        return profiles.stream()
                .map(mapper::toDTO)
                .toList();
    }
}
