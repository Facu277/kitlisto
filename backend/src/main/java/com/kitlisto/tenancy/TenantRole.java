package com.kitlisto.tenancy;

/** Roles de membresia dentro de una libreria (coinciden con el CHECK de tenant_membership.role). */
public enum TenantRole {
    BOOKSTORE_OWNER,
    BOOKSTORE_STAFF;

    /** Autoridad de Spring Security ({@code hasRole('BOOKSTORE_OWNER')}). */
    public String authority() {
        return "ROLE_" + name();
    }
}
