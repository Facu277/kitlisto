// Valores sintéticos que las pruebas E2E escriben en la interfaz y que NUNCA deben aparecer en los logs
// del backend ni del frontend (privacidad: el email simulado no lleva el cuerpo de los mensajes).
export const BUYER_NAME = "Adulto Ficticio E2E";
export const BUYER_EMAIL = "comprador-e2e@example.test";
export const BUYER_PHONE = "3880000000";
export const MESSAGE_FROM_BUYER = "Consulta ficticia E2E sobre el retiro";
export const MESSAGE_FROM_BOOKSTORE = "Respuesta ficticia E2E de la librería";

// Cuenta nueva que el admin da de alta y se activa con el enlace del buzón simulado (6e).
export const NEW_OWNER_EMAIL = "owner-e2e-alta@example.test";
export const NEW_OWNER_PASSWORD = "Activada-E2E-Sintetica-789";

export const LOG_FORBIDDEN = [
  BUYER_NAME,
  BUYER_EMAIL,
  BUYER_PHONE,
  MESSAGE_FROM_BUYER,
  MESSAGE_FROM_BOOKSTORE,
  NEW_OWNER_EMAIL,
  NEW_OWNER_PASSWORD,
];
