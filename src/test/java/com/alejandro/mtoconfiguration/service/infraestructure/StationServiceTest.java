package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.business.infrastructure.StationBusiness;
import com.alejandro.mtoconfiguration.mapper.infraestructure.StationMapper;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter.StationFilter;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.StationCriteriaSearchRepository;
import com.alejandro.mtoconfiguration.repository.jpa.infrastructure.StationRepository;
import com.alejandro.mtoconfiguration.service.commons.MasterDataService;
import com.alejandro.mtoconfiguration.utils.InfrastructureUtils;
import com.alejandro.mtoconfiguration.validator.infrastructure.StationValidator;
import com.querydsl.core.types.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Los filtros de la lista de estaciones ({@code POST /stations/filter}), como predicado de QueryDSL.
 *
 * <p>El paquete se elegía por su nombre con «contiene», así que el EP1 traía también las del EP11, el
 * EP14 y el EP15: {@code executionPackageId} filtra por el id, y solo si viene. Y la búsqueda general
 * mira también el nombre completo ({@code V34}), que es el que enseñan las listas.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StationServiceTest {

    @Mock
    private StationRepository repository;
    @Mock
    private StationMapper mapper;
    @Mock
    private StationValidator validator;
    @Mock
    private StationBusiness business;
    @Mock
    private StationCriteriaSearchRepository criteriaSearchRepository;
    @Mock
    private MasterDataService masterDataService;
    @Mock
    private InfrastructureUtils infrastructureUtils;
    @Captor
    private ArgumentCaptor<Predicate> predicate;

    private StationService service;

    @BeforeEach
    void setUp() {
        service = new StationService(repository, mapper, validator, business, criteriaSearchRepository,
                masterDataService, infrastructureUtils);
        when(repository.findAll(any(Predicate.class), any(Pageable.class))).thenReturn(Page.empty());
        when(mapper.mapToSummaryDTOs(any())).thenReturn(Page.empty());
    }

    /** Pide la lista con el filtro y devuelve, como texto, el predicado que llega al repositorio. */
    private String listWith(StationFilter filter) {
        service.getStations(PageRequest.of(0, 20), filter);
        verify(repository).findAll(predicate.capture(), any(Pageable.class));
        return String.valueOf(predicate.getValue());
    }

    @Test
    @DisplayName("el paquete por su id filtra por ese paquete y nada más")
    void elPaquetePorSuId() {
        assertThat(listWith(new StationFilter(null, null, null, null, 1L)))
                .isEqualTo("station.executionPackage.id = 1");
    }

    @Test
    @DisplayName("sin el id del paquete no se filtra por él")
    void sinPaqueteNoFiltra() {
        assertThat(listWith(new StationFilter(null, null, null, null, null)))
                .doesNotContain("executionPackage");
    }

    @Test
    @DisplayName("la búsqueda general mira también el nombre completo")
    void laBusquedaMiraElNombreCompleto() {
        assertThat(listWith(new StationFilter(null, null, null, "Modi'n", null)))
                .contains("station.name", "station.fullName", "station.executionPackage.name");
    }

    @Test
    @DisplayName("el paquete y la búsqueda se combinan con AND")
    void paqueteYBusqueda() {
        String texto = listWith(new StationFilter(null, null, null, "Modi'n", 6L));

        assertThat(texto).startsWith("station.executionPackage.id = 6 && ");
        assertThat(texto).contains("station.fullName");
    }
}
