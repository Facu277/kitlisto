import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { Inquiry } from "@/lib/inquiries";
import { CSRF, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { BookstoreInquiryList, BookstoreInquiryPanel, BuyerInquiry, InquiryForm } from "./Inquiries";

const TOKEN = "Q".repeat(43);

const INQUIRY: Inquiry = {
  id: "inq1",
  offerId: "off1",
  offerTitle: "Kit ficticio 1er grado",
  sellerName: "Librería Ficticia",
  status: "OPEN",
  buyerName: "Adulto Ficticio",
  buyerEmail: "comprador@example.test",
  anonymized: false,
  createdAt: "2027-02-01T12:00:00Z",
  lastActivityAt: "2027-02-01T12:05:00Z",
  closedAt: null,
  messages: [
    { id: "m1", author: "BUYER", body: "¿Incluye forros?", createdAt: "2027-02-01T12:00:00Z" },
    { id: "m2", author: "BOOKSTORE", body: "Sí, incluye forros", createdAt: "2027-02-01T12:05:00Z" },
  ],
  unread: 1,
  writable: true,
  moderationClosed: false,
};

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function headersOf(init: RequestInit): Record<string, string> {
  return (init.headers ?? {}) as Record<string, string>;
}

describe("InquiryForm", () => {
  it("pide email y aceptación, y muestra el enlace privado al crear la consulta", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/conversations": json(201, { accessToken: TOKEN, replayed: false, inquiry: INQUIRY }),
    });
    render(<InquiryForm offerId="off1" sellerName="Librería Ficticia" />);
    await userEvent.click(screen.getByRole("button", { name: "Hacer una consulta a Librería Ficticia" }));
    expect(screen.getByText(/No compartas datos de alumnos/)).toBeInTheDocument();

    await userEvent.type(screen.getByLabelText("Tu nombre"), "Adulto Ficticio");
    await userEvent.type(screen.getByLabelText("Tu consulta"), "¿Incluye forros?");
    await userEvent.click(screen.getByRole("button", { name: "Enviar consulta" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Ingresá tu email");
    await userEvent.type(screen.getByLabelText("Email"), "comprador@example.test");
    await userEvent.click(screen.getByRole("button", { name: "Enviar consulta" }));
    expect(screen.getByRole("alert")).toHaveTextContent("aceptar el aviso de privacidad");
    expect(calls).toHaveLength(0);

    await userEvent.click(screen.getByLabelText("Acepto el aviso de privacidad"));
    await userEvent.click(screen.getByRole("button", { name: "Enviar consulta" }));
    expect(await screen.findByText("Consulta enviada")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Ver mi consulta" })).toHaveAttribute("href", `/kits/consulta/${TOKEN}`);
    const post = calls.find((c) => c.method === "POST")!;
    expect(JSON.parse(post.init.body as string)).toEqual({
      offerId: "off1",
      buyerName: "Adulto Ficticio",
      buyerEmail: "comprador@example.test",
      body: "¿Incluye forros?",
      acceptTerms: true,
    });
    expect(headersOf(post.init)["Idempotency-Key"]).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("muestra el límite de consultas abiertas", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/conversations": problem(409, "INQUIRY_LIMIT"),
    });
    render(<InquiryForm offerId="off1" sellerName="Librería Ficticia" />);
    await userEvent.click(screen.getByRole("button", { name: /Hacer una consulta/ }));
    await userEvent.type(screen.getByLabelText("Tu nombre"), "Adulto Ficticio");
    await userEvent.type(screen.getByLabelText("Email"), "comprador@example.test");
    await userEvent.type(screen.getByLabelText("Tu consulta"), "Hola");
    await userEvent.click(screen.getByLabelText("Acepto el aviso de privacidad"));
    await userEvent.click(screen.getByRole("button", { name: "Enviar consulta" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Ya tenés 3 consultas abiertas");
  });
});

describe("BuyerInquiry", () => {
  it("muestra la conversación con el token en una cabecera y permite cerrarla", async () => {
    vi.spyOn(window, "confirm").mockReturnValue(true);
    const closed: Inquiry = { ...INQUIRY, status: "CLOSED", writable: false, unread: 0 };
    let isClosed = false;
    const { calls } = installFakeFetch({
      "GET /api/v1/conversations/current": () => json(200, isClosed ? closed : INQUIRY),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/conversations/current/read": new Response(null, { status: 204 }),
      "POST /api/v1/conversations/current/close": () => {
        isClosed = true;
        return json(200, closed);
      },
    });
    render(<BuyerInquiry token={TOKEN} />);
    expect(await screen.findByText("Consulta a Librería Ficticia")).toBeInTheDocument();
    expect(await screen.findByText("Sí, incluye forros")).toBeInTheDocument();
    expect(screen.getByLabelText("Escribir a la librería")).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "Cerrar la consulta" }));
    expect(await screen.findByText(/La consulta está cerrada/)).toBeInTheDocument();
    expect(screen.queryByLabelText("Escribir a la librería")).not.toBeInTheDocument();
    expect(
      calls
        .filter((c) => c.url.includes("/conversations/current"))
        .every((c) => headersOf(c.init)["X-Conversation-Token"] === TOKEN),
    ).toBe(true);
    expect(calls.every((c) => !c.url.includes(TOKEN))).toBe(true);
  });

  it("con un enlace que ya no vale ofrece pedir enlaces nuevos y responde siempre igual", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/conversations/current": problem(404, "NOT_FOUND"),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/conversations/link-resend": new Response(null, { status: 202 }),
    });
    render(<BuyerInquiry token={TOKEN} />);
    expect(await screen.findByText(/Este enlace no es válido/)).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText("Email"), " comprador@example.test ");
    await userEvent.click(screen.getByRole("button", { name: "Enviarme enlaces nuevos" }));
    expect(await screen.findByText(/Si tenés consultas abiertas con ese email/)).toBeInTheDocument();
    const post = calls.find((c) => c.url.endsWith("/link-resend"))!;
    expect(JSON.parse(post.init.body as string)).toEqual({ email: "comprador@example.test" });
  });
});

describe("Bandeja de consultas", () => {
  it("lista las consultas abiertas con los no leídos", async () => {
    installFakeFetch({
      "GET /api/v1/bookstore/inquiries?page=0&size=20&status=OPEN": json(200, {
        items: [
          {
            id: "inq1",
            offerTitle: "Kit ficticio 1er grado",
            status: "OPEN",
            buyerName: "Adulto Ficticio",
            createdAt: "2027-02-01T12:00:00Z",
            lastActivityAt: "2027-02-01T12:05:00Z",
            unread: 2,
            anonymized: false,
          },
        ],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
      }),
    });
    render(<BookstoreInquiryList />);
    expect(await screen.findByRole("link", { name: "Kit ficticio 1er grado" })).toHaveAttribute(
      "href",
      "/inquiries/inq1",
    );
    expect(screen.getByText("2 mensajes nuevos")).toBeInTheDocument();
  });

  it("una consulta borrada por plazo no muestra datos del comprador ni permite responder", async () => {
    installFakeFetch({
      "GET /api/v1/bookstore/inquiries/inq1": json(200, {
        ...INQUIRY,
        status: "CLOSED",
        buyerName: null,
        buyerEmail: null,
        anonymized: true,
        messages: [],
        unread: 0,
        writable: false,
      }),
    });
    render(<BookstoreInquiryPanel inquiryId="inq1" />);
    expect(await screen.findByText(/se borraron al vencer el plazo/)).toBeInTheDocument();
    expect(await screen.findByText("La consulta está cerrada.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cerrar la consulta" })).not.toBeInTheDocument();
  });
});
