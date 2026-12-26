package com.alejandro.mtoconfiguration.service.infraestructure.imports;

import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.core.exception.ValidationException;
import com.alejandro.mtoconfiguration.entity.configuration.BusinessEntity;
import com.alejandro.mtoconfiguration.entity.infrastructure.Disconnector;
import com.alejandro.mtoconfiguration.entity.infrastructure.ExecutionPackage;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.SectionInsulator;
import com.alejandro.mtoconfiguration.entity.infrastructure.Station;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.DisconnectorDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ExecutionPackageDTO;
import com.alejandro.mtoconfiguration.entity.lov.CantileverType;
import com.alejandro.mtoconfiguration.entity.lov.PoleType;
import com.alejandro.mtoconfiguration.entity.lov.ProfileStatus;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.CantileverMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.DisconnectorMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ExecutionPackageMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileLovCodes;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.ProfileMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.SectionInsulatorMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.SectionInsulatorSwitchMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.StationMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.imports.TrackMasterRow;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.SectionInsulatorDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.SectionInsulatorSwitchDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.StationDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.TrackDTO;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.BusinessEntityRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.CantileverRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.DisconnectorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ExecutionPackageRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorSwitchRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.SectionInsulatorSwitchRepository.SwitchSnapshot;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.StationRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.TrackRepository;
import com.alejandro.mtoconfiguration.service.commons.MasterDataService;
import com.alejandro.mtoconfiguration.service.infraestructure.imports.InfrastructureUpsertService.UpsertResult;
import com.alejandro.mtoconfiguration.service.infraestructure.DisconnectorService;
import com.alejandro.mtoconfiguration.service.infraestructure.ExecutionPackageService;
import com.alejandro.mtoconfiguration.service.infraestructure.ProfileService;
import com.alejandro.mtoconfiguration.service.infraestructure.SectionInsulatorService;
import com.alejandro.mtoconfiguration.service.infraestructure.StationService;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackService;
import com.alejandro.mtoconfiguration.entity.lov.Sectioning;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.SectioningDTO;
import com.alejandro.mtoconfiguration.entity.lov.Anchorage;
import com.alejandro.mtoconfiguration.model.synchronous.lov.AnchorageDTO;
import com.alejandro.mtoconfiguration.enums.infrastructure.DisconnectorDriveType;
import com.alejandro.mtoconfiguration.enums.infrastructure.SectionInsulatorInstallationType;
import com.alejandro.mtoconfiguration.entity.lov.DisconnectorFunction;
import com.alejandro.mtoconfiguration.model.synchronous.lov.DisconnectorFunctionDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Escritura de una entidad de infraestructura por su clave natural.
 *
 * <p>Se concentra en la resolucion de la EMPRESA porque es el unico dato del paquete que
 * no viaja en el maestro: alli va un NIF y en la entidad va un id, y esa traduccion es la
 * que puede no tener respuesta. Todo lo demas del paquete lo validan los validadores, que
 * tienen sus propios tests.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InfrastructureUpsertServiceTest {

    @Mock
    private ExecutionPackageService executionPackageService;
    @Mock
    private StationService stationService;
    @Mock
    private TrackService trackService;
    @Mock
    private ProfileService profileService;
    @Mock
    private ExecutionPackageRepository executionPackageRepository;
    @Mock
    private StationRepository stationRepository;
    @Mock
    private TrackRepository trackRepository;
    @Mock
    private ProfileRepository profileRepository;
    @Mock
    private CantileverRepository cantileverRepository;
    @Mock
    private SectionInsulatorService sectionInsulatorService;
    @Mock
    private SectionInsulatorRepository sectionInsulatorRepository;
    @Mock
    private SectionInsulatorSwitchRepository sectionInsulatorSwitchRepository;
    @Mock
    private BusinessEntityRepository businessEntityRepository;
    @Mock
    private MasterDataService masterDataService;
    @Mock
    private DisconnectorService disconnectorService;
    @Mock
    private DisconnectorRepository disconnectorRepository;

    @InjectMocks
    private InfrastructureUpsertService service;

    @Nested
    @DisplayName("Resolucion de la empresa")
    class ResolucionDeLaEmpresa {

        /**
         * El caso que se da hoy con {@code topology.yml} a medias. Antes devolvia null y el
         * paquete moria mas abajo con «companyId es obligatorio»: un campo que no existe en
         * el fichero que hay que corregir.
         */
        @Test
        @DisplayName("sin NIF, dice que falta en topology.yml y no inventa una empresa")
        void sinNifElMensajeSenalaElFicheroQueHayQueCorregir() {
            assertThatThrownBy(() -> service.upsertExecutionPackage(row(""), false))
                    .isInstanceOf(ValidationException.class)
                    .hasMessageContaining("company_identification_number")
                    .hasMessageContaining("topology.yml");

            verifyNoInteractions(businessEntityRepository);
            verify(executionPackageService, never()).create(any());
        }

        @Test
        @DisplayName("un NIF en blanco cuenta como ausente, no como NIF a buscar")
        void elNifEnBlancoNoSeBusca() {
            assertThatThrownBy(() -> service.upsertExecutionPackage(row("   "), false))
                    .isInstanceOf(ValidationException.class);

            verifyNoInteractions(businessEntityRepository);
        }

        /**
         * Lo importante es que el mensaje TRAIGA EL NIF. Con once paquetes apuntando a la
         * misma empresa, sin el valor no hay forma de saber cual de los once esta mal escrito.
         */
        @Test
        @DisplayName("un NIF que no existe se nombra en el error, y no se carga el paquete")
        void elNifDesconocidoSaleEnElMensaje() {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.upsertExecutionPackage(row("B12345678"), false))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("B12345678")
                    .hasMessageContaining("business_entity");

            verify(executionPackageService, never()).create(any());
        }

        @Test
        @DisplayName("un NIF conocido se traduce a su identificador")
        void elNifConocidoSeTraduce() {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.of(company(77L)));
            when(executionPackageRepository.findByNameIgnoreCase(any())).thenReturn(Optional.empty());
            when(executionPackageService.create(any())).thenAnswer(i -> {
                ExecutionPackageDTO dto = i.getArgument(0);
                dto.setId(5L);
                return dto;
            });

            service.upsertExecutionPackage(row("B12345678"), false);

            ArgumentCaptor<ExecutionPackageDTO> captor =
                    ArgumentCaptor.forClass(ExecutionPackageDTO.class);
            verify(executionPackageService).create(captor.capture());
            assertThat(captor.getValue().getCompanyId()).isEqualTo(77L);
        }

        /**
         * Excel y los editores de YAML dejan espacios con facilidad, y la columna
         * {@code identification_number} es unique: un espacio de mas la haria fallar sin
         * que se vea nada raro en el fichero.
         */
        @Test
        @DisplayName("el NIF se busca sin los espacios de alrededor")
        void elNifSeBuscaConTrim() {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.of(company(77L)));
            when(executionPackageRepository.findByNameIgnoreCase(any())).thenReturn(Optional.empty());
            when(executionPackageService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertExecutionPackage(row("  B12345678  "), false);

            verify(businessEntityRepository).findByIdentificationNumber("B12345678");
        }

        /**
         * En simulacion no se escribe, pero SI se resuelve: un dryRun que se saltara la
         * busqueda daria el visto bueno a un maestro que la carga real rechazaria, y eso es
         * exactamente lo que una simulacion no puede hacer.
         */
        @Test
        @DisplayName("la simulacion tambien exige que la empresa exista")
        void laSimulacionTambienComprueba() {
            when(businessEntityRepository.findByIdentificationNumber("B99999999"))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.upsertExecutionPackage(row("B99999999"), true))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("B99999999");

            verify(executionPackageService, never()).create(any());
        }
    }


    @Nested
    @DisplayName("Resolucion de las listas de valores")
    class ResolucionDeLasListasDeValores {

        /**
         * El fallo que esto corta es el mas caro de todos porque no se ve: MasterDataService
         * resuelve un codigo desconocido a null SIN QUEJARSE y ProfileValidator no consulta
         * ningun catalogo, asi que el perfil se guardaba con la clave ajena vacia y el informe
         * lo contaba como cargado. Medido sobre el maestro real eran 5.814 asignaciones.
         */
        @Test
        @DisplayName("un codigo que no existe impide cargar el perfil y sale nombrado")
        void elCodigoDesconocidoTumbaLaFilaConSuNombre() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getPoleTypeByCode("S1T")).thenReturn(null);

            assertThatThrownBy(() -> service.upsertProfile(profile("S1T"), 1L, List.of(), false))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("poleType")
                    .hasMessageContaining("S1T");

            verify(profileService, never()).create(any());
        }

        /**
         * Quien corrige el maestro quiere la lista entera de una pasada. Parar en el primero
         * obliga a una ejecucion por codigo malo, y son miles.
         */
        @Test
        @DisplayName("se acumulan TODOS los codigos que fallan, no solo el primero")
        void seAcumulanTodosLosQueFallan() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());

            ProfileMasterRow row = new ProfileMasterRow("EP6", "TRACK 1", "83-1.02", "1000", 7,
                    "DEFINITIVE",
                    new ProfileLovCodes("SEC-X", "", "", "", "PT-X", "", "", "", "", ""),
                    null, null, null, null, true, 5);

            assertThatThrownBy(() -> service.upsertProfile(row, 1L, List.of(), false))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("sectioning='SEC-X'")
                    .hasMessageContaining("poleType='PT-X'");
        }

        @Test
        @DisplayName("un hueco no se comprueba: la mayoria de columnas vienen vacias")
        void elHuecoNoSeComprueba() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertProfile(profile(""), 1L, List.of(), false);

            verify(masterDataService, never()).getPoleTypeByCode(any());
            verify(profileService).create(any());
        }

        @Test
        @DisplayName("tambien se comprueban los codigos de la mensula, con su slot")
        void tambienLosDeLaMensula() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getCantileverTypeByCode("H-ARM")).thenReturn(null);

            CantileverMasterRow cantilever = new CantileverMasterRow("EP6", "TRACK 1", "83-1.02", 1,
                    2, "H-ARM", null, null, null, null, null, null, "", null, true, 5);

            assertThatThrownBy(() -> service.upsertProfile(profile(""), 1L, List.of(cantilever), false))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("cantilever[2].cantileverType")
                    .hasMessageContaining("H-ARM");
        }

        @Test
        @DisplayName("con todos los codigos resueltos el perfil se carga")
        void conTodoResueltoSeCarga() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getPoleTypeByCode("S1T")).thenReturn(new PoleType());
            when(masterDataService.getCantileverTypeByCode("EMT-1")).thenReturn(new CantileverType());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            CantileverMasterRow cantilever = new CantileverMasterRow("EP6", "TRACK 1", "83-1.02", 1,
                    1, "EMT-1", null, null, null, null, null, null, "", null, true, 5);

            service.upsertProfile(profile("S1T"), 1L, List.of(cantilever), false);

            verify(profileService).create(any());
        }

        /** La simulacion no escribe, pero comprueba igual: si no, aprobaria lo que luego falla. */
        @Test
        @DisplayName("la simulacion tambien exige que los codigos existan")
        void laSimulacionTambienComprueba() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getPoleTypeByCode("S1T")).thenReturn(null);

            assertThatThrownBy(() -> service.upsertProfile(profile("S1T"), 1L, List.of(), true))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("S1T");
        }

        /**
         * El maestro trae 'A/S|P50(CS)' en una celda porque el perfil lleva los dos. Antes
         * cabia uno y la celda entera se quedaba fuera por no ser un codigo conocido.
         */
        @Test
        @DisplayName("una celda con varios seccionamientos se parte en varios")
        void variosSeccionamientosEnUnaCelda() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getSectioningByCode("A/S")).thenReturn(new Sectioning());
            when(masterDataService.getSectioningByCode("P50(CS)")).thenReturn(new Sectioning());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertProfile(conSeccionamiento("A/S|P50(CS)"), 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            assertThat(captor.getValue().getSectionings())
                    .extracting(SectioningDTO::getCode)
                    .containsExactly("A/S", "P50(CS)");
        }

        @Test
        @DisplayName("uno solo sigue siendo uno solo")
        void unoSolo() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getSectioningByCode("A/S")).thenReturn(new Sectioning());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertProfile(conSeccionamiento("A/S"), 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            assertThat(captor.getValue().getSectionings()).hasSize(1);
        }

        @Test
        @DisplayName("la celda vacia deja el perfil sin seccionamientos")
        void celdaVacia() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertProfile(conSeccionamiento(""), 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            assertThat(captor.getValue().getSectionings()).isEmpty();
        }

        /** Partir la celda no puede saltarse la comprobacion: cada mitad tiene que existir. */
        @Test
        @DisplayName("si una de las partes no existe, el perfil no se carga y sale nombrada")
        void unaParteDesconocidaTumbaLaFila() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getSectioningByCode("A/S")).thenReturn(new Sectioning());
            when(masterDataService.getSectioningByCode("NO-EXISTE")).thenReturn(null);

            assertThatThrownBy(() -> service.upsertProfile(
                    conSeccionamiento("A/S|NO-EXISTE"), 1L, List.of(), false))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("NO-EXISTE");

            verify(profileService, never()).create(any());
        }

        @Test
        @DisplayName("el mismo identificador con OTRO kp es otro perfil, no una modificacion")
        void mismoIdentificadorConOtroKpEsOtroPerfil() {
            // Es lo que permite dejar de partir en dos vias una hoja con dos tramos
            // concatenados: '5-1.01' existe en los dos, pero uno esta en el KP 5421 y el otro
            // en el 5017. Si la busqueda no mirara el KP, el segundo pisaria al primero.
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(1L, "5-1.01",
                    new java.math.BigDecimal("5017"))).thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            ProfileMasterRow row = new ProfileMasterRow("EP9A", "TRACK 1", "5-1.01", "5017", 190,
                    "DEFINITIVE", ProfileLovCodes.empty(),
                    null, null, null, null, true, 361);
            service.upsertProfile(row, 1L, List.of(), false);

            verify(profileRepository)
                    .findByTrackIdAndProfileIdIgnoreCaseAndKp(1L, "5-1.01",
                            new java.math.BigDecimal("5017"));
            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            assertThat(captor.getValue().getOrderInTrack())
                    .as("la posicion en la via viaja con el perfil: es lo que lo ordena")
                    .isEqualTo(190);
        }

        @Test
        @DisplayName("las coordenadas de la fila viajan con el perfil, en el alta y en la modificacion")
        void lasCoordenadasDeLaFila() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));
            when(profileService.update(any())).thenAnswer(i -> i.getArgument(0));
            ProfileMasterRow row = new ProfileMasterRow("RUBI", "TRACK 1", "3503CCA35", "197.86", 1,
                    "DEFINITIVE", ProfileLovCodes.empty(), null, null, null, null,
                    new java.math.BigDecimal("41.158144"), new java.math.BigDecimal("-8.629245"), true, 8);

            service.upsertProfile(row, 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> alta = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(alta.capture());
            assertThat(alta.getValue().getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(alta.getValue().getLongitude()).isEqualByComparingTo("-8.629245");

            // El mismo perfil, ya cargado con otras coordenadas: mandan las del maestro.
            Profile cargado = new Profile();
            cargado.setId(77L);
            cargado.setLatitude(new java.math.BigDecimal("41.000000"));
            cargado.setLongitude(new java.math.BigDecimal("-8.000000"));
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(1L, "3503CCA35",
                    new java.math.BigDecimal("197.86"))).thenReturn(Optional.of(cargado));

            service.upsertProfile(row, 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> modificacion = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).update(modificacion.capture());
            assertThat(modificacion.getValue().getId()).isEqualTo(77L);
            assertThat(modificacion.getValue().getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(modificacion.getValue().getLongitude()).isEqualByComparingTo("-8.629245");
        }

        @Test
        @DisplayName("una coordenada escrita que no es un numero rechaza la fila: no se toma por una celda vacia")
        void unaCoordenadaIlegibleRechazaLaFila() {
            ProfileMasterRow sinLatitud = new ProfileMasterRow("RUBI", "TRACK 1", "3503CCA35", "197.86", 1,
                    "DEFINITIVE", ProfileLovCodes.empty(), null, null, null, null,
                    ProfileMasterRow.UNREADABLE_COORDINATE, new java.math.BigDecimal("-8.629245"), true, 8);
            ProfileMasterRow sinLongitud = new ProfileMasterRow("RUBI", "TRACK 1", "3503CCA35", "197.86", 1,
                    "DEFINITIVE", ProfileLovCodes.empty(), null, null, null, null,
                    new java.math.BigDecimal("41.158144"), ProfileMasterRow.UNREADABLE_COORDINATE, true, 8);

            assertThatThrownBy(() -> service.upsertProfile(sinLatitud, 1L, List.of(), false))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("LATITUDE");
            assertThatThrownBy(() -> service.upsertProfile(sinLongitud, 1L, List.of(), false))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("LONGITUDE");
            verify(profileService, never()).create(any());
            verify(profileService, never()).update(any());
        }

        @Test
        @DisplayName("una fila sin coordenadas no dice nada de ellas: el perfil conserva las que tuviera")
        void sinCoordenadasEnLaFilaSeConservanLasDelPerfil() {
            // Los libros de los EP no traen coordenadas: si reimportar el maestro las vaciara, se
            // perderian las que alguien puso a mano por la API.
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));
            when(profileService.update(any())).thenAnswer(i -> i.getArgument(0));
            Profile cargado = new Profile();
            cargado.setId(77L);
            cargado.setLatitude(new java.math.BigDecimal("31.669342"));
            cargado.setLongitude(new java.math.BigDecimal("34.574119"));
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(1L, "5-1.01",
                    new java.math.BigDecimal("5017"))).thenReturn(Optional.of(cargado));
            ProfileMasterRow row = new ProfileMasterRow("EP9A", "TRACK 1", "5-1.01", "5017", 190,
                    "DEFINITIVE", ProfileLovCodes.empty(), null, null, null, null, true, 361);

            service.upsertProfile(row, 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> modificacion = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).update(modificacion.capture());
            assertThat(modificacion.getValue().getLatitude()).isEqualByComparingTo("31.669342");
            assertThat(modificacion.getValue().getLongitude()).isEqualByComparingTo("34.574119");

            // Y un perfil nuevo sin coordenadas en su fila nace sin ellas.
            ProfileMasterRow nuevo = new ProfileMasterRow("EP9A", "TRACK 1", "5-1.02", "5060", 191,
                    "DEFINITIVE", ProfileLovCodes.empty(), null, null, null, null, true, 363);
            service.upsertProfile(nuevo, 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> alta = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(alta.capture());
            assertThat(alta.getValue().getLatitude()).isNull();
            assertThat(alta.getValue().getLongitude()).isNull();
        }

        @Test
        @DisplayName("un kp que no es un numero no busca nada y entra por el alta")
        void kpIlegibleNoBusca() {
            // El validador lo rechazara con el campo señalado. Lo que no puede pasar es que
            // reviente aqui al convertirlo.
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            ProfileMasterRow row = new ProfileMasterRow("EP9A", "TRACK 1", "5-1.01", "1+000", 1,
                    "DEFINITIVE", ProfileLovCodes.empty(),
                    null, null, null, null, true, 5);

            assertThatCode(() -> service.upsertProfile(row, 1L, List.of(), false))
                    .doesNotThrowAnyException();
            verify(profileRepository, never())
                    .findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any());
        }

        @Test
        @DisplayName("un codigo del catalogo que lleva espacios NO se parte")
        void elCodigoConEspaciosNoSeParte() {
            // 'P30(CS) A/S Diag' es UN codigo del catalogo, no tres. Partiendo por espacios
            // se inventaba un 'Diag' que no existe y se caian 142 perfiles al importar; por
            // eso el separador del maestro es la barra, que el generador solo escribe cuando
            // ha comprobado que cada parte esta en el catalogo.
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getSectioningByCode("P30(CS) A/S Diag"))
                    .thenReturn(new Sectioning());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertProfile(conSeccionamiento("P30(CS) A/S Diag"), 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            assertThat(captor.getValue().getSectionings())
                    .extracting(SectioningDTO::getCode)
                    .containsExactly("P30(CS) A/S Diag");
        }

        @Test
        @DisplayName("una celda con dos anclajes se parte en dos")
        void dosAnclajesEnUnaCelda() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getAnchorageByCode("FP+AnMC")).thenReturn(new Anchorage());
            when(masterDataService.getAnchorageByCode("CP+AnMC")).thenReturn(new Anchorage());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            ProfileMasterRow row = new ProfileMasterRow("EP7", "TRACK 1", "86-02.20", "1000", 7,
                    "DEFINITIVE",
                    new ProfileLovCodes("", "FP+AnMC|CP+AnMC", "", "", "", "", "", "", "", ""),
                    null, null, null, null, true, 586);
            service.upsertProfile(row, 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            assertThat(captor.getValue().getAnchorages())
                    .extracting(AnchorageDTO::getCode)
                    .containsExactly("FP+AnMC", "CP+AnMC");
        }

        @Test
        @DisplayName("si una parte del anclaje no existe, el perfil no se carga")
        void anclajeDesconocidoTumbaLaFila() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getAnchorageByCode("FP+AnMC")).thenReturn(new Anchorage());
            when(masterDataService.getAnchorageByCode("NO-EXISTE")).thenReturn(null);

            ProfileMasterRow row = new ProfileMasterRow("EP7", "TRACK 1", "86-02.20", "1000", 7,
                    "DEFINITIVE",
                    new ProfileLovCodes("", "FP+AnMC|NO-EXISTE", "", "", "", "", "", "", "", ""),
                    null, null, null, null, true, 586);

            assertThatThrownBy(() -> service.upsertProfile(row, 1L, List.of(), false))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("NO-EXISTE");

            verify(profileService, never()).create(any());
        }

        @Test
        @DisplayName("una celda con dos aparatos de seccionamiento se parte en dos")
        void dosAparatosDeSeccionamiento() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(masterDataService.getDisconnectorFunctionByCode("Disc"))
                    .thenReturn(new DisconnectorFunction());
            when(masterDataService.getDisconnectorFunctionByCode("SECT-I"))
                    .thenReturn(new DisconnectorFunction());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            ProfileMasterRow row = new ProfileMasterRow("EP14A", "TRACK 138", "154-138.13",
                    "1000", 7, "DEFINITIVE",
                    new ProfileLovCodes("", "", "", "", "", "", "", "Disc|SECT-I", "", ""),
                    null, null, null, null, true, 17);
            service.upsertProfile(row, 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            assertThat(captor.getValue().getSectioningFeedings())
                    .extracting(DisconnectorFunctionDTO::getCode)
                    .containsExactly("Disc", "SECT-I");
        }

        private ProfileMasterRow conSeccionamiento(String codes) {
            return new ProfileMasterRow("EP6", "TRACK 1", "83-1.02", "1000", 7, "DEFINITIVE",
                    new ProfileLovCodes(codes, "", "", "", "", "", "", "", "", ""),
                    null, null, null, null, true, 5);
        }

        private ProfileMasterRow profile(String poleType) {
            return new ProfileMasterRow("EP6", "TRACK 1", "83-1.02", "1000", 7, "DEFINITIVE",
                    new ProfileLovCodes("", "", "", "", poleType, "", "", "", "", ""),
                    null, null, null, null, true, 5);
        }
    }

    @Nested
    @DisplayName("Lo que el importador NO escribe")
    class LoQueNoEscribe {

        /**
         * El importador va entidad a entidad: escribe el paquete, luego sus estaciones, luego sus
         * vias y luego sus perfiles. Pero los DTO inicializan sus colecciones de hijos a lista
         * vacia, y una lista vacia significa "este padre ya no tiene ninguno". Con
         * {@code cascade = ALL} y {@code orphanRemoval}, modificar el paquete borraba sus 39
         * estaciones y sus 174 vias, y con ellas los 11.714 perfiles, para volver a crearlo todo
         * a continuacion: la segunda pasada daba 836 altas donde tenia que dar cero.
         */
        @Test
        @DisplayName("modificar el paquete no toca sus estaciones ni sus vias")
        void elPaqueteNoArrastraSusHijos() {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.of(company(7L)));
            when(executionPackageRepository.findByNameIgnoreCase(any())).thenReturn(Optional.empty());
            when(executionPackageService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertExecutionPackage(row("B12345678"), false);

            ArgumentCaptor<ExecutionPackageDTO> captor =
                    ArgumentCaptor.forClass(ExecutionPackageDTO.class);
            verify(executionPackageService).create(captor.capture());
            assertThat(captor.getValue().getStations()).isNull();
            assertThat(captor.getValue().getTracks()).isNull();
        }

        @Test
        @DisplayName("modificar la estacion no toca sus vias ni sus aparatos")
        void laEstacionNoArrastraSusHijos() {
            when(stationRepository.findByExecutionPackageIdAndNameIgnoreCase(anyLong(), any()))
                    .thenReturn(Optional.empty());
            when(stationService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertStation(new StationMasterRow("EP6", "HERZLIYA", null, 3), 7L, false);

            ArgumentCaptor<StationDTO> captor = ArgumentCaptor.forClass(StationDTO.class);
            verify(stationService).create(captor.capture());
            assertThat(captor.getValue().getTracks()).isNull();
            assertThat(captor.getValue().getDisconnectors()).isNull();
            assertThat(captor.getValue().getSectionInsulators()).isNull();
        }

        @Test
        @DisplayName("modificar la via no toca sus perfiles")
        void laViaNoArrastraSusPerfiles() {
            when(trackRepository.findByExecutionPackageIdAndNameIgnoreCase(anyLong(), any()))
                    .thenReturn(Optional.empty());
            when(trackService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertTrack(new TrackMasterRow("EP6", "TRACK 1", List.of("HERZLIYA"), true, 4),
                    7L, List.of(11L), false);

            ArgumentCaptor<TrackDTO> captor = ArgumentCaptor.forClass(TrackDTO.class);
            verify(trackService).create(captor.capture());
            assertThat(captor.getValue().getProfiles())
                    .as("los perfiles los escribe el importador uno a uno, no la via")
                    .isNull();
            assertThat(captor.getValue().getStationIds()).containsExactly(11L);
        }

        /**
         * Al terminar el alta, {@code BaseService.create} vuelca la entidad guardada sobre el DTO
         * y el mapper generado reconcilia cada coleccion con {@code clear()} y {@code addAll()}.
         * Sobre una lista inmutable eso es un {@code UnsupportedOperationException} DESPUES del
         * insert, que tira la transaccion entera. Asi se perdieron 11.091 de los 11.714 perfiles
         * del maestro —todos los que no traen seccionamiento, anclaje ni alimentacion—, y el
         * sintoma no nombraba ni el campo ni la fila.
         */
        @Test
        @DisplayName("las listas de valores vacias del perfil son modificables")
        void lasListasVaciasSePuedenVaciar() {
            when(masterDataService.getProfileStatusByCode("DEFINITIVE")).thenReturn(new ProfileStatus());
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(anyLong(), any(), any()))
                    .thenReturn(Optional.empty());
            when(profileService.create(any())).thenAnswer(i -> i.getArgument(0));

            ProfileMasterRow row = new ProfileMasterRow("EP6", "TRACK 1", "83-1.02", "1000", 7,
                    "DEFINITIVE", ProfileLovCodes.empty(), null, null, null, null, true, 5);
            service.upsertProfile(row, 1L, List.of(), false);

            ArgumentCaptor<ProfileDTO> captor = ArgumentCaptor.forClass(ProfileDTO.class);
            verify(profileService).create(captor.capture());
            ProfileDTO dto = captor.getValue();
            assertThatCode(() -> {
                dto.getSectionings().clear();
                dto.getAnchorages().clear();
                dto.getSectioningFeedings().clear();
                dto.getCantilevers().clear();
            }).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("Reimportar lo que no ha cambiado")
    class ReimportarLoQueNoHaCambiado {

        /**
         * Por que este bloque existe, y por que no es una optimizacion cosmetica.
         *
         * <p>{@code BaseService.update} termina volcando la entidad entera en el DTO, y los DTO
         * de infraestructura anidan el arbol completo hasta las mensulas. Modificar UN paquete
         * materializa por tanto sus 39 estaciones, sus 174 vias y sus 11.714 perfiles. Con la
         * base vacia no se nota —el paquete se crea sin hijos—, asi que el fallo solo aparece al
         * reimportar sobre datos ya cargados: medido en local, la primera carga hizo 11.938
         * elementos en 16 minutos y la segunda iba a 5 por minuto.
         *
         * <p>De ahi que cada campo tenga su propio test: si la comparacion se pasa de lista, una
         * correccion del workbook deja de llegar a la tabla y NADIE se entera. Ese es el fallo
         * que estos metodos existen para impedir, y por eso hay uno por campo y no uno global.
         */
        @Test
        @DisplayName("el paquete identico no se reescribe")
        void elPaqueteIdenticoNoSeReescribe() {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.of(company(77L)));
            when(executionPackageRepository.findByNameIgnoreCase("EP-06"))
                    .thenReturn(Optional.of(paquete()));
            when(executionPackageRepository.findCompanyIdById(5L)).thenReturn(Optional.of(77L));

            var resultado = service.upsertExecutionPackage(row("B12345678"), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UNCHANGED);
            assertThat(resultado.id()).isEqualTo(5L);
            verify(executionPackageService, never()).update(any());
            verify(executionPackageService, never()).create(any());
        }

        @Test
        @DisplayName("cambiar la longitud si lo reescribe")
        void laLongitudQueCambiaSeEscribe() {
            ExecutionPackage existente = paquete();
            existente.setLength(999L);

            assertThat(reimporta(existente).outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
            verify(executionPackageService).update(any());
        }

        @Test
        @DisplayName("cambiar una fecha si lo reescribe")
        void laFechaQueCambiaSeEscribe() {
            ExecutionPackage existente = paquete();
            existente.setEndDate(LocalDate.of(2021, 6, 30));

            assertThat(reimporta(existente).outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        @Test
        @DisplayName("cambiar si es el paquete inicial si lo reescribe")
        void elPaqueteInicialQueCambiaSeEscribe() {
            ExecutionPackage existente = paquete();
            existente.setInitialPackage(true);

            assertThat(reimporta(existente).outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        @Test
        @DisplayName("darlo de baja si lo reescribe")
        void laBajaSeEscribe() {
            ExecutionPackage existente = paquete();
            existente.setEnabled(false);

            assertThat(reimporta(existente).outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        /**
         * El NIF del maestro se traduce a un id, y es ESE id el que se compara: un paquete que
         * cambia de empresa tiene que reescribirse aunque todo lo demas siga igual.
         */
        @Test
        @DisplayName("cambiar de empresa si lo reescribe")
        void laEmpresaQueCambiaSeEscribe() {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.of(company(77L)));
            when(executionPackageRepository.findByNameIgnoreCase("EP-06"))
                    .thenReturn(Optional.of(paquete()));
            // La fila del maestro apunta a la 77; el paquete guardado cuelga de otra.
            when(executionPackageRepository.findCompanyIdById(5L)).thenReturn(Optional.of(88L));
            when(executionPackageService.update(any())).thenAnswer(i -> i.getArgument(0));

            var resultado = service.upsertExecutionPackage(row("B12345678"), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        /**
         * Tambien en simulacion. El informe del dryRun se diffea contra el de la carga real, y
         * si uno dijera 'modificado' donde el otro dice 'sin cambios' esa comparacion no valdria
         * para nada.
         */
        @Test
        @DisplayName("la simulacion tambien dice 'sin cambios'")
        void laSimulacionTambienLoDetecta() {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.of(company(77L)));
            when(executionPackageRepository.findByNameIgnoreCase("EP-06"))
                    .thenReturn(Optional.of(paquete()));
            when(executionPackageRepository.findCompanyIdById(5L)).thenReturn(Optional.of(77L));

            var resultado = service.upsertExecutionPackage(row("B12345678"), true);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UNCHANGED);
        }

        @Test
        @DisplayName("la estacion identica no se reescribe")
        void laEstacionIdenticaNoSeReescribe() {
            when(stationRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "HERZLIYA"))
                    .thenReturn(Optional.of(estacion(9L, "HERZLIYA")));

            var resultado = service.upsertStation(
                    new StationMasterRow("EP6", "HERZLIYA", null, 3), 5L, false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UNCHANGED);
            verify(stationService, never()).update(any());
        }

        /**
         * La busqueda por clave natural ignora mayusculas, asi que 'Herzliya' encuentra la fila
         * de 'HERZLIYA'. Pero el maestro manda el nombre tal cual, y un cambio de grafia SI es un
         * cambio: sin esto, corregir la capitalizacion en el workbook no llegaria nunca a la tabla.
         */
        @Test
        @DisplayName("cambiar solo las mayusculas del nombre si la reescribe")
        void laEstacionQueCambiaDeGrafiaSeEscribe() {
            when(stationRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "Herzliya"))
                    .thenReturn(Optional.of(estacion(9L, "HERZLIYA")));
            when(stationService.update(any())).thenAnswer(i -> i.getArgument(0));

            var resultado = service.upsertStation(
                    new StationMasterRow("EP6", "Herzliya", null, 3), 5L, false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        @Test
        @DisplayName("el nombre completo de la hoja viaja con la estacion")
        void elNombreCompletoViajaConLaEstacion() {
            when(stationRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "MOM"))
                    .thenReturn(Optional.empty());
            when(stationService.create(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertStation(new StationMasterRow("EP11A", "MOM", " Modi'n Merkaz ", 3), 5L, false);

            ArgumentCaptor<StationDTO> captor = ArgumentCaptor.forClass(StationDTO.class);
            verify(stationService).create(captor.capture());
            assertThat(captor.getValue().getName()).isEqualTo("MOM");
            assertThat(captor.getValue().getFullName()).isEqualTo("Modi'n Merkaz");
        }

        @Test
        @DisplayName("cambiar el nombre completo reescribe la estacion")
        void cambiarElNombreCompletoLaReescribe() {
            Station guardada = estacion(9L, "MOM");
            guardada.setFullName("Modiin");
            when(stationRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "MOM"))
                    .thenReturn(Optional.of(guardada));
            when(stationService.update(any())).thenAnswer(i -> i.getArgument(0));

            var resultado = service.upsertStation(
                    new StationMasterRow("EP11A", "MOM", "Modi'n Merkaz", 3), 5L, false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
            ArgumentCaptor<StationDTO> captor = ArgumentCaptor.forClass(StationDTO.class);
            verify(stationService).update(captor.capture());
            assertThat(captor.getValue().getFullName()).isEqualTo("Modi'n Merkaz");
        }

        /**
         * Un maestro anterior a V34 no trae la columna NOMBRE_COMPLETO: no dice nada del nombre
         * completo, y reimportarlo no puede borrar el que se escribio a mano en la pantalla.
         */
        @Test
        @DisplayName("un maestro sin la columna deja el nombre completo guardado")
        void sinLaColumnaSeQuedaElGuardado() {
            Station guardada = estacion(9L, "MOM");
            guardada.setFullName("Modi'n Merkaz");
            when(stationRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "MOM"))
                    .thenReturn(Optional.of(guardada));

            var resultado = service.upsertStation(new StationMasterRow("EP11A", "MOM", null, 3), 5L, false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UNCHANGED);
            verify(stationService, never()).update(any());
        }

        @Test
        @DisplayName("con la columna vacia, el nombre completo se quita")
        void conLaColumnaVaciaSeQuita() {
            Station guardada = estacion(9L, "MOM");
            guardada.setFullName("Modi'n Merkaz");
            when(stationRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "MOM"))
                    .thenReturn(Optional.of(guardada));
            when(stationService.update(any())).thenAnswer(i -> i.getArgument(0));

            service.upsertStation(new StationMasterRow("EP11A", "MOM", "  ", 3), 5L, false);

            ArgumentCaptor<StationDTO> captor = ArgumentCaptor.forClass(StationDTO.class);
            verify(stationService).update(captor.capture());
            assertThat(captor.getValue().getFullName()).isNull();
        }

        @Test
        @DisplayName("la via identica no se reescribe")
        void laViaIdenticaNoSeReescribe() {
            when(trackRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "TRACK 1"))
                    .thenReturn(Optional.of(via("TRACK 1")));
            when(trackRepository.findStationIdsById(3L)).thenReturn(List.of(9L, 10L));

            var resultado = service.upsertTrack(
                    new TrackMasterRow("EP6", "TRACK 1", List.of("HER", "RIS"), true, 4),
                    5L, List.of(9L, 10L), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UNCHANGED);
            verify(trackService, never()).update(any());
        }

        /**
         * {@code Track.stations} es un {@code Set}: su orden no significa nada y no puede contar
         * como cambio, o las 25 vias que atraviesan varias estaciones se reescribirian en cada
         * pasada segun como las devolviera la consulta.
         */
        @Test
        @DisplayName("el orden de las estaciones no es un cambio")
        void elOrdenDeLasEstacionesNoEsUnCambio() {
            when(trackRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "TRACK 1"))
                    .thenReturn(Optional.of(via("TRACK 1")));
            when(trackRepository.findStationIdsById(3L)).thenReturn(List.of(10L, 9L));

            var resultado = service.upsertTrack(
                    new TrackMasterRow("EP6", "TRACK 1", List.of("HER", "RIS"), true, 4),
                    5L, List.of(9L, 10L), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UNCHANGED);
        }

        @Test
        @DisplayName("una via que gana una estacion si se reescribe")
        void laViaQueGanaUnaEstacionSeEscribe() {
            when(trackRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "TRACK 1"))
                    .thenReturn(Optional.of(via("TRACK 1")));
            when(trackRepository.findStationIdsById(3L)).thenReturn(List.of(9L));
            when(trackService.update(any())).thenAnswer(i -> i.getArgument(0));

            var resultado = service.upsertTrack(
                    new TrackMasterRow("EP6", "TRACK 1", List.of("HER", "RIS"), true, 4),
                    5L, List.of(9L, 10L), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        @Test
        @DisplayName("una via que pierde su estacion si se reescribe")
        void laViaQuePierdeSuEstacionSeEscribe() {
            when(trackRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "TRACK 1"))
                    .thenReturn(Optional.of(via("TRACK 1")));
            when(trackRepository.findStationIdsById(3L)).thenReturn(List.of(9L));
            when(trackService.update(any())).thenAnswer(i -> i.getArgument(0));

            var resultado = service.upsertTrack(
                    new TrackMasterRow("EP6", "TRACK 1", List.of(), true, 4),
                    5L, List.of(), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        @Test
        @DisplayName("dar de baja una via si la reescribe")
        void laViaDadaDeBajaSeEscribe() {
            Track existente = via("TRACK 1");
            existente.setEnabled(false);
            when(trackRepository.findByExecutionPackageIdAndNameIgnoreCase(5L, "TRACK 1"))
                    .thenReturn(Optional.of(existente));
            when(trackRepository.findStationIdsById(3L)).thenReturn(List.of(9L));
            when(trackService.update(any())).thenAnswer(i -> i.getArgument(0));

            var resultado = service.upsertTrack(
                    new TrackMasterRow("EP6", "TRACK 1", List.of("HER"), true, 4),
                    5L, List.of(9L), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
        }

        /**
         * El perfil se queda fuera de la comparacion A PROPOSITO: no anida mas que sus mensulas,
         * asi que su modificacion ya cuesta lo que cuesta el, mientras que compararlo obliga a
         * mirar seis listas de valores de un solo valor, tres colecciones y las mensulas con sus
         * brazos. Once mil veces, para ahorrar una escritura proporcional.
         *
         * <p>Este test fija esa decision para que un cambio futuro sea deliberado y no un
         * descuido.
         */
        @Test
        @DisplayName("el perfil siempre pasa por update, aunque no haya cambiado")
        void elPerfilSiemprePasaPorUpdate() {
            Profile existente = new Profile();
            existente.setId(42L);
            when(profileRepository.findByTrackIdAndProfileIdIgnoreCaseAndKp(
                    anyLong(), any(), any())).thenReturn(Optional.of(existente));
            when(cantileverRepository.findIdsByProfileIdOrderByIdAsc(42L)).thenReturn(List.of());
            when(masterDataService.getProfileStatusByCode("DEFINITIVE"))
                    .thenReturn(new ProfileStatus());
            when(profileService.update(any())).thenAnswer(i -> i.getArgument(0));

            var resultado = service.upsertProfile(perfil(), 7L, List.of(), false);

            assertThat(resultado.outcome())
                    .isEqualTo(InfrastructureUpsertService.UpsertResult.Outcome.UPDATED);
            verify(profileService).update(any());
        }

        private InfrastructureUpsertService.UpsertResult reimporta(ExecutionPackage existente) {
            when(businessEntityRepository.findByIdentificationNumber("B12345678"))
                    .thenReturn(Optional.of(company(77L)));
            when(executionPackageRepository.findByNameIgnoreCase("EP-06"))
                    .thenReturn(Optional.of(existente));
            when(executionPackageRepository.findCompanyIdById(5L)).thenReturn(Optional.of(77L));
            when(executionPackageService.update(any())).thenAnswer(i -> i.getArgument(0));

            return service.upsertExecutionPackage(row("B12345678"), false);
        }
    }

    private ExecutionPackageMasterRow row(String nif) {
        return new ExecutionPackageMasterRow("EP6", "EP-06", false, 21000L,
                LocalDate.of(2018, 1, 25), LocalDate.of(2020, 12, 31), nif, true, 2);
    }

    private BusinessEntity company(Long id) {
        BusinessEntity entity = new BusinessEntity();
        entity.setId(id);
        return entity;
    }

    /** El paquete tal y como lo dejaria la primera carga de {@link #row(String)}. */
    private ExecutionPackage paquete() {
        ExecutionPackage entity = new ExecutionPackage();
        entity.setId(5L);
        entity.setName("EP-06");
        entity.setInitialPackage(false);
        entity.setLength(21000L);
        entity.setStartDate(LocalDate.of(2018, 1, 25));
        entity.setEndDate(LocalDate.of(2020, 12, 31));
        entity.setEnabled(true);
        return entity;
    }

    private Station estacion(Long id, String nombre) {
        Station entity = new Station();
        entity.setId(id);
        entity.setName(nombre);
        return entity;
    }

    private Track via(String nombre) {
        Track entity = new Track();
        entity.setId(3L);
        entity.setName(nombre);
        entity.setEnabled(true);
        return entity;
    }

    private ProfileMasterRow perfil() {
        return new ProfileMasterRow("EP6", "TRACK 1", "83-1.01", "83024.210", 1,
                "DEFINITIVE", ProfileLovCodes.empty(), null, null, null, null, true, 10);
    }

    /**
     * El aislador de seccion con sus agujas.
     *
     * <p>Es el unico upsert cuyo subarbol tiene <b>clave natural propia</b>: la aguja se identifica
     * por el codigo del plano dentro de su aislador, no por posicion. De ahi salen las tres
     * propiedades que se comprueban aqui, y que son justo las que no se ven hasta la segunda
     * importacion: que reimportar conserva el id de cada aguja, que la que el maestro deja de
     * mandar no entra en el DTO —y la reconciliacion del mapper la borra—, y que un maestro que no
     * cambia nada no reescribe nada.
     */
    @Nested
    @DisplayName("Aislador de seccion")
    class AisladorDeSeccion {

        private static final long STATION_ID = 9L;
        private static final long TRACK_ID = 3L;
        private static final long CONNECTED_TRACK_ID = 4L;

        @Test
        @DisplayName("un aislador nuevo se crea con sus agujas, sin id: son filas que aun no existen")
        void elAisladorNuevoLlevaSusAgujasSinId() {
            when(sectionInsulatorRepository.findByNameIgnoreCaseAndStationId("B7", STATION_ID))
                    .thenReturn(Optional.empty());
            when(sectionInsulatorService.create(any())).thenAnswer(invocation -> {
                SectionInsulatorDTO created = invocation.getArgument(0);
                created.setId(77L);
                return created;
            });

            UpsertResult result = service.upsertSectionInsulator(
                    row(), STATION_ID, TRACK_ID, CONNECTED_TRACK_ID,
                    List.of(switchRow("W31", "110176", 9, "TRACK 1"), switchRow("W41", "110249", 12, "TRACK 2")),
                    trackIdsByName(), false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.CREATED);
            assertThat(result.id()).isEqualTo(77L);

            SectionInsulatorDTO dto = captureCreated();
            assertThat(dto.getKp()).isEqualByComparingTo("110176");
            assertThat(dto.getInstallationType()).isEqualTo(SectionInsulatorInstallationType.TRACK_CONNECTION);
            assertThat(dto.getTrackId()).isEqualTo(TRACK_ID);
            assertThat(dto.getConnectedTrackId()).isEqualTo(CONNECTED_TRACK_ID);
            assertThat(dto.getSwitches())
                    .extracting(SectionInsulatorSwitchDTO::getId, SectionInsulatorSwitchDTO::getCode,
                            SectionInsulatorSwitchDTO::getTurnoutDenominator, SectionInsulatorSwitchDTO::getTrackId)
                    .containsExactly(
                            tuple(null, "W31", 9, TRACK_ID),
                            tuple(null, "W41", 12, CONNECTED_TRACK_ID));
        }

        /**
         * Lo que separa esta importacion de un borrar-y-recrear: la aguja que vuelve con su codigo
         * conserva su id, asi que la fila se ACTUALIZA y se queda con su historico de auditoria. Y
         * la que el maestro ya no manda simplemente no viaja: es {@code mergeCollection} quien la
         * borra, que es lo correcto cuando un aislador pasa de dos agujas a una.
         */
        @Test
        @DisplayName("al reimportar, la aguja que vuelve conserva su id y la que falta no viaja")
        void alReimportarLasAgujasConservanSuIdentidad() {
            SectionInsulator existente = existente(50L);
            when(sectionInsulatorRepository.findByNameIgnoreCaseAndStationId("B7", STATION_ID))
                    .thenReturn(Optional.of(existente));
            when(sectionInsulatorSwitchRepository.findSnapshotsBySectionInsulatorId(50L))
                    .thenReturn(List.of(snapshot(501L, "W31", "110176", 9, TRACK_ID),
                            snapshot(502L, "W41", "110249", 12, CONNECTED_TRACK_ID)));
            when(sectionInsulatorService.update(any())).thenAnswer(invocation -> invocation.getArgument(0));

            // El maestro ya solo trae W31, y con otra tangente.
            UpsertResult result = service.upsertSectionInsulator(
                    row(), STATION_ID, TRACK_ID, CONNECTED_TRACK_ID,
                    List.of(switchRow("W31", "110176", 8, "TRACK 1")),
                    trackIdsByName(), false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.UPDATED);

            ArgumentCaptor<SectionInsulatorDTO> captor = ArgumentCaptor.forClass(SectionInsulatorDTO.class);
            verify(sectionInsulatorService).update(captor.capture());
            assertThat(captor.getValue().getId()).isEqualTo(50L);
            assertThat(captor.getValue().getSwitches())
                    .extracting(SectionInsulatorSwitchDTO::getId, SectionInsulatorSwitchDTO::getCode,
                            SectionInsulatorSwitchDTO::getTurnoutDenominator)
                    .containsExactly(tuple(501L, "W31", 8));
        }

        /**
         * Sin esto, cada reimportacion del maestro reescribiria el aislador entero y dejaria una
         * revision de Envers por cada pasada, con el mismo contenido.
         */
        @Test
        @DisplayName("un maestro que no cambia nada no reescribe el aislador")
        void elMaestroSinCambiosNoReescribeNada() {
            SectionInsulator existente = existente(50L);
            when(sectionInsulatorRepository.findByNameIgnoreCaseAndStationId("B7", STATION_ID))
                    .thenReturn(Optional.of(existente));
            when(sectionInsulatorRepository.findTrackIdsById(50L)).thenReturn(Optional.of(trackIds()));
            when(sectionInsulatorSwitchRepository.findSnapshotsBySectionInsulatorId(50L))
                    .thenReturn(List.of(snapshot(501L, "W31", "110176.000", 9, TRACK_ID)));

            UpsertResult result = service.upsertSectionInsulator(
                    row(), STATION_ID, TRACK_ID, CONNECTED_TRACK_ID,
                    // El KP llega sin los decimales que tiene la columna: es el mismo punto.
                    List.of(switchRow("W31", "110176", 9, "TRACK 1")),
                    trackIdsByName(), false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.UNCHANGED);
            verify(sectionInsulatorService, never()).update(any());
            verify(sectionInsulatorService, never()).create(any());
        }

        private SectionInsulatorDTO captureCreated() {
            ArgumentCaptor<SectionInsulatorDTO> captor = ArgumentCaptor.forClass(SectionInsulatorDTO.class);
            verify(sectionInsulatorService).create(captor.capture());
            return captor.getValue();
        }

        private static SectionInsulatorMasterRow row() {
            return new SectionInsulatorMasterRow("EP1", "ESTACION", "B7", new BigDecimal("110176"),
                    "TRACK_CONNECTION", "TRACK 1", "TRACK 2", true, 2);
        }

        private static SectionInsulatorSwitchMasterRow switchRow(String code, String kp, Integer denominator,
                                                                 String track) {
            return new SectionInsulatorSwitchMasterRow("EP1", "ESTACION", "B7", code, new BigDecimal(kp),
                    denominator, track, true, 3);
        }

        private static Map<String, Long> trackIdsByName() {
            return Map.of("TRACK 1", TRACK_ID, "TRACK 2", CONNECTED_TRACK_ID);
        }

        private static SectionInsulator existente(long id) {
            SectionInsulator entity = new SectionInsulator();
            entity.setId(id);
            entity.setName("B7");
            entity.setEnabled(Boolean.TRUE);
            entity.setKp(new BigDecimal("110176.000"));
            entity.setInstallationType(SectionInsulatorInstallationType.TRACK_CONNECTION);
            return entity;
        }

        private static SectionInsulatorRepository.TrackIds trackIds() {
            return new SectionInsulatorRepository.TrackIds() {
                @Override
                public Long getTrackId() {
                    return TRACK_ID;
                }

                @Override
                public Long getConnectedTrackId() {
                    return CONNECTED_TRACK_ID;
                }
            };
        }

        private static SwitchSnapshot snapshot(Long id, String code, String kp, Integer denominator, Long trackId) {
            return new SwitchSnapshot() {
                @Override
                public Long getSwitchId() {
                    return id;
                }

                @Override
                public String getCode() {
                    return code;
                }

                @Override
                public BigDecimal getKp() {
                    return new BigDecimal(kp);
                }

                @Override
                public Integer getTurnoutDenominator() {
                    return denominator;
                }

                @Override
                public Long getTrackId() {
                    return trackId;
                }

                @Override
                public Boolean getEnabled() {
                    return Boolean.TRUE;
                }
            };
        }
    }


    @Nested
    @DisplayName("Seccionador")
    class Seccionador {

        private static final long STATION_ID = 9L;
        private static final long PACKAGE_ID = 6L;
        private static final long PROFILE_ID = 70L;
        private static final long TRACK_ID = 3L;
        private static final long CONNECTED_TRACK_ID = 4L;
        private static final long FUNCTION_ID = 40L;

        @BeforeEach
        void catalogoYBaseVacia() {
            DisconnectorFunction function = new DisconnectorFunction();
            function.setId(FUNCTION_ID);
            when(masterDataService.getDisconnectorFunctionByCode("Disc/IO")).thenReturn(function);
            when(disconnectorRepository.findByNameInPackage(any(), any())).thenReturn(List.of());
            when(disconnectorService.create(any())).thenAnswer(invocation -> {
                DisconnectorDTO created = invocation.getArgument(0);
                created.setId(88L);
                return created;
            });
            when(disconnectorService.update(any())).thenAnswer(invocation -> invocation.getArgument(0));
        }

        @Test
        @DisplayName("uno en un poste se crea con su poste, sus SI/NO leidos y sin KP ni via propios")
        void enUnPoste() {
            UpsertResult result = service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null,
                    null, false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.CREATED);
            assertThat(result.id()).isEqualTo(88L);
            DisconnectorDTO dto = captureCreated();
            assertThat(dto.getName()).isEqualTo("HER-01");
            assertThat(dto.getStationId()).isEqualTo(STATION_ID);
            assertThat(dto.getProfileId()).isEqualTo(PROFILE_ID);
            assertThat(dto.getKp()).isNull();
            assertThat(dto.getTrackId()).isNull();
            assertThat(dto.getOnLoad()).isTrue();
            assertThat(dto.getNormallyOpen()).isFalse();
            assertThat(dto.getDriveType()).isEqualTo(DisconnectorDriveType.MOTOR);
            assertThat(dto.getDisconnectorFunction().getCode()).isEqualTo("Disc/IO");
        }

        @Test
        @DisplayName("uno sin poste lleva su KP y su via, y una celda vacia es 'sin dato'")
        void sinPoste() {
            service.upsertDisconnector(row("", "98375.5", "SI", "", "", "Disc/IO"),
                    STATION_ID, PACKAGE_ID, null, TRACK_ID, null, false);

            DisconnectorDTO dto = captureCreated();
            assertThat(dto.getProfileId()).isNull();
            assertThat(dto.getKp()).isEqualTo("98375.5");
            assertThat(dto.getTrackId()).isEqualTo(TRACK_ID);
            assertThat(dto.getNormallyOpen()).isNull();
            assertThat(dto.getDriveType()).isNull();
        }

        @Test
        @DisplayName("los SI/NO admiten la misma manga ancha que ENABLED, y su espejo")
        void siNoConMangaAncha() {
            service.upsertDisconnector(row("", "", "x", "n", "manual", "Disc/IO"), STATION_ID, PACKAGE_ID, null, null,
                    null, false);

            DisconnectorDTO dto = captureCreated();
            assertThat(dto.getOnLoad()).isTrue();
            assertThat(dto.getNormallyOpen()).isFalse();
            assertThat(dto.getDriveType()).isEqualTo(DisconnectorDriveType.MANUAL);
        }

        /**
         * Un estado normal leido al reves es peor que uno que falta: lo que no es ni SI ni NO no se
         * adivina, se señala con su columna para que se corrija la celda.
         */
        @Test
        @DisplayName("un SI/NO que no se entiende señala la fila con su columna, y no se escribe")
        void siNoQueNoSeEntiende() {
            assertThatThrownBy(() -> service.upsertDisconnector(row("83-1.02", "", "SI", "QUIZA", "MOTOR", "Disc/IO"),
                    STATION_ID, PACKAGE_ID, PROFILE_ID, null, null, false))
                    .isInstanceOf(ValidationException.class)
                    .hasMessage("NORMALLY_OPEN 'QUIZA' no es SI ni NO");
            verifyNoInteractions(disconnectorService);
        }

        @Test
        @DisplayName("un accionamiento que no es MOTOR ni MANUAL señala la fila")
        void accionamientoDesconocido() {
            assertThatThrownBy(() -> service.upsertDisconnector(row("83-1.02", "", "SI", "NO", "DIESEL", "Disc/IO"),
                    STATION_ID, PACKAGE_ID, PROFILE_ID, null, null, false))
                    .isInstanceOf(ValidationException.class)
                    .hasMessage("DRIVE_TYPE 'DIESEL' no es MOTOR ni MANUAL");
            verifyNoInteractions(disconnectorService);
        }

        /**
         * Con poste, el KP es el del perfil (V26). El validador lo rechazaria con un
         * {@code BUS-001 [kp]} que no dice que es lo que sobra; aqui se dice con las columnas.
         */
        @Test
        @DisplayName("con poste Y con KP, la fila se señala con las dos columnas")
        void posteYKp() {
            assertThatThrownBy(() -> service.upsertDisconnector(
                    row("83-1.02", "98375.5", "SI", "NO", "MOTOR", "Disc/IO"),
                    STATION_ID, PACKAGE_ID, PROFILE_ID, null, null, false))
                    .isInstanceOf(ValidationException.class)
                    .hasMessageContaining("KP")
                    .hasMessageContaining("PROFILE_ID");
            verifyNoInteractions(disconnectorService);
        }

        /**
         * El mapper resuelve un codigo desconocido a null sin quejarse, y el validador solo mira que
         * venga: sin esta comprobacion el seccionador se guardaba sin funcion.
         */
        @Test
        @DisplayName("una funcion que no esta en el catalogo impide cargarlo y sale nombrada")
        void funcionDesconocida() {
            assertThatThrownBy(() -> service.upsertDisconnector(row("83-1.02", "", "SI", "NO", "MOTOR", "Disc/XX"),
                    STATION_ID, PACKAGE_ID, PROFILE_ID, null, null, false))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessageContaining("DISCONNECTOR_FUNCTION='Disc/XX'");
            verifyNoInteractions(disconnectorService);
        }

        @Test
        @DisplayName("los nombres de los que ya cuelgan del poste salen del repositorio; sin poste, ninguno")
        void nombresEnElPoste() {
            when(disconnectorRepository.findNamesOnPole(PROFILE_ID)).thenReturn(List.of("HER-01", "HER-02"));

            assertThat(service.disconnectorNamesOnPole(PROFILE_ID)).containsExactly("HER-01", "HER-02");
            assertThat(service.disconnectorNamesOnPole(null)).isEmpty();
            verify(disconnectorRepository).findNamesOnPole(PROFILE_ID);
        }

        /** V29: un poste admite varios; antes este se rechazaba porque el poste ya llevaba otro. */
        @Test
        @DisplayName("un poste que ya lleva otro seccionador admite tambien este")
        void posteConOtro() {
            UpsertResult result = service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null,
                    null, false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.CREATED);
            assertThat(captureCreated().getProfileId()).isEqualTo(PROFILE_ID);
        }

        @Test
        @DisplayName("el mismo seccionador en su poste y sin cambios no se reescribe")
        void posteDelPropioSinCambios() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, null)));
            when(disconnectorRepository.findLinkIdsById(55L))
                    .thenReturn(Optional.of(links(PROFILE_ID, null, FUNCTION_ID)));

            UpsertResult result = service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null,
                    null, false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.UNCHANGED);
            assertThat(result.id()).isEqualTo(55L);
            verify(disconnectorService, never()).update(any());
            verify(disconnectorService, never()).create(any());
        }

        @Test
        @DisplayName("sin poste y sin cambios tampoco se reescribe, aunque el KP llegue con otra escala")
        void sinPosteSinCambios() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, new BigDecimal("98375.500"))));
            when(disconnectorRepository.findLinkIdsById(55L))
                    .thenReturn(Optional.of(links(null, TRACK_ID, FUNCTION_ID)));

            UpsertResult result = service.upsertDisconnector(row("", "98375.5", "SI", "NO", "MOTOR", "Disc/IO"),
                    STATION_ID, PACKAGE_ID, null, TRACK_ID, null, false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.UNCHANGED);
            verify(disconnectorService, never()).update(any());
        }

        @Test
        @DisplayName("la via conectada viaja tal cual, tambien con poste")
        void viaConectada() {
            service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null, CONNECTED_TRACK_ID, false);

            DisconnectorDTO dto = captureCreated();
            assertThat(dto.getProfileId()).isEqualTo(PROFILE_ID);
            assertThat(dto.getTrackId()).isNull();
            assertThat(dto.getConnectedTrackId()).isEqualTo(CONNECTED_TRACK_ID);
        }

        @Test
        @DisplayName("la misma via conectada no lo reescribe; quitarla, si")
        void cambioDeViaConectada() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, null)));
            when(disconnectorRepository.findLinkIdsById(55L))
                    .thenReturn(Optional.of(links(PROFILE_ID, null, CONNECTED_TRACK_ID, FUNCTION_ID)));

            assertThat(service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null,
                    CONNECTED_TRACK_ID, false)
                    .outcome()).isEqualTo(UpsertResult.Outcome.UNCHANGED);
            assertThat(service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null, null, false)
                    .outcome()).isEqualTo(UpsertResult.Outcome.UPDATED);

            ArgumentCaptor<DisconnectorDTO> captor = ArgumentCaptor.forClass(DisconnectorDTO.class);
            verify(disconnectorService).update(captor.capture());
            assertThat(captor.getValue().getConnectedTrackId()).isNull();
        }

        @Test
        @DisplayName("cambiar de poste si lo reescribe, sobre su id")
        void cambioDePoste() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, null)));
            when(disconnectorRepository.findLinkIdsById(55L))
                    .thenReturn(Optional.of(links(71L, null, FUNCTION_ID)));

            UpsertResult result = service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null,
                    null, false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.UPDATED);
            ArgumentCaptor<DisconnectorDTO> captor = ArgumentCaptor.forClass(DisconnectorDTO.class);
            verify(disconnectorService).update(captor.capture());
            assertThat(captor.getValue().getId()).isEqualTo(55L);
            assertThat(captor.getValue().getProfileId()).isEqualTo(PROFILE_ID);
        }

        /**
         * Un KP que no es un numero no se compara como un hueco: si lo hiciera, contra un seccionador
         * sin KP saldria "sin cambios" y la celda mal escrita no llegaria nunca al validador.
         */
        @Test
        @DisplayName("un KP que no es un numero no pasa por igual a un hueco: llega al validador")
        void kpQueNoEsUnNumero() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, null)));
            when(disconnectorRepository.findLinkIdsById(55L))
                    .thenReturn(Optional.of(links(null, TRACK_ID, FUNCTION_ID)));

            UpsertResult result = service.upsertDisconnector(row("", "98+375", "SI", "NO", "MOTOR", "Disc/IO"),
                    STATION_ID, PACKAGE_ID, null, TRACK_ID, null, false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.UPDATED);
            ArgumentCaptor<DisconnectorDTO> captor = ArgumentCaptor.forClass(DisconnectorDTO.class);
            verify(disconnectorService).update(captor.capture());
            assertThat(captor.getValue().getKp()).isEqualTo("98+375");
        }

        /**
         * Un seccionador en plena via, en una zona neutra o en una subestacion no es de ninguna
         * estacion: se busca y se escribe igual, por su paquete y su nombre.
         */
        @Test
        @DisplayName("uno sin estacion se crea sin estacion, y se busca por su paquete y su nombre")
        void sinEstacion() {
            service.upsertDisconnector(row("", "98375.5", "SI", "", "", "Disc/IO"), null, PACKAGE_ID, null,
                    TRACK_ID, null, false);

            DisconnectorDTO dto = captureCreated();
            assertThat(dto.getStationId()).isNull();
            assertThat(dto.getTrackId()).isEqualTo(TRACK_ID);
            verify(disconnectorRepository).findByNameInPackage("HER-01", PACKAGE_ID);
        }

        /**
         * La estacion ya no es parte de la clave: cambiarla en la hoja, o decir que no es de ninguna,
         * modifica el mismo seccionador en vez de dar de alta otro con su nombre.
         */
        @Test
        @DisplayName("cambiar de estacion, o quitarla, lo reescribe sobre su id")
        void cambioDeEstacion() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, null)));
            when(disconnectorRepository.findLinkIdsById(55L))
                    .thenReturn(Optional.of(links(PROFILE_ID, null, FUNCTION_ID)));

            UpsertResult sinEstacion = service.upsertDisconnector(onAPole(), null, PACKAGE_ID, PROFILE_ID, null,
                    null, false);
            UpsertResult otraEstacion = service.upsertDisconnector(onAPole(), 10L, PACKAGE_ID, PROFILE_ID, null,
                    null, false);

            assertThat(sinEstacion.outcome()).isEqualTo(UpsertResult.Outcome.UPDATED);
            assertThat(otraEstacion.outcome()).isEqualTo(UpsertResult.Outcome.UPDATED);
            ArgumentCaptor<DisconnectorDTO> captor = ArgumentCaptor.forClass(DisconnectorDTO.class);
            verify(disconnectorService, times(2)).update(captor.capture());
            assertThat(captor.getAllValues()).extracting(DisconnectorDTO::getId, DisconnectorDTO::getStationId)
                    .containsExactly(tuple(55L, null), tuple(55L, 10L));
            verify(disconnectorService, never()).create(any());
        }

        @Test
        @DisplayName("sin estacion y sin cambios no se reescribe")
        void sinEstacionSinCambios() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, new BigDecimal("98375.5"))));
            when(disconnectorRepository.findLinkIdsById(55L))
                    .thenReturn(Optional.of(links(null, null, TRACK_ID, null, FUNCTION_ID)));

            UpsertResult result = service.upsertDisconnector(row("", "98375.5", "SI", "NO", "MOTOR", "Disc/IO"),
                    null, PACKAGE_ID, null, TRACK_ID, null, false);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.UNCHANGED);
            verify(disconnectorService, never()).update(any());
        }

        @Test
        @DisplayName("un nombre que el paquete ya tiene dos veces no elige uno: la fila se señala")
        void nombreRepetidoEnElPaquete() {
            when(disconnectorRepository.findByNameInPackage("HER-01", PACKAGE_ID))
                    .thenReturn(List.of(existente(55L, null), existente(56L, null)));

            assertThatThrownBy(() -> service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null,
                    null, false))
                    .isInstanceOf(ValidationException.class)
                    .hasMessage("el nombre 'HER-01' ya esta 2 veces en el paquete EP6, y el maestro identifica "
                            + "cada seccionador por su paquete y su nombre");
            verifyNoInteractions(disconnectorService);
        }

        /**
         * En simulacion, un paquete que se da de alta en la misma carga no tiene id: nada suyo existe
         * todavia, asi que el seccionador es un alta y no se busca.
         */
        @Test
        @DisplayName("en simulacion, sin el id de su paquete es un alta y no se busca")
        void simulacionConPaqueteNuevo() {
            UpsertResult result = service.upsertDisconnector(onAPole(), null, null, null, null, null, true);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.CREATED);
            verify(disconnectorRepository, never()).findByNameInPackage(any(), any());
            verifyNoInteractions(disconnectorService);
        }

        @Test
        @DisplayName("la simulacion no escribe nada, ni el alta")
        void simulacion() {
            UpsertResult result = service.upsertDisconnector(onAPole(), STATION_ID, PACKAGE_ID, PROFILE_ID, null,
                    null, true);

            assertThat(result.outcome()).isEqualTo(UpsertResult.Outcome.CREATED);
            assertThat(result.id()).isNull();
            verifyNoInteractions(disconnectorService);
        }

        private DisconnectorDTO captureCreated() {
            ArgumentCaptor<DisconnectorDTO> captor = ArgumentCaptor.forClass(DisconnectorDTO.class);
            verify(disconnectorService).create(captor.capture());
            return captor.getValue();
        }

        private static DisconnectorMasterRow onAPole() {
            return row("83-1.02", "", "SI", "NO", "MOTOR", "Disc/IO");
        }

        private static DisconnectorMasterRow row(String profileId, String kp, String onLoad, String normallyOpen,
                                                 String driveType, String function) {
            return new DisconnectorMasterRow("EP6", "HERZLIYA", "TRACK 1", "", profileId, null, "HER-01", kp,
                    onLoad, normallyOpen, driveType, function, true, 11);
        }

        /** Como lo deja una carga anterior de {@link #onAPole()}: en carga, cerrado y con motor. */
        private static Disconnector existente(long id, BigDecimal kp) {
            Disconnector entity = new Disconnector();
            entity.setId(id);
            entity.setName("HER-01");
            entity.setOnLoad(Boolean.TRUE);
            entity.setNormallyOpen(Boolean.FALSE);
            entity.setDriveType(DisconnectorDriveType.MOTOR);
            entity.setKp(kp);
            return entity;
        }

        /** Como los deja una carga anterior: de {@link #STATION_ID}, salvo que se diga otra. */
        private static DisconnectorRepository.LinkIds links(Long profileId, Long trackId, Long functionId) {
            return links(profileId, trackId, null, functionId);
        }

        private static DisconnectorRepository.LinkIds links(Long profileId, Long trackId, Long connectedTrackId,
                                                            Long functionId) {
            return links(STATION_ID, profileId, trackId, connectedTrackId, functionId);
        }

        private static DisconnectorRepository.LinkIds links(Long stationId, Long profileId, Long trackId,
                                                            Long connectedTrackId, Long functionId) {
            return new DisconnectorRepository.LinkIds() {
                @Override
                public Long getStationId() {
                    return stationId;
                }

                @Override
                public Long getProfileId() {
                    return profileId;
                }

                @Override
                public Long getTrackId() {
                    return trackId;
                }

                @Override
                public Long getConnectedTrackId() {
                    return connectedTrackId;
                }

                @Override
                public Long getDisconnectorFunctionId() {
                    return functionId;
                }
            };
        }
    }
}
