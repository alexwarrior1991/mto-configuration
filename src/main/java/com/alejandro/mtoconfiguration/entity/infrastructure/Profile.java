package com.alejandro.mtoconfiguration.entity.infrastructure;

import java.util.Collection;
import com.alejandro.mtoconfiguration.entity.commons.BaseEntity;
import com.alejandro.mtoconfiguration.entity.commons.CRUDEntity;
import com.alejandro.mtoconfiguration.entity.lov.*;
import com.alejandro.mtoconfiguration.masterdata.messaging.PublishMasterDataEvent;
import jakarta.persistence.*;

import java.util.LinkedHashSet;
import java.util.Set;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.envers.Audited;

import java.io.Serial;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.COORDINATE_FRACTION_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.COORDINATE_INTEGER_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.HEIGHT_CANTILEVER_SUPPORT_FRACTION_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.HEIGHT_CANTILEVER_SUPPORT_INTEGER_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.KP_FRACTION_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.KP_INTEGER_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.LATITUDE_MAX;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.LATITUDE_MIN;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.LONGITUDE_MAX;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.LONGITUDE_MIN;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.POLE_GAUGE_LOCATION_FRACTION_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.POLE_GAUGE_LOCATION_INTEGER_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.PROFILE_ID_MAX_LENGTH;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.PROFILE_MAX_CANTILEVERS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.RAIL_POLE_DISTANCE_FRACTION_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.RAIL_POLE_DISTANCE_INTEGER_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.SPAN_FRACTION_DIGITS;
import static com.alejandro.mtoconfiguration.core.constraints.InfrastructureConstraints.SPAN_INTEGER_DIGITS;
import static org.hibernate.envers.RelationTargetAuditMode.NOT_AUDITED;

@Setter
@Entity
@Audited
@PublishMasterDataEvent(name = "profile")
@Table(name = "PROFILE", indexes = {
        @Index(name = "IDX_PROFILE_TRACK_KP_ID", columnList = "TRACK_ID, KILOMETRIC_POINT, id")
})
@NamedEntityGraph(
        name = "Profile.export",
        attributeNodes = {
                @NamedAttributeNode("track"),
                @NamedAttributeNode("foundation"),
                @NamedAttributeNode("poleType"),
                @NamedAttributeNode("profileStatus"),
                @NamedAttributeNode(value = "cantilevers", subgraph = "cantilevers-subgraph")
        },
        subgraphs = {
                @NamedSubgraph(
                        name = "cantilevers-subgraph",
                        attributeNodes = {
                                @NamedAttributeNode("cantileverType"),
                                @NamedAttributeNode(value = "steadyArm", subgraph = "steadyarm-subgraph")
                        }
                ),
                @NamedSubgraph(
                        name = "steadyarm-subgraph",
                        attributeNodes = {
                                @NamedAttributeNode("steadyArmType")
                        }
                )
        }
)
public class Profile extends CRUDEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final String PROFILE_GENERATOR = "Profile_gen";
    private static final String PROFILE_SEQUENCE = "Profile_seq";

    private String profileId;
    private BigDecimal kp;
    private Integer orderInTrack;

    private BigDecimal span;
    private BigDecimal heightCantileverSupport;
    private BigDecimal poleGaugeLocation;
    private BigDecimal railPoleDistance;
    private BigDecimal latitude;
    private BigDecimal longitude;

    private Track track;
    private Set<Disconnector> disconnectors = new LinkedHashSet<>();
    private List<Cantilever> cantilevers = new ArrayList<>();

    private Set<Anchorage> anchorages = new LinkedHashSet<>();
    private AnchorageFoundation anchorageFoundation;
    private Foundation foundation;
    private PoleType poleType;
    private Portal portal;
    private ProfileStatus profileStatus;
    private ReturnSupport returnSupport;
    private Set<Sectioning> sectionings = new LinkedHashSet<>();
    private SupportType supportType;
    private AssemblyConfiguration assemblyConfiguration;
    private Set<DisconnectorFunction> sectioningFeedings = new LinkedHashSet<>();

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO, generator = PROFILE_GENERATOR)
    @SequenceGenerator(name = PROFILE_GENERATOR, sequenceName = PROFILE_SEQUENCE, allocationSize = 1)
    @Override
    public Long getId() {
        return id;
    }

    @Override
    public void setId(Long id) {
        this.id = id;
    }

    @NotNull
    @Column(name = "PROFILE_ID", length = PROFILE_ID_MAX_LENGTH, nullable = false)
    public String getProfileId() {
        return profileId;
    }

    /** KP en metros, con signo: un poste de antes del origen de la kilometración va en negativo. */
    @NotNull
    @Digits(integer = KP_INTEGER_DIGITS, fraction = KP_FRACTION_DIGITS)
    @Column(name = "KILOMETRIC_POINT",
            precision = KP_INTEGER_DIGITS + KP_FRACTION_DIGITS,
            scale = KP_FRACTION_DIGITS,
            nullable = false)
    public BigDecimal getKp() {
        return kp;
    }

    /**
     * Posicion del perfil a lo largo de la via, 1..N en el orden del origen.
     *
     * <p>Existe porque el KP dejo de servir para ordenar. Una via puede llevar dos tramos
     * concatenados con la kilometracion reiniciada —'HR Track 1' de EP9A acaba el primero en
     * el KP 8947 y empieza el segundo en el 270—, de modo que ordenar por KP no pone un tramo
     * detras del otro: los MEZCLA. Y no es un caso aislado: de las 176 vias medidas, 31 traen
     * el KP no monotono.
     *
     * <p>Anulable a proposito. Un perfil dado de alta por la API no tiene posicion conocida, y
     * en PostgreSQL {@code order by ... asc} deja los nulos al final, que es donde debe ir.
     */
    @Column(name = "ORDER_IN_TRACK")
    public Integer getOrderInTrack() {
        return orderInTrack;
    }

    /**
     * Vano hasta el perfil siguiente, en metros.
     *
     * <p>El sentido lo fija el origen: en los workbooks el valor no está en la fila del perfil
     * sino en la intermedia, entre ese perfil y el siguiente, así que pertenece al tramo que
     * arranca aquí y no al punto.
     *
     * <p>Opcional: el origen lo trae en el 95 % de los perfiles, no en todos.
     */
    @PositiveOrZero
    @Digits(integer = SPAN_INTEGER_DIGITS, fraction = SPAN_FRACTION_DIGITS)
    @Column(name = "SPAN",
            precision = SPAN_INTEGER_DIGITS + SPAN_FRACTION_DIGITS,
            scale = SPAN_FRACTION_DIGITS)
    public BigDecimal getSpan() {
        return span;
    }

    /** Altura del soporte de ménsula, en milímetros. Opcional. */
    @PositiveOrZero
    @Digits(integer = HEIGHT_CANTILEVER_SUPPORT_INTEGER_DIGITS,
            fraction = HEIGHT_CANTILEVER_SUPPORT_FRACTION_DIGITS)
    @Column(name = "HEIGHT_CANTILEVER_SUPPORT",
            precision = HEIGHT_CANTILEVER_SUPPORT_INTEGER_DIGITS + HEIGHT_CANTILEVER_SUPPORT_FRACTION_DIGITS,
            scale = HEIGHT_CANTILEVER_SUPPORT_FRACTION_DIGITS)
    public BigDecimal getHeightCantileverSupport() {
        return heightCantileverSupport;
    }

    /**
     * Distancia horizontal del eje de la vía a la cara del poste, en milímetros. Opcional. En el
     * origen se mueve entre 2.300 y 2.600 en plena vía.
     */
    @PositiveOrZero
    @Digits(integer = POLE_GAUGE_LOCATION_INTEGER_DIGITS, fraction = POLE_GAUGE_LOCATION_FRACTION_DIGITS)
    @Column(name = "POLE_GAUGE_LOCATION",
            precision = POLE_GAUGE_LOCATION_INTEGER_DIGITS + POLE_GAUGE_LOCATION_FRACTION_DIGITS,
            scale = POLE_GAUGE_LOCATION_FRACTION_DIGITS)
    public BigDecimal getPoleGaugeLocation() {
        return poleGaugeLocation;
    }

    /**
     * Desnivel entre la cabeza del carril y la base del soporte, en milímetros ("Rail-Pole
     * Distance" del maestro; el 550 de la sección tipo del OCS).
     *
     * <p><b>Lleva signo a propósito</b>, y por eso es la única de las tres sin
     * {@code @PositiveOrZero}: positivo, la base queda por debajo del carril (un mástil, de 450 a
     * 970 en el origen); negativo, por encima (un soporte de túnel o de muro, en torno a -5.000, con
     * {@code heightCantileverSupport} de unos 200). <b>No dice a qué lado de la vía está el poste</b>:
     * el maestro no trae ese dato. La línea RUBI lo rellena con su "Implantação", que es otra cosa
     * (una distancia horizontal, de 1.500 a 6.730).
     */
    @Digits(integer = RAIL_POLE_DISTANCE_INTEGER_DIGITS, fraction = RAIL_POLE_DISTANCE_FRACTION_DIGITS)
    @Column(name = "RAIL_POLE_DISTANCE",
            precision = RAIL_POLE_DISTANCE_INTEGER_DIGITS + RAIL_POLE_DISTANCE_FRACTION_DIGITS,
            scale = RAIL_POLE_DISTANCE_FRACTION_DIGITS)
    public BigDecimal getRailPoleDistance() {
        return railPoleDistance;
    }

    /**
     * Latitud del poste en grados decimales (WGS 84), como la de un punto de acceso a la vía
     * ({@code TrackAccessPoint.latitude}, V28). Opcional, pero va con la longitud: las dos o ninguna
     * (V36). Es lo que sitúa el poste en el mapa ({@code GET /tracks/map}); los cuadernos de montaje
     * de los EP no la traen, y el de la Linha Rubi sí.
     */
    @DecimalMin(LATITUDE_MIN)
    @DecimalMax(LATITUDE_MAX)
    @Digits(integer = COORDINATE_INTEGER_DIGITS, fraction = COORDINATE_FRACTION_DIGITS)
    @Column(name = "LATITUDE",
            precision = COORDINATE_INTEGER_DIGITS + COORDINATE_FRACTION_DIGITS,
            scale = COORDINATE_FRACTION_DIGITS,
            nullable = true)
    public BigDecimal getLatitude() {
        return latitude;
    }

    /** Longitud del poste en grados decimales (WGS 84). Opcional, con la latitud. */
    @DecimalMin(LONGITUDE_MIN)
    @DecimalMax(LONGITUDE_MAX)
    @Digits(integer = COORDINATE_INTEGER_DIGITS, fraction = COORDINATE_FRACTION_DIGITS)
    @Column(name = "LONGITUDE",
            precision = COORDINATE_INTEGER_DIGITS + COORDINATE_FRACTION_DIGITS,
            scale = COORDINATE_FRACTION_DIGITS,
            nullable = true)
    public BigDecimal getLongitude() {
        return longitude;
    }

    /**
     * Anclajes del perfil. <b>Varios</b>, como los seccionamientos.
     *
     * <p>Un perfil puede llevar un anclaje de catenaria CON regulacion de tension y otro SIN
     * ella ({@code FP+AnMC CP+AnMC}), o uno de catenaria mas uno de retorno
     * ({@code CP+AnMC AnRW}). Que el origen escriba el mismo par en los dos ordenes confirma
     * que el orden no significa nada, y por eso es un {@code Set}.
     */
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "PROFILE_ANCHORAGE",
            joinColumns = @JoinColumn(name = "PROFILE_ID"),
            inverseJoinColumns = @JoinColumn(name = "ANCHORAGE_ID"))
    @Audited(targetAuditMode = NOT_AUDITED)
    public Set<Anchorage> getAnchorages() {
        return anchorages;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ANCHORAGE_FOUNDATION_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public AnchorageFoundation getAnchorageFoundation() {
        return anchorageFoundation;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "FOUNDATION_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public Foundation getFoundation() {
        return foundation;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "POLE_TYPE_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public PoleType getPoleType() {
        return poleType;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "PORTAL_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public Portal getPortal() {
        return portal;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "PROFILE_STATUS_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public ProfileStatus getProfileStatus() {
        return profileStatus;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "RETURN_SUPPORT_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public ReturnSupport getReturnSupport() {
        return returnSupport;
    }

    /**
     * Pieza que sujeta la catenaria en este poste: columna {@code Supports} del origen.
     *
     * <p>Es <b>uno</b>, no varios: en las 2.038 celdas medidas no hay ni una con dos codigos,
     * al reves que el seccionamiento o el anclaje.
     *
     * <p>El catalogo {@link SupportType} existia desde {@code V1} y se rellena desde los
     * workbooks, pero nadie apuntaba a el: la columna se recogia en la hoja NO_MAPEADO del
     * maestro y no llegaba a la base de datos. Se usaba ademas para deducir el tipo de mensula
     * en catenaria rigida ({@code Supports = OCR SUPPORT}), de modo que el dato ya decidia lo
     * que se cargaba sin quedar guardado en ninguna parte.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "SUPPORT_TYPE_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public SupportType getSupportType() {
        return supportType;
    }

    /**
     * Configuracion de montaje de la catenaria en este apoyo: {@code C.F.21}, {@code C.C.2}.
     *
     * <p>Llega con el sinoptico de la Linha Rubi (EP RUBI), que la escribe en cada apoyo de
     * catenaria flexible o de mensula; los workbooks ferroviarios no traen esa columna y sus
     * perfiles la dejan a {@code null}. Opcional y <b>una</b> por apoyo. Catalogo desde
     * {@code V21}, con la misma forma que el tipo de soporte.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ASSEMBLY_CONFIGURATION_ID")
    @Audited(targetAuditMode = NOT_AUDITED)
    public AssemblyConfiguration getAssemblyConfiguration() {
        return assemblyConfiguration;
    }

    /**
     * Seccionamientos del perfil. <b>Varios</b>, no uno.
     *
     * <p>Un perfil puede llevar mas de uno a la vez —es corriente en estaciones: 'A/S P50' son
     * dos— y el modelo tenia una clave ajena, que solo admite uno. La celda del origen con dos
     * valores no era un error de tecleo: era el dominio que no cabia en el esquema.
     *
     * <p>{@code Set} y no {@code List} porque el orden no significa nada: un perfil TIENE estos
     * seccionamientos, no los tiene en un orden. {@code LinkedHashSet} para que dos lecturas
     * devuelvan lo mismo, que es lo unico que se necesita para que exportaciones y eventos sean
     * reproducibles.
     *
     * <p>Es la unica relacion N:M del perfil: las demas listas de valores llevan una sola por
     * perfil, y ampliarlas seria complicar el modelo sin motivo.
     */
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "PROFILE_SECTIONING",
            joinColumns = @JoinColumn(name = "PROFILE_ID"),
            inverseJoinColumns = @JoinColumn(name = "SECTIONING_ID"))
    @Audited(targetAuditMode = NOT_AUDITED)
    public Set<Sectioning> getSectionings() {
        return sectionings;
    }

    /**
     * Elemento de seccionamiento y alimentación del perfil (columna {@code Sectioning Feeding} de
     * los workbooks).
     *
     * <p>Reutiliza el catálogo {@link DisconnectorFunction} en lugar de una LOV propia: el bloque
     * {@code FEEDING} de la leyenda define 22 códigos —{@code Disc}, {@code Disc/NS},
     * {@code Disc/IO}, {@code Disc/SI}, {@code Disc/t}, {@code LoadB} y variantes, {@code ED},
     * {@code ED/T}, {@code SurgeA}, {@code VoltageD}, {@code SECT-I}, {@code CurrentT},
     * {@code FS-1}, {@code FS-1D}, {@code FS/PP-2}, {@code FS/PP-3}, {@code PP-2}, {@code PP-3} y
     * {@code PP-4}— y los 22 ya están en ese catálogo. El campo se llama por su papel; el
     * catálogo no se duplica.
     */
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "PROFILE_SECTIONING_FEEDING",
            joinColumns = @JoinColumn(name = "PROFILE_ID"),
            inverseJoinColumns = @JoinColumn(name = "SECTIONING_FEEDING_ID"))
    @Audited(targetAuditMode = NOT_AUDITED)
    public Set<DisconnectorFunction> getSectioningFeedings() {
        return sectioningFeedings;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "TRACK_ID")
    public Track getTrack() {
        return track;
    }

    @Size(max = PROFILE_MAX_CANTILEVERS, message = "The profile must have between 0 and 3 cantilevers")
    /**
     * Mensulas del perfil, en orden estable por id.
     *
     * <p>El orden entre las mensulas de un perfil no significa nada, asi que basta con que sea
     * <b>estable</b> —que dos lecturas devuelvan lo mismo— y para eso sirve el id.
     *
     * <p>{@code @OrderBy} y no {@code @OrderColumn} por el mismo motivo que en
     * {@code Track.getProfiles()}: la columna de orden la mantenia la lista del padre, de manera
     * que una mensula creada suelta ({@code POST /cantilevers} con un {@code profileId}) la dejaba
     * a null y rompia la siguiente lectura del perfil.
     */
    @OneToMany(mappedBy = "profile", cascade = CascadeType.ALL) // sin orphanRemoval: ver CRUDEntity.deleteCascade
    @SQLRestriction("deleted = false") // ver CRUDEntity: la restriccion de clase no filtra colecciones
    @OrderBy("id ASC")
    @Audited(targetAuditMode = NOT_AUDITED)
    public List<Cantilever> getCantilevers() {
        return cantilevers;
    }

    public void addCantilever(Cantilever cantilever) {
        if (cantilever != null && !containsCantilever(cantilever)) {
            getCantilevers().add(cantilever);
            cantilever.setProfile(this);
        }
    }

    public void removeCantilever(Cantilever cantilever) {
        if (cantilever != null && containsCantilever(cantilever)) {
            getCantilevers().remove(cantilever);
            cantilever.setProfile(null);
        }
    }

    public boolean containsCantilever(Cantilever cantilever) {
        return getCantilevers().contains(cantilever);
    }


    /**
     * Los seccionadores que cuelgan del perfil: casi siempre uno, a veces dos (V29). Es el lado
     * <b>inverso</b>: el vinculo lo escribe cada seccionador ({@code profile_id}), y desde la API del
     * perfil es solo de salida ({@code ProfileMapper} lo ignora al escribir). Un seccionador borrado
     * conserva su perfil sin contar en el (V24): la restriccion es lo que deja fuera a los borrados.
     * En orden, con {@link #disconnectorsByName()}.
     */
    @SQLRestriction("deleted = false") // ver CRUDEntity
    @OneToMany(
            mappedBy = "profile",
            cascade = {CascadeType.PERSIST, CascadeType.MERGE},
            fetch = FetchType.LAZY
    )
    public Set<Disconnector> getDisconnectors() {
        return disconnectors == null ? Collections.emptySet() : disconnectors;
    }

    /**
     * Sus seccionadores en el orden en que salen en la API, en el esquema de la via y en el evento del
     * perfil: por nombre, sin mayusculas, y por id. No es un getter, para que Hibernate, que accede
     * por propiedad, no lo tome por una columna.
     */
    public List<Disconnector> disconnectorsByName() {
        List<Disconnector> ordered = new ArrayList<>(getDisconnectors());
        ordered.sort(Disconnector.BY_NAME);
        return ordered;
    }

    @PreRemove
    private void preRemove() {
        getDisconnectors().forEach(disconnector -> disconnector.setProfile(null));
    }

    public void addDisconnector(Disconnector disconnector) {
        if (disconnector != null && !containsDisconnector(disconnector)) {
            // Primero el perfil: sin id, el hashCode del seccionador lo incluye.
            disconnector.setProfile(this);
            getDisconnectors().add(disconnector);
        }
    }

    public void removeDisconnector(Disconnector disconnector) {
        if (disconnector != null && containsDisconnector(disconnector)) {
            getDisconnectors().remove(disconnector);
            disconnector.setProfile(null);
        }
    }

    public boolean containsDisconnector(Disconnector disconnector) {
        return getDisconnectors().contains(disconnector);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        // Uso de instanceof para soportar proxies de Hibernate
        if (!(o instanceof Profile that)) return false;

        // 1. Identidad por base de datos si el ID existe
        if (this.getId() != null && that.getId() != null) {
            return Objects.equals(this.getId(), that.getId());
        }

        // 2. Business Key: El identificador del perfil y la vía a la que pertenece
        return Objects.equals(getProfileId(), that.getProfileId()) &&
                Objects.equals(getTrack(), that.getTrack());
    }

    @Override
    public int hashCode() {
        // Consistencia con equals: ID o Business Key
        if (getId() == null) {
            return Objects.hash(getProfileId(), getTrack());
        }
        return Objects.hash(getId());
    }

    @Override
    public int compareTo(BaseEntity o) {
        if (!(o instanceof Profile other)) {
            return super.compareTo(o);
        }

        // Ordenación funcional:
        // 1. Por el orden natural de la vía (Track)
        // 2. Por el punto kilométrico (KP) para asegurar orden geográfico/lineal
        // 3. Por el profileId como desempate final
        return Comparator.comparing(Profile::getTrack, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Profile::getKp, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Profile::getProfileId, Comparator.nullsLast(Comparator.naturalOrder()))
                .compare(this, other);
    }

    /** Para la revision de un perfil: sin las mensulas, los brazos ni los seccionadores ya borrados entonces. */
    @Override
    public void forgetDeletedChildren() {
        List<Cantilever> mensulas = alive(getCantilevers());
        mensulas.forEach(Cantilever::forgetDeletedChildren);
        setCantilevers(mensulas);
        setDisconnectors(new LinkedHashSet<>(alive(getDisconnectors())));
    }

    /** Lo que se borra con el perfil cuando una modificacion de su padre lo quita (ver CRUDEntity). */
    @Override
    protected Collection<? extends CRUDEntity> ownedChildren() {
        // Los seccionadores no: cuelgan del poste, pero no son hijos suyos (README_API.md §4).
        return getCantilevers() == null ? List.of() : List.copyOf(getCantilevers());
    }
}
