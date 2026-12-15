package com.kitlisto.shared;

/** Codigos estables de error (propiedad {@code code} de Problem Details). Son contrato de API: no renombrar. */
public final class ErrorCodes {

    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    public static final String BAD_REQUEST = "BAD_REQUEST";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String SKU_DUPLICATE = "SKU_DUPLICATE";
    public static final String PRODUCT_ARCHIVED = "PRODUCT_ARCHIVED";
    public static final String IMPORT_INVALID = "IMPORT_INVALID";
    public static final String IMPORT_TOO_LARGE = "IMPORT_TOO_LARGE";
    public static final String MAPPING_INVALID = "MAPPING_INVALID";
    public static final String MAPPING_CONFLICT = "MAPPING_CONFLICT";
    public static final String LIST_VERSION_NOT_CURRENT = "LIST_VERSION_NOT_CURRENT";
    public static final String OFFER_INVALID = "OFFER_INVALID";
    public static final String OFFER_NOT_EDITABLE = "OFFER_NOT_EDITABLE";
    public static final String OFFER_NOT_READY = "OFFER_NOT_READY";
    public static final String INVALID_OFFER_TRANSITION = "INVALID_OFFER_TRANSITION";
    public static final String STOCK_CHANGED = "STOCK_CHANGED";
    public static final String MARKETPLACE_RATE_LIMITED = "MARKETPLACE_RATE_LIMITED";
    public static final String NOT_ENOUGH_STOCK = "NOT_ENOUGH_STOCK";
    public static final String OFFER_CHANGED = "OFFER_CHANGED";
    public static final String OFFER_NOT_ORDERABLE = "OFFER_NOT_ORDERABLE";
    public static final String INVALID_ORDER_TRANSITION = "INVALID_ORDER_TRANSITION";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String ORDER_RATE_LIMITED = "ORDER_RATE_LIMITED";
    public static final String ORDER_INVALID = "ORDER_INVALID";
    public static final String PAYMENT_IN_PROGRESS = "PAYMENT_IN_PROGRESS";
    public static final String CONVERSATION_CLOSED = "CONVERSATION_CLOSED";
    public static final String MESSAGE_INVALID = "MESSAGE_INVALID";
    public static final String INQUIRY_INVALID = "INQUIRY_INVALID";
    public static final String INQUIRY_LIMIT = "INQUIRY_LIMIT";
    public static final String INQUIRY_RATE_LIMITED = "INQUIRY_RATE_LIMITED";
    public static final String LIST_NOT_AVAILABLE = "LIST_NOT_AVAILABLE";
    public static final String STORE_DUPLICATE = "STORE_DUPLICATE";
    public static final String STORE_ARCHIVED = "STORE_ARCHIVED";
    public static final String ACADEMIC_YEAR_DUPLICATE = "ACADEMIC_YEAR_DUPLICATE";
    public static final String GRADE_DUPLICATE = "GRADE_DUPLICATE";
    public static final String LIST_DUPLICATE = "LIST_DUPLICATE";
    public static final String LIST_NOT_ACTIVE = "LIST_NOT_ACTIVE";
    public static final String DRAFT_NOT_FOUND = "DRAFT_NOT_FOUND";
    public static final String DRAFT_EXISTS = "DRAFT_EXISTS";
    public static final String DRAFT_EMPTY = "DRAFT_EMPTY";
    public static final String NOTHING_PUBLISHED = "NOTHING_PUBLISHED";
    public static final String REVISION_CONFLICT = "REVISION_CONFLICT";
    public static final String INSTITUTION_NOT_VERIFIED = "INSTITUTION_NOT_VERIFIED";
    public static final String AUTH_INVALID_CREDENTIALS = "AUTH_INVALID_CREDENTIALS";
    public static final String AUTH_RATE_LIMITED = "AUTH_RATE_LIMITED";
    public static final String AUTH_MFA_REQUIRED = "AUTH_MFA_REQUIRED";
    public static final String MFA_INVALID = "MFA_INVALID";
    public static final String MFA_ALREADY_ENABLED = "MFA_ALREADY_ENABLED";
    public static final String INVITATION_INVALID = "INVITATION_INVALID";
    public static final String INVITATION_NOT_PENDING = "INVITATION_NOT_PENDING";
    public static final String PASSWORD_INVALID = "PASSWORD_INVALID";
    public static final String ACCOUNT_RATE_LIMITED = "ACCOUNT_RATE_LIMITED";
    public static final String SLUG_TAKEN = "SLUG_TAKEN";
    public static final String EMAIL_IN_USE = "EMAIL_IN_USE";
    public static final String INVALID_TENANT_TRANSITION = "INVALID_TENANT_TRANSITION";
    public static final String USER_NOT_MANAGEABLE = "USER_NOT_MANAGEABLE";
    /** 6b: denuncias y moderacion. */
    public static final String CONVERSATION_EMPTY = "CONVERSATION_EMPTY";
    public static final String REPORT_NOT_OPEN = "REPORT_NOT_OPEN";
    /** 6c: planes simulados. */
    public static final String PLAN_LIMIT_REACHED = "PLAN_LIMIT_REACHED";
    public static final String PLAN_FEATURE_UNAVAILABLE = "PLAN_FEATURE_UNAVAILABLE";
    public static final String CSRF_INVALID = "CSRF_INVALID";
    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
    public static final String TENANT_NOT_ALLOWED = "TENANT_NOT_ALLOWED";
    public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    public static final String NOT_ACCEPTABLE = "NOT_ACCEPTABLE";
    public static final String UNSUPPORTED_MEDIA_TYPE = "UNSUPPORTED_MEDIA_TYPE";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    public static final String SERVICE_BUSY = "SERVICE_BUSY";

    private ErrorCodes() {
    }

    /** Codigo por defecto para errores generados por el framework segun su estado HTTP. */
    public static String forStatus(int status) {
        return switch (status) {
            case 400 -> BAD_REQUEST;
            case 401 -> UNAUTHENTICATED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 503 -> SERVICE_BUSY;
            default -> status >= 500 ? INTERNAL_ERROR : "HTTP_" + status;
        };
    }
}
