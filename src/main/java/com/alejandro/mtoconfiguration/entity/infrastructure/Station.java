package com.alejandro.mtoconfiguration.entity.infrastructure;

import java.util.ArrayList;
import java.util.List;
import java.util.Collection;
import com.alejandro.mtoconfiguration.entity.commons.BaseEntity;
import com.alejandro.mtoconfiguration.entity.commons.CRUDEntity;
import com.alejandro.mtoconfiguration.masterdata.messaging.PublishMasterDataEvent;
import jakarta.persistence.*;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.envers.Audited;

import java.io.Serial;
import java.util.*;

import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.NAME_MAX_LENGTH;
import static org.hibernate.envers.RelationTargetAuditMode.NOT_AUDITED;

@Setter
@Entity
@Audited
@Table(name = "STATION")
@PublishMasterDataEvent(name = "station")
public class Station extends CRUDEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final String STATION_GENERATOR = "Station_gen";
    private static final String STATION_SEQUENCE = "Station_seq";

    private String name;
    private String fullName;
    private ExecutionPackage executionPackage;
    private Set<Track> tracks = new HashSet<>();
    private Set<Disconnector> disconnectors = new HashSet<>();
    private Set<SectionInsulator> sectionInsulators = new HashSet<>();

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO, generator = STATION_GENERATOR)
    @SequenceGenerator(name = STATION_GENERATOR, sequenceName = STATION_SEQUENCE, allocationSize = 1)
    @Override
    public Long getId() {
        return id;
    }

    @Override
    public void setId(Long id) {
        this.id = id;
    }

    @Column(name = "NAME", length = NAME_MAX_LENGTH, nullable = false)
    public String getName() {
        return name;
    }

    /**
     * El nombre completo ({@code V34}): {@code name} es el codigo (MOM), que es por el que se la
     * conoce en el maestro, en las vias, en los seccionadores y en los eventos; este es el que dicen
     * las listas (Modi'n Merkaz). Opcional, y no identifica nada.
     */
    @Column(name = "FULL_NAME", length = NAME_MAX_LENGTH)
    public String getFullName() {
        return fullName;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "EXECUTION_PACKAGE_ID")
    public ExecutionPackage getExecutionPackage() {
        return executionPackage;
    }

    /**
     * Vias que pasan por la estacion. Lado INVERSO de la N:M: la duena es
     * {@code Track.stations}, que es la que tiene la tabla de union.
     *
     * <p>Sin {@code CascadeType.REMOVE}, y fuera de {@code ownedChildren()}, a diferencia de los
     * seccionadores y los aisladores de aqui abajo, y no es un descuido: una via puede
     * pertenecer a tres estaciones, asi que quitarla de esta coleccion tiene que desligarla,
     * nunca borrarla. Tratada como un hijo, un PUT sobre ZIC que no mencionara 'TRACK 1'
     * habria borrado la via entera, con sus perfiles, tambien para BIN y para HAD.
     *
     * <p>{@code PERSIST} y {@code MERGE} si se quedan: sin ellos, una via NUEVA creada dentro
     * de un alta de estacion no se guardaria, y no daria ningun error. Se perdia en silencio.
     */
    @ManyToMany(mappedBy = "stations", cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @SQLRestriction("deleted = false") // ver CRUDEntity: la restriccion de clase no filtra colecciones
    @Audited(targetAuditMode = NOT_AUDITED)
    public Set<Track> getTracks() {
        return tracks;
    }

    public void addTrack(Track track) {
        if (track != null && !containsTrack(track)) {
            getTracks().add(track);
            track.addStation(this);
        }
    }

    public void removeTrack(Track track) {
        if (track != null && containsTrack(track)) {
            getTracks().remove(track);
            track.removeStation(this);
        }
    }

    public boolean containsTrack(Track track) {
        return getTracks().contains(track);
    }


    @OneToMany(mappedBy = "station", cascade = CascadeType.ALL) // sin orphanRemoval: ver CRUDEntity.deleteCascade
    @SQLRestriction("deleted = false") // ver CRUDEntity: la restriccion de clase no filtra colecciones
    @Audited(targetAuditMode = NOT_AUDITED)
    public Set<Disconnector> getDisconnectors() {
        return disconnectors == null ? Collections.emptySet() : disconnectors;
    }

    public void addDisconnector(Disconnector disconnector) {
        if (disconnector != null && !containsDisconnector(disconnector)) {
            getDisconnectors().add(disconnector);
            disconnector.setStation(this);
        }
    }

    public void removeDisconnector(Disconnector disconnector) {
        if (disconnector != null && containsDisconnector(disconnector)) {
            getDisconnectors().remove(disconnector);
            disconnector.setStation(null);
        }
    }

    public boolean containsDisconnector(Disconnector disconnector) {
        return getDisconnectors().contains(disconnector);
    }

    @OneToMany(mappedBy = "station", cascade = CascadeType.ALL) // sin orphanRemoval: ver CRUDEntity.deleteCascade
    @SQLRestriction("deleted = false") // ver CRUDEntity: la restriccion de clase no filtra colecciones
    @Audited(targetAuditMode = NOT_AUDITED)
    public Set<SectionInsulator> getSectionInsulators() {
        return sectionInsulators == null ? Collections.emptySet() : sectionInsulators;
    }

    public void addSectionInsulator(SectionInsulator sectionInsulator) {
        if (sectionInsulator != null && !containsSectionInsulator(sectionInsulator)) {
            getSectionInsulators().add(sectionInsulator);
            sectionInsulator.setStation(this);
        }
    }

    public void removeSectionInsulator(SectionInsulator sectionInsulator) {
        if (sectionInsulator != null && containsSectionInsulator(sectionInsulator)) {
            getSectionInsulators().remove(sectionInsulator);
            sectionInsulator.setStation(null);
        }
    }

    public boolean containsSectionInsulator(SectionInsulator sectionInsulator) {
        return getSectionInsulators().contains(sectionInsulator);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        // Uso de instanceof para soportar correctamente los proxies de Hibernate (Lazy Loading)
        if (!(o instanceof Station that)) return false;

        // 1. Si el ID existe en ambos, usamos identidad de base de datos
        if (this.getId() != null && that.getId() != null) {
            return Objects.equals(this.getId(), that.getId());
        }

        // 2. Business Key: Una estación se identifica por su nombre y el paquete de ejecución al que pertenece
        return Objects.equals(getName(), that.getName()) &&
                Objects.equals(getExecutionPackage(), that.getExecutionPackage());
    }

    @Override
    public int hashCode() {
        // Consistencia con equals: si no hay ID, usamos la Business Key
        if (getId() == null) {
            return Objects.hash(getName(), getExecutionPackage());
        }
        return Objects.hash(getId());
    }

    @Override
    public int compareTo(BaseEntity o) {
        if (!(o instanceof Station other)) {
            return super.compareTo(o);
        }

        // Ordenación funcional: primero por el orden natural del paquete de ejecución y luego por el nombre de la estación
        return Comparator.comparing(Station::getExecutionPackage, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Station::getName, Comparator.nullsLast(Comparator.naturalOrder()))
                .compare(this, other);
    }

    /** Lo que se borra con la estacion cuando una modificacion de su padre la quita (ver CRUDEntity). */
    @Override
    protected Collection<? extends CRUDEntity> ownedChildren() {
        // Las vias no: son N:M, y una via existe sin esta estacion.
        List<CRUDEntity> children = new ArrayList<>(getDisconnectors());
        children.addAll(getSectionInsulators());
        return children;
    }

    /** Sus hijos impiden borrarla ({@code DeletionGuard}): ninguno se va con ella sin pedirlo. */
    @Override
    protected Collection<? extends CRUDEntity> inseparableChildren() {
        return List.of();
    }
}
