package com.kitlisto.tenancy;

/** Roles de membresia (coinciden con el CHECK de tenant_membership.role). Cada rol pertenece a un tipo de tenant. */
public enum TenantRole {
    BOOKSTORE_OWNER(TenantKind.BOOKSTORE),
    BOOKSTORE_STAFF(TenantKind.BOOKSTORE),
    INSTITUTION_ADMIN(TenantKind.INSTITUTION);

    private final TenantKind kind;

    TenantRole(TenantKind kind) {
        this.kind = kind;
    }

    /** Tipo de tenant al que corresponde el rol (la base lo impone con tenant_membership_role_chk). */
    public TenantKind kind() {
        return kind;
    }

    /** Autoridad de Spring Security ({@code hasRole('BOOKSTORE_OWNER')}). */
    public String authority() {
        return "ROLE_" + name();
    }
}
