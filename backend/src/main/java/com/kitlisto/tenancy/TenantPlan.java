package com.kitlisto.tenancy;

/**
 * Plan simulado de una libreria (6c). No hay cobros: solo limita funciones. El limite de BASICO coincide con el
 * trigger {@code enforce_offer_plan_limit} de la base (una prueba lo verifica).
 */
public enum TenantPlan {
    BASICO(5, false),
    PRO(Integer.MAX_VALUE, true);

    private final int maxVisibleOffers;
    private final boolean onlinePayments;

    TenantPlan(int maxVisibleOffers, boolean onlinePayments) {
        this.maxVisibleOffers = maxVisibleOffers;
        this.onlinePayments = onlinePayments;
    }

    /** Ofertas visibles en el portal (publicadas o sin stock) que admite el plan. */
    public int maxVisibleOffers() {
        return maxVisibleOffers;
    }

    public boolean unlimited() {
        return maxVisibleOffers == Integer.MAX_VALUE;
    }

    public boolean onlinePayments() {
        return onlinePayments;
    }
}
