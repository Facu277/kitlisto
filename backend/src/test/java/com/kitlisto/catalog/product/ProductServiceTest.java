package com.kitlisto.catalog.product;

import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.SupplyCategory;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Logica del caso de uso sin base de datos ni proxy transaccional (ese puente se prueba en IT). */
class ProductServiceTest {

    private final ProductRepository repository = mock(ProductRepository.class);
    private final AuditLog audit = mock(AuditLog.class);
    private final ProductService service = new ProductService(repository, audit);
    private final UUID tenantId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void bind() {
        TenantContextHolder.set(new TenantContext(userId, tenantId, UUID.randomUUID(), TenantRole.BOOKSTORE_OWNER));
    }

    @AfterEach
    void unbind() {
        TenantContextHolder.clear();
    }

    private Product product(UUID id, String status, String price) {
        return new Product(id, "SKU-1", "Cuaderno", "desc", SupplyCategory.CUADERNOS, "Marca", new BigDecimal(price), "ARS",
                status, Instant.now(), Instant.now());
    }

    @Test
    void createNormalizesPriceToTwoDecimalsUsesTenantFromContextAndAudits() {
        UUID id = UUID.randomUUID();
        when(repository.insert(eq(tenantId), eq(new Product.Draft("SKU-1", "Cuaderno", "desc", SupplyCategory.OTROS, null,
                new BigDecimal("1500.00"))))).thenReturn(product(id, "ACTIVE", "1500.00"));

        Product created = service.create(new Product.Draft("SKU-1", " Cuaderno ", "desc", null, "  ", new BigDecimal("1500")));

        assertThat(created.currency()).isEqualTo("ARS");
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().action()).isEqualTo("PRODUCT_CREATED");
        assertThat(event.getValue().tenantId()).isEqualTo(tenantId);
        assertThat(event.getValue().actorUserId()).isEqualTo(userId);
        assertThat(event.getValue().entityId()).isEqualTo(id);
        assertThat(event.getValue().metadata()).containsOnlyKeys("sku", "category");
    }

    @Test
    void duplicateSkuBecomesConflictAndIsNotAudited() {
        when(repository.insert(any(), any())).thenThrow(new DuplicateKeyException("dup"));

        assertThatThrownBy(() -> service.create(new Product.Draft("SKU-1", "Cuaderno", null, null, null, BigDecimal.TEN)))
                .isInstanceOf(ConflictException.class);
        verify(audit, never()).record(any());
    }

    @Test
    void updateAuditsOnlyTheNamesOfChangedFields() {
        UUID id = UUID.randomUUID();
        when(repository.findById(tenantId, id, true)).thenReturn(Optional.of(product(id, "ACTIVE", "100.00")));
        when(repository.update(eq(tenantId), eq(id), eq("Nuevo"), eq("desc"), eq(SupplyCategory.ARTE), eq(null),
                eq(new BigDecimal("100.00")))).thenReturn(product(id, "ACTIVE", "100.00"));

        service.update(id, new Product.Changes("Nuevo", null, SupplyCategory.ARTE, "", new BigDecimal("100")));

        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().metadata().get("changed_fields")).isEqualTo(List.of("name", "category", "brand"));
        assertThat(event.getValue().metadata().toString()).doesNotContain("Nuevo");
    }

    @Test
    void updateWithoutRealChangesDoesNotWriteNorAudit() {
        UUID id = UUID.randomUUID();
        when(repository.findById(tenantId, id, true)).thenReturn(Optional.of(product(id, "ACTIVE", "100.00")));

        service.update(id, new Product.Changes("Cuaderno", "desc", SupplyCategory.CUADERNOS, "Marca", new BigDecimal("100.00")));

        verify(repository, never()).update(any(), any(), any(), any(), any(), any(), any());
        verify(audit, never()).record(any());
    }

    @Test
    void archivedProductsCannotBeEdited() {
        UUID id = UUID.randomUUID();
        when(repository.findById(tenantId, id, true)).thenReturn(Optional.of(product(id, "ARCHIVED", "1.00")));

        assertThatThrownBy(() -> service.update(id, new Product.Changes("x", null, null, null, null))).isInstanceOf(ConflictException.class);
    }

    @Test
    void missingOrOtherTenantProductIsNotFoundEverywhere() {
        UUID id = UUID.randomUUID();
        when(repository.findById(any(), any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.update(id, new Product.Changes("x", null, null, null, null))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.archive(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void archiveIsIdempotent() {
        UUID id = UUID.randomUUID();
        when(repository.findById(tenantId, id, true)).thenReturn(Optional.of(product(id, "ARCHIVED", "1.00")));

        service.archive(id);

        verify(repository, never()).archive(any(), any());
        verify(audit, never()).record(any());
    }

    @Test
    void archiveMarksAndAudits() {
        UUID id = UUID.randomUUID();
        when(repository.findById(tenantId, id, true)).thenReturn(Optional.of(product(id, "ACTIVE", "1.00")));

        service.archive(id);

        verify(repository).archive(tenantId, id);
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().action()).isEqualTo("PRODUCT_ARCHIVED");
    }

    @Test
    void listComputesPagination() {
        when(repository.count(tenantId, Product.Filter.byStatus("ACTIVE"))).thenReturn(45L);
        when(repository.list(tenantId, Product.Filter.byStatus("ACTIVE"), 20, 40L)).thenReturn(List.of());

        com.kitlisto.shared.PageResult<Product> page = service.list("ACTIVE", 2, 20);

        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.totalElements()).isEqualTo(45);
    }

    @Test
    void anyOperationWithoutTenantContextFailsFast() {
        TenantContextHolder.clear();

        assertThatThrownBy(() -> service.list("ACTIVE", 0, 20)).isInstanceOf(IllegalStateException.class);
        org.mockito.Mockito.verifyNoInteractions(repository);
    }
}
