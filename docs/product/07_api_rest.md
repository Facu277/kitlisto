# API REST propuesta

> Contrato vigente: `docs/api/openapi.json` (verificado por `OpenApiContractIT`). Este documento es la propuesta inicial.

Base `/api/v1`, JSON, validación server-side, paginación y errores uniformes (Problem Details).

## Auth
POST `/auth/register`, `/auth/login`, `/auth/logout`, `/auth/refresh`; GET `/auth/me`.

## Instituciones/listas
POST `/institutions`; GET/PATCH `/institutions/me`; POST/GET `/institutions/me/lists`; GET/PATCH `/institutions/me/lists/{id}`; POST `/institutions/me/lists/{id}/submit|publish|archive`.

## Catálogo librería
GET/POST `/bookstore/catalog/products`; GET/PATCH/DELETE `/bookstore/catalog/products/{id}`; POST `/bookstore/catalog/imports/preview|commit`.

## Kits/ofertas
GET `/bookstore/school-lists`; POST `/bookstore/kits`; PATCH `/bookstore/kits/{id}`; POST `/bookstore/kits/{id}/items`; POST `/bookstore/offers`; PATCH `/bookstore/offers/{id}`; POST `/bookstore/offers/{id}/publish|pause`; PATCH `/bookstore/offers/{id}/stock`.

## Marketplace
GET `/marketplace/institutions`, `/marketplace/school-lists`, `/marketplace/offers`; GET `/marketplace/offers/{id}`.

## Pedidos/pagos
POST `/orders`; GET `/orders/{id}`; GET `/bookstore/orders`; POST `/bookstore/orders/{id}/confirm|reject|prepare|ready|complete`; POST `/orders/{id}/cancel`; POST `/orders/{id}/payments`.

## Mensajería/admin
POST `/conversations`; GET `/conversations`; GET/POST `/conversations/{id}/messages`; POST `/conversations/{id}/read`; endpoints `/admin/*` para verificación, moderación y auditoría.

No aceptar tenant, precio, total o estado como autoridad desde frontend. Usar idempotency key en órdenes/pagos. Los endpoints definitivos se ajustan al diseñar casos de uso.
