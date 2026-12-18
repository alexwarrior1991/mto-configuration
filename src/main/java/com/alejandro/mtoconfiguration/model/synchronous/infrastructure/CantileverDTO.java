package com.alejandro.mtoconfiguration.model.synchronous.infrastructure;

import com.alejandro.mtoconfiguration.model.commons.BaseDTO;
import com.alejandro.mtoconfiguration.model.synchronous.lov.CantileverTypeDTO;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
public class CantileverDTO extends BaseDTO {

    /** Altura del hilo de contacto sobre el carril, en metros. */
    private BigDecimal cwHeight;
    /**
     * Descentramiento del hilo de contacto respecto al eje de la vía, en <b>centímetros</b>, con
     * signo: negativo hacia el poste (una ménsula atirantada, EMT-1), positivo hacia el otro lado
     * (una empujada, EMT-2).
     */
    private BigDecimal stagger;
    /** Altura del sistema: del hilo de contacto al sustentador, en metros. */
    private BigDecimal catenaryHeight;
    /** Elevación del hilo de contacto, en metros. */
    private BigDecimal cwElevation;
    /** Desplazamiento del hilo por el viento, en metros. */
    private BigDecimal windDeflection;
    /** Ángulo del brazo de atirantado, en grados, con el signo del descentramiento. */
    private BigDecimal armAngle;

    private CantileverTypeDTO cantileverType;
    private Long profileId;
    private SteadyArmDTO steadyArm;
}
