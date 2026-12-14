package com.kitlisto.schoollists;

import com.kitlisto.schoollists.SchoolListModels.PublishedListDetail;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.stereotype.Service;

import java.util.UUID;

import static com.kitlisto.schoollists.SchoolListModels.PUBLISHED;

/**
 * Lectura de listas publicadas desde una libreria. Solo versiones vigentes de listas activas de instituciones
 * verificadas; el detalle admite tambien versiones reemplazadas (las ofertas pueden apuntar a ellas). Los borradores
 * nunca son visibles: la consulta los excluye y RLS tambien.
 */
@Service
@TenantTransactional(readOnly = true)
public class PublishedListService {

    private final SchoolListRepository lists;

    PublishedListService(SchoolListRepository lists) {
        this.lists = lists;
    }

    public PageResult<PublishedListSummary> list(Integer year, String institutionSlug, int page, int size) {
        TenantContextHolder.require();
        long total = lists.countPublished(year, institutionSlug);
        return PageResult.of(lists.listPublished(year, institutionSlug, size, (long) page * size), page, size, total);
    }

    public PublishedListDetail get(UUID versionId) {
        TenantContextHolder.require();
        SchoolListRepository.PublishedVersionRow row = lists.findPublished(versionId)
                .orElseThrow(ResourceNotFoundException::new);
        return new PublishedListDetail(row.summary(), PUBLISHED.equals(row.status()), lists.publishedItems(versionId));
    }
}
