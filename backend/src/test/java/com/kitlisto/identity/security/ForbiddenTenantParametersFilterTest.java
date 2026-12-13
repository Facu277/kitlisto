package com.kitlisto.identity.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ForbiddenTenantParametersFilterTest {

    private final ForbiddenTenantParametersFilter filter = new ForbiddenTenantParametersFilter();

    @Test
    void rejectsTenantHeaderAnyCase() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/bookstore/catalog/products");
        request.addHeader("x-tenant-id", "00000000-0000-0000-0000-000000000001");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getContentAsString()).doesNotContain("00000000-0000");
        verifyNoInteractions(chain);
    }

    @Test
    void rejectsForbiddenQueryParametersIncludingEncodedAndCaseVariants() {
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter("tenantId=1")).isTrue();
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter("page=0&OWNERID=1")).isTrue();
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter("bookstore_id=1")).isTrue();
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter("%74enantId=1")).isTrue();
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter("tenantId")).isTrue();
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter("%zz=1")).isTrue();
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter("page=0&size=20")).isFalse();
        assertThat(ForbiddenTenantParametersFilter.hasForbiddenQueryParameter(null)).isFalse();
    }

    @Test
    void letsCleanApiRequestsThrough() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/bookstore/catalog/products");
        request.setQueryString("page=0");
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        verify(chain).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
