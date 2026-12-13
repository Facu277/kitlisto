package com.kitlisto.shared;

import java.util.List;
import java.util.function.Function;

/** Pagina de resultados (indice de pagina base 0). Contrato comun de las listas paginadas de la API. */
public record PageResult<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public static <T> PageResult<T> of(List<T> items, int page, int size, long totalElements) {
        int totalPages = size <= 0 ? 0 : (int) ((totalElements + size - 1) / size);
        return new PageResult<>(List.copyOf(items), page, size, totalElements, totalPages);
    }

    public <R> PageResult<R> map(Function<? super T, ? extends R> mapper) {
        return new PageResult<>(items.stream().<R>map(mapper).toList(), page, size, totalElements, totalPages);
    }
}
