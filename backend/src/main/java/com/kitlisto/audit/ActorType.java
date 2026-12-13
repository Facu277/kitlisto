package com.kitlisto.audit;

/** Quien actua (coincide con audit_log_actor_type_chk): usuario autenticado, visitante sin autenticar o el sistema. */
public enum ActorType {
    USER, GUEST, SYSTEM
}
