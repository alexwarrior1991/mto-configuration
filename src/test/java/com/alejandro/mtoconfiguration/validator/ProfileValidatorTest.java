package com.alejandro.mtoconfiguration.validator;

import com.alejandro.mtoconfiguration.model.commons.Alert;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.CantileverDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.DisconnectorDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.ProfileDTO;
import com.alejandro.mtoconfiguration.validator.commons.ErrorCodes;
import com.alejandro.mtoconfiguration.validator.infrastructure.CantileverValidator;
import com.alejandro.mtoconfiguration.validator.infrastructure.ProfileValidator;
import com.alejandro.mtoconfiguration.validator.infrastructure.SteadyArmValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static com.alejandro.mtoconfiguration.validator.AlertAssert.assertError;
import static com.alejandro.mtoconfiguration.validator.AlertAssert.assertNoError;
import static com.alejandro.mtoconfiguration.validator.AlertAssert.assertNoErrors;
import static com.alejandro.mtoconfiguration.validator.AlertAssert.paths;
import static org.assertj.core.api.Assertions.assertThat;

class ProfileValidatorTest {

    private final ProfileValidator validator = new ProfileValidator(
            new CantileverValidator(new SteadyArmValidator()));

    @Test
    void aceptaUnPerfilValido() {
        assertNoErrors(validator.validateBeforeSave(ValidDtos.rootProfile()));
    }

    @Test
    @DisplayName("los seccionadores anidados no se validan: al escribir un perfil se ignoran")
    void elSeccionadorAnidadoNoSeValida() {
        // Son solo de salida (README_API.md §4): validarlos haria fallar el perfil por un dato que
        // no se va a escribir.
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setDisconnector(new DisconnectorDTO());
        dto.setDisconnectors(new java.util.ArrayList<>(List.of(new DisconnectorDTO(), new DisconnectorDTO())));

        assertNoErrors(validator.validateBeforeSave(dto));
    }

    @Test
    void exigeLosCamposPropios() {
        List<Alert> alerts = validator.validateBeforeSave(new ProfileDTO());

        assertError(alerts, ErrorCodes.VALIDATION_REQUIRED_FIELD, "profileId");
        assertError(alerts, ErrorCodes.VALIDATION_REQUIRED_FIELD, "kp");
        assertError(alerts, ErrorCodes.VALIDATION_REQUIRED_FIELD, "profileStatus");
        assertError(alerts, ErrorCodes.VALIDATION_REQUIRED_FIELD, "trackId");
    }

    @ParameterizedTest
    @ValueSource(strings = {"no soy un numero", "12,5", "1.2.3", "+5", "--5", "- 5", "12abc", "1e5"})
    @DisplayName("el kp viaja como texto pero la columna es NUMERIC: un número con punto decimal")
    void rechazaKpNoNumerico(String kp) {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setKp(kp);

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_INVALID_FORMAT, "kp");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.000", "12345.678", "999999999.999", "007.5", "-77.960", "-999999999.999"})
    @DisplayName("el kp admite signo: un poste de antes del origen de la kilometración va en negativo")
    void aceptaKpNumerico(String kp) {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setKp(kp);

        assertNoErrors(validator.validateBeforeSave(dto));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1234567890", "1.2345", "-1234567890"})
    @DisplayName("el kp respeta NUMERIC(12,3): 9 enteros y 3 decimales")
    void rechazaKpConPrecisionExcesiva(String kp) {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setKp(kp);

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_OUT_OF_RANGE, "kp");
    }

    @Test
    @DisplayName("los cuatro campos tecnicos son opcionales: un perfil sin ellos sigue siendo valido")
    void aceptaUnPerfilSinCamposTecnicos() {
        ProfileDTO dto = ValidDtos.rootProfile();

        assertNoError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_REQUIRED_FIELD, "span");
        assertNoError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_REQUIRED_FIELD, "heightCantileverSupport");
        assertNoError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_REQUIRED_FIELD, "poleGaugeLocation");
        assertNoError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_REQUIRED_FIELD, "railPoleDistance");
    }

    @Test
    @DisplayName("los campos tecnicos aceptan los valores que trae el origen")
    void aceptaLosCamposTecnicosDelOrigen() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setSpan(new BigDecimal("77.200"));
        dto.setHeightCantileverSupport(new BigDecimal("7400"));
        dto.setPoleGaugeLocation(new BigDecimal("5343"));
        dto.setRailPoleDistance(new BigDecimal("-6290"));

        assertNoErrors(validator.validateBeforeSave(dto));
    }

    @Test
    @DisplayName("el vano no puede ser negativo: en el origen hay algun caso y es un dato erroneo")
    void rechazaVanoNegativo() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setSpan(new BigDecimal("-15.000"));

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_OUT_OF_RANGE, "span");
    }

    @Test
    @DisplayName("el vano respeta NUMERIC(6,3): 3 enteros y 3 decimales")
    void rechazaVanoConPrecisionExcesiva() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setSpan(new BigDecimal("1000.000"));

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_OUT_OF_RANGE, "span");
    }

    @Test
    @DisplayName("los tres campos en milimetros no admiten decimales: la columna es NUMERIC(6,0)")
    void rechazaMilimetrosConDecimales() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setPoleGaugeLocation(new BigDecimal("1475.5"));

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_OUT_OF_RANGE, "poleGaugeLocation");
    }

    @Test
    @DisplayName("la distancia carril-poste es la unica con signo: marca el lado de la via")
    void aceptaDistanciaCarrilPosteNegativa() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setRailPoleDistance(new BigDecimal("-4960"));

        assertNoError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_OUT_OF_RANGE, "railPoleDistance");
    }

    @Test
    @DisplayName("la altura del soporte de mensula si exige signo positivo")
    void rechazaAlturaSoporteNegativa() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setHeightCantileverSupport(new BigDecimal("-200"));

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_OUT_OF_RANGE, "heightCantileverSupport");
    }

    @Nested
    @DisplayName("Las coordenadas (V36): las reglas y los errores del punto de acceso a la via")
    class Coordenadas {

        @Test
        @DisplayName("son opcionales: un perfil sin ellas es valido, y con las dos tambien")
        void opcionales() {
            assertNoErrors(validate(dto -> {
                dto.setLatitude(null);
                dto.setLongitude(null);
            }));
            assertNoErrors(validate(dto -> {
                dto.setLatitude(new BigDecimal("41.158144"));
                dto.setLongitude(new BigDecimal("-8.629245"));
            }));
        }

        @Test
        @DisplayName("van juntas: la que falta se señala como obligatoria")
        void vanJuntas() {
            List<Alert> sinLongitud = validate(dto -> dto.setLatitude(new BigDecimal("41.158144")));
            assertError(sinLongitud, ErrorCodes.VALIDATION_REQUIRED_FIELD, "longitude");
            assertNoError(sinLongitud, ErrorCodes.VALIDATION_REQUIRED_FIELD, "latitude");

            List<Alert> sinLatitud = validate(dto -> dto.setLongitude(new BigDecimal("-8.629245")));
            assertError(sinLatitud, ErrorCodes.VALIDATION_REQUIRED_FIELD, "latitude");
            assertNoError(sinLatitud, ErrorCodes.VALIDATION_REQUIRED_FIELD, "longitude");
        }

        @Test
        @DisplayName("cada una dentro de su rango")
        void rango() {
            assertError(validate(dto -> situado(dto, "90.000001", "-8.629245")),
                    ErrorCodes.VALIDATION_OUT_OF_RANGE, "latitude");
            assertError(validate(dto -> situado(dto, "-90.5", "-8.629245")),
                    ErrorCodes.VALIDATION_OUT_OF_RANGE, "latitude");
            assertError(validate(dto -> situado(dto, "41.158144", "180.000001")),
                    ErrorCodes.VALIDATION_OUT_OF_RANGE, "longitude");
            assertError(validate(dto -> situado(dto, "41.158144", "-180.000001")),
                    ErrorCodes.VALIDATION_OUT_OF_RANGE, "longitude");
            assertNoErrors(validate(dto -> situado(dto, "-90", "180")));
            assertNoErrors(validate(dto -> situado(dto, "90", "-180")));
        }

        @Test
        @DisplayName("con seis decimales como mucho: no se redondean a escondidas")
        void seisDecimales() {
            assertError(validate(dto -> situado(dto, "41.1581441", "-8.629245")),
                    ErrorCodes.VALIDATION_OUT_OF_RANGE, "latitude");
            assertError(validate(dto -> situado(dto, "41.158144", "-8.6292451")),
                    ErrorCodes.VALIDATION_OUT_OF_RANGE, "longitude");
        }

        private static void situado(ProfileDTO dto, String latitude, String longitude) {
            dto.setLatitude(new BigDecimal(latitude));
            dto.setLongitude(new BigDecimal(longitude));
        }

        private List<Alert> validate(java.util.function.Consumer<ProfileDTO> change) {
            ProfileDTO dto = ValidDtos.rootProfile();
            change.accept(dto);
            return validator.validateBeforeSave(dto);
        }
    }

    @Test
    @DisplayName("un perfil admite como mucho 3 cantilevers, igual que la entidad")
    void rechazaMasDeTresCantilevers() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setCantilevers(ValidDtos.listOf(
                ValidDtos.newCantilever(), ValidDtos.newCantilever(),
                ValidDtos.newCantilever(), ValidDtos.newCantilever()));

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_OUT_OF_RANGE, "cantilevers");
    }

    @Test
    void aceptaHastaTresCantilevers() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setCantilevers(ValidDtos.listOf(
                ValidDtos.newCantilever(), ValidDtos.newCantilever(), ValidDtos.newCantilever()));

        assertNoErrors(validator.validateBeforeSave(dto));
    }

    @Test
    @DisplayName("los errores de los hijos llegan con su índice y su ruta completa")
    void propagaLosErroresDeLosCantileversConSuRuta() {
        CantileverDTO malo = ValidDtos.newCantilever();
        malo.setCantileverType(null);   // armAngle ya no vale: es opcional desde V12

        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setCantilevers(ValidDtos.listOf(ValidDtos.newCantilever(), malo));

        assertError(validator.validateBeforeSave(dto), ErrorCodes.VALIDATION_REQUIRED_FIELD,
                "cantilevers[1].cantileverType");
    }

    @Test
    @DisplayName("un cantilever nuevo dentro del perfil no necesita profileId")
    void noExigeProfileIdEnLosCantileversAnidados() {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setCantilevers(ValidDtos.listOf(ValidDtos.newCantilever()));

        assertNoErrors(validator.validateBeforeSave(dto));
    }

    // --- Lotes ---

    @Test
    void rechazaUnLoteVacio() {
        assertError(validator.validateBeforeBulkSave(List.of()), ErrorCodes.VALIDATION_REQUIRED_FIELD, "profile");
        assertError(validator.validateBeforeBulkSave(null), ErrorCodes.VALIDATION_REQUIRED_FIELD, "profile");
    }

    @Test
    void aceptaUnLoteValido() {
        assertNoErrors(validator.validateBeforeBulkSave(
                ValidDtos.listOf(perfilConId("P-1", null), perfilConId("P-2", null))));
    }

    @Test
    @DisplayName("el alta en lote también detecta profileId repetidos: antes solo lo hacía el update")
    void detectaProfileIdRepetidosEnAlta() {
        List<Alert> alerts = validator.validateBeforeBulkSave(
                ValidDtos.listOf(perfilConId("P-1", null), perfilConId("P-1", null)));

        assertError(alerts, ErrorCodes.DUPLICATED_RESOURCE, "[0].profileId");
        assertError(alerts, ErrorCodes.DUPLICATED_RESOURCE, "[1].profileId");
    }

    @Test
    @DisplayName("el profileId se compara normalizado: espacios y mayúsculas no crean un duplicado nuevo")
    void normalizaElProfileIdAlComparar() {
        List<Alert> alerts = validator.validateBeforeBulkSave(
                ValidDtos.listOf(perfilConId("p-1", null), perfilConId("  P-1  ", null)));

        assertThat(paths(alerts, ErrorCodes.DUPLICATED_RESOURCE)).hasSize(2);
    }

    @Test
    void detectaIdsRepetidosEnActualizacion() {
        List<Alert> alerts = validator.validateBeforeBulkUpdate(
                ValidDtos.listOf(perfilConId("P-1", 1L), perfilConId("P-2", 1L)));

        assertError(alerts, ErrorCodes.DUPLICATED_RESOURCE, "[0].id");
        assertError(alerts, ErrorCodes.DUPLICATED_RESOURCE, "[1].id");
    }

    @Test
    @DisplayName("los errores por elemento del lote llevan el índice del elemento")
    void indexaLosErroresDelLote() {
        ProfileDTO malo = ValidDtos.rootProfile();
        malo.setProfileId(null);

        List<Alert> alerts = validator.validateBeforeBulkSave(
                ValidDtos.listOf(ValidDtos.rootProfile(), malo));

        assertError(alerts, ErrorCodes.VALIDATION_REQUIRED_FIELD, "[1].profileId");
        assertNoError(alerts, ErrorCodes.VALIDATION_REQUIRED_FIELD, "[0].profileId");
    }

    @Test
    void elLoteDeActualizacionExigeElId() {
        List<Alert> alerts = validator.validateBeforeBulkUpdate(ValidDtos.listOf(ValidDtos.rootProfile()));

        assertError(alerts, ErrorCodes.VALIDATION_REQUIRED_FIELD, "[0].id");
    }

    private static ProfileDTO perfilConId(String profileId, Long id) {
        ProfileDTO dto = ValidDtos.rootProfile();
        dto.setProfileId(profileId);
        dto.setId(id);
        return dto;
    }
}
