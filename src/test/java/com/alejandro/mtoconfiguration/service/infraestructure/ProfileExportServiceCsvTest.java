package com.alejandro.mtoconfiguration.service.infraestructure;

import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.entity.lov.Foundation;
import com.alejandro.mtoconfiguration.entity.lov.PoleType;
import com.alejandro.mtoconfiguration.entity.lov.Portal;
import com.alejandro.mtoconfiguration.entity.lov.ProfileStatus;
import com.alejandro.mtoconfiguration.entity.lov.Sectioning;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.jobs.ProfileExportFormatResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

/**
 * Escritura del CSV. Lo que se fija es el contenido —cabecera incluida—, que el directorio se cree
 * si no existe y que el progreso avance fila a fila, que es lo que alimenta el estado del trabajo.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileExportServiceCsvTest {

    @Mock
    private IProfileService profileService;

    @TempDir
    Path tempDir;

    private ProfileExportService service() {
        return new ProfileExportService(profileService);
    }

    private Profile profile(String id, String kp) {
        Profile profile = new Profile();
        profile.setProfileId(id);
        profile.setKp(new BigDecimal(kp));
        return profile;
    }

    @SuppressWarnings("unchecked")
    private void streamProfiles(List<Profile> profiles) {
        doAnswer(invocation -> {
            Consumer<Profile> consumer = invocation.getArgument(1);
            profiles.forEach(consumer);
            return null;
        }).when(profileService).processProfilesByTrack(eq(1L), any());
    }

    @Test
    @DisplayName("escribe cabecera, filas y crea el directorio que falte")
    void escribeCabeceraYFilas() throws Exception {
        streamProfiles(List.of(profile("P-1", "10.5"), profile("P-2", "11.5")));

        // El directorio no existe: en el arranque de un entorno nuevo nunca existe, y sin
        // createDirectories la exportacion fallaba con un NoSuchFileException poco explicativo.
        Path target = tempDir.resolve("nested").resolve("out.csv");
        ProfileExportService service = service();

        long rows = service.writeCsv(1L, target, service.getBasicMapper(),
                service.resolveHeader("basic"), null);

        assertThat(rows).isEqualTo(2);
        assertThat(target).exists();
        assertThat(Files.readAllLines(target, StandardCharsets.UTF_8))
                .containsExactly("profileId;kp;track", "P-1;10.5;N/A", "P-2;11.5;N/A");
    }

    @Test
    @DisplayName("avisa del progreso una vez por fila")
    void avisaDelProgreso() {
        streamProfiles(List.of(profile("P-1", "1"), profile("P-2", "2"), profile("P-3", "3")));

        AtomicInteger rows = new AtomicInteger();
        ProfileExportService service = service();

        service.writeCsv(1L, tempDir.resolve("out.csv"), service.getBasicMapper(), null,
                profile -> rows.incrementAndGet());

        assertThat(rows.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("sin cabecera cuando no se pide")
    void sinCabeceraSiNoSePide() throws Exception {
        streamProfiles(List.of(profile("P-1", "1")));
        ProfileExportService service = service();

        service.writeCsv(1L, tempDir.resolve("out.csv"), service.getBasicMapper(), null, null);

        assertThat(Files.readAllLines(tempDir.resolve("out.csv"))).containsExactly("P-1;1;N/A");
    }

    @Test
    @DisplayName("un fallo de escritura sale como UncheckedIOException, no como RuntimeException")
    void falloDeEscritura() {
        streamProfiles(List.of(profile("P-1", "1")));
        ProfileExportService service = service();

        // Envolverlo en RuntimeException borraba de que clase de fallo se trataba y obligaba a
        // mirar la causa para distinguir un disco lleno de un error de negocio.
        assertThatThrownBy(() -> service.writeCsv(1L, tempDir.resolve("out.csv"),
                p -> { throw new UncheckedIOException(new java.io.IOException("disco lleno")); }, null, null))
                .isInstanceOf(UncheckedIOException.class);
    }

    @Test
    @DisplayName("resuelve mapper, cabecera y nombre canonico por formato")
    void resuelveFormatos() {
        ProfileExportService service = service();

        assertThat(service.resolveHeader("technical")).isEqualTo("profileId;kp;foundation;poleType");
        assertThat(service.resolveHeader("default")).startsWith("id;profileId;kp;track");
        assertThat(service.resolveHeader("basic")).isEqualTo("profileId;kp;track");

        // Un formato desconocido cae en el basico, igual que hacia el endpoint antiguo, porque el
        // parametro tiene valor por defecto y rechazarlo seria un cambio de comportamiento.
        assertThat(service.resolveMapperName("no-existe")).isEqualTo("basic");
        assertThat(service.resolveMapperName(null)).isEqualTo("basic");
        assertThat(service.resolveMapperName("TECHNICAL")).isEqualTo("technical");
        assertThat(service.resolveMapper("technical")).isNotNull();
    }

    /**
     * Un perfil puede llevar varios seccionamientos, y el CSV tiene que seguir teniendo ancho
     * fijo: una columna con todos los codigos, no una columna por seccionamiento.
     */
    @Test
    @DisplayName("los seccionamientos caben en una sola columna, separados por espacio")
    void seccionamientosEnUnaColumna() {
        ProfileExportService service = service();
        assertThat(service.resolveHeader("default")).endsWith(";sectionings");

        Profile profile = new Profile();
        profile.setId(1L);
        profile.setProfileId("83-1.02");
        profile.setKp(new BigDecimal("1.000"));
        // Con id: Lov.equals va por id, y dos sin id se consideran el mismo.
        Sectioning as = new Sectioning();
        as.setId(1L);
        as.setCode("A/S");
        Sectioning p50 = new Sectioning();
        p50.setId(2L);
        p50.setCode("P50(CS)");
        profile.setSectionings(new LinkedHashSet<>(List.of(as, p50)));

        assertThat(service.getDefaultMapper().apply(profile)).endsWith(";A/S P50(CS)");
    }

    @Test
    @DisplayName("sin seccionamientos la columna sigue estando, con N/A")
    void sinSeccionamientosLaColumnaSigue() {
        Profile profile = new Profile();
        profile.setId(1L);
        profile.setProfileId("83-1.02");
        profile.setKp(new BigDecimal("1.000"));

        assertThat(service().getDefaultMapper().apply(profile)).endsWith(";N/A");
    }

    /**
     * Lo que las dos aplicaciones enseñan al elegir un formato sale de la misma definicion que la
     * cabecera: lo que dice cada formato es, columna a columna y en su orden, lo que escribe.
     */
    @Nested
    @DisplayName("Lo que contiene cada formato")
    class LoQueContieneCadaFormato {

        private Profile fullProfile() {
            Track track = new Track();
            track.setName("TRACK 1");
            ProfileStatus status = new ProfileStatus();
            status.setDescription("PROFILE_STATUS_DEFINITIVE");
            Foundation foundation = new Foundation();
            foundation.setCode("C4R");
            foundation.setDescription("Pole foundation C4R");
            PoleType poleType = new PoleType();
            poleType.setCode("HEB-260");
            Portal portal = new Portal();
            portal.setCode("B7");
            Sectioning sectioning = new Sectioning();
            sectioning.setId(1L);
            sectioning.setCode("A/S");

            Profile profile = new Profile();
            profile.setId(1042L);
            profile.setProfileId("17-1.20");
            profile.setKp(new BigDecimal("17858.000"));
            profile.setTrack(track);
            profile.setProfileStatus(status);
            profile.setFoundation(foundation);
            profile.setPoleType(poleType);
            profile.setPortal(portal);
            profile.getSectionings().add(sectioning);
            return profile;
        }

        @Test
        @DisplayName("son los tres que se pueden pedir, el básico primero y por defecto")
        void losTresFormatos() {
            List<ProfileExportFormatResponse> formats = service().describeFormats();

            assertThat(formats).extracting(ProfileExportFormatResponse::name)
                    .containsExactly(ProfileExportService.MAPPER_BASIC, ProfileExportService.MAPPER_DEFAULT,
                            ProfileExportService.MAPPER_TECHNICAL);
            assertThat(formats).filteredOn(ProfileExportFormatResponse::defaultFormat)
                    .singleElement().extracting(ProfileExportFormatResponse::name)
                    .isEqualTo(service().resolveMapperName(null));
            assertThat(formats).allSatisfy(format -> {
                assertThat(format.title()).isNotBlank();
                assertThat(format.summary()).isNotBlank();
                assertThat(format.separator()).isEqualTo(";");
                assertThat(format.missingValue()).isEqualTo("N/A");
                assertThat(format.headerRow()).isTrue();
                assertThat(format.columns()).allSatisfy(column -> {
                    assertThat(column.description()).isNotBlank();
                    assertThat(column.example()).isNotBlank();
                });
            });
        }

        @Test
        @DisplayName("sus columnas son la cabecera que se escribe, y su ejemplo empieza por ella")
        void lasColumnasSonLaCabecera() {
            ProfileExportService service = service();
            for (ProfileExportFormatResponse format : service.describeFormats()) {
                String header = String.join(";", format.columns().stream()
                        .map(ProfileExportFormatResponse.Column::name).toList());
                assertThat(service.resolveHeader(format.name())).as(format.name()).isEqualTo(header);
                String[] sample = format.sample().split("\n");
                assertThat(sample).as(format.name()).hasSize(2);
                assertThat(sample[0]).as(format.name()).isEqualTo(header);
            }
        }

        @Test
        @DisplayName("cada formato escribe tantos valores como columnas dice, en su orden")
        void escribeLoQueDice() {
            ProfileExportService service = service();
            Profile profile = fullProfile();
            for (ProfileExportFormatResponse format : service.describeFormats()) {
                String line = service.resolveMapper(format.name()).apply(profile);
                assertThat(line.split(";", -1)).as(format.name()).hasSize(format.columns().size());
            }
            assertThat(service.getDefaultMapper().apply(profile))
                    .isEqualTo("1042;17-1.20;17858.000;TRACK 1;PROFILE_STATUS_DEFINITIVE;Pole foundation C4R;HEB-260;B7;A/S");
            assertThat(service.getTechnicalMapper().apply(profile)).isEqualTo("17-1.20;17858.000;C4R;HEB-260");
        }
    }
}
