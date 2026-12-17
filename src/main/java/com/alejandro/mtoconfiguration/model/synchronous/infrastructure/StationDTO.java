package com.alejandro.mtoconfiguration.model.synchronous.infrastructure;

import com.alejandro.mtoconfiguration.model.commons.BaseDTO;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
public class StationDTO extends BaseDTO {

    /** El codigo de la estacion (MOM): su clave natural dentro del paquete. */
    private String name;
    /** El nombre completo (Modi'n Merkaz), opcional ({@code V34}). */
    private String fullName;
    private Long executionPackageId;
    private List<TrackDTO> tracks = new ArrayList<>();
    private List<DisconnectorDTO> disconnectors = new ArrayList<>();
    private List<SectionInsulatorDTO> sectionInsulators = new ArrayList<>();
}
