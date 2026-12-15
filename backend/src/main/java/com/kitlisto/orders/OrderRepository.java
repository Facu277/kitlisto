package com.kitlisto.orders;

import com.kitlisto.orders.OrderModels.Buyer;
import com.kitlisto.orders.OrderModels.Due;
import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.orders.OrderModels.OrderItem;
import com.kitlisto.orders.OrderModels.Payment;
import com.kitlisto.shared.DataOrigin;
import com.kitlisto.shared.SupplyCategory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** SQL de pedidos. Las consultas de tenant filtran ademas por tenant_id (defensa en profundidad sobre RLS). */
@Repository
class OrderRepository {

    private static final String COLUMNS = "id, tenant_id, code, offer_id, store_id, status, quantity, payment_method, "
            + "offer_title, seller_name, unit_price, total, currency, list_label, store_name, store_address, store_notes, "
            + "buyer_name, buyer_email, buyer_phone, anonymized_at, reject_reason, expires_at, closed_at, created_at, "
            + "updated_at, request_hash, pay_now_amount, pay_at_store_amount";

    private static final RowMapper<Order> MAPPER = (rs, n) -> new Order(rs.getObject("id", UUID.class),
            rs.getObject("tenant_id", UUID.class), rs.getString("code"), rs.getObject("offer_id", UUID.class),
            rs.getObject("store_id", UUID.class), rs.getString("status"), rs.getInt("quantity"),
            rs.getString("payment_method"), rs.getString("offer_title"), rs.getString("seller_name"),
            rs.getBigDecimal("unit_price"), rs.getBigDecimal("total"), rs.getString("currency"),
            rs.getString("list_label"), rs.getString("store_name"), rs.getString("store_address"),
            rs.getString("store_notes"),
            new Buyer(rs.getString("buyer_name"), rs.getString("buyer_email"), rs.getString("buyer_phone")),
            rs.getObject("anonymized_at", OffsetDateTime.class) != null, rs.getString("reject_reason"),
            instant(rs.getObject("expires_at", OffsetDateTime.class)),
            instant(rs.getObject("closed_at", OffsetDateTime.class)),
            instant(rs.getObject("created_at", OffsetDateTime.class)),
            instant(rs.getObject("updated_at", OffsetDateTime.class)), rs.getString("request_hash"),
            rs.getBigDecimal("pay_now_amount"), rs.getBigDecimal("pay_at_store_amount"));

    private static final String PAYMENT_COLUMNS = "id, order_id, kind, amount, currency, status, provider_reference, "
            + "idempotency_key, created_at, updated_at, refunded_at";

    private static final RowMapper<Payment> PAYMENT = (rs, n) -> new Payment(rs.getObject("id", UUID.class),
            rs.getObject("order_id", UUID.class), rs.getString("kind"), rs.getBigDecimal("amount"),
            rs.getString("currency"), rs.getString("status"), rs.getString("provider_reference"),
            rs.getObject("idempotency_key", UUID.class), instant(rs.getObject("created_at", OffsetDateTime.class)),
            instant(rs.getObject("updated_at", OffsetDateTime.class)),
            instant(rs.getObject("refunded_at", OffsetDateTime.class)));

    private static final RowMapper<OrderItem> ITEM = (rs, n) -> new OrderItem(rs.getInt("position"),
            SupplyCategory.valueOf(rs.getString("category")), rs.getString("description"), rs.getBoolean("mandatory"),
            rs.getInt("requested_quantity"), rs.getString("product_name"), rs.getString("product_brand"),
            (Integer) rs.getObject("product_quantity"));

    private final JdbcClient jdbc;

    OrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Insert(UUID tenantId, String code, UUID offerId, UUID storeId, int quantity, String paymentMethod,
                  String offerTitle, String sellerName, BigDecimal unitPrice, BigDecimal total, String currency,
                  String listLabel, String storeName, String storeAddress, String storeNotes, String buyerName,
                  String buyerEmail, String buyerPhone, String tokenHash, UUID idempotencyKey, String requestHash,
                  Instant expiresAt, String status, BigDecimal payNowAmount, BigDecimal payAtStoreAmount) {
    }

    Order insert(Insert i) {
        return jdbc.sql("INSERT INTO customer_order (tenant_id, code, offer_id, store_id, quantity, payment_method, "
                        + "offer_title, seller_name, unit_price, total, currency, list_label, store_name, store_address, "
                        + "store_notes, buyer_name, buyer_email, buyer_phone, access_token_hash, idempotency_key, "
                        + "request_hash, expires_at, status, pay_now_amount, pay_at_store_amount, data_origin) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING "
                        + COLUMNS)
                .param(i.tenantId()).param(i.code()).param(i.offerId()).param(i.storeId()).param(i.quantity())
                .param(i.paymentMethod()).param(i.offerTitle()).param(i.sellerName()).param(i.unitPrice())
                .param(i.total()).param(i.currency()).param(i.listLabel()).param(i.storeName()).param(i.storeAddress())
                .param(i.storeNotes()).param(i.buyerName()).param(i.buyerEmail()).param(i.buyerPhone())
                .param(i.tokenHash()).param(i.idempotencyKey()).param(i.requestHash()).param(utc(i.expiresAt()))
                .param(i.status()).param(i.payNowAmount()).param(i.payAtStoreAmount())
                .param(DataOrigin.SYNTHETIC)
                .query(MAPPER).single();
    }

    void insertItems(UUID tenantId, UUID orderId, List<OrderItem> items) {
        for (OrderItem item : items) {
            jdbc.sql("INSERT INTO customer_order_item (tenant_id, order_id, position, category, description, mandatory, "
                            + "requested_quantity, product_name, product_brand, product_quantity, data_origin) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                    .param(tenantId).param(orderId).param(item.position()).param(item.category().name())
                    .param(item.description()).param(item.mandatory()).param(item.requestedQuantity())
                    .param(item.productName()).param(item.productBrand()).param(item.productQuantity())
                    .param(DataOrigin.SYNTHETIC).update();
        }
    }

    Optional<Order> findById(UUID tenantId, UUID id, boolean forUpdate) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM customer_order WHERE id = ? AND tenant_id = ?"
                        + (forUpdate ? " FOR UPDATE" : ""))
                .param(id).param(tenantId).query(MAPPER).optional();
    }

    Optional<Order> findByIdempotencyKey(UUID tenantId, UUID key) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM customer_order WHERE tenant_id = ? AND idempotency_key = ? FOR UPDATE")
                .param(tenantId).param(key).query(MAPPER).optional();
    }

    /** En modo enlace: RLS solo deja ver el pedido de ese hash (el filtro explicito es defensa en profundidad). */
    Optional<Order> findByTokenHash(String tokenHash) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM customer_order WHERE access_token_hash = ?")
                .param(tokenHash).query(MAPPER).optional();
    }

    Optional<Order> lockByIdAndToken(UUID tenantId, UUID id, String tokenHash) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM customer_order WHERE id = ? AND tenant_id = ? "
                        + "AND access_token_hash = ? FOR UPDATE")
                .param(id).param(tenantId).param(tokenHash).query(MAPPER).optional();
    }

    List<OrderItem> items(UUID orderId) {
        return jdbc.sql("SELECT position, category, description, mandatory, requested_quantity, product_name, "
                        + "product_brand, product_quantity FROM customer_order_item WHERE order_id = ? ORDER BY position")
                .param(orderId).query(ITEM).list();
    }

    List<Order> list(UUID tenantId, String status, int limit, long offset) {
        List<Object> params = new ArrayList<>(List.of(tenantId));
        String where = " WHERE tenant_id = ?";
        if (status != null) {
            where += " AND status = ?";
            params.add(status);
        }
        params.add(limit);
        params.add(offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM customer_order" + where
                        + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?")
                .params(params).query(MAPPER).list();
    }

    long count(UUID tenantId, String status) {
        return status == null
                ? jdbc.sql("SELECT count(*) FROM customer_order WHERE tenant_id = ?").param(tenantId)
                        .query(Long.class).single()
                : jdbc.sql("SELECT count(*) FROM customer_order WHERE tenant_id = ? AND status = ?").param(tenantId)
                        .param(status).query(Long.class).single();
    }

    /** Pedidos no anonimizados con ese codigo (modo busqueda por codigo, sin tenant). */
    List<Order> findByCode(String code) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM customer_order WHERE code = ? LIMIT 10")
                .param(code).query(MAPPER).list();
    }

    /** Enlace nuevo por reenvio, como mucho uno cada {@code notBefore}. Devuelve si se roto. */
    boolean rotateTokenForResend(UUID tenantId, UUID id, String tokenHash, Instant now, Instant notBefore) {
        return jdbc.sql("UPDATE customer_order SET access_token_hash = ?, link_resent_at = ? WHERE id = ? AND tenant_id = ? "
                        + "AND anonymized_at IS NULL AND (link_resent_at IS NULL OR link_resent_at <= ?)")
                .param(tokenHash).param(utc(now)).param(id).param(tenantId).param(utc(notBefore)).update() == 1;
    }

    void rotateToken(UUID tenantId, UUID id, String tokenHash) {
        jdbc.sql("UPDATE customer_order SET access_token_hash = ? WHERE id = ? AND tenant_id = ?")
                .param(tokenHash).param(id).param(tenantId).update();
    }

    Order changeStatus(UUID tenantId, UUID id, String status, String rejectReason, Instant closedAt) {
        return jdbc.sql("UPDATE customer_order SET status = ?, reject_reason = coalesce(?, reject_reason), closed_at = ? "
                        + "WHERE id = ? AND tenant_id = ? RETURNING " + COLUMNS)
                .param(status).param(rejectReason).param(utc(closedAt)).param(id).param(tenantId)
                .query(MAPPER).single();
    }

    /** Pago aprobado: pasa a esperar la confirmacion de la libreria con un plazo nuevo. */
    Order awaitConfirmation(UUID tenantId, UUID id, Instant expiresAt) {
        return jdbc.sql("UPDATE customer_order SET status = 'REQUESTED', expires_at = ? WHERE id = ? AND tenant_id = ? "
                        + "RETURNING " + COLUMNS)
                .param(utc(expiresAt)).param(id).param(tenantId).query(MAPPER).single();
    }

    // ---------------------------------------------------------------- pagos

    Payment insertPayment(UUID tenantId, UUID orderId, String kind, BigDecimal amount, String currency, UUID key,
                          String reference, String status) {
        return jdbc.sql("INSERT INTO order_payment (tenant_id, order_id, kind, amount, currency, idempotency_key, "
                        + "provider_reference, status, data_origin) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING "
                        + PAYMENT_COLUMNS)
                .param(tenantId).param(orderId).param(kind).param(amount).param(currency).param(key).param(reference)
                .param(status).param(DataOrigin.SYNTHETIC).query(PAYMENT).single();
    }

    List<Payment> payments(UUID orderId) {
        return jdbc.sql("SELECT " + PAYMENT_COLUMNS + " FROM order_payment WHERE order_id = ? ORDER BY created_at, id")
                .param(orderId).query(PAYMENT).list();
    }

    Optional<Payment> findPayment(UUID tenantId, UUID orderId, UUID paymentId) {
        return jdbc.sql("SELECT " + PAYMENT_COLUMNS + " FROM order_payment WHERE id = ? AND order_id = ? AND tenant_id = ? "
                        + "FOR UPDATE")
                .param(paymentId).param(orderId).param(tenantId).query(PAYMENT).optional();
    }

    Optional<Payment> findPaymentByKey(UUID tenantId, UUID key) {
        return jdbc.sql("SELECT " + PAYMENT_COLUMNS + " FROM order_payment WHERE tenant_id = ? AND idempotency_key = ?")
                .param(tenantId).param(key).query(PAYMENT).optional();
    }

    /** Comision simulada de un pago online aprobado: una sola vez (no se reescribe si cambia la tasa). */
    void recordCommission(UUID tenantId, UUID paymentId, BigDecimal rate, Instant approvedAt) {
        jdbc.sql("UPDATE order_payment SET approved_at = ?, commission_rate = ?, "
                        + "commission_amount = round(amount * ? / 100, 2) WHERE id = ? AND tenant_id = ? "
                        + "AND kind = 'ONLINE' AND status = 'APPROVED' AND commission_rate IS NULL")
                .param(utc(approvedAt)).param(rate).param(rate).param(paymentId).param(tenantId).update();
    }

    Payment updatePayment(UUID tenantId, UUID id, String status, Instant refundedAt) {
        return jdbc.sql("UPDATE order_payment SET status = ?, refunded_at = ? WHERE id = ? AND tenant_id = ? RETURNING "
                        + PAYMENT_COLUMNS)
                .param(status).param(utc(refundedAt)).param(id).param(tenantId).query(PAYMENT).single();
    }

    /** Borra los datos del adulto y el enlace (el pedido queda como registro comercial anonimo). */
    int anonymize(UUID tenantId, UUID id, Instant now) {
        return jdbc.sql("UPDATE customer_order SET buyer_name = NULL, buyer_email = NULL, buyer_phone = NULL, "
                        + "access_token_hash = NULL, anonymized_at = ? WHERE id = ? AND tenant_id = ? "
                        + "AND anonymized_at IS NULL AND closed_at IS NOT NULL")
                .param(utc(now)).param(id).param(tenantId).update();
    }

    // ---------------------------------------------------------------- mantenimiento (sin datos personales)

    List<Due> dueForExpiry(Instant now, int limit) {
        return jdbc.sql("SELECT id, tenant_id FROM customer_order WHERE status IN ('REQUESTED', 'AWAITING_DEPOSIT', "
                        + "'AWAITING_ONLINE_PAYMENT') AND expires_at <= ? "
                        + "ORDER BY expires_at LIMIT ?")
                .param(utc(now)).param(limit)
                .query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class))).list();
    }

    List<Due> dueForAnonymization(Instant closedBefore, int limit) {
        return jdbc.sql("SELECT id, tenant_id FROM customer_order WHERE anonymized_at IS NULL AND closed_at IS NOT NULL "
                        + "AND closed_at <= ? ORDER BY closed_at LIMIT ?")
                .param(utc(closedBefore)).param(limit)
                .query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class))).list();
    }

    private static OffsetDateTime utc(Instant value) {
        return value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
