package com.alejandro.mtoconfiguration.service.infraestructure.imports;

import com.alejandro.mtoconfiguration.model.commons.BaseDTO;
import com.alejandro.mtoconfiguration.model.commons.LovDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.CantileverDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.DisconnectorDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ExecutionPackageDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.SectionInsulatorDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.SectionInsulatorSwitchDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.StationDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.SteadyArmDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.TrackDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.CantileverMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.DisconnectorMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ExecutionPackageMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileLovCodes;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.SectionInsulatorMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.SectionInsulatorSwitchMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.StationMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.TrackMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.lov.AnchorageDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.AnchorageFoundationDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.CantileverTypeDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.DisconnectorFunctionDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.FoundationDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.PoleTypeDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.PortalDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.ProfileStatusDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.ReturnSupportDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.SectioningDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.SupportTypeDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.AssemblyConfigurationDTO;
import com.alejandro.mtoconfiguration.model.commons.SLovDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.SteadyArmTypeDTO;
import com.alejandro.mtoconfiguration.entity.infrastructure.Disconnector;
import com.alejandro.mtoconfiguration.entity.infrastructure.ExecutionPackage;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.SectionInsulator;
import com.alejandro.mtoconfiguration.entity.infrastructure.Station;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.entity.lov.DisconnectorFunction;
import com.alejandro.mtoconfiguration.enums.infrastructure.DisconnectorDriveType;
import com.alejandro.mtoconfiguration.enums.infrastructure.SectionInsulatorInstallationType;
import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.core.exception.ValidationException;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.BusinessEntityRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository.CantileverIds;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.DisconnectorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.DisconnectorRepository.LinkIds;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ExecutionPackageRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorSwitchRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorSwitchRepository.SwitchSnapshot;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.StationRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository;
import com.alejandro.mtoconfiguration.service.commons.MasterDataService;
import com.alejandro.mtoconfiguration.service.infraestructure.DisconnectorService;
import com.alejandro.mtoconfiguration.service.infraestructure.ExecutionPackageService;
import com.alejandro.mtoconfiguration.service.infraestructure.ProfileService;
import com.alejandro.mtoconfiguration.service.infraestructure.SectionInsulatorService;
import com.alejandro.mtoconfiguration.service.infraestructure.StationService;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.function.Supplier;

/**
 * Alta o modificacion de una entidad de infraestructura por su clave natural.
 *
 * <h2>Por que uno a uno y no por el arbol entero</h2>
 *
 * <p>Seria una linea mandar un {@code PUT /execution-packages/{id}} con paquete, vias,
 * perfiles y mensulas. Y seria una bomba: en la reconciliacion de colecciones que
 * documenta {@code README_API.md} §4, <b>el hijo que no mandas se borra</b>. Un
 * reimport de un maestro al que le faltase una via borraria esa via y, en cascada, sus
 * perfiles y sus mensulas. El importador va entidad a entidad.
 *
 * <p>Cada {@code create}/{@code update} abre <b>su propia transaccion</b> —son metodos
 * {@code @Transactional} de otro bean, asi que el proxy las separa de verdad—, con el
 * mismo razonamiento que documenta {@code ProfileBulkJobRunner}: una fila mala cuesta
 * una fila y no las 11.714 anteriores, y el progreso es visible mientras corre.
 *
 * <h2>Idempotencia</h2>
 *
 * <p>Se busca por la clave natural antes de escribir, apoyandose en los indices unicos
 * parciales de V12. Reimportar el mismo maestro no crea nada: eso es lo que hace que la
 * carga se pueda repetir sin miedo, y lo que comprueba {@code ProfileMasterImportIT}.
 */
@Service
@RequiredArgsConstructor
public class InfrastructureUpsertService {

    private final ExecutionPackageService executionPackageService;
    private final StationService stationService;
    private final TrackService trackService;
    private final ProfileService profileService;
    private final SectionInsulatorService sectionInsulatorService;
    private final DisconnectorService disconnectorService;

    private final ExecutionPackageRepository executionPackageRepository;
    private final StationRepository stationRepository;
    private final TrackRepository trackRepository;
    private final ProfileRepository profileRepository;
    private final CantileverRepository cantileverRepository;
    private final SectionInsulatorRepository sectionInsulatorRepository;
    private final SectionInsulatorSwitchRepository sectionInsulatorSwitchRepository;
    private final DisconnectorRepository disconnectorRepository;
    private final BusinessEntityRepository businessEntityRepository;
    private final MasterDataService masterDataService;

    /**
     * Separador de las columnas multivalor del maestro.
     *
     * <p>No es el espacio, y no puede serlo: hay codigos del catalogo que <b>llevan</b>
     * espacios —{@code 'A/S Diag S/A'}, {@code 'T-SIGN FOUND.'}, {@code 'CP+AnMC 265,00'}—,
     * asi que partir por espacios rompe uno de esos en trozos que no existen. Partiendo
     * {@code 'P30(CS) A/S Diag'}, que es UN codigo, se inventaba un {@code 'Diag'} y con el
     * se caian 142 perfiles. {@code build_profile_master.py} escribe la barra, y solo la
     * escribe cuando ha comprobado que cada parte esta en el catalogo.
     */
    private static final String LOV_SEPARATOR = "\\|";

    /** Un SI de la hoja: la misma manga ancha que ENABLED en {@code ProfileMasterParser}. */
    private static final Set<String> YES = Set.of("SI", "SÍ", "S", "X", "TRUE", "1");
    /** Y su espejo. Lo que no esta en ninguno de los dos no se adivina. */
    private static final Set<String> NO = Set.of("NO", "N", "FALSE", "0");

    public UpsertResult upsertExecutionPackage(ExecutionPackageMasterRow row, boolean dryRun) {
        Optional<ExecutionPackage> existing = executionPackageRepository.findByNameIgnoreCase(row.name());

        ExecutionPackageDTO dto = new ExecutionPackageDTO();
        dto.setName(row.name());
        dto.setInitialPackage(row.initialPackage());
        dto.setLength(row.length());
        dto.setStartDate(row.startDate());
        dto.setEndDate(row.endDate());
        dto.setEnabled(row.enabled());
        dto.setCompanyId(resolveCompany(row.companyIdentificationNumber()));
        // Las vias y las estaciones las escribe este importador UNA A UNA, mas abajo. Aqui se
        // mandan a null para decir "de estas colecciones no digo nada": el DTO las inicializa a
        // lista vacia, y una lista vacia significa "este paquete ya no tiene ninguna", que con
        // cascade=ALL y orphanRemoval borraba en la segunda pasada las 39 estaciones, las 174
        // vias y con ellas los 11.714 perfiles, para volver a crearlo todo acto seguido.
        dto.setStations(null);
        dto.setTracks(null);

        return write(existing.map(entity -> entity.getId()), dto,
                executionPackageService::create, executionPackageService::update,
                existing.filter(entity -> sinCambios(entity, dto)).isPresent(), dryRun);
    }

    public UpsertResult upsertStation(StationMasterRow row, Long executionPackageId, boolean dryRun) {
        Optional<Station> existing = stationRepository
                .findByExecutionPackageIdAndNameIgnoreCase(executionPackageId, row.name());

        StationDTO dto = new StationDTO();
        dto.setName(row.name());
        // Un maestro sin la columna NOMBRE_COMPLETO no dice nada del nombre completo: se queda el
        // guardado, que el PUT pisaria con null. Con la columna, una celda vacia lo quita.
        dto.setFullName(row.fullName() == null
                ? existing.map(Station::getFullName).orElse(null)
                : blankToNull(row.fullName()));
        dto.setExecutionPackageId(executionPackageId);
        // Ver upsertExecutionPackage: null es "no toques esta coleccion". Las vias las liga cada
        // via consigo misma (el lado dueño de la N:M es Track.stations) y los seccionadores y
        // aisladores no los trae el maestro todavia; mandar la lista vacia los borraria.
        dto.setTracks(null);
        dto.setDisconnectors(null);
        dto.setSectionInsulators(null);

        return write(existing.map(entity -> entity.getId()), dto,
                stationService::create, stationService::update,
                existing.filter(entity -> sinCambios(entity, dto)).isPresent(), dryRun);
    }

    public UpsertResult upsertTrack(TrackMasterRow row, Long executionPackageId,
                                    List<Long> stationIds, boolean dryRun) {
        Optional<Track> existing = trackRepository
                .findByExecutionPackageIdAndNameIgnoreCase(executionPackageId, row.name());

        TrackDTO dto = new TrackDTO();
        dto.setName(row.name());
        dto.setEnabled(row.enabled());
        dto.setExecutionPackageId(executionPackageId);
        // Lista vacia es una respuesta valida: la via cuelga del paquete, no de una estacion.
        // Y son VARIAS porque una via larga atraviesa varias sin dejar de ser una via.
        // Modificable por lo mismo que lovList: el mapper generado la reconcilia con clear().
        dto.setStationIds(new ArrayList<>(stationIds == null ? List.of() : stationIds));
        // Ver upsertExecutionPackage: los perfiles los escribe este importador uno a uno. Con la
        // lista vacia, reimportar borraba los perfiles de la via —hasta 634 en la mas larga—
        // antes de volver a crearlos.
        dto.setProfiles(null);

        return write(existing.map(entity -> entity.getId()), dto,
                trackService::create, trackService::update,
                existing.filter(entity -> sinCambios(entity, dto)).isPresent(), dryRun);
    }

    /**
     * Alta o modificacion de un aislador de seccion <b>con sus agujas</b>, en una sola transaccion.
     *
     * <p>Las agujas viajan anidadas y no sueltas por lo mismo que las mensulas del perfil: no tienen
     * servicio propio y su lado inverso lo pone el padre. La diferencia es que la aguja SI tiene
     * clave natural dentro de su aislador —el codigo del plano, {@code W31}—, asi que se emparejan
     * por codigo y no por posicion: reimportar conserva el id de cada aguja aunque cambie el orden
     * o aparezca una nueva en medio.
     *
     * <p>Las que ya existen y el maestro no manda no se incluyen, y la reconciliacion del mapper las
     * borra: es lo correcto cuando un aislador pasa de dos agujas a una.
     */
    public UpsertResult upsertSectionInsulator(SectionInsulatorMasterRow row, Long stationId,
                                               Long trackId, Long connectedTrackId,
                                               List<SectionInsulatorSwitchMasterRow> switches,
                                               Map<String, Long> trackIdsByName,
                                               boolean dryRun) {

        Optional<SectionInsulator> existing = sectionInsulatorRepository
                .findByNameIgnoreCaseAndStationId(row.name(), stationId);

        SectionInsulatorDTO dto = new SectionInsulatorDTO();
        dto.setName(row.name());
        dto.setEnabled(row.enabled());
        dto.setStationId(stationId);
        dto.setKp(row.kp());
        dto.setInstallationType(SectionInsulatorInstallationType.fromCode(row.installationType()));
        dto.setTrackId(trackId);
        dto.setConnectedTrackId(connectedTrackId);
        dto.setSwitches(buildSwitches(switches, trackIdsByName,
                existing.map(entity -> sectionInsulatorSwitchRepository
                                .findSnapshotsBySectionInsulatorId(entity.getId()))
                        .orElseGet(List::of)));

        // El aislador SI se compara, al contrario que el perfil: su subarbol es una lista corta de
        // agujas, asi que la comparacion cuesta una consulta de escalares y evita reescribir en
        // cada reimportacion filas que no han cambiado, con la revision de Envers que eso arrastra.
        return write(existing.map(entity -> entity.getId()), dto,
                sectionInsulatorService::create, sectionInsulatorService::update,
                existing.filter(entity -> sinCambios(entity, dto)).isPresent(), dryRun);
    }

    /**
     * Empareja cada aguja del maestro con la que ya existe con el mismo codigo.
     *
     * @param trackIdsByName vias del paquete, indexadas por nombre en mayusculas. Una via que el
     *                       maestro nombra y no existe deja la aguja sin via, que es un dato
     *                       valido: la columna es anulable
     */
    private List<SectionInsulatorSwitchDTO> buildSwitches(List<SectionInsulatorSwitchMasterRow> rows,
                                                          Map<String, Long> trackIdsByName,
                                                          List<SwitchSnapshot> existing) {
        Map<String, Long> idByCode = existing.stream()
                .filter(ids -> ids.getCode() != null)
                .collect(Collectors.toMap(
                        ids -> normalize(ids.getCode()),
                        SwitchSnapshot::getSwitchId,
                        (first, second) -> first));

        List<SectionInsulatorSwitchDTO> result = new ArrayList<>();

        for (SectionInsulatorSwitchMasterRow row : rows == null ? List.<SectionInsulatorSwitchMasterRow>of() : rows) {
            SectionInsulatorSwitchDTO dto = new SectionInsulatorSwitchDTO();
            dto.setId(idByCode.get(normalize(row.code())));
            dto.setCode(row.code().trim());
            dto.setKp(row.kp());
            dto.setTurnoutDenominator(row.turnoutDenominator());
            dto.setTrackId(trackIdsByName == null ? null : trackIdsByName.get(normalize(row.track())));
            dto.setEnabled(row.enabled());
            result.add(dto);
        }

        return result;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Alta o modificacion de un seccionador, en un poste o sin el.
     *
     * <p>El poste llega ya resuelto: lo busca el importador entre los perfiles que acaba de cargar,
     * que es donde sabe si la via repite su identificador. En simulacion llega a null si el poste es
     * un alta de esta misma carga; no se escribe nada, y la fila se cuenta igual que en la real.
     *
     * <p>Con poste, el KP propio no viaja: es el del perfil (V26). Una fila con poste <b>y</b> con KP
     * se señala aqui con las columnas de la hoja, y no con el {@code BUS-001 [kp]} del validador, que
     * no dice que es lo que sobra. La via propia si puede ir con poste: es la que maniobra cuando no
     * es la del poste, y la resuelve el importador.
     *
     * <p>La via conectada (V27) llega resuelta por el importador, que ya ha comprobado que es de su
     * paquete y que no es la propia; con poste o sin el, viaja tal cual.
     *
     * <p>La clave natural es el nombre dentro del paquete, y no dentro de la estacion, porque la
     * estacion es opcional: uno en plena via, en una zona neutra o en una subestacion no es de
     * ninguna. Un nombre que ya esta dos veces en el paquete no se resuelve eligiendo uno: la fila
     * sale en el informe. Asi, cambiar la estacion de un seccionador en la hoja lo modifica, en vez
     * de dar de alta otro con el mismo nombre.
     *
     * @param stationId        su estacion; null en uno que no es de ninguna
     * @param packageId        su paquete, donde se busca por nombre; null en la simulacion si el
     *                         paquete se da de alta en la misma carga, y entonces el seccionador
     *                         tambien es nuevo
     * @param trackId          la via propia: la de uno sin poste, o la que maniobra uno en un poste
     *                         cuando no es la del poste; null en los demas, y en la simulacion si
     *                         esa via se da de alta en la misma carga
     * @param connectedTrackId la otra via de uno que pone dos en paralelo; null en los demas, y en la
     *                         simulacion si esa via se da de alta en la misma carga
     */
    public UpsertResult upsertDisconnector(DisconnectorMasterRow row, Long stationId, Long packageId,
                                           Long profileId, Long trackId, Long connectedTrackId,
                                           boolean dryRun) {
        boolean onAPole = !StringUtils.isBlank(row.profileId());
        if (onAPole && !StringUtils.isBlank(row.kp())) {
            throw new ValidationException("KP es el del seccionador sin poste, y este va en el poste "
                    + row.profileId().trim() + ", que ya tiene el suyo: deja KP vacio o quita PROFILE_ID");
        }

        List<Disconnector> sameName = packageId == null ? List.of()
                : disconnectorRepository.findByNameInPackage(row.name(), packageId);
        if (sameName.size() > 1) {
            throw new ValidationException("el nombre '" + row.name().trim() + "' ya esta "
                    + sameName.size() + " veces en el paquete " + row.executionPackage().trim()
                    + ", y el maestro identifica cada seccionador por su paquete y su nombre");
        }
        Optional<Disconnector> existing = sameName.stream().findFirst();

        DisconnectorDTO dto = new DisconnectorDTO();
        dto.setName(row.name());
        dto.setStationId(stationId);
        dto.setProfileId(profileId);
        dto.setKp(onAPole || StringUtils.isBlank(row.kp()) ? null : row.kp().trim());
        dto.setTrackId(trackId);
        dto.setConnectedTrackId(connectedTrackId);
        dto.setOnLoad(yesNo(row.onLoad(), "ON_LOAD"));
        dto.setNormallyOpen(yesNo(row.normallyOpen(), "NORMALLY_OPEN"));
        dto.setDriveType(driveType(row.driveType()));
        // En blanco viaja a null y lo rechaza el validador, que la exige.
        dto.setDisconnectorFunction(lov(row.disconnectorFunction(), DisconnectorFunctionDTO::new));

        requireResolvableFunction(row.disconnectorFunction());

        return write(existing.map(entity -> entity.getId()), dto,
                disconnectorService::create, disconnectorService::update,
                existing.filter(entity -> sinCambios(entity, dto)).isPresent(), dryRun);
    }

    /**
     * Un SI/NO de la hoja; vacio es "sin dato". Lo demas no se adivina: un estado normal leido al
     * reves es peor que uno que falta, asi que la fila sale en el informe con su columna.
     */
    private static Boolean yesNo(String raw, String column) {
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (YES.contains(value)) {
            return Boolean.TRUE;
        }
        if (NO.contains(value)) {
            return Boolean.FALSE;
        }
        throw new ValidationException(column + " '" + raw.trim() + "' no es SI ni NO");
    }

    /** Por lo mismo que {@link #yesNo}: un accionamiento que no se entiende señala su fila. */
    private static DisconnectorDriveType driveType(String raw) {
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        DisconnectorDriveType value = DisconnectorDriveType.fromCode(raw);
        if (value == null) {
            throw new ValidationException("DRIVE_TYPE '" + raw.trim() + "' no es MOTOR ni MANUAL");
        }
        return value;
    }

    /**
     * La funcion tiene que existir en su catalogo, por lo mismo que {@link #requireResolvableCodes}:
     * el mapper resuelve un codigo desconocido a null sin quejarse y el validador solo mira que
     * venga informado, asi que el seccionador se guardaria sin funcion mientras el informe lo cuenta
     * como cargado.
     */
    private void requireResolvableFunction(String code) {
        List<String> unresolved = new ArrayList<>();
        check(unresolved, "DISCONNECTOR_FUNCTION", code, masterDataService::getDisconnectorFunctionByCode);
        if (!unresolved.isEmpty()) {
            throw new NotFoundException("codigos que no existen habilitados en su catalogo: "
                    + String.join(", ", unresolved));
        }
    }

    /**
     * Los seccionadores vivos que ya cuelgan de un poste, por nombre. Un poste admite varios (V29),
     * asi que el importador los mira para decir cual es el que no esta en su hoja: renombrar en la
     * hoja uno ya cargado es, para su clave natural, otro seccionador, y sin esto quedarian los dos.
     */
    public List<String> disconnectorNamesOnPole(Long profileId) {
        return profileId == null ? List.of() : disconnectorRepository.findNamesOnPole(profileId);
    }

    /** El KP de la fila como numero, o vacio si el origen no trajo uno utilizable. */
    private static Optional<BigDecimal> kilometricPoint(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new BigDecimal(value.trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Alta o modificacion de un perfil <b>con sus mensulas</b>, en una sola transaccion.
     *
     * <p>Las mensulas viajan anidadas y no sueltas porque no tienen clave natural
     * ({@code Cantilever.equals} es solo por id): creadas aparte no habria forma de
     * saber cual es cual al reimportar. Se reconcilian por {@code SLOT} contra las que
     * ya existen, ordenadas por id, que es el orden que fija {@code @OrderBy} en la
     * entidad. Sin eso, cada reimport las borraria y las volveria a insertar, perdiendo
     * sus identificadores y su histórico de auditoria.
     */
    public UpsertResult upsertProfile(ProfileMasterRow row, Long trackId,
                                      List<CantileverMasterRow> cantilevers, boolean dryRun) {
        // El KP entra en la clave natural desde V18 (ver ProfileRepository). Viaja como texto,
        // asi que hay que convertirlo; si no es un numero no se busca nada y la fila entra por
        // el camino de alta, donde ProfileValidator la rechaza con el campo señalado.
        // Solo el ID. Antes se traia el perfil entero con profileService.getById, que
        // devuelve un proxy de getReferenceById: fuera de una transaccion —y este metodo
        // no la abre— mapearlo revienta con LazyInitializationException, asi que las
        // 11.714 modificaciones de la segunda pasada fallaban una por una. De la mensula
        // que ya existe basta con su id, y eso es una proyeccion de escalares.
        Optional<Profile> stored = kilometricPoint(row.kp())
                .flatMap(kp -> profileRepository
                        .findByTrackIdAndProfileIdIgnoreCaseAndKp(trackId, row.profileId(), kp));
        Optional<Long> existing = stored.map(entity -> entity.getId());

        ProfileDTO dto = new ProfileDTO();
        dto.setProfileId(row.profileId());
        dto.setKp(row.kp());
        dto.setOrderInTrack(row.orderInTrack());
        dto.setTrackId(trackId);
        dto.setSpan(row.span());
        dto.setHeightCantileverSupport(row.heightCantileverSupport());
        dto.setPoleGaugeLocation(row.poleGaugeLocation());
        dto.setRailPoleDistance(row.railPoleDistance());
        applyCoordinates(dto, row, stored);
        requireResolvableCodes(row, cantilevers);
        applyLovCodes(dto, row.profileStatus(), row.lov());
        dto.setCantilevers(buildCantilevers(cantilevers,
                existing.map(cantileverRepository::findIdsByProfileIdOrderByIdAsc)
                        .orElseGet(List::of)));

        // Un perfil NO se compara: ver la nota de sinCambios(). Su modificacion cuesta lo que
        // cuesta el perfil y sus tres mensulas, que es lo que se puede pagar por fila.
        return write(existing, dto, profileService::create, profileService::update, false, dryRun);
    }

    /**
     * Las coordenadas del poste (V36). Si la fila las trae, son las suyas (una sola, o una fuera de
     * rango, la rechaza {@code ProfileValidator} con su campo; una que no es un numero rechaza la fila aqui). Si no trae ninguna —la celda vacia, o
     * un maestro sin las columnas—, la fila <b>no dice nada</b> de ellas y el perfil conserva las que
     * tuviera: los cuadernos de los EP no las traen, asi que se ponen a mano desde las aplicaciones, y
     * sin esto cada reimportacion del maestro las borraria. Son dos columnas de la fila ya leida
     * para buscar el perfil: no cuesta ninguna consulta.
     */
    private static void applyCoordinates(ProfileDTO dto, ProfileMasterRow row, Optional<Profile> stored) {
        // La misma instancia que pone el parser: una celda escrita que no es un numero.
        if (row.latitude() == ProfileMasterRow.UNREADABLE_COORDINATE) {
            throw new ValidationException("LATITUDE no es un numero");
        }
        if (row.longitude() == ProfileMasterRow.UNREADABLE_COORDINATE) {
            throw new ValidationException("LONGITUDE no es un numero");
        }
        if (row.latitude() == null && row.longitude() == null) {
            stored.ifPresent(profile -> {
                dto.setLatitude(profile.getLatitude());
                dto.setLongitude(profile.getLongitude());
            });
            return;
        }
        dto.setLatitude(row.latitude());
        dto.setLongitude(row.longitude());
    }

    /**
     * Empareja cada mensula del maestro con la que ya existe en la misma posicion.
     *
     * <p>Las existentes llegan ya ordenadas por id —lo pide la consulta, que es el mismo
     * orden estable del {@code @OrderBy("id ASC")} de la entidad—, asi que el {@code SLOT} 1
     * del maestro es la primera, el 2 la segunda y asi. Las que sobran no se mandan, y la reconciliacion del mapper las borra: es lo
     * correcto cuando un perfil pasa de tres mensulas a dos.
     */
    private List<CantileverDTO> buildCantilevers(List<CantileverMasterRow> rows,
                                                 List<CantileverIds> existing) {
        List<CantileverDTO> result = new ArrayList<>();
        List<CantileverMasterRow> ordered = rows.stream()
                .sorted(Comparator.comparingInt(CantileverMasterRow::slot))
                .toList();

        for (int index = 0; index < ordered.size(); index++) {
            CantileverMasterRow row = ordered.get(index);
            CantileverIds previous = index < existing.size() ? existing.get(index) : null;

            CantileverDTO dto = new CantileverDTO();
            dto.setId(previous == null ? null : previous.getCantileverId());
            dto.setStagger(row.stagger());
            dto.setCatenaryHeight(row.catenaryHeight());
            dto.setCwElevation(row.cwElevation());
            dto.setCwHeight(row.cwHeight());
            dto.setWindDeflection(row.windDeflection());
            dto.setArmAngle(row.armAngle());
            dto.setCantileverType(lov(row.cantileverType(), CantileverTypeDTO::new));
            dto.setSteadyArm(buildSteadyArm(row, previous));
            result.add(dto);
        }
        return result;
    }

    /**
     * El brazo solo se manda si el origen trae su tipo.
     *
     * <p>4.816 de las 14.592 mensulas del maestro no traen ninguno, y la relacion es
     * opcional desde V12. Mandar un brazo vacio crearia una fila sin sentido.
     */
    private SteadyArmDTO buildSteadyArm(CantileverMasterRow row, CantileverIds previous) {
        if (StringUtils.isBlank(row.steadyArmType())) {
            return null;
        }

        SteadyArmDTO dto = new SteadyArmDTO();
        if (previous != null && previous.getSteadyArmId() != null) {
            dto.setId(previous.getSteadyArmId());
        }
        dto.setLength(row.steadyArmLength());
        dto.setSteadyArmType(lov(row.steadyArmType(), SteadyArmTypeDTO::new));
        return dto;
    }

    private void applyLovCodes(ProfileDTO dto, String profileStatus, ProfileLovCodes lov) {
        dto.setProfileStatus(lov(profileStatus, ProfileStatusDTO::new));
        // El maestro trae los codigos separados por barra: 'A/S|P50' son DOS.
        dto.setSectionings(lovList(lov.sectioning(), SectioningDTO::new));
        dto.setAnchorages(lovList(lov.anchorage(), AnchorageDTO::new));
        dto.setAnchorageFoundation(lov(lov.anchorageFoundation(), AnchorageFoundationDTO::new));
        dto.setFoundation(lov(lov.foundation(), FoundationDTO::new));
        dto.setPoleType(lov(lov.poleType(), PoleTypeDTO::new));
        dto.setPortal(lov(lov.portal(), PortalDTO::new));
        dto.setReturnSupport(lov(lov.returnSupport(), ReturnSupportDTO::new));
        dto.setSectioningFeedings(lovList(lov.sectioningFeeding(), DisconnectorFunctionDTO::new));
        dto.setSupportType(lov(lov.supportType(), SupportTypeDTO::new));
        dto.setAssemblyConfiguration(lov(lov.assemblyConfiguration(), AssemblyConfigurationDTO::new));
    }

    /**
     * Una LOV se referencia por codigo; un codigo en blanco significa "el origen no lo
     * trae" y deja la relacion sin tocar.
     */
    private <T extends LovDTO> T lov(String code, Supplier<T> factory) {
        if (StringUtils.isBlank(code)) {
            return null;
        }
        T dto = factory.get();
        dto.setCode(code.trim());
        return dto;
    }

    /**
     * El paquete se declara con el NIF de la empresa y no con su id: un numero en un
     * YAML versionado no significa nada para quien lo revisa, y ademas cambia de entorno
     * a entorno. Si no existe se deja a null y lo rechaza el validador, que dira que
     * falta {@code companyId}.
     */
    /**
     * Traduce el NIF que declara el maestro al identificador de la empresa.
     *
     * <p><b>Busca, no da de alta.</b> Este repositorio no tiene servicio ni endpoint que
     * escriba {@code business_entity}, asi que un NIF que no este en la tabla no se puede
     * resolver. La unica empresa que viene puesta es la que siembra {@code V19}: Syneox,
     * NIF B10744258, que es la que declaran los once paquetes de {@code topology.yml}.
     * Cualquier otra hay que darla de alta por fuera.
     *
     * <p>Por eso los dos casos fallan aqui, con su nombre y su motivo, en vez de devolver
     * {@code null} y dejar que el validador diga <i>«companyId es obligatorio»</i>: ese
     * mensaje nombra un campo que quien edita {@code topology.yml} no ve —alli se escribe
     * un NIF, no un id— y no distingue el hueco del NIF equivocado. Con once paquetes
     * apuntando a la misma empresa, un NIF mal tecleado tumbaba los once y el informe
     * repetia once veces que faltaba un campo que si estaba puesto.
     */
    /**
     * Comprueba que TODO codigo de lista de valores que trae la fila existe en su catalogo.
     *
     * <p>Sin esto la carga es peor que un fallo: {@code MasterDataService} resuelve un codigo
     * desconocido a {@code null} en silencio, el validador no consulta ningun catalogo —solo
     * exige que {@code profileStatus} venga informado— y el perfil se guarda con la clave
     * ajena vacia mientras el informe lo cuenta como cargado. Es exactamente lo que dejo
     * {@code profile_status} sin sembrar hasta V12, multiplicado por las diez relaciones.
     *
     * <p>Se juntan TODOS los codigos que fallan en un unico error en vez de parar en el
     * primero: quien corrige el maestro quiere la lista entera de una pasada, no descubrir
     * uno por ejecucion.
     */
    private void requireResolvableCodes(ProfileMasterRow row, List<CantileverMasterRow> cantilevers) {
        List<String> unresolved = new ArrayList<>();

        check(unresolved, "profileStatus", row.profileStatus(), masterDataService::getProfileStatusByCode);
        ProfileLovCodes lov = row.lov();
        // El seccionamiento viene en plural: se comprueba codigo a codigo.
        if (!StringUtils.isBlank(lov.sectioning())) {
            for (String code : lov.sectioning().trim().split(LOV_SEPARATOR)) {
                check(unresolved, "sectioning", code, masterDataService::getSectioningByCode);
            }
        }
        if (!StringUtils.isBlank(lov.anchorage())) {
            for (String code : lov.anchorage().trim().split(LOV_SEPARATOR)) {
                check(unresolved, "anchorage", code, masterDataService::getAnchorageByCode);
            }
        }
        check(unresolved, "anchorageFoundation", lov.anchorageFoundation(),
                masterDataService::getAnchorageFoundationByCode);
        check(unresolved, "foundation", lov.foundation(), masterDataService::getFoundationByCode);
        check(unresolved, "poleType", lov.poleType(), masterDataService::getPoleTypeByCode);
        check(unresolved, "portal", lov.portal(), masterDataService::getPortalByCode);
        check(unresolved, "returnSupport", lov.returnSupport(), masterDataService::getReturnSupportByCode);
        check(unresolved, "supportType", lov.supportType(), masterDataService::getSupportTypeByCode);
        check(unresolved, "assemblyConfiguration", lov.assemblyConfiguration(),
                masterDataService::getAssemblyConfigurationByCode);
        if (!StringUtils.isBlank(lov.sectioningFeeding())) {
            for (String code : lov.sectioningFeeding().trim().split(LOV_SEPARATOR)) {
                check(unresolved, "sectioningFeeding", code,
                        masterDataService::getDisconnectorFunctionByCode);
            }
        }

        for (CantileverMasterRow cantilever : cantilevers) {
            String slot = "cantilever[" + cantilever.slot() + "].";
            check(unresolved, slot + "cantileverType", cantilever.cantileverType(),
                    masterDataService::getCantileverTypeByCode);
            check(unresolved, slot + "steadyArmType", cantilever.steadyArmType(),
                    masterDataService::getSteadyArmTypeByCode);
        }

        if (!unresolved.isEmpty()) {
            throw new NotFoundException(
                    "codigos que no existen habilitados en su catalogo: "
                            + String.join(", ", unresolved)
                            + "; regenera el maestro con build_profile_master.py, que ahora los "
                            + "saca en NO_RECONOCIDO antes de importar");
        }
    }

    /**
     * Varios codigos en una celda, separados por {@link #LOV_SEPARATOR}.
     *
     * <p>Solo el seccionamiento admite mas de uno: es corriente que un perfil de estacion lleve
     * 'A/S' y 'P50' a la vez. En las demas listas de valores una celda con dos codigos es una
     * anomalia, no el caso normal, y por eso alli sigue fallando.
     *
     * <p><b>La lista vacia tiene que ser MODIFICABLE</b>, y no {@code List.of()}. Al terminar
     * el alta, {@code BaseService.create} vuelca la entidad guardada sobre el DTO, y el mapper
     * generado reconcilia cada coleccion con {@code dto.getX().clear()} seguido de
     * {@code addAll(...)}. Sobre una lista inmutable eso es un
     * {@code UnsupportedOperationException} <b>despues</b> del insert, que tira la transaccion
     * entera: 11.091 de los 11.714 perfiles del maestro —todos los que no traen seccionamiento,
     * anclaje o alimentacion— se perdian asi, y el sintoma no nombraba ni el campo ni la fila.
     */
    private <T extends SLovDTO> List<T> lovList(String codes, Supplier<T> factory) {
        if (StringUtils.isBlank(codes)) {
            return new ArrayList<>();
        }
        List<T> result = new ArrayList<>();
        for (String code : codes.trim().split(LOV_SEPARATOR)) {
            if (StringUtils.isBlank(code)) {
                continue;
            }
            T dto = factory.get();
            dto.setCode(code.trim());
            result.add(dto);
        }
        return result;
    }

    /** Un codigo en blanco es un hueco legitimo; uno informado tiene que resolver. */
    private <T> void check(List<String> unresolved, String field, String code,
                           Function<String, T> resolver) {
        if (StringUtils.isBlank(code)) {
            return;
        }
        if (resolver.apply(code.trim()) == null) {
            unresolved.add(field + "='" + code.trim() + "'");
        }
    }

    private Long resolveCompany(String identificationNumber) {
        if (StringUtils.isBlank(identificationNumber)) {
            throw new ValidationException(
                    "el paquete no declara company_identification_number: rellenalo en "
                            + "data/tools/topology.yml y vuelve a generar el maestro");
        }
        String nif = identificationNumber.trim();
        return businessEntityRepository.findByIdentificationNumber(nif)
                .map(entity -> entity.getId())
                .orElseThrow(() -> new NotFoundException(
                        "no existe ninguna empresa con NIF '" + nif + "' en business_entity; "
                                + "las empresas vienen de un maestro externo, asi que revisa el "
                                + "NIF en data/tools/topology.yml o da de alta la empresa antes "
                                + "de importar"));
    }

    /**
     * Nada que escribir: lo que trae el maestro es ya lo que hay en la tabla.
     *
     * <h2>Por que esto no es una optimizacion cosmetica</h2>
     *
     * <p>{@code BaseService.update} termina con un {@code updateDTOFromEntity(savedEntity, dto)},
     * y los DTO de infraestructura anidan el arbol entero:
     * {@code ExecutionPackageDTO -> tracks[], stations[]}, {@code StationDTO -> tracks[],
     * disconnectors[], sectionInsulators[]}, {@code TrackDTO -> profiles[] -> cantilevers[]}.
     * Modificar <b>un</b> paquete materializa por tanto su subarbol completo. Con la base vacia
     * —la primera carga— eso no cuesta nada porque el paquete se crea sin hijos; con los 11.714
     * perfiles ya dentro, cada uno de los 11 paquetes arrastra los suyos, y luego otra vez cada
     * una de las 39 estaciones y cada una de las 174 vias. Medido contra el entorno local: la
     * primera carga hizo 11.938 elementos en 16 minutos y la segunda iba por 5 elementos por
     * minuto, o sea horas.
     *
     * <h2>Solo escalares, nunca una asociacion</h2>
     *
     * <p>Este servicio NO abre transaccion —cada {@code create}/{@code update} abre la suya—, asi
     * que la entidad que devuelve la busqueda por clave natural llega <b>detached</b>: tocar ahi
     * {@code getCompany()} o {@code getStations()}, que son {@code LAZY}, revienta con
     * {@code LazyInitializationException} y tumba las 224 filas una por una. De ahi que los
     * escalares se lean de la entidad y todo lo demas venga de una proyeccion
     * ({@code findCompanyIdById}, {@code findStationIdsById}): una consulta de ids, sin
     * inicializar nada. Es la misma trampa que ya documenta {@code upsertProfile} sobre
     * {@code profileService.getById}, y ningun test con dobles puede verla porque un POJO no es
     * un proxy de Hibernate.
     *
     * <h2>Por que el perfil no se compara</h2>
     *
     * <p>Un perfil no anida mas que sus mensulas, de modo que su modificacion cuesta lo que cuesta
     * el, y no hay nada patologico que evitar. Compararlo, en cambio, obliga a mirar seis listas de
     * valores de un solo valor, tres colecciones y las mensulas con sus brazos: una decena de
     * consultas por perfil, once mil veces, para ahorrar una escritura que ya es proporcional. Y un
     * falso «sin cambios» ahi es el peor fallo posible de un importador —una correccion del
     * workbook que no llega a la tabla y nadie lo nota—, asi que ante la duda se escribe.
     */
    private boolean sinCambios(ExecutionPackage entity, ExecutionPackageDTO dto) {
        return Objects.equals(entity.getName(), dto.getName())
                && Objects.equals(entity.getInitialPackage(), dto.getInitialPackage())
                && Objects.equals(entity.getLength(), dto.getLength())
                && Objects.equals(entity.getStartDate(), dto.getStartDate())
                && Objects.equals(entity.getEndDate(), dto.getEndDate())
                && entity.isEnabled() == dto.isEnabled()
                && Objects.equals(
                        executionPackageRepository.findCompanyIdById(entity.getId()).orElse(null),
                        dto.getCompanyId());
    }

    /**
     * El nombre y el nombre completo son lo unico que el maestro dice de una estacion; el paquete ya
     * lo fija la busqueda.
     */
    private static boolean sinCambios(Station entity, StationDTO dto) {
        return Objects.equals(entity.getName(), dto.getName())
                && Objects.equals(entity.getFullName(), dto.getFullName());
    }

    /**
     * Las estaciones de la via entran en la comparacion porque el maestro SI las manda.
     *
     * <p>Se comparan como conjunto y no como lista: {@code Track.stations} es un {@code Set} y su
     * orden no significa nada, asi que una diferencia de orden no es un cambio.
     */
    private boolean sinCambios(Track entity, TrackDTO dto) {
        if (!Objects.equals(entity.getName(), dto.getName())
                || !Objects.equals(entity.getEnabled(), dto.getEnabled())) {
            return false;
        }

        Set<Long> actuales = new HashSet<>(trackRepository.findStationIdsById(entity.getId()));
        Set<Long> nuevas = new HashSet<>(
                dto.getStationIds() == null ? List.of() : dto.getStationIds());
        return actuales.equals(nuevas);
    }

    /**
     * Escalares del aislador, sus dos vias y sus agujas.
     *
     * <p>Las vias se leen con una proyeccion de ids y NO con {@code entity.getTrack()}: este
     * servicio no abre transaccion, asi que la entidad que devuelve la busqueda por clave natural
     * llega <b>detached</b> y tocar ahi un {@code LAZY} revienta con
     * {@code LazyInitializationException}, tumbando cada fila una por una. Es la misma trampa que
     * documentan {@code upsertExecutionPackage} y {@code upsertProfile}, y ningun test con dobles
     * puede verla porque un POJO no es un proxy de Hibernate.
     *
     * <p>Las agujas se comparan por lo mismo que son el dato que trae el maestro: (codigo, KP,
     * tangente, via). Se comparan como <b>conjunto</b> porque el orden lo fija el
     * {@code @OrderBy} de la entidad, no el maestro, asi que una diferencia de orden no es un
     * cambio.
     */
    private boolean sinCambios(SectionInsulator entity, SectionInsulatorDTO dto) {
        if (!Objects.equals(entity.getName(), dto.getName())
                || !Objects.equals(entity.getEnabled(), dto.getEnabled())
                || !Objects.equals(entity.getInstallationType(), dto.getInstallationType())
                || !sameKp(entity.getKp(), dto.getKp())) {
            return false;
        }

        var trackIds = sectionInsulatorRepository.findTrackIdsById(entity.getId());
        Long actualTrackId = trackIds.map(SectionInsulatorRepository.TrackIds::getTrackId).orElse(null);
        Long actualConnectedTrackId = trackIds
                .map(SectionInsulatorRepository.TrackIds::getConnectedTrackId).orElse(null);

        if (!Objects.equals(actualTrackId, dto.getTrackId())
                || !Objects.equals(actualConnectedTrackId, dto.getConnectedTrackId())) {
            return false;
        }

        return sameSwitches(entity.getId(), dto.getSwitches());
    }

    /**
     * Escalares del seccionador y sus tres referencias: el poste, la via propia y la funcion.
     *
     * <p>Las referencias salen de una proyeccion de ids y no de {@code entity.getProfile()}, por la
     * trampa de siempre: la entidad llega detached y tocar un {@code LAZY} revienta (ver el aislador,
     * justo arriba).
     */
    private boolean sinCambios(Disconnector entity, DisconnectorDTO dto) {
        if (!Objects.equals(entity.getName(), dto.getName())
                || !Objects.equals(entity.getOnLoad(), dto.getOnLoad())
                || !Objects.equals(entity.getNormallyOpen(), dto.getNormallyOpen())
                || entity.getDriveType() != dto.getDriveType()
                || !sameKp(entity.getKp(), dto.getKp())) {
            return false;
        }

        DisconnectorFunction function = dto.getDisconnectorFunction() == null ? null
                : masterDataService.getDisconnectorFunctionByCode(dto.getDisconnectorFunction().getCode());
        if (function == null) {
            return false;
        }

        Optional<LinkIds> links = disconnectorRepository.findLinkIdsById(entity.getId());
        return Objects.equals(links.map(LinkIds::getStationId).orElse(null), dto.getStationId())
                && Objects.equals(links.map(LinkIds::getProfileId).orElse(null), dto.getProfileId())
                && Objects.equals(links.map(LinkIds::getTrackId).orElse(null), dto.getTrackId())
                && Objects.equals(links.map(LinkIds::getConnectedTrackId).orElse(null), dto.getConnectedTrackId())
                && Objects.equals(links.map(LinkIds::getDisconnectorFunctionId).orElse(null), function.getId());
    }

    /**
     * El KP de la fila, que viaja como texto, contra el de la columna. Uno que no es un numero es
     * siempre un cambio: asi llega al validador, que lo señala, en vez de pasar por igual a un hueco.
     */
    private static boolean sameKp(BigDecimal actual, String incoming) {
        if (StringUtils.isBlank(incoming)) {
            return actual == null;
        }
        return kilometricPoint(incoming).map(kp -> sameKp(actual, kp)).orElse(false);
    }

    private boolean sameSwitches(Long sectionInsulatorId, List<SectionInsulatorSwitchDTO> incoming) {
        List<SwitchSnapshot> actuales =
                sectionInsulatorSwitchRepository.findSnapshotsBySectionInsulatorId(sectionInsulatorId);

        if (actuales.size() != (incoming == null ? 0 : incoming.size())) {
            return false;
        }

        Set<String> actual = actuales.stream()
                .map(each -> describeSwitch(each.getCode(), each.getKp(), each.getTurnoutDenominator(),
                        each.getTrackId(), each.getEnabled()))
                .collect(Collectors.toSet());

        Set<String> nuevas = (incoming == null ? List.<SectionInsulatorSwitchDTO>of() : incoming).stream()
                .map(each -> describeSwitch(each.getCode(), each.getKp(), each.getTurnoutDenominator(),
                        each.getTrackId(), each.getEnabled()))
                .collect(Collectors.toSet());

        return actual.equals(nuevas);
    }

    private static String describeSwitch(String code, BigDecimal kp, Integer turnoutDenominator,
                                         Long trackId, Boolean enabled) {
        return normalize(code) + "|" + (kp == null ? "" : kp.stripTrailingZeros().toPlainString())
                + "|" + turnoutDenominator + "|" + trackId + "|" + enabled;
    }

    /** Dos KP son el mismo aunque vengan con distinta escala: {@code 110176} y {@code 110176.000}. */
    private static boolean sameKp(BigDecimal actual, BigDecimal incoming) {
        if (actual == null || incoming == null) {
            return actual == incoming;
        }
        return actual.compareTo(incoming) == 0;
    }

    private <T extends BaseDTO> UpsertResult write(
            Optional<Long> existingId, T dto,
            Function<T, T> create, Function<T, T> update, boolean unchanged, boolean dryRun) {

        if (existingId.isEmpty()) {
            if (dryRun) {
                return UpsertResult.created(null);
            }
            return UpsertResult.created(create.apply(dto).getId());
        }

        Long id = existingId.get();
        // Tambien en simulacion: el informe del dryRun tiene que poder diffearse contra el de la
        // carga real, y si uno dijera "modificado" donde el otro dice "sin cambios" no serviria.
        if (unchanged) {
            return UpsertResult.unchanged(id);
        }

        dto.setId(id);
        if (dryRun) {
            return UpsertResult.updated(id);
        }
        return UpsertResult.updated(Objects.requireNonNullElse(update.apply(dto).getId(), id));
    }

    /**
     * Que se hizo con una fila y con que identificador se quedo.
     *
     * <p>En simulacion el identificador de un alta es null: no se ha escrito nada, asi
     * que no hay id que dar. Los hijos de esa fila se cuentan igual pero no se escriben.
     */
    public record UpsertResult(Long id, Outcome outcome) {

        /** Alta, modificacion, o nada que hacer. */
        public enum Outcome {
            CREATED, UPDATED, UNCHANGED
        }

        static UpsertResult created(Long id) {
            return new UpsertResult(id, Outcome.CREATED);
        }

        static UpsertResult updated(Long id) {
            return new UpsertResult(id, Outcome.UPDATED);
        }

        static UpsertResult unchanged(Long id) {
            return new UpsertResult(id, Outcome.UNCHANGED);
        }

        public boolean created() {
            return outcome == Outcome.CREATED;
        }
    }
}
