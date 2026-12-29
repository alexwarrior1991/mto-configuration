package com.alejandro.mtoconfiguration.service.infraestructure.jobs;

import com.alejandro.mtoconfiguration.entity.commons.IEntity;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.function.LongFunction;

/**
 * De donde sale lo que se republica de un tipo: cuantos son, sus identificadores por paginas y cada uno releido como lo
 * lee el listener de un cambio real ({@code findByIdForMessaging}: con {@code findById} el evento no seria el de una
 * edicion). El filtro es el id de la via o de la estacion que admita el tipo; nulo, todos.
 */
record MasterDataRepublishSource(Counter counter, IdPage idPage, LongFunction<Optional<? extends IEntity>> reader) {

    @FunctionalInterface
    interface Counter {
        long count(Long filter);
    }

    /** Pagina por clave: los siguientes a {@code lastId}, en orden, y vacia cuando no quedan. */
    @FunctionalInterface
    interface IdPage {
        List<Long> after(Long filter, Long lastId, Pageable page);
    }
}
