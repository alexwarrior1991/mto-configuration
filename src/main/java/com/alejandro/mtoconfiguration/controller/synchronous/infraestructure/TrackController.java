package com.alejandro.mtoconfiguration.controller.synchronous.infraestructure;

import com.alejandro.mtoconfiguration.controller.commons.ApiConstants;
import com.alejandro.mtoconfiguration.controller.commons.CRUDController;
import com.alejandro.mtoconfiguration.controller.commons.ConfigurationApiPaths;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.model.commons.SearchRequestDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.TrackDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.filter.TrackFilter;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.map.TrackMapDTO;
import com.alejandro.mtoconfiguration.model.synchronous.infrastructure.schematic.TrackSchematicDTO;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackMapKmlService;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackMapService;
import com.alejandro.mtoconfiguration.service.infraestructure.TrackSchematicService;

@RestController
@RequiredArgsConstructor
@RequestMapping(ConfigurationApiPaths.BASE_PATH + "/tracks")
@Tag(
        name = "Tracks",
        description = "Synchronous operations for track management"
)
public class TrackController extends CRUDController<TrackDTO, Track> {

    private final TrackService trackService;
    private final TrackSchematicService trackSchematicService;
    private final TrackMapService trackMapService;
    private final TrackMapKmlService trackMapKmlService;

    @Override
    public TrackService getService() {
        return trackService;
    }

    @GetMapping("/{id}")
    @Operation(
            summary = "Get track by ID",
            description = "Retrieves a track by its identifier."
    )
    @ApiResponse(
            responseCode = ApiConstants.CODE_200,
            description = ApiConstants.DESC_200,
            content = @Content(schema = @Schema(implementation = TrackDTO.class))
    )
    @ApiResponse(responseCode = ApiConstants.CODE_404, description = ApiConstants.DESC_404)
    public ResponseEntity<Object> getById(@PathVariable Long id) {
        return processGenericRequest(getService()::getById, id);
    }

    @PostMapping
    @Operation(
            summary = "Create track",
            description = "Creates a new track executing validations and business logic."
    )
    @ApiResponse(
            responseCode = ApiConstants.CODE_200,
            description = ApiConstants.DESC_200,
            content = @Content(schema = @Schema(implementation = TrackDTO.class))
    )
    @ApiResponse(responseCode = ApiConstants.CODE_400, description = ApiConstants.DESC_400)
    public ResponseEntity<Object> create(@Valid @RequestBody TrackDTO dto) {
        return ResponseEntity.status(HttpStatus.CREATED).body(getService().create(dto));
    }

    @PostMapping("/bulk")
    @Operation(
            summary = "Bulk create tracks",
            description = "Creates several tracks in a single transactional operation."
    )
    @ApiResponse(responseCode = ApiConstants.CODE_200, description = ApiConstants.DESC_200)
    @ApiResponse(responseCode = ApiConstants.CODE_400, description = ApiConstants.DESC_400)
    public ResponseEntity<Object> bulkCreate(@Valid @RequestBody List<@Valid TrackDTO> dtoList) {
        return ResponseEntity.status(HttpStatus.CREATED).body(getService().bulkCreate(dtoList));
    }

    @PutMapping("/{id}")
    @Operation(
            summary = "Update track",
            description = "Updates an existing track by assigning the path ID to the DTO."
    )
    @ApiResponse(
            responseCode = ApiConstants.CODE_200,
            description = ApiConstants.DESC_200,
            content = @Content(schema = @Schema(implementation = TrackDTO.class))
    )
    @ApiResponse(responseCode = ApiConstants.CODE_400, description = ApiConstants.DESC_400)
    @ApiResponse(responseCode = ApiConstants.CODE_404, description = ApiConstants.DESC_404)
    public ResponseEntity<Object> update(
            @PathVariable Long id,
            @Valid @RequestBody TrackDTO dto
    ) {
        dto.setId(id);
        return processRequestWithValidation(getService()::update, dto);
    }

    @PutMapping("/bulk")
    @Operation(
            summary = "Bulk update tracks",
            description = "Updates several tracks in a single transaction."
    )
    @ApiResponse(responseCode = ApiConstants.CODE_200, description = ApiConstants.DESC_200)
    @ApiResponse(responseCode = ApiConstants.CODE_400, description = ApiConstants.DESC_400)
    public ResponseEntity<Object> bulkUpdate(@Valid @RequestBody List<@Valid TrackDTO> dtoList) {
        return processBulkRequestWithValidation(getService()::bulkUpdate, dtoList);
    }

    @DeleteMapping("/{id}")
    @Operation(
            summary = "Delete track by ID",
            description = "Performs logical deletion of a track using the path ID. A track with anything "
                    + "alive hanging from it is a 409, unless cascade=true, which deletes the track with "
                    + "everything of its own (profiles, cantilevers, steady arms, the disconnectors and "
                    + "section insulators located on it and its access points)."
    )
    @ApiResponse(responseCode = ApiConstants.CODE_200, description = ApiConstants.DESC_200)
    @ApiResponse(responseCode = ApiConstants.CODE_404, description = ApiConstants.DESC_404)
    @ApiResponse(responseCode = "409", description = "Something alive hangs from the track, or another track references it.")
    public ResponseEntity<Void> deleteById(@PathVariable Long id,
                                           @RequestParam(name = "cascade", defaultValue = "false") boolean cascade) {
        if (cascade) {
            trackService.deleteWithEverything(id);
        } else {
            TrackDTO dto = new TrackDTO();
            dto.setId(id);
            getService().delete(dto);
        }

        return ResponseEntity.noContent().build();
    }

    @GetMapping("/paged")
    @Operation(
            summary = "List all tracks paginated",
            description = "Retrieves a page of tracks applying the requested pagination and sorting."
    )
    @ApiResponse(
            responseCode = ApiConstants.CODE_200,
            description = ApiConstants.DESC_200,
            content = @Content(schema = @Schema(implementation = TrackDTO.class))
    )
    @Override
    public ResponseEntity<Object> findAll(@PageableDefault(size = 20) Pageable pageable) {
        return processGenericPageRequest(getService()::findAll, pageable);
    }

    @PostMapping("/search")
    @Operation(
            summary = "Search tracks",
            description = "Searches for tracks applying filters, sorting, and generic pagination."
    )
    @ApiResponse(responseCode = ApiConstants.CODE_200, description = ApiConstants.DESC_200)
    public ResponseEntity<Object> search(@Valid @RequestBody SearchRequestDTO searchRequestDTO) {
        return processGenericPageRequest(getService()::search, searchRequestDTO);
    }

    @PostMapping("/filter")
    @Operation(
            summary = "Filter tracks",
            description = "Retrieves a page of tracks applying specific filters using QueryDSL."
    )
    @ApiResponse(
            responseCode = ApiConstants.CODE_200,
            description = ApiConstants.DESC_200,
            content = @Content(schema = @Schema(implementation = TrackDTO.class))
    )
    public ResponseEntity<Object> getTracks(
            @PageableDefault(size = 20) Pageable pageable,
            @Valid @RequestBody TrackFilter filter
    ) {
        return processGenericPageRequest(f -> getService().getTracks(pageable, f), filter);
    }

    @GetMapping("/{id}/schematic")
    @Operation(
            summary = "Track schematic",
            description = "The track drawn as a line: its profiles in physical order with their cantilevers, "
                    + "the disconnector hanging from each profile and the section insulators of the track. "
                    + "Only what a schematic needs, served from the cache; KP and measures travel as plain text."
    )
    @ApiResponse(
            responseCode = ApiConstants.CODE_200,
            description = ApiConstants.DESC_200,
            content = @Content(schema = @Schema(implementation = TrackSchematicDTO.class))
    )
    @ApiResponse(responseCode = ApiConstants.CODE_404, description = ApiConstants.DESC_404)
    public ResponseEntity<TrackSchematicDTO> getSchematic(@PathVariable Long id) {
        return ResponseEntity.ok(trackSchematicService.getSchematic(id));
    }

    /**
     * El mapa de la catenaria. La ruta es literal ({@code /tracks/map}) y gana a {@code /tracks/{id}}:
     * Spring prefiere el segmento literal al de variable ({@code TrackControllerTest}).
     */
    @GetMapping("/map")
    @Operation(
            summary = "Catenary map",
            description = "The poles that have coordinates (WGS 84), track by track in physical order, with "
                    + "whether the catenary line joins each one to the previous, and the track access points "
                    + "that have coordinates. Of one execution package, of some tracks (trackId may be "
                    + "repeated) or, without parameters, of everything. Served from the cache."
    )
    @ApiResponse(
            responseCode = ApiConstants.CODE_200,
            description = ApiConstants.DESC_200,
            content = @Content(schema = @Schema(implementation = TrackMapDTO.class))
    )
    public ResponseEntity<TrackMapDTO> getMap(
            @RequestParam(name = "executionPackageId", required = false) Long executionPackageId,
            @RequestParam(name = "trackId", required = false) List<Long> trackIds
    ) {
        return ResponseEntity.ok(trackMapService.getMap(executionPackageId, TrackMapService.selection(trackIds)));
    }

    /**
     * El mismo mapa como fichero KML, para Google Earth. Tres segmentos: no la pisa
     * {@code /tracks/{id}} ni {@code /tracks/{id}/schematic} (el segundo es literal).
     */
    @GetMapping(value = "/map/kml", produces = TrackMapKmlService.CONTENT_TYPE)
    @Operation(
            summary = "Catenary map as a KML file",
            description = "The catenary map of the same selection as GET /tracks/map, as a KML document for "
                    + "Google Earth: a folder per track with its line and a placemark per located pole (with "
                    + "its KP, types, span, sectionings and cantilevers), and the track access points."
    )
    @ApiResponse(responseCode = ApiConstants.CODE_200, description = ApiConstants.DESC_200)
    public ResponseEntity<byte[]> getMapAsKml(
            @RequestParam(name = "executionPackageId", required = false) Long executionPackageId,
            @RequestParam(name = "trackId", required = false) List<Long> trackIds
    ) {
        TrackMapKmlService.KmlFile file = trackMapKmlService.export(executionPackageId,
                TrackMapService.selection(trackIds));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(TrackMapKmlService.CONTENT_TYPE))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"%s\"".formatted(file.fileName()))
                .body(file.content());
    }
}
