package com.alejandro.mtoconfiguration.mapper.infraestructure;

import com.alejandro.mtoconfiguration.core.exception.ConcurrencyException;
import com.alejandro.mtoconfiguration.core.exception.ValidationException;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.SteadyArmDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.CantileverTypeDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.SteadyArmTypeDTO;
import com.alejandro.mtoconfiguration.validator.commons.ErrorCodes;
import com.alejandro.mtoconfiguration.entity.infrastructure.Cantilever;
import com.alejandro.mtoconfiguration.entity.infrastructure.Disconnector;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.entity.lov.DisconnectorFunction;
import com.alejandro.mtoconfiguration.entity.lov.PoleType;
import com.alejandro.mtoconfiguration.entity.lov.ProfileStatus;
import com.alejandro.mtoconfiguration.mapper.commons.ReferenceMapper;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.CantileverDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.DisconnectorDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.DisconnectorFunctionDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.PoleTypeDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.ProfileStatusDTO;
import com.alejandro.mtoconfiguration.service.commons.MasterDataService;
import org.junit.jupiter.api.BeforeEach;
import com.alejandro.mtoconfiguration.entity.lov.SupportType;
import com.alejandro.mtoconfiguration.entity.lov.AssemblyConfiguration;
import com.alejandro.mtoconfiguration.entity.lov.Sectioning;
import com.alejandro.mtoconfiguration.model.synchronous.lov.SectioningDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.SupportTypeDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.AssemblyConfigurationDTO;
import java.util.LinkedHashSet;
import com.alejandro.mtoconfiguration.entity.lov.Anchorage;
import com.alejandro.mtoconfiguration.model.synchronous.lov.AnchorageDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.alejandro.mtoconfiguration.entity.infrastructure.Station;

/**
 * Mapeo real de perfiles, contra la implementacion que genera MapStruct.
 *
 * <p>Es el mapper mas cargado del proyecto: ocho listas de valores que se resuelven contra el
 * catalogo, una coleccion de mensulas que hay que sincronizar y una relacion uno a uno con el
 * seccionador. Nada de eso lo genera MapStruct solo, va en los {@code @AfterMapping} escritos a
 * mano, y por tanto nada de eso lo protege el compilador.</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileMapperTest {

    @Mock
    private MasterDataService masterDataService;
    @Mock
    private ReferenceMapper referenceMapper;

    private ProfileMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new MapperGraph(masterDataService, referenceMapper).profile;
    }

    /** El campo de cada error con el que el mapper rechaza la peticion. */
    private static List<String> camposRechazados(Runnable mapping) {
        try {
            mapping.run();
        } catch (ValidationException rejected) {
            return rejected.getErrors().stream().map(alert -> alert.getFields().getFirst()).toList();
        }
        return List.of();
    }

    private static ProfileDTO dto() {
        ProfileDTO dto = new ProfileDTO();
        dto.setProfileId("P-001");
        dto.setKp("10.500");
        return dto;
    }

    private static CantileverDTO cantilever(Long id) {
        CantileverDTO dto = new CantileverDTO();
        dto.setId(id);
        dto.setCwHeight(new BigDecimal("1.100"));
        dto.setStagger(new BigDecimal("200"));
        return dto;
    }

    @Nested
    @DisplayName("Campos propios")
    class CamposPropios {

        @Test
        @DisplayName("el punto kilometrico viaja como texto en el DTO y como numero en la entidad")
        void kilometrico() {
            Profile entity = mapper.toEntity(dto());

            assertThat(entity.getProfileId()).isEqualTo("P-001");
            assertThat(entity.getKp()).isEqualByComparingTo("10.500");
        }

        @Test
        @DisplayName("de vuelta, el punto kilometrico se rinde como texto")
        void kilometricoDeVuelta() {
            Profile entity = new Profile();
            entity.setProfileId("P-001");
            entity.setKp(new BigDecimal("10.500"));

            assertThat(mapper.toDTO(entity).getKp()).isEqualTo("10.500");
        }

        @Test
        @DisplayName("un nulo se mapea a nulo en los dos sentidos")
        void nulos() {
            assertThat(mapper.toEntity(null)).isNull();
            assertThat(mapper.toDTO(null)).isNull();
        }

        @Test
        @DisplayName("los cuatro campos tecnicos viajan en los dos sentidos sin transformacion")
        void camposTecnicos() {
            ProfileDTO dto = dto();
            dto.setSpan(new BigDecimal("47.970"));
            dto.setHeightCantileverSupport(new BigDecimal("200"));
            dto.setPoleGaugeLocation(new BigDecimal("1475"));
            dto.setRailPoleDistance(new BigDecimal("-4960"));

            Profile entity = mapper.toEntity(dto);

            assertThat(entity.getSpan()).isEqualByComparingTo("47.970");
            assertThat(entity.getHeightCantileverSupport()).isEqualByComparingTo("200");
            assertThat(entity.getPoleGaugeLocation()).isEqualByComparingTo("1475");
            assertThat(entity.getRailPoleDistance()).isEqualByComparingTo("-4960");

            ProfileDTO back = mapper.toDTO(entity);

            assertThat(back.getSpan()).isEqualByComparingTo("47.970");
            assertThat(back.getHeightCantileverSupport()).isEqualByComparingTo("200");
            assertThat(back.getPoleGaugeLocation()).isEqualByComparingTo("1475");
            assertThat(back.getRailPoleDistance()).isEqualByComparingTo("-4960");
        }

        @Test
        @DisplayName("las coordenadas (V36) viajan como numero en los dos sentidos, en el alta, en la lista y en el detalle")
        void coordenadas() {
            ProfileDTO dto = dto();
            dto.setLatitude(new BigDecimal("41.158144"));
            dto.setLongitude(new BigDecimal("-8.629245"));

            Profile entity = mapper.toEntity(dto);

            assertThat(entity.getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(entity.getLongitude()).isEqualByComparingTo("-8.629245");

            // La fila de una lista (toDTO) y el detalle y la respuesta de un PUT (updateDTOFromEntity).
            ProfileDTO fila = mapper.toDTO(entity);
            assertThat(fila.getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(fila.getLongitude()).isEqualByComparingTo("-8.629245");

            ProfileDTO detalle = new ProfileDTO();
            mapper.updateDTOFromEntity(entity, detalle);
            assertThat(detalle.getLatitude()).isEqualByComparingTo("41.158144");
            assertThat(detalle.getLongitude()).isEqualByComparingTo("-8.629245");
        }

        @Test
        @DisplayName("un PUT cambia las coordenadas, y sin ellas las vacia: el cuerpo es el perfil entero")
        void coordenadasAlModificar() {
            Profile entity = new Profile();
            entity.setProfileId("P-001");
            entity.setKp(new BigDecimal("10.500"));
            entity.setLatitude(new BigDecimal("41.158144"));
            entity.setLongitude(new BigDecimal("-8.629245"));

            ProfileDTO otras = dto();
            otras.setLatitude(new BigDecimal("41.114347"));
            otras.setLongitude(new BigDecimal("-8.606817"));
            mapper.updateEntityFromDTO(otras, entity);

            assertThat(entity.getLatitude()).isEqualByComparingTo("41.114347");
            assertThat(entity.getLongitude()).isEqualByComparingTo("-8.606817");

            mapper.updateEntityFromDTO(dto(), entity);

            assertThat(entity.getLatitude()).isNull();
            assertThat(entity.getLongitude()).isNull();
        }

        @Test
        @DisplayName("los campos tecnicos son opcionales: sin ellos el perfil se mapea igual")
        void camposTecnicosAusentes() {
            Profile entity = mapper.toEntity(dto());

            assertThat(entity.getSpan()).isNull();
            assertThat(entity.getHeightCantileverSupport()).isNull();
            assertThat(entity.getPoleGaugeLocation()).isNull();
            assertThat(entity.getRailPoleDistance()).isNull();
        }
    }

    @Nested
    @DisplayName("Auditoria")
    class Auditoria {

        @Test
        @DisplayName("las propiedades de auditoria del DTO NO se copian a la entidad")
        void auditoriaIgnorada() {
            ProfileDTO dto = dto();
            dto.setCreateUser("intruso");
            dto.setVersionUser("intruso");
            dto.setCreateDate(LocalDateTime.of(2000, 1, 1, 0, 0));
            dto.setVersionNumber(99);

            Profile entity = mapper.toEntity(dto);

            assertThat(entity.getCreateUser()).isNull();
            assertThat(entity.getVersionUser()).isNull();
            assertThat(entity.getCreateDate()).isNull();
            assertThat(entity.getVersionNumber()).isEqualTo(1);
        }

        @Test
        @DisplayName("la modificacion sobre una entidad existente tampoco pisa la auditoria")
        void actualizacion() {
            Profile entity = new Profile();
            entity.setCreateUser("ana");
            entity.setVersionNumber(5);

            ProfileDTO dto = dto();
            dto.setCreateUser("intruso");
            dto.setVersionNumber(99);

            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getCreateUser()).isEqualTo("ana");
            assertThat(entity.getVersionNumber()).isEqualTo(5);
            assertThat(entity.getProfileId()).isEqualTo("P-001");
        }
    }

    @Nested
    @DisplayName("Listas de valores")
    class ListasDeValores {

        /**
         * El tipo de soporte es UNO, no una lista: en las 2.038 celdas medidas de la columna
         * 'Supports' no hay ninguna con dos codigos. Se resuelve por codigo igual que las otras
         * ocho LOV @ManyToOne del perfil.
         */
        @Test
        @DisplayName("el tipo de soporte se resuelve por codigo en los dos sentidos")
        void tipoDeSoporte() {
            SupportType s1 = new SupportType();
            s1.setId(7L);
            s1.setCode("S1");
            when(masterDataService.getSupportTypeByCode("S1")).thenReturn(s1);

            ProfileDTO dto = dto();
            SupportTypeDTO codigo = new SupportTypeDTO();
            codigo.setCode("S1");
            dto.setSupportType(codigo);

            Profile entity = mapper.toEntity(dto);
            assertThat(entity.getSupportType()).isSameAs(s1);

            SupportTypeDTO enriquecido = new SupportTypeDTO();
            enriquecido.setId(7L);
            enriquecido.setCode("S1");
            when(masterDataService.getSupportTypeByIdAndMapToDTO(7L)).thenReturn(enriquecido);
            assertThat(mapper.toDTO(entity).getSupportType()).isSameAs(enriquecido);
        }

        @Test
        @DisplayName("sin tipo de soporte el perfil entra igual: la columna es opcional")
        void tipoDeSoporteAusente() {
            ProfileDTO dto = dto();
            dto.setSupportType(null);

            assertThat(mapper.toEntity(dto).getSupportType()).isNull();
        }

        /**
         * V21: la configuracion de montaje ('C.F.21', 'C.C.2') se resuelve por codigo igual que
         * el tipo de soporte. Solo la trae el sinoptico de RUBI; en el resto va a null.
         */
        @Test
        @DisplayName("la configuracion de montaje se resuelve por codigo en los dos sentidos")
        void configuracionDeMontaje() {
            AssemblyConfiguration cf21 = new AssemblyConfiguration();
            cf21.setId(9L);
            cf21.setCode("C.F.21");
            when(masterDataService.getAssemblyConfigurationByCode("C.F.21")).thenReturn(cf21);

            ProfileDTO dto = dto();
            AssemblyConfigurationDTO codigo = new AssemblyConfigurationDTO();
            codigo.setCode("C.F.21");
            dto.setAssemblyConfiguration(codigo);

            Profile entity = mapper.toEntity(dto);
            assertThat(entity.getAssemblyConfiguration()).isSameAs(cf21);

            AssemblyConfigurationDTO enriquecido = new AssemblyConfigurationDTO();
            enriquecido.setId(9L);
            enriquecido.setCode("C.F.21");
            when(masterDataService.getAssemblyConfigurationByIdAndMapToDTO(9L)).thenReturn(enriquecido);
            assertThat(mapper.toDTO(entity).getAssemblyConfiguration()).isSameAs(enriquecido);
        }

        @Test
        @DisplayName("sin configuracion de montaje el perfil entra igual: la columna es opcional")
        void configuracionDeMontajeAusente() {
            ProfileDTO dto = dto();
            dto.setAssemblyConfiguration(null);

            assertThat(mapper.toEntity(dto).getAssemblyConfiguration()).isNull();
        }

        /**
         * Un perfil puede llevar VARIOS seccionamientos: 'A/S P50' son dos, y es corriente en
         * estaciones. Antes cabia uno solo, asi que la segunda mitad se perdia.
         */
        @Test
        @DisplayName("los seccionamientos se resuelven todos, no solo el primero")
        void variosSeccionamientos() {
            Sectioning as = new Sectioning();
            as.setId(1L);
            as.setCode("A/S");
            Sectioning p50 = new Sectioning();
            p50.setId(2L);
            p50.setCode("P50(CS)");
            when(masterDataService.getSectioningByCode("A/S")).thenReturn(as);
            when(masterDataService.getSectioningByCode("P50(CS)")).thenReturn(p50);

            ProfileDTO dto = dto();
            dto.setSectionings(List.of(sectioningDto("A/S"), sectioningDto("P50(CS)")));

            Profile entity = mapper.toEntity(dto);

            assertThat(entity.getSectionings()).containsExactly(as, p50);
        }

        @Test
        @DisplayName("mandar la lista REEMPLAZA los seccionamientos, no los suma")
        void laListaReemplaza() {
            Sectioning nuevo = new Sectioning();
            nuevo.setId(3L);
            nuevo.setCode("S/A");
            when(masterDataService.getSectioningByCode("S/A")).thenReturn(nuevo);

            Profile entity = new Profile();
            Sectioning viejo = new Sectioning();
            viejo.setId(9L);
            viejo.setCode("VIEJO");
            entity.setSectionings(new LinkedHashSet<>(List.of(viejo)));

            ProfileDTO dto = dto();
            dto.setSectionings(List.of(sectioningDto("S/A")));
            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getSectionings()).containsExactly(nuevo);
        }

        @Test
        @DisplayName("una lista vacia deja el perfil sin seccionamientos")
        void listaVacia() {
            ProfileDTO dto = dto();
            dto.setSectionings(List.of());

            assertThat(mapper.toEntity(dto).getSectionings()).isEmpty();
        }

        @Test
        @DisplayName("un codigo que el catalogo no tiene rechaza el perfil, sobre su posicion: antes se quedaba fuera en silencio")
        void codigoDesconocidoNoSeInventa() {
            Sectioning as = new Sectioning();
            as.setId(1L);
            as.setCode("A/S");
            when(masterDataService.getSectioningByCode("A/S")).thenReturn(as);
            when(masterDataService.getSectioningByCode("NO-EXISTE")).thenReturn(null);

            ProfileDTO dto = dto();
            dto.setSectionings(List.of(sectioningDto("A/S"), sectioningDto("NO-EXISTE")));

            assertThat(camposRechazados(() -> mapper.toEntity(dto))).containsExactly("sectionings[1]");
        }

        @Test
        @DisplayName("un hueco o una referencia vacia en la lista no cuenta, y una solo con id se resuelve por el")
        void referenciasVaciasYPorIdEnLaLista() {
            Sectioning as = new Sectioning();
            as.setId(1L);
            when(masterDataService.getSectioningByIdAndMapToDTO(1L)).thenReturn(sectioningDto("A/S"));
            when(masterDataService.getSectioningByCode("A/S")).thenReturn(as);
            SectioningDTO soloId = new SectioningDTO();
            soloId.setId(1L);
            List<SectioningDTO> lista = new ArrayList<>();
            lista.add(null);
            lista.add(new SectioningDTO());
            lista.add(soloId);

            ProfileDTO dto = dto();
            dto.setSectionings(lista);

            assertThat(mapper.toEntity(dto).getSectionings()).containsExactly(as);
        }

        @Test
        @DisplayName("de vuelta al DTO salen todos, enriquecidos por id")
        void deVueltaSalenTodos() {
            Sectioning as = new Sectioning();
            as.setId(1L);
            Sectioning p50 = new Sectioning();
            p50.setId(2L);
            SectioningDTO asDto = sectioningDto("A/S");
            SectioningDTO p50Dto = sectioningDto("P50(CS)");
            when(masterDataService.getSectioningByIdAndMapToDTO(1L)).thenReturn(asDto);
            when(masterDataService.getSectioningByIdAndMapToDTO(2L)).thenReturn(p50Dto);

            Profile entity = new Profile();
            entity.setSectionings(new LinkedHashSet<>(List.of(as, p50)));

            assertThat(mapper.toDTO(entity).getSectionings()).containsExactly(asDto, p50Dto);
        }

        /**
         * Mismo caso que los seccionamientos, con otra razon: 'FP+AnMC CP+AnMC' es un anclaje
         * de catenaria CON regulacion de tension y otro SIN ella en el mismo perfil.
         */
        @Test
        @DisplayName("los anclajes se resuelven todos, no solo el primero")
        void variosAnclajes() {
            Anchorage con = new Anchorage();
            con.setId(1L);
            con.setCode("CP+AnMC");
            Anchorage sin = new Anchorage();
            sin.setId(2L);
            sin.setCode("FP+AnMC");
            when(masterDataService.getAnchorageByCode("CP+AnMC")).thenReturn(con);
            when(masterDataService.getAnchorageByCode("FP+AnMC")).thenReturn(sin);

            ProfileDTO dto = dto();
            AnchorageDTO conDto = new AnchorageDTO();
            conDto.setCode("CP+AnMC");
            AnchorageDTO sinDto = new AnchorageDTO();
            sinDto.setCode("FP+AnMC");
            dto.setAnchorages(List.of(conDto, sinDto));

            assertThat(mapper.toEntity(dto).getAnchorages()).containsExactly(con, sin);
        }

        @Test
        @DisplayName("de vuelta al DTO salen todos los anclajes")
        void anclajesDeVuelta() {
            Anchorage uno = new Anchorage();
            uno.setId(1L);
            AnchorageDTO unoDto = new AnchorageDTO();
            unoDto.setCode("CP+AnMC");
            when(masterDataService.getAnchorageByIdAndMapToDTO(1L)).thenReturn(unoDto);

            Profile entity = new Profile();
            entity.setAnchorages(new LinkedHashSet<>(List.of(uno)));

            assertThat(mapper.toDTO(entity).getAnchorages()).containsExactly(unoDto);
        }

        private SectioningDTO sectioningDto(String code) {
            SectioningDTO dto = new SectioningDTO();
            dto.setCode(code);
            return dto;
        }

        @Test
        @DisplayName("cada LOV se resuelve contra el catalogo por su codigo")
        void resolucionPorCodigo() {
            PoleType poleType = new PoleType();
            poleType.setId(1L);
            poleType.setCode("PT1");
            ProfileStatus status = new ProfileStatus();
            status.setId(2L);
            status.setCode("OK");

            when(masterDataService.getPoleTypeByCode("PT1")).thenReturn(poleType);
            when(masterDataService.getProfileStatusByCode("OK")).thenReturn(status);

            ProfileDTO dto = dto();
            PoleTypeDTO poleTypeDto = new PoleTypeDTO();
            poleTypeDto.setCode("PT1");
            dto.setPoleType(poleTypeDto);
            ProfileStatusDTO statusDto = new ProfileStatusDTO();
            statusDto.setCode("OK");
            dto.setProfileStatus(statusDto);

            Profile entity = mapper.toEntity(dto);

            assertThat(entity.getPoleType()).isSameAs(poleType);
            assertThat(entity.getProfileStatus()).isSameAs(status);
        }

        @Test
        @DisplayName("una LOV ausente en el DTO no se consulta ni se asigna")
        void lovAusente() {
            Profile entity = mapper.toEntity(dto());

            assertThat(entity.getPoleType()).isNull();
            assertThat(entity.getProfileStatus()).isNull();
            assertThat(entity.getAnchorages()).isEmpty();
            assertThat(entity.getSectioningFeedings()).isEmpty();
            verifyNoInteractions(masterDataService);
        }

        /**
         * Al modificar, una LOV a null es «no la toques», y una referencia sin codigo ({@code {}})
         * la quita: el catalogo no resuelve un codigo vacio (LovReferenceResolverTest). Es como se
         * vacia una LOV opcional del perfil (README_API.md §3), y lo que hace mto-frontend.
         */
        @Test
        @DisplayName("al modificar, una LOV a null se queda como estaba y una sin codigo ({}) se quita")
        void lovSinCodigoSeQuita() {
            PoleType poleType = new PoleType();
            poleType.setId(1L);
            poleType.setCode("PT1");
            Profile entity = new Profile();
            entity.setPoleType(poleType);

            ProfileDTO sinTocar = dto();
            sinTocar.setPoleType(null);
            mapper.updateEntityFromDTO(sinTocar, entity);
            assertThat(entity.getPoleType()).isSameAs(poleType);

            ProfileDTO vaciada = dto();
            vaciada.setPoleType(new PoleTypeDTO());
            mapper.updateEntityFromDTO(vaciada, entity);
            assertThat(entity.getPoleType()).isNull();
            verifyNoInteractions(masterDataService);
        }

        /**
         * Una referencia informada que el catalogo no tiene dejaba la LOV a null con un 200: un
         * codigo mal escrito borraba el tipo de poste. Ahora rechaza la peticion, sobre su campo, y
         * no toca la entidad.
         */
        @Test
        @DisplayName("un codigo que el catalogo no tiene es un 400 BUS-001 sobre su campo, y la LOV se queda como estaba")
        void codigoDesconocidoRechazaLaPeticion() {
            PoleType poleType = new PoleType();
            poleType.setId(1L);
            Profile entity = new Profile();
            entity.setPoleType(poleType);
            PoleTypeDTO malEscrito = new PoleTypeDTO();
            malEscrito.setId(1L);
            malEscrito.setCode("PT-1");

            ProfileDTO dto = dto();
            dto.setPoleType(malEscrito);

            assertThatThrownBy(() -> mapper.updateEntityFromDTO(dto, entity))
                    .isInstanceOfSatisfying(ValidationException.class, rejected -> {
                        assertThat(rejected.getErrors()).singleElement().satisfies(alert -> {
                            assertThat(alert.getMessage()).isEqualTo(ErrorCodes.BUSINESS_RULE_VIOLATION);
                            assertThat(alert.getFields()).containsExactly("poleType");
                        });
                    });
            assertThat(entity.getPoleType()).isSameAs(poleType);
        }

        @Test
        @DisplayName("una referencia solo con id se resuelve por el, y si no existe es el mismo 400")
        void referenciaSoloConId() {
            PoleType poleType = new PoleType();
            poleType.setId(1L);
            PoleTypeDTO enCatalogo = new PoleTypeDTO();
            enCatalogo.setId(1L);
            enCatalogo.setCode("PT1");
            when(masterDataService.getPoleTypeByIdAndMapToDTO(1L)).thenReturn(enCatalogo);
            when(masterDataService.getPoleTypeByCode("PT1")).thenReturn(poleType);
            PoleTypeDTO soloId = new PoleTypeDTO();
            soloId.setId(1L);
            PoleTypeDTO noExiste = new PoleTypeDTO();
            noExiste.setId(99L);

            ProfileDTO dto = dto();
            dto.setPoleType(soloId);
            assertThat(mapper.toEntity(dto).getPoleType()).isSameAs(poleType);

            dto.setPoleType(noExiste);
            assertThat(camposRechazados(() -> mapper.toEntity(dto))).containsExactly("poleType");
        }

        @Test
        @DisplayName("el error de una mensula anidada dice su ruta desde el perfil, y el de su brazo, la suya")
        void rutaDeLosHijos() {
            CantileverTypeDTO tipo = new CantileverTypeDTO();
            tipo.setCode("NO-EXISTE");
            CantileverDTO buena = cantilever(null);
            CantileverDTO mala = cantilever(null);
            mala.setCantileverType(tipo);
            ProfileDTO dto = dto();
            dto.setCantilevers(new ArrayList<>(List.of(buena, mala)));

            assertThat(camposRechazados(() -> mapper.toEntity(dto))).containsExactly("cantilevers[1].cantileverType");

            SteadyArmTypeDTO tipoDeBrazo = new SteadyArmTypeDTO();
            tipoDeBrazo.setCode("NO-EXISTE");
            SteadyArmDTO brazo = new SteadyArmDTO();
            brazo.setSteadyArmType(tipoDeBrazo);
            mala.setCantileverType(null);
            buena.setSteadyArm(brazo);

            assertThat(camposRechazados(() -> mapper.toEntity(dto)))
                    .containsExactly("cantilevers[0].steadyArm.steadyArmType");
        }

        /**
         * Tercera y ultima N:M. 'Disc SECT-I' es un disconnector MAS un aislador de seccion:
         * quedarse con el primero tiraba el segundo sin que nadie se enterara.
         */
        @Test
        @DisplayName("un perfil puede llevar dos aparatos de seccionamiento")
        void dosAparatosDeSeccionamiento() {
            DisconnectorFunction disc = new DisconnectorFunction();
            disc.setId(1L);
            disc.setCode("Disc");
            DisconnectorFunction sect = new DisconnectorFunction();
            sect.setId(2L);
            sect.setCode("SECT-I");
            when(masterDataService.getDisconnectorFunctionByCode("Disc")).thenReturn(disc);
            when(masterDataService.getDisconnectorFunctionByCode("SECT-I")).thenReturn(sect);

            DisconnectorFunctionDTO discDto = new DisconnectorFunctionDTO();
            discDto.setCode("Disc");
            DisconnectorFunctionDTO sectDto = new DisconnectorFunctionDTO();
            sectDto.setCode("SECT-I");
            ProfileDTO dto = dto();
            dto.setSectioningFeedings(List.of(discDto, sectDto));

            assertThat(mapper.toEntity(dto).getSectioningFeedings()).containsExactly(disc, sect);
        }

        @Test
        @DisplayName("sectioningFeeding se resuelve contra el catalogo DisconnectorFunction, que es el que usa")
        void sectioningFeedingPorCodigo() {
            DisconnectorFunction feeding = new DisconnectorFunction();
            feeding.setId(7L);
            feeding.setCode("Disc/IO");
            when(masterDataService.getDisconnectorFunctionByCode("Disc/IO")).thenReturn(feeding);

            ProfileDTO dto = dto();
            DisconnectorFunctionDTO feedingDto = new DisconnectorFunctionDTO();
            feedingDto.setCode("Disc/IO");
            dto.setSectioningFeedings(List.of(feedingDto));

            assertThat(mapper.toEntity(dto).getSectioningFeedings()).containsExactly(feeding);
        }

        @Test
        @DisplayName("de entidad a DTO, sectioningFeeding tambien se enriquece por id")
        void sectioningFeedingDeVuelta() {
            DisconnectorFunctionDTO oficial = new DisconnectorFunctionDTO();
            oficial.setId(7L);
            oficial.setCode("Disc/IO");
            oficial.setDescription("Insulated Overlap disconnector");
            when(masterDataService.getDisconnectorFunctionByIdAndMapToDTO(7L)).thenReturn(oficial);

            DisconnectorFunction feeding = new DisconnectorFunction();
            feeding.setId(7L);
            feeding.setCode("Disc/IO");

            Profile entity = new Profile();
            entity.setProfileId("P-001");
            entity.setSectioningFeedings(new LinkedHashSet<>(List.of(feeding)));

            assertThat(mapper.toDTO(entity).getSectioningFeedings()).containsExactly(oficial);
        }

        @Test
        @DisplayName("de entidad a DTO las LOV se enriquecen desde el catalogo por id")
        void enriquecimientoPorId() {
            PoleTypeDTO oficial = new PoleTypeDTO();
            oficial.setId(1L);
            oficial.setCode("PT1");
            oficial.setDescription("Poste tipo 1");
            when(masterDataService.getPoleTypeByIdAndMapToDTO(1L)).thenReturn(oficial);

            PoleType poleType = new PoleType();
            poleType.setId(1L);
            poleType.setCode("PT1");

            Profile entity = new Profile();
            entity.setProfileId("P-001");
            entity.setPoleType(poleType);

            assertThat(mapper.toDTO(entity).getPoleType()).isSameAs(oficial);
        }
    }

    @Nested
    @DisplayName("Relaciones")
    class Relaciones {

        @Test
        @DisplayName("la via se resuelve como referencia a partir de su id")
        void viaPorReferencia() {
            Track track = new Track();
            track.setId(3L);
            when(referenceMapper.resolve(eq(3L), any())).thenReturn(track);

            ProfileDTO dto = dto();
            dto.setTrackId(3L);

            assertThat(mapper.toEntity(dto).getTrack()).isSameAs(track);
        }

        @Test
        @DisplayName("de entidad a DTO la via viaja como id, no como objeto")
        void viaComoId() {
            Track track = new Track();
            track.setId(3L);

            Profile entity = new Profile();
            entity.setTrack(track);

            assertThat(mapper.toDTO(entity).getTrackId()).isEqualTo(3L);
        }

        @Test
        @DisplayName("cada mensula queda apuntando a su perfil")
        void mensulasVinculadas() {
            // Sin este vinculo las mensulas se persisten con la clave ajena a null.
            ProfileDTO dto = dto();
            dto.setCantilevers(new ArrayList<>(List.of(cantilever(null), cantilever(null))));

            Profile entity = mapper.toEntity(dto);

            assertThat(entity.getCantilevers()).hasSize(2);
            assertThat(entity.getCantilevers())
                    .allSatisfy(c -> assertThat(c.getProfile()).isSameAs(entity));
        }

        @Test
        @DisplayName("al modificar, una mensula existente que no viene en el DTO se retira")
        void mensulaHuerfanaSeRetira() {
            // linkCollection se invoca con deleteEntitiesNotInDtoList = true: lo que no viene en
            // el DTO se considera borrado por el cliente.
            Profile entity = new Profile();
            Cantilever conservada = new Cantilever();
            conservada.setId(1L);
            Cantilever retirada = new Cantilever();
            retirada.setId(2L);
            entity.setCantilevers(new ArrayList<>(List.of(conservada, retirada)));

            ProfileDTO dto = dto();
            dto.setCantilevers(new ArrayList<>(List.of(cantilever(1L))));

            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getCantilevers())
                    .extracting(c -> c.getId())
                    .as("la mensula 2, ausente del DTO, ya no esta")
                    .doesNotContain(2L);
        }

        @Test
        @DisplayName("al modificar, la mensula que llega con id ACTUALIZA su fila en vez de duplicarla")
        void mensulaEnviadaSeActualiza() {
            // Este es el caso que antes duplicaba: el cliente devuelve la mensula que ve, con su
            // id, y el mapeo creaba una copia sin id junto a la original, dejando la original sin
            // los cambios. mergeCollection vuelca el DTO sobre la instancia que ya esta.
            Profile entity = new Profile();
            Cantilever existente = new Cantilever();
            existente.setId(1L);
            existente.setCwHeight(new BigDecimal("5.500"));
            entity.setCantilevers(new ArrayList<>(List.of(existente)));

            ProfileDTO dto = dto();
            CantileverDTO editada = cantilever(1L);
            editada.setCwHeight(new BigDecimal("9.999"));
            dto.setCantilevers(new ArrayList<>(List.of(editada)));

            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getCantilevers()).hasSize(1);
            assertThat(entity.getCantilevers().getFirst())
                    .as("la MISMA instancia, no una copia")
                    .isSameAs(existente);
            assertThat(existente.getCwHeight()).isEqualByComparingTo("9.999");
        }

        @Test
        @DisplayName("modificar varias veces seguidas no acumula filas")
        void modificacionesRepetidasNoAcumulan() {
            Profile entity = new Profile();
            Cantilever existente = new Cantilever();
            existente.setId(1L);
            entity.setCantilevers(new ArrayList<>(List.of(existente)));

            for (String altura : List.of("6.000", "6.500", "7.000")) {
                ProfileDTO dto = dto();
                CantileverDTO editada = cantilever(1L);
                editada.setCwHeight(new BigDecimal(altura));
                dto.setCantilevers(new ArrayList<>(List.of(editada)));

                mapper.updateEntityFromDTO(dto, entity);
            }

            assertThat(entity.getCantilevers()).hasSize(1);
            assertThat(existente.getCwHeight()).isEqualByComparingTo("7.000");
        }

        @Test
        @DisplayName("una misma peticion conserva, edita, añade y borra a la vez")
        void reconciliacionCompleta() {
            Profile entity = new Profile();
            Cantilever editada = new Cantilever();
            editada.setId(1L);
            editada.setCwHeight(new BigDecimal("5.500"));
            Cantilever intacta = new Cantilever();
            intacta.setId(2L);
            intacta.setCwHeight(new BigDecimal("6.000"));
            Cantilever borrada = new Cantilever();
            borrada.setId(3L);
            entity.setCantilevers(new ArrayList<>(List.of(editada, intacta, borrada)));

            ProfileDTO dto = dto();
            CantileverDTO conCambio = cantilever(1L);
            conCambio.setCwHeight(new BigDecimal("9.999"));
            CantileverDTO sinCambio = cantilever(2L);
            sinCambio.setCwHeight(new BigDecimal("6.000"));
            CantileverDTO nueva = cantilever(null);
            nueva.setCwHeight(new BigDecimal("7.777"));
            dto.setCantilevers(new ArrayList<>(List.of(conCambio, sinCambio, nueva)));

            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getCantilevers())
                    .extracting(c -> c.getId())
                    .as("la 3 se retira, la nueva entra sin id")
                    .containsExactly(1L, 2L, null);
            assertThat(editada.getCwHeight()).isEqualByComparingTo("9.999");
            assertThat(intacta.getCwHeight()).isEqualByComparingTo("6.000");
            assertThat(entity.getCantilevers())
                    .allSatisfy(c -> assertThat(c.getProfile()).isSameAs(entity));
        }

        @Test
        @DisplayName("un id que no pertenece a este perfil se ignora, no inserta una fila")
        void idAjenoSeIgnora() {
            // Aceptarlo crearia una mensula a partir de datos de otro perfil.
            Profile entity = new Profile();
            entity.setCantilevers(new ArrayList<>());

            ProfileDTO dto = dto();
            dto.setCantilevers(new ArrayList<>(List.of(cantilever(999L))));

            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getCantilevers()).isEmpty();
        }

        @Test
        @DisplayName("al dar de alta, los seccionadores anidados se ignoran: el perfil no crea ninguno")
        void altaIgnoraElSeccionador() {
            // El seccionador es el lado propietario del vinculo y se escribe por su recurso; desde el
            // perfil es solo de salida (README_API.md §4). Antes se creaba aqui, como copia.
            ProfileDTO dto = dto();
            DisconnectorDTO disconnector = new DisconnectorDTO();
            disconnector.setName("SECC-1");
            disconnector.setOnLoad(true);
            dto.setDisconnector(disconnector);
            dto.setDisconnectors(new ArrayList<>(List.of(disconnector)));

            Profile entity = mapper.toEntity(dto);

            assertThat(entity.getDisconnectors()).isEmpty();
        }

        @Test
        @DisplayName("un perfil sin seccionador se mapea sin intentar vincularlo")
        void sinSeccionador() {
            Profile entity = mapper.toEntity(dto());

            assertThat(entity.getDisconnectors()).isEmpty();
        }

        @Test
        @DisplayName("de entidad a DTO las mensulas viajan como lista de DTO")
        void mensulasHaciaElDto() {
            Cantilever cantilever = new Cantilever();
            cantilever.setId(1L);
            cantilever.setCwHeight(new BigDecimal("1.100"));

            Profile entity = new Profile();
            entity.setProfileId("P-001");
            entity.setCantilevers(new ArrayList<>(List.of(cantilever)));

            assertThat(mapper.toDTO(entity).getCantilevers())
                    .extracting(CantileverDTO::getId)
                    .containsExactly(1L);
        }

        @Test
        @DisplayName("de entidad a DTO el seccionador viaja anidado")
        void seccionadorHaciaElDto() {
            Disconnector disconnector = new Disconnector();
            disconnector.setId(1L);
            disconnector.setName("SECC-1");
            disconnector.setOnLoad(true);

            Profile entity = new Profile();
            entity.setProfileId("P-001");
            entity.addDisconnector(disconnector);

            ProfileDTO dto = mapper.toDTO(entity);
            assertThat(dto.getDisconnectors()).extracting(DisconnectorDTO::getName).containsExactly("SECC-1");
            assertThat(dto.getDisconnector()).isNotNull();
            assertThat(dto.getDisconnector().getName()).isEqualTo("SECC-1");
        }

        /** V29: un poste puede llevar varios. */
        @Test
        @DisplayName("dos seccionadores en el poste viajan los dos, por nombre, y el primero en disconnector")
        void dosSeccionadoresHaciaElDto() {
            Disconnector segundo = new Disconnector();
            segundo.setId(1L);
            segundo.setName("SECC-2");
            Disconnector primero = new Disconnector();
            primero.setId(2L);
            primero.setName("secc-1");

            Profile entity = new Profile();
            entity.setProfileId("P-001");
            entity.addDisconnector(segundo);
            entity.addDisconnector(primero);

            ProfileDTO dto = mapper.toDTO(entity);
            assertThat(dto.getDisconnectors()).extracting(DisconnectorDTO::getId).containsExactly(2L, 1L);
            assertThat(dto.getDisconnector().getId()).isEqualTo(2L);
        }

        @Test
        @DisplayName("sin seccionador, la lista va vacia y disconnector a null")
        void sinSeccionadorHaciaElDto() {
            Profile entity = new Profile();
            entity.setProfileId("P-001");

            ProfileDTO dto = mapper.toDTO(entity);
            assertThat(dto.getDisconnectors()).isEmpty();
            assertThat(dto.getDisconnector()).isNull();
        }

        @Test
        @DisplayName("una mensula que alguien guardo despues de leer el perfil es un conflicto")
        void mensulaDesactualizada() {
            Profile entity = new Profile();
            Cantilever existente = new Cantilever();
            existente.setId(1L);
            existente.setVersionNumber(4);
            existente.setCwHeight(new BigDecimal("5.500"));
            entity.setCantilevers(new ArrayList<>(List.of(existente)));

            ProfileDTO dto = dto();
            CantileverDTO leida = cantilever(1L);
            leida.setVersionNumber(3);
            leida.setCwHeight(new BigDecimal("9.999"));
            dto.setCantilevers(new ArrayList<>(List.of(leida)));

            assertThatThrownBy(() -> mapper.updateEntityFromDTO(dto, entity))
                    .isInstanceOf(ConcurrencyException.class);
            assertThat(existente.getCwHeight()).as("la mensula no se ha tocado").isEqualByComparingTo("5.500");
        }

        @Test
        @DisplayName("al modificar, otro seccionador anidado no se copia sobre el que cuelga, ni cuenta su version")
        void modificarIgnoraOtroSeccionador() {
            // Antes los datos de SECC-9 acababan en la fila de SECC-5, y una version vieja del
            // anidado impedia guardar el perfil aunque nadie quisiera cambiar el seccionador.
            Disconnector guardado = new Disconnector();
            guardado.setId(5L);
            guardado.setVersionNumber(2);
            guardado.setName("SECC-5");

            Profile entity = new Profile();
            entity.addDisconnector(guardado);

            DisconnectorDTO otro = new DisconnectorDTO();
            otro.setId(9L);
            otro.setVersionNumber(1);
            otro.setName("SECC-9");
            ProfileDTO dto = dto();
            dto.setDisconnector(otro);
            dto.setDisconnectors(new ArrayList<>(List.of(otro)));

            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getDisconnectors()).containsExactly(guardado);
            assertThat(guardado.getName()).isEqualTo("SECC-5");
            assertThat(guardado.getVersionNumber()).isEqualTo(2);
        }

        @Test
        @DisplayName("al modificar, un cuerpo sin seccionadores no los quita del perfil")
        void modificarConNullConservaElSeccionador() {
            // El vinculo esta en disconnector.profile_id: vaciar el lado inverso no lo cambiaba en la
            // base, pero la respuesta del PUT salia sin seccionador, como si se hubiese desvinculado.
            Disconnector guardado = new Disconnector();
            guardado.setId(5L);

            Profile entity = new Profile();
            entity.addDisconnector(guardado);

            ProfileDTO dto = dto();
            dto.setDisconnector(null);
            dto.setDisconnectors(new ArrayList<>());

            mapper.updateEntityFromDTO(dto, entity);

            assertThat(entity.getDisconnectors()).containsExactly(guardado);
        }
    }

    @Nested
    @DisplayName("Listas")
    class Listas {

        @Test
        @DisplayName("las conversiones de lista respetan el orden y el tamaño")
        void listas() {
            Profile primero = new Profile();
            primero.setProfileId("P-001");
            Profile segundo = new Profile();
            segundo.setProfileId("P-002");

            assertThat(mapper.toListDTO(List.of(primero, segundo)))
                    .extracting(ProfileDTO::getProfileId)
                    .containsExactly("P-001", "P-002");
        }

        @Test
        @DisplayName("una lista nula se mapea a nulo")
        void listaNula() {
            assertThat(mapper.toListDTO(null)).isNull();
            assertThat(mapper.toListEntity(null)).isNull();
        }
    }

    @Nested
    @DisplayName("Detalle: updateDTOFromEntity hereda las reglas de toDTO")
    class Detalle {

        @Test
        @DisplayName("el detalle de un perfil lleva el id de su via, como las listas")
        void viaComoIdEnElDetalle() {
            Track track = new Track();
            track.setId(3L);
            Profile entity = new Profile();
            entity.setId(7L);
            entity.setProfileId("P-007");
            entity.setTrack(track);

            ProfileDTO dto = new ProfileDTO();
            mapper.updateDTOFromEntity(entity, dto);

            assertThat(dto.getId()).isEqualTo(7L);
            assertThat(dto.getProfileId()).isEqualTo("P-007");
            assertThat(dto.getTrackId()).isEqualTo(3L);
        }

        @Test
        @DisplayName("el seccionador anidado de un DTO ya construido sale con su estacion y su perfil legible")
        void seccionadorAnidadoEnElDetalle() {
            // Como llega en un PUT: el DTO ya trae un seccionador, y MapStruct lo vuelca con
            // updateDTOFromEntity del mapper hijo, no con toDTO.
            Station station = new Station();
            station.setId(12L);
            Profile entity = new Profile();
            entity.setId(7L);
            entity.setProfileId("P-007");
            entity.setKp(new BigDecimal("12.345"));
            Disconnector disconnector = new Disconnector();
            disconnector.setId(40L);
            disconnector.setName("SEC-40");
            disconnector.setStation(station);
            entity.addDisconnector(disconnector);

            ProfileDTO dto = new ProfileDTO();
            dto.setDisconnector(new DisconnectorDTO());
            mapper.updateDTOFromEntity(entity, dto);

            assertThat(dto.getDisconnector().getId()).isEqualTo(40L);
            assertThat(dto.getDisconnector().getStationId()).isEqualTo(12L);
            assertThat(dto.getDisconnector().getProfileId()).isEqualTo(7L);
            assertThat(dto.getDisconnector().getProfileCode()).isEqualTo("P-007");
            assertThat(dto.getDisconnector().getProfileKp()).isEqualTo("12.345");
        }
    }
}
