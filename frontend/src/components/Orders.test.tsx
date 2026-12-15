import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { PublicOfferDetail } from "@/lib/marketplace";
import { availableActions, type BookstoreOrderDetail, type PublicOrder } from "@/lib/orders";
import { CSRF, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { BookstoreOrderList, BookstoreOrderPanel, BuyerOrder, OrderForm } from "./Orders";

const TOKEN = "T".repeat(43);

const DETAIL: PublicOfferDetail = {
  offer: {
    id: "o1",
    title: "Kit Sala de 4",
    seller: { name: "Librería Ejemplo", slug: "libreria-ejemplo" },
    price: "2000.00",
    currency: "ARS",
    deposit: null,
    payAtStore: true,
    payOnline: false,
    available: true,
    validUntil: "2027-03-31",
    mandatoryCovered: 2,
    mandatoryTotal: 2,
    optionalCovered: 0,
    optionalTotal: 1,
    pickupCities: ["Ciudad Ejemplo"],
  },
  description: null,
  validFrom: null,
  publishedAt: "2026-12-10T00:00:00Z",
  list: {
    versionId: "v1",
    institutionName: "Escuela Ejemplo",
    institutionSlug: "escuela-ejemplo",
    year: 2027,
    level: "INICIAL",
    gradeName: "Sala de 4",
    division: null,
    versionNumber: 1,
    publishedAt: "2026-12-01T00:00:00Z",
    itemCount: 1,
    offerCount: 1,
  },
  stores: [
    {
      id: "s1",
      name: "Centro",
      addressLine: "Calle Ficticia 1",
      city: "Ciudad Ejemplo",
      province: "JUJUY",
      pickupNotes: null,
    },
  ],
  items: [],
};

const ORDER: PublicOrder = {
  code: "KL-0A1B2C3D",
  status: "REQUESTED",
  quantity: 2,
  paymentMethod: "PAY_AT_STORE",
  offerTitle: "Kit Sala de 4",
  sellerName: "Librería Ejemplo",
  unitPrice: "2000.00",
  total: "4000.00",
  currency: "ARS",
  listLabel: "Escuela Ejemplo · Sala de 4 · 2027",
  pickup: { name: "Centro", address: "Calle Ficticia 1, Ciudad Ejemplo, JUJUY", notes: null },
  buyer: { name: "Adulto Ficticio", email: "adulto@example.test", phone: null },
  createdAt: "2027-02-01T12:00:00Z",
  expiresAt: "2027-02-03T12:00:00Z",
  cancellable: true,
  rejectReason: null,
  payment: { payNow: "0.00", payAtStore: "4000.00", paid: "0.00", attempts: [] },
  items: [
    {
      position: 1,
      category: "CUADERNOS",
      description: "Cuaderno ficticio",
      mandatory: true,
      requestedQuantity: 2,
      productName: "Cuaderno A",
      productBrand: null,
      productQuantity: 2,
    },
  ],
};

afterEach(() => {
  vi.unstubAllGlobals();
});

function headersOf(init: RequestInit): Record<string, string> {
  return (init.headers ?? {}) as Record<string, string>;
}

describe("OrderForm", () => {
  it("pide nombre y un contacto, envía con Idempotency-Key y muestra el enlace privado", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/orders": json(201, { accessToken: TOKEN, replayed: false, order: ORDER }),
    });
    render(<OrderForm detail={DETAIL} />);

    await userEvent.click(screen.getByRole("button", { name: "Reservar" }));
    expect(screen.getByRole("alert")).toHaveTextContent("nombre del adulto");
    await userEvent.type(screen.getByLabelText("Nombre y apellido"), "Adulto Ficticio");
    await userEvent.click(screen.getByRole("button", { name: "Reservar" }));
    expect(screen.getByRole("alert")).toHaveTextContent("email o un teléfono");
    await userEvent.type(screen.getByLabelText("Email"), "adulto@example.test");
    await userEvent.selectOptions(screen.getByLabelText("Cantidad de kits"), "2");
    expect(screen.getByText(/Total:/)).toHaveTextContent("4.000,00");
    await userEvent.click(screen.getByRole("button", { name: "Reservar" }));
    expect(screen.getByRole("alert")).toHaveTextContent("aceptar las condiciones");
    expect(calls).toHaveLength(0);

    await userEvent.click(screen.getByRole("checkbox", { name: "Acepto las condiciones de la reserva" }));
    await userEvent.click(screen.getByRole("button", { name: "Reservar" }));

    expect(await screen.findByRole("heading", { name: "Pedido KL-0A1B2C3D enviado" })).toBeInTheDocument();
    const post = calls.find((c) => c.method === "POST")!;
    expect(headersOf(post.init)["Idempotency-Key"]).toMatch(/^[0-9a-f-]{36}$/);
    expect(JSON.parse(post.init.body as string)).toEqual({
      offerId: "o1",
      storeId: "s1",
      quantity: 2,
      paymentMethod: "PAY_AT_STORE",
      buyerName: "Adulto Ficticio",
      buyerEmail: "adulto@example.test",
      buyerPhone: null,
      acceptTerms: true,
    });
    expect(screen.getByLabelText("Enlace privado del pedido")).toHaveValue(
      `${window.location.origin}/kits/pedido/${TOKEN}`,
    );
    expect(screen.getByRole("link", { name: "Ver mi pedido" })).toHaveAttribute("href", `/kits/pedido/${TOKEN}`);
  });

  it("muestra el mensaje del backend y no ofrece reservar sin stock o sin pago en el local", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/orders": problem(409, "NOT_ENOUGH_STOCK"),
    });
    const { unmount } = render(<OrderForm detail={DETAIL} />);
    await userEvent.type(screen.getByLabelText("Nombre y apellido"), "Adulto Ficticio");
    await userEvent.type(screen.getByLabelText("Teléfono"), "3884000000");
    await userEvent.click(screen.getByRole("checkbox"));
    await userEvent.click(screen.getByRole("button", { name: "Reservar" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("No quedan suficientes kits");
    unmount();

    const { unmount: u2 } = render(<OrderForm detail={{ ...DETAIL, offer: { ...DETAIL.offer, available: false } }} />);
    expect(screen.queryByRole("button", { name: "Reservar" })).not.toBeInTheDocument();
    u2();
    render(<OrderForm detail={{ ...DETAIL, offer: { ...DETAIL.offer, payAtStore: false, payOnline: false } }} />);
    expect(screen.getByText(/no tiene formas de pago disponibles/)).toBeInTheDocument();
  });

  it("deja elegir seña u online, estima lo que se paga ahora y lleva a pagar", async () => {
    const awaiting: PublicOrder = {
      ...ORDER,
      status: "AWAITING_DEPOSIT",
      paymentMethod: "DEPOSIT",
      payment: { payNow: "1000.00", payAtStore: "3000.00", paid: "0.00", attempts: [] },
    };
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/orders": json(201, { accessToken: TOKEN, replayed: false, order: awaiting }),
    });
    const offer = { ...DETAIL.offer, deposit: { type: "PERCENT" as const, value: "25" }, payOnline: true };
    render(<OrderForm detail={{ ...DETAIL, offer }} />);

    expect(screen.getByRole("radio", { name: "Pago en el local al retirar" })).toBeChecked();
    await userEvent.selectOptions(screen.getByLabelText("Cantidad de kits"), "2");
    await userEvent.click(screen.getByRole("radio", { name: "Seña ahora y el resto en el local" }));
    expect(screen.getByText(/Total:/)).toHaveTextContent(/pagás ahora \$\s?1\.000,00 y en el local \$\s?3\.000,00/);
    expect(screen.getByText(/se reembolsa todo lo pagado/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole("radio", { name: "Pago online del total" }));
    expect(screen.getByText(/Total:/)).toHaveTextContent(/pagás ahora \$\s?4\.000,00/);
    await userEvent.click(screen.getByRole("radio", { name: "Seña ahora y el resto en el local" }));

    await userEvent.type(screen.getByLabelText("Nombre y apellido"), "Adulto Ficticio");
    await userEvent.type(screen.getByLabelText("Email"), "adulto@example.test");
    await userEvent.click(screen.getByRole("checkbox"));
    await userEvent.click(screen.getByRole("button", { name: "Reservar" }));

    expect(await screen.findByText(/en los próximos 10 minutos/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Ver mi pedido y pagar" })).toHaveAttribute(
      "href",
      `/kits/pedido/${TOKEN}`,
    );
    const body = JSON.parse(calls.find((c) => c.method === "POST")!.init.body as string);
    expect(body.paymentMethod).toBe("DEPOSIT");
    expect(body).not.toHaveProperty("payNow");
  });
});

describe("BuyerOrder", () => {
  it("muestra el pedido con el token en una cabecera y permite cancelarlo", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/orders/current": json(200, ORDER),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/orders/current/cancel": json(200, {
        ...ORDER,
        status: "CANCELLED",
        cancellable: false,
        expiresAt: null,
      }),
    });
    render(<BuyerOrder token={TOKEN} />);

    expect(await screen.findByRole("heading", { name: "Pedido KL-0A1B2C3D" })).toBeInTheDocument();
    expect(screen.getByText("Pendiente de confirmación")).toBeInTheDocument();
    expect(headersOf(calls[0]!.init)["X-Order-Token"]).toBe(TOKEN);
    expect(calls.every((c) => !c.url.includes(TOKEN))).toBe(true);
    expect(within(screen.getByRole("table")).getByText("Cuaderno A × 2")).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "Cancelar pedido" }));
    await userEvent.click(screen.getByRole("button", { name: "Sí, cancelar" }));
    expect(await screen.findByText("Cancelado", { selector: "strong" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancelar pedido" })).not.toBeInTheDocument();
  });

  it("simula el pago: rechazado, pendiente y luego aprobado, sin datos de tarjeta", async () => {
    const base: PublicOrder = {
      ...ORDER,
      status: "AWAITING_ONLINE_PAYMENT",
      paymentMethod: "ONLINE",
      expiresAt: new Date(Date.now() + 10 * 60 * 1000).toISOString(),
      payment: { payNow: "4000.00", payAtStore: "0.00", paid: "0.00", attempts: [] },
    };
    const attempt = (status: string) => ({
      id: "p1",
      kind: "ONLINE",
      amount: "4000.00",
      status,
      createdAt: ORDER.createdAt,
      updatedAt: ORDER.createdAt,
    });
    const pending = { ...base, payment: { ...base.payment, attempts: [attempt("PENDING")] } };
    const approved = {
      ...base,
      status: "REQUESTED",
      expiresAt: "2027-02-03T12:00:00Z",
      payment: { ...base.payment, paid: "4000.00", attempts: [attempt("APPROVED")] },
    };
    const { calls } = installFakeFetch({
      "GET /api/v1/orders/current": json(200, base),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/orders/current/payments": json(200, pending),
      "POST /api/v1/orders/current/payments/p1/resolve": json(200, approved),
    });
    render(<BuyerOrder token={TOKEN} />);

    expect(await screen.findByRole("heading", { name: "Pago simulado — no se mueve dinero real" })).toBeInTheDocument();
    expect(screen.queryByLabelText(/tarjeta/i)).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Dejar pendiente" }));
    expect(await screen.findByText("Hay un pago pendiente.")).toBeInTheDocument();
    const pay = calls.find((c) => c.url.endsWith("/orders/current/payments"))!;
    expect(JSON.parse(pay.init.body as string)).toEqual({ outcome: "PENDING" });
    expect(headersOf(pay.init)["X-Order-Token"]).toBe(TOKEN);
    expect(headersOf(pay.init)["Idempotency-Key"]).toMatch(/^[0-9a-f-]{36}$/);

    await userEvent.click(screen.getByRole("button", { name: "Aprobar pago pendiente" }));
    expect(await screen.findByText("Pendiente de confirmación")).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: /Pago simulado/ })).not.toBeInTheDocument();
    expect(screen.getByText(/Pago simulado de .*: Aprobado/)).toBeInTheDocument();
    expect(calls.every((c) => !c.url.includes(TOKEN))).toBe(true);
  });

  it("no consulta la API con un enlace mal formado y explica si no existe", async () => {
    const { calls } = installFakeFetch({ "GET /api/v1/orders/current": problem(404, "NOT_FOUND") });
    const { unmount } = render(<BuyerOrder token="corto" />);
    expect(screen.getByRole("alert")).toHaveTextContent("No encontramos un pedido");
    expect(calls).toHaveLength(0);
    unmount();
    render(<BuyerOrder token={TOKEN} />);
    expect(await screen.findByRole("alert")).toHaveTextContent("No encontramos un pedido");
  });
});

describe("pedidos de la librería", () => {
  const DETAIL_BOOKSTORE: BookstoreOrderDetail = {
    id: "ord1",
    code: ORDER.code,
    status: "REQUESTED",
    quantity: 2,
    paymentMethod: "PAY_AT_STORE",
    offerId: "o1",
    offerTitle: ORDER.offerTitle,
    unitPrice: "2000.00",
    total: "4000.00",
    currency: "ARS",
    listLabel: ORDER.listLabel,
    pickup: ORDER.pickup,
    buyer: ORDER.buyer,
    anonymized: false,
    rejectReason: null,
    createdAt: ORDER.createdAt,
    updatedAt: ORDER.createdAt,
    expiresAt: ORDER.expiresAt,
    closedAt: null,
    payment: ORDER.payment,
    whatsappUrl: null,
    items: ORDER.items,
  };

  it("las acciones dependen del estado y del rol", () => {
    expect(availableActions("REQUESTED", true)).toEqual(["confirm", "reject"]);
    expect(availableActions("REQUESTED", false)).toEqual([]);
    expect(availableActions("CONFIRMED", false)).toEqual(["prepare", "ready"]);
    expect(availableActions("READY_FOR_PICKUP", false)).toEqual(["complete"]);
    expect(availableActions("CANCELLED", true)).toEqual([]);
  });

  it("lista pedidos y filtra por estado", async () => {
    const page = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 });
    const { calls } = installFakeFetch({
      "GET /api/v1/bookstore/orders?page=0&size=20": json(
        200,
        page([{ ...DETAIL_BOOKSTORE, buyerName: "Adulto Ficticio", storeName: "Centro" }]),
      ),
      "GET /api/v1/bookstore/orders?page=0&size=20&status=COMPLETED": json(200, page([])),
      "GET /api/v1/bookstore/messages/unread": json(200, { total: 2, orders: [{ orderId: "ord1", unread: 2 }] }),
    });
    render(<BookstoreOrderList />);
    expect(await screen.findByRole("link", { name: ORDER.code })).toHaveAttribute("href", "/orders/ord1");
    expect(await screen.findByText("2 mensajes nuevos")).toBeInTheDocument();
    await userEvent.selectOptions(screen.getByLabelText("Estado"), "COMPLETED");
    expect(await screen.findByText("No hay pedidos en ese estado.")).toBeInTheDocument();
    expect(calls.filter((c) => c.url.includes("/bookstore/orders"))).toHaveLength(2);
  });

  it("la persona propietaria rechaza con motivo; el personal no ve confirmar ni rechazar", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/bookstore/orders/ord1": json(200, DETAIL_BOOKSTORE),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/bookstore/orders/ord1/reject": json(200, {
        ...DETAIL_BOOKSTORE,
        status: "REJECTED",
        rejectReason: "Sin un artículo",
        expiresAt: null,
      }),
    });
    const { unmount } = render(<BookstoreOrderPanel orderId="ord1" isOwner={false} />);
    expect(await screen.findByText("adulto@example.test", { exact: false })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Confirmar pedido" })).not.toBeInTheDocument();
    expect(screen.getByText(/Solo la persona propietaria/)).toBeInTheDocument();
    unmount();

    render(<BookstoreOrderPanel orderId="ord1" isOwner />);
    await userEvent.click(await screen.findByRole("button", { name: "Rechazar" }));
    await userEvent.type(screen.getByLabelText(/Motivo/), "Sin un artículo");
    await userEvent.click(screen.getByRole("button", { name: "Confirmar rechazo" }));
    expect(await screen.findByText("Motivo del rechazo: Sin un artículo")).toBeInTheDocument();
    const post = calls.find((c) => c.method === "POST")!;
    expect(JSON.parse(post.init.body as string)).toEqual({ reason: "Sin un artículo" });
  });
});
