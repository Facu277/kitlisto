package com.kitlisto.audit;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditEventTest {

    @Test
    void rejectsSensitiveOrMalformedMetadataKeys() {
        for (String key : List.of("password", "access_token", "Cookie", "session_id", "password_hash", "Bad Key", "")) {
            assertThatThrownBy(() -> AuditEvent.of("X", AuditOutcome.SUCCESS, null, null, null, null, Map.of(key, "v")))
                    .as(key).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsKeysThatNamePersonalDataOrFreeText() {
        for (String key : List.of("email", "phone", "telefono", "name", "nombre", "message", "mensaje", "body", "dni",
                "cuit", "address", "direccion", "customer_email", "product_name", "contact_phone", "message_body")) {
            assertThatThrownBy(() -> AuditEvent.of("X", AuditOutcome.SUCCESS, null, null, null, null, Map.of(key, "v")))
                    .as(key).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void acceptsTheAllowedKeysUsedByTheApplication() {
        AuditEvent event = AuditEvent.of("X", AuditOutcome.SUCCESS, null, null, null, null,
                Map.of("email_hmac", "abc", "ip", "10.0.0.0/24", "user_agent", "JUnit", "sku", "S-1", "reason", "r",
                        "scope", "ip", "changed_fields", List.of("price")));
        assertThat(event.metadata()).containsKeys("email_hmac", "ip", "user_agent", "sku", "reason", "scope", "changed_fields");
    }

    @Test
    void truncatesLongValuesAndKeepsListsAndNumbers() {
        AuditEvent event = AuditEvent.of("X", AuditOutcome.SUCCESS, null, null, null, null,
                Map.of("note", "a".repeat(900), "fields", List.of("name", "price"), "count", 3));
        assertThat((String) event.metadata().get("note")).hasSize(AuditEvent.MAX_VALUE_LENGTH);
        assertThat(event.metadata()).containsEntry("fields", List.of("name", "price")).containsEntry("count", 3);
    }

    @Test
    void nullMetadataBecomesEmpty() {
        assertThat(AuditEvent.of("X", AuditOutcome.DENIED, null, null, null, null, null).metadata()).isEmpty();
    }

    @Test
    void shortFactoryInfersTheActorTypeAndTheExplicitFactoryOverridesIt() {
        UUID user = UUID.randomUUID();
        assertThat(AuditEvent.of("X", AuditOutcome.SUCCESS, null, user, null, null, Map.of()).actorType())
                .isEqualTo(ActorType.USER);
        assertThat(AuditEvent.of("X", AuditOutcome.SUCCESS, null, null, null, null, Map.of()).actorType())
                .isEqualTo(ActorType.GUEST);
        assertThat(AuditEvent.of("X", AuditOutcome.FAILURE, ActorType.GUEST, null, user, null, null, Map.of()).actorType())
                .as("usuario conocido pero sin autenticar").isEqualTo(ActorType.GUEST);
        assertThat(AuditEvent.of("JOB", AuditOutcome.SUCCESS, ActorType.SYSTEM, null, null, null, null, Map.of()).actorType())
                .isEqualTo(ActorType.SYSTEM);
    }

    @Test
    void actorTypeIsMandatory() {
        assertThatThrownBy(() -> new AuditEvent("X", AuditOutcome.SUCCESS, null, null, null, null, null, Map.of()))
                .isInstanceOf(NullPointerException.class);
    }
}
