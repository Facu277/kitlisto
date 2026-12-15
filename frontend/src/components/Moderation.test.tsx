import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { CSRF, installFakeFetch, json } from "@/test/fake-fetch";
import { ReportDetailPanel, ReportList } from "./Moderation";

const ID = "00000000-0000-4000-8000-0000000000d1";

const REPORT = {
  id: ID,
  accountId: "00000000-0000-4000-8000-0000000000b1",
  accountName: "Librería Ficticia Centro",
  conversationId: "00000000-0000-4000-8000-0000000000e1",
  kind: "ORDER",
  offerTitle: null,
  reporter: "BUYER",
  reason: "ACOSO",
  status: "OPEN",
  createdAt: "2026-12-10T12:00:00Z",
  resolvedAt: null,
  resolutionNote: null,
  conversationCreatedAt: "2026-12-09T12:00:00Z",
  moderationClosedAt: null,
  messagesDeleted: false,
  openReportsOnConversation: 1,
};

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("ReportList", () => {
  it("lista las denuncias abiertas con metadatos y filtra por estado", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/admin/reports?status=OPEN&page=0&size=20": json(200, {
        items: [REPORT],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
      }),
      "GET /api/v1/admin/reports?page=0&size=20": json(200, {
        items: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
      }),
    });
    render(<ReportList />);

    expect(await screen.findByText("Librería Ficticia Centro")).toBeInTheDocument();
    expect(screen.getByText("Acoso o insultos")).toBeInTheDocument();
    expect(screen.getByText("Comprador")).toBeInTheDocument();
    await userEvent.selectOptions(screen.getByLabelText("Estado"), "");
    expect(await screen.findByText("No hay denuncias con este filtro.")).toBeInTheDocument();
    expect(calls.every((c) => c.method === "GET")).toBe(true);
  });
});

describe("ReportDetailPanel", () => {
  it("no trae el texto hasta pedirlo, avisa que se audita y resuelve cerrando la conversación", async () => {
    vi.spyOn(window, "confirm").mockReturnValue(true);
    const { calls } = installFakeFetch({
      [`GET /api/v1/admin/reports/${ID}`]: json(200, REPORT),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST /api/v1/admin/reports/${ID}/messages`]: json(200, {
        report: REPORT,
        messages: [{ id: "m1", author: "BUYER", body: "Texto ficticio denunciado", createdAt: "2026-12-09T12:01:00Z" }],
      }),
      [`POST /api/v1/admin/reports/${ID}/resolve`]: json(200, {
        ...REPORT,
        status: "ACTION_TAKEN",
        resolvedAt: "2026-12-10T13:00:00Z",
        moderationClosedAt: "2026-12-10T13:00:00Z",
        openReportsOnConversation: 0,
      }),
    });
    render(<ReportDetailPanel id={ID} />);

    expect(await screen.findByText(/queda registrado en la auditoría/)).toBeInTheDocument();
    expect(calls.some((c) => c.url.endsWith("/messages"))).toBe(false);
    await userEvent.click(screen.getByRole("button", { name: "Ver mensajes" }));
    expect(await screen.findByText("Texto ficticio denunciado")).toBeInTheDocument();

    await userEvent.click(screen.getByLabelText("Se tomaron medidas"));
    await userEvent.click(screen.getByLabelText(/Cerrar la conversación/));
    await userEvent.type(screen.getByLabelText("Nota interna (opcional)"), "Revisado");
    await userEvent.click(screen.getByRole("button", { name: "Resolver denuncia" }));

    expect(await screen.findByText(/ya no tiene acceso al texto/)).toBeInTheDocument();
    expect(screen.queryByText("Texto ficticio denunciado")).toBeNull();
    expect(screen.queryByRole("button", { name: "Ver mensajes" })).toBeNull();
    const resolve = calls.find((c) => c.url.endsWith("/resolve"))!;
    expect(JSON.parse(resolve.init.body as string)).toEqual({
      outcome: "ACTION_TAKEN",
      note: "Revisado",
      closeConversation: true,
    });
  });

  it("una denuncia resuelta no ofrece leer los mensajes", async () => {
    installFakeFetch({
      [`GET /api/v1/admin/reports/${ID}`]: json(200, {
        ...REPORT,
        status: "DISMISSED",
        resolvedAt: "2026-12-10T13:00:00Z",
        openReportsOnConversation: 0,
      }),
    });
    render(<ReportDetailPanel id={ID} />);

    expect(await screen.findByText(/ya no tiene acceso al texto/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Ver mensajes" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Resolver denuncia" })).toBeNull();
  });
});
