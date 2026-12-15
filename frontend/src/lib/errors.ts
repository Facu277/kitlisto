import { ApiError } from "./api";

/** Mensajes por código estable del backend (Problem Details `code`). */
const ERROR_MESSAGES: Record<string, string> = {
  UNAUTHENTICATED: "Tu sesión venció. Volvé a ingresar.",
  REVISION_CONFLICT: "La lista cambió desde que la abriste (quizás en otra pestaña). Recargala para ver la versión actual.",
  INSTITUTION_NOT_VERIFIED: "La institución todavía no está verificada: podés preparar listas, pero no publicarlas.",
  DRAFT_EMPTY: "Agregá al menos un artículo antes de publicar.",
  DRAFT_EXISTS: "La lista ya tiene un borrador en edición.",
  DRAFT_NOT_FOUND: "La lista no tiene un borrador en edición.",
  NOTHING_PUBLISHED: "La lista todavía no tiene una versión publicada.",
  LIST_NOT_ACTIVE: "La lista está archivada y no se puede modificar.",
  LIST_DUPLICATE: "Ya existe una lista para ese ciclo, sala o grado y división.",
  ACADEMIC_YEAR_DUPLICATE: "Ese ciclo lectivo ya existe.",
  GRADE_DUPLICATE: "Ya existe una sala o grado con ese nombre en ese nivel.",
  SKU_DUPLICATE: "Ya existe un producto con ese SKU en tu catálogo.",
  PRODUCT_ARCHIVED: "El producto está archivado y no se puede modificar.",
  MAPPING_INVALID: "Revisá los productos elegidos: deben ser de tu catálogo, estar activos y no repetirse.",
  MAPPING_CONFLICT: "Otro cambio modificó este artículo al mismo tiempo. Recargá la página e intentá de nuevo.",
  LIST_VERSION_NOT_CURRENT: "La institución publicó una versión más nueva: esta ya no se puede modificar.",
  OFFER_INVALID: "Revisá los datos de la oferta: alguno no es válido.",
  OFFER_NOT_EDITABLE: "Solo se editan ofertas en borrador o pausadas. Pausá la oferta para cambiar el kit o el precio.",
  OFFER_NOT_READY: "A la oferta le faltan datos para publicarse.",
  INVALID_OFFER_TRANSITION: "Esa acción no está disponible en el estado actual de la oferta. Recargala.",
  STOCK_CHANGED: "El stock cambió desde que lo viste. Recargá la oferta para ver el valor actual.",
  LIST_NOT_AVAILABLE: "La lista escolar ya no está disponible: no se puede modificar el kit.",
  STORE_DUPLICATE: "Ya existe una sucursal activa con ese nombre.",
  STORE_ARCHIVED: "La sucursal está archivada y no se puede modificar.",
  NOT_ENOUGH_STOCK: "No quedan suficientes kits de esta oferta. Probá con menos unidades o con otra oferta.",
  OFFER_CHANGED: "La oferta cambió desde que la abriste. Recargá la página para ver el kit y el precio actuales.",
  OFFER_NOT_ORDERABLE: "Esta oferta ya no se puede pedir desde KitListo. Consultá en la sucursal o elegí otra.",
  IDEMPOTENCY_CONFLICT: "Esta solicitud ya se usó para otro pedido. Recargá la página e intentá de nuevo.",
  PAYMENT_IN_PROGRESS: "Hay un pago pendiente: resolvelo antes de intentar otro.",
  CONVERSATION_CLOSED: "La conversación está cerrada.",
  MESSAGE_INVALID: "El mensaje debe tener entre 1 y 1000 caracteres.",
  ORDER_INVALID: "Revisá los datos del pedido.",
  INQUIRY_INVALID: "Revisá los datos de la consulta.",
  INQUIRY_LIMIT: "Ya tenés 3 consultas abiertas con esta librería. Seguí la conversación desde sus enlaces.",
  INQUIRY_RATE_LIMITED: "Hiciste muchas consultas seguidas. Esperá un rato y volvé a intentar.",
  ORDER_RATE_LIMITED: "Hiciste muchos pedidos o consultas seguidas. Esperá unos minutos y volvé a intentar.",
  SLUG_TAKEN: "Ya existe una cuenta con ese identificador. Elegí otro.",
  EMAIL_IN_USE: "Ese email ya tiene una cuenta en KitListo.",
  INVALID_TENANT_TRANSITION: "La cuenta no está en un estado que permita ese cambio. Recargá la página.",
  INVITATION_NOT_PENDING: "La cuenta responsable ya está activa: no hay invitación para reenviar.",
  USER_NOT_MANAGEABLE: "Ese usuario no se puede gestionar desde acá o ya está en ese estado.",
  CONVERSATION_EMPTY: "Todavía no hay mensajes para denunciar.",
  PLAN_LIMIT_REACHED: "Llegaste al límite de 5 ofertas publicadas del plan Básico. Pausá o archivá otra para publicar esta.",
  PLAN_FEATURE_UNAVAILABLE: "El pago online está disponible en el plan Pro. Elegí pago en el local o seña.",
  REPORT_NOT_OPEN: "La denuncia ya está resuelta: los mensajes dejaron de estar disponibles.",
  PASSWORD_INVALID: "Revisá la contraseña: la actual debe ser correcta y la nueva tener entre 12 y 128 caracteres.",
  ACCOUNT_RATE_LIMITED: "Demasiados intentos. Esperá unos minutos y volvé a intentar.",
  MFA_INVALID: "El código no es válido. Revisá la hora del teléfono y probá con el código actual.",
  INVALID_ORDER_TRANSITION: "Esa acción no está disponible en el estado actual del pedido. Recargá la página.",
};

/** Mensaje para el usuario según el código estable del backend; nunca muestra detalles técnicos. */
export function errorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    if (error.code && ERROR_MESSAGES[error.code]) return ERROR_MESSAGES[error.code]!;
    if (error.status === 403) return "No tenés permiso para esta acción.";
    if (error.status === 404) return "No encontramos lo que buscabas.";
    if (error.status === 400) return "Revisá los datos ingresados.";
    if (error.status === 429) return "Demasiados intentos. Esperá un momento.";
  }
  return fallback;
}
