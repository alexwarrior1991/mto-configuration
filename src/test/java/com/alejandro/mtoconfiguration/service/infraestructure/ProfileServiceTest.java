package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.business.infrastructure.ProfileBusiness;
import com.alejandro.mtoconfiguration.core.exception.NotFoundException;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.mapper.infraestructure.ProfileMapper;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileSheetDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter.ProfileFilter;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileCriteriaSearchRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.ProfileRepository;
import com.alejandro.mtoconfiguration.validator.infrastructure.ProfileValidator;
import com.querydsl.core.types.Predicate;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Metodos propios de {@link ProfileService}: los que no hereda de la base y por tanto nadie mas
 * cubre.
 *
 * <p>Son tres cosas distintas y las tres se rompen en silencio: como se traducen los filtros
 * funcionales a un predicado de QueryDSL, que consulta de keyset se elige segun venga o no cursor,
 * y que el recorrido por ventanas desacople cada entidad del contexto de persistencia. Un fallo en
 * la primera devuelve resultados de mas; en la segunda, resultados repetidos; en la tercera, un
 * {@code OutOfMemoryError} al exportar una via larga.</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileServiceTest {

    @Mock
    private ProfileRepository repository;
    @Mock
    private ProfileMapper mapper;
    @Mock
    private ProfileValidator validator;
    @Mock
    private ProfileBusiness business;
    @Mock
    private ProfileCriteriaSearchRepository criteriaSearchRepository;
    @Mock
    private EntityManager entityManager;

    private ProfileService service;

    @BeforeEach
    void setUp() {
        service = new ProfileService(repository, mapper, validator, business, criteriaSearchRepository);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
    }

    private static ProfileFilter filter(String profileId, Long trackId, String searchText) {
        return new ProfileFilter(profileId, null, trackId, null, null,
                null, null, null, null, null, null, null, null, searchText, null);
    }

    private static Profile profile(Long id, String kp) {
        Profile profile = new Profile();
        profile.setId(id);
        profile.setKp(new BigDecimal(kp));
        return profile;
    }

    private Predicate capturedPredicate() {
        ArgumentCaptor<Predicate> captor = ArgumentCaptor.forClass(Predicate.class);
        verify(repository).findAll(captor.capture(), any(Pageable.class));
        return captor.getValue();
    }

    @Nested
    @DisplayName("Filtros funcionales")
    class Filtros {

        @BeforeEach
        void stubRepository() {
            when(repository.findAll(any(Predicate.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of()));
        }

        @Test
        @DisplayName("un filtro con valor se traduce a una condicion sobre su columna")
        void filtroConValor() {
            service.getProfiles(PageRequest.of(0, 20), filter("P-1", 3L, null));

            assertThat(capturedPredicate().toString())
                    .contains("profileId")
                    .contains("track.id = 3");
        }

        @Test
        @DisplayName("el paquete filtra por el id del paquete de la via del perfil")
        void filtroPorPaquete() {
            service.getProfiles(PageRequest.of(0, 20), new ProfileFilter(null, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, 6L));

            assertThat(capturedPredicate().toString()).contains("track.executionPackage.id = 6");
        }

        @Test
        @DisplayName("los campos vacios del filtro no añaden condiciones")
        void filtroVacio() {
            // ProfileFilter normaliza los nulos a cadena vacia en su constructor, asi que sin este
            // descarte una peticion sin filtros generaria un LIKE '%%' por cada campo de texto.
            service.getProfiles(PageRequest.of(0, 20), filter(null, null, null));

            assertThat(((com.querydsl.core.BooleanBuilder) capturedPredicate()).hasValue())
                    .as("un filtro entero en blanco no debe generar ninguna condicion")
                    .isFalse();
        }

        @Test
        @DisplayName("el texto libre busca en el perfil, la via y la estacion a la vez")
        void busquedaLibre() {
            service.getProfiles(PageRequest.of(0, 20), filter(null, null, "torre"));

            String predicate = capturedPredicate().toString();
            assertThat(predicate).contains("profileId");
            assertThat(predicate).contains("track.name");
            // Desde V17 la estacion cuelga de una coleccion: el predicado salta por any().
            assertThat(predicate).contains("track.stations");
            assertThat(predicate).contains("||");
        }

        @Test
        @DisplayName("el texto libre se combina con el resto de filtros, no los sustituye")
        void busquedaLibreConFiltros() {
            service.getProfiles(PageRequest.of(0, 20), filter(null, 3L, "torre"));

            String predicate = capturedPredicate().toString();
            assertThat(predicate).contains("track.id = 3");
            assertThat(predicate).contains("&&");
        }

        @Test
        @DisplayName("el resultado se mapea a DTO manteniendo la paginacion")
        void resultadoMapeado() {
            when(repository.findAll(any(Predicate.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(profile(1L, "10"))));
            when(mapper.toDTO(any(Profile.class))).thenReturn(new ProfileDTO());

            assertThat(service.getProfiles(PageRequest.of(0, 20), filter(null, null, null)).getContent())
                    .hasSize(1);
        }
    }

    @Nested
    @DisplayName("Orden de la lista")
    class Orden {

        private Pageable capturedPageable() {
            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            verify(repository).findAll(any(Predicate.class), captor.capture());
            return captor.getValue();
        }

        @BeforeEach
        void stubRepository() {
            when(repository.findAll(any(Predicate.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of()));
        }

        @Test
        @DisplayName("sin orden pedido, la lista sale en el orden fisico de cada via, no en el de la base")
        void sinOrdenElFisico() {
            service.getProfiles(PageRequest.of(2, 50), filter(null, 3L, null));

            Pageable pageable = capturedPageable();
            assertThat(pageable.getPageNumber()).isEqualTo(2);
            assertThat(pageable.getPageSize()).isEqualTo(50);
            assertThat(pageable.getSort()).isEqualTo(Sort.by("track.id", "orderInTrack", "kp", "id"));
        }

        @Test
        @DisplayName("con un orden pedido, el fisico desempata detras, sin repetir la columna pedida")
        void conOrdenElFisicoDesempata() {
            service.getProfiles(PageRequest.of(0, 20, Sort.by(Sort.Order.desc("kp"))), filter(null, null, null));

            assertThat(capturedPageable().getSort()).isEqualTo(Sort.by(
                    Sort.Order.desc("kp"), Sort.Order.asc("track.id"), Sort.Order.asc("orderInTrack"),
                    Sort.Order.asc("id")));
        }

        @Test
        @DisplayName("una lista sin paginar conserva el orden")
        void sinPaginar() {
            assertThat(ProfileService.inPhysicalOrder(Pageable.unpaged()).getSort())
                    .isEqualTo(Sort.by("track.id", "orderInTrack", "kp", "id"));
            assertThat(ProfileService.inPhysicalOrder(Pageable.unpaged()).isPaged()).isFalse();
        }
    }

    @Nested
    @DisplayName("Ficha de un perfil")
    class Ficha {

        private record Row(Long id, String profileId, BigDecimal kp) implements ProfileRepository.ProfileInTrack {
            @Override
            public Long getId() {
                return id;
            }

            @Override
            public String getProfileId() {
                return profileId;
            }

            @Override
            public BigDecimal getKp() {
                return kp;
            }
        }

        private final List<ProfileRepository.ProfileInTrack> via = List.of(
                new Row(11L, "17-1.20", new BigDecimal("17858.000")),
                new Row(12L, "17-1.21", new BigDecimal("17900.500")),
                new Row(13L, "17-1.22", null));

        /** El perfil {@code id}, en la via {@code trackId}, tal como lo dejaria el mapper. */
        private void stubProfile(Long id, Long trackId) {
            Profile entity = profile(id, "1");
            when(repository.getReferenceById(id)).thenReturn(entity);
            doAnswer(invocation -> {
                ProfileDTO dto = invocation.getArgument(1);
                dto.setId(id);
                dto.setTrackId(trackId);
                return null;
            }).when(mapper).updateDTOFromEntity(any(Profile.class), any(ProfileDTO.class));
        }

        @Test
        @DisplayName("un perfil de en medio dice su puesto y su anterior y su siguiente")
        void enMedio() {
            stubProfile(12L, 3L);
            when(repository.findSequenceOfTrack(3L)).thenReturn(via);

            ProfileSheetDTO sheet = service.getSheet(12L);

            assertThat(sheet.profile().getId()).isEqualTo(12L);
            assertThat(sheet.position()).isEqualTo(2);
            assertThat(sheet.count()).isEqualTo(3);
            assertThat(sheet.previous()).isEqualTo(new ProfileSheetDTO.Neighbour(11L, "17-1.20", "17858.000"));
            assertThat(sheet.next()).isEqualTo(new ProfileSheetDTO.Neighbour(13L, "17-1.22", null));
        }

        @Test
        @DisplayName("el primero no tiene anterior y el ultimo no tiene siguiente")
        void extremos() {
            when(repository.findSequenceOfTrack(3L)).thenReturn(via);

            stubProfile(11L, 3L);
            ProfileSheetDTO primero = service.getSheet(11L);
            assertThat(primero.position()).isEqualTo(1);
            assertThat(primero.previous()).isNull();
            assertThat(primero.next().id()).isEqualTo(12L);

            stubProfile(13L, 3L);
            ProfileSheetDTO ultimo = service.getSheet(13L);
            assertThat(ultimo.position()).isEqualTo(3);
            assertThat(ultimo.previous().id()).isEqualTo(12L);
            assertThat(ultimo.next()).isNull();
        }

        @Test
        @DisplayName("un perfil sin via es el unico de su lista, sin consultar ninguna")
        void sinVia() {
            stubProfile(12L, null);

            ProfileSheetDTO sheet = service.getSheet(12L);

            assertThat(sheet.position()).isEqualTo(1);
            assertThat(sheet.count()).isEqualTo(1);
            assertThat(sheet.previous()).isNull();
            assertThat(sheet.next()).isNull();
            verify(repository, never()).findSequenceOfTrack(any());
        }

        @Test
        @DisplayName("un perfil que ya no esta en su via (borrado entre las dos lecturas) es un 404")
        void yaNoEsta() {
            stubProfile(99L, 3L);
            when(repository.findSequenceOfTrack(3L)).thenReturn(via);

            assertThatThrownBy(() -> service.getSheet(99L)).isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    @DisplayName("Ventanas por keyset")
    class Keyset {

        @Test
        @DisplayName("sin cursor se lee desde el principio de la via")
        void primeraVentana() {
            when(repository.findByTrackIdOrderByKpAscIdAsc(any(), any())).thenReturn(List.of(profile(1L, "0")));

            service.getProfilesByKeyset(3L, null, null, 50);

            verify(repository).findByTrackIdOrderByKpAscIdAsc(3L, PageRequest.of(0, 50));
            verify(repository, never()).findNextPage(any(), any(), any(), any());
        }

        @Test
        @DisplayName("un cursor incompleto tambien se trata como primera ventana")
        void cursorIncompleto() {
            // Con solo uno de los dos valores el keyset no es estable: repetiria o saltaria filas
            // en cuanto dos perfiles compartan KP.
            when(repository.findByTrackIdOrderByKpAscIdAsc(any(), any())).thenReturn(List.of());

            service.getProfilesByKeyset(3L, new BigDecimal("10"), null, 50);
            service.getProfilesByKeyset(3L, null, 7L, 50);

            verify(repository, times(2)).findByTrackIdOrderByKpAscIdAsc(any(), any());
            verify(repository, never()).findNextPage(any(), any(), any(), any());
        }

        @Test
        @DisplayName("con cursor completo se salta directamente al punto pedido")
        void siguienteVentana() {
            when(repository.findNextPage(any(), any(), any(), any())).thenReturn(List.of());

            service.getProfilesByKeyset(3L, new BigDecimal("12.5"), 7L, 25);

            verify(repository).findNextPage(3L, new BigDecimal("12.5"), 7L, PageRequest.of(0, 25));
            verify(repository, never()).findByTrackIdOrderByKpAscIdAsc(any(), any());
        }

        @Test
        @DisplayName("el rango de KP delega en la consulta con indice compuesto")
        void rangoDeKp() {
            when(repository.findByKpRange(any(), any(), any())).thenReturn(List.of(profile(1L, "5")));
            when(mapper.toDTO(any(Profile.class))).thenReturn(new ProfileDTO());

            assertThat(service.getProfilesByKpRange(3L, new BigDecimal("1"), new BigDecimal("9"))).hasSize(1);

            verify(repository).findByKpRange(3L, new BigDecimal("1"), new BigDecimal("9"));
        }
    }

    @Nested
    @DisplayName("Recorrido por ventanas")
    class Recorrido {

        @Test
        @DisplayName("recorre todas las ventanas encadenando el cursor de la anterior")
        void recorridoCompleto() {
            Profile first = profile(1L, "1");
            Profile second = profile(2L, "2");
            Profile third = profile(3L, "3");

            when(repository.findByTrackIdOrderByKpAscIdAscGraph(any(), any())).thenReturn(List.of(first, second));
            when(repository.findNextPageGraph(3L, second.getKp(), 2L, PageRequest.of(0, 500)))
                    .thenReturn(List.of(third));
            when(repository.findNextPageGraph(3L, third.getKp(), 3L, PageRequest.of(0, 500)))
                    .thenReturn(List.of());

            List<Profile> visited = new ArrayList<>();
            service.processProfilesByTrack(3L, visited::add);

            assertThat(visited).containsExactly(first, second, third);
        }

        @Test
        @DisplayName("cada perfil se desacopla del contexto tras procesarlo")
        void detachPorPerfil() {
            // Sin el detach el contexto de persistencia se queda con la via entera: es justo lo que
            // este recorrido existe para evitar.
            Profile first = profile(1L, "1");
            when(repository.findByTrackIdOrderByKpAscIdAscGraph(any(), any())).thenReturn(List.of(first));
            when(repository.findNextPageGraph(any(), any(), any(), any())).thenReturn(List.of());

            service.processProfilesByTrack(3L, p -> {
            });

            verify(entityManager).detach(first);
        }

        @Test
        @DisplayName("una via sin perfiles no procesa nada")
        void viaVacia() {
            when(repository.findByTrackIdOrderByKpAscIdAscGraph(any(), any())).thenReturn(List.of());

            List<Profile> visited = new ArrayList<>();
            service.processProfilesByTrack(3L, visited::add);

            assertThat(visited).isEmpty();
            verify(entityManager, never()).detach(any());
        }
    }

    @Nested
    @DisplayName("Parametros de busqueda")
    class ParametrosDeBusqueda {

        @Test
        @DisplayName("los parametros de busqueda son inmutables")
        void parametrosInmutables() {
            // searchParams() viaja hasta el predicado de criteria; devolverlo mutable dejaria que
            // un repositorio se colase datos de permisos de otra peticion.
            Object params = ReflectionTestUtils.invokeMethod(service, "searchParams");

            assertThat(params).isInstanceOf(java.util.Map.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> ((java.util.Map<String, Object>) params).put("roles", List.of("ADMIN")))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }
}
