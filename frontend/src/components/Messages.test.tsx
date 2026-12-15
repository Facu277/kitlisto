import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MessageThread } from "@/lib/messages";
import { CSRF, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { OrderConversation } from "./Messages";
import { ResendLinkForm } from "./Orders";

const TOKEN = "T".repeat(43);

const THREAD: MessageThread = {
  orderCode: "KL-0A1B2C3D",
  messages: [
    { id: "m1", author: "BUYER", body: "Consulta ficticia", createdAt: "2027-02-01T12:00:00Z" },
    { id: "m2", author: "BOOKSTORE", body: "<b>Respuesta</b>\nficticia", createdAt: "2027-02-01T12:05:00Z" },
  ],
  unread: 1,
  writable: true,
  writableUntil: null,
  moderationClosed: false,
};

afterEach(() => {
  vi.unstubAllGlobals();
});

function headersOf(init: RequestInit): Record<string, string> {
  return (init.headers ?? {}) as Record<string, string>;
}

describe("OrderConversation", () => {
  it("una parte denuncia con un motivo de la lista, ve el aviso de privacidad y no envía texto libre", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/bookstore/orders/o1/messages": json(200, { ...THREAD, unread: 0 }),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/bookstore/orders/o1/messages/report": json(201, {
        id: "r1",
        reason: "ACOSO",
        status: "OPEN",
        createdAt: "2027-02-01T12:10:00Z",
        replayed: false,
      }),
    });
    render(<OrderConversation side={{ kind: "bookstore", orderId: "o1" }} />);

    await userEvent.click(await screen.findByRole("button", { name: "Denunciar conversación" }));
    expect(screen.getByText(/la administración de KitListo podrá leer esta conversación/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Enviar denuncia" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Elegí un motivo");
    await userEvent.selectOptions(screen.getByLabelText("Motivo"), "ACOSO");
    await userEvent.click(screen.getByRole("button", { name: "Enviar denuncia" }));
    expect(await screen.findByText(/Recibimos la denuncia/)).toBeInTheDocument();
    const post = calls.find((c) => c.url.endsWith("/messages/report"))!;
    expect(JSON.parse(post.init.body as string)).toEqual({ reason: "ACOSO" });
  });

  it("una conversación cerrada por moderación se sigue leyendo pero no deja escribir", async () => {
    installFakeFetch({
      "GET /api/v1/orders/current/messages": json(200, {
        ...THREAD,
        unread: 0,
        writable: false,
        moderationClosed: true,
      }),
    });
    render(<OrderConversation side={{ kind: "buyer", token: TOKEN }} />);

    expect(await screen.findByText("Consulta ficticia")).toBeInTheDocument();
    expect(screen.getByText(/cerró esta conversación después de revisar una denuncia/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Enviar" })).toBeNull();
  });

  it("el comprador ve la conversación como texto, la marca leída y escribe con el token en una cabecera", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/orders/current/messages": json(200, THREAD),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/orders/current/messages/read": new Response(null, { status: 204 }),
      "POST /api/v1/orders/current/messages": json(201, {
        id: "m3",
        author: "BUYER",
        body: "Gracias",
        createdAt: "2027-02-01T12:10:00Z",
      }),
    });
    render(<OrderConversation side={{ kind: "buyer", token: TOKEN }} />);

    expect(await screen.findByText("Consulta ficticia")).toBeInTheDocument();
    // El texto nunca se interpreta como HTML.
    expect(screen.getByText(/<b>Respuesta<\/b>/)).toBeInTheDocument();
    expect(document.querySelector("li b")).toBeNull();
    expect(calls.some((c) => c.url.endsWith("/messages/read"))).toBe(true);

    await userEvent.click(screen.getByRole("button", { name: "Enviar" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Escribí un mensaje");
    await userEvent.type(screen.getByLabelText("Escribir a la librería"), "Gracias");
    await userEvent.click(screen.getByRole("button", { name: "Enviar" }));
    expect(await screen.findByText("Gracias")).toBeInTheDocument();
    const post = calls.find((c) => c.method === "POST" && c.url.endsWith("/orders/current/messages"))!;
    expect(JSON.parse(post.init.body as string)).toEqual({ body: "Gracias" });
    expect(headersOf(post.init)["X-Order-Token"]).toBe(TOKEN);
    expect(calls.every((c) => !c.url.includes(TOKEN))).toBe(true);
  });

  it("la librería no puede escribir si la conversación cerró y ve el error del backend", async () => {
    installFakeFetch({
      "GET /api/v1/bookstore/orders/ord1/messages": json(200, { ...THREAD, unread: 0, writable: false }),
    });
    const { unmount } = render(<OrderConversation side={{ kind: "bookstore", orderId: "ord1" }} />);
    expect(await screen.findByText(/La conversación está cerrada/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Enviar" })).not.toBeInTheDocument();
    unmount();

    installFakeFetch({
      "GET /api/v1/bookstore/orders/ord2/messages": json(200, { ...THREAD, unread: 0 }),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/bookstore/orders/ord2/messages": problem(409, "CONVERSATION_CLOSED"),
    });
    render(<OrderConversation side={{ kind: "bookstore", orderId: "ord2" }} />);
    await userEvent.type(await screen.findByLabelText("Escribir al comprador"), "Hola");
    await userEvent.click(screen.getByRole("button", { name: "Enviar" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("está cerrada");
  });
});

describe("ResendLinkForm", () => {
  it("valida el código y responde lo mismo exista o no el pedido", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/orders/link-resend": new Response(null, { status: 202 }),
    });
    render(<ResendLinkForm />);
    await userEvent.type(screen.getByLabelText("Código del pedido"), "123");
    await userEvent.type(screen.getByLabelText("Email"), "adulto@example.test");
    await userEvent.click(screen.getByRole("button", { name: "Enviarme un enlace nuevo" }));
    expect(screen.getByRole("alert")).toHaveTextContent("KL-XXXXXXXX");
    expect(calls).toHaveLength(0);

    await userEvent.clear(screen.getByLabelText("Código del pedido"));
    await userEvent.type(screen.getByLabelText("Código del pedido"), "KL-0A1B2C3D");
    await userEvent.click(screen.getByRole("button", { name: "Enviarme un enlace nuevo" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Si el código y el email coinciden");
    const post = calls.find((c) => c.method === "POST")!;
    expect(JSON.parse(post.init.body as string)).toEqual({ code: "KL-0A1B2C3D", email: "adulto@example.test" });
  });
});
